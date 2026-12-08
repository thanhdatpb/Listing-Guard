# ADR-092 · Trademark risk scorer và catalog làm giàu (PHASE-1 bước 2)

**Trạng thái** Đề xuất · 08/12/2026 · không migration ở bước này · không đổi `/api/v1`, ruleset đã phát hành hay `analysisVersion`

## Bối cảnh và mục tiêu

Hôm nay "khớp chính xác là HIGH". Lần thử với catalog thật, 20/20 listing mẫu (chưa gán nhãn)
trả `HIGH` (ADR-046). ADR-082 §1 và ADR-088 đã hạ một phần báo nhầm bằng luật cứng
(từ chung ngoài Nice Class xuống INFO, từ chung trùng loại hàng xuống MEDIUM, ngữ cảnh an toàn
của watchlist), có đo trên bộ tổng hợp có nhãn (`eval/listing/trademark/fp1.tsv`, 28 ca:
rủi ro thật recall 12/13 không đổi, vô hại còn HIGH 10/15 → 3/15). Luật cứng không phân
biệt được "một từ chung mà nhiều chủ cùng đăng ký" với "một nhãn mạnh, một chủ, đứng đầu
tiêu đề viết hoa toàn bộ". PHASE-1 thay luật cứng bằng một điểm rủi ro có đo, có giải thích,
mà không bỏ lọt rủi ro thật.

Bước này chỉ viết ADR: quyết định danh sách đặc trưng, chỗ tính, phiên bản ruleset mới mang
ngưỡng, chế độ bóng (shadow mode), cổng phát hành, các luật cứng còn giữ, và thiết kế gói
dữ liệu (data bundle) mà bước 3 sẽ làm. Không code, không migration ở bước này.

Số ADR: **092**. Trên `main` các ADR chạy tới ADR-091 (LIC-1). ADR-089 chỉ tồn tại trên
nhánh SHEET-1 đã đóng không merge (PR #229) và ADR-090 không tồn tại ở đâu; dùng lại 089
sẽ đụng số với nhánh đó nếu SHEET-1 được hồi sinh, nên lấy số tiếp theo sau số cao nhất
trên `main` (xem thêm kiểm kê bước 0, `docs/implementation/phase1-status.md`).

## 1. Danh sách đặc trưng

Điểm là tổng có trọng số của các đặc trưng dưới đây, tính trên một phát hiện catalog
(một khớp của một nhãn với một trường của listing). Trọng số và ngưỡng nằm trong ruleset
mới (§3); số trong ADR này là giá trị khởi đầu, hiệu chỉnh ở bước 4–5 và khóa trước bước 6.

### 1.1. Tính khác biệt của nhãn (per-mark, tính offline — §2)

| Đặc trưng | Nguồn | Hướng |
| --- | --- | --- |
| Số serial live của chuỗi chuẩn hóa (`same_mark_count`, ADR-046) | `tm_text_stats` | Nhiều serial → điểm thấp |
| Số chủ khác nhau của chuỗi (`owner_count_same_mark`, ADR-054) | `tm_owner` / `tm_text_stats` | Nhiều chủ → điểm thấp |
| Từ trong từ điển (`dictionary_word`, ADR-046) | `tm_text_stats` | Trong từ điển → điểm thấp |
| Tần suất từ (word frequency, hạng/bậc từ wordlist ADR-046) | `tm_text_stats` | Từ thường gặp → điểm thấp |
| Từ đã tuyên bố không độc quyền (disclaimed word) | `tm_disclaimer` | Có tuyên bố → điểm thấp |
| Supplemental Register (đăng ký bổ sung) thay vì Principal Register | `tm_mark` (cột register) | Supplemental → điểm thấp |
| Design mark so với word mark (`mark_draw_cd`, ADR-046: code 4 `STANDARD_CHARACTER`, code 3 `WORDS_WITH_DESIGN`) | `tm_mark` (cột drawing code) | Design / không chắc chắn → điểm thấp |
| Tier theo chủ sở hữu (ADR-046/054: `WEAK` / `ORDINARY` / `STRONG`) | `tm_text_stats` | Tier là tín hiệu gộp để chọn mẫu và kiểm chéo, không phải một đặc trưng cộng điểm riêng — tránh đếm trùng với serial count và owner count đã có trong điểm |

### 1.2. Cách dùng trong listing (per-finding, tính lúc quét — §2)

| Đặc trưng | Hướng |
| --- | --- |
| Trường khớp (`brand`, `shop_name`, `title`, `tags`, `description`, ...) | `brand` / `shop_name` không bao giờ hạ (§6); các trường khác tính bình thường |
| Vị trí ở đầu tiêu đề | Khớp bắt đầu tiêu đề → điểm cao |
| Viết hoa toàn bộ (all caps) | Viết hoa toàn bộ → điểm cao |
| Một từ so với cụm nhiều từ | Cụm nhiều từ khớp nguyên nhãn → điểm cao; một từ đơn lẻ → điểm thấp hơn |
| Đứng cạnh từ chỉ sản phẩm hoặc từ mô tả ("next to a product or descriptive word") | Khớp là một từ trong tên sản phẩm mô tả → điểm thấp |
| Mẫu "inspired by / style / dupe" (kiểu "inspired by X", "X style", "X dupe") | Có mẫu này → điểm cao (người bán tự nhận bắt chước nhãn) |
| Ngữ cảnh an toàn của FP-1b (ADR-088 §3) | Khớp nằm trong ngữ cảnh an toàn của mục watchlist → không tính điểm, bỏ qua như hôm nay; không phải một đặc trưng cộng điểm |

### 1.3. Hàng hóa (goods)

| Đặc trưng | Hướng |
| --- | --- |
| Nice Class của nhãn giao với Nice Class của loại hàng của listing | Có giao → điểm cao; không giao → điểm thấp. Cách xác định Nice Class của listing giữ nguyên thứ tự của ADR-082 §1.2 (product type của listing theo bảng ánh xạ của ruleset, rồi Nice Class mặc định của project, rồi không xác định — không xác định thì đặc trưng này bỏ qua, không hạ) |

### 1.4. Trạng thái

| Đặc trưng | Hướng |
| --- | --- |
| `REGISTERED` so với `PENDING` (`trademark_entry.status`, V15) | `REGISTERED` → điểm cao; `PENDING` → điểm thấp hơn. `EXPIRED` / `CANCELLED` không vào catalog phục vụ (bộ lọc live của ADR-030) nên không tính |

## 2. Tính ở đâu: lai — offline trong converter, lúc quét trong scanner

Quyết định: **đặc trưng theo nhãn (§1.1, §1.4) tính offline trong converter; đặc trưng
theo cách dùng và hàng hóa (§1.2, §1.3) tính lúc quét trong `trademark-scanner`; bộ
chấm (scorer) chạy lúc quét, cộng điểm từ cả hai nguồn.**

Lý do, căn cứ vào cách hai phía thật sự làm việc trong repo:

- **Converter đã sở hữu pipeline tín hiệu theo nhãn.** `hf-convert` (`HfCatalogConverter`)
  đọc Parquet USPTO bằng DuckDB, chọn lineage mới nhất, áp bộ lọc live / Nice class /
  ngày / nội dung, rồi xuất `jsonl-2`; ADR-046 và ADR-054 đã thêm vào đó `word_count`,
  `same_mark_count`, `same_mark_class_count`, `mark_kind`, `dictionary_word`,
  `distinctiveness_tier` / `distinctiveness_reason`, `owner_count_same_mark`, lưu vào
  `trademark_entry.distinctiveness` (JSONB, V48) và mang theo trong `CatalogMark`
  (`DistinctivenessSignals` — ghi rõ "Catalog provenance only. These signals do not
  participate in scoring"). Tính thêm các đặc trưng §1.1 ở đây là nối dài pipeline đã có,
  không phải đường mới.
- **Tổng hợp toàn catalog không làm được lúc quét.** Số serial live và số chủ của một
  chuỗi chỉ tính được bằng truy vấn gộp trên toàn bộ catalog. Lúc quét, mỗi phát hiện
  mà chạy thêm truy vấn gộp sẽ phá ngân sách hiệu năng (trang listing p95 < 400 ms,
  một lượt kiểm một listing p95 ~200 ms ở 50.000 nhãn, ADR-065/068; `PostgresTrademarkCatalog.fuzzyCandidates`
  đã phải ép `plan_cache_mode = force_custom_plan` để tránh quét toàn catalog). Tính
  offline một lần, đọc lúc quét bằng tra cứu theo khóa, là cách duy nhất giữ ngân sách.
- **Converter không bao giờ thấy listing.** Trường khớp, vị trí trong tiêu đề, viết hoa,
  cụm "inspired by", Nice Class của listing chỉ tồn tại trong `TrademarkCheckInput`
  lúc quét. Không có cách nào tính trước chúng; chúng thuộc về `trademark-scanner`,
  nơi matcher và các bước hạ mức (ADR-009, ADR-082 §1.2, ADR-088 §2–3) đã sống.
- **Dấu vân tay (fingerprint) đã chia đúng hai phía.** Đặc trưng offline đi theo
  catalog version/hash (thành phần ngoài của `AnalysisFingerprint`, ADR-010); đặc trưng
  lúc quét đi theo ruleset version/hash và `AlgorithmVersions` (chuẩn hóa, matcher,
  scoring). Thay đổi một phía chỉ làm miss cache của phía đó, và không phía nào phải
  biết chi tiết của phía kia ngoài hợp đồng dữ liệu (§5).

Đường USPTO XML (`UsptoCatalogConverter`, ADR-009) không tính các tín hiệu này hôm nay;
bước 3 quyết định có nối nó vào cùng gói dữ liệu hay chỉ làm đường Hugging Face trước,
dựa trên nguồn nào maintainer thật sự dùng để dựng catalog.

## 3. Ngưỡng điểm → mức: sống trong ruleset mới `trademark-risk-2026-12d`

- **Phiên bản mới: `trademark-risk-2026-12d`.** Bản sao của `trademark-risk-2026-12c`
  (bản FP-1, ADR-088) cộng thêm một mục `risk_scorer` (trọng số từng đặc trưng, bảng
  ngưỡng §3, phiên bản scorer). Không sửa file ruleset nào đã phát hành (ADR-002:
  published ruleset là bất biến): 11b vẫn là SHIPPED, 12b vẫn là biến thể noise
  (ADR-082), 12c vẫn là biến thể FP-1. 12d không bật mặc định cho tới khi qua cổng §7.
- **Thang điểm 0–100, cộng có trọng số.** Mỗi đặc trưng đóng góp điểm theo bảng trong
  mục `risk_scorer` của 12d; thiếu dữ liệu của một đặc trưng (ví dụ nhãn không có
  `tm_text_stats`) thì đặc trưng đó đóng góp 0 và được ghi vào bằng chứng là "thiếu",
  không mặc định thành điểm cao hay thấp — thiếu dữ liệu không được làm tăng rủi ro.
- **Bảng ngưỡng khởi đầu (v0, hiệu chỉnh ở bước 4–5, khóa trước bước 6):**

  | Điểm | Mức đề xuất |
  | --- | --- |
  | ≥ 70 | HIGH |
  | 40–69 | MEDIUM |
  | 10–39 | LOW |
  | < 10 | INFO (giữ lại trong kho như các phát hiện INFO của ADR-082, không biến mất) |

- **v0 chỉ hạ, không nâng.** Mức đề xuất cuối cùng là `min(mức ruleset gán, mức theo
  bảng ngưỡng)`: bộ chấm có thể hạ một phát hiện HIGH xuống MEDIUM/LOW/INFO, không
  bao giờ nâng một phát hiện lên trên mức ruleset đã gán. Nâng mức cần bằng chứng có
  nhãn mà bước 4–5 chưa tạo ra; đây là câu hỏi cho phiên bản sau, không phải v0.
- **Mọi lần đổi ngưỡng hay trọng số là một phiên bản ruleset mới** (12e, ...), theo
  ADR-002. Baseline và cổng (§7) gắn với đúng phiên bản ruleset đã đo.

## 4. Chế độ bóng (shadow mode)

- **Cờ `listing-guard.trademark.risk-scorer.enabled`, mặc định tắt.** Tắt: scanner
  chạy đúng như hôm nay, byte-identical, không tính điểm, không đổi fingerprint.
- **Bật:** với mỗi phát hiện catalog, scorer tính điểm, mức đề xuất và top 3 lý do
  (3 đặc trưng đóng góp nhiều nhất, theo tên và giá trị, ví dụ `same_mark_count=47`,
  `field=title`, `position=title-start`), lưu vào bằng chứng; **mức cuối cùng không
  đổi** — mức hiển thị, cổng xuất, cảnh báo và Quick Check vẫn dùng mức cũ.
- **Bằng chứng (evidence):** thêm các trường tùy chọn vào `Evidence` (theo tiền lệ
  `ownerCountSameMark` của ADR-054/V52: trường nullable, bỏ qua khi null, GET và
  cache vẫn có bằng chứng tại thời điểm kiểm tra): `riskScore` (0–100, null khi cờ
  tắt), `proposedLevel` (null khi cờ tắt), `riskReasons` (tối đa 3, null/rỗng khi cờ
  tắt). Đây là thay đổi cộng thêm (additive) duy nhất của bước 6; bước 6 chạy
  `./mvnw -B -pl contract-tools verify` và ghi kết quả theo ADR-022.
- **Không UI mới ở v0.** Điểm và mức đề xuất đọc được qua bằng chứng của finding
  (API/SDK/MCP trả thêm trường tùy chọn) để maintainer đối chiếu trong lúc bóng;
  không tab, không trang, không export mới.

## 5. `analysisVersion`: phiên bản scorer vào fingerprint

- **Phiên bản scorer v0 là `risk-scorer-0`.** Khi cờ bật, `AlgorithmVersions` thêm
  thành phần thứ tư `riskScorer` và `AnalysisFingerprint` thêm một dòng mô tả
  `risk_scorer_version=risk-scorer-0` (FORMAT giữ `listing-guard/analysis-fingerprint/v1`:
  mô tả đã được băm SHA-256 nên thêm dòng là đổi fingerprint, cache miss một lần —
  đúng ý muốn). Đổi ruleset lên 12d cũng đổi fingerprint qua `ruleset_version` /
  `ruleset_hash` như mọi lần đổi ruleset.
- **Khi cờ tắt, fingerprint y như hôm nay**, không rà lại. Cờ thuộc về ngữ cảnh rà
  (`AuditContexts`, theo mẫu ADR-061/082): bật/tắt cờ đổi ngữ cảnh nên lượt rà nền
  chạy lại một lần với lý do `RULESET`, đúng các listing chịu ảnh hưởng, không rà
  toàn bộ vì cờ.
- **Gói dữ liệu (§6) có phiên bản riêng** (`trademark-data-bundle-YYYY-MM`,
  ghi tên, revision, ngày build HF, SHA-256 của wordlist và của các lookup) và đi vào
  catalog version/hash trong fingerprint, như `common_english_words` của ADR-082 §1.
  Đổi gói dữ liệu mà không đổi ruleset vẫn làm miss cache — đúng, vì điểm đã đổi.

## 6. Gói dữ liệu bước 3 (data bundle) — thiết kế, chưa làm

Bước 3 xây gói dữ liệu từ dataset Hugging Face USPTO Parquet (ADR-030). Gói là dữ liệu
tham chiếu có phiên bản, không thuộc client, chỉ thêm (append-only theo phiên bản, như
`common_english_words` V76 của ADR-082): năm bảng tra cứu trong PostgreSQL, do
`hf-convert` xuất và job import nạp, cùng số phiên bản ghi vào manifest của catalog.

| Bảng | Nội dung (mỗi hàng) |
| --- | --- |
| `tm_text_stats` | Một chuỗi chuẩn hóa: số serial live, số chủ, `dictionary_word`, hạng/bậc tần suất (kèm tên, revision, SHA-256 của wordlist), tier ADR-046/054 |
| `tm_disclaimer` | Một serial: các từ đã tuyên bố không độc quyền trong nhãn đó |
| `tm_owner` | Một serial: tên chủ (chuẩn hóa theo ADR-054) — chỉ để tính số chủ và hiển thị/gom nhóm, không tham gia so khớp |
| `tm_goods` | Một serial: mô tả hàng hóa/dịch vụ và Nice class của chúng (để tính giao nhau với loại hàng của listing) |
| `tm_mark` | Cột thêm cho nhãn: drawing code (`mark_draw_cd`) và register (Principal / Supplemental) — lưu cạnh `trademark_entry` hoặc bảng phụ, bước 3 quyết định theo migration đang có |

Nguồn trong dataset (tên bảng theo brief PHASE-1; **chưa xác minh trong repo** — dataset
không có trong repo và không được commit): `statement`, `design_search`, `event`,
`prior_mark`, `classification`, cộng các lookup đi kèm và bảng `owner` (ADR-054 đã đọc
và xác minh schema của `owner` trên revision `50e430b4c021614e1302bddb45a4afcdcb7823f2`).

**Bước 3 phải xác minh từ lookup tables trước khi dựa vào chúng** (không được lấy giá
trị trong ADR này làm căn cứ):

1. **Statement type codes:** code nào của bảng `statement` nghĩa là disclaimer (từ
   tuyên bố không độc quyền), code nào là loại statement khác. Chưa xác minh code nào.
2. **Drawing codes:** `mark_draw_cd` 1–6 — ADR-030 chỉ xác minh cột và phạm vi lookup
   1–6; ADR-046 dùng code 4 `STANDARD_CHARACTER` và code 3 `WORDS_WITH_DESIGN`, còn
   code 1, 2, 5, 6 gộp vào `OTHER`. Bước 3 xác minh định nghĩa từng code từ lookup
   (và TMEP §807) trước khi dùng chúng phân biệt design mark với word mark.
3. **Register:** cột/bảng nào phân biệt Principal Register với Supplemental Register.
   Chưa xác minh nguồn này tồn tại trong dataset; nếu không có, đặc trưng
   "supplemental register" của §1.1 bị hoãn, không được suy ra từ cột khác.
4. **Schema và revision của dataset:** tên cột thật, revision/SHA của build HF dùng
   để dựng gói, và cách `event` / `prior_mark` / `classification` nối về serial —
   ghi hết vào report của lần convert (theo mẫu ADR-046/054), giữ JSONL và report thật
   ngoài Git.
5. **Số migration** cho các bảng `tm_*`: bước 3 lấy số V trống tiếp theo lúc viết mã
   (trên `main` đã tới V85); không giữ số trong ADR này vì ADR-079 từng "giữ" V74
   trong thiết kế nhưng chưa bao giờ lấy, và số đó nay có thể đã thuộc migration khác.

## 7. Cổng phát hành (release gate, bước 6)

Bộ chấm chỉ được bật mặc định (thoát chế độ bóng) khi **cả ba** điều sau đúng, đo trên
bộ đã khóa của bước 4 (locked test split 30% — không dùng để hiệu chỉnh — cộng các
case cổng của `ListingEvalGateTest` / `baseline.json`):

1. **Recall 100% trên gate set** — mọi case rủi ro thật trong gate set vẫn bị bắt
   (mức HIGH hoặc MEDIUM, theo định nghĩa recall của ADR-088 §1/§5);
2. **Ít nhất 50% fewer HARMLESS listings còn HIGH/MEDIUM so với baseline** trên
   locked test split — baseline là số đo của ruleset đang chạy (11b/12b/12c tùy
   cấu hình) trên cùng split, đo ở bước 5, trước khi scorer bật;
3. **Không một dòng REAL_RISK nào rớt xuống dưới MEDIUM.**

Quy tắc baseline của ADR-032/088 §5 vẫn giữ: baseline chỉ cập nhật khi precision tăng,
kèm lý do; không bao giờ hạ cổng hay bỏ case để build xanh. Gate set do bước 4 định
nghĩa (case nào là gate, nhãn nào là HARMLESS / REAL_RISK); bước 5 đo baseline; bước 6
chạy cổng. Một lần đo không đạt thì sửa trọng số/ngưỡng (thành ruleset mới) và đo lại,
không bật.

## 8. Luật cứng còn giữ (hard rules)

Bộ chấm không được phá các luật sau, dù điểm tính ra thế nào — các luật này thắng mức
đề xuất, và vi phạm một luật là lỗi chặn (fail) chứ không phải cảnh báo:

- **Watchlist giữ HIGH** (ADR-031; ADR-082 §1; ADR-088 §2). Khớp watchlist không đi
  qua bộ chấm để hạ mức; ngữ cảnh an toàn của ADR-088 §3 vẫn là cách duy nhất một
  khớp watchlist được bỏ qua.
- **Trường `brand` / `shop_name` không bao giờ hạ** (ADR-009 A5; ADR-082 §1.2;
  ADR-088 §2). Bộ chấm vẫn tính điểm cho các trường này (để đọc trong lúc bóng)
  nhưng mức cuối cùng không hạ.
- **Gate cases stay caught.** `ListingEvalGateTest` và `eval/listing/baseline.json`
  không đổi vì scorer (ADR-088 §5): cổng chấm ruleset SHIPPED 11b, scorer sống trong
  12d và chỉ bật sau cờ riêng, nên cổng không chạm tới nó. Khi scorer được bật mặc
  định, baseline được cập nhật theo quy tắc §7, không hạ.
- **Luật hạ mức của ADR-082 §1 và ADR-088 §2 vẫn đúng trong lúc bóng** (chúng là
  mức cuối cùng hôm nay); khi scorer thoát bóng, bước 6 quyết định luật cứng nào
  được thay bằng điểm và luật nào giữ nguyên — mặc định giữ cả hai cho tới khi số đo
  của bước 5 chứng minh điểm thay được chúng mà không mất recall.

## 9. Quan hệ với các ADR khác

| ADR | Quan hệ |
| --- | --- |
| ADR-088 (FP-1b) | Nền gần nhất. Ngữ cảnh an toàn (§3) thành đặc trưng §1.2; luật từ chung trùng loại hàng (§2) và đếm báo nhầm (§4) vẫn chạy trong lúc bóng; `fp1.tsv` (28 ca) là một phần của gate set bước 4; scorer phải tái lập hoặc vượt số của FP-1 (vô hại còn HIGH 3/15, recall 12/13) trước khi bàn bật mặc định. Câu hỏi mở của ADR-088 §7 (cách chữ `Z O R V E X`, ngưỡng >3 hay ≥3, bật 12c trên VPS demo) không thuộc ADR này. |
| ADR-046 / ADR-054 | Nguồn đặc trưng §1.1. Tier và các tín hiệu vẫn là "unverified metadata" (CLAUDE.md) cho tới khi bước 4–5 đo được scorer trên dữ liệu có nhãn; scorer tiêu thụ chúng, không tính lại. ADR-054 đã xác minh schema bảng `owner` và lineage — bước 3 dùng lại, không xác minh lại. |
| ADR-079 | Không phụ thuộc. Scorer không cần catalog nền + lô thay đổi, đối chiếu ngược hay chỉ mục cụm từ; không giả định bảng nào của ADR-079 tồn tại (nó chưa có code, chưa có migration, và cổng bắt đầu của nó — `odp-check` xanh bằng khóa ODP thật — chưa đạt). Bảng "chủ đơn theo số đơn" của ADR-079 chỉ để hiển thị/gom nhóm, không phải `tm_owner` tính số chủ. Chế độ bóng hằng tuần và ngưỡng "2 tuần liên tiếp không lệch" của ADR-079 §7 là mẫu cho quá trình thoát bóng (§7) — bước 6 quyết định có áp ngưỡng đó không, Tran chốt. |
| ADR-082 | Baseline giảm nhiễu. §1 là luật hạ mức scorer phải vượt qua; §1.2 cho thứ tự xác định Nice Class của listing (§1.3); `trademark-risk-2026-12b` vẫn là biến thể noise. Các mục OCR / trùng nội bộ / xuất VPS / đồng bộ ngược của ADR-082 không liên quan. |
| ADR-087 | Quick Check dùng chung đường quét (`RowCheckService` → `TrademarkCheckService`): bằng chứng có điểm/mức đề xuất hiện trong findings của `/app/check` như mọi finding khác; mức dòng (READY / WARNING / BLOCKED) không đổi trong lúc bóng vì mức finding không đổi. Không đổi `/api/v1`, SDK, MCP. |
| ADR-009 / ADR-010 / ADR-032 | ADR-009: scanner và ruleset mà scorer ngồi cạnh, không thay thế. ADR-010: fingerprint mà §5 thêm thành phần vào. ADR-032: luật baseline/cổng mà §7 kế thừa. |
| ADR-043 | Hiệu chỉnh ngữ cảnh mà các đặc trưng "cách dùng trong listing" (§1.2) nối dài; chi tiết hiệu chỉnh giữ theo ADR-043, scorer không định nghĩa lại. |
| ADR-036 / ADR-051 | LLM judge chỉ nhìn finding MEDIUM và tắt mặc định — không phải scorer, không chia sẻ điểm; scorer là deterministic, không gọi LLM. |

## 10. Rủi ro còn lại và câu hỏi

- **Ngưỡng và trọng số khởi đầu (§3) chưa đo.** Chúng là điểm xuất phát để hiệu chỉnh
  ở bước 4–5, không phải số đã chứng minh. Nếu bộ có nhãn thật cho thấy thang 0–100
  hay các mốc 70/40/10 là sai, bước 5 đổi chúng (thành ruleset mới) và ADR này không
  cần sửa — nhưng nếu cấu trúc điểm (cộng có trọng số, chỉ hạ) là sai thì cần ADR mới.
- **Supplemental Register và statement type codes chưa xác minh** (§6). Nếu dataset
  không có nguồn tin cậy cho một trong hai, đặc trưng đó bị hoãn khỏi v0; điểm vẫn
  chạy với các đặc trưng còn lại, và ADR ghi rõ đặc trưng nào bị hoãn ở bước 3.
- **Word frequency cần wordlist có tần suất**, khác với wordlist membership của
  ADR-046 (chỉ cần biết từ có trong từ điển hay không). Nguồn (wordfreq / FrequencyWords,
  ADR-046), ngưỡng xuất và SHA-256 do bước 3 chốt và ghi vào report; chưa chốt ở đây.
- **Hai tuần bóng liên tiếp không lệch (ADR-079 §7) có áp cho lúc thoát bóng không?**
  ADR này đề xuất áp, Tran chốt ở bước 6.
- **Bộ chấm có bao giờ được nâng mức (v0 chỉ hạ) không?** Câu hỏi cho phiên bản sau,
  sau khi có dữ liệu có nhãn đủ lớn; v0 không nâng.
- **Kiểm chứng trên máy này còn thiếu:** đây là ADR thuần túy (docs only), không có
  code để chạy test. `python3 scripts/check-doc-links.py` đã chạy (xem mô tả PR).
  Không có gì để Maven hay CI biên dịch; CI chỉ cần xanh trên docs.
