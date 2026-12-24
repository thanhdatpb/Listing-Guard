# Cấp và thu hồi quyền rà nhãn hiệu

1. Triển khai ứng dụng có migration Flyway `V107__trademark_reviewer_access.sql`.
   Membership hiện có mặc định vẫn hoạt động.
2. Dùng tài khoản console đã được cấp cho đúng công ty. Người vận hành có
   quyền chạy admin job đặt vai trò tài khoản. Với stack Compose có service
   `admin`, dùng đúng file Compose và biến môi trường của stack đang chạy.

   ```sh
   docker compose -f docker-compose.prod.yml --profile prod --profile admin run --rm admin account role 'reviewer@example.test' TRADEMARK_REVIEWER
   ```

3. Owner hoặc Admin mở **Quản trị → Mọi người**, Lead mở **Cài đặt → Thành
   viên project**; chọn dự án và thêm tài khoản với vai trò **Người duyệt**
   (`REVIEWER`). Lặp lại cho từng dự án được giao. Muốn chuyển một tài khoản đang là Seller hoặc Lead trong
   dự án sang công việc này, gỡ membership cũ và thêm lại với `REVIEWER`.
4. Mở `/app` bằng tài khoản đó và kiểm tra bộ chọn **Dự án được giao**. Kiểm
   tra quyền bằng một listing tổng hợp trong dự án được giao và một listing
   ngoài phạm vi.

Dùng **Khóa truy cập** ở trang **Thành viên project** khi cần giữ membership để
mở lại sau. Dùng **Gỡ** để thu hồi membership. Thay đổi có hiệu lực từ request kế tiếp. Khi điều
chuyển sang một công việc khác, người vận hành kiểm tra mọi membership cũ
trước khi đổi vai trò tài khoản. Vai trò `MEMBER` dùng lại quyền nghiệp vụ của
các membership đang hoạt động.

Cảnh báo cần cấu hình cảnh báo theo dự án và audit nền. Hàng đợi yêu cầu
sửa cần review workflow và chính sách yêu cầu review của dự án. Xem
[kiểm tra catalog trên VPS](../trademark-readiness/05-vps-verification-runbook.md).
