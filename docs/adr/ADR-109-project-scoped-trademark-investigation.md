# ADR-109 · Quyền rà soát nhãn hiệu theo dự án

**Trạng thái** Đã chấp nhận

## Quyết định

Tài khoản console `TRADEMARK_REVIEWER` chỉ có thể điều tra nhãn hiệu trong
các dự án đang bật mà tài khoản có membership `REVIEWER` đang bật.
`ProjectPermissions` cấp `VIEW` và `INVESTIGATE_TRADEMARK` cho tổ hợp này.
Quyền cấp ở lớp tài khoản giữ nguyên giới hạn khi người dùng mất dự án cuối
cùng hoặc còn membership `SELLER` hay `LEAD` từ công việc trước đây.

`Operation.REVIEW` tiếp tục đại diện cho quyền duyệt kinh doanh. `ReviewService`
dùng `INVESTIGATE_TRADEMARK` để mở bộ listing đang chờ, ghi nhận xét và yêu
cầu sửa qua vòng duyệt. Phê duyệt đơn, phê duyệt hàng loạt, gỡ chặn xuất,
chỉnh sửa listing và xuất file đăng bán dùng các quyền hiện có.

`TrademarkReviewerAccess` giới hạn các route console và API nội bộ của vai trò
này. Các scope bên dưới vẫn kiểm tra tenant, dự án và đối tượng thực tế.
`ProjectAccess` đọc membership ở mỗi HTTP request. `WorkspaceAccess`,
`TrademarkScreen` và các truy vấn theo tenant/dự án áp dụng scope trước khi trả
về danh sách, kết quả tìm kiếm, tổng số, file điều tra và lịch sử audit. Các
route console cũ yêu cầu chuyển sang ứng dụng React qua `/console`.

Báo nhầm dùng `AlertActions.ask` và lưu lý do trong bảng yêu cầu hiện có. Lead
hoặc Owner xử lý báo nhầm. Dịch vụ audit, scoring và xuất bản giữ luồng nghiệp
vụ hiện hành.

## Triển khai

Flyway V107 mở rộng CHECK của vai trò tài khoản và thêm
`workspace_project_member.enabled` mặc định `TRUE`. Mọi membership có sẵn
giữ trạng thái hoạt động. Không có bước chuyển vai trò người dùng tự động.
Quản trị viên vận hành đặt vai trò console bằng admin job. Owner, Admin hoặc
Lead có quyền quản lý thành viên gán membership `REVIEWER` trong dự án.

Xem [ma trận phân quyền](../operations/trademark-reviewer/permissions.md).
