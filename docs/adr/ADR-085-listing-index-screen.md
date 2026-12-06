# ADR-085 · Màn Listing (`/app/listings`) và `GET /app-api/listings`

**Trạng thái** Đề xuất · 06/12/2026 · không có migration

Màn mở đầu của SELLER trong bản 3 ([ADR-084](ADR-084-role-based-ui-v3.md)), thay trang "Kho" của Console.
Làm theo phương án C của [ADR-083](ADR-083-react-frontend-for-role-based-app.md): Java quyết định việc nào cần xử lý,
thứ tự, nút nào hiện và người này được làm gì; React chỉ vẽ view model.

## View model

`ListingIndexView` (package `api.app.listings`) gồm tiêu đề phụ, thanh cảnh báo, các tab có số đếm, bộ lọc đã áp dụng cùng lựa chọn của từng bộ lọc,
các hàng, phân trang, việc làm hàng loạt được phép, đường dẫn và lý do trống. Một lần gọi `GET /app-api/listings` đủ cho dữ liệu đầu tiên.
Query: `project`, `tab`, `q`, `account`, `owner`, `issue`, `page`, `size` (mặc định 50, tối đa 200). Có hợp đồng JSON mẫu ở
`api/src/test/resources/app-api/listings/`. Ba địa chỉ phụ cùng nhóm `app-api`:

- `GET /app-api/listings/export?format=tsv|csv` trả đúng các hàng của bộ lọc (SKU, tên, tài khoản, vấn đề, trạng thái) cho nút "Chép để dán vào Sheet"
  và tải CSV. Tối đa 5.000 hàng. Ô bắt đầu bằng `= + - @`, tab hoặc xuống dòng được thêm dấu nháy đơn đầu ô để Sheet không chạy thành công thức.
- `POST /app-api/listings/send` gọi `ReviewService.send` như Console; `POST /app-api/listings/assign` gọi `QueueService.assign` theo từng project.
  Quyền, lịch sử và chặn xuất giữ nguyên; kết quả trả từng hàng bị từ chối kèm lý do. 1–200 listing mỗi lần, cần token CSRF.

## "Cần xử lý"

Dựng từ các đơn vị của hàng đợi ([ADR-073](ADR-073-risk-ordered-work-queue-impact-preview-and-verified-bulk-fixes.md)) để hai nơi không bao giờ lệch nhau: có trademark
nguy cơ cao ("Cần sửa ngay"), lỗi (thiếu cột bắt buộc của template là một loại riêng), góp ý chưa xử lý, hoặc bị chặn xuất. Nhãn nguy cơ vừa và cảnh báo
chỉ là "Nên xem" và không vào tab. Thứ tự theo điểm của hàng đợi; bộ bị chặn xuất lên trước mọi thứ. Hàng bằng điểm xếp theo id nên thứ tự không đổi giữa
hai lần đọc. Thanh cảnh báo nêu listing đang bán có trademark "Cần sửa ngay" nặng nhất và số bộ khác cùng cảnh. `ListingAttention` là hàm thuần có test
từng con số.

## Bộ lọc và vai

- Người bán mở màn với "Tôi phụ trách", các vai khác với "Cả project". Bộ lọc `owner`, `account`, `issue` được nhớ cho từng tài khoản trong
  `workspace_family_pref` (khóa `families.listings.filters`), chung cơ chế với các trang gia đình. Thứ tự ưu tiên: yêu cầu, giá trị đã nhớ, mặc định.
- Project theo `WorkspaceAccess.scope`, như Console: không có project nào thì không có hàng. Số đếm các tab, hàng và tiêu đề phụ đều lọc theo project được phép.
- Menu trên cùng theo vai nằm ở `AppWebNav` (SELLER: Listing · Trademark · Kiểm từ khóa · Xuất file; LEAD: Tổng quan · Duyệt · Listing · Trademark · Cài đặt;
  REVIEWER: Duyệt · Listing; OWNER: Tổng quan · Trademark · Báo cáo). Mục chưa có màn React trỏ tới trang Console tương ứng. Thanh bên Thymeleaf
  (`AppNavService`) không đổi, nên khi tắt `listing-guard.app.nav.enabled` Console cũ chạy như trước.
- Nút người dùng lấy chữ cái đầu của tên hiển thị (V82), nếu chưa có thì của e-mail. `Nav` thêm trường `displayName`; số đếm trên menu là màu trung tính.

## Công tắc

`listing-guard.app.listings.enabled` (mặc định bật, kèm `listing-guard.app.web.enabled` và `listing-guard.app.nav.enabled`). Tắt thì `/app/listings`
chuyển về `/console/workspace`, menu trỏ về Console và các địa chỉ `/app-api/listings*` trả 404. Có test cho trạng thái tắt.

## Truy vấn

Một câu SQL cho trang (cắt trang trong truy vấn con rồi mới đọc số biến thể và lần cập nhật con bằng `LATERAL`), một cho số đếm các tab, một cho phần
đầu. Hàng đợi đọc theo cache của nó. Test ngân sách đo ≤ 15 câu SQL và < 150 KB JSON cho trang 200 hàng. Ngân sách này chưa đo trên 100.000 listing
(`lg-perf-db` đã xoá, xem PR).

## Bundle: nút, tab và ô chọn dùng phần tử gốc

Khung + Listing với React Aria Components đo 145,6 KB gzip, vượt 120 KB. `ActionButton`, `Tabs` và ô chọn của `IndexTable` chuyển sang `<button>`,
`role="tab"` có bàn phím theo mẫu ARIA và `<input type="checkbox">`: cùng props, cùng thao tác bàn phím, bớt khoảng 39 KB gzip. React Aria vẫn dùng cho
Dialog, Menu, DropZone và VariantGrid. Kết quả khung + Listing 106,5 KB JS, 5,5 KB CSS. Chunk React Aria giờ chỉ tải cùng các ví dụ tương tác của
trang style guide, nên giới hạn riêng của route đó trong `size.mjs` nâng từ 60 lên 75 KB (style guide + ví dụ cộng lại nhỏ hơn trước: 76,6 so với 80,7 KB).

## Giới hạn đã biết

- Ảnh nhỏ của hàng là ô giữ chỗ vì chưa có endpoint ảnh thu nhỏ.
- Bộ mồ côi (biến thể không còn listing cha) chưa liệt kê.
- Tab "Đang bán" gồm cả trạng thái "Đã xuất" (xuất rồi nhưng chưa xác nhận đăng).
- Mục menu Trademark trỏ tới danh sách cũ `?check=NEW_RISK` cho tới khi màn cảnh báo ([ADR-077](ADR-077-project-trademark-alerts.md)) có route React.
- Gửi duyệt và đổi người phụ trách chưa có hoàn tác; gửi duyệt cập nhật trạng thái ngay (lạc quan) và quay lại nếu máy chủ từ chối.
