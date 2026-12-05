# Mốc UX-0 · Component bản 3 · 05/12/2026

Chromium hệ thống, PostgreSQL 17.12 với pgvector và fixture tổng hợp. So khung và thao tác đổi project sau khi đăng nhập bằng magic link. Hai lượt dùng cùng cấu hình máy và cơ sở dữ liệu riêng cho chuột và bàn phím. Mỗi lượt có 8 hành trình và 128 cấu hình axe.

| Chỉ số | FE-0 đã lưu | Trước | Sau |
| --- | ---: | ---: | ---: |
| Click mỗi lượt chuột | 1 | 1 | 1 |
| Tab mỗi lượt bàn phím | 3 | 3 | 3 |
| Thời gian trung vị | 1.24 s | 0.76 s | 0.85 s |
| Phát hiện axe | 0 | 0 | 0 |
| Vấn đề người mới | 0 | 0 | 0 |
| JS trên dây | 99,749 B | 99,821 B | 99,978 B |
| CSS trên dây | 3,628 B | 3,628 B | 5,277 B |
| LCP khung lạnh tại 1440 px | 566 ms | 572 ms | 564 ms |

Mốc 04/12 ghi hành trình trên Console. Bộ đo ở đây chạy hành trình khung React.

## Style guide dành cho ADMIN

| Chiều rộng | Giao diện | LCP | Tràn ngang | Axe |
| ---: | --- | ---: | ---: | ---: |
| 1440 px | Sáng | 736 ms | 0 px | 0 |
| 1440 px | Tối | 664 ms | 0 px | 0 |
| 390 px | Sáng | 600 ms | 0 px | 0 |
| 390 px | Tối | 708 ms | 0 px | 0 |

Chromium trả 403 cho SELLER và chỉ yêu cầu chunk VariantGrid sau khi mở ví dụ.

## Tự rà giao diện

[1440 px sáng](../images/ux/ds-components-v3/styleguide-1440-light.png) · [1440 px tối](../images/ux/ds-components-v3/styleguide-1440-dark.png) · [390 px sáng](../images/ux/ds-components-v3/styleguide-390-light.png) · [390 px tối](../images/ux/ds-components-v3/styleguide-390-dark.png)

[Dữ liệu đo](2026-12-05-ds-components-v3.json)
