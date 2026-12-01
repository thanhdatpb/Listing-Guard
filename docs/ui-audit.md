# Kiểm kê giao diện Console ở chế độ workspace (ADR-075)

Ngày 2026-12-01, trên dữ liệu tổng hợp (`scripts/seed-perf-data.sh --exported --queue --dashboards`, 600 listing, 4 tài khoản bán, 2 project), tiếng Việt, bốn vai trò: chủ sở hữu (OWNER), LEAD, REVIEWER, SELLER.
Công cụ: `scripts/audit-console-ui.py` (lệnh ở [testing.md](testing.md)): mỗi trang ở 1440, 1024 và 390 px, sáng và tối; đo cuộn ngang; axe-core (WCAG 2.1 A, AA và best-practice) ở 1440 và 390 px. Ảnh nằm ngoài repo.
Trước = `origin/main` tại `d3a21ba6`. Sau = nhánh `feature/console-ui-polish`. Lượt cuối: 173 lượt mở trang (4 vai trò), 1.038 ảnh, không trang nào trả 5xx.
Ảnh trước: [menu cũ](images/console/ui8-menu-before-light.png). Ảnh sau: [chủ sở hữu](images/console/ui8-menu-owner-light.png), [seller, tối](images/console/ui8-menu-seller-dark.png), [mục Thêm](images/console/ui8-menu-more-open-light.png),
[tìm nhanh](images/console/ui8-palette-light.png), [tìm nhanh 390 px, tối](images/console/ui8-palette-narrow-dark.png), [trang lỗi](images/console/ui8-error-light.png), [trang lỗi 390 px, tối](images/console/ui8-error-narrow-dark.png),
[Việc cần làm 390 px](images/console/ui8-queue-narrow-light.png).

## 1. Trang theo vai trò

`200` mở được; `403`/`404` là không có quyền hoặc phần đang tắt (đúng quy ước).

| Trang (địa chỉ) | OWNER | LEAD | REVIEWER | SELLER |
| --- | --- | --- | --- | --- |
| Trang chủ `/console?view=home` | 200 | 200 | 200 | 200 |
| Việc cần làm `/console/workspace/queue` (kèm lượt sửa hàng loạt) | 200 | 200 | 200 | 200 |
| Bảng điều hành và báo cáo in `/console/workspace/dashboard`, `…/report` | 200 | 200 | 404 | 404 |
| Kho `/console/workspace` (có kết quả và rỗng) | 200 | 200 | 200 | 200 |
| Trang listing, lịch sử, soạn | 200 | 200 | 200 | 200 |
| Trang bộ, lịch sử, Customize | 200 | 200 | 200 | 200 |
| Thêm child `…/families/{id}/add-children` | 200 | 200 | 403 | 403 (bộ không phụ trách) |
| Tạo mới, Xuất file, Thay đổi chưa xuất, Thông báo | 200 | 200 | 200 | 200 |
| Hàng đợi duyệt `/console/workspace/review` | 200 | 200 | 200 | 404 |
| Tài khoản & template, yêu cầu của template, Nhập dữ liệu, Rà nền | 200 | 200 | 200 | 200 |
| Project và cài đặt, mẫu SKU `/console/projects` | 200 | 403 | 403 | 403 |
| Thành viên project, Brand, Hồ sơ rule | 200 | 200 | 403 | 403 |
| Watchlist, Thống kê, Báo cáo, Khóa API, Kiểm nhanh, Giải thích | 200 | 200 | 200 | 200 |
| Công cụ Sheet (bulk, so sánh, lịch sử, rà định kỳ), đang ẩn | 404 | 404 | 404 | 404 |
| Sẵn sàng (chỉ pilot), style guide (đang tắt hoặc chỉ ADMIN) | 404 / 403 | 404 / 403 | 404 / 403 | 404 / 403 |

## 2. Kết quả đo

| Phép đo | Trước | Sau |
| --- | --- | --- |
| Trang cuộn ngang (1440, 1024, 390) | 0 | 0 |
| axe serious/critical | `document-title`, `html-has-lang` (15 trang trả 404/403), `scrollable-region-focusable` (Rà nền, 390 px) | 0 |
| axe moderate | `landmark-one-main`, `region`, `page-has-heading-one` (các câu 404/403), `heading-order`, `landmark-unique` | `heading-order` (1 trang), `landmark-unique` (6 trang) |
| axe minor | `aria-allowed-role` (15 trang) | `aria-allowed-role` (15 trang) |

`scrollable-region-focusable` ở 390 px phụ thuộc thời điểm đo: script nay chờ 300 ms sau khi đổi cỡ cửa sổ, để script của trang kịp đánh dấu bảng cuộn là tới được bằng bàn phím.

## 3. Luồng chỉ dùng bàn phím

Đi bằng Tab, Enter, mũi tên, Esc và gõ chữ, vai trò LEAD, 1440 px, trên app demo:

| Bước | Kết quả | Số lần Tab |
| --- | --- | --- |
| Tab đầu tiên | "Bỏ qua tới nội dung" | 1 |
| Ctrl+K, gõ `PERF-BIG`, mũi tên, Esc | 8 kết quả; Esc đóng, focus về chỗ cũ | |
| Việc cần làm → "Sửa hàng loạt" của nhãn `Synthetic` | mở form | 88 |
| Chọn "Thay cụm từ" bằng mũi tên, gõ chữ thay, "Xem trước 61 listing" | bản xem trước | 22 |
| "Áp dụng cho 61 child ở 28 bộ" | hộp xác nhận nêu số dòng, số bộ, tác động, hoàn tác được; Esc đóng và trả focus | **160** |
| Xác nhận | "Đã sửa 61 dòng ở 28 bộ" | 3 |
| Mở một listing của lượt sửa | mở trang | 19 |
| "Gửi duyệt 1 dòng" | "Đã gửi duyệt 1 bộ (1 dòng)"; Hàng đợi duyệt có 1 bộ; menu hiện "1 đang chờ" | 26 |

Mọi điểm dừng Tab đã qua có viền focus nhìn thấy được (chế độ sáng); không lỗi script. Khi rà nền tắt, "Gửi duyệt" bị từ chối với câu "Chưa kiểm (chưa có kết quả cho nội dung này)", đúng cổng.
Đây là lượt đi bằng script chạy trên app demo, **chưa phải test tự động trong repo**.

## 4. Vấn đề theo trang

| Trang | Vấn đề | Loại | Trạng thái |
| --- | --- | --- | --- |
| Mọi trang (menu, project bật) | Mục "Tài khoản & template" bao quanh các mục project: liên kết lồng liên kết, mất icon và kiểu | bố cục, bàn phím | Đã sửa |
| Mọi trang (menu) | Menu hơn 20 mục, như nhau cho mọi vai trò | điều hướng | Đã sửa (menu theo vai trò) |
| Mọi trang | Không có cách tìm nhanh | điều hướng | Đã sửa (Ctrl+K) |
| `/console` | Không mở vào trang theo vai trò | điều hướng | Đã sửa |
| Địa chỉ 404/403 và công cụ Sheet đang ẩn | Trình duyệt nhận JSON hoặc trang trắng: không tiêu đề, không `lang`, không nút | trạng thái lỗi | Đã sửa (trang lỗi HTML) |
| Trang bộ (in) | Bản in còn nút, tab, bộ lọc, viền ô | in | Đã sửa: chụp ở chế độ in, trang bộ và báo cáo của bảng không còn nút và menu; ô chọn người phụ trách và ô đánh dấu mở chặn còn hiện |
| Kho, đổi trạng thái, duyệt | Chữ `HIGH`, `owner`, `error` trong câu tiếng Việt | chữ | Đã sửa |
| Menu | "Listing" thay vì "Kho" | chữ | Đã sửa ở menu; tiêu đề trang vẫn là "Danh sách listing" |
| Menu | Hàng đợi duyệt và Việc cần làm cùng icon; mục "Thêm" không có dấu đóng/mở (thấy ở ảnh của bản đang làm) | bố cục | Đã sửa |
| Trang chủ | "lỗi ERROR", "(HIGH)" | chữ | Chưa sửa: key dùng chung với trang chủ classic đang giữ từng byte |
| Việc cần làm | Rule chưa có tên tiếng Việt hiện mã (`title_all_caps`) | chữ | Chưa sửa (có từ trước) |
| Xem trước sửa hàng loạt | Cần 160 lần Tab qua các bộ mới tới nút "Áp dụng" khi có 28 bộ | bàn phím | Chưa sửa: nên có liên kết nhảy tới thanh áp dụng |
| Xem trước sửa hàng loạt | Nhóm không có chữ nằm ở ô nào ra "Không có dòng nào để áp dụng"; gặp ở dữ liệu tổng hợp (nhãn watchlist đã gỡ) | trạng thái | Giữ nguyên: đúng hành vi |
| Việc cần làm | Một nút chính trên mỗi thẻ việc (12 nút trên một trang) | bố cục | Chưa sửa: mỗi thẻ là một vùng |
| Trang bộ | Ba nút chính (đầu trang, thẻ Duyệt, thanh dưới lưới) | bố cục | Chưa sửa |
| Kho, 390 px | Danh sách là bảng cuộn ngang trong khung, chưa thành thẻ | bố cục | Chưa sửa |
| Trang bộ, trang duyệt, 390 px | Thanh thao tác ở đáy | bố cục | Đã có từ ADR-069/072; không đổi. Chưa kiểm bằng ảnh ở đúng vị trí cuộn |
| Bộ chọn project | `<form role="group">` (axe `aria-allowed-role`, minor) | truy cập | Chưa sửa |
| Thêm child | Tiêu đề h3 ngay sau h1 khi mở thành trang (`heading-order`) | truy cập | Chưa sửa: cùng fragment dùng trong drawer |
| Tài khoản, Rà nền, listing, Báo cáo | Hai vùng bảng cùng tên (`landmark-unique`) | truy cập | Chưa sửa |
| Mọi bảng, danh sách | Chưa rà đồng nhất phân trang, chọn nhiều, thanh hàng loạt, toast, hộp xác nhận; chưa thêm skeleton | nhất quán, hiệu năng cảm nhận | Chưa rà |
| Mọi trang | Danh sách phím tắt trong drawer "?" chưa ghi Ctrl+K (nút "Tìm nhanh" ghi phím) | bàn phím | Chưa sửa |

## 5. Nợ giao diện của ADR-068 → ADR-074

| Mục | Trạng thái |
| --- | --- |
| ADR-069: "Áp dụng giá trị này cho cả bộ" không có đường dùng khi không có script | Chưa xử lý |
| ADR-071: danh sách hơn 300 giá trị không thành ô chọn, chưa có ô tìm trong danh sách | Chưa xử lý |
| ADR-069: `lg-fam-*` là CSS của trang, chưa có component `gridCell` | Chưa xử lý |
| ADR-068: `css/pages/workspace-listing.css` chưa được trang cũ nạp | Chưa xử lý: cố ý để cờ tắt giữ nguyên HTML |
| ADR-072: trang duyệt chưa phân trang | Chưa xử lý: cần đổi truy vấn |
| ADR-073: sửa hàng loạt chạy đồng bộ, chưa có thanh tiến độ | Chưa xử lý: không thuộc PR giao diện |
| ADR-073: số cạnh menu có thể trễ 60 s | Giữ nguyên; số của Hàng đợi duyệt theo cùng quy tắc |
| ADR-074: chưa vẽ lịch sử số hiện trạng | Không thuộc UI-8 (nghiệp vụ mới) |
| Xoá CSS không còn dùng; mẫu style guide cho menu theo vai trò, tìm nhanh, trang lỗi | Chưa xử lý |

## 6. Chưa kiểm

Chưa thử với seller thật; chưa đọc lại chữ VI bằng người bản ngữ; chưa chạy Safari, Firefox hay trình đọc màn hình; chưa chụp lại ảnh cũ của README và của các mục trước trong workspace.md (chúng còn menu cũ); chưa kiểm viền focus ở chế độ tối trong lượt đi bàn phím; chụp và đo ở tiếng Việt (tiếng Anh được test tích hợp kiểm).
