# ADR-075 — Console UI consolidation before the pilot

- Trạng thái: Proposed
- Liên quan: ADR-040–042, ADR-058, ADR-060, ADR-064 → ADR-074.
- Phạm vi: **UI-8, đợt 1**. Không nghiệp vụ mới, không migration, không đổi `/api/v1`, SDK, MCP, ruleset, `analysisVersion`, OpenAPI. Không thêm dependency. Chế độ classic giữ nguyên HTML.
- Số: 038 để dành; **075** trống trên `origin/main` (`d3a21ba6`), không có PR mở ngày 2026-12-01. Không dùng V72.

## Bối cảnh

Console sắp trình CCO và sẽ được 15–18 seller dùng hằng ngày. Các màn đến từ nhiều PR. Kiểm kê ngày 2026-12-01 ([ui-audit.md](../ui-audit.md)) trên dữ liệu tổng hợp, bốn vai trò, 1440/1024/390 px, sáng và tối, axe-core:

- Không trang nào cuộn ngang.
- Lỗi axe mức serious chủ yếu nằm ở câu trả lời 404/403: trình duyệt nhận JSON của API, không có `<title>`, `lang`, `<main>`.
- Menu workspace khi bật project có **liên kết lồng trong liên kết** (mục "Tài khoản & template" bao quanh các mục project): trình duyệt tự tách, mục mất icon và kiểu.
- Menu như nhau cho mọi vai trò, dài hơn 20 mục.

## Quyết định

### 1. Menu theo vai trò
Chỉ ở chế độ workspace và khi project bật (`roleNav`, `RoleNavAdvice`). Không có vai trò project thì menu là menu đầy đủ của ADR-064. Vai trò đọc từ grant của request.

| Vai trò | Danh sách ngắn, theo thứ tự (mục chỉ hiện khi phần đó bật) |
| --- | --- |
| SELLER | Việc cần làm, Kho, Thay đổi chưa xuất |
| REVIEWER | Hàng đợi duyệt, Kho |
| LEAD | Bảng điều hành, Việc cần làm, Hàng đợi duyệt, Kho, Thay đổi chưa xuất, Hồ sơ rule |
| OWNER, ADMIN | như LEAD, thêm Cài đặt project; ADMIN không có Bảng điều hành (ADR-074) |

Mọi trang còn lại mà người đó được mở nằm dưới **Thêm** (`<details>`, dùng được bằng bàn phím và không cần script, tự mở khi trang đang xem nằm trong đó). "Cài đặt project" trỏ tới `/console/projects`, trang chỉ mở cho OWNER và ADMIN; lead vẫn vào Thành viên project, Brand và Hồ sơ rule.

Hàng đợi duyệt hiện số bộ đang chờ trong các project người đó được duyệt (`GET /console/workspace/review/badge`, hỏi sau khi trang đã dựng, như số của Việc cần làm). Tham số `project` của địa chỉ được giữ trên các liên kết của danh sách ngắn; giá trị không phải UUID hay `all` bị bỏ.

### 2. Trang mở đầu theo vai trò (mở rộng ADR-058 và ADR-073 §9)
`/console` ở chế độ workspace, khi hàng đợi bật: lead → Bảng điều hành (khi bật), reviewer → Hàng đợi duyệt, người có việc của mình → Việc cần làm. ADMIN ở lại trang chủ. `?view=home` luôn mở trang chủ. Người dùng đổi ở cuối trang Việc cần làm: "Trang theo vai trò" hoặc "Trang chủ". Lựa chọn dùng đúng cột `start_page` của V70 (`QUEUE` nay nghĩa là "trang theo vai trò"), nên không cần migration.

**Thay đổi hành vi cần biết:** OWNER và lead trước đây mở trang chủ, nay mở Bảng điều hành (khi hàng đợi và bảng bật, ở chế độ workspace).

### 3. Tìm nhanh (Ctrl/Cmd+K)
- Trang lấy từ chính menu của tài liệu đang mở, nên không ai được mời tới trang mà menu của họ không có. Lệnh (Xuất file, Thêm child, Tạo listing, Nhập dữ liệu) nằm trong `<template>` của hộp thoại.
- Listing: `GET /console/workspace/search?q=&project=` trả fragment tối đa 8 liên kết. Dùng đúng bộ lọc của danh sách (`WorkspaceListings.filtered`), nên cùng phạm vi quyền; SKU khớp đúng đứng đầu, rồi dòng parent. Parent SKU là SKU của dòng parent nên tìm parent SKU ra bộ. Project không được phép: 404. Một ký tự không tìm gì. Chữ tìm không ghi log.
- Không có JavaScript thì không có tìm nhanh; ô tìm của trang Kho vẫn dùng được.

### 4. Trang lỗi HTML
Ở chế độ workspace, một **GET** vào `/console/**` có `Accept: text/html` và không phải htmx nhận trang HTML (tiêu đề, một câu, "Thử lại", "Về trang đầu", mã yêu cầu khi có), giữ nguyên mã trạng thái, kể cả đường của công cụ Sheet đang ẩn. Mọi request khác vẫn nhận câu trả lời như trước. 403 và 404 dùng cùng một câu, không nói gì về thứ nằm sau địa chỉ.

### 5. Sửa lỗi khác
- Bỏ liên kết lồng trong menu workspace.
- Bản in của trang bộ ẩn nút, tab, bộ lọc, ô tìm nhanh và viền ô nhập.
- Chữ VI của màn workspace bỏ `HIGH`, `owner`, `error` còn sót; menu gọi trang danh sách là **Kho**. Bảng thuật ngữ nằm ở [design pack](../design/README.md#bảng-thuật-ngữ).
- `scripts/audit-console-ui.py`: đi qua mọi trang theo vai trò, chụp ở các cỡ và hai theme, đo cuộn ngang, đếm nút chính, chạy axe.

## Hệ quả

- Menu của người có vai trò project ngắn lại; mục ít dùng nằm trong "Thêm" hoặc tìm bằng Ctrl+K.
- Mỗi trang console ở chế độ workspace nạp thêm `palette.js` (ES module nhỏ).

## Chưa làm / câu hỏi mở

- Chưa thử với seller thật. Chữ VI mới chưa được người bản ngữ đọc lại.
- Trang chủ còn "lỗi ERROR" và "(HIGH)": các key này dùng chung với trang chủ classic, đang được giữ từng byte; sửa cần key riêng cho workspace.
- Danh sách ở 390 px vẫn là bảng cuộn ngang trong khung, chưa đổi thành thẻ.
- Chưa rà đồng nhất phân trang, chọn nhiều, thanh thao tác hàng loạt, toast và hộp xác nhận giữa các trang; chưa thêm skeleton.
- Nợ của ADR-069/071 chưa xử lý: "Áp dụng giá trị này cho cả bộ" không có đường dùng khi không có script; danh sách hơn 300 giá trị chưa có ô tìm; `lg-fam-*` vẫn là CSS của trang, chưa có component `gridCell`.
- Chưa rà xoá CSS không dùng; style guide chưa có mẫu cho menu theo vai trò, tìm nhanh và trang lỗi.
- Hàng đợi có một nút chính trên mỗi thẻ việc (mỗi thẻ là một vùng); trang bộ có ba (đầu trang, thẻ Duyệt, thanh dưới lưới).
- axe còn lỗi minor/moderate: `aria-allowed-role` ở bộ chọn project (`<form role="group">`), `heading-order` ở "Thêm child", `landmark-unique` giữa các bảng cùng tên.
- Lead không có "Cài đặt project" trong danh sách ngắn vì trang Project chỉ mở cho OWNER và ADMIN. Có nên cho lead xem project của mình?
