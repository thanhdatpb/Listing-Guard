# Vận hành catalog nhãn hiệu

Trong **Quản trị → Dữ liệu trademark** (`/app/admin/trademark-data`), OWNER và ADMIN xem phiên bản app đang phục vụ, phiên bản ghim nếu có, bản nhập gần nhất, bản kích hoạt gần nhất và ruleset đang dùng. Màn hình chỉ đọc. Số liệu listing và job chỉ lấy từ tài khoản đang bật thuộc project mà người xem được phép truy cập trong tenant. Bộ đếm **đã kiểm** yêu cầu audit đủ phần nhãn hiệu trên catalog đang hiển thị và nội dung, readings ảnh hiện hành. Đây là tiến độ theo catalog. Điều kiện xuất strict còn kiểm bằng chứng, policy, profile, template và watchlist.

| Dữ liệu | Cách đọc |
| --- | --- |
| Ngày nguồn và tuổi | Ngày do manifest khai báo, tuổi tính theo UTC. Đối chiếu với lịch công bố của nguồn trong runbook. |
| Thời điểm nạp và số lượng | Dữ liệu metadata import. V105 lưu số entry REGISTERED/PENDING sau khi gộp mark. Catalog cũ có thể hiện **Chưa có thông tin** ở mục này. |
| Bản nạp gần nhất và bản kích hoạt gần nhất | Hai mốc độc lập với snapshot của API. Bản nạp gần nhất là ứng viên để kiểm tra; thứ tự nhập không chứng minh nguồn mới hơn. |
| Đồng bộ thành công và lỗi | Mốc sync catalog hoàn tất và mốc FAILED/BLOCKED gần nhất; job chỉ lưu file không tính. Trạng thái IMPORTED cho biết đã nạp; hãy xem activation để biết đã phục vụ chưa. |
| Trạng thái worker, cảnh báo, email | Ba chỉ số độc lập. Worker là executor trên instance hiện tại. Email phản ánh cấu hình, còn gửi thành công phải kiểm riêng. |
| Job chờ, chạy, lỗi | Đếm theo job mới nhất của mỗi tài khoản trong phạm vi. Mở **Lịch sử audit** để xem tiến độ từng lượt, lỗi từng dòng và yêu cầu chạy lại. |

Đường vận hành hiện có là `uspto-sync` hoặc nạp manifest thủ công, giao dịch của importer, lệnh `admin catalog`, và cùng hàng đợi audit. Follow chọn hàng activation cuối, so phiên bản với metadata, kiểm provenance, tổng dòng thực tế và ít nhất một entry dùng được, rồi đổi snapshot. Kiểm đếm toàn bộ chỉ diễn ra ở lệnh activation và lúc runtime nạp bản theo activation. Khi một activation sai xuất hiện lúc API đang chạy, API giữ snapshot hợp lệ trước đó và màn hình báo lệch activation. Ở lần khởi động mới, nếu hàng cuối không hợp lệ thì runtime báo từ chối. Ghim phiên bản đọc chính xác biến `TRADEMARK_CATALOG_VERSION` và giữ bản đó qua import/activation khác. Sync retention bảo vệ bản ghim khai báo trong cùng cấu hình Compose.

Kiểm tra kỹ thuật không xác nhận phạm vi hay độ đầy đủ của nguồn USPTO. Không áp ngưỡng tuổi dữ liệu nghiệp vụ. Xác nhận catalog, worker, cảnh báo, email và OCR tại môi trường triển khai theo runbook. [Cập nhật hằng tuần](weekly-update-runbook.md) · [Xác minh VPS](../trademark-readiness/05-vps-verification-runbook.md)
