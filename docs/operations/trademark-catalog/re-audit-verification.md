# Kiểm chứng việc rà lại sau đổi catalog

1. Trong **Quản trị → Dữ liệu trademark**, đối chiếu bản đang phục vụ với bản đã được duyệt. Khi follow, đợi refresh trên các instance trước khi đọc tiến độ. Các lần đồng bộ có thể nhập bản mới trong khi runtime vẫn ghim bản cũ.
2. Kiểm tra background audit và auto-start đang bật. Mở **Lịch sử audit**. Worker so context theo tài khoản, ghi job có phiên bản đích và dùng lease hiện có. Lượt chạy hết lease được nhận lại bằng cùng ID và dùng lại kết quả đủ bằng chứng của lượt đó nếu đầu vào vẫn khớp. Lượt audit một phần đã thấy bản mới sẽ không che lượt rà toàn tài khoản.
3. Đối chiếu kết quả một listing ở mỗi trạng thái thích hợp như Sẵn sàng, Đã xuất và Đang bán. Xác nhận bản audit mới, số dòng thất bại, listing bị giữ trong strict khi bằng chứng vẫn cũ và cảnh báo đúng project. Audit không chuyển trạng thái đăng hoặc sửa nội dung listing. Các findings trước khi đổi catalog được lưu trong lịch sử, còn đánh dấu rủi ro mới và gửi cảnh báo đi qua quy trình hiện hành.
4. Với lượt thất bại hoặc thiếu dữ liệu đầu vào, sửa nguyên nhân rồi dùng nút **Rà lại** đúng tài khoản từ màn hình audit. Kiểm tra trạng thái và phiên bản ở lượt mới. Đừng suy ra mọi listing đã đủ điều kiện chỉ từ việc job kết thúc. Dùng preview strict để kiểm tra quyết định cuối.
5. Xác minh người có quyền project thấy cảnh báo ở `/app/trademark`. Email tùy chọn được kiểm riêng. Với OCR, xác nhận workspace assets và sidecar được cấu hình rồi thử trên ảnh tổng hợp.

Theo dõi bằng màn hình và bằng lệnh đọc đã có trong repo.

```bash
scripts/vps/pilot-readiness.sh
scripts/vps/trademark-readiness.sh --compose --json
```

Mỗi bản theo activation có ngữ cảnh riêng, kể cả khi kích hoạt lại cùng version. Lần nâng cấp đầu tiên có thể tạo một đợt rà để ghi ngữ cảnh mới. Bộ đếm màn hình và trạng thái job là căn cứ theo dõi, còn quyết định xuất strict dựa trên bằng chứng từng listing. [Chính sách strict và hướng dẫn pilot](../trademark-readiness/strict-export-rollout.md)
