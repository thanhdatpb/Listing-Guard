# Phác thảo giao diện bản 3

Phác thảo giao diện bản 3, đã chốt 04/12/2026. Nguồn: canvas
<https://claude.ai/artifact/NEKaWLB3zLoHT899eB3MSv> (trang Bản 3 · Listing Guard).

Dữ liệu trong ảnh là dữ liệu giả (listing, SKU, tài khoản bán, brand, trademark, email, số liệu). Tên công ty và
tên project trên ảnh có thể trùng tên dùng trong nội bộ, nên cân nhắc trước khi chuyển ảnh ra ngoài.

## Danh sách ảnh

| File | Màn | Vai | Prompt |
|---|---|---|---|
| [01-dang-nhap.png](01-dang-nhap.png) | Đăng nhập | Mọi vai | chưa ghép |
| [02-dang-nhap-da-gui-link.png](02-dang-nhap-da-gui-link.png) | Đăng nhập: đã gửi link | Mọi vai | chưa ghép |
| [03-dang-nhap-truong-hop-khac.png](03-dang-nhap-truong-hop-khac.png) | Đăng nhập: link hết hạn, chưa có quyền, chọn project | Mọi vai | chưa ghép |
| [04-listing.png](04-listing.png) | Listing (trang mở đầu) | Seller | chưa ghép |
| [05-nhap-file.png](05-nhap-file.png) | Nhập file | Seller | chưa ghép |
| [06-sua-listing-noi-dung.png](06-sua-listing-noi-dung.png) | Sửa listing, tab Nội dung | Seller | chưa ghép |
| [07-sua-listing-anh.png](07-sua-listing-anh.png) | Sửa listing, tab Ảnh | Seller | chưa ghép |
| [08-trademark.png](08-trademark.png) | Trademark | Seller | chưa ghép |
| [09-kiem-tu-khoa.png](09-kiem-tu-khoa.png) | Kiểm từ khóa | Seller | chưa ghép |
| [10-xuat-file.png](10-xuat-file.png) | Xuất file | Seller | chưa ghép |
| [11-lead-duyet.png](11-lead-duyet.png) | Duyệt | Lead | chưa ghép |
| [12-lead-tong-quan.png](12-lead-tong-quan.png) | Tổng quan project | Lead | chưa ghép |
| [13-lead-cai-dat.png](13-lead-cai-dat.png) | Cài đặt project | Lead | chưa ghép |
| [14-cco-tong-quan.png](14-cco-tong-quan.png) | Tổng quan | CCO | chưa ghép |
| [15-cco-dien-thoai.png](15-cco-dien-thoai.png) | Tổng quan trên điện thoại, mở từ email | CCO | chưa ghép |

Các prompt liên quan tới bản 3 mang mã UX-1…UX-9. Bảng ghép từng màn với từng mã chưa có trong repo.

## Ma trận triển khai

| Màn | Route đang dùng | Bằng chứng W1 |
|---|---|---|
| 01–03 · Đăng nhập | `/login`, `/login/verify` | Luồng magic link dùng để mở phiên kiểm thử. Đối chiếu từng trạng thái với phác thảo nằm ngoài bộ V3 W1. |
| 04 · Listing | `/app/listings` | Đã ghép V3 · SELLER |
| 06 · Sửa listing, Nội dung | `/app/listings/:id` | Đã ghép V3 · SELLER |
| 07 · Sửa listing, Ảnh | `/app/listings/:id/images` | Đã ghép V3 · SELLER |
| 08 · Trademark | `/app/trademark` | Đã ghép V3 · SELLER |
| 09 · Kiểm từ khóa | `/app/check/keywords` | Đã ghép V3 · SELLER |
| 11 · Duyệt | `/app/review` | Đã ghép V3 · LEAD |
| 13 · Cài đặt project | `/app/projects/accounts` | Đã ghép V3 · LEAD (trang tài khoản và template). Trong fixture Spring W1, menu LEAD mở trang thành viên. Địa chỉ tài khoản trực tiếp hiển thị trạng thái không tìm thấy. |
| 05 · Nhập file | `/app/import` | Có luồng React. Chờ đối chiếu V3. |
| 10 · Xuất file | `/app/export` | Có luồng React. Chờ đối chiếu V3. |
| 12 · Tổng quan project | `/app/overview` | Có trang LEAD. Chờ đối chiếu V3. |
| 14 · Tổng quan CCO | `/app/overview` | Có trang OWNER. Chờ đối chiếu V3. |
| 15 · Tổng quan CCO mở từ email | `/app/overview` là trang tổng quan OWNER | Chờ đối chiếu V3 và kiểm luồng từ email. |

Xem [mốc W1](../../../ui-baseline/2026-12-18-web-v3-quality-gate.md) để biết cấu hình, kết quả và ảnh chụp của các màn đã ghép.

## Ảnh chưa làm trong đợt này

Ảnh của các trang "Sau này · Preview" (tab Xem trước, Team thiết kế, trang tìm kiếm) nằm trong thư mục
`_preview-chua-lam/`, chỉ để tham khảo, không làm trong đợt này. Đợt tải này không có ảnh nào thuộc nhóm đó, nên
thư mục chưa được tạo.
