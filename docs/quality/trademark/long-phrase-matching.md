# TM-OPT01B · So khớp chính xác cụm nhãn hiệu bốn token

Base kiểm chứng là `d5a5c791cf5f0b07713e7ded7cf8db93f03e48ec`. PR #383 đưa vào giới hạn fingerprint của reverse matching. PR #384 xác nhận MATCH-01 và lập baseline đánh giá. [CI của base](https://github.com/thanhdatpb/Listing-Guard/actions/runs/52441598579) · [Nghiên cứu TM-OPT01A](research/scanner-research.md)

## Tái hiện và hợp đồng matching

Case `TM-0150` có khóa normalized `penn state nittany lions` trong catalog `synthetic-reference-v1` và có surface trên title, bullet, description và search terms. 11b chỉ tạo exact key tối đa ba token nên trả Ổn và danh sách finding rỗng. Probe độc lập `Talven Qorvi Jexul Brena` tái lập cùng lỗi. Đường PostgreSQL dùng snapshot tổng hợp với chính fixture key, mã record cục bộ và metadata giả. Trong lượt title một cụm bốn token, lookup trực tiếp tìm thấy key ở cả hai phiên bản ruleset, truy vấn của scanner nhận 9 key ở 11b và 10 key ở 12n. Bản mới trả một finding `catalog_phrase` HIGH trên mỗi probe. [Fixture nghiên cứu](../../../trademark-scanner/src/test/resources/matching/tm-opt01a-catalog.v1.json) · [Kiểm thử PostgreSQL](../../../api/src/test/java/com/thanhdatpb/listingguard/api/trademark/LongPhrasePostgresIntegrationTest.java)

Cửa sổ bốn token nhận bốn token liền nhau trong một trường đã chuẩn hóa. Dấu câu phân tách token theo 11b, gồm cả dấu gạch nối. Các trường độc lập, mỗi tag và mỗi bullet giữ span riêng. Search terms dạng array dùng chuỗi mà adapter Amazon đã hợp nhất theo hợp đồng hiện hành. Một phần cụm, đổi thứ tự hay ghép/tách từ chỉ match theo những key mà normalization và đường fuzzy hiện hành thực sự tạo. Các cụm từ năm token trở lên vẫn nằm ngoài exact window của 12n. Khi một cụm bốn token chồng lên finding HIGH đã tồn tại, finding cũ giữ span và identity. Cụm mới có thể hiện trong danh sách các rule khớp cùng span. Khi chỉ có hai cụm bốn token chồng nhau, tie-break hiện hành quyết định cụm được hiển thị. [Kiểm thử scanner](../../../trademark-scanner/src/test/java/com/thanhdatpb/listingguard/trademark/LongExactPhraseTest.java)

## Đường thực thi và lựa chọn

`TrademarkRulesets` chọn ruleset từ cấu hình và đăng ký version/hash. Loader đọc `max_exact_tokens` đã có từ ADR-114, với fallback về `max_ngram_tokens`. `NormalizerRegistry` lấy adapter marketplace, `TrademarkCheckService.input` chuyển các trường đã chuẩn hóa sang input scanner. `CanonicalInput` chuẩn hóa NFC và bỏ khoảng trắng hai đầu, rồi `TextNormalizer` tạo token, fold Unicode, dấu, chữ hoa và ký tự theo cấu hình. Offset evidence là UTF-16 trong chuỗi canonical. `CatalogHits` xây các cửa sổ từng field và gửi tập key không trùng tới `TrademarkCatalog.findExact`. `PostgresTrademarkCatalog` gửi một mảng PostgreSQL bằng `normalized = ANY (?)` theo một generation. Bảng có unique index `(catalog_version_id, normalized)`. Một `CatalogMark` hợp nhất các serial của cùng normalized key, gồm status và Nice class. Kết quả lookup được ghép lại với từng span, kể cả khi key lặp trên nhiều trường.

`CatalogHits` tạo riêng fuzzy key, kiểm 5–40 code point và lọc exact hit cùng key trước shortlist `pg_trgm` 0,30. `Similarity` áp OSA với ngưỡng 0,80 và giữ closest theo thứ tự hiện có. Bốn token tạo key có ba khoảng trắng, nên phần lọc exact hit cùng key chỉ có tác dụng với các key tối đa ba token như trước. Đường cache `CachedTrademarkCatalog` và mọi giới hạn shortlist giữ cấu hình cũ. `Precedence` ưu tiên risk trước. Chỉ khi `preserve_existing_high` được chọn mới xử lý các ứng viên HIGH có sẵn trước HIGH exact mở rộng. `TrademarkScanner` tổng hợp từ finding thắng span và trả completeness riêng. Product classes, watchlist, màu sắc và scorer vẫn đi theo các rule của 11b. [Matching](../../../trademark-scanner/src/main/java/com/thanhdatpb/listingguard/trademark/rules/CatalogHits.java) · [SQL](../../../api/src/main/java/com/thanhdatpb/listingguard/api/trademark/PostgresTrademarkCatalog.java)

| Phương án | Độ phủ và chi phí | Quyết định |
| --- | --- | --- |
| A · Tăng exact window hiện có lên 4 | Thêm tối đa `max(0, N - 3)` cửa sổ cho một trường `N` token. Cùng một SQL batch, thêm lưu trữ tuyến tính theo số cửa sổ, cùng fuzzy và span reconstruction. Một exact key mới có thể thêm HIGH và cần kiểm tra precision. | Chọn. Dùng lại lookup/index và bật bảo vệ HIGH cũ qua ruleset. |
| B · Đường exact dài riêng | Nếu ghép key cùng batch, số key và độ phủ bằng A. Nếu query riêng, tốn thêm truy vấn và đường failure, buffer và phối hợp span. | Bỏ. Cửa sổ exact và fuzzy đã tách riêng từ ADR-114. |
| C · Lookup cụm dài theo catalog | Có thể giảm số key client. Cần thêm thống kê/index phủ prefix hoặc candidate transform về phía SQL, bằng chứng snapshot consistency và đánh giá lệch chi phí theo catalog. Index equality hiện có chỉ phục vụ key hoàn chỉnh. | Bỏ. Chưa có bằng chứng đủ lợi ích cho một lỗi đã xác nhận. |

Input lớn tiếp tục qua giới hạn body API 262.144 byte. Scanner thuần không có quota số token hoặc cap key riêng. Exact query gửi một mảng đã dedupe, không chia thành nhiều batch. Bound theo trường là tổng `max(0, N - k + 1)` với `k = 1..4`. Đường OCR giới hạn text đã đọc 10.000 ký tự và có giới hạn riêng cho restore-spaces, dùng tối đa 5.000 form mỗi exact batch ở bước restore. `ListingAuditor` chạy listing scan, sau đó `designFindings` và `pictureFindings` theo từng asset. Regression dùng provided design text và stored OCR fixture với ID asset riêng cùng một fixture OCR chưa hoàn tất. Output OCR thực không nằm trong các số đo. [ListingAuditor](../../../api/src/main/java/com/thanhdatpb/listingguard/api/workspace/audit/ListingAuditor.java) · [Kiểm thử audit](../../../api/src/test/java/com/thanhdatpb/listingguard/api/workspace/audit/LongPhraseAuditIntegrationTest.java)

Với OCR, restore-spaces đã có thể đề xuất tối đa bốn phần cho một từ hoặc một dòng đã compact. Khi lookup xác nhận key có thật, 12n có thể báo cả dạng bốn phần được khôi phục và ánh xạ về span của chữ gốc trên đúng asset.

## Phiên bản và rollback

| | 11b lịch sử | 12n ứng viên |
| --- | --- | --- |
| Ruleset | `trademark-risk-2026-11b` | `trademark-risk-2026-12n` |
| SHA-256 | `5e2dbfc50b0f08f9a3382fd47ecd53b37c0ef3058231df146e83d4a79b496fe8` | `9c0c942c64f62949f23bcc4a535b35c41a2b70d4f1ec22741e33baf9e2a3dd3f` |
| Exact window | 3 | 4 |
| Fuzzy window và ngưỡng | 3, 0,30 / 0,80 | 3, 0,30 / 0,80 |
| Bảo vệ HIGH trước cụm mở rộng | Hành vi lịch sử | Bật cho 12n |

Chỉ chọn 12n trong môi trường đánh giá bằng `LISTING_GUARD_TRADEMARK_RULESET=classpath:rulesets/trademark-risk-2026-12n.yaml`, với noise reduction tắt để giữ recipe của 11b. Rollback do maintainer thực hiện bằng cách khôi phục cấu hình trước đó, hoặc đặt `LISTING_GUARD_TRADEMARK_RULESET=classpath:rulesets/trademark-risk-2026-11b.yaml`, rồi khởi động lại ứng dụng và đánh giá lại các audit theo fingerprint đang phục vụ. Giữ catalog generation và các hàng evidence lịch sử. Identity normalization của catalog tương thích vì cùng pack và cùng normalization. Strict dùng version/fingerprint hiện hành và yêu cầu audit lại nếu evidence không còn khớp. Các giá trị mặc định tiếp tục là 11b cho scanner cơ sở, 12m khi bật noise reduction, và LEGACY cho publication. [Phiên bản ứng viên](../../../trademark-scanner/src/main/resources/rulesets/trademark-risk-2026-12n.yaml) · [Strict publication](../../adr/ADR-106-complete-trademark-verification-for-publication.md)

## Incremental và publication

`ShadowCandidates` tìm substring trên các token đã compact trong từng trường, nên exact bốn token liền nhau tạo một substring tương ứng. Compact cũng chọn rộng hơn ở các biên từ. Phép suy luận này chưa chứng nhận reverse toàn đường scan, nhất là OCR bổ sung dạng tách từ, precedence và context. SHA-256 của 12n kích hoạt `UNREVIEWED_SCANNER_FULL_SCOPE`. Full A/B quét candidate và reference trên cùng snapshot input đã chốt. Shadow chỉ ghi journal và preview, không carry-forward audit chính thức. TM-QA02 cần proof trên tất cả bề mặt, các chuyển đổi status/class và các finding thắng precedence trước khi cân nhắc allowlist fingerprint. [Giới hạn incremental hiện hành](incremental-correctness.md) · [Coverage từng rule](matching-rule-coverage.md)

Các mức official giữ nghĩa **Cần sửa ngay**, **Nên xem** và **Ổn**. Strict tiếp tục dùng completeness, catalog snapshot, nội dung, thiết kế và quyền reviewer/admin. Một match catalog là cảnh báo tham khảo. [TM-QA01](../../../eval/trademark/quality/v1/observed.json) · [Holdout kín và quyền catalog](research/holdout-protocol.md)

## Kết quả A/B trên fixture v1

Track A trên mã mới khớp từng outcome, completeness và finding identity với lượt chạy base trên cả 1.441 quan sát, gồm 850 golden. Track B dùng cùng catalog 102 key, SHA-256 `a1ba52903d48a527e9d1e058a2240b7cb58bb91dc806b8e78834013505dd6b5e`, cùng input, nhãn đã khóa và cùng recipe listing. [Báo cáo cặp A/B](../../../eval/trademark/quality/tm-opt01b/observed.json)

| Chỉ số golden | 11b | 12n |
| --- | ---: | ---: |
| Precision nhị phân | 339/455 (74,51%) | 340/456 (74,56%) |
| Recall nhị phân | 339/549 (61,75%) | 340/549 (61,93%) |
| F1 nhị phân | 67,53% | 67,66% |
| HIGH precision | 183/397 | 184/398 |
| HIGH recall | 183/339 | 184/339 |
| HIGH → Ổn / Nên xem theo nhãn | 119 / 37 | 118 / 37 |
| False positive trên Ổn | 116/301 | 116/301 |
| Must-catch HIGH | 136/191 | 136/191 |

`TM-0150` là ca duy nhất đổi kết quả hoặc finding identity trong ba cohort. Cụm exact tạo bốn finding HIGH với span `title[41,65)`, `bullet_points[2][13,37)`, `description[5,29)` và `search_terms[0,24)`. Golden có một sai → đúng, không có đúng → sai. Toàn bộ 397 listing từng HIGH vẫn HIGH, gồm 136/136 must-catch. Identity gồm rule, risk, field, match type, mark, token normalized và offset. Giữ 1.468/1.468 identity HIGH golden, 469/469 ở tập must-catch chồng lấp và 58/58 ở tập frozen public. Có 0 HIGH → Ổn mới, 0 false positive mới và 0 ca mới cần reviewer kiểm nhãn trong lượt đối chiếu. Golden vẫn thiếu 155/339 ca HIGH, vì vậy kết quả này chỉ xác nhận mức thay đổi của cửa sổ exact.

Full A/B trong PostgreSQL có 5 listing trong scope, chọn và quét 5/5, tìm đúng cả 3 listing có delta, giữ 1 listing có OCR incomplete và ghi 0 audit chính thức. Giảm lượt scan dự kiến là 0%. So sánh dùng long mark event trên title, chữ in và hai asset đã lưu OCR. Kiểm thử cũng đối chiếu client và account ngoài scope. Các bộ strict Amazon và Etsy xác nhận gate với watchlist-only, catalog thiếu hoặc unavailable, snapshot/ruleset cũ, reviewer, admin override, thay nội dung/thiết kế, OCR và Amazon Custom.

## Chi phí PostgreSQL

Cùng snapshot 4.004 mark tổng hợp, PostgreSQL 16.16 trong Docker trên Windows và Java 21.0.12.1. Mỗi workload có 5 lượt warm-up và 20 lượt đo cho mỗi ruleset, đổi thứ tự chạy hai ruleset qua từng cặp. Scanner dùng lookup PostgreSQL trực tiếp để quan sát cả query và key khi cache fuzzy chưa được dùng. Số SQL fuzzy bao gồm lệnh cấu hình transaction và truy vấn shortlist. Chi phí scan dùng wall clock, allocation là byte cấp phát trên thread scanner gồm cả JDBC và thu thập số đo. [Dữ liệu benchmark và EXPLAIN](../../../eval/trademark/quality/tm-opt01b/postgres.json)

| Workload | Exact key A → B | Fuzzy key A/B | SQL exact/fuzzy A/B | Scan p50 A → B, ms | Scan p95 A → B, ms |
| --- | ---: | ---: | ---: | ---: | ---: |
| Title ngắn | 3 → 3 | 2 | 1/2 | 13,36 → 13,14 | 15,64 → 14,94 |
| Listing Amazon | 36 → 40 | 28 | 1/2 | 2,12 → 2,08 | 2,59 → 2,80 |
| Description dài | 24 → 32 | 21 | 1/2 | 11,45 → 12,58 | 20,74 → 17,78 |
| Description gần giới hạn body | 16.089 → 21.450 | 9 | 1/2 | 286,39 → 385,96 | 322,17 → 449,05 |
| Nhiều trường | 9 → 10 | 9 | 1/2 | 1,87 → 2,02 | 2,11 → 2,39 |
| Chữ in | 12 → 14 | 12 | 1/2 | 1,96 → 2,04 | 2,18 → 2,27 |
| Nhiều thiết kế | 12 → 13 | 12 | 2/4 | 3,51 → 3,49 | 4,43 → 4,09 |
| Nhiều exact | 21 → 28 | 19 | 1/2 | 6,07 → 5,87 | 8,03 → 9,96 |
| Nhiều fuzzy | 15 → 20 | 14 | 1/2 | 5,11 → 5,17 | 7,97 → 8,47 |
| Nhiều từ thông dụng | 27 → 36 | 21 | 1/2 | 4,81 → 5,36 | 7,67 → 7,31 |

Scan description 261.554 byte có mark ở cuối hoàn thành dưới cả hai ruleset. Exact lookup của ca này tăng p50 229,29 → 314,16 ms, p95 261,54 → 366,24 ms. Allocation p50 tăng từ 86.205.656 lên 97.204.408 byte. Mỗi token bổ sung tối đa một cửa sổ bốn token. Mẫu dài có 5.361 key bốn token duy nhất bổ sung, nên chi phí chính nằm ở mảng key, truyền tham số và exact lookup. Fuzzy gửi cùng key và cùng số SQL trong cả mười workload. `EXPLAIN ANALYZE` của batch hai key dùng `uq_trademark_entry` với cả generation và normalized `ANY`, execution 0,027 ms. Các số đo mô tả máy phát triển và catalog tổng hợp. PostgreSQL RSS, live-catalog p95 và SLA vẫn cần workload đại diện.

## Tái lập

Lấy file `trademark-scanner/target/tm-qa01-scanner.json` từ base đã pin bằng `GoldenHarnessTest#qualityBenchmarkScannerEvidence`. Giữ file đó ở đường dẫn `BASE_RAW`. Từ worktree ứng viên, chạy với Java 21 và PostgreSQL thử nghiệm qua Testcontainers.

```bash
./mvnw -B -pl api,contract-tools -am -Dskip.web=true -Dtm.opt01a=true -Dtm.opt01b=true \
  -Dsurefire.failIfNoSpecifiedTests=false \
  '-Dtest=GoldenHarnessTest#qualityBenchmarkScannerEvidence+longPhraseBenchmarkScannerEvidence,TrademarkCoverageResearchTest,LongExactPhraseTest,CatalogMatchingTest,PrintedTextTest,FuzzyGoldenDataTest,LongMarkTest,LongPhrasePostgresIntegrationTest,LongPhraseAuditIntegrationTest,PostgresTrademarkCatalogContractTest,PrintedTextAuditIntegrationTest,ImageTextGateIntegrationTest,StrictTrademarkPublicationIntegrationTest,StrictEtsyPostingIntegrationTest,ShadowCandidatesTest,CatalogShadow*Test,ListingEvalGateTest,AiIntelligenceEvalGateTest,PolicyKnowledgeIntegrationTest,ContractCompatibilityTest' test
python -B scripts/trademark-opt01b.py --base "$BASE_RAW" \
  --historical trademark-scanner/target/tm-qa01-scanner.json \
  --candidate trademark-scanner/target/tm-opt01b-candidate.json \
  --out eval/trademark/quality/tm-opt01b/observed.json
./mvnw -B -Dtm.opt01a=true -Dtm.opt01b=true verify
python -B scripts/check-doc-links.py
git diff --check
```

Trên Windows dùng Maven 3.10.3 theo Maven Wrapper, thêm `-Dsurefire.useManifestOnlyJar=false` và cấp heap rõ ràng cho JVM test để tránh giới hạn paging file của máy chạy. Profile `-Pweb-system-node` dùng Node/npm hệ thống khi npm do Maven cài bị thiếu `package.json`. Cờ `-Dtm.opt01b=true` chạy benchmark đầy đủ, xuất report PostgreSQL trong `api/target/tm-opt01b-postgres.json`.

Lượt verify đầy đủ trên Windows chạy 2.825 test API, có 32 ca opt-in được framework bỏ qua theo điều kiện sẵn có. Hai lỗi xuất hiện ở `PictureObjectsIntegrationTest` và `UsptoCheckIntegrationTest`, ngoài đường matching TM-OPT01B. PostgreSQL lưu hai câu trả lời hình của ca thứ nhất cùng `answered_at`, khiến thứ tự phụ theo UUID có thể lấy câu trả lời cũ. Ca thứ hai thấy 0/20 hồ sơ trong lượt đầy đủ. Lượt verify tập trung sau đó pass cả 5/5 và 8/8 test của hai suite, với `-XX:+ForceTimeHighResolution` trên Windows. Lượt này cũng hoàn thành verify các module sau API. Ngưỡng test và mã hai suite được giữ nguyên.

## Quyết định

| Hạng mục | Trạng thái | Căn cứ |
| --- | --- | --- |
| Review mã production | **GO cho review** | Phạm vi nhỏ, hai probe bắt đúng, PostgreSQL và regression strict trên fixture pass. |
| Đánh giá ruleset mới | **GO trên fixture** | Golden, tìm lại finding HIGH và fuzzy budget đạt điều kiện của thay đổi MATCH-01. |
| Đưa ruleset 12n thành mặc định | **NO-GO** | Cần maintainer duyệt, live catalog được cấp quyền và holdout kín đã xác nhận. |
| Thu hẹp phạm vi incremental | **NO-GO** | Giữ full fallback, chuyển proof toàn đường scan sang TM-QA02. |
| Đánh giá catalog live | **BLOCKED** | Chưa có catalog runtime được cấp quyền trong phạm vi lần chạy. |
| Rollout production | **NO-GO** | Chờ các điều kiện trên và đánh giá tài nguyên trên workload đại diện. |
