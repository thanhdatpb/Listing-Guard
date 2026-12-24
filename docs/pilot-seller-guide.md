# Hướng dẫn người bán dùng Listing Guard `/app`

> Hình minh họa, nếu bổ sung sau, chỉ được chụp từ dữ liệu demo tổng hợp.

## 1. Chuẩn bị listing

Đăng nhập bằng email đã được mời, rồi chọn đúng project và tài khoản bán hàng. Trong **Listing**, chọn **Tạo listing** để nhập từng sản phẩm, hoặc mở **Nhập file** để đưa nhiều dòng từ file xuất hoặc template vào workspace. Khi nhập file, xem trước các cột và lỗi, xác nhận ánh xạ cột rồi mới lưu. Giữ một SKU nhất quán trong cùng tài khoản; SKU này giúp nối kết quả Amazon với listing sau khi xuất.

## 2. Kiểm tra, sửa và gửi duyệt

Mở listing để xem nội dung, ảnh và kết quả kiểm tra. **Cần sửa ngay** là vấn đề cần xử lý trước; **Nên xem** cần người phụ trách đọc lại; **Ổn** là phần đã kiểm tra không thấy vấn đề; **Chưa kiểm** nghĩa là chưa có kết quả đủ dùng. Sửa trong trình biên tập, lưu và kiểm tra lại. Nếu listing cần người duyệt, dùng bước **Gửi duyệt** và chờ quyết định trước khi xuất.

Khung **Còn n việc trước khi gửi duyệt** cạnh nội dung gom các vấn đề theo nguyên nhân, việc nặng nhất ở trên. Một nhãn nằm ở mười dòng là một việc:

- **Thay ở mọi chỗ** và **Điền cho các dòng thiếu** cho xem trước từng ô, rồi đưa vào lưới. Chưa có gì được lưu cho tới khi bạn bấm lưu.
- **Đến chỗ cần sửa** mở đúng ô.
- **Giữ lại và ghi lý do** dành cho mục **Nên xem** bạn quyết định giữ. Lý do lưu cùng tên bạn và ngày ghi. Chỉ phải ghi lại khi chữ hoặc ảnh ở chỗ đó đổi, hoặc khi mức báo tăng lên; sửa ô khác hay dữ liệu trademark mới thì không.
- **Nhờ designer gửi bản mới** dành cho chữ hoặc hình nằm trên thiết kế.

Khi xong, bấm **Gửi duyệt** ở khung **Duyệt listing này** trên cùng trang, hoặc ở dòng của listing trong danh sách. Danh sách **Listing** nói vì sao từng listing cần xử lý và việc tiếp theo; chọn **Theo nguyên nhân** để sửa một nguyên nhân cho nhiều listing cùng lúc. Máy có thể bỏ sót logo, nhân vật và câu chữ, nên hãy tự xem lại chữ và ảnh.

Kết quả kiểm tra của Listing Guard và phản hồi từ Amazon là hai nguồn riêng. Một listing không có lỗi trong Processing Report chưa có nghĩa là đã đăng bán.

## 3. Xuất và tải lên Seller Central

Trong **Xuất file**, chọn tài khoản, template và phạm vi listing. Xem bản xem trước và các dòng bị chặn; chỉ tải file khi nội dung và template đúng. Tự tải file này lên Seller Central. Listing Guard không gửi file tới Amazon.

Sau khi Seller Central xử lý, tải **Processing Report** của đúng lần tải lên về máy. Giữ file đó ngoài repository và chia sẻ theo quy trình nội bộ của công ty.

## 4. Đọc Processing Report và sửa lại

Trong `/app`, cạnh **Xuất file** và **Đã đăng**, mở **Tải Processing Report**. Chọn đúng tài khoản đã xuất, tải file lên và xem tổng số dòng, lỗi, cảnh báo, SKU khớp và SKU không thuộc hệ thống. Mở liên kết của từng listing để đọc nguyên văn thông báo từ Amazon trong **Kết quả Amazon**. Nếu file có bố cục chưa được nhận diện, ghi lại tên các cột và nhờ người phụ trách cập nhật bộ tên cột; đừng tự đoán cột.

Với listing có lỗi, chọn **Đưa về nháp để sửa**, sửa nội dung và chạy lại kiểm tra, duyệt và xuất. Khi nội dung đã thay đổi, nhãn **đã sửa sau report** cho biết thông báo cũ thuộc phiên bản trước. Tải file mới lên Seller Central, lấy Processing Report mới rồi lặp lại bước này. Chỉ xác nhận **Đã đăng** trên màn hình tương ứng sau khi kiểm tra trạng thái thực tế ở Seller Central.

Nếu cần hỗ trợ, gửi người phụ trách tên màn hình, thời điểm và mã listing nội bộ. Không gửi dữ liệu người mua hay nội dung file thật vào issue hoặc repository.
