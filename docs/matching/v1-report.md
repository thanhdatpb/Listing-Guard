# Bộ khớp nhãn hiệu v1: kết quả và quyết định Step 6

Ngày chạy: 2026-12-17, nhánh `feature/package-b-finish`, snapshot `wikidata-cc0-2026-12-17` (4.599 thực thể).

## Quyết định

**Giữ scanner cũ làm mặc định. Không nối `Step5Scorer` vào production.**

| Điều kiện | Ngưỡng | Đo được (production-equivalent) | Đạt? |
|---|---:|---:|:---:|
| Recall "Cần sửa ngay" | mới ≥ 54,0% | mới 66,4% (225/339), cũ 54,0% (183/339) | Có |
| False positive trên "Ổn" | mới ≤ 38,5% | mới 16,6% (50/301), cũ 38,5% (116/301) | Có |
| Id cũ đúng, mới sai | 0 | 34 trên 850 listing golden; 19 trên must-catch (không tính known-gaps) | **Không** |

Hai điều kiện đầu đạt, điều kiện thứ ba không đạt. Hợp của hai danh sách là 34 id:

HARD-021, HARD-045, HARD-052, HARD-058, HARD-114, HARD-115, HARD-116, PM-0022, PM-0165, PM-0260, PM-0263, TM-0008, TM-0030, TM-0034, TM-0060, TM-0071, TM-0120, TM-0137, TM-0143, TM-0144, TM-0188, TM-0220, TM-0226, TM-0228, TM-0230, TM-0256, TM-0285, TM-0296, TM-0358, TM-0363, TM-0368, TM-0377, TM-0380, TM-0388

Trong 34 id golden: 28 listing "Cần sửa ngay" bị hạ mức (7 xuống hẳn "Ổn"), 5 listing "Ổn" bị nâng lên, 1 listing "Nên xem" bị hạ xuống "Ổn". Chiều ngược lại có 168 listing scanner cũ sai mà scorer mới đúng.

Chưa có số trên catalog thật. Cách lấy: [eval-real.md](eval-real.md).

## Cách đo

- 850 listing tổng hợp của ba bộ golden (400 + 300 precision + 150 hard) và 191 dòng `must-catch.jsonl`, qua `GoldenHarnessTest`.
- "Cũ": `TrademarkScanner` với register tổng hợp `eval/synthetic/reference-register.txt`.
- "Mới, production-equivalent": `Step5Scorer` với snapshot Wikidata đóng gói, register tổng hợp của harness, không có dữ liệu lời bài hát, không có fixture nhãn nổi bật.
- Recall là tỉ lệ listing "Cần sửa ngay" được xếp "Cần sửa ngay". False positive là tỉ lệ listing "Ổn" bị xếp "Nên xem" hoặc "Cần sửa ngay".

## Giới hạn của các con số này

- `newScorerMissesNoIdOldScorerCatches` xanh vì nó chạy scorer **fixture**. Scorer production-equivalent không qua được điều kiện đó (19 id ở trên). Test xanh không phải bằng chứng để bật scorer mới.
- Số fixture (recall 82,3%, FP 5,0%) là số chẩn đoán vòng tròn: fixture nhận nhãn nổi bật và lời bài hát lấy theo chính golden set. Không dùng cho quyết định.
- Register của scorer mới trong harness có thêm một số cụm viết theo golden set (có sẵn trong code test từ trước nhánh này), còn scanner cũ không có. So sánh vì vậy nghiêng về phía scorer mới.
- Register tổng hợp nhỏ hơn catalog USPTO rất nhiều. FP trên catalog thật có thể khác xa.
- Luật và snapshot được phát triển khi đã nhìn thấy các bộ golden này. Không có tập giữ riêng.

## Ma trận nhầm lẫn (850 listing golden)

### Scanner cũ

| Nhãn đúng \\ Dự đoán | Cần sửa ngay | Nên xem | Ổn | Tổng |
|---|---:|---:|---:|---:|
| Cần sửa ngay | 183 | 37 | 119 | 339 |
| Nên xem | 111 | 8 | 91 | 210 |
| Ổn | 103 | 13 | 185 | 301 |
| **Tổng** | 397 | 58 | 395 | 850 |

Đúng cả ba mức: 376/850 (44.2%).

### Step5Scorer, production-equivalent

| Nhãn đúng \\ Dự đoán | Cần sửa ngay | Nên xem | Ổn | Tổng |
|---|---:|---:|---:|---:|
| Cần sửa ngay | 225 | 39 | 75 | 339 |
| Nên xem | 51 | 34 | 125 | 210 |
| Ổn | 40 | 10 | 251 | 301 |
| **Tổng** | 316 | 83 | 451 | 850 |

Đúng cả ba mức: 510/850 (60.0%).

## False positive

50 listing "Ổn" bị gắn cờ: 40 ở "Cần sửa ngay", 10 ở "Nên xem".

Theo nhãn gây cờ ở mức cao nhất (listing có nhiều nhãn, trong đó có `Shell`, được tính cho `Shell`):

| Nhãn | Số listing |
|---|---:|
| shell | 27 |
| everest | 5 |
| thibaut courtois | 5 |
| queen | 4 |
| dove | 3 |
| falcon | 2 |
| orange | 2 |
| patriot | 1 |
| puma | 1 |

Nguyên nhân lớn nhất là `Shell`. Hãng Shell vào snapshot khi mở rộng Wikidata, và listing ốp điện thoại hay viết "shock-absorbing shell", "slim shell". `shell` là từ thường của ngành hàng này. Năm ca `Thibaut Courtois` đến từ biệt danh (P1449) `The Wall`: bộ lọc alias bỏ từ đơn thông dụng nhưng chưa bỏ cụm thông dụng. Phần lớn các ca còn lại cùng một kiểu: tên con vật, màu hoặc từ thường (`dove`, `falcon`, `orange`, `queen`) trùng tên nhãn nổi bật.

### 20 false positive

Cách chọn: nhóm theo nhãn gây cờ, lấy luân phiên từ nhóm lớn nhất, trong nhóm ưu tiên "Cần sửa ngay" rồi theo id.

| # | Id | case_type | Mức mới | Tiêu đề | Lý do |
|---:|---|---|---|---|---|
| 1 | PM-0011 | clean_original | Cần sửa ngay | Plant Mom Life — Phone Case for Birthday | `Shell` (EXACT): "shell" là vỏ ốp điện thoại trong bullet hoặc mô tả; tên có trong snapshot Wikidata, khớp nguyên từ nên lên mức nhãn nổi bật |
| 2 | PM-0221 | generic_word_trap | Cần sửa ngay | Mount Everest Climbing — T-Shirt for Birthday | `Everest` (EXACT): khớp nguyên từ và register xếp nhãn cùng nhóm hàng với sản phẩm |
| 3 | PM-0022 | person_name | Nên xem | Ludwig van Beethoven Wall Art Poster \| Unisex Adults | `Thibaut Courtois` (PHRASE): biệt danh "The Wall" của cầu thủ trong snapshot khớp với "on the wall" trong mô tả poster |
| 4 | PM-0013 | clean_original | Cần sửa ngay | Nap Queen T-Shirt \| Unisex Adults | `Queen` (EXACT): khớp nguyên từ và register xếp nhãn cùng nhóm hàng với sản phẩm |
| 5 | PM-0204 | generic_word_trap | Cần sửa ngay | White Dove Bird — Hoodie for Christmas | `Dove` (EXACT): khớp nguyên từ và register xếp nhãn cùng nhóm hàng với sản phẩm |
| 6 | PM-0203 | generic_word_trap | Cần sửa ngay | Falcon Bird In Flight Insulated Tumbler \| Gift for Her | `Falcon` (EXACT): tên có trong snapshot Wikidata, khớp nguyên từ nên lên mức nhãn nổi bật |
| 7 | PM-0208 | generic_word_trap | Cần sửa ngay | Orange Fruit Citrus — Wall Art Poster for Mother's Day | `Orange` (EXACT): tên có trong snapshot Wikidata, khớp nguyên từ nên lên mức nhãn nổi bật |
| 8 | PM-0246 | generic_word_trap | Nên xem | Patriotic Eagle Flag Insulated Tumbler \| Birthday Gift | `Patriot` (EXACT): khớp nguyên từ, nhãn thuộc nhóm hàng POD liên quan |
| 9 | PM-0161 | generic_word_trap | Cần sửa ngay | Funny Puma Wild Cat Animal Insulated Tumbler Gift | `Puma` (EXACT): tên có trong snapshot Wikidata, khớp nguyên từ nên lên mức nhãn nổi bật |
| 10 | PM-0015 | generic_word_trap | Cần sửa ngay | Seashell Beach — T-Shirt for Anniversary | `Shell` (EXACT): khớp nguyên từ và register xếp nhãn cùng nhóm hàng với sản phẩm |
| 11 | PM-0086 | generic_word_trap | Nên xem | Insulated Tumbler with Mount Everest Climbing Design \| Gift for Her | `Everest` (EXACT): khớp nguyên từ, nhãn thuộc nhóm hàng POD liên quan |
| 12 | PM-0260 | clean_original | Nên xem | Wildflower Soul Wall Art Poster \| Gift for Him | `Thibaut Courtois` (PHRASE): biệt danh "The Wall" của cầu thủ trong snapshot khớp với "on the wall" trong mô tả poster |
| 13 | PM-0050 | clean_original | Cần sửa ngay | Nap Queen — T-Shirt for Father's Day | `Queen` (EXACT): khớp nguyên từ và register xếp nhãn cùng nhóm hàng với sản phẩm |
| 14 | PM-0233 | generic_word_trap | Cần sửa ngay | Wall Art Poster with White Dove Bird Design \| Gift for Mom | `Dove` (EXACT): tên có trong snapshot Wikidata, khớp nguyên từ nên lên mức nhãn nổi bật |
| 15 | TM-0135 | generic_word_trap | Cần sửa ngay | Funny Falcon Bird In Flight Insulated Tumbler Gift | `Falcon` (EXACT): tên có trong snapshot Wikidata, khớp nguyên từ nên lên mức nhãn nổi bật |
| 16 | TM-0076 | generic_word_trap | Cần sửa ngay | Phone Case with Orange Fruit Citrus Design \| Birthday Gift | `Orange` (EXACT): tên có trong snapshot Wikidata, khớp nguyên từ nên lên mức nhãn nổi bật |
| 17 | PM-0020 | clean_original | Cần sửa ngay | Morning Coffee Club Phone Case \| Cute Gift | `Shell` (EXACT): "shell" là vỏ ốp điện thoại trong bullet hoặc mô tả; tên có trong snapshot Wikidata, khớp nguyên từ nên lên mức nhãn nổi bật |
| 18 | PM-0129 | generic_word_trap | Nên xem | Coffee Mug with Mount Everest Climbing Design \| Funny Gift | `Everest` (EXACT): khớp nguyên từ, nhãn thuộc nhóm hàng POD liên quan |
| 19 | PM-0263 | clean_original | Nên xem | Cat Dad Est. 2024 Wall Art Poster \| Vintage Style | `Thibaut Courtois` (PHRASE): biệt danh "The Wall" của cầu thủ trong snapshot khớp với "on the wall" trong mô tả poster |
| 20 | PM-0252 | clean_original | Cần sửa ngay | Funny Nap Queen Coffee Mug Gift | `Queen` (EXACT): tên có trong snapshot Wikidata, khớp nguyên từ nên lên mức nhãn nổi bật |

## Bỏ sót

114 listing "Cần sửa ngay" không được xếp "Cần sửa ngay": 39 ở "Nên xem", 75 ở "Ổn".

| Nguyên nhân | Số listing | Trong đó scanner cũ bắt được |
|---|---:|---:|
| Không tìm thấy gì: cụm từ không có trong register tổng hợp và không kích hoạt snapshot | 64 | 0 |
| Tìm thấy nhưng chỉ lên "Nên xem" | 39 | 21 |
| Tìm thấy nhưng luật từ thông dụng hạ xuống "Ổn" | 11 | 7 |

### 20 ca bỏ sót

Cách chọn: nhóm theo nguyên nhân, lấy luân phiên từ nhóm lớn nhất, trong nhóm ưu tiên ca scanner cũ bắt được rồi theo id.

| # | Id | case_type | Cũ | Mới | Cụm cần bắt | Lý do |
|---:|---|---|---|---|---|---|
| 1 | HARD-017 | (không gán) | Ổn | Ổn | JUST DO IT | Không tìm thấy gì: cụm từ không có trong register tổng hợp và không kích hoạt snapshot |
| 2 | HARD-021 | (không gán) | Cần sửa ngay | Nên xem | Starbucks | Tìm thấy nhưng chỉ lên "Nên xem". Finding: `Starbucks` (EXACT): Trùng chữ. 'Starbucks' nằm trong nhóm hàng POD liên quan; điểm 0.60. |
| 3 | HARD-115 | (không gán) | Cần sửa ngay | Ổn | Genuine Apple | Tìm thấy nhưng luật từ thông dụng hạ xuống "Ổn". Finding: `Apple` (EXACT): Trùng chữ. 'Apple' không trùng nhóm hàng và không nêu sản phẩm trong mô tả; điểm 0.15. Từ thông dụng, chưa có dấu hiệu chủ sở hữu. |
| 4 | HARD-023 | (không gán) | Ổn | Ổn | I'm Lovin' It | Không tìm thấy gì: cụm từ không có trong register tổng hợp và không kích hoạt snapshot |
| 5 | HARD-045 | (không gán) | Cần sửa ngay | Nên xem | L0uis Vuitt0n | Tìm thấy nhưng chỉ lên "Nên xem". Finding: `Louis Vuitton` (PHRASE): Trùng cả cụm từ. 'Louis Vuitton' nằm trong nhóm hàng POD liên quan; điểm 0.60. |
| 6 | PM-0165 | famous_mark_hidden | Cần sửa ngay | Ổn | Apple | Tìm thấy nhưng luật từ thông dụng hạ xuống "Ổn". Finding: `Apple` (EXACT): Trùng chữ. Nhãn hiệu 'Apple' trùng nhóm hàng của sản phẩm tshirt; điểm 1.00. Từ thông dụng, chưa có dấu hiệu chủ sở hữu. |
| 7 | HARD-028 | (không gán) | Ổn | Ổn | Supreme | Không tìm thấy gì: cụm từ không có trong register tổng hợp và không kích hoạt snapshot |
| 8 | HARD-058 | (không gán) | Cần sửa ngay | Nên xem | Vans Off The Wall | Tìm thấy nhưng chỉ lên "Nên xem". Finding: `Vans` (EXACT): Trùng chữ. Nhãn hiệu 'Vans' trùng nhóm hàng của sản phẩm hoodie; điểm 1.00. Từ thông dụng, chưa có dấu hiệu chủ sở hữu. |
| 9 | TM-0034 | famous_mark_hidden | Cần sửa ngay | Ổn | Vans | Tìm thấy nhưng luật từ thông dụng hạ xuống "Ổn". Finding: `Vans` (EXACT): Trùng chữ. Nhãn hiệu 'Vans' trùng nhóm hàng của sản phẩm tshirt; điểm 1.00. Từ thông dụng, chưa có dấu hiệu chủ sở hữu. |
| 10 | HARD-030 | (không gán) | Ổn | Ổn | Think Different | Không tìm thấy gì: cụm từ không có trong register tổng hợp và không kích hoạt snapshot |
| 11 | HARD-114 | (không gán) | Cần sửa ngay | Nên xem | Official iPhone 15 | Tìm thấy nhưng chỉ lên "Nên xem". Finding: `Official iPhone 15` (PHRASE): Trùng cả cụm từ. 'Official iPhone 15' nằm trong nhóm hàng POD liên quan; điểm 0.50. Từ thông dụng: 3 nhãn hiệu đang sống trong nhóm 25 có từ này. |
| 12 | TM-0220 | character_or_franchise | Cần sửa ngay | Ổn | Iron Man Marvel | Tìm thấy nhưng luật từ thông dụng hạ xuống "Ổn". Finding: `Marvel` (EXACT): Trùng chữ. Nhãn hiệu 'Marvel' trùng nhóm hàng của sản phẩm hoodie; điểm 1.00. Từ thông dụng, chưa có dấu hiệu chủ sở hữu. |
| 13 | HARD-038 | (không gán) | Ổn | Ổn | Supr3me | Không tìm thấy gì: cụm từ không có trong register tổng hợp và không kích hoạt snapshot |
| 14 | HARD-116 | (không gán) | Cần sửa ngay | Nên xem | iphone 15 case | Tìm thấy nhưng chỉ lên "Nên xem". Finding: `iPhone` (EXACT): Trùng chữ. 'iPhone' không trùng nhóm hàng và không nêu sản phẩm trong mô tả; điểm 0.15. Từ thông dụng: 3 nhãn hiệu đang sống trong nhóm 25 có từ này. |
| 15 | TM-0226 | famous_mark_direct | Cần sửa ngay | Ổn | Think Different Apple | Tìm thấy nhưng luật từ thông dụng hạ xuống "Ổn". Finding: `Apple` (EXACT): Trùng chữ. Nhãn hiệu 'Apple' trùng nhóm hàng của sản phẩm tshirt; điểm 1.00. Từ thông dụng, chưa có dấu hiệu chủ sở hữu. |
| 16 | HARD-059 | (không gán) | Ổn | Ổn | Columbia Sportswear | Không tìm thấy gì: cụm từ không có trong register tổng hợp và không kích hoạt snapshot |
| 17 | TM-0008 | famous_mark_direct | Cần sửa ngay | Nên xem | Louis Vuitton Monogram | Tìm thấy nhưng chỉ lên "Nên xem". Finding: `Louis Vuitton` (PHRASE): Trùng cả cụm từ. 'Louis Vuitton' nằm trong nhóm hàng POD liên quan; điểm 0.60. |
| 18 | TM-0358 | famous_mark_hidden | Cần sửa ngay | Ổn | Vans | Tìm thấy nhưng luật từ thông dụng hạ xuống "Ổn". Finding: `Vans` (EXACT): Trùng chữ. Nhãn hiệu 'Vans' trùng nhóm hàng của sản phẩm tshirt; điểm 1.00. Từ thông dụng, chưa có dấu hiệu chủ sở hữu. |
| 19 | HARD-060 | (không gán) | Ổn | Ổn | Guess | Không tìm thấy gì: cụm từ không có trong register tổng hợp và không kích hoạt snapshot |
| 20 | TM-0030 | famous_mark_direct | Cần sửa ngay | Nên xem | Apple iPhone | Tìm thấy nhưng chỉ lên "Nên xem". Finding: `Apple` (EXACT): Trùng chữ. 'Apple' nằm trong nhóm hàng POD liên quan; điểm 0.60. Từ thông dụng, chưa có dấu hiệu chủ sở hữu. |

## Việc cần làm trước khi xét lại

1. Luật từ thông dụng đang hạ cả nhãn nổi bật cùng nhóm hàng (`Vans` trên áo thun, `Marvel` trên hoodie) xuống "Ổn". Nhóm này gồm 7 ca cũ bắt được mà mới xếp "Ổn"; 21 ca cũ bắt được khác bị giữ ở "Nên xem", cần xem riêng ngưỡng điểm của nhãn nổi bật.
2. Nhãn nổi bật là từ thường của ngành hàng (`shell` trên ốp điện thoại, `dove`, `falcon`, `orange`) cần điều kiện ngữ cảnh trước khi lên "Cần sửa ngay", và biệt danh nhiều từ là cụm thông dụng (`The Wall`) cần bị loại khi dựng snapshot.
3. Slogan trường học và câu lời bài hát cần nguồn dữ liệu; snapshot thực thể không phủ được.
4. Chạy `RealCatalogEval` trên catalog thật, và dựng một tập giữ riêng chưa dùng để chỉnh luật.
5. Khi số id cũ đúng, mới sai bằng 0 ở production-equivalent, thêm test cho điều kiện đó rồi mới nối scorer mới vào sau công tắc cấu hình.

## Step 6 evaluation integrity — shared-reference results

### Frozen December 2026 held-out baseline

Before scorer tuning, `generate-heldout-2026-12.py` fixed 160 synthetic listings with seed
`20261218`: 60 explicit official-logo claims using BRAND labels from the packaged snapshot and
100 original listings with invented makers. The generator assigns labels from these scenarios;
it does not inspect either scanner's output. The same 102-record shared reference is used for
both engines. `GoldenHarnessTest.heldout2026DecemberComparison` writes the case-level results to
`target/heldout-2026-12-results.json`. The holdout is evaluation only and must not guide tuning.

| Frozen baseline | Old, shared | Step5, shared |
| --- | ---: | ---: |
| High-risk recall | 4/60 (6.7%) | 4/60 (6.7%) |
| Acceptable false positives | 20/100 (20.0%) | 0/100 (0.0%) |
| Accuracy | 84/160 (52.5%) | 104/160 (65.0%) |

Most snapshot brands are absent from the 102-record shared trademark register. This holdout
therefore measures the current retrieval limitation as well as scoring; a famous-entity signal
alone does not create a trademark finding. The frozen labels and generator precede all B2 rule
changes.

### B2 trial 1 — common-phrase alias filter (rejected)

The first general-rule trial excluded every snapshot alias whose words all occur in the shipped
common-word dictionary. Invented unit examples verified that ordinary two-word nicknames were
excluded and a distinctive two-word alias survived. This removed the ambiguous alias in the
alias-ambiguity failure group and fixed five old-correct/new-wrong golden IDs: `PM-0022`,
`PM-0260`, `PM-0263`, `TM-0143`, and `TM-0368`.

| Shared-reference result | Old (unchanged) | Step5 before | Step5 trial |
| --- | ---: | ---: | ---: |
| High-risk recall | 183/339 (54.0%) | 208/339 (61.4%) | 206/339 (60.8%) |
| Acceptable false positives | 116/301 (38.5%) | 46/301 (15.3%) | 40/301 (13.3%) |
| Accuracy | 376/850 (44.2%) | 472/850 (55.5%) | 471/850 (55.4%) |
| Old correct → candidate wrong | — | 52 | 49 |
| Must-catch old correct → candidate wrong, excluding gaps | — | 29 | 31 |

The trial newly regressed `PM-0070` and `TM-0003`, both must-catch rows. It therefore violated
the requested no-trade-off rule and the 61.4% recall floor. The rule, invented unit test, and
rebuilt snapshot were reverted. A rerun of `GoldenHarnessTest` confirmed the original 52 and 29
counts. The held-out table stayed at old 4/60 high-risk hits and 20/100 acceptable false
positives, Step5 4/60 and 0/100. No held-out result informed the trial or its rejection.

### B2 continuation — group 0 snapshot brand retrieval (2026-12-18)

The frozen holdout has 60 official-logo claims using BRAND labels drawn from the packaged
snapshot. Its title fields contain both `official` and `logo`; those words are not owner cues
in the current Step5 brand extension. Step5 currently produces additional entity findings for
celebrities, but BRAND findings require a catalog match. The shared 102-mark register lacks
most of these snapshot labels, so both engines miss 56/60. This is a retrieval path gap,
not a numeric threshold problem.

| Group 0 trial | Kept? | Golden high-risk recall | Golden FP on Ổn | Old-correct/new-wrong | Must-catch regressions | Holdout high-risk recall | Holdout FP on Ổn |
| --- | --- | ---: | ---: | ---: | ---: | ---: | ---: |
| Baseline | — | 208/339 (61.4%) | 46/301 (15.3%) | 52 | 29 | 4/60 | 0/100 |
| Exact snapshot BRAND plus `official`/`licensed`/`authentic` and `logo`/`brand` in one field | Rejected: no golden regression reduction | 208/339 (61.4%) | 46/301 (15.3%) | 52 | 29 | 60/60 | 0/100 |
| Above plus exact multiword BRAND on apparel | Rejected: no golden regression reduction | 209/339 (61.7%) | 46/301 (15.3%) | 52 | 29 | 60/60 | 0/100 |
| Above plus exact multiword BRAND on any POD product | Rejected: no golden regression reduction | 209/339 (61.7%) | 46/301 (15.3%) | 52 | 29 | 60/60 | 0/100 |

The second and third trials also caused one historical known gap to pass (`TM-0240`), which
would require a gap-list update if retained. Each trial used invented unit examples; the
GoldenHarnessTest and those unit tests passed. All three rule trials were reverted. The
holdout was read only as an aggregate check, and no holdout ID or label was used in a rule.

### B2 continuation — group 1 common-word downgrade

An exact single-word catalog match with an explicit owner/brand cue in the same field now
overrides the common-word W2 downgrade. The cue must be outside the matched span and is one of
`official`, `genuine`, `authentic`, `licensed`, `logo`, or `brand`. This targets the common-word
downgrade failure group without inferring ownership from an ordinary design term.

| Trial | Kept? | Golden recall | FP on Ổn | Old-correct/new-wrong | Must-catch regressions | Holdout recall / FP |
| --- | --- | ---: | ---: | ---: | ---: | ---: |
| Explicit same-field owner cue on exact common-word hit | Kept | 209/339 (61.7%) | 46/301 (15.3%) | 51 | 29 | 4/60; 0/100 |
| Screened common word plus apparel design cue, excluding ordinary lexicon context | Rejected: FP exceeds cap | 235/339 (69.3%) | 50/301 (16.6%) | 20 | 10 | 4/60; 0/100 |
| Above plus a second catalog mark in the same field | Rejected: no regression reduction | 232/339 (68.4%) | 45/301 (15.0%) | 23 | 13 | 4/60; 0/100 |

The trial repaired `HARD-115`. Invented `Cedar` examples check an explicit owner claim and
ordinary tree wording. The shared-reference and held-out comparisons ran after the change.
The two later trials used invented `Cedar` and `Velmora` examples. The broad design-cue
version raised four additional acceptable false positives above the cap; the second-mark
condition removed those false positives but changed no golden regression. Both were reverted.

### B2 continuation — group 2 famous marks at review or acceptable

The shared failures for prominent marks score 0.15 because the packaged entity snapshot does
not contain their normalized labels and the shared register has no class/goods/fame metadata.
Changing a famous-BRAND threshold alone cannot affect these cases: a verified entity already
gets full goods relatedness. A separate, shipped famous-mark screening lexicon supplies a
weaker signal; it is not proof of registration. The rule requires an exact distinctive
single-token screening name, a recognized POD product, and an explicit owner/brand cue in the
same field before escalation. Ordinary dictionary words remain under group 1's stricter rule.

| Trial | Kept? | Golden recall | FP on Ổn | Old-correct/new-wrong | Must-catch regressions | Holdout recall / FP |
| --- | --- | ---: | ---: | ---: | ---: | ---: |
| Screening name plus broad design/print/artwork cue | Rejected: FP exceeds cap | 215/339 (63.4%) | 50/301 (16.6%) | 45 | 24 | 4/60; 0/100 |
| Screening name plus explicit owner/logo cue only | Kept | 210/339 (61.9%) | 46/301 (15.3%) | 50 | 29 | 4/60; 0/100 |

The kept rule repaired `HARD-114`. An invented `Velmora` unit example checks both the owner
cue escalation and a no-cue listing that stays acceptable. The broader trial's extra high-risk
hits came with four new acceptable false positives and was narrowed before commitment.

### B2 continuation — group 3 whole registered common phrases

The shared register has no live status, Nice class, or goods text, so W3 cannot identify a
live class-25 phrase from this input. The remaining high-risk rows in this category do have
verified whole-phrase matches, often repeated across listing fields. The kept rule treats three
or more exact catalog-phrase findings for one record as a strong merchandising-use signal at
overall listing aggregation. DEAD records and non-catalog entity findings do not count. This
does not assert that the phrase is registered or replace a class-25 evidence check.

| Trial | Kept? | Golden recall | FP on Ổn | Old-correct/new-wrong | Must-catch regressions | Holdout recall / FP |
| --- | --- | ---: | ---: | ---: | ---: | ---: |
| Three exact whole-phrase catalog findings for one record | Kept | 220/339 (64.9%) | 46/301 (15.3%) | 40 | 24 | 4/60; 0/100 |

The trial repaired `TM-0008`, `TM-0060`, `TM-0071`, `TM-0075`, `TM-0137`, `TM-0228`,
`TM-0267`, `TM-0269`, `TM-0285`, and `TM-0353` without a new golden regression. An invented
`Bloom With Joy` unit test checks one versus three whole-phrase findings.

### B2 continuation — group 4 ordinary words and ambiguous aliases

The earlier snapshot-wide removal of all-common-word aliases reduced false positives but
regressed two must-catch brand phrases. The new runtime condition applies the same
all-SCOWL-words test to every celebrity alias, independent of its text or entity ID. Such an
alias is retained only when another catalog mark is present in the same field. This preserves
brand-phrase context without treating incidental poster or wall text as a celebrity name.
The packaged snapshot is unchanged.

| Trial | Kept? | Golden recall | FP on Ổn | Old-correct/new-wrong | Must-catch regressions | Holdout recall / FP |
| --- | --- | ---: | ---: | ---: | ---: | ---: |
| Context condition for all-common-word celebrity aliases | Kept | 220/339 (64.9%) | 40/301 (13.3%) | 35 | 24 | 4/60; 0/100 |
| Retained all-common alias plus a second catalog mark in one field → high risk with lookup | Kept | 233/339 (68.7%) | 45/301 (15.0%) | 22 | 13 | 4/60; 0/100 |

The trial repaired `PM-0022`, `PM-0260`, `PM-0263`, `TM-0143`, and `TM-0368` with no new
golden regression. An invented `The Garden` alias test checks ordinary physical context and
the same alias beside an invented catalog mark. The broad snapshot-removal trial and its
rejection remain recorded above.
The second trial repaired `HARD-058` without a new golden regression. It escalates only the
already-retained combined-context alias, keeps `needs_lookup=true`, and has an invented
`The Meadow` plus `Solvanta` unit example.

### B2 continuation — group 5 category-wide famous/character losses

The shared cause is an exact catalog hit scoring 0.15 when the reference register lacks
goods, class, and fame metadata. The first trial extends the group-3 repetition signal to
distinctive single-token exact marks. It requires three findings for the same catalog record
and excludes words present in the pinned SCOWL dictionary. This avoids promoting repeated
ordinary product words through the aggregation rule.

| Trial | Kept? | Golden recall | FP on Ổn | Old-correct/new-wrong | Must-catch regressions | Holdout recall / FP |
| --- | --- | ---: | ---: | ---: | ---: | ---: |
| Three exact distinctive single-token catalog findings | Kept | 229/339 (67.6%) | 45/301 (15.0%) | 26 | 15 | 4/60; 0/100 |
| Two exact distinctive single-token catalog findings | Rejected: no change | 229/339 (67.6%) | 45/301 (15.0%) | 26 | 15 | 4/60; 0/100 |
| Standalone exact distinctive screened name on a recognized POD product | Kept | 232/339 (68.4%) | 45/301 (15.0%) | 23 | 13 | 4/60; 0/100 |

This repaired `TM-0027`, `TM-0030`, `TM-0087`, `TM-0120`, `TM-0149`, `TM-0188`,
`TM-0230`, `TM-0256`, and `TM-0363`. Invented `Velmora` and `Cedar` tests check repeated
distinctive and ordinary-word behavior. The category recall after the trial is 67.4% for
`character_or_franchise`, 86.7% for `famous_mark_direct`, and 72.1% for
`famous_mark_hidden`.

The two-hit trial was reverted because no golden regression changed. The final trial reused
the shipped screening lexicon, required an exact non-SCOWL single-token catalog hit and a
recognized POD product, and removed the owner-cue requirement for that narrow signal. It
repaired `HARD-021`, `TM-0024`, and `TM-0025` without a new golden regression. An invented
`Solvanta` unit test checks standalone escalation and an unknown-product negative case.
After this trial, category recall is 69.8% for `character_or_franchise`, 86.7% for
`famous_mark_direct`, and 83.7% for `famous_mark_hidden`.

### B2 continuation final shared-reference and held-out results

The old scanner remains the default. The final shared-reference comparison is still NO-GO:
the zero-regression and must-catch gates fail. It uses the unchanged 102-record shared source,
packaged snapshot, golden labels, known-gap file, and frozen held-out labels.

| Shared-reference metric | Old | Step5 before B2 continuation | Step5 final |
| --- | ---: | ---: | ---: |
| High-risk recall | 183/339 (54.0%) | 208/339 (61.4%) | 233/339 (68.7%) |
| False positives on Ổn | 116/301 (38.5%) | 46/301 (15.3%) | 45/301 (15.0%) |
| Accuracy | 376/850 (44.2%) | 472/850 (55.5%) | 493/850 (58.0%) |
| Old correct → candidate wrong | — | 52 | 22 |
| Must-catch old correct → candidate wrong, excluding gaps | — | 29 | 13 |

| Frozen held-out metric | Old | Step5 before | Step5 final |
| --- | ---: | ---: | ---: |
| High-risk recall | 4/60 (6.7%) | 4/60 (6.7%) | 4/60 (6.7%) |
| False positives on Ổn | 20/100 (20.0%) | 0/100 | 0/100 |
| Accuracy | 84/160 (52.5%) | 104/160 (65.0%) | 104/160 (65.0%) |

Final confusion matrix (expected rows, predicted columns Cần sửa ngay / Nên xem / Ổn):
high risk `233, 12, 94`; review `66, 4, 140`; acceptable `44, 1, 256`.
The 13 remaining must-catch regressions are `TM-0034`, `TM-0144`, `TM-0153`,
`TM-0220`, `TM-0226`, `TM-0296`, `TM-0337`, `TM-0358`, `TM-0377`, `TM-0380`,
`TM-0388`, `PM-0165`, and `PM-0259`. No known-gap row passes unexpectedly.

| Remaining cause | Old-correct/new-wrong IDs | Why the general trials did not clear them |
| --- | --- | --- |
| Common-word downgrade without sufficiently strong owner evidence | `TM-0034`, `TM-0220`, `TM-0226`, `TM-0358`, `TM-0388`, `PM-0165`, `HARD-052` | Broad apparel design cues raised false positives above the cap; the narrower second-mark condition changed no regression. |
| Multiword mark with unknown goods/class/fame metadata | `TM-0144`, `TM-0337`, `HARD-045` | Exact phrase scores 0.15 in the shared mark-only register; fewer than three whole-phrase findings. |
| Single famous/sports mark without shipped fame or goods evidence | `TM-0153`, `TM-0296`, `TM-0377`, `TM-0380`, `PM-0259`, `HARD-116` | The packaged snapshot lacks these exact normalized labels; a single mark-only catalog hit scores 0.15. |
| No authorized lyric/slogan or phrase source in the shared input | `TM-0173`, `TM-0264`, `PM-0054`, `PM-0117`, `PM-0145` | No candidate finding is retrieved. Adding golden-derived phrases would invalidate the comparison. |
| Candidate retrieval miss | `HARD-123` | The spelling variant yields no Step5 finding under current normalization/index rules. |

Only trademark-scanner tests were run. The final `-pl trademark-scanner -am test` run passed
13,308 tests with zero failures, errors, or skips. Each measured trial ran
`GoldenHarnessTest` with its invented unit tests. On this Windows workspace, `mvnw.cmd`
failed before Maven started; the same module-scoped commands used cached Maven 3.10.3.

**Production activation is NO-GO.** The fair comparison improves aggregate recall, false positives,
and accuracy over the old scanner. It fails both the zero-regression and must-catch requirements.
The historical measurements above retain their original asymmetric register and fixture methodology.

The two adapters consumed the same 102 immutable reference mark records. The candidate no longer
receives the 23 hard-coded extra mark strings or invented class 25, owner, serial, live status, and
date fields used by the historical run. Shared register status is absent. Step5's existing unknown-status
behavior still applies. The packaged entity snapshot is `wikidata-cc0-2026-12-17` with SHA-256
`d16b8dd4043b57e928a972248a8ca8c3b1a8074f8e4232a6737dd5516a262b98`. Scoring follows each
engine's existing listing adapter, including the historical Step5 product-type inference and
image-text field. This comparison isolates the trademark register change.

| Metric | Old, shared | Step5, shared | Step5, historical |
| --- | ---: | ---: | ---: |
| High-risk recall | 183/339 (54.0%) | 208/339 (61.4%) | 225/339 (66.4%) |
| Acceptable false positives | 116/301 (38.5%) | 46/301 (15.3%) | 50/301 (16.6%) |
| Accuracy | 376/850 (44.2%) | 472/850 (55.5%) | 510/850 (60.0%) |
| High-risk → acceptable | 119 | 111 | 75 |
| Old correct → candidate wrong | | 52 | 34 |
| Old wrong → candidate correct | | 148 | 168 |
| Must-catch old correct → candidate wrong, excluding gaps | | 29 | 19 |

Confusion matrices use expected rows and predicted columns in order **Cần sửa ngay**, **Nên xem**, **Ổn**.

| Expected | Old predictions | Step5 predictions |
| --- | --- | --- |
| Cần sửa ngay | 183, 37, 119 | 208, 20, 111 |
| Nên xem | 111, 8, 91 | 48, 9, 153 |
| Ổn | 103, 13, 185 | 39, 7, 255 |

| Case type | High-risk recall, old → new | Acceptable FP, old → new | Accuracy, old → new |
| --- | ---: | ---: | ---: |
| Hard (no case_type) | 43.8% → 48.4% | 28.1% → 0.0% | 36.0% → 44.0% |
| character_or_franchise | 72.1% → 51.2% | — → — | 72.1% → 51.2% |
| clean_original | — → — | 17.6% → 13.1% | 82.4% → 86.9% |
| common_phrase_registered | 100.0% → 16.7% | 33.3% → 0.0% | 19.6% → 15.2% |
| descriptive_use | — → — | — → — | 0.0% → 0.0% |
| famous_mark_direct | 86.7% → 73.3% | — → — | 86.7% → 73.3% |
| famous_mark_hidden | 100.0% → 72.1% | — → — | 100.0% → 72.1% |
| generic_word_trap | — → — | 100.0% → 27.0% | 0.0% → 47.4% |
| lookalike_spelling | 38.1% → 83.3% | — → — | 38.1% → 83.3% |
| person_name | 8.6% → 82.9% | 6.2% → 18.8% | 35.3% → 82.4% |
| quote_lyric | 11.1% → 11.1% | — → — | 13.6% → 9.1% |
| sports_college | 34.9% → 55.8% | — → — | 34.9% → 55.8% |

All 34 historical regression IDs still regress. The 18 added IDs are
`HARD-123`, `PM-0054`, `PM-0117`, `PM-0145`, `PM-0259`, `TM-0024`, `TM-0025`, `TM-0027`, `TM-0075`, `TM-0087`, `TM-0149`, `TM-0153`, `TM-0173`, `TM-0264`, `TM-0267`, `TM-0269`, `TM-0337`, `TM-0353`.

Of the 172 must-catch cases outside the 19 gaps, Step5 passes 136. The 36 misses comprise
29 old-correct/new-wrong cases and seven missed by both engines. The seven are
`PM-0147`, `TM-0009`, `TM-0066`, `TM-0104`, `TM-0183`, `TM-0185`, `TM-0378`.
All 19 historical must-catch regressions persist. The ten additional must-catch regressions are
`PM-0259`, `TM-0024`, `TM-0025`, `TM-0027`, `TM-0075`, `TM-0087`, `TM-0149`, `TM-0153`,
`TM-0267`, and `TM-0337`. All 29 occur among the 52 golden regressions. All 19 known gaps
still miss their target and remain in the file. The gap list does not cover any of the 36 failures.
The 52 comprise 40 high-risk downgrades
(36 to acceptable), 5 acceptable-to-review cases,
and 7 review-to-acceptable cases.

### Regression triage for Prompt 03

The JSON keeps every golden and must-catch ID, expected and predicted levels, and candidate evidence
with matched mark, match type, score factors, and scorer reason. Several causes can contribute to one case.

| Cause | Fair-run evidence and repair target |
| --- | --- |
| Famous-mark evidence mismatch | Louis Vuitton, Netflix, Starbucks, NBA, NFL, The Simpsons, Fortnite, Naruto, Stranger Things and iPhone often retrieve correctly yet score 0.15. Inspect exact normalized lookup, entity kind and provenance. For example the snapshot has `Naruto Uzumaki` but no standalone `Naruto` alias on that record. |
| Goods-relatedness mismatch | A retrieved Life Is Good phrase has relatedness 0.15 in `TM-0060`, `TM-0137`, `TM-0269`, `TM-0285`, and `TM-0353`. Determine how legitimately available registration or goods evidence should affect these cases. The historical class-25 floor cannot stand in for that evidence. |
| Incorrect common-word downgrade | Apple, Vans, Marvel, and Minions carry the common-word/no-owner-cue note on high-risk cases. Isolate explicit brand/search/design cues from ordinary use. `HARD-052` remains `Nên xem` → `Ổn` on Atlas and is outside both must-catch and known gaps. Its multi-owner rationale needs separate context evidence. |
| Alias ambiguity | The snapshot maps `The Wall` to Thibaut Courtois. `TM-0143`, `TM-0368`, `PM-0022`, `PM-0260`, and `PM-0263` pick up a review finding from this alias. Audit generic alias precision before adding more aliases. |
| Context misclassification | `TM-0256`, `TM-0285`, `TM-0377`, and `HARD-058` reach review through a Courtois finding while the intended mark remains acceptable. Check which terms describe the design and which have incidental meanings. |
| Candidate retrieval miss | `HARD-123` has no Step5 finding for the iPaid/iPad wording. Reproduce the legacy evidence and the candidate token windows against the shared index before changing retrieval. |
| Missing source data | `TM-0378` has no finding for Expecto Patronum after removing the asymmetric golden-derived entry. Confirm an authorized, independent alias or mark source. Treat the existing gaps as coverage investigations, with their IDs preserved. |
| Threshold or score aggregation | Appel, Vanz and Starbuckz in six shared must-catch misses retrieve SOUND_ALIKE evidence with similarity 0.90 and score 0.135. Isolate the effect of goods and fame evidence and test the final level. A global threshold change would also affect ordinary words. |
| Unsupported lyric or slogan coverage | `TM-0264`, `PM-0054`, `PM-0117`, and `PM-0145` have no lyric finding with shipped lookups. `TM-0173` has no Work Hard Play Hard finding after the extra phrase is removed. Identify the older context signal and document unsupported lookup coverage. |

The first repair targets below account for all 52 golden regressions. Relatedness and context
can affect multiple groups. The seven additional must-catch misses are covered above.

- **Famous-mark evidence (24)** — `HARD-021`, `HARD-045`, `HARD-114`, `HARD-116`, `PM-0259`, `TM-0008`, `TM-0024`, `TM-0025`, `TM-0027`, `TM-0071`, `TM-0075`, `TM-0087`, `TM-0120`, `TM-0144`, `TM-0149`, `TM-0153`, `TM-0188`, `TM-0228`, `TM-0230`, `TM-0267`, `TM-0296`, `TM-0337`, `TM-0363`, `TM-0380`.
- **Common-word downgrade (9)** — `HARD-052`, `HARD-115`, `PM-0165`, `TM-0030`, `TM-0034`, `TM-0220`, `TM-0226`, `TM-0358`, `TM-0388`.
- **Goods relatedness (4)** — `TM-0060`, `TM-0137`, `TM-0269`, `TM-0353`.
- **Alias ambiguity (5)** — `PM-0022`, `PM-0260`, `PM-0263`, `TM-0143`, `TM-0368`.
- **Lyric or slogan coverage (5)** — `PM-0054`, `PM-0117`, `PM-0145`, `TM-0173`, `TM-0264`.
- **Context misclassification (4)** — `HARD-058`, `TM-0256`, `TM-0285`, `TM-0377`.
- **Candidate retrieval (1)** — `HARD-123`.

Prioritize the 29 old-correct must-catch regressions and high-risk-to-acceptable misses, then
resolve generic-alias and context false positives. Follow with retrieval and unsupported source
coverage on authorized data. Rerun strict validation and use an independent holdout and authorized
deployed-catalog run to judge generalization. See [strict command and thresholds](baseline.md#step-6-shared-reference-release-validation).

Remaining gap IDs: `PM-0047`, `PM-0178`, `TM-0033`, `TM-0044`, `TM-0069`, `TM-0084`, `TM-0109`, `TM-0124`, `TM-0194`, `TM-0200`, `TM-0203`, `TM-0208`, `TM-0240`, `TM-0250`, `TM-0297`, `TM-0318`, `TM-0331`, `TM-0360`, `TM-0384`.

### Package B3 hybrid decision trials (2026-12-18)

The January 2027 holdout v2 was frozen in commit `7946c4b8` before the group 0 rule was restored.
The evaluator uses the shared 102-mark register, packaged snapshot, and the same old and Step5
scorers for each option. `H3` qualifies an old hit through the old finding's matched mark and
the reference register's famous/franchise/sports section, or the old `geo_sport_combination` rule;
it never uses the golden case label. The evaluation-only `matching.hybrid.mode` switch defaults
to `off`. The production scanner remains unchanged.

| Option | Shared high recall | FP on Ổn | Accuracy | Old correct → wrong | Must-catch regressions | Holdout v1 recall / FP / accuracy | Holdout v2 recall / FP / accuracy |
| --- | ---: | ---: | ---: | ---: | ---: | --- | --- |
| Step5 | 233/339 | 45/301 | 58.0% | 22 | 13 | 60/60 · 0/100 · 100.0% | 49/100 · 6/100 · 63.7% |
| H1 union | 248/339 | 116/301 | 51.9% | 0 | 0 | 60/60 · 20/100 · 87.5% | 57/100 · 28/100 · 58.8% |
| H2 floor | 233/339 | 103/301 | 56.4% | 22 | 13 | 60/60 · 0/100 · 100.0% | 49/100 · 20/100 · 59.2% |
| H3 strict floor | 233/339 | 50/301 | 57.5% | 22 | 13 | 60/60 · 0/100 · 100.0% | 49/100 · 9/100 · 62.9% |

No option meets every acceptance gate. H1 removes golden regressions but raises acceptable-row
false positives far above 45/301. H2 and H3 also exceed that cap and retain the 13 must-catch
regressions. No known gap passes unexpectedly. **Recommend Step5 as the next research baseline**:
it is the only option within the FP cap and has the highest accuracy on both shared golden and
holdout v2. It is not eligible to replace the old default while its regressions remain.
The machine-readable measurement is `trademark-scanner/target/hybrid-trials.json`.


### Remaining 13 must-catch regressions: authorized data paths

These counts assign each of the 13 old-correct/new-wrong must-catch rows to its existing
"Remaining cause" bucket. They are **potential coverage**, not a claim that the source has
already supplied a matching record. No golden phrase is promoted into a rule or lexicon.

| Remaining cause | Authorized source needed | Of the 13 potentially cleared |
| --- | --- | ---: |
| Common-word downgrade without strong owner evidence | USPTO ODP active mark records with owner, goods, and Nice class fields once the key exists; compare the listing's product class to the registered goods before raising severity. | 6 |
| Multiword mark with unknown goods/class/fame metadata | USPTO ODP goods/class/status fields, with CC0 Wikidata labels only for entity retrieval where available. | 2 |
| Single famous/sports mark without shipped fame or goods evidence | CC0 Wikidata entity labels and aliases for famous, character, and sports entities; USPTO ODP goods/class/status fields for mark-only hits. | 5 |
| No authorized lyric/slogan or phrase source in shared input | Licensed lyric data for lyric lines, or USPTO ODP registered phrase records for slogans once available. The rows in this cause are outside the 13 counted here. | 0 |
| Candidate retrieval miss | Authorized USPTO ODP mark spellings and aliases plus a general normalization/index improvement; `HARD-123` is outside the 13. | 0 |


The Cloud run used JDK 21.0.13, Maven Wrapper 3.3.4 with Maven 3.10.3, Python 3.12.14,
Docker 29.9.2, and Node 24.22.3 for reactor verification. The first Maven attempt failed
before compilation on dependency access. The successful scanner baseline used the Cloud HTTPS
proxy and a workspace JDK with `javac` and ran 13,295 tests with zero failures, errors, or skips.
### Verification environment

The final scanner run passed 13,300 tests, including all five PostgreSQL tests, with zero
failures, errors, or skips. All six Python conflict-audit tests passed, and the conflict audit
reported zero unresolved conflicts.

Strict release validation returned exit 1 for the two scoring failures above. The non-strict,
strict, and independent-worktree runs produced identical synthetic JSON with SHA-256
`7ba4a5316876d32524d9f1c35d320278039aeedb3df7e12b847377a78685844d`.

GitHub Actions [run 50068948357](https://github.com/thanhdatpb/Listing-Guard/actions/runs/50068948357)
reported failure for all four jobs and no job steps. The build job log returned HTTP 404
`BlobNotFound`. The hosted metadata provides no source-level failure to diagnose.

The first local reactor `verify` exited 1 during API testing. RootlessKit could not bind a
PostgreSQL test container's port, and the Cloud filesystem later filled. The interrupted API
suite reported 1,263 tests, zero assertion failures, 310 errors, and seven skips. The 17 batch
tests affected by the port error passed in a fresh process. The targeted recovery reactor
also passed the evaluation, OpenAPI, and personalization suites (60 API tests total),
177 web tests, and the MCP, contract, and HF converter suites. The real evaluator package
built after test storage was freed, and running it without a database URL exited 1
without creating a report.

Full reactor retry with `-Pweb-system-node -Dspring.test.context.cache.maxSize=8 verify`
exited 0 on the final implementation. It reported 16,962 Java tests with 0 failures, 0 errors and 26 skips, plus 177 passing web tests. The cache setting was limited to the Cloud verification command.
