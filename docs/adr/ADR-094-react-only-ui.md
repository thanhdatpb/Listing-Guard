# ADR-094 · Giao diện chỉ còn React ở `/app`

**Trạng thái** Đã chấp nhận · 11/12/2026 · không có migration · thay phần chạy song song của [ADR-083](ADR-083-react-frontend-for-role-based-app.md) và
[ADR-084](ADR-084-role-based-ui-v3.md)

## Bối cảnh

ADR-083 và ADR-084 đưa bản 3 vào từng đợt: mỗi màn React có cờ riêng, trang Console cũ làm đường lùi, đăng nhập và quản trị ở lại Thymeleaf. Cách đó phục vụ
người đang dùng thật. Hiện chưa có người dùng nào ngoài chủ sở hữu, người vừa phát triển vừa dùng hệ thống trên một VPS. Hai giao diện làm mỗi thay đổi phải
sửa hai nơi.

## Quyết định (của chủ sở hữu)

- `/app` là giao diện duy nhất. Không chạy song song, không mở dần, không có đường về Console. Cần lùi thì lùi bằng lịch sử git và triển khai lại.
- Giữ nguyên: `/api/v1`, MCP, SDK, job theo lịch, đăng nhập magic link (và Cloudflare Access) ở server, mọi bảng cơ sở dữ liệu.
- Chữ mức rủi ro: "Cần sửa ngay", "Nên xem", "Ổn". Ba chữ này chỉ dành cho kết quả đã kiểm đủ; chưa kiểm được hoặc kiểm một phần không bao giờ ghi "Ổn".
- Tên "Khuôn mockup" và "Bộ ảnh" để dành cho đợt sau. "Listing" là parent của Amazon, "biến thể" là child.
- Menu theo vai như ADR-084 (REVIEWER theo ADR-085: Duyệt · Listing). PRODUCT_DESIGN có menu rỗng.

## Giữ từ ADR-083 và ADR-084

Java quyết định quyền, nghiệp vụ, trạng thái và dựng view model; React hiển thị và gửi thao tác. Cùng origin, cùng phiên, CSRF qua `X-XSRF-TOKEN`.
Ngân sách của [docs/frontend.md](../frontend.md). Mọi chữ có khóa VI và EN. Tài nguyên đi từ máy chủ ứng dụng.

## Thay đổi

| Trước | Từ nay |
| --- | --- |
| Cờ riêng cho mỗi màn, tắt thì về Console | Không còn cờ màn; `listing-guard.app.web.enabled` là công tắc duy nhất |
| `classicHref`, trang chờ của màn chưa dựng | Xóa |
| Đăng nhập, quản trị bằng Thymeleaf | React |
| `/console/**` phục vụ trang | 301 tới màn tương ứng của `/app`, theo bảng của [kiểm kê](../console-inventory.md) |
| Thư viện component Thymeleaf và quy tắc của nó | `web/src/ui/` |

## Cách làm

Thứ tự theo [kiểm kê](../console-inventory.md): nền React dùng chung, đăng nhập, nhập và xuất, duyệt, tổng quan và cài đặt, hấp thụ phần còn lại, rồi mới xóa
Console. Cho tới bước xóa, trang Console vẫn chạy để `main` luôn triển khai được; đó là trạng thái trung gian của việc chuyển, không phải chạy song song cho
người dùng. Logic nằm trong controller Console được đưa vào service trước khi controller bị xóa, và test của service ở lại.

## Hệ quả

- Không còn đường dùng khi trình duyệt tắt JavaScript. Console chạy được không script (ADR-065); `/app` thì không.
- Chuyển hướng 301 được trình duyệt nhớ; ánh xạ sai khó thu hồi, nên có test cho từng dòng.
- Hỗ trợ hai bản gần nhất của Chrome, Edge, Firefox, Safari.
- Các bảng chỉ còn được ghi hoặc không còn nơi đọc được liệt kê, không xóa.
