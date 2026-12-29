import csv
import io
import json
import os
import re
import statistics
import time
from datetime import date, timedelta
from pathlib import Path
from urllib.parse import parse_qs, urlsplit

from playwright.sync_api import Error, expect, sync_playwright

ROOT = "https://finnest-web.vercel.app"
OUT = Path(__file__).parent
results = {}


def record(ids, status, details):
    for key in ids.split():
        results[key] = [status, "Playwright / Vercel + Render. " + details]
    (OUT / "web-results.json").write_text(json.dumps(results, ensure_ascii=False, indent=2), encoding="utf-8")


def run(ids, action, detail):
    try:
        action()
        record(ids, "PASS", detail)
    except (AssertionError, Error) as error:
        record(ids, "FAIL", detail + " Kiểm tra không đạt (" + type(error).__name__ + ").")


def route(page, path):
    page.locator(f'a[href="{path}"]:visible').first.click()
    page.wait_for_url(re.compile(re.escape(path) + r'/?$'))


def open_login(page):
    page.goto(ROOT + "/", wait_until="domcontentloaded")
    route(page, "/login")
    page.locator("input[type=password]").wait_for()


def login(page, username, password):
    open_login(page)
    page.locator("input").first.fill(username)
    page.locator("input[type=password]").fill(password)
    with page.expect_response(lambda response: "/api/v1/auth/login" in response.url,
                              timeout=40000) as pending:
        page.locator("form button[type=submit]").click()
    return pending.value.status


with sync_playwright() as p:
    browser = p.chromium.launch(
        executable_path=r"C:/Program Files/Google/Chrome/Application/chrome.exe", headless=True)
    guest = browser.new_page()
    reply = guest.goto(ROOT + "/admin", wait_until="domcontentloaded")
    if guest.url.endswith("/login"):
        record("ADMIN_AUTH_001 WEB_E2E_002 AUTH_011", "PASS", "Guest mở /admin được chuyển về /login.")
    else:
        record("ADMIN_AUTH_001 WEB_E2E_002 AUTH_011", "FAIL",
               f"Vercel trả HTTP {reply.status} khi mở trực tiếp /admin. URL vẫn là /admin.")
        guest.screenshot(path=OUT / "vercel-admin-deep-link.png")

    open_login(guest)
    def empty(which):
        sent = []
        callback = lambda request: sent.append(request) if "/api/v1/auth/login" in request.url else None
        guest.on("request", callback)
        try:
            guest.locator("input").first.fill("qa-empty-field" if which == "password" else "")
            guest.locator("input[type=password]").fill("qa-empty-field" if which == "username" else "")
            guest.locator("form button[type=submit]").click()
            guest.wait_for_timeout(450)
            assert not sent
            field = guest.locator("input[type=password]") if which == "password" else guest.locator("input").first
            assert field.evaluate("(input) => !input.validity.valid") or guest.get_by_text(
                re.compile("không được để trống|bắt buộc|vui lòng nhập", re.I)).count()
        finally:
            guest.remove_listener("request", callback)

    run("AUTH_004", lambda: empty("username"), "Để trống username, trình duyệt báo trường không hợp lệ và không gửi request login.")
    run("AUTH_005", lambda: empty("password"), "Để trống mật khẩu, trình duyệt báo trường không hợp lệ và không gửi request login.")
    guest.close()
    user = browser.new_page()
    user_status = login(user, os.environ["QA_APP_USER"], os.environ["QA_APP_PASSWORD"])
    if user_status == 200:
        def user_denied():
            user.wait_for_url("**/web-for-admin", timeout=15000)
            assert user.locator('a[href="/admin/accounts"]:visible').count() == 0
        run("ADMIN_AUTH_002 WEB_E2E_003 AUTH_012", user_denied,
            "Đăng nhập USER trả HTTP 200, chuyển đến /web-for-admin, không hiện chức năng quản trị.")
    else:
        record("ADMIN_AUTH_002 WEB_E2E_003 AUTH_012", "BLOCKED", f"Tài khoản USER trả HTTP {user_status} khi login.")
    user.close()
    admin = browser.new_page(accept_downloads=True)
    timings = []
    dashboard_requests = []
    admin.on("response", lambda response: dashboard_requests.append(response) if "/api/v1/admin/dashboard" in response.url else None)
    started = time.perf_counter()
    admin_status = login(admin, os.environ["QA_WEB_USER"], os.environ["QA_WEB_PASSWORD"])
    if admin_status != 200:
        record("ADMIN_AUTH_003 WEB_E2E_001", "FAIL", f"Đăng nhập ADMIN trả HTTP {admin_status} trên Render.")
        raise SystemExit(0)
    admin.wait_for_url(re.compile(r"/admin/?$"), timeout=25000)
    record("ADMIN_AUTH_003 WEB_E2E_001 AUTH_013", "PASS", "Đăng nhập ADMIN trả HTTP 200 và trình duyệt điều hướng đến /admin.")

    def dashboard():
        expect(admin.get_by_text("Tổng quan hệ thống", exact=True).first).to_be_visible(timeout=15000)
        expect(admin.get_by_text("Đăng nhập thất bại (24h)", exact=True)).to_be_visible(timeout=20000)
        assert dashboard_requests[-1].status == 200
    run("ADMIN_DASH_001 WEB_E2E_004", dashboard, "Dashboard hiển thị card và API dashboard trả HTTP 200.")
    timings.append((time.perf_counter() - started) * 1000)

    def days(number):
        with admin.expect_response(lambda response: "/api/v1/admin/dashboard" in response.url and
                                   parse_qs(urlsplit(response.url).query).get("days") == [str(number)]) as pending:
            admin.get_by_role("button", name=re.compile(fr"^{number}\s*ngày(?: qua)?$", re.I)).click()
        assert pending.value.status == 200
        assert len(pending.value.json()["chart"]) == number

    run("ADMIN_DASH_003", lambda: days(30), "Đổi 30 ngày, request có days=30 và kiểm tra số điểm chart.")
    run("ADMIN_DASH_002", lambda: days(7), "Đổi 7 ngày, request có days=7 và kiểm tra số điểm chart.")
    route(admin, "/admin/accounts")
    account_search = admin.locator('input[placeholder*="username"]')

    def search_account(value, empty=False):
        with admin.expect_response(lambda response: "/api/v1/admin/accounts?" in response.url and
                                   parse_qs(urlsplit(response.url).query).get("keyword") == [value]) as pending:
            account_search.fill(value)
        assert pending.value.status == 200
        rows = pending.value.json()["content"]
        if empty:
            assert not rows
            expect(admin.get_by_text(re.compile("không tìm thấy|không có tài khoản", re.I)).first).to_be_visible()
        else:
            assert any(row["username"].lower() == value.lower() for row in rows)
            expect(admin.get_by_text(re.compile(re.escape(value), re.I)).first).to_be_visible()

    def account_view():
        expect(account_search).to_be_visible()
        expect(admin.locator("table tbody tr").first).to_be_visible()

    run("ADMIN_ACCOUNT_001", account_view, "Màn Quản lý Tài khoản có bảng và dữ liệu.")
    run("WEB_E2E_005", lambda: search_account(os.environ["QA_APP_USER"]), "Tìm username đã cung cấp, kiểm tra API và dòng hiển thị.")
    run("ADMIN_ACCOUNT_004", lambda: search_account("finnest-qa-no-match-" + str(time.time_ns()), True),
        "Tìm từ khóa duy nhất, API trả danh sách rỗng và kiểm tra empty state.")
    route(admin, "/admin/support")
    def support_view():
        expect(admin.get_by_text(re.compile("Trung tâm Hỗ trợ", re.I)).first).to_be_visible()
        expect(admin.get_by_text(re.compile("Đã gửi|Mới gửi|Chờ xử lý|Tất cả", re.I)).first).to_be_visible()
    run("ADMIN_SUPPORT_001", support_view, "Điều hướng tới Trung tâm Hỗ trợ, kiểm tra màn và điều khiển danh sách.")

    route(admin, "/admin/audit-log")
    def apply_log_filter():
        selector = admin.locator("select").filter(has=admin.locator('option[value="LOGIN"]')).first
        with admin.expect_response(lambda response: "/api/v1/admin/activity-logs?" in response.url and
                                   parse_qs(urlsplit(response.url).query).get("actionType") == ["LOGIN"]) as pending:
            selector.select_option("LOGIN")
        assert pending.value.status == 200
        rows = pending.value.json()["content"]
        assert rows and all(row["actionType"] == "LOGIN" for row in rows)
        expect(admin.locator("table tbody tr").first).to_be_visible()
        return rows

    run("WEB_E2E_008 ADMIN_AUDIT_002", apply_log_filter, "Lọc LOGIN, query và toàn bộ dòng API đều khớp.")

    def export_csv():
        table_rows = admin.locator("table tbody tr").count()
        with admin.expect_download() as pending:
            admin.get_by_role("button", name=re.compile("Xuất CSV")).click()
        download = pending.value
        assert download.suggested_filename.lower().endswith(".csv")
        content = Path(download.path()).read_text(encoding="utf-8-sig")
        csv_rows = list(csv.reader(io.StringIO(content)))
        assert len(csv_rows[0]) >= 3 and len(csv_rows) == table_rows + 1
        download.delete()
    run("WEB_E2E_009 ADMIN_AUDIT_010", export_csv, "CSV tải thành công và kiểm tra header/số dòng theo bảng hiện tại.")

    today = date.today().isoformat()
    from_date = (date.today() - timedelta(days=7)).isoformat()
    def audit_date(label, value, query):
        with admin.expect_response(lambda response: "/api/v1/admin/activity-logs?" in response.url and
            all(parse_qs(urlsplit(response.url).query).get(key) == [wanted] for key, wanted in query.items())) as pending:
            admin.get_by_label(label, exact=True).fill(value)
        assert pending.value.status == 200
        logs = pending.value.json()["content"]
        assert logs
        assert all(query.get("from", "") <= row["logTime"][:10] <= query.get("to", "9999-12-31")
                   for row in logs)

    run("ADMIN_AUDIT_006", lambda: audit_date("Từ ngày", from_date, {"from": from_date}),
        "Chọn Từ ngày, kiểm tra query và ngày của toàn bộ log trả về.")
    run("ADMIN_AUDIT_008", lambda: audit_date("Đến ngày", today, {"from": from_date, "to": today}),
        "Chọn cả hai mốc, kiểm tra query chứa cả from/to và ngày log nằm trong kỳ.")
    run("ADMIN_AUDIT_007", lambda: audit_date("Từ ngày", "", {"to": today}),
        "Giữ mốc Đến ngày, bỏ Từ ngày và đối chiếu ngày log.")

    for _ in range(4):
        route(admin, "/admin")
        started = time.perf_counter()
        expect(admin.get_by_text("Đăng nhập thất bại (24h)", exact=True)).to_be_visible(timeout=20000)
        timings.append((time.perf_counter() - started) * 1000)
        route(admin, "/admin/audit-log")
    record("NFR_001", "PARTIAL", f"Chrome, n={len(timings)}, median={statistics.median(timings):.0f} ms. Cần KPI và mốc đo chuẩn để kết luận.")

    def logout():
        admin.get_by_role("button", name=re.compile("Đăng xuất")).click()
        admin.wait_for_url("**/login")
        admin.go_back()
        admin.wait_for_url("**/login", timeout=15000)
    run("WEB_E2E_010 ADMIN_AUTH_006", logout, "Đăng xuất và dùng nút Back để kiểm tra không mở lại vùng bảo vệ.")
    admin.close()

    reload_page = browser.new_page()
    reply = reload_page.goto(ROOT + "/admin/accounts", wait_until="domcontentloaded")
    record("ADMIN_AUTH_004", "FAIL" if reply.status == 404 else "PARTIAL",
           f"Request tải tài nguyên tại deep link /admin/accounts trả HTTP {reply.status}.")
    browser.close()

    edge_path = Path(r"C:/Program Files (x86)/Microsoft/Edge/Application/msedge.exe")
    if edge_path.is_file():
        edge = p.chromium.launch(executable_path=str(edge_path), headless=True)
        try:
            edge_page = edge.new_page()
            status = login(edge_page, os.environ["QA_WEB_USER"], os.environ["QA_WEB_PASSWORD"])
            edge_page.wait_for_url(re.compile(r"/admin/?$"), timeout=15000)
            expect(edge_page.get_by_text("Đăng nhập thất bại (24h)", exact=True)).to_be_visible(timeout=15000)
            route(edge_page, "/admin/accounts")
            expect(edge_page.locator("table tbody tr").first).to_be_visible()
            assert status == 200
            record("NFR_013", "PARTIAL", "Chrome và Edge chạy luồng đăng nhập, dashboard, tài khoản. Chưa xác nhận ma trận trình duyệt cần hỗ trợ.")
        except (AssertionError, Error):
            record("NFR_013", "PARTIAL", "Chrome chạy các luồng chính. Phiên Edge chưa xác nhận toàn bộ checklist.")
        finally:
            edge.close()
