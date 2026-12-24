# Triển khai chính sách strict cho một project pilot

## Chuẩn bị

1. Xác minh version catalog và file nguồn bằng [runbook VPS](05-vps-verification-runbook.md). Kiểm tra các kết quả tổng hợp và thực hiện ca thử với dữ liệu tổng hợp.
2. Triển khai phiên bản chứa migration Flyway V103 rồi xác nhận các instance chạy cùng phiên bản. Bật project, audit và `listing-guard.workspace.audit.auto-start` trên instance phục vụ export. Bảo đảm worker xử lý được hàng đợi. Xem xét cấu hình OCR nếu project có ảnh cần quét.
3. Chuẩn bị workbook Amazon sạch cho BULK và Custom. Kiểm tra cả sheet phụ và file template gốc. Chọn một tài khoản bán hàng trong project pilot.

## Bật và kiểm tra

Dùng tài khoản OWNER hoặc ADMIN có quyền `MANAGE_PROJECT` trên project. Mở **Quản trị → Tất cả project**, chọn project, trong **Cài đặt project** đặt **Xác minh nhãn hiệu trước khi đăng** thành **Yêu cầu kiểm tra đầy đủ với catalog**, rồi lưu. Tên khóa là `trademark.verification`, giá trị là `REQUIRE_COMPLETE_CATALOG`. API nội bộ dùng form settings hiện có và kiểm tra quyền trên project.

Tại màn hình Listing, lọc theo tài khoản pilot, chọn các listing cần phát hành và dùng thao tác Kiểm tra lại. Các listing cũ, đã duyệt, đã xuất hoặc đang bán có thể cần rà lại. Đợi lượt rà kết thúc. Dùng một listing đủ bằng chứng, một listing chưa kiểm và một family có dòng bị giữ để thử preview rồi kiểm tra nội dung file hoặc clipboard bằng tài khoản đúng vai trò. Kiểm thử Amazon Custom và thao tác gỡ nếu dùng trong pilot.

Dừng mở rộng pilot khi phiên bản catalog không khớp trên các instance, OCR chưa hoàn tất trên ảnh bắt buộc, hoặc có dòng thiếu bằng chứng trong output. Ghi thời điểm UTC, project ID, account ID, catalog version và mã lý do. Không đưa listing hoặc nội dung ảnh vào log chia sẻ.

## Xử lý sự cố hoặc quay lui

- **Chưa kiểm/đang chờ** — yêu cầu kiểm lại, đợi worker xử lý và kiểm tra trạng thái lượt chạy.
- **Chỉ watchlist hoặc chưa có dữ liệu** — xác minh catalog thật đang được phục vụ và worker sử dụng cùng runtime.
- **Catalog hoặc nội dung đã đổi** — yêu cầu audit lại, rồi xem preview mới.
- **Không thể mở chặn** — override chỉ dùng cho lỗi nghiệp vụ sau khi xác minh. Không dùng để bỏ qua bằng chứng còn thiếu.
- **Quay lui** — owner đặt lại chính sách về **Giữ quy trình hiện tại** (`LEGACY`) trong cùng form, với quyết định vận hành được ghi lại. Đây là quay lui chính sách, không cần xóa migration hay lịch sử. Dừng xuất trong thời gian đánh giá sự cố nếu chưa đủ bằng chứng.

Các ràng buộc xác minh upstream của Task 01 vẫn áp dụng. Quy trình này không tự chạy với dữ liệu VPS trong CI. [Chính sách](strict-export-policy.md)
