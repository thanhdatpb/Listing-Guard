# ADR-088 · Ít báo nhầm trademark, có số đo (FP-1)

**Trạng thái** Chấp nhận · 07/12/2026 · migration V85

## Bối cảnh và mục tiêu

Seller chỉ giữ thói quen dùng khi cảnh báo đáng tin. FP-1 giảm báo nhầm mà không bỏ lọt rủi ro thật, và chứng minh bằng số:
bộ đánh giá tổng hợp có nhãn (`eval/listing/trademark/fp1.tsv`, nhãn hư cấu), một luật hạ mức còn treo từ ADR-082, ngữ cảnh an
toàn cho mục watchlist, và đếm báo nhầm để tab "Cần chỉnh" của UX-3 biết sửa cái gì. Không làm giao diện, không tự tắt rule.

## 1. Bộ đánh giá có nhãn

`eval/listing/trademark/fp1.tsv`, 28 ca, chỉ dữ liệu tổng hợp (nhãn hư cấu `zorvex`, `harborline`, `blue harbor`):

- **Rủi ro thật (13 ca):** hoa/thường, số nhiều, sở hữu cách, cách chữ, leetspeak, homoglyph, dính trong hashtag, cụm nhiều từ,
  watchlist, trường brand, và một ca watchlist có ngữ cảnh an toàn nhưng khớp nằm ngoài cụm (phải giữ HIGH).
- **Vô hại (15 ca):** từ chung trùng loại hàng, từ chung ngoài Nice Class, từ ngắn nằm trong từ khác, hai chốt chặn (watchlist,
  trường brand), và ba ca ngữ cảnh an toàn (khớp trong cụm theo cả hai kiểu khớp, khớp ngoài cụm).

`Fp1MeasureTest` chạy bộ này trên ruleset trước (`trademark-risk-2026-12b`, watchlist như main biết: chưa có ngữ cảnh an toàn)
và sau (`trademark-risk-2026-12c`, bản cờ giảm nhiễu phục vụ cho đến ADR-114, có ngữ cảnh an toàn), cùng một danh sách từ chung tự đặt, rồi ghi bảng vào
`trademark-scanner/target/fp1-measure.md`. Mức của ca là phát hiện nặng nhất.

| Tập | Ca | Trước: HIGH / MEDIUM / INFO / không | Sau: HIGH / MEDIUM / INFO / không | Đổi mức |
| --- | --- | --- | --- | --- |
| Rủi ro thật | 13 | 10 / 2 / 0 / 1 | 10 / 2 / 0 / 1 | 0 |
| Vô hại | 15 | 10 / 0 / 3 / 2 | 3 / 5 / 3 / 4 | 7 |

Recall nhóm rủi ro thật (HIGH hoặc MEDIUM): trước 12/13, sau 12/13 — không giảm. Vô hại còn ở HIGH: trước 10/15, sau 3/15.
Bảy ca đổi mức: năm do luật từ chung trùng loại hàng (§2), hai do ngữ cảnh an toàn (§3). Ba ca vô hại còn HIGH đều là cố ý:
chốt chặn watchlist, chốt chặn trường brand, và khớp ngoài cụm ngữ cảnh an toàn. Một ca rủi ro thật không bắt được ở cả trước và
sau là cách chữ (`Z O R V E X`) — khoảng trống đã biết của bộ kiểm, không do thay đổi này (§7).

## 2. Từ chung trùng loại hàng xuống Nên xem

Luật còn treo từ ADR-082, nay có trong pack mới `trademark-risk-2026-12c` (bản sao của 12b, thêm `product_type_word_note`).
Một phát hiện catalog HIGH trùng chính xác **một từ** xuống MEDIUM ("Nên xem"), kèm câu giải thích, khi đủ cả ba:

1. từ có trong danh sách từ chung của ruleset (`noise.isCommon`);
2. Nice Class của nhãn chung ít nhất một class với Nice Class của listing;
3. từ không đứng ở `brand` hay `shop_name`.

Không hạ khi: từ nằm trong watchlist; khớp nguyên nhãn nhiều từ; nhãn đúng class mà từ không phải từ chung. Danh sách từ chung vẫn
là danh sách có phiên bản của ADR-082; luật dùng Nice Class của chính nhãn, không cần thêm mục `product_type_words` trong ruleset.
`TestRulesets.SHIPPED` vẫn là 11b; `NoiseReductionTest.SHIPPED` vẫn là 12b; 12c chỉ là biến thể noise mới, chưa bật mặc định.

## 3. Ngữ cảnh an toàn cho mục watchlist

Migration V85 (additive, không đổi gì đang có): hai bảng entry thêm `safe_contexts TEXT[]` (mặc định rỗng) và `match_type
VARCHAR(16)` (mặc định `WORD_BOUNDARY`, check constraint chỉ nhận `WORD_BOUNDARY` hoặc `SUBSTRING`); bảng mới
`trademark_watchlist_entry_history` ghi ai đổi, khi nào, lý do (bắt buộc, 1–500 ký tự), và danh sách sau khi đổi. Không có khóa
ngoại tới entry: entry bị thay cả danh sách vẫn giữ lịch sử, như verdict giữ finding (ADR-034).

- Mỗi mục có danh sách cụm "không áp dụng khi nằm trong" và kiểu khớp. `WORD_BOUNDARY` (mặc định): cụm phải xuất hiện thành dãy
  từ nguyên vẹn chứa khớp. `SUBSTRING` (chỉ khi chọn rõ): cụm phải xuất hiện thành chuỗi con thô của trường đã chuẩn hóa chứa
  khớp, nên một cụm vẫn miễn cho khớp dính liền từ khác. Cụm ở chỗ khác trong trường không miễn gì; khớp chỉ giao một phần với
  cụm vẫn bị báo.
- Bộ kiểm bỏ qua khớp nằm trong ngữ cảnh an toàn. Matcher lên `watchlist-2` (trước là `watchlist-1`): fingerprint và
  `analysisVersion` đổi với người dùng có watchlist, cache của họ miss một lần.
- Đổi ngữ cảnh an toàn hay kiểu khớp mà không có `safeContextReason` thì bị từ chối (400 `invalid-request`) và không gì được lưu;
  lý do được kiểm trong transaction của lần thay, vì chỉ danh sách đã lưu mới nói có đổi hay không. Console mang nguyên cụm đã lưu
  qua các lần sửa nên không bao giờ đổi chúng và không cần lý do; ngữ cảnh an toàn đặt qua API.
- SDK client nhận thêm `safeContexts`/`matchType` (entry) và `maxSafeContexts` (limits, mặc định 20); SDK cũ không vỡ vì nó bỏ qua
  thuộc tính JSON lạ. `docs/api/openapi.json` cập nhật tay theo `@Schema` (CI chạy `OpenApiIntegrationTest` sẽ kiểm).

## 4. Đếm báo nhầm

`FalsePositiveReviewService` gom verdict `FALSE_POSITIVE` (ADR-034) trong `listing-guard.trademark.false-positives.window-days`
ngày gần nhất (mặc định 30) theo ba nhóm: mục watchlist (entry mà finding mang theo lúc kiểm, nên đổi tên hay xóa entry sau đó
không làm mất dấu), rule (theo pack và rule id), nhãn catalog (theo `matched_mark` của finding). Nguồn là Trademark, tab Từ khóa
của Kiểm nhanh và tab Listing — cả ba đều ghi `finding_verdict`. Verdict của listing workspace (ADR-068) không được đếm: chúng
không mang địa chỉ finding nên không giải ra entry hay nhãn được. Một hàng vượt ngưỡng (`falsePositives > threshold`, mặc định 3)
thì `needsAdjustment` là true.

`GET /app-api/false-positives` trả ba nhóm cho tab "Cần chỉnh" của UX-3. Chỉ LEAD của ít nhất một project hoặc ADMIN của console
được đọc; seller và người ngoài client nhận 403. Dịch vụ chỉ đếm: không rule, danh sách hay finding nào bị đổi, và không gì tự
tắt. Ngưỡng và cửa sổ là cấu hình (`listing-guard.trademark.false-positives.threshold`, `.window-days`).

## 5. Cổng và baseline

- Cổng bắt buộc giữ: recall nhóm rủi ro thật không giảm (12/13 trước và sau, §1).
- `ListingEvalGateTest` và `eval/listing/baseline.json` **không đổi**: cổng chấm ruleset `trademark-risk-2026-11b` (SHIPPED), còn luật mới
  chỉ có trong 12c và ngữ cảnh an toàn chỉ có khi entry có cụm — cổng quét với watchlist rỗng nên cả hai đều không chạm tới nó.
  Baseline chỉ được cập nhật khi precision của cổng tăng, kèm lý do; ở đây precision của cổng không đổi nên không cập nhật.

## 6. Cấu hình mới

| Cấu hình | Mặc định | Nghĩa |
| --- | --- | --- |
| `listing-guard.trademark.watchlist.max-safe-contexts` | 20 | Số cụm ngữ cảnh an toàn tối đa của một mục |
| `listing-guard.trademark.false-positives.window-days` | 30 | Số ngày đếm báo nhầm |
| `listing-guard.trademark.false-positives.threshold` | 3 | Vượt số này thì cần chỉnh |

## 7. Rủi ro còn lại và câu hỏi

- **Cách chữ chưa bắt được** (`Z O R V E X`): khoảng trống đã biết, ngoài phạm vi FP-1. Có làm tiếp không, hay chấp nhận vì hiếm gặp?
- **Ngưỡng "vượt" là lớn hơn, không phải bằng:** 3 báo nhầm thì chưa cần chỉnh, 4 mới cần. Có muốn đổi thành "đạt ngưỡng" (≥ 3) không?
- **Bật 12c trên VPS demo** như biến thể noise (xem mô tả PR) hay giữ 12b cho tới khi đo trên catalog thật? Danh sách từ chung vẫn là
  danh sách của ADR-082; catalog không cần nạp lại.
- **Kiểm chứng trên máy này còn thiếu:** Maven không tới được Central từ máy ảo này nên test API (`WatchlistApiIntegrationTest`,
  `FalsePositiveReviewIntegrationTest`, `OpenApiIntegrationTest`, `ListingEvalGateTest`) chưa chạy ở đây; CI phải chạy và sửa đỏ
  tới xanh. SQL của V85 và ba câu đếm báo nhầm đã chạy tay trên PostgreSQL 16 thật; bộ scanner (485 test) đã chạy xanh ở đây.
