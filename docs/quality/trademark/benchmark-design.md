# TM-QA01 · Thiết kế và cách chạy

Hai phép đo có chuẩn đối chiếu độc lập. Track A chạy scanner mặc định trên nhãn đã đóng băng. Track B đo candidate của shadow so với tập thay đổi finding mà full A/B thực sự tạo ra. Một listing có thể bị scanner bỏ sót ở cả A và B. Khi đó candidate recall vẫn có thể đạt 100%. Cả hai kết quả dùng dữ liệu tổng hợp và không xác nhận tình trạng pháp lý.

## Chạy bằng Java 21, Python 3 và PostgreSQL thử nghiệm

Chạy từ gốc repository. PostgreSQL dùng Testcontainers hoặc quy trình DB local dành cho test. Giữ thông tin DB production ra khỏi môi trường chạy. Hai Maven process cần hai worktree riêng nếu chạy đồng thời.

```bash
./mvnw -B -pl api -am -Dsurefire.failIfNoSpecifiedTests=false \
  '-Dtest=GoldenHarnessTest#qualityBenchmarkScannerEvidence,CatalogShadowQualityTest#qualityBenchmarkCatalogPairs' test

python3 scripts/trademark-quality.py \
  --scanner trademark-scanner/target/tm-qa01-scanner.json \
  --shadow api/target/tm-qa01-shadow.json \
  --out target/tm-qa01
```

Hai test trên cũng chạy trong Maven mặc định. Chúng xác nhận dữ liệu, nhật ký đầy đủ và hợp đồng an toàn, đồng thời xuất kết quả chất lượng kể cả khi thấy miss. Lượt bình thường có 1.441 lượt scanner qua register 102 mark, gồm 191 dòng must-catch có chủ đích trùng golden, và 41 fixture workspace. Lượt mở rộng thêm `-Dtm.quality.performance=true` vào lệnh Maven để đo cohort tổng hợp 1.000 listing. Chỉ kiểm manifest và duplicate có thể chạy bằng `python3 scripts/trademark-quality.py --out target/tm-qa01-audit`.

Artifact JSON giữ ID tổng hợp, hash nguồn, ruleset, môi trường JVM/DB, số liệu theo nhóm và các ca HIGH sai. Markdown tổng hợp được sinh từ cùng JSON. Dùng SHA và cờ `dirtyWorktree` để xác định trạng thái source khi tổng hợp. Golden cũ, known gaps và báo cáo chỉnh scorer vẫn dùng `GoldenHarnessTest` nguyên trạng. Không dùng baseline của AI để đổi nhãn scanner. [Manifest](../../../eval/trademark/quality/v1/manifest.json) [Cách chạy test](../../testing.md) [Harness scanner](../../../trademark-scanner/src/test/java/com/thanhdatpb/listingguard/trademark/GoldenHarnessTest.java) [Harness shadow](../../../api/src/test/java/com/thanhdatpb/listingguard/api/workspace/audit/CatalogShadowQualityTest.java)

## Định nghĩa số đo

- Track A xem HIGH và REVIEW là dương tính cho precision/recall nhị phân. HIGH recall có mẫu số là mọi nhãn HIGH. FPR trên mọi nhãn Ổn. Không đánh đồng nhãn REVIEW với quyền xuất. Matrix có cột abstention riêng khi kết quả thiếu. Recall tính mẫu số cả ca dương có abstention, nhưng không biến abstention thành dự đoán Ổn.
- Track B xác định affected theo delta của `CatalogShadow.findings`. Khóa so identity, level, serial, asset và span. Đây là oracle vận hành của PR 06. Metadata status, Nice, goods hoặc thông điệp thay đổi mà không đổi khóa không tự làm affected tăng. Phải giữ riêng số thay đổi catalog và số thay đổi finding. Removal có nghĩa vắng khỏi projection.
- Candidate recall so affected được chọn với affected của full A/B. Candidate precision dùng tổng candidate, kể cả candidate được mở rộng do dữ liệu thiếu. Finding recall dùng delta đối xứng. HIGH recall chỉ tính HIGH mới hoặc đổi ở B. Các ca incomplete được báo riêng và không vào mẫu số delta đã xác định. Mẫu số 0 trả N/A. Potential reduction tính trên roster đã xử lý, kể cả candidate ngoài affected.
- CI Wilson hai phía 95% đính kèm tử số và mẫu số. Không dùng để suy luận production vì cùng họ mark, nhiều finding trên một listing và dữ liệu được lựa chọn. Với 600 quan sát *độc lập* và không có miss, cận dưới nhị thức một phía 95% là `0,05^(1/600) ≈ 99,50%`. Roster này chưa đạt điều kiện.
- Thời gian shadow gồm chọn candidate, full A, full B, lượt B của candidate và ghi checkpoint. Không tính phần chẩn đoán phụ sau lượt chạy. Throughput là số listing roster chia thời gian wall-clock đó. Phần giảm lượt B không phải phần thời gian đã tiết kiệm.

[Oracle theo V124](../../operations/trademark-catalog/shadow-reaudit.md) [Projection V122](../../operations/trademark-catalog/catalog-change-preview.md) [Strict evidence](../../adr/ADR-106-complete-trademark-verification-for-publication.md)

## Quyết định sau phép đo

| Phạm vi | Quyết định | Điều kiện |
| --- | --- | --- |
| Tái lập benchmark | **GO** | Manifest và kết quả theo fixture kiểm được, JSON giữ tử/mẫu và failure evidence. |
| Chất lượng scanner để phát hành | **NO-GO** | Golden và frozen còn nhiều HIGH → Ổn. Chưa đo trên holdout kín hay catalog thật. |
| Chất lượng candidate cho mục tiêu 99,5% | **NO-GO** | 25/26 trên cohort đo được, có miss fuzzy. Cohort 1.000 không tạo mẫu chất lượng độc lập. |
| Extended shadow evaluation | **GO có điều kiện** | Chạy ngoại tuyến trên corpus được duyệt, giữ full A/B, strict gate và phạm vi tenant. |
| Incremental monitoring production | **NO-GO** | Còn khoảng trống recall, metadata-only, độ phủ nguồn và tài nguyên. |
| Automatic catalog activation | **NO-GO** | Cần cổng provenance, coverage và serving verification riêng. |
| Production rollout dựa vào TM-QA01 | **NO-GO** | Dữ liệu đại diện và VPS chưa xác minh. |

[Kết quả scanner](scanner-quality-report.md) [Kết quả incremental](incremental-quality-report.md) [Hiệu năng](performance-report.md) [Backlog](optimization-backlog.md)

## Đối chiếu baseline từng ca

Chạy `GoldenHarnessTest#productionEquivalentSyntheticReleaseReadiness` trên checkout baseline độc lập. Nếu cùng manifest, catalog và ruleset, truyền `--golden-reference <worktree>/trademark-scanner/target/production-equivalent-synthetic.json` vào script báo cáo. `goldenComparison.changes` liệt kê các ID khác với `oldLevel`. Bản đo TM-QA01 tại base có 0/850 thay đổi. So sánh này giữ nguyên ngưỡng release của harness cũ.

## Kiểm chứng trên Cloud

- Base sau PR #380/#381 là `b924fdd3`, GitHub CI sau merge PASS. Golden baseline đã chạy lại trên worktree tách biệt, gồm conflict regression và heldout integrity. 109 kiểm thử backend trước thay đổi PASS.
- Track A mới PASS. Bộ backend 115 ca PASS, gồm shadow, paused/replay, tenant, strict publication (27), Etsy (44), catalog comparison, PR 07/08 và Knowledge Base. Bốn thân test shadow gốc giữ nguyên và dùng lại fixture helper chung.
- Maven toàn bộ local chạy qua trademark-scanner, rồi dừng ở `TemplateRequirementsMeasureTest.aTemplateOfAboutFiveMegabytesIsReadInUnderThreeSeconds`. Nhánh mất 6.044 ms, baseline nguyên trạng mất 14.369 ms, ngưỡng 3.000 ms. Không chỉnh ngưỡng. Kết quả hosted trên SHA PR được theo dõi riêng.
- Python kiểm manifest và chạy báo cáo, kiểm liên kết Markdown và `git diff --check` được dùng trong bàn giao. Không dùng API key hoặc dữ liệu công ty.

[CI sau merge](https://github.com/thanhdatpb/Listing-Guard/actions/runs/52326594721)

[Ảnh chụp JSON của lần chạy](../../../eval/trademark/quality/v1/observed.json)
