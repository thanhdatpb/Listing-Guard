# AI-RISK02 · Nghiên cứu shadow: tín hiệu bổ sung cho HIGH bị bỏ sót

Đo xem tín hiệu nào đặt được câu hỏi đúng cho người duyệt trên những listing có nhãn "Cần sửa ngay" mà lượt quét
tất định không xếp "Cần sửa ngay". Đây là nghiên cứu cô lập: không đổi mức rủi ro, ruleset mặc định, API hay đường
chạy sản phẩm. Số đo lấy từ bộ public, tổng hợp và không phải độ chính xác production.

## Cách đo

- Baseline là của [TM-QA02](combined-quality-v2.md): ruleset `trademark-risk-2026-12n` và register tham chiếu 102 mark.
  12n là `11b` (ruleset mặc định, khi tắt noise reduction) cộng cửa sổ exact dài; nó không có rule `famous_name`. Test
  khẳng định lại 184/339 HIGH tìm thấy và 118 HIGH xuống "Ổn".
- Đo thêm trên `trademark-risk-2026-12m`, ruleset server phục vụ khi bật `noise-reduction` (tắt theo mặc định), cùng
  register 102 mark. Danh sách từ thông dụng của server không nằm trong repo, nên test dùng danh sách SCOWL đã commit
  thay; loại sản phẩm lấy từ title.
- Ba nhóm dữ liệu: golden 850 (pod-400, pod-300 precision, pod-hard-150), must-catch 191, held-out 400. 191 dòng
  must-catch là bản sao dòng golden (xem [dataset audit](dataset-audit.md)), nên được báo riêng và không cộng vào cỡ
  mẫu: chỉ có 1.250 dòng khác nhau. Nhãn held-out không ghi mark nên chỉ có số tổng.
- Register thứ hai (279 mark) gồm register tham chiếu và các mark mà nhãn của những dòng "Cần sửa ngay" trong bộ mở
  ghi. Nó dùng chính nhãn, nên chỉ là cận trên trong mẫu cho việc đủ độ phủ, không phải dự báo.
- Candidate là một mark của register mà lượt quét không báo cho listing đó. Candidate là câu hỏi, không phải finding và
  không có mức.

| Tín hiệu | Tìm gì |
| --- | --- |
| `SPACING` | Mark viết tách hoặc chèn dấu (`N I K E`) |
| `DIGIT_LETTER` | Số thay chữ trong từ có chữ (`Nik3`) |
| `WORD_ORDER` | Mark nhiều từ bị đảo thứ tự |
| `PHONETIC` | Từ đọc gần giống mark một từ |
| `ONE_EDIT` | Từ lệch đúng một phép sửa so với mark từ 5 ký tự, bỏ từ thông dụng |

Mỗi tín hiệu chỉ tìm trong các mark của register; không fuzzy không giới hạn, không embedding toàn catalog, không vòng
lặp do model dẫn. `SPACING` và `DIGIT_LETTER` đọc cửa sổ tối đa bốn từ, riêng chuỗi chữ cái rời (`A D I D A S`) được
dài đến bằng mark dài nhất; `PHONETIC` và `ONE_EDIT` so từng từ; `WORD_ORDER` dùng cửa sổ bằng số từ của mark. Chữ in
trên thiết kế đã được sản phẩm quét riêng, nên được đo riêng và không tính là tín hiệu mới. Chữ in trong bộ nhãn là
chữ gõ sẵn, không qua OCR.

## C1 · Vì sao HIGH bị bỏ sót (baseline 12n)

Mỗi dòng nhận nhóm đầu tiên khớp.

| Nhóm | Golden, 102 mark | Golden, 279 mark | Must-catch, 102 | Must-catch, 279 |
| --- | ---: | ---: | ---: | ---: |
| Đã báo đúng mark nhưng ở mức thấp hơn (đều là cách viết sai) | 21 | 21 | 18 | 18 |
| Register không có mark (thiếu bằng chứng catalog) | 124 | 0 | 29 | 0 |
| Mark chỉ nằm trong chữ in | 1 | 4 | 0 | 0 |
| Viết đúng mark mà không được báo | 0 | 15 | 0 | 0 |
| Chuẩn hóa: viết tách, số thay chữ | 5 | 5 | 4 | 4 |
| Gần giống khi đọc | 4 | 4 | 4 | 4 |
| Đảo thứ tự từ | 0 | 0 | 0 | 0 |
| **Tổng HIGH bỏ sót** | **155** | **49** | **55** | **26** |

- 124 dòng thiếu mark: tên người và di sản người nổi tiếng 47, đội và trường thể thao 34, câu hát 16, nhãn nổi tiếng
  và từ nhiều chủ 15, nhân vật và loạt tác phẩm 12.
- Độ tin của nhãn trong 124 dòng đó: cao 52, vừa 61, thấp 11.
  [Tài liệu của bộ sinh dữ liệu](../../../trademark-scanner/src/test/resources/eval/synthetic/README.md) nói mức vừa và
  thấp không phải ground truth, và mức cao cũng chỉ là ý kiến của bộ sinh.
- Register tham chiếu chỉ lấy tên brand, không có người thật hay câu hát. Vì vậy 63 dòng (47 người, 16 câu hát) thiếu
  mark do cách dựng register, chưa nói gì về độ phủ của catalog thật. 52 trong 63 dòng này chỉ có độ tin vừa (36/47
  dòng người, 16/16 câu hát).
- Thêm mark tìm lại 106 trong 124 dòng đó. 18 dòng còn lại cần nhiều hơn độ phủ: 15 câu hát dài hơn
  `max_exact_tokens: 4` của 12n nên phép so catalog không đọc tới, và 3 dòng mark chỉ nằm trong chữ in.
- Con số 184 "đã tìm thấy" của 12n có 16 dòng chỉ HIGH nhờ mark `Shell` khớp với từ "shell" trong mô tả ốp điện thoại
  (must-catch: 8 trên 136), không phải mark của nhãn. Đây là HIGH sai do từ thông dụng; tỉ lệ tìm đúng mark của nhãn
  thấp hơn 184/339.
- Không đo được lỗi OCR vì chữ in trong nhãn là chữ gõ sẵn. Ngữ cảnh sản phẩm không phải nguyên nhân của HIGH bị bỏ
  sót ở đây; nó hiện ra ở false positive (TMQA-P1-03 trong [backlog](optimization-backlog.md)).
- Held-out: trong 130 HIGH bỏ sót, 33 dòng chỉ có cụm từ trong chữ in trên thiết kế (lượt quét chữ in xếp "Cần sửa
  ngay" 12 dòng), 97 dòng có trong văn bản listing. Thêm mark từ nhãn bộ mở chỉ nâng số HIGH tìm thấy từ 30 lên 35
  trên 160.

## Cùng các dòng đó dưới 12m

| HIGH 12n bỏ sót (golden, 102 mark) | Số dòng | Trong đó 12m xếp "Cần sửa ngay" |
| --- | ---: | ---: |
| Đã báo đúng mark ở mức thấp hơn | 21 | 21 |
| Register không có mark | 124 | 85 |
| Mark chỉ nằm trong chữ in | 1 | 0 |
| Viết tách, số thay chữ | 5 | 5 |
| Gần giống khi đọc | 4 | 4 |
| **Tổng** | **155** | **115** |

| Đo trên 102 mark | 12n | 12m |
| --- | ---: | ---: |
| Golden: HIGH tìm thấy, trên 339 | 184 | 270 |
| Must-catch: HIGH tìm thấy, trên 191 | 136 | 176 |
| Held-out: HIGH tìm thấy, trên 160 | 30 | 100 |
| Golden: dòng "Ổn" bị xếp "Cần sửa ngay", trên 301 | 103 | 7 |
| Held-out: dòng "Ổn" bị xếp "Cần sửa ngay", trên 200 | 18 | 3 |

- 12m không trội hoàn toàn: 29 dòng golden mà 12n xếp "Cần sửa ngay" thì 12m không, trong đó 15 dòng 12n báo đúng mark
  của nhãn. Nguyên nhân chưa phân tích; một phần có thể do danh sách SCOWL thay cho danh sách của server.
- Không dòng nào dưới 12m là HIGH nhờ `Shell`.
- 12m còn bỏ sót 69 HIGH golden: 46 register không có mark (câu hát 17, đội và trường thể thao 13, nhãn nổi tiếng và từ
  nhiều chủ 12, tên người 4), 22 báo ở mức thấp hơn, 1 mark chỉ nằm trong chữ in.
- Held-out: 12m bỏ sót 60 HIGH, gồm 33 dòng chỉ có cụm từ trong chữ in (lượt quét chữ in xếp "Cần sửa ngay" 28) và 27
  dòng có trong văn bản.
- 12m dùng các danh sách tên của chính scanner, và held-out 2027-01 được sinh từ `famous-entities.v2`. Vì vậy số 12m trên
  bộ này không phải đối chứng mù.

## C2 · Tín hiệu trên golden, register 102 mark, baseline 12n

"Đúng" nghĩa là candidate trùng mark mà nhãn của dòng đó ghi. Đây là thước đo thay thế: một listing có thể còn mark
khác mà nhãn không ghi.

| Tín hiệu | Candidate | Đúng | HIGH bỏ sót có câu hỏi | HIGH bỏ sót được hỏi đúng | Dòng "Ổn" bị hỏi (trên 301) |
| --- | ---: | ---: | ---: | ---: | ---: |
| `SPACING` | 4 | 4 | 3 | 3 | 0 |
| `DIGIT_LETTER` | 2 | 2 | 2 | 2 | 0 |
| `PHONETIC` | 9 | 6 | 7 | 6 | 0 |
| `ONE_EDIT` | 3 | 0 | 3 | 0 | 0 |
| `WORD_ORDER` | 0 | 0 | 0 | 0 | 0 |
| Gộp năm tín hiệu | 16 | 10 | 13 | 9 | 0 |
| Chữ in (đường quét đã có) | 8 | 3 | 0 | 0 | 0 |

- 9 dòng tìm lại chỉ gồm hai mark: Nike 8 dòng, Vans 1 dòng (các cách viết `N I K E`, `N.I.K.E`, `Nik3`, `Nkie`,
  `Vanz`). Golden có 37 cách viết né khác nhau, nên số này không cho biết tín hiệu làm được gì với mark khác.
- Gợi sai: `PHONETIC` hỏi "coach" cho "Cocca-Cola" và "puma" cho "Bama Football"; `ONE_EDIT` hỏi "levis" cho
  "Elvis Presley".
- Không tín hiệu nào đặt được câu hỏi đúng cho dòng "Nên xem" đang xuống "Ổn" (91 dòng). Đường quét chữ in gọi đúng
  mark cho 2 dòng trong đó.
- Must-catch (bản sao golden): 11 candidate, 9 đúng; 9 dòng HIGH bỏ sót có câu hỏi, 8 đúng.
- Held-out: 6 candidate, rơi vào 5 trên 130 dòng HIGH bỏ sót và 0 trên 200 dòng "Ổn"; không chấm đúng sai được.
  Chữ in cho 28 candidate, 15 dòng HIGH bỏ sót và 9 dòng "Ổn" bị hỏi.
- Register 279 mark: gộp 16 candidate, 10 đúng; trên 49 dòng HIGH bỏ sót, 10 dòng có câu hỏi và 9 được hỏi đúng;
  không dòng "Ổn" nào bị hỏi.
- **Dưới 12m, năm tín hiệu không tìm lại dòng nào**: trên golden 6 candidate, không candidate nào trùng mark của nhãn,
  1 dòng HIGH bỏ sót có câu hỏi; held-out 3 candidate, 2 dòng HIGH bỏ sót có câu hỏi. Cả 9 dòng tìm lại được dưới 12n
  đều đã "Cần sửa ngay" dưới 12m. Đường quét chữ in của 12m gọi đúng mark cho 4 HIGH và 6 "Nên xem" bị bỏ sót.

## C3 · So sánh A/B/C/D

| Phương án | HIGH bỏ sót được gợi đúng mark | Câu hỏi thêm cho người duyệt (golden 850) | Gợi sai | Claim không có bằng chứng |
| --- | --- | --- | --- | --- |
| A. Baseline tất định | 0 | 0 | 0 | 0 |
| B. Thêm năm tín hiệu, 12n | 9 trên 155 | 16 | 6 trên 16 | 0, candidate chỉ là tên mark |
| B. Thêm năm tín hiệu, 12m | 0 trên 69 | 6 | 6 trên 6 | 0, candidate chỉ là tên mark |
| C. Giải thích theo ngữ cảnh (AI-CTX) | không chạy | không chạy | không chạy | không đo |
| D. Thêm kho tri thức (AI-KB) | không chạy | không chạy | không chạy | không đo |

- C và D không chạy. Theo thiết kế, C chỉ đọc finding đã có và D đưa ra điều khoản chứ không đưa mark, nên cả hai
  không tạo candidate mới từ văn bản listing. Đó là suy luận từ thiết kế, không phải số đo; tải người duyệt, thời gian
  và bộ nhớ của chúng chưa đo.
- HIGH cũ được giữ theo cấu trúc: tín hiệu không sửa finding nào. Nghiên cứu này không chạy lại phép đếm giữ HIGH của
  TM-QA02. Một câu hỏi không được tính là finding tìm lại được.
- Bằng chứng đăng ký của candidate: 0%. Register nghiên cứu chỉ có tên mark, không có serial, tình trạng hay nhóm Nice;
  bước tra catalog đã xác minh cho candidate chưa làm.
- Chưa làm: model đề xuất giả thuyết để server xác minh. Chưa có model được phép gọi nên không đo được.

## Chi phí

Phần thêm của năm tín hiệu cho mỗi listing trên 12n, đo trên máy phát triển Windows, một JVM, sau một lượt làm ấm, một
lần chạy khi máy không chạy build. Listing held-out ngắn hơn (trung vị 105 ký tự so với 529 của golden).

| Register, bộ | Thời gian p50 | p95 | Cấp phát p50 | p95 |
| --- | ---: | ---: | ---: | ---: |
| 102 mark, golden | 1,8 ms | 3,0 ms | 1,8 MB | 3,3 MB |
| 102 mark, must-catch | 2,0 ms | 2,9 ms | 2,1 MB | 3,1 MB |
| 102 mark, held-out | 0,4 ms | 0,7 ms | 0,3 MB | 0,7 MB |
| 279 mark, golden | 3,2 ms | 4,7 ms | 3,8 MB | 5,6 MB |
| 279 mark, must-catch | 3,3 ms | 4,0 ms | 4,1 MB | 5,2 MB |
| 279 mark, held-out | 0,6 ms | 0,9 ms | 0,8 MB | 1,2 MB |

"Cấp phát" là tổng byte được tạo ra khi chạy tín hiệu cho một listing (việc của bộ gom rác), không phải bộ nhớ giữ lại;
peak RSS chưa đo. `PHONETIC`, `ONE_EDIT` và `WORD_ORDER` duyệt mọi mark cho mỗi listing, nên chi phí tăng theo register
và không dùng được trên catalog hàng trăm nghìn mark nếu không có chỉ mục. `SPACING` và `DIGIT_LETTER` tra theo khóa.
Thời gian quét của catalog trong bộ nhớ dùng trong test không đại diện nên không báo.

## Kết luận

- **NO-GO** cho việc bật bất kỳ tín hiệu nào. Không có thay đổi trong sản phẩm.
- Trên ruleset có `famous_name` (12m), năm tín hiệu không thêm được gì ở bộ đã đo. Không nên đưa chúng vào sản phẩm
  trước khi có số đo trên dữ liệu mù cho thấy khác.
- Cả hai ruleset bỏ sót chủ yếu vì không có mark (12n: 124 trên 155; 12m: 46 trên 69). Lấy mark từ nhãn gần như không
  giúp held-out, nên độ phủ phải đến từ nguồn đã xác minh (TMQA-P0-01, catalog của PR 02B).
- Trước khi quyết định bật noise reduction: đo lại 12m với danh sách từ thông dụng của server và xem 15 dòng golden mà
  12m bỏ nhưng 12n báo đúng mark.
- `Shell` khớp "shell" của ốp điện thoại là HIGH sai của 12n; cần biết điều đó khi dùng 184/339 làm thước đo.

## Giới hạn

- Tín hiệu được viết khi các bộ mở đã được biết, nên số trên bộ mở không phải đối chứng mù. Held-out chỉ xem số tổng.
- Cấu hình đo là cấu hình offline của TM-QA02: không có danh sách phía server, catalog thật hay OCR.
- 5 dòng của bộ hard chỉ ghi cách viết sai; mark của chúng (Adidas, Gucci, Supreme, Starbucks, Barbie) được đọc từ
  chính cách viết đó.
- Dòng đầu của register tham chiếu ghi là không có nhân vật, nhưng tệp có một số nhân vật.

## Chạy lại

```bash
./mvnw -B -pl trademark-scanner -am test -Dtm.risk02=true -Dtest=MissedRiskShadowResearchTest -Dsurefire.failIfNoSpecifiedTests=false
```

Mất vài phút và ghi `trademark-scanner/target/missed-risk-shadow.json`, gồm cả danh sách dòng mở có candidate. Build
thường bỏ qua test này.
