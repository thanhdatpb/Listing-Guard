# Mốc giao diện · chỉ còn /app · 2026-12-14

Chromium trên Linux, PostgreSQL 16 + pgvector, fixture tổng hợp (`@example.test`). Ba vai trò (SELLER, LEAD, OWNER) mở mọi màn của `/app`.
Rà axe và tràn ngang ở 1440 và 390 px, sáng và tối (300 lượt mở trang).

| Chỉ số | Kết quả |
| --- | ---: |
| Trang đã rà axe và tràn ngang | 300 |
| Phát hiện axe mức serious hoặc critical | 0 |
| Trang tràn ngang | 0 |
| Thời gian đến khi dùng được, trung vị (ms) | 561 |
| Thời gian đến khi dùng được, p95 (ms) | 901 |
| Số câu SQL lớn nhất của một request /app-api | 23 |

## Thời gian mỗi màn (1440 px, sáng, 5 lần)

| Vai trò | Màn | p50 (ms) | p95 (ms) |
| --- | --- | ---: | ---: |
| SELLER | `/app/listings` | 892 | 972 |
| SELLER | `/app/review` | 874 | 902 |
| SELLER | `/app/overview` | 559 | 566 |
| SELLER | `/app/trademark` | 870 | 880 |
| SELLER | `/app/check` | 556 | 562 |
| SELLER | `/app/export` | 871 | 887 |
| SELLER | `/app/projects` | 556 | 563 |
| SELLER | `/app/projects/keys` | 556 | 559 |
| LEAD | `/app/listings` | 880 | 910 |
| LEAD | `/app/review` | 868 | 882 |
| LEAD | `/app/overview` | 887 | 931 |
| LEAD | `/app/trademark` | 869 | 901 |
| LEAD | `/app/check` | 552 | 556 |
| LEAD | `/app/export` | 556 | 561 |
| LEAD | `/app/projects` | 553 | 560 |
| LEAD | `/app/projects/keys` | 559 | 560 |
| OWNER | `/app/listings` | 553 | 566 |
| OWNER | `/app/review` | 869 | 880 |
| OWNER | `/app/overview` | 887 | 910 |
| OWNER | `/app/trademark` | 865 | 875 |
| OWNER | `/app/check` | 556 | 559 |
| OWNER | `/app/export` | 559 | 577 |
| OWNER | `/app/projects` | 555 | 557 |
| OWNER | `/app/projects/keys` | 554 | 557 |

## Số câu SQL, mười request nhiều nhất

| Vai trò | Request | Câu SQL |
| --- | --- | ---: |
| LEAD | `/app-api/overview/report` | 23 |
| OWNER | `/app-api/overview/report` | 23 |
| OWNER | `/app-api/overview/report/verdicts` | 14 |
| LEAD | `/app-api/listings` | 13 |
| LEAD | `/app-api/overview/report/verdicts` | 13 |
| SELLER | `/app-api/listings` | 12 |
| LEAD | `/app-api/overview` | 12 |
| LEAD | `/app-api/settings/members` | 10 |
| SELLER | `/app-api/export/changes` | 8 |
| OWNER | `/app-api/review` | 8 |

[Dữ liệu đo](2026-12-14-react-only.json)

## Ghi chú

- Số câu SQL đếm từ log PostgreSQL (`log_statement = all`), gồm cả hai câu tra phiên đăng nhập của mỗi request. Ngân sách là 15 câu mỗi request.
  Ngoại lệ có chủ đích: `/app-api/overview/report` (23 câu: một tuần của từng gói, các danh sách đầu bảng, phán quyết và rà lại); ngưỡng riêng của spec là 25.
- Thời gian đo trên container Linux có cùng máy với PostgreSQL, nên chỉ so được giữa các lần chạy cùng cấu hình.
- Cách chạy: `scripts/ui-journeys/react-baseline.sh <thư mục ra>` (xem `docs/testing.md`).
