# Kế hoạch US010 — REST API cho Tổng quan

Issue: US010 — Xây dựng REST API cho Tổng quan (#12)  
Ngày rà soát: 2026-11-17  
Phạm vi: triển khai REST API và tích hợp Mobile theo các quyết định HAI đã chốt.

## Mục tiêu và tiêu chí từ issue

- Hiển thị tổng số dư, tổng thu và tổng chi của gia đình đang chọn.
- Hiển thị tiến độ chi tiêu theo danh mục.
- Hiển thị các giao dịch gần đây.
- Cho phép chuyển gia đình; thông báo rõ nếu người dùng không có quyền Xem.
- API chỉ tính giao dịch đã được duyệt.
- Có unit test cho phần tổng hợp.

## Hiện trạng đã rà soát

- Backend chưa có endpoint tổng quan cho người dùng; `/api/v1/admin/dashboard` là dashboard quản trị, không đáp ứng use case này.
- `FamilyController` có endpoint chi tiết gia đình; `FamilyServiceImpl.detailOf` hiện tính thu/chi APPROVED, số dư từ tổng `initialBalance + income - expense`, và tiến độ danh mục. Đây là dữ liệu nền có thể tái sử dụng, nhưng response chi tiết gia đình không có danh sách giao dịch gần đây hoặc bộ tổng hợp theo kỳ riêng.
- `TransactionController` có danh sách phân trang theo `familyId`; `TransactionRepository` hiện có query tổng theo loại và trạng thái nhưng chưa có query giới hạn giao dịch gần nhất.
- Mobile có màn Tổng quan (`overview_tab.dart`, `overview_dashboard.dart`) và model `OverviewSummary` tự tổng hợp từ giao dịch client đã tải. Cần thay nguồn tổng hợp bằng API để tránh thiếu dữ liệu do phân trang và thống nhất quy tắc với backend.
- `FamilyProvider` đã có gia đình đang chọn và xử lý quyền đọc khi tải chi tiết; có thể nối tổng quan theo `selectedFamilyId`.

## Thiết kế đề xuất

1. Thêm endpoint có JWT, đề xuất `GET /api/v1/families/{familyId}/overview`.
2. Kiểm tra gia đình tồn tại và membership có quyền `READ` qua `FamilyAccess`; không có quyền trả 403 theo contract hiện tại. UI hiển thị thông báo và không dùng dữ liệu cache của gia đình trước.
3. Thêm response chuyên biệt gồm `familyId`, `balance`, `income`, `expense`, `categories[]` (đã chi, ngân sách/initial balance, phần trăm sử dụng và trạng thái), `recentTransactions[]`.
4. Mọi tổng thu/chi, tiến độ danh mục và số dư chỉ tính giao dịch `APPROVED`; giao dịch `PENDING`, `REVIEW`, `DRAFT`, `REJECTED` bị loại. Số dư theo công thức hiện có: tổng `FinancialCategory.initialBalance` + thu đã duyệt − chi đã duyệt.
5. Query giao dịch gần đây lọc theo danh mục thuộc gia đình, sắp xếp `createdAt DESC` rồi `transactionId DESC` để thứ tự ổn định, giới hạn 10.
6. Tính tổng theo DB bằng aggregate queries hiện có/mới cần thiết; tránh nạp toàn bộ lịch sử giao dịch vào memory. Không đổi schema.
7. Mobile gọi endpoint khi tải/chuyển `selectedFamilyId`; loading/error/empty state rõ ràng; bỏ tính toán tổng hợp trùng lặp ở client sau khi API được nối.

## Kế hoạch thực hiện

1. HAI đã chốt: tổng thu/chi trên card Tổng quan tính toàn thời gian.
2. Tạo DTO response và service tổng hợp; tái sử dụng kiểm tra quyền gia đình, không gộp nghiệp vụ dashboard admin.
3. Bổ sung repository query aggregate và query recent transactions theo family/category.
4. Tạo controller/OpenAPI cho endpoint, chuẩn hóa lỗi `403`, `404`.
5. Nối API/model/provider vào màn Overview Mobile, dùng gia đình đang chọn và xử lý chuyển gia đình/không có quyền xem.
6. Thêm unit tests cho công thức tổng hợp, chỉ APPROVED, gia đình rỗng, giao dịch gần đây ổn định, thành viên có/không có READ, và không rò dữ liệu giữa hai gia đình.
7. Chạy test backend và kiểm tra analyzer/widget tests Mobile; thử API với dữ liệu test cô lập, không dùng DB gốc.

## Quyết định nghiệp vụ đã chốt

- Danh sách giao dịch gần đây: 10 giao dịch.
- Progress danh mục: tổng chi APPROVED toàn thời gian / `initialBalance` của danh mục (`limitAmount` ở Mobile). Ví dụ 1,2 triệu / 5 triệu = 24%.
- API response là JSON cho Flutter Mobile; không xây dựng Web UI.

## Giới hạn thay đổi

- Chỉ thêm truy vấn và DTO/service/controller cần thiết; không chỉnh schema, migration hoặc dữ liệu DB.
- Không thay đổi endpoint dashboard admin.
- Đã bắt đầu implementation `GET /api/v1/families/{familyId}/overview` và tích hợp màn Overview Mobile.
