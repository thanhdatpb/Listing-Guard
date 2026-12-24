# ADR-068 — Unified workspace listing page and shared editing parts

- Trạng thái: Proposed
- Liên quan: ADR-034 (phản hồi finding), ADR-039 (rule nội bộ, câu hỏi mở 1), ADR-059 (kho listing), ADR-061 (rà nền, khoá phân tích), ADR-062 (trình soạn, lịch sử, 409), ADR-063 (cổng, xuất, Copy Etsy),
  ADR-064, ADR-065 (component, JS, ngân sách), ADR-066 (`ProjectAccess`), ADR-067 (hồ sơ rule, nguồn và mức hiệu lực, thống kê báo nhầm).
- Phạm vi: **UX-1** — một trang `/console/workspace/listings/{id}` cho cả xem và sửa (listing Etsy và listing Amazon không có parent), **kiểm thử trước khi lưu** (service dùng chung cho một hoặc
  nhiều listing), **panel phát hiện** dùng chung, **phản hồi Đúng / Báo nhầm / Không hữu ích** trên phát hiện của kho và đưa chúng vào thống kê của R-1, điều hướng Trước/Tiếp theo bộ lọc của danh sách.
  **Không** gồm: trang bộ Amazon (parent + child) dạng lưới (F-1), luồng duyệt (P-2), mẫu SKU (F-2). Không đổi `/api/v1`, SDK, MCP, ruleset, `analysisVersion` của `/checks`, OpenAPI.
- Số ADR và migration: 038 để dành, 066/V63 là P-1, 067/V64 là R-1 (đã merge); **068 và V65** là số trống tiếp theo trên `origin/main`. Đã kiểm `git ls-remote --heads origin` và
  `git diff --name-only origin/main...<nhánh>` của mọi nhánh còn mở, và không có PR mở: không nhánh nào thêm `ADR-068`… hay `V65`….

## Bối cảnh

Seller HappyC sẽ làm listing hằng ngày trong kho thay cho Google Sheet. Hôm nay trang chi tiết (chỉ đọc, có tô đỏ chữ bị phát hiện) và trang soạn tách rời: seller phải **lưu rồi mới thấy** chữ bị tô đỏ,
không có đường sang listing kế, và phát hiện của kho không có nút phản hồi, nên câu của seller *"ngoài trademark, cảnh báo phải đúng"* chưa có đường nào đi vào thống kê của R-1 (ADR-067 §8 chỉ đọc
`finding_verdict`, mà bảng đó gắn theo `check_id` của một kết quả kiểm lưu có hạn; finding của kho không có `check_id`). Amazon quản lý theo **bộ** (parent + 2–65 child): trang bộ là việc của F-1, nên PR này
dựng sẵn các phần dùng chung (kiểm thử nhiều listing một lần, panel phát hiện) để F-1 chỉ ghép lại.

## Quyết định

### 1. Cờ và nguyên tắc "tắt là như cũ"

`listing-guard.workspace.listing-page.enabled` (mặc định `false`; cần `listing-guard.workspace.enabled` và console). **Tắt thì: `/console/workspace/listings/{id}` là trang chi tiết cũ, `…/edit` là trang soạn cũ,
không route mới nào tồn tại (404), danh sách không thêm query vào liên kết, V65 không được đọc hay ghi, và HTML của mọi trang hiện có không đổi byte.** Cờ độc lập với chế độ console (`classic` hay `workspace`): các test chạy ở cả hai.
Bằng chứng: file golden `ConsoleClassic*GoldenTest`, bộ test kho chạy với cờ tắt, và `ListingPageDisabledIntegrationTest` (route mới 404, trang cũ còn, bảng V65 rỗng). Cờ phụ:
`listing-page.check-per-minute` (mặc định 20; giới hạn tần suất của "Kiểm thử" theo người dùng), `listing-page.option-header-pattern` (mục 7).

### 2. Một trang cho xem và sửa; trang nào còn giữ nguyên

- **Áp dụng cho**: mọi listing Etsy và listing Amazon **không có parent** (role `STANDALONE`). **Giữ trang hiện tại** (detail chỉ đọc + `…/edit`) cho listing Amazon là `PARENT` hoặc `CHILD`: F-1 sẽ chuyển chúng sang
  trang bộ. Hàm quyết định là `ConsoleWorkspaceListingController.eligible(listing, account)`, một chỗ duy nhất; F-1 đổi nó.
- `GET …/edit` của listing đủ điều kiện **chuyển hướng (302)** tới trang mới, giữ nguyên query, và chuyển tiếp thông báo flash (một lần chuyển hướng thứ hai làm mất flash nếu không chép lại).
  Chỗ cũ trả về `…/edit` sau khi lưu, khôi phục hay đưa về Nháp vẫn đúng nhờ chuyển hướng này.
- **Lưu** là `POST /console/workspace/listings/{id}` qua **`ListingEditor.save`** (khoá tài khoản, khoá lạc quan theo `version`, lịch sử `EDIT`, sự kiện `ListingSaved` trong giao dịch) và sửa theo **cột template**
  (`v.<khoá cột>`), không bao giờ sửa ngược từ `fields`. Xung đột phiên bản là **HTTP 409** và trang hiện bảng từng cột có khác biệt (*lúc bạn mở / bạn đã nhập / đang lưu*, đọc từ lịch sử) bằng
  `diffViewer` của ADR-065, đúng như ADR-062 §2; chữ đã gõ không bị mất. Lưu không đổi gì thì không ghi gì (ADR-062 §1).
- Sau khi lưu trang giữ **vị trí cuộn và ô đang chọn** (mục 4c).

### 3. Quyền (qua `WorkspaceAccess`/`ProjectAccess`, không viết lại luật)

| Người xem | Ô sửa | Nút |
| --- | --- | --- |
| có `EDIT` (LEAD, OWNER, SELLER với listing mình hoặc `member-edit-scope=all`) | sửa được ngay | Lưu, Kiểm thử, Chuyển Sẵn sàng xuất / Đưa về Nháp, Nhân bản, Lịch sử |
| không có `EDIT`, có `IMPORT` (SELLER của listing người khác) | `readonly` | thêm **Nhân bản về cho tôi**, Kiểm thử không có |
| REVIEWER, ADMIN ngoài project | `readonly` | chỉ Lịch sử; không nút nào ghi |
| ngoài project (hoặc client khác) | — | **404** |
| project đang tắt | `readonly` cho mọi người (ADR-066 §3), kể cả OWNER | chỉ Lịch sử |

Người xem được thấy listing (`VIEW`) thì phản hồi được (mục 5): phản hồi không đổi nội dung listing. Người xem **không** có `EDIT` không có nút "Kiểm thử" vì không có ô nào để thử.

### 4. Bố cục và phần dùng chung (service + fragment)

Trang dùng component của ADR-065: `pageHeader` (kèm `breadcrumb`), `statusChip` (cổng), `tabs` (Nội dung | Lịch sử: mỗi tab là một trang, tab Lịch sử là trang `…/history` có sẵn), `drawerPanel` (danh sách phím tắt, mở bằng `?`), `toastRegion`/`toast` (kết quả kiểm thử, không chiếm focus), `diffViewer`
(xung đột 409: lần lưu kia đã đổi gì; chữ bạn đã gõ là một bảng riêng). Thiếu cái gì thì thêm vào thư viện và `/console/_components`: **`findingsPanel`** và **`fieldFindings`** (`review.html`, 4b) và **`stickyAside`** (`page.html`: cột phải dính khi cuộn, xuống dưới ở màn hình hẹp),
mỗi cái có mẫu ở style guide và một trường hợp ở `ConsoleComponentTemplateTest`. Class của panel là `lg-fpanel*` và `lg-fentry*`: `lg-finding*` đã là của thẻ kết quả kiểm cũ.

- **Đầu trang**: SKU, project, tài khoản, **brand của tài khoản (chỉ đọc)**, người phụ trách, chip trạng thái (*Nháp / Sẵn sàng xuất / Đã xuất / Đang bán / Cần xuất lại*), chip trạng thái rà, và các nút của mục 3.
- **Bên trái**: ô sửa nhóm theo trường chuẩn (tiêu đề, bullet 1–5, mô tả, từ khoá/tags, giá, số lượng, thuộc tính), đếm ký tự theo ruleset của sàn (`EditorLimits`, bộ đếm `editor.js` có sẵn), **lỗi hiện ngay dưới ô
  liên quan**, cột passthrough trong `<details>` thu gọn, khối Customize (Amazon) nếu có, khối "Lựa chọn" và "Copy từng mục" của Etsy (mục 7).
- **Bên phải** (`stickyAside`): *cổng* (vì sao bị chặn, từ `ListingStatusService.verdictsOf`, cùng câu chữ với trang trạng thái), *phát hiện* (4b), *So với bản gốc* nếu là bản nhân bản (cột chưa sửa và cảnh báo trùng
  tiêu đề của ADR-062 §5), *gợi ý sửa* của rule (ADR-014).
- **Chỗ cho P-2**: một khối `reviewSlot` chỉ in khi model có `reviewPanel`; hôm nay không ai đặt nó nên **không in gì** (có test: không có phần tử nào thêm).

**(a) Kiểm thử trước khi lưu** — `DraftChecker` (package `workspace.audit`, `@AuditEnabled`):

```java
DraftChecker.Result check(Actor actor, List<Draft> drafts)        // Draft(UUID listingId, Map<String,String> data)  // data theo khoá cột template, như v.<khoá>
record Result(List<Item> items)                                   // Item(UUID listingId, boolean valid, String errorCode, List<NewFinding> findings, boolean trademarkRan,
                                                                  //      TrademarkReason trademarkReason, State state, Map<String,String> texts)
static final int MAX_LISTINGS = 65;                               // quá thì WorkspaceException("check.too_many"): F-1 kiểm một bộ trong một lần
```

  - Mỗi draft: listing phải là của client và người gọi phải **thấy** (project không được phép là 404 như `WorkspaceAccess.listing`); nội dung dựng bằng **`ListingEditor.draftOf`** (cùng `merge`, cùng
    `ListingContent.build`, không đọc ngược từ `fields`), rồi chạy **đúng đường của rà nền**: `ListingAuditor` với `Env` của tài khoản (`AuditContexts.of(client, sàn, project)` → mức hiệu lực của
    `RuleProfileService`/`RuleProfiles.View`, watchlist chung **cộng** watchlist của project, allowlist nhãn của project), cùng phạm vi nội dung của template (ADR-052) và so với bản gốc nếu là bản nhân bản
    (rule `clone_leftover_from_source` trên chữ **chưa lưu**). `ListingAuditor.evaluate` là đường không lưu; nó dùng lại **cùng** `acceptTrademark` (HIGH/MEDIUM, allowlist, vị trí trong chữ), `cloneFindings`, `profileLevel` và `trademarkReason` với `audit()`,
    và `ListingPageDraftCheckIntegrationTest` đòi cùng rule, mức và vị trí với kết quả của một lần lưu cùng chữ.
  - **Không ghi DB**: không `listing_check`, không `trademark_check`, không `workspace_listing_audit/finding`, không lịch sử, không sự kiện, không trừ hạn mức. Vì vậy dùng `CheckService.evaluate(client, request, scope)` (thêm overload có
    `CheckScope`, không lưu, không đếm, như `evaluate` của ADR-037) và `TrademarkCheckService.evaluate(client, project, request)` (thêm overload có project, cùng `activeFor` của rà nền). **Không gọi LLM judge** (ADR-036: nó chỉ hạ mức,
    nên bản quét thô nghiêm hơn hoặc bằng; và chữ kho không đi ra ngoài, ADR-059 §1). Hệ quả: một mức trademark có thể thấp hơn sau khi lưu nếu judge bật; chưa bao giờ cao hơn.
  - **Giới hạn tần suất theo người dùng** (`DraftCheckLimiter`, `check-per-minute`, cửa sổ một phút, theo tài khoản console): quá thì HTTP **429** và câu "thử lại sau n giây". Một lần gọi 65 listing tính **một** lần.
  - Trên trang: nút **Kiểm thử** (`POST …/check`) và **tự kiểm khi rời ô** (htmx `hx-trigger="focusout changed delay:600ms"`, debounce, một yêu cầu chạy một lúc), trả đúng khối panel (nhánh `HX-Request`); không có script thì nút là
    form submit và trang trả lại nguyên trang với chữ đã gõ. Kết quả luôn ghi **"chưa lưu"** (chữ, biểu tượng và thời điểm) và **không có nút phản hồi** (mục 5).
  - API cho F-1: gọi `DraftChecker.check` với tối đa 65 draft; gọi `WorkspaceAuditViews.panel(…)` cho từng `Item` (đổi `NewFinding` thành `StoredFinding` bằng `WorkspaceAuditViews.stored`); fragment `findingsPanel` in từng dòng của lưới hoặc cả bộ.

**(b) Panel phát hiện** — `WorkspaceAuditViews.panel(listing, account, inputHash, findings, bindings, profile, draft, stale, …)` trả `FindingsPanel(draft, stale, groups, …)`; fragment `console/components/review :: findingsPanel(panel, feedback)`; dòng dưới một ô là `fieldFindings(id, entries, oob)`:

  - nhóm **theo ô** (đường dẫn trường → ô sửa), mỗi phát hiện ghi **nguồn** (chính sách sàn kèm nhãn đã xác minh / nguồn phụ / chưa xác minh, rule nội bộ của project, catalog, watchlist) và **mức hiệu lực** kèm
    "mức gốc X, project đặt Y" và lý do (ADR-067 §7); mức `INFO` không tô đỏ.
  - **Bấm để cuộn tới ô và đánh dấu đoạn**: mỗi phát hiện có `data-field` (id ô), `data-start`/`data-end` (`matchStart`/`matchEnd` đã đổi sang vị trí trong ô); `listing-page.js` cuộn, focus và `setSelectionRange`. Với `bullet_points[i]`
    ô là ô thứ *i* trong nhóm trong số ô **không trống** (cùng cách `FieldTexts` đếm danh sách đã làm sạch); với `tags[i]` nằm trong **một** ô duy nhất (Etsy) chỉ cuộn và đánh dấu cả ô (vị trí trong danh sách không phải vị trí trong ô).
  - **Gộp khi hiển thị** (ADR-039 câu hỏi 1, **không đổi dữ liệu**): một phát hiện `clone_leftover_from_source` và một phát hiện có `ruleId` kết thúc bằng `_conflict` ở **cùng ô, khoảng chữ chồng nhau** hiện thành **một mục** (mức cao hơn đứng đầu, nguồn
    và câu của cả hai bên trong, đếm "gộp 2"); mỗi phát hiện bên trong vẫn có nút phản hồi riêng của nó. Phát hiện của kho và của kiểm thử gộp bằng cùng hàm.
  - phát hiện không có ô (số lượng, giá, thiếu trường) nằm nhóm "Chung".

**(c) Không mất chữ**: `unsaved-changes.js` (`form[data-unsaved-guard]`) và `shortcuts.js` của FE-1; thêm `listing-page.js` (module nhỏ, `?v=${assetVersion}`): **Ctrl/Cmd+S** lưu (`requestSubmit`), giữ `scrollY` và id ô đang
chọn qua lần lưu (đọc/ghi `sessionStorage` bọc try/catch, theo id listing; không có thì trang vẫn đúng), cuộn-tới-phát hiện, debounce tự kiểm. Mọi câu chữ của script là key `js.*` qua `data-i18n-*`.

### 5. Phản hồi trên phát hiện của kho (V65)

- **Vì sao bảng riêng** (`workspace_finding_verdict`), không mở rộng `finding_verdict`: V37 buộc `check_id NOT NULL` (một kết quả kiểm lưu có hạn, hết hạn là mất nơi dò lại), `marketplace_code` là khoá ngoại tới `marketplace`, `ck_finding_verdict_pack`,
  và hai chỉ mục duy nhất theo `check_id`; nới từng cái làm yếu bảng đang chạy cho API và editor. Finding của kho sống đến khi listing được rà lại hoặc bị xoá: bảng mới có khoá ngoại ghép `(listing_id, client_id) →
  workspace_listing (id, client_id) ON DELETE CASCADE` (xoá listing hay `workspace purge` xoá luôn phản hồi), tên bắt đầu `workspace_` (nên `purge`/`export` xử lý), và **không có text listing**.
- **Khoá**: `(client_id, listing_id, input_hash, pack_id, rule_id, finding_position, account_id)` duy nhất: **một người một phản hồi mỗi phát hiện, sửa được** (`INSERT … ON CONFLICT DO UPDATE`). `input_hash` là băm nội dung đã rà
  (`workspace_listing_audit.input_hash`): sửa chữ đổi băm nên phản hồi của chữ cũ không hiện cho chữ mới (đúng nghĩa: "phát hiện này trên nội dung này"). Sao chép lúc ghi: `marketplace`, `source`, `finding_level`, `analysis_version`
  (như V37). Giá trị verdict là của ADR-034 (`CORRECT`, `FALSE_POSITIVE`, `NOT_USEFUL`), ghi chú ≤ 280 ký tự, không log.
- **Bổ sung bởi [ADR-127](ADR-127-a-reason-belongs-to-what-it-is-about.md)**: phản hồi được tìm lại theo **nội dung** (`fingerprint`, băm của listing, pack, rule, ô hoặc ảnh, nhãn và chữ), không theo
  phiên bản rà hay vị trí. Khoá ở trên giữ nguyên, chỉ còn là khoá ghi. Thêm ba pack `template-requirements`, `taken-down-designs`, `design-objects`.
- **`FeedbackTarget`** có thêm thành phần `audit` (băm nội dung, `null` cho mọi mục tiêu cũ; hàm tạo ba tham số giữ nguyên). Khác `null` thì `checkId` là **id listing** và `pack` là một trong `listing-rules`, `trademark-risk`,
  `clone-leftover`. `key()` của mục tiêu cũ không đổi. **`feedback.html` và `ConsoleFeedbackSupport` được dùng lại** (một form ẩn thêm `audit`, một phương thức `populateWorkspace`); không có widget thứ hai.
  `ConsoleFeedbackController` thấy `audit` thì giao cho `WorkspaceFindingFeedback` (đọc finding đã lưu của listing, **kiểm `input_hash` hiện hành**, `rule_id`, nguồn và mức lấy từ finding đã lưu chứ không từ form). Client hoặc project khác, listing hay
  phát hiện không có, hay băm không còn hiện hành: **404**.
- **Kết quả kiểm thử (chưa lưu) không có nút phản hồi**: không có `checkId` thật để lưu, và nó không phải cái seller sẽ nộp.
- **Thống kê của R-1** (cập nhật trang Hồ sơ rule, ADR-067 §8, ghi bằng mục "Bổ sung bởi ADR-068" trong ADR-067): số phản hồi và tỉ lệ Báo nhầm của một rule = `finding_verdict` của client (như trước, của cả client) **cộng**
  `workspace_finding_verdict` của **project đó** (listing → tài khoản → project) trong cùng cửa sổ `feedback-days`; bảng ghi thêm "trong đó n từ kho". Rule `clone-leftover` được tính cùng cách (`clone-leftover:ANY:…`); finding trademark không có trong bảng hồ sơ.
  Hai câu thống kê vẫn là hai, không N+1.

### 6. Điều hướng

Danh sách ghi bộ lọc hiện tại vào **liên kết của từng dòng** (`account, marketplace, status, owner, check, q, project, page` + `nav=1`) khi cờ bật; `project=` là project danh sách đang hiện (hoặc `all`), nên trang không đọc project nhớ lần cuối. Trang listing đọc nó: **breadcrumb** về đúng danh sách đã lọc
(đúng trang), **Trước / Tiếp** theo đúng thứ tự của danh sách (`marketplace, lower(tên tài khoản), id tài khoản, COALESCE(parent_sku, sku), parent_sku IS NOT NULL, sku`) bằng so sánh dòng theo khoá (keyset) thay cho đếm offset, nên liên kết đúng cả khi danh sách đổi giữa chừng.
**Một** câu SQL cho cả hai đầu (`UNION ALL` của hai câu `ORDER BY … LIMIT 1`), cùng bộ lọc với danh sách và giới hạn trong các project người đó thấy; project trong địa chỉ mà người đó không thấy là 404. Không có `nav` thì không có Trước/Tiếp và không có câu nào thêm.
Phím tắt `j` (Tiếp) và `k` (Trước) qua `shortcuts.js`; `page` đi theo liên kết nên có thể lệch một trang sau vài lần bấm Tiếp.

### 7. Etsy: Lựa chọn và Copy từng mục

- **Lựa chọn** (size, màu, thiết kế): template Etsy hôm nay là `etsy-fields.yaml` cố định, **không có cột lựa chọn**, nên khối chỉ hiện khi listing có cột khác tên **khớp mẫu cấu hình** `listing-page.option-header-pattern`
  (mặc định `(?i)^\s*(variations?|options?)\b.*`, áp cho cột passthrough `extra:<tên>` của Etsy); không cột khớp thì **ẩn**, không tên cột nào cứng trong mã. Mỗi cột hiện tên, giá trị (tách bằng dấu `;` hoặc xuống dòng thành danh sách) và
  có nút copy. **Chưa xác minh với file Etsy thật của HappyC** (ghi ở "Chưa làm").
- **Copy từng mục** (`WorkspaceReleaseViews.panel`, ADR-063) in ngay trong trang, thêm khối Lựa chọn vào cùng bảng, dùng `clipboard.js`. Trên màn hình hẹp nó nằm trong `drawerPanel`.
- **Amazon không có parent**: nút **Xuất** là liên kết tới màn hình xuất của tài khoản (`/console/workspace/export?account=…&status=<trạng thái>&q=<SKU>`; `GET /export` nhận thêm `status` và `q`, thêm không đổi hành vi cũ); quyền `EXPORT` quyết định có nút hay không.

### 8. Hiệu năng

Mục tiêu: trang p95 < 400 ms và ≤ 15 câu SQL (kèm Trước/Tiếp, kèm phát hiện, kèm hồ sơ rule); kiểm thử một listing p95 < 1 s trên catalog tổng hợp. **Đạt** (số đo ở [deploy-readiness](../deploy-readiness.md#trang-listing-hợp-nhất-adr-068), một máy, 100.000 listing, 20 lần mỗi trang):

- Trang listing Etsy: p95 39–66 ms; mở từ danh sách đã lọc 89–175 ms, từ cả danh sách 100.000 listing 170–181 ms. JavaScript 23 KB truyền đi, HTML 22 KB.
- **Câu SQL** (`ConsoleListingPageQueryBudgetTest`, projects + hồ sơ + rà nền bật): **12** (không phát hiện), **14** (có phát hiện), **15** (mở từ danh sách): đúng ngưỡng. Đạt bằng: kết quả rà và phát hiện một câu (`AuditStore.auditAndFindings`), hồ sơ một câu
  (`RuleProfiles.viewForDisplay`: phiên bản và mức, không allowlist; rà nền vẫn đọc đủ ba), cổng không đọc lại (`ListingStatusService.verdictOf` nhận kết quả đã đọc), template mới nhất đọc một lần, Trước/Tiếp một câu, bộ lọc project lấy từ địa chỉ, lịch sử ở tab riêng.
- **Kiểm thử một listing** p50 153 ms, p95 202 ms ở catalog tổng hợp 50.000 nhãn. **Lần đo bắt được một lỗi có sẵn**: sau lần chạy thứ năm driver chuẩn bị câu ở server và PostgreSQL giữ kế hoạch chung, làm tra cứu trigram của `PostgresTrademarkCatalog` thành quét catalog (3 s thay vì 0,1 s; rà nền và `/checks` cũng chịu).
  Sửa trong PR này, nhỏ và cục bộ: `plan_cache_mode = force_custom_plan` trong chính giao dịch đã đặt ngưỡng trigram; kết quả truy vấn không đổi (test chạy mười hai lần đòi cùng kết quả).

### 9. Dữ liệu và vận hành

V65 (chỉ thêm): `workspace_finding_verdict` (mục 5). `workspace purge` thêm bảng (trước `workspace_listing`); `workspace export` thêm `finding_verdicts` (số lượng theo verdict và rule, **không** ghi chú, không text) vào JSON của listing có phản hồi.
Mọi truy vấn lọc theo `client_id`; id của client khác là 404 hoặc "không tìm thấy". Log chỉ có id và số lượng. Không dependency mới.

## Hệ quả

- Seller thấy chữ bị tô đỏ **trước khi lưu** và sửa tại chỗ; không cần chuyển giữa hai trang. Lưu vẫn là thao tác duy nhất ghi.
- Mỗi lần "Kiểm thử" tốn CPU của một lượt rà (rule + trademark) nhưng **không tốn hạn mức** và không ghi: chặn bằng giới hạn tần suất và trần 65 listing.
- Kết quả kiểm thử có thể khác kết quả rà nền ở đúng một chỗ: không có LLM judge. Có test so hai đường trên cùng nội dung (judge tắt) và cùng mức hiệu lực, cùng watchlist project.
- Trang Hồ sơ rule giờ có phản hồi từ kho: tỉ lệ Báo nhầm của một rule theo project phản ánh những gì seller của project **thấy**, không chỉ API.
- F-1 dùng lại `DraftChecker`, `FindingsPanels`, `findingsPanel`, `listing-page.js`, `ListingPages.eligible`, `neighbors`.

## Chưa làm / chưa xác minh / câu hỏi mở

- **Chưa xác minh với seller thật**; chưa có file Etsy thật có cột lựa chọn (mục 7); mẫu `option-header-pattern` là suy đoán.
- Vị trí đánh dấu cho `tags[i]` trong một ô chỉ chính xác ở mức ô (mục 4b); chữ nhiều dòng trong ô: trình duyệt đổi CR LF thành LF, `setSelectionRange` dùng vị trí LF (cùng cách rà nền lưu).
- Kiểm thử không chạy LLM judge nên có thể nghiêm hơn rà nền; chưa có chế độ "kiểm thử đầy đủ".
- Giới hạn tần suất là bộ nhớ của một tiến trình (một server hôm nay); nhiều node cần kho dùng chung.
- Phản hồi trên project đang tắt vẫn được (không đổi nội dung); nếu muốn chặn, đổi một dòng ở `WorkspaceFindingFeedback`.
- `css/pages/workspace-listing.css` **chưa được trang cũ nào nạp** (từ ADR-065; trang mới nạp nó): ô nhóm và tô đỏ của trang chi tiết và trang soạn cũ thiếu style đó. Không sửa ở đây để cờ tắt giữ nguyên HTML.
- `ConsoleClassic*GoldenTest` hỏng trên `main` từ 2026-11-29 (câu "tuần từ … đến …" và kỳ báo cáo của trang chủ đổi theo ngày); PR này cho phép so sánh bỏ qua các ngày đó (`ConsoleClassicGoldenBase.sameWeek`), mọi byte khác vẫn so nguyên.
- Chưa chạy bằng Docker/Testcontainers (chạy trên PostgreSQL cục bộ của `scripts/test-db-local.sh`); CI chạy phần cần Docker. Chữ VI/EN chưa được người bản ngữ xem lại. Catalog thật 1,2 triệu nhãn chưa đo.
