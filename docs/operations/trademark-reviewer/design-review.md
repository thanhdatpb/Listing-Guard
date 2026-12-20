# Kiểm tra thiết kế (chữ in và ảnh)

Dành cho người bán và người duyệt. Quyết định kỹ thuật: [ADR-107](../../adr/ADR-107-design-review-and-human-confirmation.md).

## Bật cho một project

Cài đặt project, mục **Người duyệt xác nhận thiết kế** (`design.review`). Mặc định **Không bắt buộc**: quy trình giữ như cũ, mục "Chữ in trên thiết kế" vẫn xem và xác nhận được. Chọn **Bắt buộc người duyệt xác nhận** thì listing chỉ được phê duyệt, đánh dấu sẵn sàng, xuất hoặc đăng khi thiết kế đã được xác nhận đúng như hiện tại. Ghi đè (override) không mở được chốt này.

## Việc của người bán

1. Nhập đúng chữ in trên sản phẩm vào ô **Chữ in trên thiết kế**, mỗi dòng in là một dòng. Tối đa 2000 ký tự.
2. Nếu sản phẩm không in chữ, mở mục "Chữ in trên thiết kế" trên listing và bấm **Thiết kế không có chữ**.
3. Tải ảnh thiết kế (không chỉ mockup) vào listing.
4. Gửi duyệt. Khi project bắt buộc xác nhận, listing chưa có chữ và chưa xác nhận "không có chữ" thì không gửi được.

## Danh sách kiểm của người duyệt

Với **từng** dòng trong bộ (chọn ở ô Listing):

- [ ] Mở từng ảnh thiết kế ở kích thước đầy đủ.
- [ ] Đối chiếu chữ nhìn thấy trên ảnh với **Chữ in hiện tại**: đủ, đúng chính tả, đúng dòng.
- [ ] Nếu ghi "Thiết kế không có chữ": ảnh thật sự không có chữ, kể cả chữ nhỏ, chữ cách điệu, chữ viết tay.
- [ ] Tự nhìn logo, nhân vật, hình minh họa, slogan, tên đội, tên người nổi tiếng. Hệ thống **không** nhận ra những thứ này.
- [ ] Xem **Thay đổi so với bản đã duyệt** và số ảnh thêm, ảnh đã xóa.
- [ ] Đọc các cảnh báo bằng chứng còn thiếu (chưa có ảnh, chưa đọc được chữ, chỉ đọc được một phần, không đọc thấy chữ).
- [ ] Xem kết quả kiểm nhãn hiệu của listing; ba mức rủi ro không đổi vì việc xác nhận thiết kế.
- [ ] Bấm **Tôi đã kiểm tra thiết kế này**. Nếu báo thiết kế đã thay đổi, xem lại rồi mới xác nhận.
- [ ] Phát hiện vấn đề: bấm **Yêu cầu sửa** và ghi rõ dòng, ảnh cần sửa. Đã lỡ xác nhận thì **Hủy xác nhận**.

Project không cho tự duyệt thì không tự xác nhận được thiết kế của mình (listing mình phụ trách, ảnh mình tải, xác nhận "không có chữ" do mình ghi).

## Khi nào xác nhận hết hiệu lực

Đổi chữ in, đổi xác nhận "không có chữ", thêm, xóa hoặc thay ảnh: trạng thái thành **Thiết kế đã thay đổi**, cần kiểm tra lại. Đọc lại chữ trong ảnh không làm hết hiệu lực. Lịch sử các lần xác nhận và hủy được giữ nguyên.

## Giới hạn của việc đọc chữ trong ảnh

- Chỉ đọc chữ. Không nhận ra logo, nhân vật, tác phẩm có bản quyền hay kiểu dáng.
- Có thể sai hoặc bỏ sót: chữ cách điệu, chữ cong, chữ xoay, chữ nhỏ, độ tương phản thấp, chữ tiếng Việt có dấu.
- **Không đọc thấy chữ không có nghĩa thiết kế an toàn.**
- Khi dịch vụ đọc chữ tắt hoặc lỗi, ảnh hiện "chưa đọc được"; người duyệt tự xem ảnh.

## Giới hạn khác

- Thay ảnh sau khi phê duyệt không đổi trạng thái listing; khi bật chính sách, chốt xuất file giữ listing đến khi được xác nhận lại. Khi tắt chính sách, chỉ có cảnh báo trên màn hình.
- Ảnh đã xóa chỉ được đếm, không xem lại được.
- Bản đã duyệt quá cũ có thể không còn trong lịch sử để so sánh.

## Triển khai

1. Cập nhật ứng dụng (Flyway chạy V104, chỉ thêm bảng).
2. Chọn một project thử, đảm bảo có người duyệt khác người bán.
3. Để người bán nhập chữ hoặc xác nhận không có chữ cho các listing đang làm.
4. Bật **Bắt buộc người duyệt xác nhận**. Listing đã phê duyệt nhưng chưa xác nhận thiết kế sẽ bị giữ khi xuất cho đến khi được xác nhận.
5. Quay lại: chọn **Không bắt buộc**. Lịch sử vẫn còn.
