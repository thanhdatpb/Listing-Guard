# ADR-082 — Chống trùng nội bộ và chữ trên ảnh (OCR)

- Trạng thái: **Proposed (nháp, chờ duyệt).** Viết ngày 2026-12-03. Chưa có mã.
- Liên quan: [ADR-008](ADR-008-image-compliance-checker.md) (ảnh; nhận chữ trong ảnh đang hoãn), [ADR-009](ADR-009-trademark-risk-scanner.md) (scanner),
  [ADR-012](ADR-012-api-embedding-provider.md) (`EmbeddingProvider`), [ADR-046](ADR-046-catalog-distinctiveness-signals.md) (giữ nguyên mức), [ADR-059](ADR-059-listing-workspace.md) §1 (chữ kho không đi ra ngoài),
  [ADR-062](ADR-062-workspace-editor-and-cloning.md) (nhân bản), [ADR-065](ADR-065-console-ui-foundation-and-performance-budget.md), [ADR-066](ADR-066-projects-brands-and-project-roles.md) (quyền theo project),
  [ADR-068](ADR-068-unified-workspace-listing-page-and-shared-editing-parts.md), [ADR-069](ADR-069-amazon-product-families.md) (bộ), [ADR-080](ADR-080-role-based-console-and-app-api-ready-frontend.md).
  ADR-081 (workbench ba cột, chỗ đặt tab "Trùng nội bộ") là nháp song song, ở PR riêng.
- Phạm vi: **chỉ thiết kế.** Phần A: báo listing nội bộ có nội dung giống. Phần B: chọn cách (hoặc chưa) đọc chữ trên ảnh thiết kế. Không đổi `/api/v1`, SDK, MCP, ruleset, `analysisVersion`,
  OpenAPI công khai, cổng xuất, kết quả rà.
- Số: **082** (081 là ADR workbench), trống trên `origin/main` (`aca865b1`) và các nhánh `origin/*`, không có PR mở (quét 2026-12-03). Migration của phần A dự kiến **V75**
  (V73 dành cho PR1b/ADR-078, V74 cho ADR-079; kiểm lại khi viết mã).

## Bối cảnh

- Seller thường nhân bản listing rồi sửa; nhiều store của cùng công ty dễ có nội dung gần như nhau. Hôm nay chỉ có cảnh báo trùng **tiêu đề** của bản nhân bản (ADR-062 §5) và rule `clone_leftover_from_source`.
- Đã có: `EmbeddingProvider` (`none` mặc định, `api` Google, `ollama` `nomic-embed-text` 768 chiều, `hashing` cho test); pgvector với chỉ mục HNSW cosine ở `policy_chunk` (V3); pg_trgm với chỉ mục GIN trên
  `workspace_listing.title` (V62); `ProjectAccess`.
- Chưa có: chữ của listing kho chưa bao giờ được đưa vào embedding (ADR-059 §1: gửi đi đâu cần ADR riêng).
- Thiết kế POD thường có chữ trên ảnh; chữ đó hôm nay không được kiểm. `image-checker` không đọc chữ; ADR-008 ghi nhận dạng chữ, logo, watermark là **hoãn**.

## Đã chốt trước ADR này (không bàn lại)

- **Không** thêm Python sidecar cho embedding: dùng `EmbeddingProvider` có sẵn.
- **Không** hạ hàng loạt từ thông dụng xuống INFO (ADR-046; bỏ sót tốn hơn báo thừa).
- Màn mới theo ba quy tắc ADR-080; htmx, ES module nhỏ, thư viện component (ADR-065).

## Quyết định

## Phần A — Chống trùng nội bộ

### A1. Hành vi

- Khi soạn hoặc kiểm một listing, tab "Trùng nội bộ" báo **tối đa 5 listing giống nhất**: cùng client, **cùng sàn**, chưa xoá.
- **Không tính:** chính nó và các thành viên **cùng bộ** (child giống nhau là bình thường). Kết quả gộp theo bộ: một bộ chiếm một dòng, lấy thành viên giống nhất. Bản nhân bản **có** được tính (chưa sửa đủ là điều cần thấy).
- **Quyền:** chỉ listing người xem được `VIEW` theo `ProjectAccess` mới hiện (SKU, tiêu đề, tài khoản, project, mức giống). Nếu có listing đủ giống ở nơi người xem không thấy: **một câu duy nhất
  "Có listing giống ở project khác"**, không SKU, không tên project, không số lượng, không điểm. Giới hạn của câu này: Chưa quyết 1.
- **Chỉ là thông tin:** không phải phát hiện, không vào cổng, không tạo cảnh báo hay e-mail, không đổi kết quả rà, `analysisVersion` hay quota. Trang không gọi đó là vi phạm hay đạo văn.
- **Mức giống in bằng chữ:** "Giống hệt", "Gần nguyên văn", "Rất giống", "Khá giống"; kèm căn cứ (nội dung trùng hoàn toàn, tiêu đề, ý nghĩa).
- **Không nói "không có trùng" khi chưa biết.** Tab có trạng thái: `OFF` (chưa bật), `INCOMPLETE` (chỉ mục chưa đủ, kèm "đã lập n/m listing"; hoặc listing này chưa lập; hoặc provider lỗi), `COMPLETE`.

### A2. Dữ liệu (một bảng mới, chỉ thêm)

`workspace_listing_embedding`:

| Cột | Ghi chú |
| --- | --- |
| `listing_id`, `client_id` | khoá chính; khoá ngoại ghép `(listing_id, client_id) → workspace_listing ON DELETE CASCADE` |
| `marketplace` | chép từ tài khoản, để lọc trước |
| `model` | `EmbeddingProvider.modelId()` |
| `dims` | số chiều của provider khi tính |
| `source_hash` | `content_hash` của listing lúc tính: khác nghĩa là cần xem lại |
| `input_hash` | băm của đoạn văn đưa vào embedding và phiên bản cách dựng: bằng nhau nghĩa là "Giống hệt" |
| `embedding` | `vector(768)` |
| `updated_at` | |

- Chỉ mục: HNSW `vector_cosine_ops`; B-tree `(client_id, marketplace, input_hash)`.
- **Số chiều:** cả ba provider đang dùng được đều mặc định 768, nên cột là `vector(768)` (như `policy_chunk`). Provider khác 768 chiều thì tính năng tắt với một dòng log; đổi số chiều là migration mới (Chưa quyết 5).
- Chỉ so các hàng cùng `model`. Đổi model → hàng cũ không được dùng và được lập lại; trong lúc đó trạng thái `INCOMPLETE`.
- Vector dẫn xuất từ chữ listing nên được coi như dữ liệu kho: bảng nằm trong `WorkspaceDataCommands.TABLES` (`purge` xoá; `export` không ghi vector), `WorkspaceRulesTest` liệt kê migration.
- **Lọc cùng HNSW:** chỉ mục gần đúng lọc sau có thể trả thiếu dòng khi một client chỉ chiếm phần nhỏ. Dùng quét lặp `hnsw.iterative_scan` (pgvector ≥ 0.8.0; kiểm phiên bản lúc khởi động) và test trên dữ liệu nhiều client
  rằng top 5 bằng với quét chính xác.

### A3. Văn bản, ngưỡng, pg_trgm

- **Đoạn văn** (`dedup-text-1`): Amazon: tiêu đề + bullet (danh sách đã làm sạch) + search terms; Etsy: tiêu đề + tags (Chưa quyết 2 về mô tả). Chuẩn hoá: bỏ HTML, NFC, chữ thường, gộp khoảng trắng, bỏ tên brand
  của tài khoản; giữ số và cỡ. Trần 6.000 ký tự, cắt ở ranh giới từ và ghi là đã cắt (trang model của Ollama ghi cửa sổ 2K). Đây là đầu vào của embedding, không sửa dữ liệu listing.
- Cả hai phía dùng `Kind.DOCUMENT`: phép so là đối xứng, tiền tố tài liệu/truy vấn khác nhau của nomic sẽ làm lệch điểm.
- **pg_trgm** cho gần nguyên văn: `title % ?` trên chỉ mục V62, với `pg_trgm.similarity_threshold` đặt cục bộ trong giao dịch và `plan_cache_mode = force_custom_plan` (bài học đo của ADR-068 §8). Chạy ngay cả khi
  vector của chữ đang soạn chưa có.
- **Ngưỡng ban đầu, `unverified`**, trong file cấu hình có phiên bản (`dedup/dedup-2026-12.yaml`; sửa là file mới):

| Mức | Điều kiện |
| --- | --- |
| Giống hệt | `input_hash` bằng nhau |
| Gần nguyên văn | `similarity(title)` ≥ 0,80 |
| Rất giống | cosine similarity ≥ 0,93 |
| Khá giống | cosine similarity 0,88 đến dưới 0,93 |
| (không hiện) | còn lại |

  Thứ tự khi trộn: giống hệt, gần nguyên văn, rồi cosine giảm dần.
- **Đo lại trên dữ liệu demo trước khi bật:** bộ ít nhất 200 cặp hư cấu có nhãn (giống hệt; sửa nhẹ; cùng khuôn POD khác tên sản phẩm; cùng ngách chữ khác; không liên quan). Báo precision và recall theo ngưỡng, theo model.
  Đề xuất đích: precision ≥ 0,8 ở "Rất giống". Số chỉ lấy từ lần chạy thật. Listing POD cùng khuôn là nguồn báo thừa dự kiến.

### A4. Provider, riêng tư, cập nhật nền

- Tính năng chỉ bật khi đủ cả: cờ `listing-guard.workspace.dedup.enabled` (mặc định `false`); provider khác `none`; 768 chiều; và **provider được phép**:
  - `ollama` có host của `base-url` nằm trong `dedup.allowed-hosts` (mặc định `localhost`, `127.0.0.1`, `::1`, `ollama`): được phép;
  - `api` (gửi chữ ra ngoài): **bị từ chối** trừ khi `dedup.allow-external=true` (mặc định `false`). ADR này **không** duyệt việc gửi chữ kho ra ngoài; bật cờ đó cần quyết định của người duy trì và đọc điều khoản của nhà
    cung cấp (ADR-012 §6 ghi là chưa kiểm);
  - `hashing`: chỉ trong test (không có nghĩa ngữ nghĩa).
- **Tắt không phải lỗi:** không 503, lưu và kiểm như cũ, tab hiện "Chưa bật". Cờ tắt thì không đọc, không ghi bảng V75.
- **Ghim model** (quy tắc "không dùng alias trỏ bản mới nhất"): cấu hình triển khai dùng `nomic-embed-text:v1.5`, không dùng tên trần (trỏ `latest` trong khi `modelId()` không đổi). Ảnh `ollama/ollama` trong compose
  sản xuất cũng ghim phiên bản; hôm nay `docker-compose.prod.yml` chưa có dịch vụ `ollama`.
- **Cập nhật nền, không chặn lưu:** lưu listing không gọi provider. Một luồng worker (khoá advisory riêng) lấy listing thiếu hàng, `source_hash` khác `content_hash` hoặc model khác, theo lô 16, có nghỉ giữa các lô;
  sự kiện sau commit chỉ đánh thức nó. `input_hash` không đổi thì chỉ cập nhật `source_hash`. Lỗi thì lùi dần; khởi động lại thì tiếp tục từ dữ liệu.
- **Chữ đang soạn:** chỉ tính embedding khi người dùng mở tab hoặc bấm "Tìm trùng", **không** ở mỗi lần kiểm khi gõ. Hạn chờ 5 giây, tối đa 6 lượt mỗi phút mỗi người; vector của chữ chưa lưu không được lưu.
- Log chỉ có id, số lượng, thời gian: không chữ listing, không vector.

### A5. Màn hình, hiệu năng, dung lượng

- `DuplicatesScreen`/`DuplicatesView{state: Coded, indexed, total, items[{listingId, sku, title, account, project, band: Coded, basis: Coded}], hiddenElsewhere, can}`;
  `GET /console/workspace/listings/{id}/duplicates` (htmx khi mở tab) và `GET /app-api/listings/{id}/duplicates`; `POST` cùng đường cho chữ đang soạn (CSRF). Tab nằm ở cột phải của ADR-081; không có workbench thì
  là một khối dưới panel của trang ADR-068. Mục tiêu: ≤ 8 câu SQL; listing đã lưu p95 < 500 ms; chữ đang soạn < 3 s.
- **Dung lượng** (một vector chiếm `4 × 768 + 8 = 3.080` byte theo
  [README của pgvector](https://github.com/pgvector/pgvector/blob/master/README.md); các dòng khác là **ước tính, chưa đo**):

| | 10.000 listing | 100.000 listing |
| --- | --- | --- |
| Riêng vector | 31 MB | 308 MB |
| Bảng, gồm phần phụ (ước tính) | khoảng 40 MB | khoảng 400 MB |
| Chỉ mục HNSW (ước tính) | 40–80 MB | 0,4–0,8 GB |
| Tổng (ước tính) | 80–120 MB | 0,8–1,2 GB |

  Sao lưu có thể bỏ dữ liệu bảng này (dẫn xuất, lập lại được); quyết khi viết mã.
- **Ollama trên VPS 8 GB RAM** (ước tính, **chưa đo**): model tải về 274 MB
  ([trang model](https://ollama.com/library/nomic-embed-text)); RAM thường trú giả định 0,5–1 GB; một listing trên 2 vCPU giả định 0,1–1 giây.

| Lập chỉ mục lần đầu | 10.000 | 100.000 |
| --- | --- | --- |
| Ở 0,1 s mỗi listing | 17 phút | 2,8 giờ |
| Ở 1 s mỗi listing | 2,8 giờ | 28 giờ |

  `docker-compose.prod.yml` đặt mặc định postgres 4 GB và api 2 GB; thêm ollama 1,5 GB là 7,5 GB, **không còn chỗ** cho job nặng (`hf-convert`, `uspto-sync`: 3 GB). Trên máy 8 GB phải hạ trần postgres và không chạy lập
  chỉ mục cùng job nặng (Chưa quyết 4). Đo thật (thời gian mỗi listing, RAM, truy vấn ở 10.000 và 100.000, dựng HNSW) là một phần của bước A-3.

## Phần B — Chữ trên ảnh thiết kế (OCR)

### B1. So sánh ba phương án

**Chưa đo gì.** Ô ghi "ước tính" là giả định để lập kế hoạch, không phải số đo.

| Tiêu chí | (a) Tesseract gọi từ Java (tiến trình riêng hoặc tess4j) trong `image-checker` | (b) Container OCR riêng (PaddleOCR, HTTP nội bộ trong compose) | (c) Chưa làm, chờ sau pilot |
| --- | --- | --- | --- |
| Độ chính xác với chữ trang trí kiểu POD | dự kiến **kém** (engine thiên về chữ tài liệu: chữ cong, viết tay, loang là điểm yếu) | dự kiến khá hơn trên chữ trong cảnh; chưa kiểm với POD | không đọc; seller nhìn bằng mắt như hôm nay |
| Kích thước image | ước tính thêm 50–150 MB vào image api; dữ liệu `eng` bản fast 4,1 MB ([tessdata_fast](https://github.com/tesseract-ocr/tessdata_fast)) | image riêng, ước tính 1–3 GB; model nhận dạng mobile cỡ vài chục MB | 0 |
| RAM, CPU trên 8 GB | ước tính 100–400 MB khi đang đọc, 0 khi nghỉ | ước tính 0,5–1,5 GB thường trú | 0 |
| Thời gian mỗi ảnh (2 vCPU) | ước tính 1–5 s | ước tính 1–4 s | 0 |
| Giấy phép | Apache 2.0 ([Tesseract](https://github.com/tesseract-ocr/tesseract/blob/main/LICENSE), [tess4j](https://github.com/nguyenq/tess4j/blob/master/LICENSE)); thư viện phụ phải kiểm khi đóng gói | Apache 2.0 ([PaddleOCR](https://github.com/PaddlePaddle/PaddleOCR/blob/main/LICENSE)); giấy phép từng model phải kiểm | không có |
| Bảo trì | gói hệ điều hành trong `Dockerfile`; không thêm dịch vụ | thêm một dịch vụ Python: ghim phiên bản, healthcheck, vá lỗi, `arm64` phải kiểm | không có |
| Cô lập lỗi | tiến trình riêng: giết được khi quá hạn. tess4j (JNI): một lỗi native hạ cả API | cô lập sẵn | không áp dụng |

Nếu chọn (a) thì gọi **tiến trình riêng**, không tess4j, vì hạn giờ thật và cô lập bộ nhớ. (b) là một sidecar Python: quyết định "không thêm sidecar cho embedding" không cấm nó, nhưng chi phí bảo trì cùng loại.

### B2. Cách đo trước khi chọn (OCR-0)

- **30 ảnh mẫu hư cấu tự tạo**, 5 nhóm mỗi nhóm 6: chữ thẳng (có và không chân); chữ viết tay, script; chữ cong theo cung; chữ loang, viền, texture; chữ trên nền nhiều chi tiết hoặc tương phản thấp. Mỗi ảnh có đáp án;
  chữ dùng **nhãn hư cấu của catalog DEMO**. Không ảnh, không nhãn thật.
- **Đo:** tỉ lệ nhãn DEMO được scanner tìm ra từ chữ OCR (chỉ số chính, theo nhóm); tỉ lệ từ đúng; phát hiện thừa mỗi ảnh; thời gian p50/p95; RAM đỉnh; tăng kích thước image. Chạy trong container giới hạn 2 CPU,
  amd64 và arm64.
- **Cổng quyết định (đề xuất, Chưa quyết 6):** chọn (a) nếu tìm được ≥ 70% nhãn chung và ≥ 50% ở các nhóm trang trí, p95 ≤ 5 s, RAM đỉnh ≤ 500 MB; không thì (b) nếu ≥ 70% chung, RAM ≤ 1,5 GB và vừa ngân sách bộ nhớ
  của máy; không thì (c). 30 ảnh là mẫu nhỏ: đủ để loại một phương án quá kém, không đủ để hứa độ chính xác.

### B3. Luồng khi làm (a) hoặc (b)

1. Ở tab "Phát hiện", seller tải **một ảnh** lên lúc kiểm.
2. Giải mã theo biện pháp an toàn của ADR-008 ("Image input security"): xem định dạng và kích thước trước khi giải mã, semaphore và ngân sách bộ nhớ, thư mục tạm riêng. **Các biện pháp còn thiếu phải xong trước**: quy ước
  của repo cấm bật nhận ảnh cho người gọi chưa tin cậy khi chưa có.
3. OCR sau một cổng `ImageTextReader` (trong `image-checker`, không Spring); trả các dòng chữ và độ tin nếu engine có.
4. Chữ đi qua **cùng trademark scanner** của listing (cùng catalog, watchlist chung và của project, allowlist, mức hiệu lực), qua `TrademarkCheckService.evaluate`: không lưu, không trừ hạn mức, không LLM. Chữ đưa vào một
  trường chữ tự do mà ruleset đã quét; tầng ứng dụng gắn lại ô thành `image_ocr`, **nguồn hiển thị `IMAGE_OCR`**. `FindingSource`, ruleset, scanner và fingerprint không đổi.
5. Panel hiện nhóm "Chữ trên ảnh (OCR)" cùng chữ đã đọc để seller đối chiếu. **Giữ nguyên mức của scanner** (không hạ), ghi chú "đọc từ ảnh, có thể sai".
6. Chỉ là kết quả của lần kiểm: không vào lượt rà, cổng, cảnh báo hay thống kê; không có nút phản hồi; tải lại trang là mất. **Chưa lưu ảnh.**
7. Không đọc được chữ, độ tin thấp, quá hạn: trạng thái **chưa đủ**, câu "Không đọc được chữ, không có nghĩa là ảnh không có chữ". Không bao giờ hiện như sạch. Logo và nhãn hình không được nhận ra.

`POST /app-api/listings/{id}/image-text` (multipart, CSRF) trả cùng view model.

### B4. Giới hạn

| Giới hạn | Giá trị đề xuất |
| --- | --- |
| Định dạng | JPEG, PNG; xác định bằng nội dung, không bằng tên |
| Dung lượng | ≤ 10 MB (bằng `listing-guard.image.max-file-size`); đường multipart mới có mục trong bộ lọc giới hạn thân |
| Điểm ảnh | ≤ 25 megapixel; thu cạnh dài về ≤ 3.000 px trước khi đọc |
| Số ảnh | 1 mỗi yêu cầu |
| Tần suất | 5 mỗi phút mỗi người |
| Đồng thời | 1 lượt mỗi tiến trình; bận thì từ chối ngay (503 với `Retry-After`), không xếp hàng |
| Hạn giờ | 20 s, giết tiến trình |

**Không lưu, không log** byte ảnh, tên file, chữ OCR, đoạn trích; thông điệp lỗi không chứa chúng; câu trả lời `no-store`; file tạm chỉ ở thư mục riêng và bị xoá. Không gửi ảnh ra ngoài.

### B5. Đề xuất

**Đề xuất ban đầu: (c), chưa làm.** Lý do hiện có: chưa có số đo độ chính xác; chi phí an toàn khi nhận ảnh (4–6 ngày) phải trả trước bất kỳ giá trị nào; RAM trên máy 8 GB đã chật; chữ trang trí là chỗ khó nhất của OCR.
Đây **không** phải kết luận từ số đo. Khi pilot cho thấy chữ trên ảnh là rủi ro thật (đếm số vụ do seller hoặc LEAD báo), chạy OCR-0 và chọn theo cổng của B2; (c) giữ nguyên nếu số đo cho thấy chi phí lớn so với giá trị.

## Ước lượng công

Ngày công một người, gồm test và tài liệu; **sai số khoảng ±40%, chưa đo**.

| Bước | Nội dung | Công |
| --- | --- | --- |
| A-0 | bộ cặp hư cấu có nhãn, đo ngưỡng và model | 3–4 |
| A-1 | V75, dựng đoạn văn, bộ chặn provider, worker nền | 4–6 |
| A-2 | truy vấn, quyền, view model, tab, `/app-api` | 4–6 |
| A-3 | compose sản xuất cho Ollama, tài liệu vận hành, đo ở 10.000 và 100.000 | 2–3 |
| **Phần A** | | **13–19** |
| OCR-0 (khi quyết đo) | 30 ảnh, chạy (a) và (b), báo cáo | 2–4 |
| Nếu sau đó làm (a) | phần an toàn nhận ảnh còn thiếu (4–6); đọc chữ, panel, test (5–7) | thêm 9–13 |
| Nếu sau đó làm (b) | như (a) cộng dịch vụ, compose, vận hành | thêm 13–19 |
| **Phần B nếu giữ (c)** | | **0** |

## Rủi ro

1. **Báo thừa** do POD cùng khuôn làm seller bỏ qua tab: đo ở A-0, hiện mức bằng chữ, không chặn gì.
2. **Rò rỉ giữa project** qua câu "có listing giống ở project khác" (Chưa quyết 1).
3. **Lẫn dữ liệu client:** mọi câu lọc `client_id`; test hai client có nội dung giống hệt.
4. **Máy 8 GB hết bộ nhớ** khi Ollama chạy cùng job nặng.
5. **Đổi model âm thầm** làm điểm so vô nghĩa: ghim tag, so cùng `modelId()`.
6. **OCR cho cảm giác an toàn giả:** kết quả rỗng bị đọc thành sạch. Chặn bằng trạng thái và câu chữ ở B3.
7. **Bề mặt tấn công khi nhận ảnh** (bom giải nén, lỗi bộ giải mã native).

## Chưa quyết

1. **Câu "có listing giống ở project khác"** cho người xem biết một điều về project họ không thấy, và nếu áp cho chữ đang soạn thì có thể dò từng đoạn chữ (ADR-066 giữ kín cả việc project tồn tại).
   **Đề xuất:** chỉ cho **nội dung đã lưu**, chỉ từ mức "Rất giống" trở lên, chỉ có hoặc không, không nêu project; chữ đang soạn chỉ so trong phạm vi thấy được.
2. **Mô tả có vào đoạn văn không** (nhất là Etsy, không có bullet). **Đề xuất:** chưa; đo cả hai cách ở A-0.
3. **Provider riêng cho dedup?** Hôm nay một provider cho cả ứng dụng: triển khai dùng `api` cho corpus chính sách thì dedup tắt. **Đề xuất:** không thêm cấu hình thứ hai; triển khai muốn dedup thì dùng Ollama.
4. **Máy nào?** Yêu cầu nói VPS 8 GB; `docs/deploy-readiness.md` (ADR-019) mô tả Oracle A1 2 OCPU, 12 GB. **Đề xuất:** thiết kế cho 8 GB (postgres 3 GB, api 2 GB, ollama 1,5 GB, không lập chỉ mục cùng job nặng) và đo trên máy đích thật.
5. **Chỉ `vector(768)`.** **Đề xuất:** giữ; model khác số chiều là ADR và migration sau.
6. **Phương án OCR và cổng B2.** **Đề xuất:** (c) bây giờ; duyệt các ngưỡng của B2 trước khi chạy OCR-0 để không chỉnh ngưỡng theo kết quả.
7. **Ngưỡng của A3** chỉ chốt sau A-0. **Đề xuất:** không bật cho seller trước khi có số đo.

## Ngoài phạm vi lần này

Việc sau, mỗi việc cần ADR riêng (chưa đặt số):

- **Lưu ảnh thiết kế và R2** (hoặc kho đối tượng khác). Phần B không lưu ảnh.
- **Xuất zip kèm ảnh** theo store.
- **Nạp báo cáo của sàn** để cập nhật trạng thái listing.

Cũng không thuộc ADR này: so ảnh giống nhau, nhận logo và nhãn hình, so với listing trên sàn hoặc của công ty khác, tự sửa nội dung.

## Chưa làm / chưa xác minh

- Chưa có mã. Chưa đo: ngưỡng giống, thời gian và RAM của Ollama, dung lượng bảng và chỉ mục, độ chính xác, kích thước và thời gian của bất kỳ engine OCR nào.
- Chưa kiểm phiên bản pgvector trong image đang chạy; chưa kiểm giấy phép thư viện phụ của Tesseract và của từng model PaddleOCR; chưa kiểm giấy phép của model embedding trên trang chính thức.
- Số 274 MB và cửa sổ 2K đọc từ trang model của Ollama ngày 2026-12-03; 4.113.088 byte của `eng.traineddata` bản fast đọc từ kho `tessdata_fast` cùng ngày.
- Cỡ "vài chục MB" của model nhận dạng PP-OCR mobile là theo trang bên thứ ba, chưa kiểm trên kho chính thức.
