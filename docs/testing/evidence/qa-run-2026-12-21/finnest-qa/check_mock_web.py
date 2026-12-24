import json
import os
import re
from pathlib import Path
from urllib.parse import parse_qs, urlsplit

from playwright.sync_api import Error, expect, sync_playwright

OUT = Path(__file__).parent
ROOT = "https://finnest-web.vercel.app"
ACTOR = 810001
ADMIN = 810002
TICKET = 820001
account_state = "INACTIVE"
ticket_state = "SUBMITTED"
reply = None
deny_reply = False
dash_down = False
writes = []
results = {}


def account(identifier, role, state):
    name = "QA Fixture Account" if role == "USER" else "QA Fixture Admin"
    return dict(accountId=identifier, personId=identifier, name=name, username=f"qa-{identifier}",
                email=f"qa-{identifier}@example.test", phone=None, avatar=None, accountRole=role,
                accountStatus=state, families=[])


def ticket():
    return dict(supportTicketId=TICKET, content="QA Fixture Ticket", ticketStatus=ticket_state,
                noteOfRespondent=reply, answeredPersonId=ADMIN if reply else None, createdPersonId=ACTOR,
                createdPersonName="QA Fixture Account", createdPersonEmail="qa@example.test",
                createdAt=None)


def counts():
    return dict(all=1, submitted=int(ticket_state == "SUBMITTED"), viewed=int(ticket_state == "VIEWED"),
                responded=int(ticket_state == "RESPONDED"))


def page(rows):
    return dict(content=rows, totalElements=len(rows), totalPages=int(bool(rows)), number=0, size=20)


def intercept(route):
    global account_state, ticket_state, reply
    request = route.request
    parsed = urlsplit(request.url)
    path = parsed.path.removeprefix("/api/v1/admin/")
    params = parse_qs(parsed.query)
    method = request.method
    code = 200
    data = None
    headers = {"Access-Control-Allow-Origin": ROOT, "Access-Control-Allow-Headers": "authorization,content-type",
               "Access-Control-Allow-Methods": "GET,POST,PATCH,OPTIONS"}
    if method == "OPTIONS":
        route.fulfill(status=204, headers=headers)
        return
    if method == "GET":
        if path == "accounts":
            rows = [account(ACTOR, "USER", account_state), account(ADMIN, "ADMIN", "ACTIVE")]
            data = page(rows)
        elif path == "accounts/stats":
            data = dict(total=2, active=1, inactive=1, admins=1)
        elif path == "support-tickets":
            status = params.get("ticketStatus", [ticket_state])[0]
            data = page([ticket()] if status == ticket_state else [])
        elif path == "support-tickets/counts":
            data = counts()
        elif path == "dashboard":
            if dash_down:
                code, data = 503, {"message": "QA fixture dashboard unavailable"}
            else:
                data = dict(accounts=dict(total=0, active=0, inactive=0, admins=0),
                            tickets=dict(all=0, submitted=0, viewed=0, responded=0),
                            chart=[], recentLogs=[], warningCategories=0, pendingTransactions=0,
                            failedLogins24h=0)
        else:
            data = page([])
    elif method == "PATCH" and path in (f"accounts/{ACTOR}/lock", f"accounts/{ACTOR}/unlock"):
        writes.append(path)
        account_state = "ACTIVE" if path.endswith("/unlock") else "INACTIVE"
        data = account(ACTOR, "USER", account_state)
    elif method == "PATCH" and path == f"support-tickets/{TICKET}/view":
        writes.append(path)
        ticket_state = "VIEWED"
        data = ticket()
    elif method == "POST" and path == f"support-tickets/{TICKET}/respond":
        writes.append(path)
        if deny_reply:
            code, data = 503, {"message": "QA fixture reply unavailable"}
        else:
            reply = request.post_data_json["noteOfRespondent"]
            ticket_state = "RESPONDED"
            data = ticket()
    else:
        route.abort()
        return
    route.fulfill(status=code, json=data, headers=headers)


def check(ids, operation, detail, success="PASS"):
    try:
        operation()
        status = success
    except (AssertionError, Error) as error:
        diagnostic = next((line.strip() for line in str(error).splitlines() if line.strip()), type(error).__name__)
        status, detail = "BLOCKED", detail + f" Chưa xác nhận assertion trên bộ fixture ({diagnostic[:180]})."
        screen.keyboard.press("Escape")
    for key in ids.split():
        results[key] = [status, "Playwright / UI Vercel với API intercept. " + detail]
    (OUT / "mock-web-results.json").write_text(json.dumps(results, ensure_ascii=False, indent=2), encoding="utf-8")


with sync_playwright() as p:
    browser = p.chromium.launch(executable_path=r"C:/Program Files/Google/Chrome/Application/chrome.exe", headless=True)
    screen = browser.new_page()
    screen.set_default_timeout(12000)
    screen.route("**/api/v1/admin/**", intercept)
    screen.goto(ROOT + "/", wait_until="domcontentloaded")
    screen.locator('a[href="/login"]:visible').first.click()
    screen.locator("input").first.fill(os.environ["QA_WEB_USER"])
    screen.locator('input[type="password"]').fill(os.environ["QA_WEB_PASSWORD"])
    screen.locator('form button[type="submit"]').click()
    screen.wait_for_url(re.compile(r"/admin/?$"), timeout=35000)

    def dashboard_empty():
        expect(screen.get_by_text("Chưa có dữ liệu trong khoảng này.", exact=True)).to_be_visible()
        expect(screen.get_by_text("Chưa có hoạt động.", exact=True)).to_be_visible()
    check("ADMIN_DASH_004", dashboard_empty, "API mock trả chart và log rỗng, xác nhận cả hai empty state.")

    screen.locator('a[href="/admin/accounts"]').first.click()

    def dashboard_retry():
        global dash_down
        dash_down = True
        screen.locator('nav a[href="/admin"]').click()
        expect(screen.get_by_role("alert")).to_be_visible()
        dash_down = False
        with screen.expect_response(lambda response: "/admin/dashboard" in response.url and response.status == 200):
            screen.get_by_role("button", name="Thử lại", exact=True).click()
        dashboard_empty()
    check("ADMIN_DASH_005", dashboard_retry, "Mock dashboard HTTP 503, UI hiện Thử lại rồi tải được HTTP 200.")
    dash_down = False
    screen.locator('nav a[href="/admin/accounts"]').click()

    def account_detail(name="QA Fixture Account"):
        screen.get_by_role("row", name=re.compile(name)).click()

    def toggle(button, confirm=None):
        account_detail()
        screen.get_by_role("button", name=button, exact=True).click()
        if confirm:
            screen.get_by_role("button", name=confirm, exact=True).click()

    def cancel_unlock():
        before = writes[:]
        toggle("Mở khóa tài khoản", "Hủy")
        account_detail()
        expect(screen.get_by_text("Đã khóa", exact=True)).to_be_visible()
        assert writes == before
        screen.get_by_role("button", name="Đóng", exact=True).click()
    check("ADMIN_ACCOUNT_010", cancel_unlock, "Hủy xác nhận mở khóa, kiểm tra trạng thái vẫn Đã khóa và không gửi PATCH.")

    def change_account(button, confirm, expected):
        previous = len(writes)
        toggle(button)
        with screen.expect_response(lambda response: response.url.endswith(f"/accounts/{ACTOR}/{expected}") and
                                    response.request.method == "PATCH") as pending:
            screen.get_by_role("button", name=confirm, exact=True).click()
        assert pending.value.status == 200, f"PATCH fixture trả HTTP {pending.value.status}"
        expect(screen.get_by_role("dialog")).to_have_count(0)
        account_detail()
        dialog = screen.get_by_role("dialog")
        next_action = "Khóa tài khoản" if expected == "unlock" else "Mở khóa tài khoản"
        expect(dialog.get_by_role("button", name=next_action, exact=True)).to_be_visible()
        assert writes[previous:] == [f"accounts/{ACTOR}/{expected}"], f"PATCH fixture quan sát được: {writes[previous:]}"
        screen.get_by_role("button", name="Đóng", exact=True).click()
    check("ADMIN_ACCOUNT_009", lambda: change_account("Mở khóa tài khoản", "Mở khóa", "unlock"),
          "Xác nhận mở khóa, PATCH fixture đúng ID, UI cập nhật Đang hoạt động.")
    check("ADMIN_ACCOUNT_011", lambda: change_account("Khóa tài khoản", "Khóa tài khoản", "lock"),
          "Xác nhận khóa, PATCH fixture đúng ID, UI cập nhật Đã khóa.")
    if all(results[key][0] == "PASS" for key in ("ADMIN_ACCOUNT_009", "ADMIN_ACCOUNT_011")):
        check("WEB_E2E_006", lambda: None, "UI chạy cả khóa/mở với API intercept; backend QA đã kiểm riêng.", "PARTIAL")

    def protect_admin():
        account_detail("QA Fixture Admin")
        expect(screen.get_by_role("button", name="Khóa tài khoản", exact=True)).to_have_count(0)
        screen.get_by_role("button", name="Đóng", exact=True).click()

    check("ADMIN_ACCOUNT_012", protect_admin, "Chi tiết ADMIN ẩn nút khóa tài khoản.")
    screen.locator('a[href="/admin/support"]').click()

    def view_ticket():
        previous = len(writes)
        screen.get_by_role("button", name=re.compile("QA Fixture Ticket")).click()
        expect(screen.locator("textarea")).to_be_visible()
        expect(screen.get_by_role("button", name=re.compile("QA Fixture Ticket")).get_by_text(
            "Đang xem", exact=True)).to_be_visible()
        assert writes[previous:] == [f"support-tickets/{TICKET}/view"]

    check("ADMIN_SUPPORT_004", view_ticket, "Mở ticket SUBMITTED → gửi PATCH đúng ID và hiển thị trạng thái Đang xem.")
    submit = screen.get_by_role("button", name=re.compile("Gửi phản hồi"))
    note = screen.locator("textarea")

    def invalid_reply(value):
        previous = writes[:]
        note.fill(value)
        submit.click()
        expect(screen.get_by_role("alert")).to_be_visible()
        assert writes == previous

    check("ADMIN_SUPPORT_006", lambda: invalid_reply(""), "Nội dung rỗng gây validation và không gửi POST.")
    check("ADMIN_SUPPORT_007", lambda: invalid_reply("    "), "Nội dung chỉ khoảng trắng bị chặn, không gửi POST.")
    message = "QA Fixture Reply Text"
    deny_reply = True

    def reply_error():
        note.fill(message)
        with screen.expect_response(lambda response: response.url.endswith("/respond") and response.status == 503):
            submit.click()
        expect(screen.get_by_role("alert")).to_be_visible()
        expect(note).to_have_value(message)

    check("ADMIN_SUPPORT_010", reply_error, "API phản hồi giả lập HTTP 503; UI hiện lỗi và giữ nguyên nội dung.")
    deny_reply = False

    def successful():
        note.fill(message)
        with screen.expect_response(lambda response: response.url.endswith("/respond") and response.status == 200):
            submit.click()
        expect(screen.get_by_text(message, exact=True)).to_be_visible()
        expect(submit).to_have_count(0)
        assert reply == message and ticket_state == "RESPONDED"

    check("ADMIN_SUPPORT_005 ADMIN_SUPPORT_008", successful, "Gửi thành công, xem lại nội dung phản hồi và nút gửi lại biến mất.")
    if results["ADMIN_SUPPORT_005"][0] == "PASS":
        check("WEB_E2E_007", lambda: None, "Mở và phản hồi ticket trên UI, dữ liệu phản hồi qua intercept; API backend QA kiểm riêng.", "PARTIAL")
    browser.close()
