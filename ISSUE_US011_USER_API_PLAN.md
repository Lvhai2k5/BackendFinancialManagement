# Kế hoạch US011 — REST API cho Người dùng

Issue: **US011 — Xây dựng REST API cho Người dùng (#13)**  
Ngày rà soát: **2026-11-22**  
Phạm vi: API phục vụ màn Người dùng Mobile US013; không triển khai Web UI. Kế hoạch ban đầu; đang triển khai trên nhánh `feature/US011`.

## Mục tiêu và tiêu chí từ issue

- API xem/cập nhật hồ sơ.
- API đổi mật khẩu.
- API tạo/xem yêu cầu hỗ trợ.
- Unit test cho nghiệp vụ.

## Đã triển khai trong phiên 2026-11-22

- Email không còn được cập nhật qua profile; tương thích client cũ bằng cách chỉ chấp nhận email trùng email hiện tại. API profile cập nhật tên/số điện thoại.
- Thêm `PUT /api/v1/users/me/password`, xác minh mật khẩu hiện tại và lưu hash mới.
- Thêm `POST /api/v1/users/me/avatar` (multipart field `avatar`), giới hạn 5 MiB, nhận diện signature ảnh phổ biến, upload Cloudinary theo delivery type `authenticated`; DB giữ public ID/version/format, API trả URL ký bởi Backend. Avatar dùng một public ID cố định cho từng user và overwrite khi thay ảnh. Storage mặc định disabled đến khi cấu hình `CLOUDINARY_URL` và bật `AVATAR_STORAGE_ENABLED`.
- Thêm `createdAt` vào SupportTicketResponse và unit tests cho email bất biến, đổi mật khẩu đúng/sai, giới hạn dung lượng.
- Kiểm chứng trước khi đổi provider: Maven compile đạt; toàn bộ Backend suite 36/36 đạt, trong đó `UserServiceImplTest` 4/4. Sau khi chuyển Cloudinary, thêm test tạo signed URL nhưng chưa xác minh chạy được trong phiên hiện tại (Maven Wrapper không trả output sau hơn 30 giây); chưa kiểm tra Cloudinary thật do chưa có credential, chưa thêm MockMvc/security tests.

## Baseline đã có

- `UserController` đã bảo vệ bằng JWT và có `GET /api/v1/users/me`, `PUT /api/v1/users/me`, `POST /api/v1/support-tickets`, `GET /api/v1/support-tickets`.
- `UserServiceImpl` lấy person hiện tại từ `CurrentUser`; hiện cập nhật tên/phone/email và chặn email trùng. Theo quyết định của THAO, US011/US013 sẽ không cho đổi email; API hồ sơ cần giữ email hiện tại bất biến. Service tạo ticket ở trạng thái `SUBMITTED`; danh sách ticket lọc `createdPersonId` của user hiện tại và sắp ID giảm dần.
- `UserResponse` có avatar, nhưng `UserRequests.UpdateProfile` không nhận avatar và `Person.avatar` chưa có luồng upload/storage.
- `SupportTicketResponse` hiện chỉ có id, content, status, noteOfRespondent; entity có `createdAt` nhưng response không trả thời gian.
- Chưa thấy `UserServiceImplTest`/test controller cho hồ sơ hoặc ticket. Có test auth/OTP khác, nhưng không thay cho test nghiệp vụ User API.
- Đổi mật khẩu hiện chỉ qua `POST /api/v1/auth/forgot-password` + OTP + `POST /api/v1/auth/reset-password`; chưa có endpoint đổi mật khẩu dành cho user đã xác thực. `Account.changePassword()` và `PasswordEncoder` đã có thể tái sử dụng.
- Admin đã xem/đánh dấu ticket `VIEWED` và trả lời, entity có trạng thái `SUBMITTED`, `VIEWED`, `RESPONDED`; API người dùng có thể theo dõi vòng đời này.

## Kế hoạch Backend

1. **Ổn định contract hồ sơ.** Giữ GET/PUT hiện có và response `UserResponse`. Email immutable trong US011/US013; DTO update chỉ cập nhật tên/phone. Nếu cần tương thích client cũ còn gửi email, chỉ chấp nhận giá trị trùng email hiện tại hoặc bỏ qua field; tuyệt đối không lưu email mới.
2. **Avatar.** Thêm API upload multipart có JWT, đề xuất `POST /api/v1/users/me/avatar` với field `avatar`. Mobile chọn ảnh từ thiết bị và chỉ giới hạn dung lượng (đề xuất ban đầu tối đa 5 MiB; không ép crop/giới hạn độ phân giải). Backend cần xác minh content thực sự là ảnh và byte count, sinh object key phía server, chỉ cập nhật avatar cho `CurrentUser`; không tin tên file/MIME client gửi. Lưu file ngoài DB và persist key/URL trong `Person.avatar`; không nhận base64 vào cột DB.
3. **Đổi mật khẩu phiên đăng nhập.** Thêm endpoint được JWT bảo vệ, đề xuất `PUT /api/v1/users/me/password` và request `{currentPassword, newPassword}`. Kiểm tra password hiện tại bằng `PasswordEncoder.matches`, validate chính sách mới, lưu hash bằng encoder; phản hồi không tiết lộ hash. Không thay luồng quên mật khẩu OTP hiện tại.
4. **Ticket hỗ trợ.** Giữ POST và GET hiện có; xác nhận GET chỉ trả ticket của principal hiện tại. Mở rộng response thêm `createdAt` để Mobile hiển thị lịch sử. Giữ trạng thái và note phản hồi do Admin cập nhật. Giữ tương thích ticket cũ có content gộp từ Mobile. Không thay đổi workflow Admin nếu không cần.
5. **Validation/HTTP contract.** Chuẩn hóa lỗi 400 cho input sai, 401 khi thiếu/invalid JWT, 403 nếu thao tác đụng user khác, 404 khi principal/person không tồn tại, 409 khi email trùng (nếu vẫn cho đổi email). Ghi rõ multipart field, MIME, size, response URL trong OpenAPI.
6. **Tests.** Service/unit test cho profile update/email conflict, upload avatar chỉ đổi đúng principal, file không hợp lệ/quá lớn, đổi password đúng/sai mật khẩu hiện tại và hash mới, ticket tạo SUBMITTED, list user A không lộ ticket B và giữ đúng thứ tự/status/reply/createdAt. Thêm MockMvc/security tests cho JWT, ownership, validation và status HTTP; test storage bằng adapter/fake, không dùng cloud thật.

## Quyết định lưu avatar

- CI Backend deploy qua Render. Render mặc định dùng filesystem ephemeral, vì vậy không lưu avatar trong thư mục container.
- THAO chọn Cloudinary; không cấu hình hoặc sử dụng Cloudflare R2. Backend dùng `AvatarStorage` để upload qua Java SDK, upload server-side có xác thực, và lưu ID/version/format của Cloudinary trong `Person.avatar`. Ảnh dùng delivery type authenticated; API ký delivery URL phía Backend để không để lộ API secret trong Mobile.
- Không lưu ảnh trên filesystem Render vì filesystem mặc định ephemeral.
- **Email đã chốt:** không cho user đổi email trong US011/US013. Test phải xác nhận PUT hồ sơ không đổi email ngay cả khi payload cũ chứa email khác.
- **Password contract:** đã chốt authenticated change-password endpoint với current password; OTP reset tiếp tục là đường quên mật khẩu.
- **Support fields:** issue chỉ yêu cầu tạo/xem. Hiện title/family/issue nằm chung trong `content`; nên giữ contract tương thích, chỉ thêm `createdAt` cho history. Các field có cấu trúc/search ở Admin có thể tách thành issue khác nếu cần.

## Thứ tự và hoàn thành

1. Provider Cloudinary, giới hạn 5 MiB và password contract đã được chọn.
2. Đã bổ sung DTO/service/controller/storage abstraction cho các gap; giữ API ticket hiện có.
3. Viết service tests; MockMvc/security tests và cập nhật OpenAPI còn lại.
4. Mobile US013 đã nối API; xác minh upload thật chờ Cloudinary credential/môi trường test.

**Hoàn thành khi:** profile API trả dữ liệu nhất quán sau cập nhật; avatar URL tồn tại bền vững và chỉ chủ sở hữu cập nhật được; change-password chỉ thành công với mật khẩu hiện tại đúng; user chỉ xem ticket của mình với status/reply/time; tests và OpenAPI đạt.

## File dự kiến

- `controller/UserController.java`, `controller/AuthController.java` nếu thống nhất route khác
- `dto/request/UserRequests.java`, `dto/response/UserResponse.java`, `dto/response/SupportTicketResponse.java`
- `service/UserService.java`, `service/impl/UserServiceImpl.java`, adapter/service avatar storage
- `entity/Person.java`, `repository/SupportTicketRepository.java` chỉ khi hợp đồng/persistence yêu cầu
- `src/test/java/.../service/impl/UserServiceImplTest.java` và controller/security test

