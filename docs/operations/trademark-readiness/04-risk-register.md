# Sổ rủi ro và quyết định vận hành

## Đã xác lập từ mã nguồn và fixture

| Ưu tiên | Hiện tượng | Hệ quả và xử lý đề xuất |
| --- | --- | --- |
| P0 | NOT_CONFIGURED, NO_PLAN và WATCHLIST_ONLY không có HIGH vẫn có thể ready, duyệt và xuất. `block-on-error=false` trả tập block rỗng. | Dữ liệu chưa qua catalog vẫn thành file publish. Đưa yêu cầu đủ catalog vào gate production của Task 02. |
| P0 | Gate không so catalog/watchlist/ruleset hiện tại với audit cũ. Nếu scan mới thất bại và không ghi audit thay thế, kết quả cũ còn có thể đủ điều kiện. | Kiểm tra fingerprint khi gửi, duyệt và ghi output. |
| P0 | Runtime READY có thể phát sinh từ metadata tương thích dù không có entry. Một lần scan COMPLETE có thể quét trên bản trống. | Xác minh provenance, số entry và ca smoke trước khi sử dụng catalog. |
| P0 | Amazon Custom lấy payload ngoài listing hash/audit. Template gốc tải nguyên bytes. Writer giữ các sheet ngoài sheet dữ liệu xuất. | Gắn nội dung Custom với bằng chứng kiểm tra. Chỉ dùng template đã làm sạch cho pilot. Xử lý vùng workbook ngoài payload trong Task 02. |
| P1 | File thao tác gỡ có thể chứa giá trị cột bắt buộc cho delete. Family export row đã dừng có thể chứa cả payload. | Giữ đường gỡ hoạt động và giảm payload xuống các cột Amazon cần theo template đã xác nhận. |
| P1 | Override có hiệu lực theo content hash. Xác nhận export dùng count. Tập dòng hoặc mapping có thể đổi với cùng count. | Ràng buộc các quyết định với snapshot đã đọc. |
| P1 | Audit có thể cho RAN với ảnh chưa OCR. | Hiển thị phạm vi đã kiểm và quy định ảnh nào cần được đọc cho từng luồng. |
| P1 | Pilot mặc định chạy legacy alerts. SPA có thể mở route mà API project alert trả 404. | Nếu pilot cần theo dõi theo project, xác minh role, việc ghi cảnh báo và email riêng. |
| P2 | Pilot readiness cũ thử pin bằng metadata/health. Truy vấn qua psql -c không nội suy biến version trên fixture, nên có thể báo thiếu cả pin hợp lệ. | Chạy tool Task 01 hai mức và giữ kết quả đã lọc. |

Bằng chứng ở [kiến trúc](01-current-architecture.md), [kiểm kê](02-catalog-readiness.md) và [ma trận](03-export-eligibility-matrix.md).

## Giả thuyết cần xác minh tại VPS

- **UNKNOWN** tệp nguồn có phủ backfile và chuỗi cập nhật đủ cho phạm vi POD US, bản dữ liệu có phải USPTO hay nguồn bên thứ ba và quyền sử dụng.
- **UNKNOWN** version ở từng replica, kích cỡ thực, status/class distribution, sai lệch ngày nguồn, lag sau activation và cấu hình các job đã deploy.
- **UNKNOWN** thời gian đáp ứng, lỗi, false positive/false negative và chi phí trên catalog thật. Kết quả tổng hợp và shadow scorer phản ánh tập test tương ứng. [Đánh giá matching](../../matching/)
- **UNKNOWN** workbook thật có dòng gốc/sheet phụ hay không và nhân viên đang dùng template, clipboard hay quy trình ngoài workspace thế nào.

## Quyết định tại mốc Task 01

| Hạng mục | Quyết định | Điều kiện tiếp theo |
| --- | --- | --- |
| Tool chẩn đoán tổng hợp | GO cho người có quyền | Giao dịch chỉ đọc và dùng mã trả về theo runbook |
| Sẵn sàng catalog thật | NO-GO, bằng chứng UNKNOWN | Đối chiếu runtime, kiểm kê và nguồn/cập nhật |
| Pilot nhân viên với listing thật | NO-GO | Đóng các khoảng trống P0, xác minh cấu hình, role và chạy thử luồng bằng dữ liệu tổng hợp |
| Xuất tự động | NO-GO | Gate strict và snapshot đã kiểm ở điều kiện concurrency, outage và activation |
| Kích hoạt scorer | NO-GO | Đánh giá riêng theo [thiết kế matching](../../matching/) và [ADR-092](../../adr/ADR-092-trademark-risk-scorer-and-enriched-catalog.md) |
