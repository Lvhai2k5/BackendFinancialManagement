# Kế hoạch thực hiện issue #3 — US002 Backend REST API

Issue: [US002: Xây dựng REST API cho Login, Register và Forgot Password](https://github.com/Lvhai2k5/BackendFinancialManagement/issues/3)  
Ngày rà soát: 2026-11-14

## Hiện trạng

Checkout đang ở nhánh `feature/US003`, HEAD `33655ee` (trước đó có `origin/develop` tại `050676f`). Working tree có thay đổi chưa commit ở `.env.example`, `pom.xml`, DTO/repository/service/entity/security và tài liệu này; chưa có thay đổi nào được commit. Safety stash `Codex safety stash before merging origin/develop` còn được giữ.

Issue có 6 nhóm task: gỡ Vaadin và file sinh tự động; cấu hình JWT/OTP/mail; API auth/user; API family/category; API transaction/notification; API admin. Tiêu chí chấp nhận thêm Swagger UI mô tả đủ endpoint. Kế hoạch dưới đây là checklist gap review theo code mới nhất, không giả định các task đều còn phải viết từ đầu.

### Rà soát UI Web/Mobile

- **Mobile** có màn hình và API client cho login/register/OTP/forgot/reset, hồ sơ, gửi ticket hỗ trợ, gia đình/thành viên/ngưỡng, giao dịch/duyệt/từ chối và danh sách thông báo. Các luồng chính của người dùng cuối đủ để nối với API trong issue.
- **Web** hiện là cổng admin: login/register/xác thực email và các màn dashboard, tài khoản, ticket hỗ trợ, audit log. Đủ cho nhóm API admin; chưa có portal Web cho profile, family, transaction hay notifications. Nếu tiêu chí đòi các luồng người dùng cuối trên Web thì cần thêm scope UI.
- Web API client gọi login/register/OTP/refresh/logout và các API admin. Mobile client gọi đúng các nhóm auth/user/family/transaction/notification. API auth của Web gửi refresh token trong body logout; backend hiện stateless nên bỏ qua body này và logout chỉ xóa token ở client.
- Kết luận: UI hiện có đủ cho các luồng theo issue trên Mobile và cho quản trị trên Web; chưa đủ nếu yêu cầu parity người dùng cuối trên Web. Trong scope issue hiện tại, tiếp tục hoàn thiện API và tài liệu, không tự mở rộng portal Web.

### Đã bắt đầu trong phiên 2026-11-14

- Sửa `.env.example`, bỏ 458 file Vaadin generated khỏi Git index và thêm ignore rule (file vật lý còn trên máy).
- Thêm cấu hình OpenAPI, nhóm/tag endpoint, mô tả operation và Bearer JWT cho các controller bảo vệ.
- Thêm giới hạn gửi lại OTP mặc định 60 giây và khóa OTP sau 5 lần nhập sai; các mức có thể cấu hình qua biến môi trường.
- Các thay đổi đã có trong source hiện tại. POM đã bỏ luôn thuộc tính Vaadin còn sót. Generated Vaadin hiện có 0 file được Git theo dõi.

### Hoàn thiện theo schema và test trong phiên 2026-11-15

- DDL được cung cấp xác nhận đã có `Transaction.clientRequestId`, unique `(createdPersonId, clientRequestId)`, `Transaction.createdAt`, `Family.inviteVersion` và các bảng cần thiết. Không thêm/chỉnh entity schema, migration hay chạy SQL trên DB gốc.
- Bổ sung DTO fields tùy chọn `clientRequestId`, `occurredAt`, `expectedPersonId`; `occurredAt` ánh xạ vào cột timestamp `createdAt` đang có.
- Thêm repository query lấy family từ category, khóa row Family cho request idempotency, và tìm transaction theo person/request ID.
- Service kiểm tra caller hiện tại có WRITE trước khi xử lý retry; request key trùng cùng payload trả giao dịch cũ kể cả category đã bị khóa; key trùng payload khác trả 409. Chỉ request có `clientRequestId` mới khóa Family row.
- Filter JWT từ chối account không tồn tại, INACTIVE hoặc pending activation. Bổ sung kiểm tra READ cho transaction/family detail và danh sách; không hiển thị notification từ family không có READ.
- Ghi audit vào bảng `ActivityLog` hiện có khi tạo/duyệt/từ chối transaction; không đổi schema.
- Maven `test-compile` thành công; 29 unit tests chạy bằng mock đạt, gồm test giới hạn OTP. Không chạy test khởi tạo Spring/DB vì `.env` có thể trỏ tới database thật và Docker daemon hiện không chạy.

| Nhóm | Đã có trong working tree | Việc còn phải hoàn thiện |
|---|---|---|
| Nền tảng | Spring MVC/JPA/Security/Mail/PostgreSQL, CI; Vaadin gỡ khỏi POM, generated files không còn tracked | Chưa có migration; `ddl-auto=update`; cần build/startup trên database test riêng và xác minh PostgreSQL version |
| Auth | Auth/JWT/OTP/mail; filter kiểm tra trạng thái account | OTP vẫn trong memory; logout chỉ xóa token client-side; cần HTTP test và quyết định shared OTP store nếu chạy nhiều instance |
| User | Profile và support-ticket API | Chưa có HTTP test cho validation, ownership và trạng thái ticket |
| Family | Family/category API, quyền READ/WRITE/APPROVAL, transfer/removal xoay inviteVersion; query lock dùng schema sẵn có | Cần DB integration/concurrency test cho join, transfer và category |
| Transaction | CRUD/list/detail/approve/reject; offline idempotency, expectedPersonId, audit | Cần PostgreSQL integration/concurrency test; full-suite test chưa chạy |
| Notification | Cảnh báo suy ra từ transaction/threshold; bỏ qua family không có READ | Không persistent/read-state; xác nhận có phù hợp UI yêu cầu |
| Admin | Dashboard, accounts, lock/unlock, support tickets và activity logs | Chưa có HTTP test cho role ADMIN, filter và pagination |
| Swagger và test | Swagger UI, tags, operation summaries, Bearer JWT; 29 unit test đạt | Chưa xác minh `/v3/api-docs` runtime hoặc full API coverage trên database test |

## Tính năng được ghi nhận cho issue #3

> Danh sách dưới đây mô tả chức năng trong source checkout `feature/US003` tại `33655ee` cộng với thay đổi chưa commit trong phiên hiện tại. Đây là bảng theo dõi phạm vi, không phải khẳng định ai là tác giả toàn bộ code. 29 unit tests đã đạt; chưa nghiệm thu runtime trên PostgreSQL.

| Nhóm | Chức năng hiện có trong source | Cách kiểm tra khi nghiệm thu |
|---|---|---|
| Auth/JWT/OTP | Đăng ký và OTP email, đăng nhập thường/Google, refresh, logout phía client, quên và đặt lại mật khẩu; cooldown gửi OTP 60 giây và tối đa 5 lần nhập sai | Gọi API auth theo chuỗi đăng ký → xác thực OTP → login → refresh → forgot/reset; kiểm tra OTP sai/hết hạn, gửi lại trước cooldown nhận 429, lần sai thứ 5 bị khóa mã; login bằng mật khẩu mới thành công |
| User/support | Đọc/cập nhật hồ sơ; tạo và liệt kê ticket của chính người dùng | Gọi `/api/v1/users/me` GET/PUT và `/api/v1/support-tickets` POST/GET; xác nhận user khác không thấy ticket của người thứ nhất |
| Family/category | Tạo/xem/list/join gia đình; thêm/xóa thành viên; sửa quyền; chuyển chủ hộ; tạo category, cập nhật ngưỡng, khóa/mở khóa | Dùng hai tài khoản; thử quyền Owner/Member, join trùng, chuyển Owner, xóa Owner cuối, và ngưỡng/category khóa |
| Transaction/notification | List và detail giao dịch; tạo, duyệt, từ chối; kiểm tra idempotency `clientRequestId`; cảnh báo theo ngưỡng | Tạo giao dịch dưới/trên ngưỡng; thử thiếu quyền, approve/reject lặp, retry cùng request ID; xác nhận cảnh báo ở `/api/v1/notifications` |
| Admin | Dashboard; tìm kiếm/phân trang account; lock/unlock; ticket counts, xem và trả lời ticket; tìm kiếm activity log | Gọi bằng ADMIN, sau đó thử cùng route bằng USER nhận 403; xác nhận khóa tài khoản khiến access token cũ không dùng được; kiểm tra trạng thái ticket và pagination/filter |
| Swagger | Swagger UI và OpenAPI groups/operation summaries; Bearer JWT cho route được bảo vệ | Mở `/swagger-ui.html`, kiểm tra route theo nhóm, xem schema request/response, thử Authorize bằng access token và gọi protected endpoint |

### Quy trình kiểm tra đề xuất

1. Tạo `.env` từ `.env.example`, cấu hình PostgreSQL và JWT secret dev; dùng PostgreSQL 16 như CI. Nếu kiểm tra OTP không SMTP, để trống `MAIL_USERNAME`/`MAIL_PASSWORD`, đặt `OTP_FIXED_CODE=123456` và lấy code từ log phát triển.
2. Chạy unit tests không DB: `.\mvnw.cmd -B -ntp '-Dtest=UseCasePermissionsTest,OtpServiceTest,AuthServiceImplGoogleLoginTest,GoogleTokenVerifierImplTest,VoiceParseServiceImplTest' test` (29 đạt trong phiên 2026-11-15).
3. Chạy full `verify` và API smoke test trên database test riêng được khôi phục từ schema/data fixture; không trỏ test vào DB gốc. Kiểm tra OpenAPI runtime và các status/response theo bảng trên. Phần này chưa thực hiện vì Docker daemon không chạy và `.env` có thể trỏ đến DB thật.
4. Trước khi đánh dấu issue hoàn thành, bổ sung/đảm bảo test tự động cho API HTTP (MockMvc), role/ownership, OTP cooldown/attempts, PostgreSQL và OpenAPI endpoint coverage. Bộ test hiện có chưa chứng minh đầy đủ toàn bộ acceptance criteria.

## Mốc 0. Chốt baseline và quyền sở hữu

**File liên quan**: working tree hiện tại, `.gitignore`, `.githooks/`, stash hiện có.

- Rà soát diff hiện tại và safety stash trước khi chuẩn bị commit; không xóa stash tự động.
- Nếu có thay đổi phát sinh, đối chiếu từng file với người tạo và tách phần thuộc US khác trước khi commit.
- Không stage `.env`, `run.log`, `target/` hay output sinh tự động.
- `src/main/frontend/generated/` là di sản Vaadin; thư mục không còn được Git theo dõi. File còn sót trên máy không nằm trong commit.

**Hoàn thành khi**: diff có owner, phạm vi và commit plan rõ ràng; checkout mới build được mà không có secret hoặc output build. Snapshot code gốc: `feature/US003` tại `33655ee`; các sửa đổi hiện tại chưa commit.

## Mốc 1. Hạ tầng, schema và CI/CD

**File liên quan**: `pom.xml`, `compose.yaml`, `.env.example`, `application.properties`, `.gitignore`, `src/main/frontend/generated/`, workflow GitHub.

- Thay `spring.jpa.hibernate.ddl-auto=update` bằng migration có version cho `Account`, `Person`, `Family`, `Membership`, `FinancialCategory`, `Transaction`, `SupportTicket` và `ActivityLog`.
- Cố định PostgreSQL version, cấu hình biến môi trường, healthcheck, port host rõ ràng và profile test.
- `.env.example` trước đó có `OTP_FIXED_CODE` dính với `SERVER_PORT` và lỗi mã hóa; working tree hiện đã tách dòng và bổ sung biến cấu hình OTP.
- 458 file generated Vaadin đã được gỡ khỏi Git; Vaadin đã bị gỡ khỏi `pom.xml`.
- CI hiện đã có Java 21, PostgreSQL 16, `verify` và coverage; kiểm tra workflow chạy sạch và cập nhật khi cần thay đổi.

**Kiểm thử**: database trống chạy migration, `docker compose up`, test Maven và workflow CI đều thành công.

## Mốc 2. Auth, JWT, OTP và audit

**File liên quan**: `AuthController`, `AuthServiceImpl`, `JwtService`, `JwtAuthenticationFilter`, `SecurityConfig`, `OtpService`, `MailService`, `ActivityAudit`.

- Kiểm tra contract tám route `/api/v1/auth/*` gồm register, login, refresh, logout, send và verify OTP, forgot và reset password.
- Chốt logout client-only như code hiện tại (endpoint trả 204, JWT stateless) hoặc lưu deny-list refresh token. Nếu lưu deny-list, bổ sung bảng và expiry.
- Đổi OTP từ memory sang shared storage nếu chạy nhiều instance hoặc cần giữ qua restart. Thêm resend cooldown, giới hạn thử sai và audit send/verify.
- Giữ rule token của account bị khóa bị filter từ chối. Rà soát CORS theo origin Web và Mobile.

**Kiểm thử**: MockMvc cho 201, 200, 400, 401, 403, 409. Test OTP hết hạn, dùng lại, sai nhiều lần, refresh token sai và token cũ của account bị khóa.

## Mốc 3. User và support ticket

**File liên quan**: `UserController`, `UserServiceImpl`, `UserRequests`, `SupportTicket`, `SupportTicketRepository`.

- Kiểm tra `GET` và `PUT /api/v1/users/me`, chuẩn hóa email, điện thoại và uniqueness không phân biệt hoa thường.
- Hoàn thiện `POST` và `GET /api/v1/support-tickets`. Ticket mới tạo `SUBMITTED`. `DRAFT` phải là nội bộ nếu không thêm API lưu nháp.
- Ghi audit khi sửa profile nếu activity log được dùng làm chứng cứ quản trị.

**Kiểm thử**: email trùng 409, payload sai 400, hai users không xem được ticket của nhau, ticket mới trả đúng status.

## Mốc 4. Family, thành viên và financial category

**File liên quan**: `FamilyController`, `FamilyServiceImpl`, `FamilyAccess`, `Family`, `Membership`, `FinancialCategory` và DTO/repository tương ứng.

- Xác nhận contract 12 route family/category. Chốt mã mời `#FN-<id>` và vai trò `inviteVersion`, bởi entity quay version nhưng join chỉ nhận mã family.
- Áp Owner toàn quyền, Member cần `READ`, `WRITE`, `APPROVAL` tại service theo `FamilyAccess`.
- Bảo đảm không xóa owner cuối, chuyển chủ hộ luôn còn đúng một Owner, quyền mặc định member mới được quyết định rõ.
- Kiểm tra create category, sửa ba ngưỡng, lock và unlock dưới transaction phù hợp.

**Kiểm thử**: join trùng, non-member, thiếu READ/WRITE, transfer owner, remove owner cuối, ngưỡng âm, category khóa và concurrent request.

## Mốc 5. Transaction và notification

**File liên quan**: `TransactionController`, `TransactionServiceImpl`, `TransactionRepository`, `NotificationServiceImpl`.

- Kiểm tra list giao dịch cho family được chọn và tất cả family caller có READ.
- Kiểm tra `expectedPersonId` và `clientRequestId`. Retry cùng payload trả giao dịch cũ, reuse key với payload khác trả 409.
- Kiểm tra approval threshold, transition pending sang approved hoặc rejected và quyền duyệt.
- Kiểm tra tự khóa category khi tổng expense approved chạm emergency threshold.
- Chốt notification suy ra mỗi lần đọc như hiện tại, hoặc lưu persistent nếu UI cần lịch sử và đã đọc.

**Kiểm thử**: offline retry, category khóa, thiếu WRITE/APPROVAL, approval lặp, warning/emergency threshold và concurrent create.

## Mốc 6. Admin, Swagger và nghiệm thu

**File liên quan**: `AdminController`, `AdminServiceImpl`, `AdminQueryRepository`, `AdminResponses`, `ActivityLog`.

- Kiểm tra role ADMIN cho dashboard, account, ticket, activity log và thống kê.
- Kiểm tra ticket đúng chuỗi `SUBMITTED → VIEWED → RESPONDED`, Admin không thấy `DRAFT`.
- Thêm OpenAPI metadata gồm title, version, bearer JWT, operation, request, response và error response. Dependency Swagger hiện có nhưng chưa mô tả endpoint.
- Tạo smoke collection dùng database test cho tất cả nhóm route.

**Kiểm thử**: USER bị 403 ở admin, lock account chặn token cũ, filter và pagination đúng, `/v3/api-docs` có mọi endpoint và Swagger Authorize được Bearer JWT.

## Thứ tự pull request

1. `chore(backend): establish reproducible database and CI`
2. `feat(auth): complete JWT OTP and authentication coverage`
3. `feat(user): complete profile and support tickets`
4. `feat(family): complete membership and category authorization`
5. `feat(transaction): enforce approval thresholds and notifications`
6. `feat(admin): document and verify administration APIs`

Mỗi PR chỉ chứa code của mốc, migration, test regression và Swagger liên quan. Chỉ tick acceptance khi PostgreSQL test chạy được và người phụ trách review.

