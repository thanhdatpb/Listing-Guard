# ADR-087 · Kiểm nhanh listing

**Trạng thái** Chấp nhận · 07/12/2026 · migration V84

## Bối cảnh và mục tiêu

Tab **Listing** tại `/app/check` dành cho người bán dán một bảng nhỏ, kiểm tra và xử lý một lần trước khi đăng. Mục tiêu là hoàn tất luồng trong 60 giây, không cần tạo project hay đưa dữ liệu vào listing workspace. Bộ luật và các gói kiểm quyết định mức; mô hình ngôn ngữ không quyết định mức hoặc quyền xuất.

Không đổi `/api/v1`, SDK, MCP, ruleset, `analysisVersion`, `ProjectAccess` hay `WorkspaceAccess`. Người dùng cần quyền `SELLER`, `LEAD` hoặc `ADMIN` trong client của mình. Kết quả được giữ và mọi truy vấn thống kê đều gắn với client; `OWNER` được giữ quyền tương đương lead qua `Viewer`.

## Hợp đồng và mức dòng

`GET /app-api/check/listings` trả sàn, loại hàng, `maxRows` từ `BULK_MAX_ROWS`, cờ gợi ý viết lại đang dùng được, cấu hình phút mỗi phát hiện và công thức ước tính. `GET /sample` trả tám dòng tổng hợp để thử. `POST /scan` nhận `{ marketplace, productType, data }`; văn bản dán được đọc bằng cùng quy tắc TSV/CSV có tiêu đề và đoán cột của `RowCheckService`.

Mức trả ra cho mỗi dòng:

| Mức | Quy tắc |
| --- | --- |
| `READY` | Các kiểm tra chạy đầy đủ và không có phát hiện cần xử lý; phát hiện `INFO`/trademark `LOW` không nâng mức. |
| `WARNING` | Có gợi ý xem lại nhưng không có lỗi chặn; phần kiểm không khả dụng cũng không được gọi là sạch. |
| `BLOCKED` | Có lỗi quy tắc/biến thể, rủi ro trademark mức cao, kết quả không đầy đủ hoặc một phần không chạy được. Không đưa vào xuất sạch. |
| `UNREADABLE` | Dòng trống hoặc không thể đọc/mapping. |

API trả các finding có pack, rule, trường, span, thông điệp, bằng chứng, đường giải thích ADR-053 cho trademark và các cách sửa đã kiểm chứng. `cachedRows` đếm dòng có ít nhất một kết quả pack từ cache. Tóm tắt có tổng mức và ước tính thời gian:

`minutes = findings * minutesPerFinding`

`listing-guard.quick-check.minutes-per-finding` mặc định là `2`; API trả cả số phát hiện, phút và chuỗi công thức để giao diện chú thích đây là ước tính, không phải số đo thời gian người dùng thực tế.

## Xem trước và sửa

`POST /preview-fix` chỉ tính **Trước – Sau**, không ghi dữ liệu. `POST /apply-fix` áp dụng vào bản sao trong trình duyệt và kiểm lại trước khi trả listing mới cùng mức; server không lưu thay đổi listing. Nguồn gợi ý theo thứ tự:

1. Sửa chắc chắn A3 của ADR-014; chỉ trường và giá trị đúng với finding hiện tại mới được áp dụng.
2. Từ điển thay thế an toàn hiện chưa có trong repository, nên chưa cung cấp nguồn này.
3. ADR-037 chỉ khi `listing-guard.llm.rewrite.enabled=true` và provider có thể nhận dữ liệu listing. Bộ kiểm deterministic và kiểm trademark của ListingRewriter phải chấp nhận ứng viên; khi thiếu hoặc không đầy đủ kiểm tra thì không trả gợi ý.

Mỗi sửa A3 được kiểm lại khi tạo danh sách gợi ý, trước khi cho xem trước và trước khi áp dụng; gợi ý làm finding mục tiêu còn tồn tại sẽ bị loại. Gửi nội dung ban đầu vào `/scan` lần nữa là thao tác hoàn tác phía trình duyệt; không có endpoint hoàn tác hoặc lịch sử server-side. `POST /fix-all-certain` chỉ áp các sửa A3 chắc chắn, kiểm lại từng sửa và trả kết quả.

## Lưu trữ, phản hồi, xuất và số đo

- Dữ liệu dán không được ghi thêm vào cơ sở dữ liệu hoặc log. Kết quả cùng đầu vào chỉ nằm trong bộ nhớ của một instance, tối đa 59 phút, tối đa 16 kết quả và gắn với client, account, browser session. Khi tạo scan mới trong cùng session, kết quả trước bị thay thế. Không có session affinity hoặc chia sẻ kết quả giữa instance.
- Báo nhầm `POST /{id}/report` nhận `{ position, reason }` và đi qua `FindingFeedbackService` của ADR-034, như tab Từ khóa; chỉ lưu finding reference, lý do và metadata phản hồi, không lưu bản dán.
- `POST /export?format=csv|tsv&part=clean|held`: `clean` gồm `READY` và `WARNING`, giữ cột gốc và thứ tự, không thêm cột; `held` gồm `BLOCKED` và `UNREADABLE` cùng lý do. Mọi ô được xử lý bởi `BulkExport` để bỏ ký tự xuống dòng và vô hiệu hóa công thức bảng tính.
- V84 lưu số tổng hợp theo client/ngày/sàn: tổng, sạch (`READY`), chặn (`BLOCKED`) và sửa đã áp dụng. Không lưu nội dung hoặc số liệu từng dòng. Đây là số liệu hoạt động, không phải đánh giá độ chính xác của luật.
- Một scan/apply ghi tổng, dòng sạch, dòng chặn và số sửa tương ứng. Thời gian tiết kiệm ước tính không được lưu: nó là phép nhân số finding với cấu hình phút mỗi finding.
- GET context và sample được kiểm bằng `QueryCounter`: mỗi request không quá 15 câu SQL. Đo scan 200 dòng có cùng content hash sau khi làm nóng cache có 1,003 câu SQL tổng (5.015 câu/dòng, gồm 3 câu cố định); integration test giữ trần 5.1 câu/dòng và xác nhận `cachedRows=200`. Scan 200 nội dung duy nhất đo được 2,803 câu SQL (14.015 câu/dòng), do ghi/đọc kết quả từng dòng; đây là số đo cho luồng cold-cache, không thuộc trần 15 câu. JSON của scan trần dòng đo được 13,509 byte (<150 KB). Các action POST không thuộc ngân sách 15 câu SQL.

## Quan hệ với các luồng hiện có

`RowCheckService` dùng chung bước đọc TSV/CSV, đoán/ánh xạ cột, chuẩn hóa và chạy kiểm giữa tab này và `/console/bulk` (ADR-029). Console vẫn giữ nguyên UX, HTML, ngôn ngữ, quota và export; service không lưu dữ liệu dán.

Đây là kiểm độc lập, không phải import hoặc lưu listing vào workspace; không tạo project, không dùng access grant của workspace và không thay đổi trạng thái xuất/duyệt. SHEET-1 tiếp tục sở hữu đọc bảng tính có giới hạn và dùng Apache POI trong `workspace-sheets`; Quick Check nhận văn bản dán, còn `/console/bulk` có thể nhận tệp theo luồng đang có. Không chuyển quyền đọc workbook sang app API.

## Công tắc và giới hạn

`listing-guard.app.quick-check.enabled` mặc định tắt; tắt trả 404 cho các endpoint Listing mà vẫn giữ luồng Từ khóa của ADR-086. VPS truyền qua `LISTING_GUARD_APP_QUICK_CHECK_ENABLED` (Compose mặc định false). `LISTING_GUARD_APP_TRADEMARK_ENABLED` cũng mặc định false. Giới hạn dòng và byte kế thừa cấu hình bulk (`BULK_MAX_ROWS`, `BULK_MAX_BYTES`). API không tự động sửa, xuất bản hoặc ghi vào sàn.

## Next steps

- Batch persistence/cache lookup cho các check action để giảm số SQL trên mỗi dòng; giữ nguyên identity/cache theo content hash, cô lập client và kết quả của từng pack. Đây là việc tiếp theo, không phải phần của QC-1a.
