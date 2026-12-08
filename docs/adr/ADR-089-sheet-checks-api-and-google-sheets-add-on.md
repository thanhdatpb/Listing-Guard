# ADR-089 · API kiểm bảng và add-on Google Sheets

**Trạng thái** Đề xuất · 07/12/2026 · không migration

## Bối cảnh và mục tiêu

Người bán kiểm listing ngay trong Google Sheet đang dùng, thay vì dán bảng sang Console rồi mang kết quả về.
Kết quả ghi vào Sheet, không đổi nội dung seller đã viết: không sửa giá trị, định dạng hay công thức của ô seller.

Add-on gọi một endpoint mới thay vì gọi từng dòng qua `/api/v1/checks` và `/api/v1/trademark-checks`: 200 dòng
sẽ là 400 lần gọi, mỗi lần một round-trip, trong khi Apps Script chỉ có 6 phút chạy cho mỗi lần bấm menu. Endpoint mới
gom cả bảng vào một lần gọi và dùng đúng service kiểm dòng của ADR-087, nên kết quả giống hệt bulk check.

## Quyết định

### Endpoint `POST /api/v1/sheet-checks`

- Vào: `marketplace`, `scope` (`content` mặc định, `full`), `columns` (tên cột theo thứ tự), `rows` (tối đa 200 dòng,
  mỗi dòng một mảng giá trị ô theo thứ tự cột), `mapping` (tùy chọn: tên cột → mục tiêu, sửa đoán sai), `product_type`
  (tùy chọn, như `/api/v1/trademark-checks`).
- Ra, cho từng dòng: `level` (`OK`, `OK_CONTENT`, `WARNING`, `ERROR`, `UNREADABLE`, `NOT_CHECKED`, `EMPTY`),
  `summary` (câu tiếng Việt ngắn), `findings` với `ruleId`, `level`, `field`, `column` (tên cột bị báo), `text` (đoạn
  chữ bị báo), `message`, `suggestion`. Ra chung cho cả lần chạy: `rulesetVersion`, `trademarkRulesetVersion`,
  `catalogVersion`, `trademarkCheckedAt` (ngày dữ liệu trademark), `disclaimer`, `checkedAt`, `skippedFields`, `notes`,
  `mapping` (cột nào được đọc thành gì).
- Endpoint gọi `RowCheckService`/`BulkCheckService` của ADR-087 (cùng bước đọc, đoán cột, chuẩn hóa và chạy kiểm như
  `/console/bulk` và Kiểm nhanh), không viết service kiểm riêng. Bảng được dựng lại thành TSV trong bộ nhớ (ô chứa tab,
  xuống dòng hay dấu nháy được trích dẫn theo đúng quy tắc của `DelimitedText`) rồi đưa qua service.
- Quota tính như bulk check: dòng không đọc được không tốn quota, dòng đã kiểm rồi được trả từ cache không tốn quota,
  hết quota giữa chừng thì giữ các dòng đã kiểm và đánh dấu phần còn lại `NOT_CHECKED`. Cần hai pack `listing-rules`
  và `trademark-risk`, như bulk check.
- Endpoint chỉ được phục vụ khi Console bật (`listing-guard.console.enabled=true`); khi Console tắt thì đường dẫn là
  404, như các trang bulk. Lý do: service kiểm dòng sống trong module Console và VPS demo đã bật Console. Nếu sau này
  service được tách ra khỏi Console, điều kiện này được bỏ mà không đổi hợp đồng.
- Không migration. Không đổi console, `/app`, ruleset hay `analysisVersion`. Hợp đồng additive theo ADR-022: endpoint
  mới, OpenAPI, SDK (`Operation.SHEET_CHECKS`), `docs/api/input-schema.json`, `docs/integration-guide.md`.
- Mã lỗi tái dùng các mã sẵn có (`invalid-request`, `unknown-marketplace`, `unknown-product-type`, `unauthorized`,
  `plan-not-allowed`, `payload-too-large`, `quota-exceeded`, `rate-limited`); không thêm mã mới, nên
  `docs/api/error-codes.md` không đổi.

### Add-on Google Sheets (`integrations/google-sheets/`, Apps Script, không phải module Maven)

- Menu "Listing Guard": kiểm các dòng đang chọn, kiểm cả trang tính (lô 200 dòng; nhiều hơn thì hỏi trước), xoá kết
  quả Listing Guard, cài đặt.
- Sidebar Cài đặt: địa chỉ API + API key lưu trong `UserProperties` của từng người, không bao giờ ghi vào Sheet hay
  log; chọn sàn và phạm vi; nút "Thử kết nối" gọi `GET /api/v1/capabilities`.
- Đoán cột theo dòng tiêu đề, dùng cùng danh sách tên cột của bulk check. Đoán sai thì seller chọn lại và add-on nhớ
  theo tên cột (`DocumentProperties`, chỉ lưu tên cột).
- Ghi kết quả vào 3 cột cuối: "LG · Kết quả", "LG · Chi tiết", "LG · Kiểm lúc" (thời điểm + ngày dữ liệu trademark).
  Chỉ tô màu ô Kết quả và luôn kèm chữ. Ô bị báo gắn note (cột + đoạn chữ). Không sửa giá trị, định dạng hay công
  thức của ô seller.
- Phần add-on thêm được đánh dấu bằng Developer Metadata, để "Xoá kết quả" chỉ xoá đúng phần đó và chạy lại không
  nhân đôi cột.
- Lỗi báo bằng tiếng Việt, ánh xạ theo `docs/api/error-codes.md`: 401 (key sai), 429 (hết quota — khi nào thử lại;
  bị giới hạn tốc độ — thử lại sau số giây `Retry-After`), lỗi mạng, quá 6 phút (chia lô, chạy tiếp được).

### Key theo client, chưa key theo người (đề xuất, chưa làm)

Hôm nay key gắn với client, ai có key là dùng quota của client đó (như mọi client của API). Đề xuất cho sau này:
key theo người, mỗi người trong client có key và quota riêng, để một seller không dùng hết quota của cả client. Đề
xuất này chỉ ghi ở đây, chưa xây: cần thay đổi mô hình client/key/quota (ADR-007, ADR-013) và Console quản lý key,
nằm ngoài SHEET-1.

## Các lựa chọn đã cân nhắc

- **Gọi từng dòng qua endpoint sẵn có**: không cần endpoint mới, nhưng 200 dòng là 400 lần gọi và Apps Script hết 6
  phút trước khi xong; bị loại.
- **Endpoint riêng không dùng RowCheckService**: nhanh hơn lúc đầu, nhưng kết quả sẽ lệch bulk check theo thời gian;
  bị loại. Dùng chung service là yêu cầu của nhiệm vụ.
- **Trả kết quả từng dòng theo từng lần gọi (streaming)**: Apps Script không giữ kết nối lâu và khó chạy tiếp; bị
  loại. Thay vào đó lô 200 dòng + chạy tiếp được bằng trạng thái lưu trong `DocumentProperties`.

## Hệ quả

- Seller kiểm listing trong Sheet đang dùng; kết quả ở ngay cạnh dữ liệu của họ, có mức, câu tiếng Việt và ô bị báo.
- Quota và cache giống bulk check, nên cùng một bảng kiểm ở Console hay ở Sheet tốn quota như nhau.
- Add-on chưa lên Marketplace (cần xác minh OAuth); seller cài bằng cách dán file vào Apps Script hoặc dùng clasp.
  Xem `docs/google-sheets-addon.md`.
- Rủi ro: endpoint phụ thuộc Console bật. VPS demo đã bật Console; nếu một deployment tắt Console thì add-on trả 404
  và báo "Console chưa bật" thay vì kết quả — lỗi này có trong bảng lỗi của add-on.
