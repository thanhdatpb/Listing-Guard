# TM-OPT01A · Độ phủ và nguyên nhân lỗi scanner

Đã tái lập Track A trên base `b182d777810f6085cab2b7477566232b94c00bae`. Một lỗi matching do cửa sổ exact được xác nhận trên golden và trên fixture độc lập. Step5, H1, H2 và H3 vẫn **NO-GO cho production**. TMQA-P0-01 cần holdout kín do reviewer xác nhận và catalog runtime được cấp quyền. [Kế hoạch xử lý và quyết định](production-fix-plan.md) · [Quy trình holdout](holdout-protocol.md)

## 1. Tái lập lịch sử

Recipe dùng scanner mặc định với ruleset `trademark-risk-2026-11b` (SHA-256 `5e2dbfc50b0f08f9a3382fd47ecd53b37c0ef3058231df146e83d4a79b496fe8`) và `synthetic-reference-v1` (102 khóa normalized, SHA-256 `a1ba52903d48a527e9d1e058a2240b7cb58bb91dc806b8e78834013505dd6b5e`). Java 21.0.12.1, `normalization-1`, `matcher-2`, `osa-similarity-1`. Recipe truyền title, bullets, description, brand và search terms khi có giá trị. Watchlist rỗng, product type để trống, RiskScorer shadow tắt. Config cho phép tags và shop name nhưng recipe để trống cả hai. `COMPLETE` của Track A mô tả những rule đã chạy với input được cấp.

| Tập | n | Precision | Recall | F1 | HIGH recall và Wilson 95% | HIGH → Ổn | HIGH → Nên xem | FP trên Ổn |
| --- | ---: | ---: | ---: | ---: | --- | ---: | ---: | ---: |
| Golden | 850 | 339/455 | 339/549 | 67,5% | 183/339 (48,7–59,2%) | 119 | 37 | 116/301 |
| Must-catch | 191 | 160/160 | 160/191 | 91,2% | 136/191 (64,4–77,2%) | 31 | 24 | N/A |
| Frozen public | 400 | 63/109 | 63/200 | 40,8% | 30/160 (13,5–25,5%) | 107 | 23 | 46/200 |
| Precision v4 | 300 | 61/147 | 61/88 | 51,9% | 20/37 | 14 | 3 | 86/212 |

Mọi ma trận cohort và hash dữ liệu của Track A khớp snapshot v1. Must-catch trùng input golden có chủ đích. Frozen public tập hợp hai roster 160 và 240 dòng với generator công khai. Nhãn HIGH và Nên xem được tính dương trong precision/recall nhị phân. JSON có tử số, mẫu số, ma trận, HIGH precision, FNR, thiếu evidence và abstention. Wilson 95% mô tả các tỷ lệ. Bootstrap 95% F1 dùng 1.000 lần lấy mẫu lại với seed cố định ở các cohort chính. Ước lượng mang tính mô tả trên tập chọn lọc có họ mark và các dòng liên quan. Nhóm fixture-product trong JSON dùng gợi ý product type hoặc category có sẵn trên fixture. Scanner mặc định không nhận hai trường này trong recipe. Kết quả Track A có 0 abstention và 0 incomplete trên 1.441 lượt. [TM-QA01 snapshot](../../../../eval/trademark/quality/v1/observed.json) · [Manifest và hash dataset](../../../../eval/trademark/quality/v1/manifest.json) · [Kết quả nghiên cứu JSON](observed.v1.json)

## 2. Quy nguyên nhân theo từng ca

[Inventory JSONL](failures.v1.jsonl) có **379 input duy nhất** từ 410 quan sát yêu cầu. Khóa là SHA-256 trên các trường input và marketplace của v1, giữ nguyên liên kết dataset, ID, nhãn và SHA dataset. 31 HIGH → Ổn của must-catch đều có bản sao trong golden. Các quan sát bổ sung như HIGH → Nên xem của frozen vẫn có trong ma trận. Một finding có thể xuất hiện trên nhiều trường của cùng ca.

| Nguyên nhân chính | Ca duy nhất | Mức bằng chứng |
| --- | ---: | --- |
| CATALOG_MISSING | 151 | Khóa exact của mark annotation vắng trong register tổng hợp. Thêm 4 ca cùng có gap chữ in. Một số surface là biến thể đã tạo fuzzy hit ở mark khác. |
| PRINTED_TEXT_NOT_EVALUATED | 4 | Trường annotation là image_text và recipe bỏ qua trường này. Cả bốn đồng thời thiếu khóa catalog exact. |
| MATCHING_GAP | 1 | Mark có trong register và trên trường đã scan, với 4 token vượt cửa sổ exact. |
| SCORING_GAP | 0 | Với default không có ca scope này trả finding liên quan HIGH rồi tổng hợp xuống mức thấp hơn. |
| CONTEXT_RELEVANCE_GAP | 116 | Giả thuyết từ label hoặc ngữ cảnh fixture và finding. Mỗi ca cần reviewer xác thực cách dùng. |
| ANNOTATION_CONFLICT | 0 | Không thấy nhãn khác nhau với cùng exact input trong các ID chọn. |
| INSUFFICIENT_EVIDENCE | 107 | Frozen HIGH → Ổn thiếu annotation mark và trường. |

Không quan sát được CATALOG_STATUS_FILTERED, INPUT_FIELD_NOT_EVALUATED ngoài bốn ca chữ in, OCR_INCOMPLETE trong Track A, NORMALIZATION_GAP đã xác nhận, hay UNKNOWN riêng. Trên 263 ca HIGH chọn sau khi loại trùng, 226 không sinh finding và 37 sinh finding khác mark hoặc chưa xác nhận alias. Việc vắng khóa catalog là quan sát exact. Để kết luận nguyên nhân cuối cùng cho một fixture còn cần đối chiếu variant, vị trí, status, goods, class, và thế nào là ứng dụng thương hiệu theo rubric. Ví dụ `TM-0004` có surface `Adiddas` vắng exact, với finding `catalog_fuzzy` MEDIUM cho Adidas. Đây là severity contract của fuzzy trong 11b. [Bảng rule và chế độ](../matching-rule-coverage.md)

## 3. Catalog và coverage-corrected evaluation

Register tham chiếu lấy tên hiển thị từ pool của fixture, chuẩn hóa bằng Java TextNormalizer, bỏ trùng theo khóa, rồi tạo CatalogMark hai tham số. Cả 102 record đều thiếu source status và Nice class. Không có metadata để xác minh lọc status, class relevance hoặc quyền đăng ký. In-memory lookup tìm normalized key, tạo shortlist trigram rồi áp ngưỡng OSA. PostgreSQL production chọn explicit version, dùng `normalized = ANY` cho exact và `pg_trgm` cho shortlist. Kết quả in-memory không đại diện cho ingestion hoặc độ phủ của PostgreSQL runtime. [Register nguồn](../../../../trademark-scanner/src/test/resources/eval/synthetic/reference-register.txt) · [Catalog PostgreSQL](../../../../api/src/main/java/com/thanhdatpb/listingguard/api/trademark/PostgresTrademarkCatalog.java)

| Tập dương HIGH hoặc Nên xem | Có khóa / có mark annotation | Thiếu khóa | Thiếu mark annotation | Covered-positive recall |
| --- | ---: | ---: | ---: | ---: |
| Golden | 193/549 | 356 | 0 | 190/193 (95,5–99,5%) |
| Must-catch | 62/191 | 129 | 0 | 62/62 (94,2–100%) |
| Frozen public | N/A | Chưa biết | 200 | N/A |

Trên golden, HIGH recall đạt **91/92** (94,1–99,8%) nếu khóa có trong catalog và exact surface hiện diện trên trường thực sự scan. Có 1 HIGH → Ổn và 82/82 expected OK bị gắn cờ trong cohort 272 ca này. Đây là nhóm chọn theo evidence vốn dễ sinh hit. Nhóm hẹp hơn gồm khóa present và trường được annot đã truyền cho scanner có 19/19 HIGH (83,2–100%) và 8/8 OK bị gắn cờ. Hai mẫu số không đo mức cải thiện của một bản sửa.

Fixture độc lập gồm bốn record giả với serial cục bộ, status, Nice class và checksum. Chạy đúng năm probe cố định, giữ ruleset và input, thay catalog rỗng bằng fixture đầy đủ cho probes. HIGH recall đi từ 0/3 lên 2/3 (Wilson 20,8–93,9%). HIGH → Ổn giảm 3 xuống 1, FP giữ 0/1. Exact một token và phrase ba token chuyển lên HIGH. Phrase bốn token vẫn Ổn. Fuzzy đối chứng ở mức Nên xem. Những đối chứng này cho biết scanner sẽ làm gì khi nhận được evidence và không dự đoán chất lượng live. [Fixture và provenance](../../../../trademark-scanner/src/test/resources/matching/tm-opt01a-catalog.v1.json) · [Checksum](../../../../trademark-scanner/src/test/resources/matching/tm-opt01a-catalog.v1.json.sha256)

## 4. Input, chữ in và OCR

`TrademarkCheckService.input` tạo input sau adapter marketplace. `ListingAuditor` gọi listing scan, sau đó dùng `designFindings` cho `design_text` và `pictureFindings` cho từng asset `image_ocr`. Findings của ảnh có asset ID riêng. Strict còn cần cùng catalog snapshot và completeness, và kiểm riêng bề mặt Amazon Custom. Có ảnh được lưu khác với ảnh đã đọc đầy đủ. Kiểm tra local dùng OCR mock và dữ liệu đã lưu từ mock qua pipeline. [Adapter và dịch vụ](../../../../api/src/main/java/com/thanhdatpb/listingguard/api/trademark/TrademarkCheckService.java) · [ListingAuditor](../../../../api/src/main/java/com/thanhdatpb/listingguard/api/workspace/audit/ListingAuditor.java) · [Fixture pipeline](../../../../api/src/test/java/com/thanhdatpb/listingguard/api/workspace/audit/PrintedTextAuditIntegrationTest.java) · [Strict và Amazon Custom](../../../../api/src/test/java/com/thanhdatpb/listingguard/api/workspace/audit/StrictTrademarkPublicationIntegrationTest.java)

Phép đo chữ in giữ nguyên 102 mark, chạy `scanPrinted` trên mọi `image_text` fixture không rỗng và hợp nhất mức cao nhất với kết quả listing. Đây là provided text, khác với stored OCR từ mock và output OCR model thực. Các lượt paired có 0 abstention. Việc thêm bề mặt có thể tăng mức Nên xem dù HIGH vẫn giữ nguyên.

| Cohort có provided text | n | HIGH recall trước → sau | HIGH → Ổn | FP | F1 |
| --- | ---: | ---: | ---: | ---: | ---: |
| Golden | 150 | 28/64 → 28/64 | 31 → 31 | 9 → 9 | 54,9% → 60,4% |
| Frozen public | 80 | 0/33 → 12/33 | 33 → 18 | 0 → 0 | 0% → 50,7% |

Bốn ca HIGH có annotation `image_text` trong golden là `HARD-017`, `HARD-023`, `HARD-030` và `HARD-034`. Một số surface cũng xuất hiện trong title nhưng đường listing không chuyển thành chữ in. Bổ sung provided text với register cũ chưa cứu được bốn ca, phù hợp với khoảng trống exact key đồng thời. Frozen có image_text trong fixture nhưng không có cột annotation vị trí để gọi đó là evidence duy nhất cho từng nhãn. Frozen được đo trên config đã định nghĩa, và là benchmark công khai.

## 5. Reproduction matching và scoring

- **MATCH-01 · Exact phrase bốn token.** `TM-0150` có normalized mark `penn state nittany lions` trên title, bullet, description và search terms. Direct exact lookup thấy record. Default `maxExactTokens=3` cắt cụm trước lookup, không có finding và trả Ổn. Probe độc lập `Talven Qorvi Jexul Brena` có cùng lỗi. Chỉ tăng cửa sổ exact trong một ruleset parse tại test cho phép `catalog_phrase` trả HIGH. Fuzzy vẫn giới hạn ba token. Phần cụm ba token, fuzzy control và clean control giữ kết quả mong đợi. Tăng số cửa sổ có thể tạo FP ở phrase dài và tăng fanout trên catalog thực.
- **SCORE-01 · Step5 hạ finding liên quan.** `TM-0034` Vans và `TM-0144` Louis Vuitton có exact/phrase HIGH mặc định. Step5 trả finding EXACT/PHRASE similarity 1, relatedness 0,15, score 0,15 và tổng Ổn. `TM-0034` thêm lý do từ thông dụng thiếu cue chủ sở hữu. Hai ca vi phạm hợp đồng giữ must-catch HIGH khi đổi biến thể. Không có chứng cứ goods hoặc class độc lập trong register.
- **SCORE-02 · Phân biệt finding và tổng hợp.** `TM-0060` có finding phrase thấp nhưng tổng Step5 vẫn HIGH. `HARD-123` không có Step5 finding. Đây là hai trạng thái khác với SCORE-01. `Precedence` chạy trước khi tạo findings, và mặc định lấy mức cao nhất từ findings còn lại. `RiskScorer` chỉ tạo proposed risk ở cấu hình shadow, còn Step5 có scoring và retrieval riêng. Hybrid dùng quyết định tổng hợp từ hai đường. Không gán nguyên nhân precedence cho một hit chưa có nhật ký trước precedence. [Báo cáo scorer cũ](../../../matching/scorer-release-decision.md) · [Mã scanner](../../../../trademark-scanner/src/main/java/com/thanhdatpb/listingguard/trademark/TrademarkScanner.java)

Default đã quan sát `catalog_exact` và `catalog_fuzzy`; `catalog_phrase`, geo/sport và color chạy theo bộ rule mặc định và context. Watchlist vắng trong Track A. Famous-name list mới và sound-alike độc lập thuộc cấu hình hoặc đường thử nghiệm khác. Các test matching hiện có cover joined/split, fuzzy và phonetic. Không suy từ hit một phần qua các đường này sang status, owner hoặc quyền dùng mark. [Ma trận rule](../matching-rule-coverage.md)

## 6. False positive từ thông dụng

Trong 116 golden FP, exact xuất hiện trên 103, fuzzy trên 48, cả hai trên 35. Các nhóm mức giả thuyết chồng lấp gồm 80 generic/descriptive, 72 fixture nói khác nhóm hàng, 13 geographic, 7 sports ambiguity, 48 có ứng viên fuzzy collision, 34 annotation cần xác minh và 35 thiếu cue context rõ. Các nhãn category này mô tả bằng chứng hiện có trong fixture, không tự xác nhận nghĩa sử dụng. `TM-0013` chỉ sinh ba finding fuzzy MEDIUM `phone → iPhone` trên title, description và search terms. `TM-0204` cho thấy ordinary use của Apple trong bối cảnh orchard. `TM-0034` bảo vệ phía HIGH khi nghiên cứu ordinary-use cues.

`RiskScorerMeasureTest`, trên ruleset shadow riêng, ghi dương bắt được 12/13 ở cả baseline và proposed, harmless HIGH/MEDIUM giảm 8/15 xuống 3/15. Mẫu nhỏ này là nguồn giả thuyết. Product class, neighboring words, field brand/shop, title position, distinctiveness metadata và fame có thể cấp thêm evidence. Một cụm cue đầy đủ mới đáng kiểm thử trên các cặp ordinary/brand đối chứng. Common word, khác class, khác category và AI advisory đứng riêng đều không đủ căn cứ để giảm risk.

## 7. Scorer và safety

A dùng default. B dùng Step5. C dùng H1/H2/H3 từ harness hiện có. Giữ label, register và roster. Step5 thêm index, packaged entity snapshot và extension, đồng thời khác đường xử lý context và các field mà adapter chấm. So sánh là end-to-end của hai recipe. Parse chỉ đổi cửa sổ exact ở MATCH-01 là thí nghiệm matching riêng.

| Chế độ | Golden HIGH | Golden HIGH → Ổn / Nên xem | FP / 301 | FP nhóm common / 79 | Golden đúng → sai / sai → đúng | Must-catch HIGH | Must-catch HIGH cũ được giữ |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| A | 183/339 | 119 / 37 | 116 | 79 | — | 136/191 | 136/136 |
| B | 233/339 | 94 / 12 | 45 | 24 | 22 / 139 | 152/191 | 123/136 |
| H1 | 248/339 | 65 / 26 | 116 | 79 | 0 / 65 | 165/191 | 136/136 |
| H2 | 233/339 | 79 / 27 | 103 | 79 | 22 / 125 | 152/191 | 123/136 |
| H3 | 233/339 | 80 / 26 | 50 | 29 | 22 / 135 | 152/191 | 123/136 |

Trên tất cả golden, số listing HIGH của A được giữ là 276/397 ở B, H2, H3 và 397/397 ở H1. Số listing từ HIGH cũ xuống Ổn lần lượt là 117, 0, 0, 97 ở B, H1, H2, H3. Trong must-catch, B hạ 13 HIGH cũ xuống Ổn, H2/H3 hạ 13 xuống Nên xem. Với known gaps hiện tại, H1 còn 23 must-catch dưới HIGH ngoài gap list, B/H2/H3 còn 36. Kết quả khác tài liệu cũ dùng gap list 19 ID. Danh sách hiện tại có 3 ID. B, H2 và H3 vẫn có 13 hồi quy must-catch, và H1 phát sinh 3 đúng → sai trên frozen tháng Một dù giữ HIGH cũ. [Log từng biến thể và CI thống kê](observed.v1.json)

| Chế độ | Frozen tháng Mười Hai HIGH / FP | Frozen tháng Một HIGH / FP |
| --- | ---: | ---: |
| A | 4/60 · 20/100 | 26/100 · 26/100 |
| B | 60/60 · 0/100 | 49/100 · 6/100 |
| H1 | 60/60 · 20/100 | 57/100 · 28/100 |
| H2 | 60/60 · 0/100 | 49/100 · 20/100 |
| H3 | 60/60 · 0/100 | 49/100 · 9/100 |

Safety ở đây đo retention mức listing. Step5/hybrid chưa cung cấp key finding tương thích để chứng minh giữ từng HIGH finding, hoặc audit completeness và strict gate khi dùng output của biến thể. Release contract của harness loại Step5 qua prohibited regressions và must-catch ngoài gaps. Strict/Etsy regression thuộc pipeline hiện hành. Các đường scorer mới cần tái kiểm strict với evidence thiếu và fixture High cũ trước khi xét tích hợp. [Quyết định release trước đây](../../../matching/scorer-release-decision.md)

## 8. Lệnh tái lập

Chạy ở gốc repository với Java 21 và Docker thử nghiệm. PowerShell dùng `.\mvnw.cmd` thay `./mvnw` và đặt cả argument property trong dấu nháy nếu cần.

```bash
./mvnw -B -pl trademark-scanner -am -Dtm.opt01a=true -Dsurefire.failIfNoSpecifiedTests=false \
  '-Dtest=GoldenHarnessTest,TrademarkCoverageResearchTest,CatalogMatchingTest,Heldout2027IntegrityTest,Step5ScorerTest,RiskScorerMeasureTest,PrintedTextTest,SyntheticTrademarkEvalTest,FuzzyGoldenDataTest' test
python -B scripts/trademark-quality.py --scanner trademark-scanner/target/tm-qa01-scanner.json --out target/tm-qa01
python -B scripts/trademark-opt01a.py
python -B scripts/trademark-opt01a.py --case TM-0150
./mvnw -B -pl api -am -Dsurefire.failIfNoSpecifiedTests=false \
  '-Dtest=PrintedTextAuditIntegrationTest,ImageTextGateIntegrationTest,ImageTextOffIntegrationTest,StrictTrademarkPublicationIntegrationTest,StrictEtsyPostingIntegrationTest,ListingEvalGateTest,AiIntelligenceEvalGateTest,PolicyKnowledgeIntegrationTest' test
./mvnw -B verify
python -B scripts/check-doc-links.py
git diff --check
```

Trong Windows, `-Dsurefire.useManifestOnlyJar=false` cho phép chạy Maven khi Surefire 3.6.1 mất truy cập resource bằng manifest-only JAR. Lượt tập trung dùng Surefire 3.5.6 trực tiếp sau `test-compile`. Precision v4 và suite synthetic/fuzzy đã được tái lập. Các bộ riêng của served ruleset có kiểm integrity. Phiên đánh giá `ServedRulesetEval` trên catalog runtime còn thiếu quyền đọc. [Dataset audit](../dataset-audit.md) · [Runbook catalog](../../../matching/real-catalog-operator-runbook.md)
