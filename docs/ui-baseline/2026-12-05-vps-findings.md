# Mốc chất lượng giao diện · VPS findings

Commit ứng dụng `5a5f4c3764d56c308e24f08f05ca4427894f75ef`. Dữ liệu tổng hợp, Chromium hệ thống và PostgreSQL 17.12.

| Chỉ số khung /app | FE-0 | main trước sửa | fix/vps-findings |
| --- | ---: | ---: | ---: |
| Hoàn tất | 8/8 | 8/8 | 8/8 |
| Click chuột | 1.0 | 1.0 | 1.0 |
| Tab bàn phím | 3.0 | 3.0 | 3.0 |
| Thời gian trung vị | 1.24 s | 1.16 s | 1.16 s |
| Biến thể có lỗi axe | 0/128 | 0/128 | 0/128 |
| Vấn đề khác | 0 | 0 | 0 |
| JS / CSS tải qua mạng | 99,749 / 3,628 byte | 99,821 / 3,628 byte | 99,073 / 5,180 byte |
| LCP trung vị | 566 ms | 626 ms | 602 ms |

Console đối chiếu theo thứ tự UX-0, UX-7, VPS findings.

| Vai Console | Đầu vào | Click | Tab | Kết quả |
| --- | --- | ---: | ---: | --- |
| OWNER | mouse | 2 → 2 → 2 | 0 → 0 → 0 | bị chặn |
| OWNER | keyboard | 0 → 0 → 0 | 45 → 45 → 44 | bị chặn |
| REVIEWER | mouse | 6 → 6 → 6 | 0 → 0 → 0 | hoàn tất |
| REVIEWER | keyboard | 0 → 0 → 0 | 61 → 61 → 60 | hoàn tất |
| SELLER | mouse | 22 → 22 → 22 | 0 → 0 → 0 | hoàn tất |
| SELLER | keyboard | 0 → 0 → 0 | 456 → 456 → 442 | hoàn tất |
| LEAD | mouse | 9 → 9 → 9 | 0 → 0 → 0 | hoàn tất |
| LEAD | keyboard | 0 → 0 → 0 | 212 → 212 → 208 | hoàn tất |

Console ghi nhận `disabled-no-reason` × 4, `journey-blocked` × 1, `many-tabs` × 2, `multiple-primary` × 12, `no-primary` × 4.

## Tự rà giao diện

- [app-owner-1440-light](../images/ux/vps-findings/app-owner-1440-light.png)
- [app-owner-390-light](../images/ux/vps-findings/app-owner-390-light.png)
- [app-owner-1440-dark](../images/ux/vps-findings/app-owner-1440-dark.png)
- [app-owner-390-dark](../images/ux/vps-findings/app-owner-390-dark.png)
- [console-owner-1440-light](../images/ux/vps-findings/console-owner-1440-light.png)
- [console-owner-390-light](../images/ux/vps-findings/console-owner-390-light.png)
- [console-owner-1440-dark](../images/ux/vps-findings/console-owner-1440-dark.png)
- [console-owner-390-dark](../images/ux/vps-findings/console-owner-390-dark.png)
