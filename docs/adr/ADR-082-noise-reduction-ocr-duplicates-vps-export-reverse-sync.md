# ADR-082 — Giảm nhiễu, OCR, chống trùng nội bộ, xuất VPS và đồng bộ ngược

- Trạng thái: **Đã duyệt (2026-12-03).** Viết lại ngày 2026-12-03 theo quyết định của anh Đạt: bám "Kế hoạch v3". Các câu mở của bản nháp được trả lời ở mục "Đã quyết (2026-12-03)". Mục 5 đã triển khai các cột và thao tác thủ công.
- Liên quan: [ADR-008](ADR-008-image-compliance-checker.md) (ảnh), [ADR-009](ADR-009-trademark-risk-scanner.md) (scanner, `generic_words`, `product_classes`), [ADR-025](ADR-025-listing-input-adapters.md) (input adapter),
  [ADR-031](ADR-031-client-trademark-watchlist.md) (watchlist), [ADR-032](ADR-032-value-backtest-and-labeled-evaluation.md) (đo), [ADR-035](ADR-035-periodic-reaudit.md) (rà định kỳ),
  [ADR-043](ADR-043-trademark-context-calibration.md) và [ADR-046](ADR-046-catalog-distinctiveness-signals.md) (hiệu chỉnh mức), [ADR-059](ADR-059-listing-workspace.md) (kho listing), [ADR-063](ADR-063-workspace-export-by-account-template.md) (xuất),
  [ADR-066](ADR-066-projects-brands-and-project-roles.md) (quyền), [ADR-069](ADR-069-amazon-product-families.md) (bộ), [ADR-077](ADR-077-project-trademark-alerts.md) (cảnh báo).
  ADR-081 (Split-Pane Workbench, `ai-sidecar`, kho ảnh) được viết song song và duyệt cùng ngày.
- Phạm vi: **chỉ thiết kế.** Không đổi hình dạng `/api/v1`, SDK, MCP, OpenAPI công khai. Giảm nhiễu đổi ruleset trademark (sau cờ).
- Số: **082**, trống trên `origin/main` (`aca865b1`) và các nhánh `origin/*` (quét 2026-12-03). Migration dự kiến sau V75 của ADR-081: **V76** (từ thông dụng), **V77** (embedding), **V78** (đồng bộ ngược); kiểm lại khi viết mã.

## Bối cảnh

- Cảnh báo trademark nhiều tiếng ồn: lần thử với catalog thật, 20/20 listing mẫu (chưa gán nhãn) trả `HIGH` (ADR-046). Từ tiếng Anh thông thường trùng với nhãn đã đăng ký là một nguồn dự kiến; **tỉ lệ báo nhầm chưa đo được**.
- Ruleset đã có hai cơ chế: `product_classes` (nhãn ngoài nhóm Nice của loại sản phẩm hạ một bậc) và `generic_words` (trần `LOW` cho từ được liệt kê; **danh sách đang cố ý để trống**). Watchlist có `minimum_risk: HIGH`.
- Kho trademark của workspace hôm nay **chỉ giữ phát hiện `HIGH` và `MEDIUM`**: một phát hiện hạ xuống `LOW` sẽ biến mất nếu không làm gì thêm.
- Chữ trên ảnh thiết kế chưa được kiểm. Không có cách tìm listing trùng nội bộ ngoài cảnh báo trùng tiêu đề của bản nhân bản.
- Xuất file đã có theo template của tài khoản (ADR-063), chưa kèm ảnh và báo cáo. Trạng thái "Đã đăng" đặt bằng tay.

## Điều ADR này thay đổi so với quyết định trước

| Quy tắc hiện có | Thay đổi |
| --- | --- |
| ADR-009: người duy trì duyệt từng từ thông dụng; ADR-043: chỉ hạ khi có mẫu có nhãn được duyệt | dùng một danh sách 5.000–10.000 từ, hạ xuống INFO theo điều kiện ở mục 1, sau cờ |
| ADR-008: nhận chữ trong ảnh hoãn | đọc chữ qua `ai-sidecar` cho kho listing |
| ADR-059 và quy ước: rà định kỳ không đọc, không ghi bảng `workspace_*` | được ghi **bốn cột trạng thái sàn**, không ghi nội dung |
| Kho chỉ có trạng thái luồng việc | thêm trạng thái do sàn báo, tách riêng |
| ADR-009: hạ một bậc ngoài nhóm Nice chỉ khi request nêu `product_type`; lượt rà của kho không nêu; áp ở mọi trường | kho dùng Nice Class đã xác định của listing (mục 1.2), kể cả lấy từ mặc định của project; trường `brand`, `shop_name` được miễn hạ bậc |

## Quyết định

## 1. Giảm nhiễu

### 1.1. Dữ liệu

- Bảng **`common_english_words`** (V76): `list_version`, `word`; dữ liệu tham chiếu chung, không thuộc client, **chỉ thêm** (một phiên bản đã nạp không sửa). **5.000–10.000 từ** từ **SCOWL**, ghim revision và SHA-256 (Đã quyết 1).
  Nạp bằng job một lần từ file cục bộ, chuẩn hoá bằng cùng normalizer; ghi tên nguồn, revision, URL, giấy phép, SHA-256 và ghi công theo giấy phép.
- **Ruleset trademark phiên bản mới** `trademark-risk-2026-12b` (chép từ bản đang phục vụ `2026-11b`; file cũ không sửa): thêm mục hạ từ thông dụng, nêu `list_version` và SHA-256 của danh sách, `protected_words`
  (từ không bao giờ hạ; Đã quyết 4) và bảng ánh xạ product type của template sang Nice Class (Đã quyết 3), mọi mục có `source: unverified`. Phiên bản danh sách nằm trong fingerprint, nên đổi danh sách là đổi `analysisVersion`.

### 1.2. Điều kiện hạ xuống INFO

"Nhóm hàng" của một listing là một tập **Nice Class** (số 1–45), không phải mã product type.

Một phát hiện **catalog** được hạ xuống INFO khi **đủ tất cả**:

1. khớp **chính xác một từ** (không phải cụm nhiều từ, không phải khớp mờ);
2. từ đó có trong `common_english_words` và **không** có trong `protected_words`;
3. xác định được Nice Class của listing, nhãn có Nice Class, và **không class nào** của nhãn nằm trong Nice Class của listing;
4. từ **không** đứng ở trường `brand` hoặc `shop_name`, và không xuất hiện trong brand hay tên shop của listing;
5. **không khớp watchlist**.

"Từ thông dụng" (điều kiện 2) và "ngoài Nice Class của listing" (điều kiện 3) phải **cùng đúng**; một trong hai không đủ để xuống INFO (Đã quyết 2).

Thiếu bất kỳ điều kiện hay dữ liệu nào (không xác định được Nice Class của listing, nhãn không có Nice Class, danh sách không nạp được) thì không hạ theo mục này.

- Trong scanner, mức hạ là `LOW` với lý do `common_word` đã có, kèm mức gốc trong bằng chứng; **hợp đồng `/api/v1` không đổi hình dạng**.
- Trong kho listing, các phát hiện này được **giữ lại ở mức INFO** (không bị bỏ như các `LOW` khác): hiện trong panel, không tô trong ô, không chặn cổng, không mở cảnh báo.
- **Watchlist giữ chặn cứng `HIGH`:** khi cờ bật, cấu hình watchlist có `minimum_risk` thấp hơn `HIGH` bị từ chối lúc khởi động; allowlist và hồ sơ rule của project vẫn không bỏ qua hay hạ mục watchlist.

#### Hạ một bậc ngoài Nice Class (ADR-009)

Nice Class của listing, lấy từ product type hay từ mặc định của project, được dùng cho **cả** điều kiện 3 **và** việc hạ một bậc `outside_product_classes` của ADR-009, như khi request nêu product type: nhãn có Nice Class mà
không class nào nằm trong Nice Class của listing thì hạ một bậc (`HIGH` xuống `MEDIUM`, `MEDIUM` xuống `LOW`). Việc này áp cả cho cụm nhiều từ và khớp mờ. Khi cả hai lý do cùng đúng, phát hiện lấy mức thấp hơn.

- **Không hạ ở trường `brand`, `shop_name`.** Hôm nay ADR-009 vẫn hạ một bậc ở hai trường này (ngoại lệ trường mới chỉ có ở `common_word`), nên `2026-12b` thêm ngoại lệ đó cho `outside_product_classes`. Nó áp cho mọi lượt
  quét dùng `2026-12b`, kể cả request `/api/v1` có `product_type`: khi cờ bật, phát hiện ở hai trường này không còn bị hạ.
- **Không hạ khớp watchlist** (như hôm nay: đường khớp watchlist không đi qua các bước hạ mức).
- Trong kho listing, phát hiện bị hạ từ `MEDIUM` xuống `LOW` chỉ vì lý do này cũng được giữ ở mức INFO, không biến mất (Đã quyết 3).
- Scanner nhận trực tiếp tập Nice Class, vì mặc định của project không phải một khoá product type. Câu giải thích trong bằng chứng của `2026-12b` nêu Nice Class lấy từ đâu. Request và response `/api/v1` không đổi hình dạng.

#### Xác định Nice Class của listing

Thứ tự:

1. **Product type của listing** (Amazon: cột `product_type` của template; Etsy: cột `category`) **có trong bảng ánh xạ** của `2026-12b`, theo marketplace: dùng Nice Class mà bảng ghi.
2. Listing không khai product type, **hoặc** giá trị chưa có trong bảng ánh xạ: dùng **Nice Class mặc định của project** (Đã quyết 3).
3. Không có cả hai: **không xác định**, giữ mức.

Listing có product type đã ánh xạ không bị mặc định của project ghi đè. Tài khoản không thuộc project nào thì không có mặc định.

Panel ghi rõ nguồn cạnh Nice Class: "theo product type" hoặc "theo mặc định của project"; không xác định được thì ghi như vậy. Nguồn được tính bằng cùng một hàm với lượt quét, không cần cột mới.

**Lưu mặc định:** bảng có sẵn `workspace_project_setting` (V63), **không thêm bảng, cột hay migration**.

- Khoá `trademark.default-nice-classes` (gạch nối như các khoá hiện có), `value_type` = `STRING`. Giá trị là danh sách số Nice Class cách nhau bằng dấu phẩy, ví dụ `25` hoặc `16,21`; **rỗng = chưa đặt**.
- Kiểm khi lưu: mỗi phần tử là số nguyên 1–45, không trùng; sai thì từ chối cả giá trị. Lưu dạng chuẩn hoá (bỏ khoảng trắng, xếp tăng dần).
- **Quyền:** OWNER và LEAD của project sửa, hỏi `ProjectAccess` bằng thao tác có sẵn `MANAGE_RULE_PROFILE`, qua đường lưu riêng. Khoá này **không** nằm trong `ProjectSettings.all()`: đường lưu setting chung đòi
  `MANAGE_PROJECT`, mà LEAD không có. Ma trận quyền không đổi. ADMIN không sửa được nếu không đồng thời là LEAD của project. Project đã tắt thì chỉ đọc.
- **Lịch sử:** `updated_at`, `updated_by` của giá trị hiện tại, và mỗi lần đổi ghi **một dòng nhật ký của ứng dụng**: khoá, project, giá trị cũ → giá trị mới, id tài khoản người sửa, thời điểm. Lịch sử đầy đủ để sau.

**Fingerprint và rà lại:**

- Nice Class **đã xác định** của listing (xếp tăng dần) là một thành phần fingerprint của trademark check; không xác định được thì không có thành phần này. Mặc định của project không nằm trong chữ của listing, nên thiếu
  thành phần này thì lượt rà lại nhận đúng kết quả cũ đã lưu.
- Mặc định khác rỗng của project vào ngữ cảnh rà (`AuditContexts`), tức vào `key` và `analysisVersion` của các tài khoản thuộc project đó. Khi LEAD đặt, đổi hoặc bỏ giá trị, `AuditTriggers` thấy ngữ cảnh khác và xếp
  **một lượt** rà lại (lý do `RULESET` sẵn có, không thêm loại). Project khác không đổi. Rỗng thì ngữ cảnh y như khi không có setting.
- Listing có product type đã ánh xạ cũng nằm trong lượt rà đó (ngữ cảnh là của cả tài khoản) nhưng Nice Class và mức của nó **không đổi**.
- Lượt rà và kiểm chữ chưa lưu (live-check của ADR-081) dùng cùng cách xác định. Đọc setting thêm tối đa một câu SQL khi cờ bật và tài khoản thuộc project; tính vào ngân sách của ADR-081.

### 1.3. Cờ

`listing-guard.trademark.noise-reduction.enabled` (mặc định `false`). Tắt: ruleset đang cấu hình, kết quả, `analysisVersion` như cũ, bảng V76 và setting `trademark.default-nice-classes` không được đọc, ô nhập Nice Class mặc định không hiện. Bật: phục vụ `2026-12b`; thiếu danh sách đúng SHA-256 thì
**từ chối khởi động** (không chạy nửa vời). Bật hoặc tắt đổi `analysisVersion` nên kho được rà lại một lượt. Cảnh báo đang mở mà phát hiện thành INFO được đóng bởi hệ thống với ghi chú `noise_reduction`, không
gửi e-mail và không tính vào thời gian xử lý (ADR-077, ADR-074).

### 1.4. Rủi ro của quyết định này

- **Nhãn lớn vốn là từ thông dụng** sẽ nằm trong danh sách. Điều kiện 3 vẫn giữ mức khi nhãn cùng Nice Class với listing, nhưng dùng một nhãn nổi tiếng **ngoài** nhóm đăng ký vẫn có thể bị khiếu nại; sau khi hạ, seller không còn
  bị chặn và không nhận cảnh báo. Giảm bằng `protected_words`, watchlist, và đo trước khi bật. Rủi ro **không** mất hẳn.
- Nhóm Nice trong ruleset là cách đọc của người duy trì, `unverified`.
- **Hạ một bậc áp rộng hơn từ thông dụng:** cả cụm nhiều từ và khớp mờ của nhãn ngoài Nice Class đều bị hạ. LEAD đặt mặc định sai hoặc thiếu class thì mức của mọi listing lấy mặc định trong project bị hạ sai; đặt
  mặc định cũng áp cho listing có product type chưa được ánh xạ, dù product type đó thuộc loại hàng khác.
- Từ dùng như thương hiệu trong tiêu đề mà brand không được khai sẽ bị hạ (đã ghi ở ADR-043).
- Số cảnh báo giảm **không** chứng minh báo nhầm giảm.

### 1.5. Đo trước và sau (điều kiện bật)

- Cùng catalog, cùng tập listing, chạy `2026-11b` rồi `2026-12b` (`backtest`, `eval-listing`, ADR-032): số `HIGH`/`MEDIUM`/`INFO`, số listing còn bị chặn, số listing đổi mức; tách phần do từ thông dụng và phần do hạ một bậc, tách Nice Class từ product type và từ mặc định của project.
- Bộ có nhãn tổng hợp (nhãn hư cấu): các ca dùng như thương hiệu, nhãn cùng Nice Class, trường brand, watchlist, khớp mờ, cụm nhiều từ, thiếu Nice Class, Nice Class lấy từ mặc định của project. **Không phát hiện nào ở trường brand, shop_name hay khớp watchlist bị hạ; không ca dùng thương hiệu nào xuống INFO.**
- Trên catalog thật (máy của người duy trì, không commit nhãn hay file): danh sách phát hiện bị hạ để xem tay, ít nhất 100 mẫu hoặc tất cả nếu ít hơn.
- Chỉ bật khi người duy trì duyệt báo cáo. Không viết số nào chưa chạy thật.

### 1.6. Test của Nice Class

- LEAD đổi mặc định thì các listing của project được rà lại đúng một lượt; listing lấy mặc định đổi mức theo giá trị mới (không nhận lại kết quả cache cũ); xoá giá trị thì mức trở lại. Project khác không có lượt rà nào.
- Listing có product type đã ánh xạ **không bị mặc định ghi đè**: Nice Class, nguồn và mức giữ nguyên khi mặc định đổi.
- Thứ tự: product type đã ánh xạ; product type chưa ánh xạ và listing không khai product type đều lấy mặc định; không có cả hai thì giữ mức. Nguồn trên panel đúng trong từng trường hợp.
- Nhãn ngoài Nice Class hạ một bậc, với Nice Class từ cả hai nguồn; nhãn có ít nhất một class trùng, hoặc không có Nice Class, giữ mức. Phát hiện `MEDIUM` hạ xuống `LOW` vẫn thấy trong kho ở mức INFO.
- Không hạ ở trường `brand`, `shop_name`; không hạ khớp watchlist.
- Kiểm giá trị: `25` và `21,16` được nhận và chuẩn hoá; `0`, `46`, số trùng, chữ, phần tử rỗng bị từ chối; chuỗi rỗng là chưa đặt.
- Quyền: OWNER và LEAD sửa được; ADMIN không phải LEAD, REVIEWER, SELLER bị từ chối; người ngoài project nhận 404; đường setting chung không nhận khoá này.
- Mỗi lần đổi ghi một dòng nhật ký có giá trị cũ, giá trị mới và người sửa.
- Cờ tắt: ngữ cảnh rà, fingerprint và `analysisVersion` như cũ dù đã có dòng setting.

## 2. OCR: chữ trên ảnh thiết kế

- `image-checker` thêm cổng `OcrReader` và bản cài gọi **`POST /internal/ocr`** của `ai-sidecar` (HTTP client của JDK, không Spring). `/api/v1/image-checks`, ruleset ảnh và fingerprint của nó không đổi.
- Luồng (`POST /console/workbench/{id}/ocr`): kiểm an toàn và lưu ảnh vào kho ảnh (ADR-081 §1.4) → gọi sidecar → **ghép chữ**: xếp dòng theo vị trí (trên xuống, trái sang), nối bằng xuống dòng; **giữ cả dòng độ tin
  thấp** và đánh dấu; trần 10.000 ký tự, vượt thì ghi "đã cắt" và trạng thái chưa đủ → lưu `ocr_text`, `ocr_status` (DONE, EMPTY, INCOMPLETE, FAILED).
- **Quét trademark** bằng cùng đường của kiểm chữ chưa lưu (`TrademarkCheckService.evaluate`: catalog, watchlist chung và của project, allowlist; không lưu check, không quota, không LLM). Phát hiện gắn ô `image_ocr`,
  **nguồn hiển thị `IMAGE_OCR`**. Scanner và `FindingSource` không đổi.
- **Chữ trên ảnh không được giảm nhiễu:** panel dùng mức gốc ghi trong bằng chứng (chữ in trên sản phẩm là cách dùng giống thương hiệu nhất).
- Panel hiện nhóm "Chữ trên ảnh" cùng chữ đã đọc để seller đối chiếu, ghi "đọc từ ảnh, có thể sai". Kết quả được tính lại từ `ocr_text` đã lưu khi mở và khi live-check; nó vào báo cáo an toàn (mục 4) và đoạn văn chống
  trùng (mục 3). Bản đầu chưa đưa vào lượt rà nền, cổng và cảnh báo (Đã quyết 5).
- Sidecar tắt: "Chưa bật". Không đọc được: "Không đọc được chữ, không có nghĩa là ảnh không có chữ". **Không bao giờ hiện như sạch.** Logo và nhãn hình không được nhận ra.
- 5 lượt mỗi phút mỗi người, một lượt mỗi tiến trình (bận thì 503 với `Retry-After`). Không log byte ảnh, tên file, chữ đọc được.
- **Đo (tuần 1):** 30 ảnh hư cấu tự tạo, 5 nhóm (chữ thẳng; viết tay; chữ cong; chữ loang, viền; nền nhiều chi tiết), chữ là nhãn hư cấu của catalog DEMO: tỉ lệ nhãn được tìm ra theo nhóm, phát hiện thừa, thời gian
  p50/p95, RAM đỉnh. Số được công bố trong tài liệu; không hứa độ chính xác ngoài số đo.

## 3. Chống trùng nội bộ

### 3.1. Dữ liệu (V80 khi viết mã, chỉ thêm cột trên `workspace_listing`)

`content_embedding vector(384)`, `embedding_model`, `embedding_input_hash`, `embedding_source_hash`, `embedded_at`; chỉ mục **HNSW `vector_cosine_ops`** (một phần: chưa xoá, đã có vector). Ghi vector **không** tăng
`version`, không đổi `updated_at`, không tạo lịch sử.

### 3.2. Đoạn văn và cập nhật

- Đoạn văn `dedup-text-1`: **Title + Tags + chữ OCR** của ảnh (Amazon: search terms đóng vai tags), theo thứ tự đó để phần OCR bị cắt trước khi model có giới hạn độ dài; chuẩn hoá NFC, chữ thường, gộp khoảng trắng.
- Vector tính qua **`POST /internal/embed`**, do một worker nền: listing đổi nội dung hoặc ảnh thì được tính lại; **lưu không chờ sidecar**. Đổi model thì vector cũ không được so.
- Dung lượng (mỗi vector `4 × 384 + 8` = 1.544 byte theo [README của pgvector](https://github.com/pgvector/pgvector/blob/master/README.md)): 10.000 listing khoảng 15 MB, 100.000 khoảng 154 MB cho riêng vector; chỉ mục HNSW
  ước tính thêm 25–40 MB và 250–400 MB (**chưa đo**).

### 3.3. Truy vấn và hiển thị

- **Top 5 listing giống trên 78%** (cosine similarity > 0,78), **cùng marketplace, trong client, theo quyền project** (`ProjectAccess`). Không tính chính nó và thành viên cùng bộ; một bộ chiếm một dòng.
- Gần nguyên văn bằng pg_trgm trên tiêu đề (`similarity` ≥ 0,80, chỉ mục V62) được trộn lên đầu, chạy được cả khi chưa có vector.
- Listing giống ở nơi người xem không thấy: chỉ một câu "Có listing giống ở project khác", chỉ cho nội dung đã lưu, chỉ trả lời có hay không; không SKU, tên project, số lượng hay điểm (Đã quyết 6).
- Lọc cùng HNSW: dùng quét lặp `hnsw.iterative_scan` (pgvector ≥ 0.8.0, kiểm lúc khởi động); test nhiều client đối chiếu với quét chính xác.
- Tab "Trùng nội bộ" của Workbench (`GET /console/workbench/{id}/duplicates`, tải khi mở; ≤ 8 câu SQL, p95 < 500 ms). Trạng thái "Chưa bật" (sidecar tắt), "Chưa đủ" (kèm "đã lập n/m"), "Đã so". **Không nói "không có
  trùng" khi chỉ mục chưa đủ.** Chỉ là thông tin: không chặn cổng, không cảnh báo.
- Ngưỡng 78% và 0,80 là `unverified` và **phụ thuộc model**; 78% là mặc định trong cấu hình; đo trên ≥ 200 cặp hư cấu có nhãn trước khi cho seller dùng (Đã quyết 7).

## 4. Xuất VPS: zip theo Store

**Store** là một tài khoản bán của kho. "Xuất VPS" tạo một file zip **tải về** để người dùng tự chép sang máy đăng bài; hệ thống không kết nối tới VPS hay sàn.

```
<store>_<yyyyMMdd-HHmm>/
  listings/          file theo template của tài khoản (ADR-063; mỗi template version một file)
  images/            <SKU>_<n>.jpg|png
  safety-report.csv  một dòng mỗi SKU
  safety-report.html cùng nội dung để đọc
  manifest.csv       SKU, file ảnh, sha256
```

- Đi qua **đúng `WorkspaceExports` và cổng** hiện có: chỉ listing qua cổng được ghi; listing bị chặn được liệt kê trong báo cáo, không có trong file. Quyền `canExport`. Trạng thái "Đã xuất", `exported_hash`, nhật ký như
  xuất thường. Etsy không có file template: `listings/` là CSV các trường chuẩn.
- **Báo cáo an toàn:** trạng thái rà, số lỗi và cảnh báo, trademark đã kiểm hay chưa và với catalog nào, khớp watchlist, lý do mở cổng, trạng thái đọc chữ từng ảnh, số phát hiện INFO. Giữ nguyên câu miễn trừ của
  ruleset. **Không bao giờ ghi một listing là "an toàn"**; phần chưa kiểm được ghi là chưa kiểm.
- Tên ảnh theo SKU đã làm sạch (không đường dẫn, ký tự cấm của Windows, tên dành riêng; trùng sau khi làm sạch thì thêm hậu tố, `manifest.csv` giữ SKU gốc). Ô CSV bắt đầu như công thức được thoát.
- Trần: 2.000 listing (như hôm nay) và tổng ảnh ≤ 500 MB; vượt thì **từ chối cả gói**, không cắt. Zip ghi ra file tạm riêng, không giữ trong bộ nhớ; link tải 10 phút cho đúng người xuất. Không đọc được một ảnh thì
  từ chối cả gói.

## 5. Đồng bộ ngược

### 5.1. Cột (V78, trên `workspace_listing`)

| Cột | Nghĩa |
| --- | --- |
| `marketplace_item_id` | mã listing trên sàn, đọc từ báo cáo |
| `store_account_name` | tên store như báo cáo ghi (có thể khác tên tài khoản trong kho) |
| `live_status` | `DRAFT`, `EXPORTED`, `LIVE`, `SUPPRESSED`; rỗng nghĩa là chưa biết |
| `live_status_at` | lúc trạng thái được ghi (cột phụ, thêm so với kế hoạch) |

`EXPORTED` do hệ thống ghi khi xuất. Khi chưa có adapter báo cáo, người có quyền sửa listing có thể nhập ba trường bằng tay. Một mã sàn được ánh xạ từ cột tùy chọn của template (ví dụ ASIN) cũng được nhập và xuất. `live_status` tách khỏi `status`: `status` (luồng việc: Nháp, duyệt, xuất) **không đổi**, báo cáo không tự đổi nó, lệch nhau thì hiện cho người dùng (Đã quyết 9).

### 5.2. Nạp báo cáo vào Periodic Re-audit

- Trang rà định kỳ nhận **file báo cáo listing của sàn** (CSV/TSV người dùng tự tải về). **Chỉ đọc:** không gọi sàn, không ghi gì lên sàn.
- Chỉ nhận file mà một **input adapter** nhận ra từ dòng tiêu đề (ADR-035). Adapter hiện có (`etsy-listings-export`, `amazon-flat-file`) **không khai cột mã sàn hay trạng thái**; cần adapter mới viết từ **báo cáo
  thật**; chưa có báo cáo thật thì chưa viết adapter nạp báo cáo (Đã quyết 8). Không bao giờ ánh xạ một cột chưa thấy trong file.
- Khớp theo (tài khoản đã chọn, SKU). Có **bước xem trước rồi xác nhận**. SKU không khớp được liệt kê, không tạo mới; SKU lặp trong file không được áp; **listing vắng mặt trong báo cáo không đổi** (vắng không phải bị chặn).
- Chỉ ghi bốn cột trên, không ghi nội dung; không tăng `version`; một dòng lịch sử loại `SYNC` (migration nới `CHECK`). Quyền `IMPORT` trên tài khoản.
- Trần đồng bộ: 10.000 dòng, 20 MB. Phần chạy kiểm của rà định kỳ giữ trần hiện có (200 dòng, 1 MiB) và vẫn **không lưu chữ của file**.

## 6. Lộ trình ba tuần

Một người duy trì cùng agent làm **tuần tự** theo thứ tự ưu tiên của bản cắt gọn (Đã quyết 10). Tên tuần chỉ thứ tự ưu tiên; R2 và adapter nạp báo cáo sàn làm sau.

| Tuần | Việc | Công ước tính của phạm vi đầy đủ (ngày công, ±40%) |
| --- | --- | --- |
| **1** | `ai-sidecar` (ADR-081); giảm nhiễu (từ điển từ thông dụng và ruleset mới); watchlist chặn cứng; **round-trip 3–5 template mẫu** (`workspace roundtrip`); cổng `OcrReader` và đo OCR trên 30 ảnh | sidecar 6–9; giảm nhiễu 7–10; watchlist 1; round-trip 2–4; OCR 2–3 → **18–27** |
| **2** | Workbench lõi (ADR-081); kho ảnh cục bộ; chữ trên ảnh (OCR) trong panel | Workbench và kho ảnh (gồm R2) 29–40; panel OCR 1–2 → **30–42** |
| **3** | chống trùng pgvector; xuất zip; cột đồng bộ ngược | 6–9; 5–8; đồng bộ ngược (gồm adapter) 6–9 → **17–26** |
| **Làm sau** | R2; adapter nạp báo cáo sàn | chưa ước tính riêng |
| **Tổng** | | **65–95** (ADR-081: 35–49; ADR-082: 30–46) |

Các con số công là của phạm vi đầy đủ, **chưa tách lại** cho bản cắt gọn, và tính cho một người không có agent. Ba tuần là 15 ngày làm việc, còn phạm vi đầy đủ cần khoảng 13–19 tuần cho một người. Agent rút ngắn được
bao nhiêu **chưa đo**, nên không cam kết mốc ba tuần.

Phụ thuộc ngoài mã: template và báo cáo sàn dùng **file mẫu hư cấu** cho tới khi sếp duyệt dự án (Đã quyết 8); bucket và token R2 (làm sau, không chặn vì có thư mục cục bộ). File thật không commit.

## Rủi ro

1. **Bỏ sót nhãn thật** do giảm nhiễu (mục 1.4): rủi ro lớn nhất của ADR.
2. **OCR sai hoặc sót** trên chữ trang trí tạo cảm giác an toàn giả; chưa đo.
3. **Ngưỡng 78%** có thể quá rộng hoặc quá chặt tuỳ model; POD cùng khuôn sinh báo thừa.
4. **Rò rỉ giữa project** qua câu "có listing giống ở project khác".
5. **Cột vector trên bảng listing** làm bảng phình khi cập nhật nhiều; theo dõi kích thước và autovacuum.
6. **Zip lớn** tốn đĩa; ổ nhỏ có thể đầy.
7. **Báo cáo của sàn đổi cột** làm adapter không nhận; từ chối file thay vì đoán.
8. **Lịch ba tuần** không khớp khối lượng.

## Đã quyết (2026-12-03)

1. **Nguồn danh sách từ:** SCOWL (giấy phép kiểu MIT, tương thích BSD), ghim revision và SHA-256. Chọn mức kích thước cho ra 5.000–10.000 từ (đếm khi nạp, **chưa kiểm**).
2. **"Từ thông dụng" và "Nice Class":** chỉ hạ xuống INFO khi đủ **cả hai**: từ thông dụng, và ngoài Nice Class của listing (mục 1.2). Các điều kiện khác của mục 1.2 vẫn áp.
3. **Nice Class của listing** ("nhóm hàng" là Nice Class 1–45, không phải mã product type):
   - Thứ tự: product type của listing có trong bảng ánh xạ của `2026-12b`; không có hoặc chưa ánh xạ thì Nice Class mặc định của project; không có cả hai thì không xác định, giữ mức. Panel ghi nguồn.
   - Nice Class từ cả hai nguồn dùng cho điều kiện 3 **và** việc hạ một bậc ngoài nhóm Nice của ADR-009; không hạ ở trường `brand`, `shop_name`, không hạ khớp watchlist.
   - Mặc định lưu trong bảng có sẵn `workspace_project_setting` (V63), khoá `trademark.default-nice-classes`, kiểu `STRING`, danh sách số 1–45 không trùng, rỗng là chưa đặt; không tạo bảng hay cột mới.
   - LEAD và OWNER sửa, qua `MANAGE_RULE_PROFILE` với đường lưu riêng. Mỗi lần đổi ghi một dòng nhật ký giá trị cũ → mới, người sửa, thời điểm; lịch sử đầy đủ để sau.
   - Nice Class đã xác định vào fingerprint của trademark check và mặc định của project vào ngữ cảnh rà, để đổi setting thì kết quả được rà lại thật.
   - Trong kho listing, phát hiện bị hạ từ `MEDIUM` xuống `LOW` chỉ vì ngoài Nice Class được giữ ở mức INFO, không biến mất.
4. **`protected_words`:** người duy trì soạn bản đầu từ danh sách phát hiện bị hạ ở bước đo; LEAD đề nghị bổ sung; mỗi thay đổi là một phiên bản ruleset mới.
5. **Chữ trên ảnh:** bản đầu chưa vào cổng và cảnh báo.
6. **Câu "có listing giống ở project khác":** chỉ cho nội dung đã lưu, chỉ trả lời có hay không, không nêu project.
7. **Ngưỡng 78%:** là mặc định trong cấu hình; đo trên ≥ 200 cặp hư cấu có nhãn trước khi cho seller dùng.
8. **Template và báo cáo sàn:** dùng file mẫu hư cấu cho tới khi sếp duyệt dự án. File thật không commit. Chưa có báo cáo thật thì chưa viết adapter nạp báo cáo.
9. **`live_status` và `status`:** tách như mục 5.1; báo cáo không tự đổi trạng thái luồng việc; lệch nhau thì hiện cho người dùng.
10. **Nhân lực và thứ tự:** một người duy trì cùng agent, làm tuần tự theo thứ tự ưu tiên của bản cắt gọn (mục 6). Tuần 1: sidecar, giảm nhiễu, watchlist, round-trip, đo OCR. Tuần 2: Workbench lõi, kho ảnh cục bộ,
    OCR trên panel. Tuần 3: chống trùng, xuất zip, cột đồng bộ ngược. R2 và adapter nạp báo cáo sàn làm sau.

## Chưa quyết

Không còn câu mở nào.

## Ngoài phạm vi lần này

Kết nối hoặc đẩy file tới VPS hay sàn; API của sàn; tự đổi nội dung listing; so ảnh giống nhau, nhận logo và nhãn hình; so với listing của công ty khác hay trên sàn; SEO và giá.

## Chưa làm / chưa xác minh

- Chưa triển khai các mục 1–4 của ADR này. Chưa đo: tỉ lệ báo nhầm trước và sau, số từ theo mức SCOWL, độ chính xác và thời gian OCR, ngưỡng giống, dung lượng chỉ mục, thời gian tạo zip.
- Đã có cổng `MarketplaceReportAdapter` và điểm đăng ký/chọn adapter theo tiêu đề. Còn thiếu adapter từ báo cáo thật, màn hình xem trước/xác nhận và luồng áp kết quả.
- Chưa có file báo cáo listing thật và template thật; round-trip trên file mẫu hư cấu **không** chứng minh template thật đi qua được.
- Nice Class của listing (mục 1.2): đã thiết kế, chưa có mã, test ở mục 1.6 chưa viết. Chưa soạn bảng ánh xạ product type sang Nice Class.
- Chưa thiết kế: trang đặt Nice Class mặc định; cảnh báo và e-mail xử lý ra sao khi đổi giá trị làm một phát hiện từ INFO trở lại mức cũ (hoặc ngược lại).
- Chưa đo: thời gian và quota của lượt rà lại một project lớn; số phát hiện bị hạ một bậc trên catalog thật.
- Nhật ký đổi setting chỉ là log ứng dụng: không xem được trên console và giữ theo thời hạn của log. Lịch sử đầy đủ để sau.
- Giấy phép SCOWL đọc từ README của kho ngày 2026-12-03; điều khoản chi tiết cần người duy trì đọc trước khi nạp.
