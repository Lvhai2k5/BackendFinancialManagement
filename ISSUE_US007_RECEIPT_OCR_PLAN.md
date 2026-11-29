# Kế hoạch US007 — REST API tạo giao dịch bằng OCR hóa đơn (#9)

Ngày rà soát: 2026-11-24  
Repo: `Backend/Backend/FinanceManagement`  
Issue liên quan: US009 Mobile #12; kế hoạch phối hợp tại `Frontend-Mobile/ISSUE_US009_RECEIPT_OCR_PLAN.md`.

## Mục tiêu và tiêu chí

Backend nhận ảnh hóa đơn, trích xuất nội dung/số tiền để Mobile điền form; người dùng xác nhận và chỉnh trước khi tạo giao dịch. Dữ liệu OCR gốc (`rawData`) được lưu cùng giao dịch; ảnh lỗi/mờ/không đọc được phải có lỗi có thể xử lý.

## Hiện trạng source

- Đã có `GeminiClient.generateJsonFromImage()` và cấu hình Gemini chỉ dùng ở Backend.
- `POST /api/v1/vision/scan-item` nhận ảnh JSON base64, chỉ JPEG/PNG/WebP, giới hạn `imageBase64` 6.000.000 ký tự; `VisionScanServiceImpl` kiểm tra membership/quyền ghi và chỉ gợi ý món đồ/danh mục. Đây không phải OCR hóa đơn.
- Có service/test cho scan item, chưa có endpoint/service/test scan receipt.
- `Transaction.rawData` đã tồn tại dưới dạng text column; không cần thêm cột DB cho tiêu chí này.
- `TransactionRequests.Create` chưa nhận `rawData`; `TransactionServiceImpl.create()` hiện luôn gán `rawData=request.content()`. Vì vậy muốn lưu OCR raw text cần mở rộng request/service.
- Backend tạo giao dịch có quyền, category-lock, threshold approval và idempotency qua `clientRequestId`; cần giữ nguyên các kiểm tra này.

## Contract đề xuất

### Quyết định đã được THAO chấp thuận

- Giới hạn file ảnh gốc tối đa **5 MiB**, dùng multipart để giới hạn đúng byte file và tránh phình base64; hỗ trợ JPEG/PNG/WebP.
- `rawData` là văn bản OCR gốc trả về từ Gemini, không phải ảnh hay JSON. Cột `Transaction.rawData` hiện có sẽ lưu nội dung này; ảnh chỉ xử lý trong request, không persist.
- OCR chỉ là gợi ý xác suất: không tạo giao dịch ở endpoint scan; nội dung/số tiền được chỉnh ở form và chỉ lưu sau thao tác xác nhận của người dùng.
- Phạm vi là đồ án/demo: có thông báo ngắn rằng ảnh được gửi lên để nhận diện, không triển khai consent ledger hay hệ thống retention riêng. Dữ liệu thử nghiệm dùng hóa đơn mẫu, không đưa hóa đơn cá nhân thật vào demo.

### OCR endpoint

`POST /api/v1/vision/scan-receipt` (JWT, `multipart/form-data`):

```json
{
  "familyId": "12",
  "receipt": "<file: image/jpeg>"
}
```

Giới hạn đã chốt: file tối đa 5 MiB; JPEG/PNG/WebP; kiểm tra kích thước thật, MIME cho phép và chữ ký file. Chỉ thành viên có quyền `WRITE` trong family mới gọi được. Không lưu bytes ảnh lên Backend/DB; Gemini nhận ảnh để trích xuất.

Response đề xuất (gợi ý, không tạo giao dịch):

```json
{
  "transactionType": "EXPENSE",
  "amount": 125000,
  "content": "Cửa hàng ABC - hóa đơn mua hàng",
  "financialCategoryId": 10,
  "categoryName": "Ăn uống",
  "rawData": "CỬA HÀNG ABC\\n...\\nTỔNG CỘNG 125.000 đ"
}
```

`amount`/`content`/category có thể null khi không chắc chắn; `rawData` là văn bản OCR gốc đã trích xuất, không phải ảnh hay JSON đoán. Category chỉ nhận ID thuộc family đang chọn và đang ACTIVE. Mọi field là gợi ý cho form; không tự tạo giao dịch ở endpoint scan.

### Tạo giao dịch

- Bổ sung `rawData` optional vào `TransactionRequests.Create`, validate giới hạn độ dài hợp lý.
- Persist `rawData` vào cột `Transaction.rawData`; nếu request không gửi thì giữ hành vi hiện tại (rawData = content) để không phá client cũ.
- Không cần sửa schema DB vì cột đã có.
- Nếu giao dịch được lưu offline/queue ở Mobile, phải truyền `rawData` cùng payload và idempotency retry; Backend chỉ nhận khi sync.

## Task Backend

1. Chốt JSON contract/giới hạn ảnh với US009 Mobile; không đụng endpoint `scan-item`.
2. Thêm request/response DTO, endpoint authenticated và service OCR receipt dùng `GeminiClient` đã có.
3. Viết prompt/schema cấu trúc rõ: merchant/summary, total amount, optional date/category, raw OCR text; không suy diễn số tiền nếu mờ/không có tổng; xử lý hóa đơn có nhiều subtotal/discount/tax ưu tiên tổng thanh toán cuối.
4. Kiểm tra family/quyền WRITE, mime, byte size, file signature, base64 decode; category phải thuộc family/ACTIVE. Chuẩn hóa số tiền decimal và giới hạn business.
5. Chuẩn hóa lỗi: ảnh sai/quá lớn 400 hoặc 413; không đọc được 422/400 kèm thông điệp rõ và hướng nhập thủ công; Gemini timeout/quota/upstream giữ mapping lỗi thống nhất hiện có (429/502/503); không log ảnh, base64 hoặc API key.
6. Mở rộng create transaction nhận rawData optional, giữ quyền, locked category, approval, `clientRequestId` behavior hiện có.
7. Unit tests: file/mime/size/signature; permission và family isolation; parse total/description/category; null/malformed/ambiguous result; lỗi Gemini; rawData persisted và legacy request fallback; idempotent retry. Thêm controller validation/security tests nếu theo convention endpoint.

## Rủi ro/điểm cần xử lý

- Vì đây là bản demo đồ án, chỉ dùng hóa đơn mẫu; UI có một câu ngắn thông báo ảnh được gửi đi nhận diện. Không log ảnh/base64 ở Backend.
- Gemini là nhận diện xác suất; không coi kết quả là dữ liệu đã xác nhận. Form xác nhận người dùng vẫn bắt buộc trước API tạo transaction.

## Hoàn thành khi

Ảnh hợp lệ trả về gợi ý phù hợp; ảnh mờ/sai định dạng có lỗi rõ; quyền family được kiểm tra; Mobile có thể sửa gợi ý trước submit; transaction lưu nội dung đã sửa cùng raw OCR text vào cột hiện có; manual/voice/offline flows cũ không hỏng; tests Backend đạt.

## Triển khai ngày 24/11/2026

- Đã thêm `POST /api/v1/vision/scan-receipt` multipart, OCR service/response và kiểm tra family WRITE, giới hạn 5 MiB, chữ ký/MIME JPEG/PNG/WebP, category ACTIVE và kết quả parse.
- Multipart bị Spring chặn trước service khi vượt giới hạn được chuyển thành HTTP 413 với thông báo 5 MiB, không rơi vào lỗi 500 chung.
- `TransactionRequests.Create.rawData` là optional ở cuối record để giữ nguyên thứ tự các tham số Java hiện tại; TransactionService lưu OCR text hoặc tiếp tục fallback về content cho client cũ. Kiểm tra idempotency cũng so khớp rawData.
- Đã sửa chỉ dẫn user text dùng chung trong `GeminiClientImpl.generateJsonFromImage`: tuân theo system prompt thay vì luôn yêu cầu nhận diện đồ vật, để client hỗ trợ OCR hóa đơn và scan-item.
- Đã thêm unit tests cho OCR suggestion, file sai/quá lớn và quyền WRITE. Chưa xác minh bằng Maven: repo thiếu `.mvn/wrapper` và `mvn` không có trên PATH; Maven cài cục bộ được tìm thấy nhưng test chưa trả kết quả, nên chưa xác nhận pass/fail.

## Chuyển OCR sang Tesseract ngày 25/11/2026

- Đổi phần scan hóa đơn từ Gemini sang Tesseract CLI chạy trên Backend; hợp đồng `POST /api/v1/vision/scan-receipt` và response không đổi. Gemini vẫn được giữ cho voice và scan-item.
- Tesseract trả văn bản nhận dạng; Backend giữ nguyên toàn bộ `rawData`, gợi ý nội dung bằng dòng đầu, và chỉ gợi ý số tiền khi tìm thấy nhãn tổng thanh toán rõ ràng. Danh mục không tự đoán và trả `null` để người dùng chọn/xác nhận trên form. Không tạo giao dịch tại endpoint OCR.
- Ảnh được ghi vào file tạm để gọi CLI và xóa trong `finally`; Docker runtime cài `tesseract-ocr` cùng dữ liệu `tesseract-ocr-vie`. Mặc định dùng `vie+eng`; có thể cấu hình command, ngôn ngữ và timeout qua env.
- Máy Windows chạy Backend trực tiếp cần cài Tesseract binary và dữ liệu `vie`, bảo đảm executable trong PATH hoặc đặt `TESSERACT_COMMAND`. Tại thời điểm triển khai, chưa xác nhận Tesseract đã cài trên máy này.
- Bổ sung test parser cho hóa đơn tiếng Việt và trường hợp không đủ chắc chắn; test integration OCR trên ảnh thật và Maven test vẫn cần xác nhận. Không lưu ảnh, không cần API key Gemini cho endpoint receipt.

## Tăng độ chính xác OCR — 25/11/2026

- Thay quy tắc chọn tiền theo thứ tự xuất hiện bằng nhãn có mức ưu tiên: “số tiền phải trả/tổng thanh toán/tiền thanh toán” cao hơn “tổng cộng/tổng tiền/thành tiền/total”. Bỏ các vùng nhãn khách đưa, đã thanh toán, tiền thừa/trả lại, giảm giá, subtotal/số lượng khỏi lựa chọn.
- Chỉ đọc số nằm sau nhãn tổng trên cùng dòng; nếu có nhiều số khác nhau trong cùng vùng hoặc nhiều dòng tổng ưu tiên ngang nhau nhưng giá trị khác nhau thì để amount trống thay vì chọn số cuối.
- Tesseract chạy tối đa ba lượt trong tổng timeout hiện có: ảnh gốc PSM 6 + Sauvola; ảnh tăng cường PSM 6 + Sauvola; ảnh tăng cường PSM 4 + adaptive Otsu. Chọn văn bản dựa trên nhãn tổng và số tiền trích xuất được.
- Với JPEG/PNG, tiền xử lý dùng Java ImageIO: grayscale, kéo tương phản theo percentile và phóng đại tối đa 2x (giới hạn cạnh/diện tích ảnh). WebP hoặc codec JRE không hỗ trợ thì dùng ảnh gốc. Cả ảnh gốc và bản tạm đã xử lý đều được xóa sau OCR. Chưa thêm auto-crop/deskew vì cần benchmark để tránh cắt mất hóa đơn hoặc tăng phụ thuộc native.
- Chưa chạy unit tests/Maven hoặc benchmark trên tập ảnh; cần kiểm tra với hóa đơn mẫu đa cửa hàng trước khi kết luận độ chính xác tăng. Người dùng vẫn phải xác nhận số tiền trên form.

## Chọn gia đình và gợi ý danh mục — 25/11/2026

- Endpoint OCR dùng `familyId` đã chọn để tải danh mục ACTIVE đúng gia đình, sau khi kiểm tra quyền WRITE.
- Backend đối chiếu chữ OCR với danh mục và nhóm từ khóa hóa đơn (ăn uống, di chuyển, mua sắm, y tế, học tập, hóa đơn sinh hoạt); nếu tìm được đúng một danh mục phù hợp thì trả `financialCategoryId/categoryName` để form tự chọn.
- Khi không tìm được danh mục rõ ràng, response bổ sung `suggestedCategoryName` (nhóm suy ra từ nội dung; mặc định “Chi tiêu khác”). Backend không tự tạo danh mục; form hiển thị đề xuất để người dùng quyết định.
- Chưa chạy Maven hoặc kiểm thử trên nhiều danh mục/gia đình. Cần rà từ khóa với dữ liệu hóa đơn thực tế; heuristic có thể bỏ sót khi nội dung không nêu được loại chi.
- Backend không còn mặc định lấy dòng đầu OCR làm nội dung giao dịch. Bỏ các dòng tiêu đề hóa đơn/thanh toán, mã số thuế, liên hệ, số lượng và tổng tiền; chỉ trả dòng có dạng tên cửa hàng/mô tả hợp lý. Nếu không nhận diện chắc, trả `content=null` để form hướng dẫn người dùng nhập thay vì điền chuỗi OCR rác.
- Tesseract dùng TSV để lấy chiều cao từng dòng; nội dung prefill chọn dòng chữ có chiều cao lớn nhất sau khi bỏ tiêu đề và dòng tổng, dùng confidence để phân xử khi chiều cao bằng nhau. `rawData` vẫn giữ nội dung OCR theo thứ tự.

## Tách dòng món bằng tọa độ OCR — 28/11/2026

- Tesseract TSV được giữ lại tọa độ từ/ngang/dọc/kích thước/confidence của mỗi từ, không chỉ ghép thành raw text.
- Gợi ý `content` dùng các từ trong cùng dòng và vị trí cụm số ở cột phải để lấy phần mô tả món, bỏ chỉ số dòng, số lượng, đơn giá và thành tiền. Có thể ghép tối đa ba món với tên cửa hàng đọc được.
- Không chèn nhãn phân loại (ví dụ “Ăn uống”) vào nội dung giao dịch; phân loại vẫn là gợi ý danh mục riêng. `rawData` giữ nguyên văn bản OCR.
- Nếu không tìm được dòng món/cửa hàng đủ rõ, dùng dòng có ý nghĩa đọc được hoặc để trống; người dùng vẫn rà soát trước khi lưu. Chưa kiểm tra thực tế trên ảnh hóa đơn nhiều mẫu hoặc chạy Maven/test.
