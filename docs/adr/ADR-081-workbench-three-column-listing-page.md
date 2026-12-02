# ADR-081 — Workbench: trang listing ba cột

- Trạng thái: **Proposed (nháp, chờ duyệt).** Viết ngày 2026-12-03. Chưa có mã.
- Liên quan: [ADR-014](ADR-014-listing-workspace.md) (gợi ý sửa), [ADR-028](ADR-028-console-localization.md) (hai ngôn ngữ), [ADR-034](ADR-034-finding-feedback-and-value-dashboard.md) (phản hồi),
  [ADR-046](ADR-046-catalog-distinctiveness-signals.md) (giữ nguyên mức của scanner), [ADR-059](ADR-059-listing-workspace.md), [ADR-063](ADR-063-workspace-export-by-account-template.md) (cổng),
  [ADR-065](ADR-065-console-ui-foundation-and-performance-budget.md) (component, CSS layers, ngân sách), [ADR-066](ADR-066-projects-brands-and-project-roles.md) (`ProjectAccess`),
  [ADR-068](ADR-068-unified-workspace-listing-page-and-shared-editing-parts.md) (**trang được nâng**), [ADR-069](ADR-069-amazon-product-families.md) (bộ), [ADR-072](ADR-072-listing-review-workflow.md),
  [ADR-073](ADR-073-risk-ordered-work-queue-impact-preview-and-verified-bulk-fixes.md) (`CellLocator`, áp gợi ý hàng loạt), [ADR-077](ADR-077-project-trademark-alerts.md) (báo nhầm),
  [ADR-080](ADR-080-role-based-console-and-app-api-ready-frontend.md) (ba quy tắc, `/app-api`, UI-4(a)). ADR-082 (chống trùng nội bộ và chữ trên ảnh) là nháp song song, ở PR riêng.
- Phạm vi: **chỉ thiết kế.** Nâng trang listing hợp nhất `/console/workspace/listings/{id}` thành màn làm việc ba cột. Không đổi `/api/v1`, SDK, MCP, ruleset, `analysisVersion`,
  OpenAPI công khai, luật quyền (`ProjectAccess`, `WorkspaceAccess`), cổng xuất. Không migration, không dependency mới.
- Số: **081** trống trên `origin/main` (`aca865b1`) và trên các nhánh `origin/*`, không có PR mở (quét ngày 2026-12-03). 078 dành cho PR1b. Không dùng số migration.

## Bối cảnh

Một bản "Kế hoạch v3" đề xuất màn làm việc ba cột (danh sách SKU, soạn, kiểm), tô sáng chữ vi phạm ngay trong ô nhập và kiểm ngay khi gõ. Phần lớn nền đã có ở trang của ADR-068:

| Đã có | Ở đâu |
| --- | --- |
| Ô soạn theo cột template, lưu qua `ListingEditor.save`, khoá `version`, 409 | `workspace-listing.html`, `ConsoleWorkspaceListingController` |
| Panel phát hiện dính bên phải, nhóm theo ô, "Tới đoạn" (cuộn, chọn chữ) | `findingsPanel`, `stickyAside`, `listing-page.js` |
| Kiểm chữ chưa lưu, **không ghi DB**, tối đa 66 listing một lần | `DraftChecker` |
| Tự kiểm khi rời ô (sự kiện `lg-check`, htmx `delay:700ms`, `hx-sync="this:replace"`) | `#draft-trigger` |
| Giới hạn tần suất 20 lượt mỗi phút mỗi người | `DraftCheckLimiter`, `listing-page.check-per-minute` |
| Cảnh báo chưa lưu | `unsaved-changes.js` |
| Làm phẳng các đoạn chồng nhau (mức nặng thắng) | `WorkspaceHighlights` |

Số đã đo ([deploy-readiness](../deploy-readiness.md), máy phát triển, dữ liệu tổng hợp): trang listing Etsy p95 53 ms; HTML 27–29 KB; **JavaScript 28 KB nén (ngân sách 30)**; **15/15 câu SQL**
khi mở từ danh sách; `DraftChecker` cho một listing p95 202 ms (đo **service**, 50.000 nhãn tổng hợp; **chưa đo** `POST …/check` qua HTTP).

Đọc mã thấy năm điểm ràng buộc thiết kế:

1. **Trang này không hiện thành viên của bộ.** `ConsoleWorkspaceListingController.shows` trả `false` cho listing trong một bộ Amazon, và id của thành viên chuyển (302) sang trang bộ (ADR-069 §5).
   Listing Etsy không bao giờ thành bộ. Vì vậy "cột SKU cùng family" không có chỗ hiện nếu không đổi ADR-069 (Chưa quyết 1).
2. **Hai luồng "Báo nhầm" không cùng loại.** V65 (`workspace_finding_verdict`, ADR-068 §5) là phản hồi của từng người, **không có bước xác nhận**. Bước "LEAD xác nhận" chỉ có ở `AlertActions`
   (ADR-077 §6), trên một **cảnh báo đang mở** (`alerts.mode=project`, nhãn catalog hoặc watchlist, nội dung đã lưu), và chưa có màn hình nào (UI-3).
3. **Phát hiện của kho chỉ mang câu gợi ý, không mang giá trị sửa.** Giá trị sửa đã kiểm chỉ có ở `title_length` (Etsy, Amazon), `tag_length` và `duplicate_tags` (Etsy); trademark, `banned_words`,
   `prohibited_content` không bao giờ có (ADR-014 A2–A3, `FixCoverageTest`).
4. **Đổi listing không tải lại trang đụng hai thứ.** Bộ đệm lịch sử của htmx lưu HTML của trang vào `localStorage` (chữ listing nằm lại trên máy); các module hiện gắn sự kiện **một lần lúc nạp**.
5. **Ngân sách JavaScript chỉ còn khoảng 2 KB.**

## Đã chốt trước ADR này (không bàn lại)

- **Không** làm trang `/console/workbench` song song; nâng trang của ADR-068.
- **Không** Alpine.js, không class kiểu Tailwind: htmx có sẵn (2.0.4), ES module nhỏ, thư viện component và CSS layers (ADR-065).
- Tô sáng dùng vị trí `matchStart`/`matchEnd` do server trả; JavaScript không tự dò từ khoá.
- **Không** hạ hàng loạt từ thông dụng xuống INFO: trái ADR-046 và nguyên tắc "bỏ sót tốn hơn báo thừa". Mức của phát hiện do rule, scanner và hồ sơ rule (ADR-067) như hôm nay.
- Màn mới theo ba quy tắc của ADR-080: view model trong service, `/app-api`, không quy tắc nghiệp vụ trong JavaScript.

## Quyết định

### 1. Cờ và "tắt là như cũ"

- `listing-guard.workspace.workbench.enabled` (mặc định `false`). Cần workspace, console, `listing-page` và rà nền (`audit`). Bean mang `@WorkbenchEnabled`.
- `ViewerResolver` và `ScreenAccess` hôm nay chỉ tồn tại khi `listing-guard.app.nav.enabled` bật. Điều kiện của chúng đổi thành "`app.nav` **hoặc** `workbench`"; bật workbench không đổi menu.
- **Tắt:** `/console/workspace/listings/{id}` là trang của ADR-068 **từng byte**, route mới trả 404, không bean mới. Trang workbench là template riêng; JavaScript mới ở file riêng; sửa module dùng chung chỉ được
  thêm khả năng khởi tạo lại, không đổi hành vi.
- **Golden:** trước mọi thay đổi mã, chụp HTML của trang ADR-068 (Etsy, Amazon đứng riêng, chỉ đọc, có phát hiện) từ `main` thành `ListingPageGoldenTest`, che id, giờ và `?v=`.

### 2. Bố cục

Giữ nguyên đường dẫn. Khung mới `workbenchLayout`: **cột trái** danh sách SKU, **vùng thay được** `#workbench-pane` gồm đầu trang, **cột giữa** (ô soạn hiện có) và **cột phải** (cổng, rồi panel có hai tab).

| Chiều rộng cửa sổ | Cột trái | Cột giữa | Cột phải |
| --- | --- | --- | --- |
| ≥ 90rem (1440 px) | cố định 16rem, cuộn riêng | `minmax(0, 1fr)` | 24rem, dính |
| 64–90rem | **ngăn kéo** (`drawerPanel`), nút "Danh sách SKU" | `minmax(0, 1fr)` | 22rem, dính |
| < 64rem | ngăn kéo | một cột | **xuống dưới** ô soạn |

Sidebar của khung app nằm ngoài ba cột; ngưỡng 90rem phải được xác nhận bằng ảnh chụp ở 1440, 1280, 1024 và 390 px trước khi merge. Thanh nút Lưu dính ở đáy cột giữa như hôm nay.

**Cột phải:** khối cổng giữ trên cùng; dưới nó hai tab trong trang: **"Phát hiện"** (mặc định, panel hiện có) và **"Trùng nội bộ"**. Tab thứ hai ở ADR này chỉ in trạng thái "Chưa kiểm trùng nội bộ"
(không bao giờ in "không có trùng"); nội dung do ADR-082 định.

**Component.** Dùng lại: `pageHeader`, `statusChip`, `tabs` (Nội dung | Lịch sử), `drawerPanel`, `dialogBox`, `stickyAside`, `findingsPanel`, `fieldFindings`, `toastRegion`/`toast`, `emptyState`, `skeleton`,
`loadingIndicator`, `diffViewer`. **Thiếu, thêm vào thư viện, `/console/_components` và `ConsoleComponentTemplateTest`:**

| Component mới | File | Nội dung |
| --- | --- | --- |
| `workbenchLayout` | `page.html` | lưới ba cột và các điểm gãy ở trên |
| `listingRail` | `data.html` | ô tìm, danh sách hàng, "xem thêm trước/sau" |
| `riskDot` | `page.html` | chấm mức rủi ro: **hình + chữ** (chữ cho trình đọc màn hình và `title`), không chỉ màu |
| `panelTabs` | `page.html` | tab trong trang theo mẫu ARIA `tablist` (`tabs` hiện có là liên kết sang trang khác) |
| `markedField` | `review.html` | ô nhập có lớp nền tô sáng (mục 5) |

CSS vào `library.css`; không mã màu, chỉ token.

### 3. Cột trái: danh sách SKU

- **Mỗi hàng:** `riskDot`, SKU, tiêu đề rút gọn, chữ trạng thái; hàng đang mở có `aria-current="page"`.
- **Nguồn:** listing thuộc một bộ → các thành viên của bộ (parent trước, rồi SKU; tối đa 66). Không thuộc bộ → listing **cùng tài khoản và bộ lọc hiện tại của danh sách** (`listQuery`), đúng thứ tự
  danh sách, cửa sổ 25 hàng trước và 25 hàng sau hàng đang mở (so sánh theo khoá như `neighbors`, không `OFFSET`, không đếm tổng). Mở trang không từ danh sách → cùng tài khoản, không lọc.
  Nhánh "bộ" **chỉ làm sau khi Chưa quyết 1 được trả lời**; trước đó listing trong bộ vẫn mở trang bộ như hôm nay.
- **Chấm rủi ro** đọc từ lượt rà đã lưu: *nghiêm trọng* (có lỗi hoặc HIGH), *cảnh báo*, *không phát hiện*, *chưa rà / chưa đủ* (không bao giờ hiện như sạch); thêm dấu "mới" khi có rủi ro mới;
  lượt rà của phiên bản cũ (`listing_version` khác `version`) hiện "cần rà lại".
- **Tìm nhanh:** ô tìm gửi `q` (htmx, trễ 300 ms) theo SKU hoặc tiêu đề trong cùng tài khoản; dùng đúng mệnh đề tìm của danh sách (chỉ mục trigram V62).
- **Tải riêng:** `GET /console/workspace/listings/{id}/rail` (`hx-trigger="load"`), **ngân sách riêng: ≤ 6 câu SQL, p95 < 200 ms ở 100.000 listing, HTML < 40 KB**. Trang listing không thêm câu nào.
  Quyền đi qua đúng `filterOf`/`ProjectAccess` của trang; project không thấy được là 404. Không có script thì cột là một liên kết "Mở danh sách".
- Đổi SKU trong cùng cửa sổ không tải lại cột, chỉ chuyển `aria-current`; tới mép cửa sổ thì tải thêm.

### 4. Chuyển SKU không tải lại trang

- Hàng của cột trái, "Trước" và "Tiếp" là liên kết thật, thêm `hx-get`, `hx-target="#workbench-pane"`, `hx-select="#workbench-pane"`, `hx-swap="outerHTML"`, `hx-push-url="true"`. Server trả **cả trang**,
  không có nhánh `HX-Request` riêng (như `filterBar`), nên ngân sách và quyền là của trang.
- **Không để chữ listing lại trên máy:** trang dùng cấu hình htmx riêng `historyCacheSize: 0` và `refreshOnHistoryMiss: true`, thêm `hx-history="false"`. Nút Back tải lại cả trang. Test đọc `localStorage`
  và `sessionStorage` sau vài lần đổi và đòi không có chữ listing. (`htmxCached` dùng chung không đổi.)
- **Chưa lưu:** đổi SKU bằng htmx không kích `beforeunload`. Khi form có `data-dirty`, `htmx:confirm` chặn lần chuyển và mở `dialogBox` với hai nút **"Ở lại"** và **"Bỏ thay đổi và chuyển"**
  (câu là khoá `messages` do template in). Rời trang theo cách khác (đóng tab, Back, liên kết thường) vẫn hỏi bằng `beforeunload` của `unsaved-changes.js`; module này chuyển sang uỷ quyền sự kiện để form mới
  được canh.
- **Câu trả lời muộn:** bấm nhanh hai SKU thì lần sau thắng (`hx-sync` trên `#workbench-pane`). Yêu cầu kiểm đang chạy bị huỷ khi chuyển; mọi câu trả lời của `check` mang id listing và bị bỏ nếu khác
  listing đang mở (nếu không, phát hiện của listing cũ có thể được đổi ngoài luồng vào ô của listing mới).
- **Lỗi khi chuyển:** cấu hình htmx hiện cho phép đổi nội dung với 4xx. Với yêu cầu chuyển SKU, mọi câu trả lời không phải 2xx, hoặc không có `#workbench-pane` (phiên hết, chuyển về trang đăng nhập),
  thành điều hướng cả trang tới liên kết đó.
- **Script:** trang nạp một lần mọi module mà một listing có thể cần; mỗi module có hàm khởi tạo theo gốc DOM và chạy lại ở `htmx:afterSwap` (bộ đếm của `editor.js`, `template-lists.js`, `review.js`,
  `dialog.js`, `clipboard.js`, `listing-page.js`). Sau khi chuyển: focus về đầu vùng, tiêu đề tab đổi theo SKU, một vùng `role="status"` đọc SKU mới.

### 5. Tô sáng ngay trong ô nhập

- **Cấu trúc:** `markedField` đặt một lớp nền (`aria-hidden="true"`) sau `textarea`/`input`, cùng phông, lề, đệm, độ cao dòng và cách xuống dòng; đồng bộ cuộn và kích thước (`ResizeObserver`). Ô nhập vẫn là
  phần tử form thật: không `contenteditable`, không đổi cách lưu. Lớp nền dựng bằng nút văn bản và `<mark>`, không bao giờ `innerHTML`.
- **Vị trí do server tính.** Với mỗi ô, server trả danh sách đoạn **không chồng nhau** `{start, end, severity, findingNo}` theo đơn vị UTF-16 của **giá trị ô** (xuống dòng LF). Server đổi
  `matchStart`/`matchEnd` từ vị trí trong trường chuẩn sang vị trí trong ô (bù phần bị cắt khoảng trắng; với ô chứa danh sách như tags của Etsy dùng `CellLocator` để cộng vị trí của mục) và **chỉ trả đoạn
  khi chữ của đoạn trong ô bằng đúng chữ đã khớp**; không chứng minh được thì chỉ có dòng phát hiện dưới ô. Chồng nhau: mức nặng thắng, theo `WorkspaceHighlights`. JavaScript chỉ vẽ.
- **Nguồn đoạn:** lúc mở trang, từ phát hiện đã lưu (kết quả rà đã cũ thì không tô); sau mỗi lần kiểm, từ kết quả kiểm. Đoạn đi kèm khối `fieldFindings` được htmx đổi ngoài luồng.
- **Khi gõ:** giữ các đoạn kết thúc trước ký tự khác đầu tiên so với chữ đã kiểm, ẩn phần còn lại cho tới kết quả mới. Câu trả lời cho chữ không còn là chữ đã gửi thì không tô ô đó.
  Không vẽ và không gửi trong lúc bộ gõ đang ghép chữ (`compositionstart`/`compositionend`, gõ tiếng Việt).
- **Mức và màu** (token có sẵn, không màu mới):

| Mức | Nền | Gạch chân (hình, không chỉ màu) |
| --- | --- | --- |
| ERROR, HIGH | `--danger-subtle` | liền, `--danger` |
| WARNING, MEDIUM | `--warning-subtle` | lượn sóng, `--warning` |
| INFO | không nền | chấm, `--ink-muted` |

  INFO ở workbench được gạch chấm (ADR-068 §4b chỉ quy định "không tô đỏ"; điều đó giữ nguyên). Trang chi tiết cũ không đổi. `ConsoleContrastTest` thêm cặp chữ `--ink` trên hai nền, sáng và tối;
  chế độ `forced-colors` vẫn còn gạch chân.
- **Truy cập:** lớp nền ẩn với trình đọc màn hình; danh sách phát hiện (chữ, biểu tượng, "Tới đoạn") và dòng dưới ô (`aria-describedby`) vẫn là nguồn đọc được. Ở workbench các dòng dưới ô **bỏ**
  `aria-live` (kiểm khi gõ sẽ đọc liên tục); một vùng `status` duy nhất đọc số phát hiện khi số đó đổi.
- **Hiệu năng:** chỉ vẽ lại ô vừa đổi, trong `requestAnimationFrame`; mục tiêu ≤ 16 ms mỗi lần vẽ cho ô 10.000 ký tự có 50 đoạn. Ô dài hơn ngưỡng do server đưa (đề xuất 20.000 ký tự) không dựng lớp nền,
  chỉ có "Tới đoạn", và trang nói rõ.

### 6. Kiểm khi gõ

- Thêm trigger "dừng gõ 800 ms" bên cạnh "rời ô": `hx-trigger="lg-check from:body delay:700ms, lg-typing from:body delay:800ms"`. Module phát `lg-typing` ở mỗi `input`; htmx giữ đồng hồ.
- **Một yêu cầu chạy một lúc:** `hx-sync="this:queue last"` (yêu cầu mới chờ, chỉ giữ cái cuối; không huỷ yêu cầu server đang tính). Nút "Kiểm thử" đi cùng hàng đợi đó.
- Không gửi khi nội dung bằng lần gửi trước, khi ô chỉ đọc, khi đang ghép chữ.
- **`DraftCheckLimiter` có sẵn**, một bộ đếm cho mọi lượt. Server đưa khoảng cách tối thiểu giữa hai lượt tự động vào `data-*`. Gặp 429: dừng lượt tự động tới hết `Retry-After`, ghi một dòng trạng thái
  (không lặp toast); không mất chữ. Con số ở Chưa quyết 2.
- Lượt tự động **không** hiện toast "đã kiểm"; chỉ một dòng "Đã kiểm 10:42 · chưa lưu".
- **Đường kiểm nhẹ:** hôm nay `POST …/check` dựng lại gần cả model của trang. Workbench dựng riêng `ListingCheckView` (quyền, nội dung, panel, đoạn tô, gợi ý sửa): mục tiêu ≤ 10 câu SQL.
- Vẫn không ghi DB, không trừ hạn mức, không gọi LLM judge (ADR-068 §4a).
- **Đo** (trước khi bật cờ): `POST …/check` qua HTTP, 20 lượt sau 3 lượt làm nóng, 100.000 listing, catalog tổng hợp 50.000 nhãn và (nếu máy có) catalog thật: (a) một listing Etsy, một listing Amazon;
  (b) `POST /families/{id}/check` với bộ 65 child, 1 dòng đổi và 66 dòng đổi. **Mục tiêu: p95 ≤ 400 ms cho một listing.** Cả bộ: xem Chưa quyết 3; kiểm khi gõ ở workbench chỉ kiểm listing đang mở.
  Số ghi vào `deploy-readiness.md`, thêm vào `ListingPageDraftCheckBenchmarkIntegrationTest` và `scripts/measure-console-pages.sh`.

### 7. Hành động trong panel

**7.1 "Báo nhầm"** chỉ có trên phát hiện **đã lưu và chưa cũ** (kết quả kiểm chữ chưa lưu không có nút, ADR-068 §5). Một nút, đi theo luồng có sẵn:

1. Luôn ghi phản hồi `FALSE_POSITIVE` của người bấm (V65, như hôm nay; thống kê của hồ sơ rule đã đọc nó).
2. Nếu phát hiện trademark có **cảnh báo đang mở** cho cùng (listing, đối tượng) và `alerts.mode=project`: gửi thêm yêu cầu bằng `AlertActions.ask` (lý do bắt buộc, ≤ 500 ký tự). Panel hiện "Chờ xác nhận báo nhầm".
   LEAD của project hoặc OWNER thấy "Xác nhận" / "Từ chối" (`confirm`, `reject`); seller không tự xác nhận được.
3. Không có cảnh báo: chỉ ghi phản hồi, câu trên trang là "Đã ghi phản hồi", **không** nói "chờ xác nhận" (Chưa quyết 4).

Xác nhận báo nhầm đóng cảnh báo và không báo lại bộ (nhãn, cụm từ, project) như ADR-077; phát hiện vẫn hiện ở panel và **cổng không đổi**. Trạng thái cảnh báo tải bằng yêu cầu riêng
`GET …/listings/{id}/alerts` (≤ 5 câu SQL) vì trang đã 15/15. Đường `/app-api/alerts/{id}/…` dùng chung với UI-3: bên nào làm trước định nghĩa, bên sau dùng lại.

**7.2 "Áp gợi ý"** chỉ **điền gợi ý sửa của rule vào ô**; seller phải bấm Lưu.

- Nút chỉ có trên phát hiện của **một lần kiểm** (chữ đang có trên form) mà rule engine kèm một `FixSuggestion` đã kiểm (ADR-014) và ô tương ứng sửa được. Phát hiện đã lưu không có giá trị sửa (không lưu,
  không thêm cột): panel ghi "Kiểm thử để lấy gợi ý".
- Server trả `{findingNo, inputId, expected, value}`: `value` là **giá trị mới của cả ô** (server ghép bằng `CellLocator`, kể cả xoá tag lặp). JavaScript chỉ đặt khi ô còn đúng `expected`, rồi phát `input`
  (đánh dấu chưa lưu, đếm, kiểm lại), focus vào ô, và cho "Hoàn tác" chừng nào ô còn đúng `value`. Ô đã đổi thì từ chối và nói rõ. Mỗi lần một gợi ý.
- **Không** gửi form, không ghi server, không có từ thay thế, không bao giờ cho trademark, `banned_words`, `prohibited_content`. Đây là hành vi "Apply suggestion" mà ADR-014 đã có ở trình kiểm, không phải
  "tự sửa" mà CLAUDE.md để ngoài phạm vi. Phát hiện chỉ có câu gợi ý thì in câu như hôm nay, không có nút.

### 8. Ngân sách

| Yêu cầu | HTML | JavaScript (nén) | Câu SQL | p95 server |
| --- | --- | --- | --- | --- |
| Trang workbench (cũng là lần đổi SKU) | < 150 KB | ≤ 30 KB, **cần ngoại lệ** (dưới) | ≤ 15, trang cũ không thêm câu | < 400 ms |
| Cột SKU (`…/rail`) | < 40 KB | 0 | ≤ 6 | < 200 ms |
| Trạng thái cảnh báo (`…/alerts`) | < 5 KB | 0 | ≤ 5 | < 200 ms |
| Kiểm (`…/check`) | < 40 KB | 0 | ≤ 10 (trần 15) | ≤ 400 ms cho một listing |

**JavaScript.** Hôm nay 28 KB (số đo UI-8). Ước tính thêm (chưa đo): tô sáng khoảng 2 KB, đổi SKU, cột và hộp thoại khoảng 2 KB; cộng hai module trước đây chỉ nạp khi cần mà nay phải sẵn
(`review.js` 2,7 KB, `template-lists.js` 1,0 KB, đo `gzip -9` trên file). Tổng khoảng **32 KB** cho listing thường, **36 KB** trong trường hợp nặng nhất. **Cần ngoại lệ** (Chưa quyết 5). Test đo byte truyền đi
của trang và giữ trần được duyệt.

Mỗi yêu cầu phụ có bộ đếm câu SQL trong `api/src/test/…/perf/`.

### 9. `/app-api` (ADR-080)

Gói `api/app/listing`: `ListingScreen`, `ListingView`, `ListingRailView`, `ListingCheckView`. Template workbench và JSON dùng **cùng một view**; controller mỏng; giá trị liệt kê là `Coded`; quyền là `can` và `actions`.

| Endpoint | View | Ghi chú |
| --- | --- | --- |
| `GET /app-api/listings/{id}` | `ListingView`: `listing`, `fields[{inputId, key, header, value, multiline, readOnly, limits}]`, `findings[{no, field, inputId, range, severity, rule, mark, reason, message, source{label, url}, actions}]`, `marks[{inputId, ranges}]`, `gate`, `nav`, `can`, `actions` | cùng tham số lọc với trang |
| `GET /app-api/listings/{id}/rail` | `ListingRailView{scope: Coded, rows[{id, sku, title, status, risk: Coded, fresh, current}], before, after}` | `q`, `before`, `after` |
| `POST /app-api/listings/{id}/check` | `ListingCheckView{draft, checkedAt, findings, marks, fixes[{findingNo, inputId, expected, value}], minGapMs}` | không ghi; lỗi 403, 404, 422, 429 `rate-limited`; cần CSRF |
| `GET /app-api/listings/{id}/alerts` | trạng thái cảnh báo theo `findingNo`, `can.decide` | |
| `POST /app-api/alerts/{id}/false-positive`, `…/confirm`, `…/reject` | `ActionResult` | gọi `AlertActions` |

Tab "Trùng nội bộ" dùng endpoint của ADR-082. **Lưu** vẫn là form POST của trang; `POST` JSON để lưu chưa làm ở ADR này. `ScreenAccess` quyết màn mở hay không cho cả HTML và JSON.

**File mẫu hợp đồng** (`-Dapp-api.update=true` ghi lại): `api/src/test/resources/app-api/listing/<ca>-<vai trò>.json` với ca `etsy-clean`, `etsy-findings`, `amazon-standalone`, `readonly`; vai trò `seller`, `lead`,
`reviewer`, `owner`, thêm `seller-vi`; `listing-rail/<ca>-<vai trò>.json`; `listing-check/<ca>-<vai trò>.json` (một ca có gợi ý sửa, một ca 429). Tài liệu `docs/app-api/listing.md`.

### 10. Test

- **Tắt cờ:** `ListingPageGoldenTest`, `WorkbenchDisabledIntegrationTest` (bean, route 404), các test của ADR-068 vẫn qua.
- **View model** theo vai trò và người ngoài project; **hợp đồng JSON**; **song song HTML–JSON**; `AppApiBoundaryTest` bao đường mới (401, CSRF, 404 cùng thân).
- **Đơn vị:** đổi vị trí sang vị trí ô (khoảng trắng đầu, CR LF, dấu tổ hợp NFC, cặp surrogate, bullet thứ *i* trong số ô không trống, tags trong một ô); đoạn chồng nhau; không chứng minh được thì không trả.
- **Ngân sách SQL** cho trang, cột, cảnh báo, kiểm; byte JavaScript.
- **Playwright** (dữ liệu hư cấu, nhãn của catalog DEMO):
  - *đổi SKU:* địa chỉ, nội dung, Back, `j`/`k`, bộ đếm và gợi ý vẫn chạy, không có chữ listing trong bộ nhớ trình duyệt;
  - *tô sáng:* chữ trong `<mark>` đúng đoạn mong đợi, lớp theo mức, đoạn sau chỗ sửa biến mất tới kết quả mới;
  - *kiểm khi gõ:* không yêu cầu nào khi đang gõ liên tục, đúng một sau khi dừng, không hai yêu cầu cùng lúc, 429 dừng lượt tự động;
  - *không mất chữ:* hộp thoại "Ở lại"/"Bỏ", 409, 429, câu trả lời muộn của listing cũ, phiên hết;
  - *áp gợi ý:* ô đổi, `version` trong DB không đổi cho tới khi Lưu; ô đã sửa thì từ chối;
  - axe ở ba chiều rộng, sáng và tối.

## Ước lượng công

Ngày công một người, gồm test và tài liệu; **sai số khoảng ±40%, chưa đo**. Mỗi bước một PR.

| Bước | Nội dung | Công |
| --- | --- | --- |
| WB-0 | golden, trích `ListingScreen`/`ListingView` khỏi controller (trang có 47 thuộc tính), `GET /app-api/listings/{id}` | 6–8 |
| WB-1 | cờ, bố cục, component, cột SKU và ngân sách của nó | 4–5 |
| WB-2 | đổi SKU không tải lại, khởi tạo lại module, chưa lưu, lỗi | 4–5 |
| WB-3 | đổi vị trí ở server, `markedField`, độ tương phản | 4–6 |
| WB-4 | kiểm khi gõ, đường kiểm nhẹ, đo p95 | 3–4 |
| WB-5 | báo nhầm, áp gợi ý | 3–5 |
| WB-6 | Playwright, axe, hai ngôn ngữ, tài liệu | 3–4 |
| **Tổng** | | **27–37** |

Trong đó **UI-4(a) của ADR-080 (8–10 ngày) nằm trọn trong WB-0 và WB-3**; phần thêm so với lộ trình đã duyệt khoảng 19–27 ngày. Phương án A của Chưa quyết 1 thêm 3–5 ngày.

## Rủi ro

1. **Lệch lớp nền và ô nhập** (phông, thanh cuộn, phóng to, trình duyệt khác): chữ tô sai chỗ gây mất tin. Giảm bằng chỉ trả đoạn đã chứng minh, test ảnh chụp, và đường lui "chỉ Tới đoạn". Mới thử Chromium; Safari, Firefox, điện thoại thật chưa thử.
2. **Mất chữ khi đổi SKU** là lỗi nặng nhất của màn: bốn đường (htmx, Back, phím tắt, câu trả lời muộn) đều phải có test.
3. **Tải server** tăng vì kiểm khi gõ: 15–18 seller, mỗi người tới vài chục lượt một phút, mỗi lượt quét trademark. Chưa đo đồng thời; chưa đo trên máy triển khai. Bộ đếm nằm trong bộ nhớ một tiến trình.
4. **Ngân sách JavaScript** vượt (mục 8); ngoại lệ không được lan sang trang khác.
5. **Hai nơi sửa một thành viên của bộ** nếu chọn phương án A: giữ một đường ghi (`ListingEditor.save`), kiểm đưa cả bộ về Nháp và luồng duyệt của ADR-072.
6. **htmx đổi vùng lớn:** module quên khởi tạo lại sẽ hỏng âm thầm; mỗi module có một ca Playwright sau khi đổi SKU.

## Chưa quyết

1. **Thành viên của bộ Amazon có mở được trong workbench không?** Hôm nay chúng chỉ ở trang bộ (ADR-069).
   - **A (đề xuất):** khi cờ bật, mở được bằng `/listings/{id}?view=one`, **chỉ để soạn và kiểm nội dung**; trạng thái, người phụ trách, duyệt, xuất, thêm/ngừng child, lưới vẫn ở trang bộ. Danh sách và liên kết cũ vẫn dẫn
     tới trang bộ; trang bộ thêm liên kết "Soạn từng dòng". Cột trái hiện cả bộ. Đây là bổ sung ADR-069 §5.
   - B: giữ ADR-069; hàng của bộ trong cột trái là liên kết sang trang bộ (tải cả trang). Rẻ hơn, nhưng "cột SKU cùng family" không đạt được.
2. **Trần kiểm khi gõ.** 20 lượt mỗi phút buộc cách nhau 3 giây, kém "tức thì". **Đề xuất:** khi workbench bật dùng `workbench.check-per-minute` = 40 (khoảng cách tối thiểu 1,5 giây) trên cùng bộ đếm; xem lại sau khi đo tải.
3. **Mục tiêu khi kiểm cả bộ.** Với 202 ms mỗi listing ở service, 66 dòng chạy tuần tự nhiều khả năng mất nhiều giây (**chưa đo**), nên 400 ms không thực tế. **Đề xuất:** 400 ms chỉ cho một listing; cả bộ chỉ kiểm khi bấm
   nút; đo trước rồi đặt mục tiêu; nếu p95 của 66 dòng đổi trên 5 giây thì viết việc riêng (kiểm theo lô, quét song song).
4. **"Báo nhầm" khi không có cảnh báo** (rule thường, chế độ `legacy`, nhãn không mở cảnh báo). **Đề xuất:** chỉ ghi phản hồi, không dựng bước xác nhận thứ hai; rule thường đã có hồ sơ rule của LEAD (ADR-067).
   Phương án khác: mở rộng xác nhận cho mọi phát hiện (migration mới, sửa ADR-077).
5. **Ngoại lệ JavaScript.** **Đề xuất:** ≤ 36 KB nén, **chỉ** cho trang workbench, có test; xem lại khi có bước nén hoặc tách htmx.
6. **Thứ tự so với lộ trình ADR-080.** **Đề xuất:** WB thay cho UI-4(a); làm sau UI-3 (7.1 dùng chung hành động cảnh báo); UI-4(b) "Xuất một bấm" làm sau WB-1.

## Ngoài phạm vi lần này

Việc sau, mỗi việc cần ADR riêng (chưa đặt số):

- **Lưu ảnh thiết kế và R2** (hoặc kho đối tượng khác).
- **Xuất zip kèm ảnh** theo store.
- **Nạp báo cáo của sàn** để cập nhật trạng thái listing.

Cũng không thuộc ADR này: chống trùng nội bộ và OCR (ADR-082), lưới nhập kiểu sheet GRID-1 (ADR-080), lưu qua JSON, ghi bất cứ gì lên sàn.

## Chưa làm / chưa xác minh

Chưa có mã. Chưa đo p95 của `POST …/check` qua HTTP, thời gian kiểm cả bộ, byte JavaScript sau thay đổi, tốc độ vẽ lớp nền. Chưa dựng bản mẫu của `markedField`. Hành vi của `historyCacheSize` và
`refreshOnHistoryMiss` mới đọc từ tài liệu htmx đã biết, chưa chạy thử trong repo. Chưa thử với seller thật.
