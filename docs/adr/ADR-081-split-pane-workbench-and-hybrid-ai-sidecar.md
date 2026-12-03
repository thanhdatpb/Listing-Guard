# ADR-081 — Split-Pane Workbench và kiến trúc lai Java + Python AI Sidecar

- Trạng thái: **Đã duyệt (2026-12-03).** Viết lại ngày 2026-12-03 theo quyết định của anh Đạt: bám "Kế hoạch v3". Các câu mở của bản nháp được trả lời ở mục "Đã quyết (2026-12-03)". Chưa có mã.
- Liên quan: [ADR-008](ADR-008-image-compliance-checker.md) (ảnh), [ADR-012](ADR-012-api-embedding-provider.md) (`EmbeddingProvider`), [ADR-014](ADR-014-listing-workspace.md) (gợi ý sửa),
  [ADR-028](ADR-028-console-localization.md) (hai ngôn ngữ), [ADR-040](ADR-040-console-visual-identity-and-design-system.md) (token), [ADR-059](ADR-059-listing-workspace.md) (kho listing),
  [ADR-065](ADR-065-console-ui-foundation-and-performance-budget.md) (component, ngân sách), [ADR-066](ADR-066-projects-brands-and-project-roles.md) (`ProjectAccess`),
  [ADR-068](ADR-068-unified-workspace-listing-page-and-shared-editing-parts.md) (trang listing hợp nhất, `DraftChecker`), [ADR-069](ADR-069-amazon-product-families.md) (bộ), [ADR-072](ADR-072-listing-review-workflow.md),
  [ADR-077](ADR-077-project-trademark-alerts.md) (báo nhầm), [ADR-080](ADR-080-role-based-console-and-app-api-ready-frontend.md) (view model, `/app-api`).
  ADR-082 (giảm nhiễu, OCR, chống trùng, xuất VPS, đồng bộ ngược) được viết song song và duyệt cùng ngày.
- Phạm vi: **chỉ thiết kế.** Kiến trúc lai, kho ảnh, màn Split-Pane Workbench. Không đổi `/api/v1`, SDK, MCP, OpenAPI công khai, luật quyền.
- Số: **081**, trống trên `origin/main` (`aca865b1`) và các nhánh `origin/*` (quét 2026-12-03). Migration dự kiến **V75** (kho ảnh); V73 dành cho PR1b/ADR-078, V74 cho ADR-079; kiểm lại khi viết mã.

## Bối cảnh

Kế hoạch v3: seller làm việc cả ngày trên một màn ba cột (danh sách SKU, soạn, kiểm), thấy chữ vi phạm tô sáng khi đang gõ; hệ thống đọc được chữ trên ảnh thiết kế và tìm listing trùng nội bộ.

Đã có trong repo và được dùng lại: `ListingEditor.save` (khoá tài khoản, khoá `version`, lịch sử); `DraftChecker`/`ListingAuditor.evaluate` (kiểm chữ chưa lưu, **không ghi DB**); `DraftCheckLimiter`
(20 lượt mỗi phút mỗi người); `WorkspaceAccess`/`ProjectAccess`; panel và component của ADR-065/068; `WorkspaceHighlights` (làm phẳng đoạn chồng nhau); htmx 2.0.4 nạp bằng WebJar
(`ConsoleVendorResources`, không CDN); PostgreSQL 16 với pg_trgm và pgvector.

Số đo hôm nay của trang listing ADR-068 ([deploy-readiness](../deploy-readiness.md)): JavaScript 28 KB nén, 15/15 câu SQL khi mở từ danh sách, `DraftChecker` p95 202 ms cho một listing
(đo **service**, 50.000 nhãn tổng hợp). `POST …/check` qua HTTP **chưa đo**.

## Điều ADR này thay đổi so với quyết định trước

Ghi rõ để khi viết mã, `CLAUDE.md` và `docs/agent/conventions.md` được người duy trì cập nhật cùng PR.

| Quy tắc hiện có | Thay đổi |
| --- | --- |
| Một ứng dụng Java; không dịch vụ Python | thêm container `ai-sidecar` (tuỳ chọn) |
| Console: Thymeleaf + htmx, không framework JS (CLAUDE.md, ADR-065) | trang Workbench dùng thêm **Alpine.js** |
| Trang mới ghép từ thư viện component; CSS riêng của trang tối thiểu (ADR-065) | Workbench có fragment, sheet và class tiện ích riêng |
| JavaScript ≤ 30 KB, ≤ 15 câu SQL mỗi trang (ADR-065) | ngoại lệ ở mục 3 |
| Không lưu byte ảnh (ADR-008) | **kho listing** được lưu ảnh mockup/design; `/api/v1/image-checks` không đổi |
| Mỗi màn mới có endpoint `/app-api` (ADR-080 quy tắc 2) | Workbench làm view model trước, `/app-api` làm sau |
| Trang listing ADR-068 là nơi soạn | khi cờ bật, Workbench là màn làm việc chính |

Giữ nguyên: dữ liệu theo `client_id`; chữ listing và dữ liệu người mua không vào log; chữ trong template và script là khoá `messages` hai ngôn ngữ (ADR-028); tô sáng dùng vị trí do server trả, JavaScript
không tự dò từ khoá; không quy tắc nghiệp vụ trong JavaScript (ADR-080 quy tắc 3); không tự sửa listing, không ghi gì lên sàn.

## Quyết định

## 1. Kiến trúc lai

### 1.1. Vai trò

- **Java/Spring Boot là Core Orchestrator:** quyền, dữ liệu, rule, trademark scan, cổng, xuất file, lịch. Mọi quyết định nghiệp vụ ở Java.
- **`ai-sidecar` (Python, FastAPI)** chỉ làm hai việc tính toán, không trạng thái, không đọc ghi database, không biết client là ai:

| Endpoint | Vào | Ra |
| --- | --- | --- |
| `POST /internal/ocr` (PaddleOCR) | một ảnh (multipart) | `{engine, model, lines[{text, confidence, box}]}` |
| `POST /internal/embed` (SentenceTransformers) | `{texts[]}` | `{model, dims: 384, vectors[]}` |
| `GET /health` | | `{ocr{ready, model}, embed{ready, model}}` |

- **PostgreSQL 16** (pg_trgm + pgvector) là kho tìm kiếm và vector duy nhất. **Không thêm Elasticsearch hay Milvus.**

### 1.2. Triển khai

- Thư mục `ai-sidecar/` (mã Python, `Dockerfile`, danh sách gói khoá phiên bản, test), không phải module Maven.
- Trong `docker-compose.yml`: dịch vụ `ai-sidecar` thuộc **profile `ai`**. `docker compose up` thường **không** khởi động nó, nên demo không phải tải model. Bật bằng `docker compose --profile ai up -d`.
- **Chỉ mạng nội bộ compose:** `expose`, không `ports`. Muốn chạy API ngoài container khi phát triển thì dùng file override riêng của máy đó, mở ở `127.0.0.1`.
- Model và phiên bản gói được **ghim** (revision của model, không `latest`). Lúc chạy sidecar không gọi ra ngoài (chế độ offline của thư viện model).
- Model đã ghim được đóng vào image; đích image ≤ 4 GB và `mem_limit` mặc định 3 GB (**chưa đo**); vượt thì chuyển sang volume tải bằng job (Đã quyết 2). Kiến trúc đích là amd64 (Đã quyết 3). Compose sản xuất, `deploy/env.prod.example`, bảng cấu hình trong `deploy-readiness.md` và job CI (test Python, `docker build`) được thêm cùng PR.

### 1.3. Phía Java

- `listing-guard.ai.sidecar.base-url` rỗng (mặc định) nghĩa là **tắt**. Client HTTP của JDK, Jackson 2; hạn: kết nối 2 s, embed 10 s, OCR 30 s; không thử lại trong request của người dùng.
- **Sidecar tắt, chưa sẵn sàng hay lỗi thì tính năng tắt, không lỗi:** nút đọc chữ và tab trùng hiện "Chưa bật" hoặc "Chưa sẵn sàng"; soạn, kiểm, lưu, xuất chạy như cũ; không trang nào trả 5xx vì sidecar.
  "Chưa chạy được" không bao giờ hiện như "sạch" hay "không trùng".
- Embedding của sidecar là `SidecarEmbeddingProvider implements EmbeddingProvider` (`modelId()` = `sidecar:<model>@<revision>:384`), **một bean riêng**. Provider của corpus chính sách (768 chiều, ADR-012) không đổi.
- Giới hạn đầu vào được kiểm ở **cả hai** phía. Không bên nào log chữ, ảnh hay vector. Chữ và ảnh chỉ đi trong mạng nội bộ.
- Test dùng sidecar giả (`HttpServer` của JDK, dữ liệu hư cấu); không test Java nào tải model.

### 1.4. Kho ảnh mockup và design

- Cổng `AssetStore`, hai cách cài: **thư mục cục bộ** (mặc định khi chưa có khoá) và **Cloudflare R2 qua S3 API** khi có đủ endpoint, bucket, access key, secret. Khoá chỉ đến từ biến môi trường, không vào log,
  lỗi, database hay `toString`. Thư mục cục bộ làm trước; bản R2 làm sau khi người duy trì có bucket và token (Đã quyết 4).
- Bucket **riêng tư**, không URL công khai: ảnh được phát qua ứng dụng sau khi kiểm quyền (`no-store`). Tên đối tượng là `<client_id>/<listing_id>/<asset_id>`, không chứa SKU hay tên file.
- Bảng mới **`workspace_listing_asset`** (V75, chỉ thêm): `id`, `client_id`, `listing_id` (khoá ngoại ghép với `workspace_listing`), `kind` (MOCKUP, DESIGN), `storage` (LOCAL, S3), `object_key`, `sha256`,
  `mime`, `bytes`, `width`, `height`, `position`, `ocr_status`, `ocr_engine`, `ocr_text`, `created_by`, `created_at`, `deleted_at`. Có trong `WorkspaceDataCommands.TABLES`; `workspace purge` xoá cả đối tượng.
- An toàn nhận ảnh theo ADR-008: định dạng theo nội dung (JPEG, PNG), ≤ 10 MB, ≤ 25 megapixel kiểm trước khi giải mã, đồng thời có chặn, thư mục tạm riêng. Không log tên file.
- Thư mục cục bộ **không nằm trong `pg_dump`**: script sao lưu và khôi phục phải gồm nó trước khi bật.
- Khi dùng R2, ảnh của client rời máy chủ sang bên thứ ba: người vận hành quyết bằng việc cấu hình khoá; tài liệu nói rõ.

## 2. Split-Pane Workbench

### 2.1. Trang và cờ

- Trang mới **`/console/workbench`**: SSR (Thymeleaf) + htmx + Alpine.js.
- Cờ `listing-guard.workspace.workbench.enabled` (mặc định `false`; cần workspace, console và rà nền). **Tắt:** mọi đường `/console/workbench/**` là 404, không bean mới, trang ADR-068 và danh sách **từng byte như cũ**
  (golden chụp từ `main` trước khi đổi mã).
- **Bật:** Workbench là màn làm việc chính: liên kết listing ở danh sách, Việc cần làm, tìm nhanh và Trước/Tiếp trỏ tới `/console/workbench/{id}`. Trang ADR-068 `/console/workspace/listings/{id}` **vẫn còn**
  cho phần Workbench chưa có (lịch sử, trạng thái, duyệt ADR-072, nhân bản, Copy Etsy, xuất); đầu trang Workbench có liên kết "Trang chi tiết".

### 2.2. Bố cục

Cao đúng `100vh`; **thanh trên 48px** (về danh sách, SKU, trạng thái lưu, Lưu, Kiểm thử, ngôn ngữ, tài khoản); dưới là CSS Grid **`240px | 1fr | 380px`**, **ba cột cuộn độc lập**.

| Cột | Fragment | Nội dung |
| --- | --- | --- |
| trái 240px | `sku-sidebar` | tìm nhanh; hàng SKU có chấm mức rủi ro (hình + chữ), tiêu đề rút gọn; cùng bộ nếu có, không thì cùng tài khoản và bộ lọc hiện tại của danh sách; cửa sổ 25 trước, 25 sau |
| giữa `1fr` | `editor-pane` | ô soạn theo cột template, bộ đếm theo giới hạn của ruleset, ảnh của listing và nút đọc chữ |
| phải 380px | `audit-panel` | cổng; tab "Phát hiện" và "Trùng nội bộ" (ADR-082) |

Màn nhỏ: dưới 1100px cột trái thành ngăn kéo; dưới 800px cột phải xuống dưới và trang cuộn một cột. Banner demo vẫn hiện. Ngưỡng được xác nhận bằng ảnh chụp ở 1440, 1280, 1024, 390px.

### 2.3. File

- `templates/console/workbench/index.html` và fragment `sku-sidebar`, `editor-pane`, `audit-panel`, `switch-oob` trong cùng thư mục. Component có sẵn (`findingsPanel`, `fieldFindings`, `statusChip`,
  `dialogBox`, `drawerPanel`, `toast`, `emptyState`) được dùng lại, không viết lại.
- `static/console/css/workbench.css`: khai trong lớp **`layout`** (lưới, thanh trên, cột) và **`components`** (Backdrop Highlight `.hl-backdrop`, `.hl-textarea`, `.mark-high`, `.mark-warn`; class tiện ích dùng trong
  template). Class tiện ích viết tay, **không** thêm Tailwind hay công cụ build; test đòi mọi class trong template của Workbench có trong sheet và sheet không có class thừa. **Màu chỉ lấy token console**
  (`ConsolePageCssTest`, `ConsoleContrastTest`, sáng và tối).
- `static/console/js/workbench-editor.js`: ES module nhỏ, `?v=${assetVersion}`.
- **Alpine.js nạp bằng WebJar** như htmx (`ConsoleVendorResources`, phiên bản ghim trong `api/pom.xml`, test giữ phiên bản), **không CDN**.

### 2.4. Phân vai htmx, Alpine, server

- htmx: lấy và gửi fragment. Alpine: **chỉ trạng thái giao diện** (chưa lưu, tab, ngăn kéo, vẽ lớp nền). Server: mọi quyền, mức, thứ tự, nhóm, vị trí, giới hạn.
- **Quy tắc an toàn của Alpine:** biểu thức trong thuộc tính `x-*` là mã chạy được, nên **không bao giờ** đưa chữ listing hay chữ người dùng vào `x-*` (kể cả qua `th:attr`); dữ liệu đi qua `data-*` hoặc nút văn bản;
  cấm `x-html`. Component đăng ký bằng `Alpine.data` trong module. Một test quét template giữ các điều này, và `ConsoleTextInTemplatesTest` cấm câu chữ trong `x-text`.
- Không để chữ listing trong bộ nhớ trình duyệt: htmx của trang đặt `historyCacheSize: 0`, `refreshOnHistoryMiss: true`; Alpine không dùng plugin lưu xuống máy.

### 2.5. `WorkbenchController`

| Đường | Làm gì | Ghi DB |
| --- | --- | --- |
| `GET /console/workbench/{id}` | cả trang, ba cột | không |
| `GET /console/workbench/{id}/panes` | `switch-oob`: cột giữa và phải của SKU khác, đổi ngoài luồng, đẩy địa chỉ `/console/workbench/{id}`; không phải htmx thì 302 về trang đầy đủ | không |
| `GET /console/workbench/sidebar` | `sku-sidebar` (`listing`, `q`, `before`, `after`) | không |
| `POST /console/workbench/live-check` | kiểm chữ đang gõ | **không** |
| `POST /console/workbench/{id}/ocr` | nhận ảnh, lưu vào kho ảnh, đọc chữ, trả nhóm phát hiện (ADR-082) | ảnh và chữ đọc được |
| `POST /console/workbench/{id}/save` | lưu qua `ListingEditor.save` (`version`; xung đột là 409 kèm bảng khác biệt, chữ đã gõ giữ nguyên) | có |
| `POST /console/workbench/feedback/false-positive` | báo nhầm | phản hồi |
| `POST …/feedback/false-positive/{alertId}/confirm`, `…/reject` | LEAD hoặc OWNER trả lời yêu cầu | cảnh báo |

- Dòng cuối của bảng là phần bổ sung so với danh sách đường của kế hoạch, để luồng "seller gửi, LEAD xác nhận" chạy được trước khi có màn Cảnh báo (UI-3).
- **Quyền** qua `WorkspaceAccess`/`ProjectAccess`: không thấy là 404; thiếu quyền sửa là ô chỉ đọc và `POST` là 403. Mọi trang `no-store`, mọi `POST` có CSRF.
- **Dữ liệu lấy từ service** trả record view model (`api/app/workbench`: `WorkbenchScreen`, `WorkbenchView`, `SidebarView`, `AuditPanelView`; giá trị liệt kê là `Coded`, quyền là `can`/`actions`). Controller và
  template mỏng, để `/app-api` về sau chỉ là thêm đầu ra JSON.

### 2.6. Live-check

- Gửi khi **dừng gõ 600 ms** (`keyup`), thêm `paste`, `cut`, `change` để không sót thao tác bằng chuột. Không gửi khi nội dung không đổi hoặc bộ gõ đang ghép chữ (gõ tiếng Việt).
- **Dùng lại `DraftChecker`/`ListingAuditor.evaluate`:** cùng mức hiệu lực, watchlist, allowlist, phạm vi nội dung; không ghi check, audit, lịch sử, sự kiện, quota; không LLM judge.
- **Dùng lại `DraftCheckLimiter`** với `workbench.check-per-minute` = 60, khoảng cách tối thiểu 1 giây (Đã quyết 5). Một yêu cầu chạy một lúc, yêu cầu mới chờ và chỉ giữ cái cuối (`hx-sync="…:queue last"`). Gặp 429: dừng lượt tự động tới hết `Retry-After`, một dòng trạng
  thái, không mất chữ.
- Trả `audit-panel`, các dòng dưới ô và danh sách đoạn tô. Kết quả ghi "chưa lưu".

### 2.7. Tô sáng (Backdrop Highlight)

- `.hl-backdrop` (`aria-hidden`) nằm sau `.hl-textarea`, cùng phông, lề, đệm, cách xuống dòng; đồng bộ cuộn và kích thước. Ô nhập vẫn là phần tử form thật. Lớp nền dựng bằng nút văn bản và `<mark>`.
- **Server** đổi `matchStart`/`matchEnd` sang vị trí trong ô (UTF-16), làm phẳng đoạn chồng nhau (mức nặng thắng) và **chỉ trả đoạn khi chữ tại đó đúng bằng chữ đã khớp**. Không chứng minh được thì chỉ có
  dòng phát hiện dưới ô.
- `.mark-high` (ERROR, HIGH): nền `--danger-subtle`, gạch liền. `.mark-warn` (WARNING, MEDIUM): nền `--warning-subtle`, gạch lượn sóng. Không chỉ dựa vào màu. **INFO không tô**, chỉ có trong panel.
- Khi gõ, giữ đoạn nằm trước ký tự khác đầu tiên so với chữ đã kiểm, ẩn phần còn lại tới kết quả mới. Ô quá 20.000 ký tự không dựng lớp nền, chỉ có "Tới đoạn".
- Truy cập: danh sách phát hiện và dòng dưới ô (`aria-describedby`) là nguồn đọc được; một vùng `status` duy nhất đọc số phát hiện khi số đó đổi.

### 2.8. Đổi SKU và hành động

- Đổi SKU không tải lại trang. Đang có chữ chưa lưu thì `dialogBox` hỏi "Ở lại" hoặc "Bỏ thay đổi"; đóng tab và Back vẫn hỏi bằng `beforeunload`. Yêu cầu kiểm của listing cũ bị huỷ; câu trả lời mang id listing
  và bị bỏ nếu không khớp. Câu trả lời không phải 2xx (kể cả phiên hết) thành điều hướng cả trang.
- **Báo nhầm:** chỉ trên phát hiện đã lưu, đúng nội dung hiện tại. Luôn ghi phản hồi V65; có cảnh báo đang mở (`alerts.mode=project`) thì gửi thêm yêu cầu `AlertActions.ask` (lý do bắt buộc), panel hiện "Chờ xác
  nhận"; LEAD/OWNER xác nhận hoặc từ chối; người gửi không tự xác nhận. Không có cảnh báo thì chỉ ghi phản hồi và không nói "chờ xác nhận".
- **Áp gợi ý:** chỉ cho phát hiện của lần kiểm có `FixSuggestion` đã kiểm (ADR-014: hôm nay `title_length`, `tag_length`, `duplicate_tags`; trademark không bao giờ). Chỉ **điền vào ô**; seller phải bấm Lưu.

## 3. Ngân sách: ngoại lệ của Workbench so với ADR-065

Chỉ áp cho `/console/workbench/**`. Số đã đo được ghi "đo"; còn lại là **mục tiêu**.

| Chỉ tiêu | ADR-065 | Workbench |
| --- | --- | --- |
| JavaScript truyền đi (nén) | 30 KB | **≤ 55 KB**: htmx 17 KB (đo) + Alpine 3.17.5 19,4 KB (đo `gzip -9` trên `dist/cdn.min.js` của WebJar) + `workbench-editor.js` ≤ 10 KB + module dùng chung ≤ 8 KB |
| HTML trang đầy đủ | 150 KB | 150 KB (giữ) |
| Câu SQL `GET /{id}` | 15 | **≤ 21** (15 của trang listing + 6 của cột SKU, vì cả ba cột dựng phía server) |
| Câu SQL `…/panes` · `sidebar` · `live-check` | 15 | ≤ 15 · ≤ 6 · **≤ 10** |
| Câu SQL `ocr` · `false-positive` | 15 | ≤ 15 · ≤ 10; `save` giữ đường ghi hiện có, đo và ghi số |
| p95 `live-check`, một listing, qua HTTP | | **≤ 400 ms** |
| p95 `GET /{id}` · `panes` · `sidebar` (100.000 listing) | trang listing < 400 ms | < 600 · < 400 · < 200 ms |
| p95 `ocr` một ảnh | | < 8 s (CPU) |

Bản Alpine được chọn là bản chuẩn (Đã quyết 6). Nếu về sau đổi sang bản CSP (23,2 KB, đo cùng cách) thì trần JavaScript là 60 KB. Không N+1. Mỗi dòng SQL có test đếm; byte JavaScript có test. Đo `live-check` trên 100.000 listing, catalog tổng hợp 50.000 nhãn
và catalog thật nếu máy có, 1 và 15 người gõ đồng thời; ghi vào `deploy-readiness.md`. Kiểm cả bộ 66 dòng không thuộc mục tiêu 400 ms: chỉ chạy khi bấm nút và được đo riêng.

## Test

- Tắt cờ: golden, route 404. Sidecar tắt, chết, trả sai, quá hạn: trang không lỗi, trạng thái đúng chữ.
- View model theo vai trò và người ngoài project; ngân sách SQL; vị trí tô (khoảng trắng đầu, CR LF, NFC, cặp surrogate, bullet, tags trong một ô).
- Playwright: đổi SKU (địa chỉ, Back, không chữ listing trong bộ nhớ trình duyệt); tô đúng đoạn; không yêu cầu khi đang gõ liên tục, đúng một sau 600 ms; không mất chữ (hộp thoại, 409, 429, câu trả lời muộn);
  áp gợi ý không đổi `version`; axe ở ba chiều rộng.
- An toàn: quét thuộc tính `x-*`; ảnh của client khác là 404; khoá S3 không xuất hiện trong log.

## Ước lượng công

Ngày công một người, gồm test và tài liệu; **sai số khoảng ±40%, chưa đo**.

| Việc | Công |
| --- | --- |
| `ai-sidecar`: hai endpoint, health, compose, client Java, CI | 6–9 |
| Kho ảnh: `AssetStore` cục bộ và S3/R2, V75, an toàn nhận ảnh, sao lưu | 5–7 |
| Workbench: view model và controller | 4–5 |
| Lưới ba cột, template, `workbench.css`, Alpine WebJar | 4–5 |
| Đổi SKU, chưa lưu | 3–4 |
| Tô sáng | 4–6 |
| Live-check và đo | 2–3 |
| Lưu, đọc chữ trên trang, báo nhầm, áp gợi ý | 3–5 |
| Golden, Playwright, hai ngôn ngữ, tài liệu | 4–5 |
| **Tổng** | **35–49** |

Lộ trình ba tuần và đối chiếu nhân lực nằm ở ADR-082.

## Rủi ro

1. **Hai ngôn ngữ, hai chuỗi build:** thêm Python, gói nặng, bản vá; CI dài hơn. Sidecar giữ rất mỏng và tắt được.
2. **Tài nguyên:** PaddleOCR và SentenceTransformers cùng PostgreSQL trên máy 8 GB có thể hết bộ nhớ. Chưa đo.
3. **ARM64:** máy trong `deploy-readiness.md` là Oracle A1; sidecar làm cho amd64 trước và chưa được kiểm trên arm64 (Đã quyết 3).
4. **Alpine:** biểu thức trong HTML là bề mặt chèn mã; bản chuẩn cần `unsafe-eval` nếu về sau đặt CSP (console hôm nay không gửi header CSP).
5. **Lệch lớp nền và ô nhập** làm tô sai chỗ; mới nghĩ tới Chromium.
6. **Mất chữ khi đổi SKU** là lỗi nặng nhất của màn.
7. **Tải server** vì live-check 600 ms của 15–18 seller; bộ đếm giới hạn nằm trong bộ nhớ một tiến trình.
8. **Hai màn cùng sửa một listing:** cả hai ghi qua `ListingEditor.save` có khoá `version`.
9. **Ảnh trên R2** là dữ liệu client ở bên thứ ba.

## Đã quyết (2026-12-03)

1. **Model embedding 384 chiều:** `sentence-transformers/all-MiniLM-L6-v2` (Apache 2.0, 90,9 MB, cắt sau 256 word piece), ghim revision. Tuần 1 đo cùng `BAAI/bge-small-en-v1.5` (MIT, 133 MB, 512 token) trên bộ cặp
   của ADR-082; đổi sang `bge-small-en-v1.5` nếu bge hơn rõ.
2. **Image và RAM của sidecar:** model đã ghim được đóng vào image (chạy lại được, không cần mạng lúc chạy). Đích: image ≤ 4 GB, `mem_limit` 3 GB. Vượt thì chuyển sang volume tải bằng một job như `ollama-pull`.
   Kích thước và RAM **chưa đo**.
3. **Máy đích:** làm amd64 (VPS dự kiến là amd64). arm64 thử khi rảnh, không chặn việc nào. `deploy-readiness.md` mô tả Oracle A1 (ARM64, 12 GB); PyPI có wheel `aarch64` cho PaddlePaddle 3.2.x, nhưng PaddleOCR
   chạy trên ARM64 **chưa được kiểm**.
4. **Kho ảnh:** thư mục cục bộ làm trước. R2 làm sau khi người duy trì có bucket và token: bucket riêng tư, token chỉ có quyền trên bucket đó, đặt qua biến môi trường. Client S3: AWS SDK for Java 2.x, module `s3`
   (dependency mới), tắt chunked encoding theo hướng dẫn R2 của Cloudflare, thử trên bucket thật trước khi bật.
5. **Trần live-check:** `workbench.check-per-minute` = 60 trên cùng bộ đếm `DraftCheckLimiter`, khoảng cách tối thiểu 1 giây (trần 20 lượt mỗi phút hiện có buộc cách nhau 3 giây, trái với nhịp 600 ms).
   Chỉnh sau khi đo tải.
6. **Bản Alpine:** bản chuẩn (19,4 KB), component đăng ký bằng `Alpine.data`, không biểu thức phức tạp trong HTML, để đổi sang bản CSP rẻ khi đặt header CSP.
7. **Thành viên của bộ Amazon trong Workbench** (hôm nay chỉ ở trang bộ, ADR-069): mở được để soạn và kiểm nội dung từng SKU; trạng thái, người phụ trách, duyệt, xuất, thêm hoặc ngừng child vẫn ở trang bộ.

## Chưa quyết

Không còn câu mở nào từ bản nháp.

## Ngoài phạm vi lần này

Endpoint `/app-api` của Workbench (làm sau, theo ADR-080); lưới nhập kiểu sheet GRID-1; kết nối hoặc đẩy file tới VPS hay sàn; gọi API của sàn; tự sửa nội dung; so ảnh giống nhau và nhận logo.

## Chưa làm / chưa xác minh

Chưa có mã. Chưa đo: kích thước, RAM, thời gian của sidecar; p95 và số SQL của Workbench; byte của `workbench-editor.js`. Số đã kiểm ngày 2026-12-03: kích thước Alpine (WebJar `org.webjars.npm:alpinejs` 3.17.5 và
`alpinejs__csp` trên Maven Central); kích thước và giấy phép model (trang Hugging Face; số token của `bge-small` lấy từ `config.json`); wheel `aarch64` của PaddlePaddle (PyPI). Hành vi
`historyCacheSize`/`refreshOnHistoryMiss` chưa chạy thử trong repo. Chưa thử với seller thật.
