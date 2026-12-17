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
