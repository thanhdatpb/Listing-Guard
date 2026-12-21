# Mẫu báo cáo đánh giá trademark scorer

> Sao chép mẫu này vào nơi lưu báo cáo đã được duyệt. **Không commit báo cáo real-catalog hoặc pilot.** Mỗi phần
> là một chế độ đánh giá riêng; không gộp thành điểm accuracy chung.

## Metadata

| Trường | Giá trị |
|---|---|
| Evaluation mode | `SYNTHETIC_GOLDEN` / `REAL_CATALOG_GOLDEN` / `INTERNAL_PILOT_AGGREGATE` |
| Ngày, người vận hành, phê duyệt truy cập | `<...>` |
| Commit / branch / build | `<...>` |
| Production scorer và ruleset version/SHA-256 | `<...>` |
| Candidate scorer(s), version/configuration | `<...>` |
| Catalog version, số hàng và content SHA-256 | `<chỉ điền cho REAL_CATALOG_GOLDEN>` |
| Synthetic register / snapshot version và SHA-256 | `<...>` |
| Dataset filenames, row counts, SHA-256 | `<...>` |
| Listing count; sample/denominator | `<...>` |
| Case selection | `<synthetic curated / golden fixed / pilot purposive / khác>` |

## A. Synthetic golden benchmark

- Ba golden sets: `<tên, n, SHA-256 từng file>`
- Must-catch total: `<n>`; old pass: `<n>`; candidate pass: `<n>`; known gaps: `<n + fingerprint>`
- Confusion matrix của từng scorer (không tính vào real-catalog hay pilot):

| Nhãn chuẩn \ Dự đoán | Cần sửa ngay | Nên xem | Ổn | UNKNOWN | Tổng |
|---|---:|---:|---:|---:|---:|
| Cần sửa ngay |  |  |  |  |  |
| Nên xem |  |  |  |  |  |
| Ổn |  |  |  |  |  |

| Metric | Scorer | Tử số / mẫu số | Kết quả | CI 95% (nếu phù hợp) |
|---|---|---:|---:|---|
| Fix now recall |  |  /  |  |  |
| Fix now precision |  |  /  |  |  |
| OK false-positive rate |  |  /  |  |  |
| Fix now → Review |  |  /  |  | — |
| Fix now → OK |  |  /  |  | — |
| UNKNOWN outcomes |  |  /  |  | — |
| Reviewer disagreement |  |  /  |  |  |

Old-correct/new-wrong IDs: `<đếm và danh sách synthetic ID>`

Severe: Fix now → OK `<n>`; must-catch regressions `<n>`; new pass in known-gaps `<n>`.

## B. Golden benchmark trên catalog thật

| Catalog identity | Giá trị |
|---|---|
| Tình trạng | `RUN` / `NOT RUN` |
| Exact catalog version |  |
| Catalog row count |  |
| Catalog content SHA-256 |  |
| Read-only role, read-only transaction, snapshot isolation |  |
| Resource limits / runtime |  |
| Dataset fingerprints |  |
| Các trường catalog khả dụng / không khả dụng |  |
| Báo cáo lưu ngoài checkout tại vị trí được duyệt |  |

Lặp lại ma trận và metric ở phần A cho **từng** variant: Production, Step5, H1, H2, H3. Báo cáo theo `case_type` và
`product_type`, gồm n và denominator. Ghi rõ UNKNOWN, old-correct/new-wrong, high-risk→OK, must-catch regressions,
known-gap outcomes và false-positive thay đổi. Không có confidence interval khi các golden cases là một bộ cố định
không lấy mẫu từ production; nếu tính, giải thích giả định riêng.

## C. Ví dụ pilot nội bộ được review độc lập

| Cohort metadata | Giá trị |
|---|---|
| Tình trạng | `RUN` / `NOT RUN` |
| Số case; số double-reviewed |  |
| Selection method / nguồn cohort |  |
| Độc lập review trước khi prediction mở |  |
| Input, labels, predictions giữ ngoài repository |  |
| Aggregate report không chứa row, ID, listing hoặc notes |  |

Lặp lại confusion matrix và metric; thêm disagreement, Wilson 95% nếu mẫu số ≥5, và phân rã product type/source/
rationale category. Ghi rõ cohort có chủ đích hay risk-enriched; **không** gọi các tỷ lệ đó là prevalence
production. Không dùng cùng pilot để tuning rồi làm holdout evidence.

## Release decision

| Scorer | ADR-095 recall gate | OK FP gate | Zero old-correct/new-wrong | Must-catch / known-gap gate | Real-catalog evidence | Kết luận |
|---|---|---|---|---|---|---|
| Production baseline |  |  | Baseline |  |  |  |
| Step5 |  |  |  |  |  |  |
| H1 |  |  |  |  |  |  |
| H2 |  |  |  |  |  |  |
| H3 |  |  |  |  |  |  |

**Recommendation:** `<NO-GO / research only / ...>`

**Các gate chưa đạt hoặc bằng chứng còn thiếu:** `<...>`
**Xác nhận không đổi production default, threshold, labels, known gaps hay release gates:** `<...>`
