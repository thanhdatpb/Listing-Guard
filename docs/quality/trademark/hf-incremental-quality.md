# TM-HF01 · Đối chứng change detection và shadow HF

Cohort tổng hợp dùng cùng scanner PostgreSQL và `ListingAuditor.evaluate` ở A, B và lượt candidate. Oracle legacy, evidence, metadata và risk giữ đúng định nghĩa TM-OPT02A. Chênh lệch mẫu số giữa HF và TM-QA01 phản ánh khác biệt cohort. [Fixture HF](../../../eval/trademark/quality/tm-hf01/shadow-cases.json) [Định nghĩa TM-OPT02A](incremental-correctness.md)

## Tái lập

```bash
./mvnw -B -Pweb-system-node -pl api -am -Dsurefire.failIfNoSpecifiedTests=false \
  '-Dtest=CatalogChangesIntegrationTest,CatalogShadowQualityTest,CatalogShadowIntegrationTest,ShadowCandidatesTest' test
```

Lượt chạy tạo `api/target/tm-hf01-shadow.json` và giữ đường báo cáo TM-QA01 riêng. `CatalogChangesIntegrationTest` kiểm tra A → B, revision-only C, scope không tương thích D, cross-source, replay, checkpoint và batch rollback. Test import kiểm duplicate, serial thiếu/sai, report bị thay đổi và watermark không biết. Test shadow kiểm exact/phrase/fuzzy, dạng nối/tách, chữ in, OCR đã lưu, status/class/register, nhiều serial chung mark và absence.

## Kết quả shadow trên PostgreSQL 16

Cặp synthetic có 4 serial thêm, 3 đổi và 1 vắng khỏi projection. Replay không tạo event trùng. Full A/B xử lý 18 listing, chọn 16. Oracle cũ tìm lại 14/14 listing, 15/15 finding và 6/6 finding HIGH. Candidate precision 14/16 (87,5%) và có thể giảm 2/18 lượt B (11,1%). Oracle mở rộng tìm lại 16/16 listing, 17/17 delta evidence, 2/2 delta metadata và 14/14 delta risk. Có 1/18 listing fallback vì OCR có chữ, zero incomplete và zero delta bất ngờ. Replay giữ nguyên 15 alert preview trong journal riêng. Không phát sinh audit, cảnh báo chính thức, job audit hay activation trong thử nghiệm shadow.

Cận dưới Wilson 95% cho 14/14 là 78,5% nếu giả định các quan sát độc lập. Các listing dùng chung một số mark nên fixture này không chứng minh độ phủ đại diện. Shadow chạy full A/B, nên tỷ lệ giảm lượt B dự kiến không phản ánh thời gian thực tiết kiệm.

## Tier 1 theo serial nguồn

Runner Cloud có quota 4 CPU, giới hạn 16 GiB, Java 21 và PostgreSQL 16.16. Hai snapshot có 1.001 serial mỗi snapshot. Mỗi serial đổi PENDING → REGISTERED để kiểm projection trước khi gộp mark và tạo 1.001 event. Sau batch 1.000, lần tiếp tục bắt đầu ở đúng cursor và ghi một event còn lại. Replay giữ kết quả đã hoàn tất.

| Chỉ số | Lượt đo |
| --- | ---: |
| Tạo fixture và nhập cả hai snapshot | 1.775 ms |
| Ghi projection A / B trong import | 364 / 326 ms |
| Tổng thời gian câu SQL so sánh đã commit | 228 ms |
| Resume / replay đã hoàn tất | 131 / 38 ms |
| Tuple projection A+B / journal event | 344.344 / 584.584 byte |
| Index projection, cả bảng test | 98.304 byte |
| WAL cấp cụm trong khoảng import và so sánh | 1.482.304 byte |

Hai batch commit gồm 2 câu SQL so sánh, 2 lần cập nhật checkpoint và 1 lần lưu activation quan sát khi hoàn tất. Số này không tính đọc trạng thái, khóa và kiểm tra đầu vào. Cohort 18 listing có 1 query đọc hint, 18 query đọc OCR đã lưu và 1 query tra metadata trong journal. Heap peak theo từng pool JVM đạt khoảng 123 MiB Old Gen, 42 MiB Eden và 10 MiB Survivor. Các đỉnh pool có thể ở thời điểm khác nhau. PostgreSQL RSS, temporary spill và VPS chưa đo. [JSON quan sát](../../../eval/trademark/quality/tm-hf01/observed.json)

## Giới hạn

HF synthetic sử dụng báo cáo theo schema converter và JSONL dựng cho test. Kiểm thử converter riêng dùng Parquet tổng hợp. Không có tải Parquet công khai toàn bộ, benchmark trên VPS, ODP, TSDR hoặc đối chiếu coverage chính thức. Resource workload đếm serial, còn cohort quality đếm listing. Tier 2/3 và throughput với hàng triệu record chưa được xác minh. OCR có chữ dùng full fallback hiện có; ruleset/scorer ngoài cấu hình đã chứng minh tiếp tục chọn toàn scope. Metadata chỉ tính trường thực có và serial audit trích dẫn; trường thiếu hoặc mẫu số 0 ghi N/A.

| Hạng mục | Quyết định |
| --- | --- |
| HF comparison trên fixture | **GO**. Cặp tương thích hoàn tất, cặp sai namespace/scope bị chặn, checkpoint tiếp tục chính xác. |
| HF isolated shadow trên fixture | **GO**. Giữ full A/B, không bỏ sót HIGH đã quan sát và không ghi trạng thái chính thức. |
| So sánh live HF | **NO-GO** cho đến khi kiểm được hai release với review độc lập và đo workload đại diện |
| Tự activate, production monitoring, carry-forward strict | **NO-GO**. Tiếp tục quy trình full audit và cổng strict hiện có |

[Runbook HF](../../operations/trademark-catalog/hf-snapshot-comparison.md)
