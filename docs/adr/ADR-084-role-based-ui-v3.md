# ADR-084 — Giao diện theo vai trò bản 3: tên gọi, component, điểm mở rộng

**Trạng thái** Đề xuất · **Ngày** 2026-12-05

## Tên gọi và menu

Bảng này thay bảng tên trong [ADR-080 §3](ADR-080-role-based-console-and-app-api-ready-frontend.md#3-cấu-trúc-thông-tin-theo-vai-trò) cho các màn bản 3. Giữ khóa cũ khi cùng nghĩa. Tạo khóa mới khi phạm vi thay đổi. Chuyển màn theo từng đợt UX.

| Tên trước | Tên bản 3 | English | Khóa |
| --- | --- | --- | --- |
| Kho / Tất cả listing | Listing | Listings | `app.nav.listings`, `app.nav.listings.all` |
| Nhập dữ liệu | Nhập file | Import file | `app.nav.import` |
| Cảnh báo | Trademark | Trademark | `app.nav.trademark` |
| Kiểm cụm từ | Kiểm từ khóa, từ ADR-086 là **Kiểm nhanh** | Keyword check, then Quick check | `app.nav.keywordcheck`, `app.nav.quickcheck` |
| Xuất file | Xuất file | Export | `app.nav.export` |
| Đồng bộ ngược | Cập nhật từ sàn | Update from marketplace | `app.nav.marketplaceupdate` |
| Duyệt | Duyệt | Review | `app.nav.review` |
| Tình hình project | Tổng quan | Overview | `app.nav.projectstatus` |
| Tổng quan rủi ro trademark | Tổng quan | Overview | `app.nav.overview` |
| Cảnh báo toàn công ty | Trademark theo công ty | Company trademark | `app.nav.trademark` |
| Báo cáo kỹ thuật trong Quản trị | Báo cáo của CCO | Reports | `app.nav.companyreports` |
| Cài đặt | Cài đặt | Settings | `app.nav.settings` |
| Quản trị | Quản trị | Administration | `app.nav.admin` |
| Thử nghiệm | Thử nghiệm | Labs | `app.nav.labs` |
| Việc của tôi | Bộ lọc và ngăn kéo Cần xử lý trong Listing | Needs attention | `app.ui.attention` |

Dùng Listing cho parent, biến thể cho child, Tài khoản kèm brand, và Cần sửa ngay / Nên xem cho mức phát hiện.
Bỏ mục “Việc của tôi” trong bản 3 vì cùng một listing có thể xuất hiện ở hai nơi và người dùng phải chuyển màn để xử lý. Listing là điểm vào để lọc và làm việc, còn người duyệt mở hàng chờ Duyệt.

Thứ tự của SELLER, LEAD và CCO theo [phác thảo bản 3](../design/sketches/v3/README.md). REVIEWER và ADMIN dùng quy ước của ADR-080 trong thời gian chờ đối chiếu mục 2 của prompt bản 3.

| Vai trò | Menu bản 3 |
| --- | --- |
| SELLER | Listing · Trademark · Kiểm từ khóa (từ ADR-086: Kiểm nhanh) · Xuất file |
| LEAD | Tổng quan · Duyệt · Listing · Trademark · Cài đặt |
| REVIEWER | Duyệt |
| OWNER (CCO) | Tổng quan · Trademark · Báo cáo |
| ADMIN | Quản trị · Thử nghiệm theo quyền hiện có |
| PRODUCT_DESIGN, MARVEL | Rỗng |

Nhập file mở từ Listing, Cập nhật từ sàn mở trong Xuất file. Giữ các liên kết Console theo ADR-080.

## Component

Theo [ADR-083](ADR-083-react-frontend-for-role-based-app.md), dùng React/TypeScript, React Aria Components và token Tailwind của FE-0. Import trực tiếp từ `web/src/ui/`. Style guide dành cho ADMIN tại `/app/_styleguide` dùng dữ liệu tổng hợp, hỗ trợ sáng/tối và 1440/390 px. Màn nghiệp vụ tiếp tục dùng view model tính ở Java. Mỗi trang có một vị trí dành cho AlertStrip.

IndexTable nhận trang và số đếm từ server. VariantGrid dùng TanStack Table, gửi cả thao tác dán để server kiểm và nằm sau import động của route sửa listing. UX-2 nối dữ liệu thật. Các component tương tác có kiểm thử bàn phím và axe.

## Điểm mở rộng

Java lọc khai báo tab theo cờ và quyền rồi đưa danh sách vào view model. Pilot dùng CONTENT, ASSETS, HISTORY. Registry TypeScript tra id để tải component khi mở. Tab tắt vắng trong payload và loader của nó không chạy.

`PreviewZone` nhận IMAGE, APLUS, VIDEO, TEXT theo tên vùng của [Product Preview Studio](https://github.com/Happy-Creative-LLC/HappyC_Product_Preview_Studio). Ở bản tham chiếu, APLUS là tên vùng được ghi trong mã, còn ô tải ảnh A+ hiện mang `data-zone="IMAGE"`. `AnchorRef` nhận CELL, ASSET hoặc PREVIEW_ZONE. Góp ý hiện có đọc thành CELL. Hai vai dự phòng chỉ có khai báo và menu rỗng. Các điểm mở rộng Preview chưa xuất hiện trong giao diện. Không cần migration.

## Phụ lục · "Kiểm nhanh" (ADR-086)

Mục "Kiểm từ khóa" của SELLER đổi tên thành **Kiểm nhanh** khi màn `/app/check` bật (`listing-guard.app.quick-check.enabled`). Khóa mới `app.nav.quickcheck`; khóa
`app.nav.keywordcheck` giữ lại cho trang Console cũ và cho khi cờ tắt. Màn có hai tab: **Listing** (`/app/check`, chỗ của QC-1, hiện tại chỉ có liên kết tới
`/console/bulk`) và **Từ khóa** (`/app/check/keywords`). `/app/keywords` chuyển hướng sang tab Từ khóa. Mục "Trademark" giữ tên; trong màn, bốn tab là Cần sửa ngay,
Nên xem, Đã xử lý, Báo nhầm. Chi tiết ở [ADR-086](ADR-086-trademark-by-mark-and-quick-check.md).

