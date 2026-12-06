# Mốc UX-1 · Màn Listing · 06/12/2026

Chromium hệ thống, PostgreSQL với pgvector, fixture tổng hợp (tài khoản `@example.test`). Mỗi lượt đo dùng cơ sở dữ liệu mới riêng cho chuột và bàn phím,
cùng cờ như [UI audit](../ui-audit.md). "Trước" là Console của `main` (`6f75481c`) ở bước tương ứng, "Sau" là nhánh `feature/ux1-listings`.

## Hành trình SELLER đến khi mở bộ cần sửa (bước `edit-work`)

Hành trình mới bắt đầu ở `/app/listings` và kết thúc khi bộ cần sửa đã mở. Phần sau (sửa, gửi duyệt, xuất) là các trang Console như cũ nên không đổi
và không đo lại. Số "Trước" lấy ở cùng bước `edit-work` trên hành trình Console. Cả hành trình Console cũ, tính đến cuối, là 22 click và 439 Tab
(mốc đã lưu: 456 Tab); không so được với hành trình mới vì nó dừng sớm hơn.

| Chỉ số tới `edit-work` | Trước (Console) | Sau (Listing) |
| --- | ---: | ---: |
| Click, chuột | 15 | 9 |
| Tab, bàn phím | 292 | 106 |
| Giây, chuột / bàn phím | không tách được tới bước này | 3,6 / 4,2 |

Trong 106 Tab, 74 Tab đầu thuộc bước nhập file (trang nhập của Console, không đổi); đọc danh sách, đổi bộ lọc và mở bộ cần sửa tốn 32 Tab.
Nhập file không gán người phụ trách, nên người bán phải đổi bộ lọc "Người phụ trách" sang "Cả project" một lần (1 click, hoặc 1 lần đưa focus tới ô chọn).

## Chất lượng

| Chỉ số | Trước (`main`) | Sau |
| --- | ---: | ---: |
| Phát hiện axe, khung và Listing, 8 cấu hình mỗi trang | 0 | 0 |
| Vấn đề người mới trên `/app/listings` | không có màn | 0 |
| JS trên dây, khung | 99.073 B | 99.351 B |
| JS trên dây, khung + Listing | không có màn | 106.359 B (giới hạn 120.000 B) |
| CSS trên dây | 5.180 B | 5.478 B (giới hạn 25.000 B) |
| LCP lạnh của khung tại 1440 px | 396–420 ms | 400–436 ms |
| LCP lạnh của `/app/listings` tại 1440 px | không có màn | 456 ms |
| Thời gian tới thao tác được của `/app/listings` | không có màn | 444 ms |

`size.mjs` đo gzip: khung + Listing 106.488 / 120.000 B JS và 5.484 / 25.000 B CSS. Dữ liệu đầu tiên của màn là một lần gọi `/app-api/listings`
(khung gọi riêng `/app-api/nav` và `/app-api/messages`).

## Vấn đề còn lại, đã có trên `main`

- Cuộn ngang toàn trang +4 px ở 390 px trên khung `/app`, mọi vai và mọi trang, kể cả trang chờ. Lượt đo trên `main` với cùng fixture cho đúng kết quả đó,
  nên không do UX-1. Đây cũng là cả 8 "vấn đề mới" mà `--compare` báo so với mốc 05/12.
- Ở lượt hành trình đầy đủ trên `/app`, vai REVIEWER, LEAD và OWNER bị chặn ngay bước vào vì harness chờ route `/app/projects` mà bản 3 chưa có
  (Duyệt, Tổng quan và Báo cáo chưa có màn React). Lượt `--app-shell` của cả bốn vai hoàn tất.
- Ở bước `entry` (trước khi dữ liệu về) harness ghi "thiếu h1 và nút chính" trên `/app` trong lúc khung vừa chuyển tới `/app/listings`.

## Tự rà giao diện

[1440 px sáng](../images/ux/UX-1/listings-1440-light.png) · [1440 px tối](../images/ux/UX-1/listings-1440-dark.png) · [390 px sáng](../images/ux/UX-1/listings-390-light.png) · [390 px tối](../images/ux/UX-1/listings-390-dark.png)

Dữ liệu đo: [hành trình](2026-12-06-ux1-listings.json) · [khung `--app-shell`](2026-12-06-ux1-shell.json).
So với mốc khung: `python scripts/audit-console-ui.py --compare docs/ui-baseline/2026-12-05-ds-components-v3.json docs/ui-baseline/2026-12-06-ux1-shell.json`
cho Click +0 và Tab +0 ở cả tám lượt.
