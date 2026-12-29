import argparse
import json
from collections import Counter
from datetime import datetime
from pathlib import Path

from openpyxl import load_workbook
from openpyxl.styles import Alignment, Font, PatternFill

HERE = Path(__file__).parent
parser = argparse.ArgumentParser()
parser.add_argument("source", type=Path)
parser.add_argument("destination", type=Path)
args = parser.parse_args()
book = load_workbook(args.source)
results = {}
for layer in ("api", "db", "web", "mobile", "extra", "mock-web"):
    path = HERE / f"{layer}-results.json"
    if path.exists():
        for key, current in json.loads(path.read_text(encoding="utf-8")).items():
            previous = results.get(key)
            if previous and previous != current:
                combined = " | ".join(dict.fromkeys([previous[1], current[1]]))
                priority = {"BLOCKED": 0, "PARTIAL": 1, "PASS": 2, "FAIL": 3}
                result = max((previous[0], current[0]), key=priority.__getitem__)
                results[key] = [result, combined]
            else:
                results[key] = current

context = (HERE / "context.log").read_text(encoding="utf-16", errors="replace")
if "BUILD SUCCESS" in context and "Tests run: 1, Failures: 0, Errors: 0, Skipped: 0" in context:
    results["UT_BACKEND_CONTEXT_001"] = ["PASS",
        "Maven/JUnit contextLoads với PostgreSQL QA cổng 55437. 1 test, 0 failures, 0 errors, 0 skipped."]

events = [json.loads(line) for line in (HERE / "widget-live.log").read_text(
    encoding="utf-16").splitlines() if line.startswith("{")]
names = {event["test"]["id"]: event["test"]["name"]
         for event in events if event["type"] == "testStart"}
passed_widgets = {names[event["testID"]] for event in events if event["type"] == "testDone"
                  and event["result"] == "success" and not event["hidden"] and not event["skipped"]}


def widget(ids, fragment, details, status="PASS"):
    matches = [name for name in passed_widgets if fragment in name]
    if len(matches) != 1:
        return
    for key in ids.split():
        previous = results.get(key)
        line = f"Flutter fixture. Test «{matches[0]}» đã đạt. {details}"
        results[key] = [previous[0], previous[1] + " | " + line] if previous else [status, line]


widget("REG_003 REG_004", "Đăng ký báo lỗi từng ô", "Widget xác nhận lỗi tại trường bắt buộc và email sai định dạng.")
widget("REG_007 REG_008", "Đăng ký hợp lệ chuẩn hóa", "Kiểm tra lỗi xác nhận mật khẩu, sửa hợp lệ và mở màn OTP. Luồng OTP backend được chạy trong REG_009.")
widget("TRANS_QUERY_003 TRANS_QUERY_005", "Giao dịch giữ bốn phương thức", "Lọc loại Chi tiêu và khoảng ngày fixture, kiểm tra giao dịch ngoài bộ lọc bị ẩn.")
widget("TRANS_QUERY_004", "Giao dịch giữ bốn phương thức", "Dùng tìm kiếm tên danh mục và kiểm tra danh sách fixture chỉ hiển thị các mục khớp.")
widget("OVERVIEW_003 OVERVIEW_004 OVERVIEW_008 OVERVIEW_009", "Tính đúng gia đình, trạng thái",
       "Kiểm tổng thu/chi duyệt trong kỳ và bao gồm đầu/cuối kỳ, bỏ ngoài kỳ.")
widget("OVERVIEW_007", "Kỳ nhanh lọc đúng", "Chọn Tháng trước, mở báo cáo và đối chiếu giao dịch đúng kỳ.")
widget("OVERVIEW_006", "Kỳ nhanh lọc đúng", "Test thao tác được với nút Tháng này; assertion chi tiết trong case gốc thực hiện sau khi chọn Tháng trước.", "PARTIAL")
widget("OFFLINE_001 OFFLINE_002 OFFLINE_006 OFFLINE_008", "Bản ghi vẫn còn khi mở lại",
       "Provider dùng storage mock, tạo khi mất mạng, đọc lại queue theo tài khoản và đồng bộ khi API hoạt động.")
widget("OFFLINE_007", "Bản ghi vẫn còn khi mở lại", "Đã kiểm tra đổi phiên và cô lập queue theo tài khoản bằng mock.", "PARTIAL")
widget("OFFLINE_010", "Giao dịch bị thu hồi quyền Ghi", "Mock HTTP 403, giữ lỗi cho người dùng và không tự gửi lặp.")
widget("VOICE_010", "lỗi API được chuyển thành", "Mock API lỗi, provider trả lỗi có kiểm soát và không sinh kết quả.")
widget("VOICE_004", "trường null được giữ null", "Đã kiểm tra client giữ amount null từ fixture. Còn cần thử câu nói thiếu số tiền qua provider thật.", "PARTIAL")
widget("VOICE_008", "form Nhập thủ công được điền", "Đã kiểm tra form điền gợi ý. Còn cần chỉnh rồi đối chiếu request thực tế.", "PARTIAL")
widget("VISION_008", "maps backend OCR response", "Flutter đọc đúng schema fixture. Chưa có ảnh và kết quả upstream để đối chiếu.", "PARTIAL")
widget("NFR_014", "Welcome và chính sách không tràn", "Widget test màn hình nhỏ và chữ lớn. LDPlayer Android 15 có ca khởi động riêng; chưa có ma trận thiết bị/permission.", "PARTIAL")

if results.get("WEB_E2E_010", [None])[0] == "PASS":
    results["AUTH_017"] = ["PASS", results["WEB_E2E_010"][1]]
if results.get("WEB_E2E_001", [None])[0] == "PASS" and results.get("WEB_E2E_003", [None])[0] == "PASS":
    mobile_login = results.get("MOBILE_E2E_002", [None])[0]
    results["AUTH_001"] = [
        "PASS" if mobile_login == "PASS" else "PARTIAL",
        "Vercel/Render trả HTTP 200 cho ADMIN và USER, vào đúng trang theo role. "
        + ("Mobile vào được màn chính." if mobile_login == "PASS" else "Ca Mobile chưa vào màn chính trên LDPlayer."),
    ]

ai_log = HERE / "ai-unit.log"
ai_verified = ai_log.exists() and "Tests run: 28, Failures: 0, Errors: 0, Skipped: 0" in ai_log.read_text(
    encoding="utf-16", errors="replace")
if ai_verified:
    for key, status, detail in [
        ("VOICE_003", "PARTIAL", "VoiceParseService xử lý câu đầy đủ khi provider trả fixture, assert loại, số tiền, nội dung và danh mục. Chưa đo provider thật."),
        ("VOICE_004", "PARTIAL", "VoiceParseService giữ số tiền null. Flutter đọc null. Chưa xác nhận màn yêu cầu bổ sung với câu nói thật."),
        ("VOICE_005", "PARTIAL", "VoiceParseService loại bỏ số tiền âm hoặc vượt giới hạn trong fixture. Chưa chạy câu nói sai định dạng với provider thật."),
        ("VOICE_006", "PASS", "VoiceParseService ánh xạ cả INCOME và EXPENSE từ fixture provider và đối chiếu gợi ý."),
        ("VOICE_007", "PASS", "VoiceParseService xác nhận danh mục hợp lệ, bỏ ID không thuộc tổ ấm hoặc đã khóa."),
        ("VISION_001", "PARTIAL", "VisionScanService nhận fixture image/jpeg, gọi provider mock và trả các trường của Parsed. Chưa chạy ảnh thật qua Render."),
        ("VISION_003", "PARTIAL", "ReceiptOcrService từ chối tệp quá cỡ hoặc không hỗ trợ trước OCR. Chưa kiểm tra payload hỏng qua HTTP."),
        ("VISION_005", "PASS", "VisionScanService trả FORBIDDEN khi thành viên thiếu quyền và không gọi provider. ReceiptOcrService cũng kiểm tra quyền."),
        ("VISION_006", "PARTIAL", "Mock lỗi provider và OCR unavailable cho kết quả fallback/lỗi có kiểm soát. Chưa ép timeout provider thật."),
        ("VISION_007", "PASS", "VisionScanService nhận dữ liệu không phải JSON từ provider mock và ném BAD_GATEWAY có kiểm soát."),
        ("NFR_006", "PARTIAL", "Mock Groq/Gemini xác nhận fallback và lỗi do OCR unavailable. Chưa đo timeout hoặc retry của provider thật."),
    ]:
        previous = results.get(key)
        line = "JUnit / fixture provider. " + detail
        results[key] = [status, previous[1] + " | " + line if previous else line]

blocked_groups = {
    "AUTH": "Cần phiên hết hạn thực tế hoặc kiểm tra vòng đời token đầy đủ trên client.",
    "REG": "Cần fixture mô phỏng thời gian sống OTP hoặc bước giao diện tương ứng.",
    "PROFILE": "Cần phiên hết hạn hoặc bước xác minh riêng cho hồ sơ.",
    "FAMILY": "Cần fixture mã mời có trạng thái/hạn dùng theo thiết kế nghiệp vụ.",
    "PERMISSION": "Cần fixture xác thực hoặc trạng thái quyền riêng cho ca này.",
    "CATEGORY": "Cần ngưỡng tối đa được xác nhận trong đặc tả nghiệp vụ.",
    "TRANS_QUERY": "Cần dữ liệu có nhiều loại/danh mục/ngày và thao tác lọc UI tương ứng.",
    "APPROVAL": "Cần làm rõ endpoint nhận trạng thái quyết định trong request; API đã kiểm thử dùng route approve/reject riêng.",
    "OFFLINE": "Cần fixture nhiều giao dịch và điều khiển điều kiện mạng hoặc HTTP lỗi trên Android.",
    "NOTIFY": "Cần điều khiển kết nối mạng hoặc fixture phát thông báo trên app đang mở.",
    "SUPPORT_USER": "Cần phiên hết hạn hoặc ticket thuộc một tài khoản QA khác để kiểm thử luồng chi tiết.",
    "VOICE": "Cần mẫu audio/transcript có đáp án, microphone LDPlayer hoặc dịch vụ AI hoạt động, tùy ca.",
    "VISION": "Cần ảnh fixture có đáp án hoặc upstream stub điều khiển được thành công, timeout và dữ liệu lỗi.",
    "ADMIN_AUTH": "Cần phiên hết hạn hoặc fixture quyền theo ca trên triển khai Web.",
    "ADMIN_DASH": "Cần dữ liệu dashboard rỗng, trạng thái lỗi hoặc fixture count tương ứng.",
    "ADMIN_ACCOUNT": "Cần ca thao tác UI tương ứng và tài khoản disposable được phép khóa/mở trên Render.",
    "ADMIN_SUPPORT": "Cần ticket fixture được phép cập nhật hoặc fixture lỗi hiển thị trên Web.",
    "ADMIN_AUDIT": "Cần dữ liệu log có timestamp và kiểm tra từng bộ lọc ngày trên Web/API.",
    "API_SECURITY": "Cần fixture hoặc ca kiểm thử an toàn được thiết kế riêng theo hợp đồng API.",
    "DB_INTEGRATION": "Cần quy tắc cập nhật đồng thời được xác nhận và fixture hai phiên cập nhật.",
    "MOBILE_E2E": "Cần thực hiện thao tác tương ứng trên LDPlayer với dữ liệu QA được phép ghi.",
    "WEB_E2E": "Cần tài khoản hoặc ticket disposable được phép cập nhật trên Render.",
    "NFR": "Cần KPI và fixture hoặc kế hoạch đo được xác nhận cho chỉ tiêu này.",
}

statuses = Counter()
tracked = []
colors = {
    "PASS": ("E2F0D9", "235126"),
    "FAIL": ("FCE8E6", "9C1C1C"),
    "PARTIAL": ("FFF2CC", "775500"),
    "UNEXECUTED": ("E7EDF5", "415C78"),
    "BLOCKED": ("E7EDF5", "415C78"),
}

for name in ("TC unit", "TC còn lại"):
    sheet = book[name]
    for row in range(4, sheet.max_row + 1):
        key = sheet.cell(row, 1).value
        original = sheet.cell(row, 8).value or ""
        if not key or not original.startswith("UNEXECUTED"):
            continue
        if key in results:
            status, actual = results[key]
            sheet.cell(row, 8, status)
        else:
            group = key.rsplit("_", 1)[0]
            status = "UNEXECUTED"
            actual = blocked_groups.get(group, "Chưa có kết quả chạy tự động tương ứng.")
        sheet.cell(row, 7, actual)
        fill, fg = colors[status]
        sheet.cell(row, 8).fill = PatternFill("solid", fgColor=fill)
        sheet.cell(row, 8).font = Font(name="Calibri", bold=True, color=fg, size=10)
        sheet.row_dimensions[row].height = max(sheet.row_dimensions[row].height or 15,
                                                min(145, 16 * (1 + len(actual) // 40)))
        statuses[status] += 1
        tracked.append((key, status, actual))

worksheet_cases = book["TC còn lại"]
manual = Counter(status for key, status, _ in tracked if key != "UT_BACKEND_CONTEXT_001")
worksheet_cases["A1"] = "Kết quả kiểm thử bổ sung · " + " · ".join(f"{s} {n}" for s, n in manual.items())
if results.get("UT_BACKEND_CONTEXT_001", [None])[0] == "PASS":
    book["TC unit"]["A1"] = "Test case unit/widget (108 PASS, gồm Spring context trên PostgreSQL QA)"

summary = book.create_sheet("Tổng hợp auto", 0)
summary.append(["Kết quả chạy bổ sung", datetime.now().strftime("%d/%m/%Y %H:%M")])
summary.append(["Phạm vi", "289 ca ở TC còn lại và 1 ca Spring context ở TC unit. Các kết quả lịch sử giữ nguyên."])
summary.append(["Đích Web", "https://finnest-web.vercel.app/ qua Chrome/Playwright; backend Render đã phản hồi."])
if (HERE / "mock-web-results.json").exists():
    summary.append(["Web fixture", "Playwright can thiệp request API cho ca thay đổi trạng thái hoặc mô phỏng lỗi. Các ca E2E này chưa ghi vào dữ liệu Render."])
summary.append(["Đích Mobile", "LDPlayer 9 / Android 15; APK release có sẵn ngày 13/12/2026."])
summary.append(["API và dữ liệu", "Backend localhost, PostgreSQL 18 fixture riêng; PostgreSQL cổng 55437."])
summary.append(["Flutter chạy lại", f"{len(passed_widgets)} test unit/widget đạt trong lần chạy. Các dòng liên quan nêu rõ mức fixture."])
if ai_verified:
    summary.append(["JUnit chạy lại", "28 test AI/OCR/OTP dùng fixture đạt. Spring context chạy riêng với DB QA."])
summary.append(["Cách đọc", "PASS hoặc FAIL theo quan sát; PARTIAL đã kiểm tra một phần; UNEXECUTED chưa chạy. Một vài ca chia sẻ phép đo nhưng có ID riêng."])
for status in ("PASS", "FAIL", "PARTIAL", "BLOCKED", "UNEXECUTED"):
    if statuses[status]:
        summary.append([status, statuses[status]])
summary.append([])
summary.append(["Ca cần xem lại", "Kết quả", "Quan sát"])
header = summary.max_row
for key, status, actual in tracked:
    if status in ("FAIL", "PARTIAL", "BLOCKED"):
        summary.append([key, status, actual])
        fill, fg = colors[status]
        summary.cell(summary.max_row, 2).fill = PatternFill("solid", fgColor=fill)
        summary.cell(summary.max_row, 2).font = Font(color=fg, bold=True)
        summary.row_dimensions[summary.max_row].height = min(100, max(28, 16 * (1 + len(actual) // 100)))

for index in (1, header):
    for cell in summary[index]:
        cell.fill = PatternFill("solid", fgColor="173653")
        cell.font = Font(name="Calibri", bold=True, color="FFFFFF")
summary.column_dimensions["A"].width = 33
summary.column_dimensions["B"].width = 55
summary.column_dimensions["C"].width = 112
summary.freeze_panes = f"A{header + 1}"
summary.auto_filter.ref = f"A{header}:C{summary.max_row}"
for row in summary.iter_rows(min_row=2):
    for cell in row:
        cell.alignment = Alignment(wrap_text=True, vertical="top")
    if row[0].row < header and isinstance(row[1].value, str):
        summary.row_dimensions[row[0].row].height = 34
assert len(tracked) == 290, len(tracked)
args.destination.parent.mkdir(parents=True, exist_ok=True)
book.save(args.destination)

verified = load_workbook(args.destination, read_only=True)
assert "Tổng hợp auto" in verified.sheetnames
for sheet in ("TC auto", "TC unit"):
    original_sheet = load_workbook(args.source, read_only=True)[sheet]
    for old, new in zip(original_sheet.iter_rows(min_row=4, values_only=True),
                        verified[sheet].iter_rows(min_row=4, values_only=True)):
        if old[7] == "PASS":
            assert old == new, old[0]
print(json.dumps(dict(statuses), ensure_ascii=False))
