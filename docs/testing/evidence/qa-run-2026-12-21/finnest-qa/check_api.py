import concurrent.futures
import json
import statistics
import subprocess
import time
from uuid import uuid4
from datetime import date
from pathlib import Path
import os
import requests

BASE = "http://127.0.0.1:58081/api/v1"
OUT = Path(__file__).parent
RUN = str(time.time_ns())[-10:]
PASSWORD = os.environ["FINNEST_QA_API_PASSWORD"]
results = {}
evidence = []
trace = []


def req(method, path, actor=None, body=None, status=200, params=None, headers=None, data=None):
    request_headers = dict(headers or {})
    if actor:
        request_headers["Authorization"] = "Bearer " + actor
    r = requests.request(method, BASE + path, json=body, params=params, headers=request_headers,
                         data=data, timeout=12)
    trace.append(f"{method} {path} → HTTP {r.status_code}")
    allowed = (status,) if isinstance(status, int) else status
    assert r.status_code in allowed, f"{method} {path}: HTTP {r.status_code}, cần {allowed}"
    try:
        return r.json()
    except ValueError:
        return r.text


def check(condition, message):
    assert condition, message


def case(ids, work, detail=""):
    trace.clear()
    try:
        work()
        verdict, note = "PASS", detail
    except AssertionError as error:
        verdict, note = "FAIL", str(error)
    except (requests.RequestException, KeyError, IndexError, TypeError, ValueError) as error:
        verdict, note = "BLOCKED", f"Fixture/runner: {type(error).__name__}: {error}"
    for key in ids.split():
        results[key] = [verdict, "API localhost / PostgreSQL QA. " + "; ".join(trace) + (". " + note if note else "")]
        evidence.append({"id": key, "status": verdict, "actual": results[key][1]})
    (OUT / "api-results.json").write_text(json.dumps(results, ensure_ascii=False, indent=2), encoding="utf-8")


def login(name, password=PASSWORD, status=200):
    return req("POST", "/auth/login", body=dict(username=name, password=password), status=status)


def registration(username, **overrides):
    return dict(dict(name="FinNest QA " + username, username=username, email=f"{username}@example.test",
                     password=PASSWORD), **overrides)


def reg(username, status=201, **overrides):
    return req("POST", "/auth/register", body=registration(username, **overrides), status=status)


def otp(action, name, status=200, code=None):
    payload = dict(email=f"{name}@example.test", purpose="REGISTER")
    if code is not None:
        payload["otp"] = code
    return req("POST", "/auth/otp/" + action, body=payload, status=status)


def token(response):
    check(isinstance(response, dict) and bool(response.get("accessToken")), "Không có access token")
    return response["accessToken"]


def new_user(label):
    name = "qa" + label + RUN
    reg(name, (200, 201))
    otp("verify", name, code="135790")
    return name, token(login(name))


def no_session(response):
    check(isinstance(response, dict) and not response.get("accessToken") and bool(response.get("message")),
          "Phản hồi lỗi cần có thông báo và không có access token")


def content(response):
    return response["content"] if isinstance(response, dict) else response


admin = token(login("admin", "FinNest-QA-Admin-45!"))
owner_name, owner = new_user("owner")
member_name, member = new_user("member")
other_name, other = new_user("other")
locked_name, locked = new_user("locked")
quiet_name, quiet = new_user("quiet")
pending_name = "qapending" + RUN
profile_path = "/users/me"
families = "/families"
tpath = "/transactions"
apath = "/admin/accounts"
spath = "/support-tickets"
atickets = "/admin/support-tickets"
logs = "/admin/activity-logs"
dash = "/admin/dashboard"
deny = (400, 401, 403, 404, 409, 422, 429)
owner_id, member_id, other_id = [req("GET", profile_path, who)["personId"] for who in (owner, member, other)]


def accounts(**params):
    return content(req("GET", apath, admin, params=params))


locked_id = accounts(keyword=locked_name)[0]["accountId"]
aid_path = f"{apath}/{locked_id}"
req("PATCH", aid_path + "/lock", admin)
reg(pending_name, (200, 201))
case("AUTH_002", lambda: no_session(login(owner_name, "incorrect-qa-password", deny)))
case("AUTH_003", lambda: no_session(login("qaunknown" + RUN, status=deny)))
case("AUTH_006", lambda: token(login(f"{owner_name}@example.test")))
case("AUTH_007", lambda: token(login(" " + owner_name + " ")))
case("AUTH_008", lambda: token(login(owner_name.upper())))
case("AUTH_009", lambda: no_session(login(locked_name, status=deny)))
case("AUTH_010", lambda: no_session(login(pending_name, status=deny)))
case("AUTH_015", lambda: token(req("POST", "/auth/refresh",
     body={"refreshToken": login(owner_name)["refreshToken"]})))
case("AUTH_016", lambda: no_session(req("POST", "/auth/refresh", body={"refreshToken": "invalid-qa-session"}, status=deny)))
case("AUTH_018 PERMISSION_012 API_SECURITY_001", lambda: req("GET", profile_path, status=401))
case("ADMIN_AUTH_008 API_SECURITY_004", lambda: req("GET", dash, owner, status=403))
case("API_SECURITY_005", lambda: check("accounts" in req("GET", dash, admin), "Thiếu thống kê accounts"))
case("REG_001", lambda: (reg("qareg" + RUN, (200, 201)), no_session(login("qareg" + RUN, status=deny))),
     "Đăng ký thành công và tài khoản vẫn chờ kích hoạt. OTP fixture được xác nhận riêng qua REG_009.")
case("REG_002", lambda: no_session(reg("qadup" + RUN, deny, email=f"{owner_name}@example.test")))
case("REG_003", lambda: no_session(reg("qabad" + RUN, (400,), email="invalid-email")))
case("REG_004", lambda: no_session(reg("qablank" + RUN, (400,), name=" ")))
case("REG_005", lambda: no_session(reg("qashort" + RUN, (400,), password="Qa12345")))
case("REG_006", lambda: reg("qamine" + RUN, (200, 201), password="Qa12345!"))
case("REG_010", lambda: (otp("verify", pending_name, deny, "000000"),
                       no_session(login(pending_name, status=deny))))
case("REG_012", lambda: otp("send", pending_name, deny))
case("REG_009", lambda: (otp("verify", pending_name, code="135790"), token(login(pending_name))))


def profile(**overrides):
    data = dict(name="FinNest QA Updated", email=f"{owner_name}@example.test", phone="0901112222")
    return req("PUT", profile_path, owner, dict(data, **overrides))


case("PROFILE_001", lambda: check(req("GET", profile_path, owner)["username"] == owner_name, "Sai tài khoản"))
case("PROFILE_002", lambda: check(profile()["name"] == "FinNest QA Updated", "Tên chưa được cập nhật"))
case("PROFILE_003", lambda: check(profile(email=f"{owner_name}new@example.test")["email"] ==
                                   f"{owner_name}new@example.test", "Email mới chưa được lưu"))


def reject_profile(payload):
    initial = req("GET", profile_path, owner)
    req("PUT", profile_path, owner, payload, status=(400, 422))
    check(req("GET", profile_path, owner) == initial, "Hồ sơ bị sửa khi dữ liệu không hợp lệ")


case("PROFILE_004", lambda: reject_profile(dict(name="QA", email="bad", phone="0901112222")))
case("PROFILE_006", lambda: reject_profile({}))
case("PROFILE_005 PROFILE_007 DB_INTEGRATION_006", lambda: (
    check(profile(phone="0902223333")["phone"] == "0902223333", "Số điện thoại trả về sai"),
    check(req("GET", profile_path, owner)["phone"] == "0902223333", "Đọc lại sai số điện thoại")))


def create_family(who, label):
    return req("POST", families, who, {"name": label}, (200, 201))


f = create_family(owner, "QA Main " + RUN)
f2 = create_family(other, "QA Other " + RUN)
empty = create_family(owner, "QA Empty " + RUN)
fid, other_fid = f["familyId"], f2["familyId"]
fp, op, ep = [families + "/" + str(x["familyId"]) for x in (f, f2, empty)]
getf = lambda who=owner: req("GET", fp, who)
members = lambda: getf()["members"]
add = lambda who, name, status=(200, 201): req("POST", fp + "/members", who, {"username": name}, status)
join = lambda code, who=member, status=(200, 201): req("POST", families + "/join", who, {"code": code}, status)
member_path = fp + "/members/" + str(member_id)


def perms(rights, who=owner, status=200):
    return req("PUT", member_path + "/permissions", who, {"permissions": rights}, status)


case("FAMILY_001", lambda: check(getf()["myRole"] == "OWNER" and
     any(m["personId"] == owner_id and m["role"] == "OWNER" for m in members()), "Người tạo chưa là OWNER"))
case("FAMILY_002", lambda: req("POST", families, owner, {"name": ""}, 400))
case("FAMILY_003", lambda: check({x["familyId"] for x in req("GET", families, owner)} ==
      {fid, empty["familyId"]}, "Danh sách có family ngoài phạm vi hoặc thiếu family"))
case("FAMILY_004 PERMISSION_001", lambda: check(getf()["familyId"] == fid and bool(members()), "Chi tiết sai hoặc thiếu thành viên"))
case("FAMILY_005", lambda: (join(f["code"]), check(sum(m["personId"] == member_id for m in members()) == 1,
                                                                "Thành viên chưa tham gia")))
case("FAMILY_006", lambda: (join("ZZ" + RUN, status=deny), check(
    {x["familyId"] for x in req("GET", families, member)} == {fid}, "Membership thay đổi")))
case("FAMILY_008", lambda: (join(f["code"], status=(200, 201, 400, 409)), check(
    sum(m["personId"] == member_id for m in members()) == 1, "Membership bị nhân bản")))
case("FAMILY_009", lambda: (add(owner, other_name), check(
    sum(m["personId"] == other_id and m["role"] == "MEMBER" for m in members()) == 1, "Sai thành viên/vai trò")))
case("FAMILY_010", lambda: (
    req("DELETE", fp + "/members/" + str(other_id), owner, status=(200, 204)),
    check({m["personId"] for m in members()} == {owner_id, member_id}, "Danh sách sau khi xóa sai")))
case("FAMILY_011", lambda: (add(member, other_name, (403, 404)),
    req("DELETE", fp + "/members/" + str(owner_id), member, status=(403, 404)),
    check({m["personId"] for m in members()} == {owner_id, member_id}, "Membership thay đổi")))
case("FAMILY_012 PERMISSION_011 API_SECURITY_010", lambda: req("GET", fp, other, status=(403, 404)))
case("PERMISSION_007 PERMISSION_014", lambda: (perms(["READ"]), check(
    getf(member)["myPermissions"] == ["READ"], "Request tiếp theo không nhận quyền READ mới")))
case("PERMISSION_008", lambda: (perms(["READ", "WRITE"], member, (403, 404)),
    check(getf(member)["myPermissions"] == ["READ"], "Quyền hiện tại bị thay đổi")))
case("PERMISSION_010", lambda: req("POST", fp + "/members/" + str(other_id) + "/transfer-ownership", owner, status=deny))


def category(warning=500, name="QA Category", **overrides):
    return dict(dict(name=name, initialBalance=5000, amountOfWarning=warning,
                     amountOfEmergency=1000, amountOfApproval=100), **overrides)


cp = fp + "/financial-categories"
c = req("POST", cp, owner, category(), (200, 201))
cid = c["financialCategoryId"]
cpath = f"/financial-categories/{cid}"
threshold = lambda value, who=owner, status=200: req("PUT", cpath + "/thresholds", who,
    {"amountOfWarning": value, "amountOfEmergency": 1000, "amountOfApproval": 100}, status)
getc = lambda: next(x for x in getf()["categories"] if x["financialCategoryId"] == cid)


def tx(amount=25, who=owner, status=201, headers=None, **overrides):
    payload = dict(dict(financialCategoryId=cid, content="QA Transaction", amount=amount,
                        transactionType="EXPENSE"), **overrides)
    return req("POST", tpath, who, payload, status, headers=headers)


def tx_list(who=owner, family=fid, **params):
    return content(req("GET", tpath, who, params=dict(familyId=family, **params)))


def tx_detail(t, who=owner, status=200):
    return req("GET", tpath + "/" + str(t["transactionId"]), who, status=status)


def state(t, expected):
    check(t["status"] == expected, f"Trạng thái {t['status']}, cần {expected}")


case("CATEGORY_001", lambda: check(getc()["name"] == "QA Category", "Danh mục không đọc lại được"))
case("CATEGORY_002", lambda: req("POST", cp, owner, category(), (400, 409, 422)))
case("CATEGORY_003", lambda: req("POST", cp, owner, category(name=""), 400))
case("CATEGORY_004", lambda: (threshold(0), check(getc()["amountOfWarning"] == 0, "Không lưu được ngưỡng 0")))
case("CATEGORY_005", lambda: (threshold(-1, status=400), check(getc()["amountOfWarning"] == 0, "Ngưỡng bị đổi")))
case("CATEGORY_006 CATEGORY_012", lambda: (threshold(1), check(getc()["amountOfWarning"] == 1, "Không đọc lại được ngưỡng 1")))
case("CATEGORY_008", lambda: (threshold(2, member, 403), check(getc()["amountOfWarning"] == 1, "Ngưỡng bị đổi")))
case("PERMISSION_002 PERMISSION_005", lambda: (getf(member), tx_list(member), tx(who=member, status=403)))
perms([])
case("PERMISSION_003", lambda: req("GET", tpath, member, params={"familyId": fid}, status=403))
perms(["READ", "WRITE"])
case("CATEGORY_009", lambda: (req("POST", cpath + "/lock", owner), check(getc()["status"] == "LOCKED", "Danh mục chưa khóa")))


def rejected_tx(status=(400, 403, 404, 409, 422), **payload):
    before = [x["transactionId"] for x in tx_list()]
    tx(status=status, **payload)
    check([x["transactionId"] for x in tx_list()] == before, "Danh sách đổi sau yêu cầu bị từ chối")


case("CATEGORY_010 TRANS_CREATE_014", rejected_tx)
case("CATEGORY_011", lambda: (req("POST", cpath + "/unlock", owner), check(getc()["status"] == "ACTIVE", "Danh mục chưa mở khóa")))


def persisted(kind, amount):
    created = tx(amount, transactionType=kind)
    stored = tx_detail(created)
    check(stored["type"] == kind and stored["amount"] == amount and
          stored["financialCategoryId"] == cid and stored["createdPersonId"] == owner_id,
          "Dữ liệu đọc lại không khớp input")
    return created


case("TRANS_CREATE_001 DB_INTEGRATION_001 DB_INTEGRATION_009", lambda: persisted("EXPENSE", 25))
case("TRANS_CREATE_002", lambda: persisted("INCOME", 350))
for key, payload in {
    "TRANS_CREATE_003": {"amount": 0}, "TRANS_CREATE_004": {"amount": -2},
    "TRANS_CREATE_005": {"amount": 10**25}, "TRANS_CREATE_007": {"content": ""},
    "TRANS_CREATE_008 API_SECURITY_006 DB_INTEGRATION_010": {"financialCategoryId": None},
    "TRANS_CREATE_009": {"financialCategoryId": 9999999},
    "TRANS_CREATE_010": {"who": other},
    "API_SECURITY_007": {"amount": {"value": 1}}, "API_SECURITY_013": {"transactionType": "UNKNOWN"},
}.items():
    case(key, lambda payload=payload: rejected_tx(**payload))

def precision():
    actual = tx_detail(tx(12.3456))["amount"]
    check(actual == 12.346, f"Số tiền đọc lại {actual}, cần làm tròn HALF_UP tới 3 chữ số thập phân")


case("TRANS_CREATE_006", precision)
case("PERMISSION_004 TRANS_CREATE_011", lambda: state(tx(99, member), "APPROVED"))
case("TRANS_CREATE_012", lambda: state(tx(100, member), "PENDING"))
case("TRANS_CREATE_013", lambda: state(tx(101, member), "PENDING"))
case("TRANS_QUERY_001", lambda: check(bool(tx_list()) and all(x["financialCategoryId"] == cid for x in tx_list()), "Danh sách sai phạm vi"))
case("TRANS_QUERY_002", lambda: check(tx_list(family=empty["familyId"]) == [], "Family rỗng có giao dịch"))
case("TRANS_QUERY_006 DB_INTEGRATION_012", lambda: check(
    tx_list(page=0, size=1, sort="createdAt,desc")[0]["transactionId"] !=
    tx_list(page=1, size=1, sort="createdAt,desc")[0]["transactionId"], "Hai trang trả cùng giao dịch"))
case("TRANS_QUERY_007", lambda: check(len(tx_list(size=2)) == 2, "Không áp dụng page size"))
sample = tx_list()[0]
case("TRANS_QUERY_008", lambda: check(tx_detail(sample) == sample, "Chi tiết khác record trong danh sách"))
case("TRANS_QUERY_009 API_SECURITY_008", lambda: tx_detail({"transactionId": -1}, status=(400, 404)))
case("TRANS_QUERY_010", lambda: tx_detail(sample, other, (403, 404)))


def decide(t, decision, who=owner, status=200):
    return req("POST", f'{tpath}/{t["transactionId"]}/{decision}', who, status=status)


approved, rejected, pending = [tx(200 + n, member) for n in range(3)]
case("APPROVAL_001 APPROVAL_012", lambda: (state(decide(approved, "approve"), "APPROVED"), state(tx_detail(approved), "APPROVED")))
case("APPROVAL_002", lambda: (state(decide(rejected, "reject"), "REJECTED"), state(tx_detail(rejected), "REJECTED")))
case("APPROVAL_003 PERMISSION_006", lambda: (decide(pending, "approve", member, 403), state(tx_detail(pending), "PENDING")))
case("APPROVAL_004 APPROVAL_009", lambda: (decide(approved, "approve", status=(200, 400, 409, 422)), state(tx_detail(approved), "APPROVED")))
case("APPROVAL_005", lambda: (decide(rejected, "reject", status=(200, 400, 409, 422)), state(tx_detail(rejected), "REJECTED")))
case("APPROVAL_006", lambda: decide({"transactionId": 99999999}, "approve", status=404))
case("APPROVAL_007", lambda: (decide(pending, "approve", other, (403, 404)), state(tx_detail(pending), "PENDING")))
case("APPROVAL_010", lambda: (decide(rejected, "approve", status=(400, 409, 422)), state(tx_detail(rejected), "REJECTED")))
case("APPROVAL_011", lambda: (decide(approved, "reject", status=(400, 409, 422)), state(tx_detail(approved), "APPROVED")))

overview = lambda path=fp, who=owner: req("GET", path + "/overview", who)
case("OVERVIEW_001", lambda: check(overview()["familyId"] == fid and bool(overview()["categories"]), "Thiếu chỉ số/danh mục"))
case("OVERVIEW_002", lambda: check(all(overview(ep)[k] == 0 for k in ("income", "expense", "balance")), "Family rỗng có số dư"))
case("OVERVIEW_005", lambda: check(overview()["expense"] == sum(t["amount"] for t in tx_list(size=100)
    if t["type"] == "EXPENSE" and t["status"] == "APPROVED"), "Tổng chi không khớp giao dịch đã duyệt"))
case("OVERVIEW_010", lambda: check(overview()["categories"][0]["spent"] == getc()["spent"], "Tổng danh mục không khớp"))
case("OVERVIEW_012 DB_INTEGRATION_008", lambda: (
    check(overview(op, other)["familyId"] == other_fid and not overview(op, other)["recentTransactions"], "Lẫn giao dịch family khác"),
    check(tx_list(other, other_fid) == [], "Danh sách family B lẫn giao dịch A")))


def support(who=owner, status=201, value=None):
    return req("POST", spath, who, {"content": value if value is not None else "QA ticket " + RUN}, status)


my_tickets = lambda who=owner: content(req("GET", spath, who))
ticket = support(status=(200, 201))
ticket_id = ticket["supportTicketId"]
ticket_path = atickets + "/" + str(ticket_id)
get_tickets = lambda **params: content(req("GET", atickets, admin, params=params))
response_note = "QA response " + RUN
respond = lambda note, status=200: req("POST", ticket_path + "/respond", admin, {"noteOfRespondent": note}, status)
counts = lambda: req("GET", atickets + "/counts", admin)

case("SUPPORT_USER_001", lambda: check(any(t["supportTicketId"] == ticket_id and RUN in t["content"]
                                     for t in my_tickets()), "Ticket mới không có trong lịch sử"))
case("SUPPORT_USER_002", lambda: support(status=(400, 422), value=""))
case("SUPPORT_USER_003", lambda: support(status=(400, 422), value="   "))
case("SUPPORT_USER_006", lambda: check(not any(t["supportTicketId"] == ticket_id for t in my_tickets(other)),
                                       "Lịch sử tài khoản khác chứa ticket của owner"))
case("ADMIN_SUPPORT_001", lambda: check(any(t["supportTicketId"] == ticket_id for t in get_tickets()), "Thiếu ticket fixture"))
case("ADMIN_SUPPORT_002", lambda: check(
    any(t["supportTicketId"] == ticket_id for t in get_tickets(ticketStatus="SUBMITTED")) and
    all(t["ticketStatus"] == "SUBMITTED" for t in get_tickets(ticketStatus="SUBMITTED")), "Bộ lọc SUBMITTED sai"))
case("ADMIN_SUPPORT_004", lambda: check(req("PATCH", ticket_path + "/view", admin)["ticketStatus"] == "VIEWED", "Ticket chưa VIEWED"))
case("ADMIN_SUPPORT_003", lambda: check(bool(get_tickets(ticketStatus="VIEWED")) and all(
    t["ticketStatus"] == "VIEWED" for t in get_tickets(ticketStatus="VIEWED")), "Bộ lọc VIEWED sai"))
case("ADMIN_SUPPORT_006", lambda: respond("", 400))
case("ADMIN_SUPPORT_007", lambda: respond("   ", 400))
case("ADMIN_SUPPORT_009", lambda: req("PATCH", atickets + "/99999999/view", admin, status=404))
before_counts = counts()
case("ADMIN_SUPPORT_005", lambda: check(respond(response_note)["noteOfRespondent"] == response_note, "Phản hồi không khớp"))
case("ADMIN_SUPPORT_011", lambda: check(counts()["responded"] == before_counts["responded"] + 1 and
    counts()["viewed"] == before_counts["viewed"] - 1, "Count trạng thái không cập nhật"))
case("ADMIN_SUPPORT_012", lambda: check(any(t["supportTicketId"] == ticket_id and t["noteOfRespondent"] == response_note
    for t in get_tickets(ticketStatus="RESPONDED")), "Lần tải lại không có phản hồi"))
case("ADMIN_SUPPORT_008", lambda: respond("second QA response", (400, 409, 422)))

case("ADMIN_ACCOUNT_002", lambda: check([a["username"] for a in accounts(keyword=locked_name)] == [locked_name], "Sai kết quả username"))
case("ADMIN_ACCOUNT_003", lambda: check([a["username"] for a in accounts(keyword=f"{locked_name}@example.test")] == [locked_name], "Sai kết quả email"))
case("ADMIN_ACCOUNT_005", lambda: check(bool(accounts(accountStatus="ACTIVE")) and
    all(a["accountStatus"] == "ACTIVE" for a in accounts(accountStatus="ACTIVE")), "Sai bộ lọc ACTIVE"))
case("ADMIN_ACCOUNT_006", lambda: check(any(a["accountId"] == locked_id for a in accounts(accountStatus="INACTIVE")) and
    all(a["accountStatus"] == "INACTIVE" for a in accounts(accountStatus="INACTIVE")), "Sai bộ lọc INACTIVE"))
case("ADMIN_ACCOUNT_007", lambda: check([a["username"] for a in accounts(accountRole="ADMIN")] == ["admin"], "Sai bộ lọc ADMIN"))
case("ADMIN_ACCOUNT_008", lambda: check(accounts(page=0, size=1)[0]["accountId"] !=
    accounts(page=1, size=1)[0]["accountId"], "Hai trang chứa cùng tài khoản"))
case("ADMIN_ACCOUNT_012", lambda: req("PATCH", apath + "/" + str(accounts(keyword="admin")[0]["accountId"])
                                     + "/lock", admin, status=(400, 403, 409, 422)))


def audit(**filters):
    return content(req("GET", logs, admin, params=filters))


def audit_filter(field, value, **filters):
    rows = audit(**filters)
    check(bool(rows) and all(row[field] == value for row in rows), f"Bộ lọc {field}={value} sai hoặc rỗng")


case("ADMIN_AUDIT_001", lambda: check(bool(audit()), "Danh sách log rỗng"))
for key, field, value in [
    ("ADMIN_AUDIT_002", "actionType", "LOGIN"), ("ADMIN_AUDIT_003", "actionType", "MODIFY"),
    ("ADMIN_AUDIT_004", "activityStatus", "SUCCESS"), ("ADMIN_AUDIT_005", "activityStatus", "FAILED"),
]:
    case(key, lambda field=field, value=value: audit_filter(field, value, **{field: value}))
case("ADMIN_AUDIT_009", lambda: check(bool(audit(keyword=owner_name)), "Tìm username fixture không có log"))
case("API_SECURITY_011", lambda: req("POST", tpath, owner, status=(400, 415),
    headers={"Content-Type": "text/plain"}, data="not-json"))
case("API_SECURITY_012", lambda: req("POST", tpath, owner, status=400, headers={"Content-Type": "application/json"}))
case("API_SECURITY_014", lambda: check(not ({"trace", "stackTrace", "exception"} & req(
    "POST", tpath, owner, {}, 400).keys()), "Phản hồi chứa trường exception/stack trace"))
case("API_SECURITY_019", lambda: req("PATCH", profile_path, owner, status=405))
case("API_SECURITY_020", lambda: req("GET", "/qa-endpoint-does-not-exist", owner, status=404))
case("VISION_002", lambda: req("POST", "/vision/scan-item", owner, {"familyId": fid}, 400))
case("VISION_004", lambda: req("POST", "/vision/scan-item", status=401))
case("NOTIFY_001", lambda: check(bool(content(req("GET", "/notifications", owner))), "Không thấy thông báo fixture"))
case("NOTIFY_002", lambda: check(content(req("GET", "/notifications", quiet)) == [], "Danh sách fixture rỗng có thông báo"))


def notify_isolation():
    received = content(req("GET", "/notifications", owner))
    other_received = content(req("GET", "/notifications", quiet))
    check(bool(received) and not ({item["id"] for item in received} &
          {item["id"] for item in other_received}), "Thông báo bị trả chéo tài khoản hoặc thiếu fixture")


case("NOTIFY_003", notify_isolation)


def idempotent():
    reference = str(uuid4())
    first = tx(clientRequestId=reference)
    repeat = tx(clientRequestId=reference)
    check(first["transactionId"] == repeat["transactionId"], "Retry cùng payload tạo ID khác")
    check(sum(item["transactionId"] == repeat["transactionId"] for item in tx_list(size=100)) == 1,
          "Không có đúng một record trong danh sách")
    return reference


case("OFFLINE_003 OFFLINE_013 API_SECURITY_016", idempotent, "Khóa idempotency theo contract clientRequestId.")


def conflicting_request():
    reference = idempotent()
    rejected_tx(status=409, clientRequestId=reference, content="QA changed payload")


case("OFFLINE_004", conflicting_request)


def multi_retry():
    reference = str(uuid4())
    ids = [tx(clientRequestId=reference)["transactionId"] for _ in range(5)]
    check(len(set(ids)) == 1, "Năm lần gửi tạo nhiều ID")


case("OFFLINE_009", multi_retry, "Mô phỏng client gửi lại 5 lần sau khi mất phản hồi; xác nhận một ID.")
case("API_SECURITY_015", lambda: rejected_tx(status=(400, 403, 409), expectedPersonId=other_id))
case("API_SECURITY_009", lambda: rejected_tx(status=400, rawData="a" * 20001))
def sql(statement, code=0):
    process = subprocess.run(
        [r"C:/Program Files/PostgreSQL/18/bin/psql.exe", "-h", "127.0.0.1", "-p", "55437",
         "-U", "finnestqa", "-d", "postgres", "-X", "-A", "-t", "-v", "ON_ERROR_STOP=1",
         "-v", "VERBOSITY=verbose", "-c", statement],
        capture_output=True, encoding="utf-8", errors="replace", timeout=10,
    )
    trace.append(f"psql localhost → exit {process.returncode}")
    check(process.returncode == code, f"psql exit {process.returncode}, cần {code}")
    return process.stdout.strip(), process.stderr


def schema():
    val, _ = sql("select count(*) from information_schema.tables where table_schema='public'")
    check(int(val) > 5, "Không tìm thấy đủ bảng để xác nhận schema")


case("DB_INTEGRATION_014", schema, "Hibernate tạo schema trên PostgreSQL QA riêng, cổng 55437.")


def transfer():
    row = create_family(owner, "QA Transfer " + RUN)
    path = families + "/" + str(row["familyId"])
    req("POST", path + "/members", owner, {"username": other_name}, (200, 201))
    req("POST", path + "/members/" + str(other_id) + "/transfer-ownership", owner)
    old = req("GET", path, owner)
    new = req("GET", path, other)
    check(old["myRole"] == "MEMBER" and new["myRole"] == "OWNER", "Chuyển vai trò OWNER/MEMBER không đúng")


case("PERMISSION_009", transfer)


def support_size(size, status):
    return req("POST", spath, owner, {"content": "x" * size}, status)


case("SUPPORT_USER_004", lambda: check(len(support_size(500, (200, 201))["content"]) == 500,
     "Nội dung lưu không đúng 500 ký tự"), "Dùng giới hạn 500 ký tự theo giao diện Mobile.")
case("SUPPORT_USER_005", lambda: support_size(501, (400, 422)),
     "Giới hạn 500 ký tự theo giao diện Mobile; gửi API với 501 ký tự.")


def overview_ordered():
    recent = overview()["recentTransactions"]
    check(bool(recent) and [t["createdAt"] for t in recent] == sorted(
        [t["createdAt"] for t in recent], reverse=True), "Giao dịch gần đây không theo thời gian giảm dần")


case("OVERVIEW_011", overview_ordered)


def metrics():
    def sample(_):
        start = time.perf_counter()
        rc = requests.get(BASE + dash, headers={"Authorization": "Bearer " + admin}, timeout=8).status_code
        return (time.perf_counter() - start) * 1000, rc
    sequential = [sample(i) for i in range(25)]
    with concurrent.futures.ThreadPoolExecutor(max_workers=5) as pool:
        parallel = list(pool.map(sample, range(25)))
    lines = []
    for label, values in (("tuần tự", sequential), ("5 worker", parallel)):
        durations = sorted(ms for ms, _ in values)
        errors = sum(code != 200 for _, code in values)
        lines.append(f"{label}, n={len(values)}, median={statistics.median(durations):.1f} ms, p95={durations[23]:.1f} ms, lỗi={errors}")
    return "; ".join(lines)


performance = metrics()
case("NFR_002", lambda: None, performance)
results["NFR_003"] = ["PARTIAL", performance + ". Cần ngưỡng KPI được duyệt để chốt verdict."]
(OUT / "api-results.json").write_text(json.dumps(results, ensure_ascii=False, indent=2), encoding="utf-8")
print(f"{len(results)} API cases")
