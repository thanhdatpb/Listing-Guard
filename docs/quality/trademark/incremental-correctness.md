# TM-OPT02A · Recall, bằng chứng và fanout trong shadow

Thí nghiệm cô lập vẫn quét đầy đủ A và B. Chỉ cohort candidate được quét thêm dưới B để đối chiếu. Catalog được phục vụ trong tiến trình thử nghiệm và trả về cấu hình ban đầu sau lần gọi. Strict gate tiếp tục lấy bằng chứng từ audit chính thức. [Runbook shadow](../../operations/trademark-catalog/shadow-reaudit.md) [ADR-106](../../adr/ADR-106-complete-trademark-verification-for-publication.md)

## Điều kiện quét xuôi và chọn ngược

Bộ lọc thu hẹp được khóa theo SHA-256 của ruleset bất biến `trademark-risk-2026-11b` và yêu cầu scorer thử nghiệm tắt. Bản ruleset khác, scorer bật hoặc hơn 512 event đều chọn toàn bộ scope và báo lý do. V122 dùng cả dạng chuẩn trước và sau. So sánh catalog không tương thích tiếp tục bị chặn trước khi quét.

| Đường | Scanner xuôi | Shadow chọn ngược | Bằng chứng / fallback |
| --- | --- | --- | --- |
| Exact, phrase | `CatalogHits.grams` lấy token liên tiếp trong một trường đến `maxExactTokens`; `findExact` tra dạng normalized. | Khớp substring khi bỏ khoảng trắng trong từng trường, chứa mọi gram exact và chọn dư dạng nối/tách. | Frozen exact, phrase, joined và split; không áp luật loại theo class. |
| Fuzzy | Gram 1–3 token, 5–40 code point theo ruleset này; PostgreSQL `%` sử dụng pg_trgm, gồm biên từ. `closest` chọn điểm OSA cao nhất đạt ngưỡng cuối. | Cùng chuẩn NFC và tokenizer, dùng bound độ dài rồi gọi chính `Similarity.score`. Bỏ điều kiện shortlist ở chiều ngược, nên giữ được mọi form qua cả hai bước phía xuôi. Lượt truy vấn shortlist phía xuôi có thể không trả form được chọn ở chiều ngược. | Fixture Lunex/Luvex, kiểm thử PostgreSQL trên đột biến có edit, Unicode, dấu câu, chữ in, ảnh. Nếu vượt ngân sách so sánh thì chọn listing đầy đủ. |
| Phonetic, Step 5, alias nổi tiếng, common words suy từ cả catalog | Có thể tra alias ngoài bề mặt chữ hoặc dựa vào cả catalog khi bật cấu hình tương ứng. | Chưa có cổng đảo được chứng minh. | Ruleset hoặc scorer ngoài cấu hình đã đối chứng buộc chọn toàn scope. |
| Geo/sport, color, class và watchlist | Context riêng tác động vào rule; color dựa trên finding catalog, watchlist dùng scope tenant/project. | Giữ candidate cho match catalog bất kể class hoặc từ phổ biến. | Thay đổi watchlist, profile, ruleset hoặc activation làm checkpoint stale. |
| Chuẩn hóa marketplace và chữ in | `TrademarkCheckService.input` dùng adapter của marketplace. `ListingAuditor.designFindings` kiểm tra chữ in; OCR có thêm dạng khôi phục dấu cách từ catalog. | Title, tags, bullets, description, brand, search terms và design text dùng chung tokenizer với scanner. OCR có chữ chọn full path vì phần văn bản khôi phục có thể sinh gram phụ. | Etsy được đo bằng PostgreSQL. Ảnh chưa đọc, OCR lỗi và Amazon Custom chọn đầy đủ, báo incomplete theo hợp đồng shadow hiện tại. |

Khoảng cách edit ít nhất bằng chênh lệch chiều dài theo code point. Với chuỗi dài nhất có `L` code point, `min(lenA,lenB)/L` là cận trên của điểm OSA. Cùng phép chia số thực với scanner giữ nguyên điểm tại ranh giới. So hai phía event để thấy cả kết quả mới, kết quả biến mất và trường hợp mark thay đổi làm một mark khác thắng theo thứ tự của scanner. Không dùng danh sách từ thông dụng, AI hoặc top-N để cắt candidate. Trigram nội bộ `vor` giữa `Ivory` và `Talvorn` riêng lẻ không đạt điều kiện OSA.

[ShadowCandidates](../../../api/src/main/java/com/thanhdatpb/listingguard/api/workspace/audit/ShadowCandidates.java) [CatalogHits](../../../trademark-scanner/src/main/java/com/thanhdatpb/listingguard/trademark/rules/CatalogHits.java) [Similarity](../../../trademark-scanner/src/main/java/com/thanhdatpb/listingguard/trademark/match/Similarity.java) [PostgresTrademarkCatalog](../../../api/src/main/java/com/thanhdatpb/listingguard/api/trademark/PostgresTrademarkCatalog.java) [ListingAuditor](../../../api/src/main/java/com/thanhdatpb/listingguard/api/workspace/audit/ListingAuditor.java)

## Oracle và khả năng chạy lại

- **Finding** giữ đúng định nghĩa TM-QA01, gồm identity, mức, serial, tài sản và span. **HIGH** chỉ đếm finding HIGH mới hoặc đổi ở B theo định nghĩa cũ.
- **Risk** đo listing đổi mức trademark cao nhất trên các finding ghi nhận được, tính cả khi finding cuối cùng biến mất. Dùng cùng A và B cho cả hai lượt.
- **Evidence** đo thay đổi khóa finding hoặc thay đổi phần trình bày (mark, message, suggestion, đường dẫn nguồn) của khóa ổn định. Evidence tính thêm thay đổi projection của serial được trích dẫn; lời giải thích và text chỉ dùng trong bộ nhớ để so sánh.
- **Metadata** đếm một lần cho mỗi serial catalog có cả hai phía trong evidence thực tế của listing và có projection đổi trong V122. Projection có normalized mark, status, Nice classes, register, drawing code và các cờ thực sự hiện hữu. Schema nguồn chưa cung cấp owner, goods/services hay số đăng ký cho phép đo này. Với mark gộp nhiều serial, oracle chỉ quan sát serial chính mà audit trả về. Thiếu bằng chứng giữ full audit. `REMOVED_FROM_SNAPSHOT` là thiếu record trong projection.
- Đổi riêng generation không biến mọi finding thành thay đổi. Metric mở rộng giữ mẫu số riêng. Incomplete nằm ngoài mẫu số đã xác định và vẫn chặn cổng chất lượng. Mẫu số rỗng báo N/A.

V125 chỉ thêm các cột nullable vào journal shadow. Run cũ hoàn tất vẫn đọc được với metric mới chưa đo. Checkpoint từ oracle cũ trở thành `STALE`, tạo experiment mới để chạy lại. Tạm dừng runner và rollback binary nếu cần, giữ nguyên journal đã ghi. Không phục hồi bằng cách sửa checksum migration hay làm lại official audit. [ShadowEvidence](../../../api/src/main/java/com/thanhdatpb/listingguard/api/workspace/audit/ShadowEvidence.java) [V125](../../../api/src/main/resources/db/migration/V125__shadow_evidence_metrics.sql) [V122](../../../api/src/main/resources/db/migration/V122__catalog_change_preview.sql)

## Tái lập

Chạy trong hai worktree riêng, trên base `b182d777810f6085cab2b7477566232b94c00bae` và commit cần đo. Mỗi worktree dùng Java 21 và PostgreSQL thử nghiệm. Lượt CI thông thường giữ 41 fixture; tùy chọn performance đếm thêm Tier 1. Giữ file raw base ở đường dẫn riêng.

```bash
./mvnw -B -Pweb-system-node -pl api -am -Dsurefire.failIfNoSpecifiedTests=false \
  '-Dtest=CatalogShadowQualityTest#qualityBenchmarkCatalogPairs' -Dtm.quality.performance=true test
```

```bash
python3 scripts/trademark-quality.py --shadow-before "$BASE_RAW" \
  --shadow api/target/tm-qa01-shadow.json --out target/tm-opt02a
```

Script kiểm hash fixture/catalog, ruleset, population và kết quả full reference từng ca trước khi đối chiếu. Báo cáo mới có đường dẫn riêng; không ghi đè v1. Wilson hai phía 95% chỉ mô tả tập fixture tương quan. [Benchmark TM-QA01](benchmark-design.md) [Fixture v1](../../../eval/trademark/quality/v1/shadow-cases.json)

## Kết quả fixture

Base đã tái hiện `catalog-deltas/substitution`. PostgreSQL đưa `Luvex` vào shortlist của `Lunex`, OSA đạt 0,80 và full B cho `catalog_fuzzy` mức Nên xem. Candidate cũ không thấy trigram nội bộ chung. Sau thay đổi, ca này được chọn và giữ finding của B. Đối chứng `Lunis` vẫn không có delta full và đã rời candidate set. Trên 41 listing khai báo, 40 được xử lý, một thuộc comparison sai coverage và một trong roster đã xử lý có OCR incomplete.

| Chỉ số trên cohort chất lượng | Base | Sau |
| --- | ---: | ---: |
| Candidate | 32/40 | 29/40 |
| Candidate recall, oracle giữ nguyên | 25/26 (96,15%) | 26/26 (100%) |
| Finding recall | 27/28 | 28/28 |
| HIGH recall | 19/19 | 19/19 |
| Candidate precision, oracle giữ nguyên | 25/32 (78,1%) | 26/29 (89,7%) |
| Giảm lượt B dự kiến | 8/40 (20%) | 11/40 (27,5%) |
| Candidate recall, oracle mở rộng | Chưa đo | 28/28 |
| Evidence / metadata / risk recall | Chưa đo | 30/30 · 2/2 · 26/26 |

Cận dưới Wilson 95% của candidate recall sau sửa là 87,1%, finding 87,9%, HIGH 83,2%, evidence 88,6% và metadata 34,2%. Hai listing đổi status và Nice class cùng giữ khóa finding cũ. Oracle mở rộng thêm hai listing này vào mẫu số. Các ca fuzzy sinh từ cùng một nhóm mark và cohort Tier 1 lặp form, nên cỡ mẫu hiệu dụng nhỏ hơn số quan sát.

Common-word cohort vẫn chọn 9/10 listing, tìm lại 9/9 listing có delta. `Driver` thực sự có finding theo full B. Với catalog-deltas, nhánh chọn đầu tiên ghi nhận 13 match compact (title 10, tags 1, description 1, chữ in 1), 4 fuzzy ở title, 2 fallback OCR có chữ và 1 fallback OCR lỗi. Tổng fallback của 40 dòng đã xử lý là 3/40 và 1 dòng vẫn incomplete. Preview tăng từ 27 lên 28 do tìm lại finding của `substitution`. Replay giữ nguyên tổng.

## Hiệu năng Tier 1

Cùng workload thưa 1.000 listing với 100 title chứa `Krelvo` và 900 title chứa `Ivory`. Tất cả description chứa `Ivory`. Có 900 title và 1.000 description trùng trigram `vor` của event `Talvorn`; candidate trước đây chọn cả roster. Sau sửa candidate là 100, cùng tìm lại 100/100 affected, giảm dự kiến 900/1.000 lượt B. Đây là trường hợp sparse nhiều event. Cohort common-word kiểm trường hợp dày; các ca fuzzy sinh từ biến thể kiểm độ phủ, chưa đủ để đo throughput của workload fuzzy-heavy. Tier 2 và 3 chưa chạy vì một experiment giới hạn 5.000 listing và các lượt lớn cần chia scope cùng phép đo độc lập.

Lượt chạy so sánh đầu tiên mất khoảng 50,7 giây trước sửa và 31,5 giây sau sửa, gồm toàn bộ các lần gọi và checkpoint. Throughput tương ứng 19,7 và 31,7 listing/giây. Replay sau COMPLETE khoảng 10 ms và 15 ms. Trên lượt sau, truy vấn hint V122 2 lần (1,3 ms), đọc input ảnh 1.000 lần (1,27 s), tra metadata theo trang 41 lần (47 ms); ba số này chỉ gồm những truy vấn được gắn phép đo. Candidate discovery gồm đọc ảnh và chuẩn hóa mất 1,44 s. Full A 9,84 s, full B 7,22 s, candidate scan 0,54 s, tổng thời gian trong batch 31,12 s. Chênh lệch giữa các phần đã tách với batch gồm tải listing, xác minh context, ghi journal và cursor; không quy toàn bộ chênh lệch thành phí checkpoint. Không dùng wall-clock một lượt trên runner dùng chung làm SLA.

`EXPLAIN` cho event load và keyset roster dùng lần lượt `trademark_catalog_change_preview_pkey` và `trademark_shadow_listing_pkey`. Không có truy vấn fuzzy mới qua SQL. Journal tuple Tier 1 tăng từ 290.000 lên 311.200 byte; chỉ mục journal sau sửa 65.536 byte tính trên cả bảng fixture. PostgreSQL 16, Java 21, cgroup 4 CPU / 16 GiB, một worker shadow, catalog A/B 5/9 record, cache sử dụng bình thường không reset. Khoản giảm dự kiến tính số lượt quét B; shadow vẫn chịu chi phí full A/B.

Lượt đo tài nguyên có Maven chạy đồng thời trong worktree khác mất 65,7 giây và vẫn chọn 100 candidate. PostgreSQL ghi thêm 2.415.592 byte WAL ở cấp cụm thử nghiệm trong cửa sổ đo. JVM đo peak riêng theo pool sau khi dựng fixture, khoảng 248 MiB Eden, 134 MiB Old Gen và 151 MiB Metaspace. Các đỉnh có thể xảy ra ở các thời điểm khác nhau và không đại diện RSS. Lượt đo candidate cuối xác nhận cùng 100/1.000 candidate, 33,4 giây cho shadow và 16,5 ms khi replay. WAL trong cửa sổ đo là 2.417.232 byte. Chưa đo RSS PostgreSQL/JVM hoặc temporary spill một cách quy được cho lượt đánh giá. [Số đo và các hash đầu vào](../../../eval/trademark/quality/tm-opt02a/observed.json)

## Quyết định

| Hạng mục | Quyết định |
| --- | --- |
| Tái lập baseline, sửa fuzzy và mở rộng oracle trên fixture | **GO** |
| Đánh giá mở rộng trong shadow cô lập | **GO có điều kiện** khi có corpus được duyệt, giữ full A/B và giám sát fallback |
| Candidate recall ≥99,5% trên dữ liệu đại diện | **NO-GO** vì thiếu holdout độc lập và coverage cho các cấu hình ngoài ruleset đã khóa |
| Thay full re-audit, production monitoring, tự activate catalog | **NO-GO** vì chưa có bằng chứng runtime, nguồn và tài nguyên |
| Carry-forward strict evidence | **NO-GO**; strict tiếp tục đọc audit chính thức đúng generation |

Bước kế tiếp là thêm lớp đối chứng riêng cho scorer thử nghiệm, alias, corpus-wide word counts và OCR khôi phục khoảng trắng; đo dense/fuzzy-heavy và Tier 2 tách account trước khi cân nhắc thu hẹp thêm. So sánh Hugging Face thuộc TM-HF01. [Backlog TM-QA01](optimization-backlog.md)
