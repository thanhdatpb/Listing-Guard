# Quyền rà soát nhãn hiệu

Quyền điều tra cần cả vai trò tài khoản `TRADEMARK_REVIEWER` và membership
`REVIEWER` đang bật trong dự án đang bật. Khi tài khoản đã từng làm công việc
khác, membership `SELLER` hoặc `LEAD` còn sót lại không cấp quyền cho tài
khoản này.

| Thao tác | Người rà nhãn hiệu | Seller | Reviewer nghiệp vụ | Lead | Owner | Admin không có membership |
| --- | --- | --- | --- | --- | --- | --- |
| Xem listing, nội dung design, ảnh được lưu, phát hiện và lịch sử trong dự án | Được | Theo phạm vi hiện có | Được | Được | Mọi dự án của tenant | Mọi dự án của tenant |
| Cảnh báo nhãn hiệu và file điều tra | Mọi listing được giao | Listing phụ trách | Không | Mọi listing của dự án | Mọi dự án của tenant | Không |
| Báo nhầm có lý do từ màn hình Trademark | Được | Listing phụ trách | Không | Được | Được | Không |
| Xác nhận hoặc từ chối báo nhầm | Không | Không | Không | Được | Được | Không |
| Ghi nhận xét và yêu cầu sửa trong vòng duyệt đang mở | Được | Có thể trả lời với listing được sửa | Được | Được | Được | Không |
| Phê duyệt kinh doanh | Không | Không | Theo chính sách tự duyệt | Theo chính sách tự duyệt | Theo chính sách tự duyệt | Không |
| Xuất file đăng bán hoặc mở chặn xuất | Không | Xuất theo cài đặt và cổng kiểm tra | Không | Theo cổng kiểm tra | Theo cổng kiểm tra | Không |
| Quản lý thành viên, tài khoản bán hàng | Không | Không | Không | Trong dự án | Được | Được |
| Đổi cài đặt dự án | Không | Không | Không | Không | Được | Được |
| Dự án ngoài nhiệm vụ hoặc tenant khác | Không | Không | Không | Không | Chỉ tenant hiện tại | Chỉ tenant hiện tại |

Membership `DESIGNER` ([ADR-111](../../adr/ADR-111-design-check-before-listing.md)) không cấp thao tác nào trong bảng này: người thiết kế chỉ gửi và xem các lần kiểm thiết kế của mình ([Kiểm thiết kế](../../design-check.md)).

Bảng mô tả Admin khi chỉ có vai trò hệ thống. Nếu tài khoản Admin được
cấp thêm vai trò dự án, quyền của membership đó cũng được áp dụng. Mọi vai trò
đều bị giới hạn bởi tenant của phiên console.

File điều tra Trademark và bảng danh sách listing chứa dữ liệu trong scope
đang chọn. Các file này chỉ dùng cho công việc nội bộ. File Amazon, nội dung
clipboard dành cho đăng bán, file cập nhật LIVE, thao tác hàng loạt, sửa ảnh
và xác nhận design vẫn bị chặn đối với người rà nhãn hiệu. Màn hình rà nền
chỉ đọc, không có nút chạy lại audit. Tài khoản chuyên trách đọc cảnh báo
trên màn hình Trademark. Email cảnh báo và email duyệt hiện dùng cho các vai
trò vận hành hiện có.

## Cơ chế kiểm tra

- `ProjectPermissions.grant` tách `INVESTIGATE_TRADEMARK` khỏi `REVIEW` và `EXPORT`.
- `ProjectAccess`, `WorkspaceAccess` và `ListingSearch` áp dụng tenant và dự án của tài khoản bán hàng thực tế.
- `TrademarkReviewerAccess` giới hạn HTTP theo route và phương thức. `TrademarkScreen`, `ReviewService`, `ListingPageScreen` và `ListingAssets` kiểm tra đối tượng được yêu cầu.
- `SettingsAudit.page` dùng phạm vi dự án được phép. Lịch sử cấp tài khoản theo dự án hiện tại của tài khoản bán hàng.
- Thao tác tạm dừng, mở lại và gỡ membership ghi log ID tài khoản và dự án. Báo nhầm lưu lý do và người gửi trong hồ sơ cảnh báo.
