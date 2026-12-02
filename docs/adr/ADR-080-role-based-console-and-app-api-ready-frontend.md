# ADR-080 — Giao diện theo vai trò, sẵn sàng tách frontend

- Trạng thái: **Bản nháp, chờ duyệt.** Viết ngày 2026-12-02. Chưa có mã.
- Liên quan: [ADR-028](ADR-028-console-localization.md) (hai ngôn ngữ), [ADR-040](ADR-040-console-visual-identity-and-design-system.md)–[ADR-042](ADR-042-console-manage-pages.md) (design system, trang), [ADR-058](ADR-058-role-based-home-and-manager-report.md) và [ADR-075](ADR-075-console-ui-consolidation-before-the-pilot.md) (menu và trang mở đầu theo vai trò), [ADR-063](ADR-063-workspace-export-by-account-template.md) và [ADR-070](ADR-070-family-sku-patterns-added-variations-and-export.md) (xuất file), [ADR-064](ADR-064-workspace-first-console-mode.md) (chế độ workspace), [ADR-065](ADR-065-console-ui-foundation-and-performance-budget.md) (ngân sách), [ADR-066](ADR-066-projects-brands-and-project-roles.md) (project, vai trò), [ADR-074](ADR-074-portfolio-and-project-dashboards.md) (bảng điều hành), [ADR-076](ADR-076-console-local-time-zone.md) (múi giờ), [ADR-077](ADR-077-project-trademark-alerts.md) (cảnh báo), [ADR-079](ADR-079-catalog-base-plus-change-lots-and-reverse-matching.md) (catalog).
- Phạm vi: **chỉ thiết kế.** Quy tắc cho mọi màn hình làm từ nay, cấu trúc thông tin theo vai trò, tên hiển thị, lộ trình UI-1 → UI-5 và điều kiện cho hướng B. Không mã, không migration, không đổi `/api/v1`, SDK, MCP, ruleset, `analysisVersion`, OpenAPI công khai, quyền (`ProjectAccess`, `WorkspaceAccess`), dữ liệu, job hay cảnh báo. Không thêm dependency. Chế độ classic của console (ADR-064, file golden) **không đổi từng byte**.
- Số: **080** trống trên `origin/main` (`de6e8fb`) và trên mọi nhánh còn mở, quét ngày 2026-12-02. 077 và 079 đã merge; **078 dành cho PR1b**. Không dùng số migration.
- Khảo sát nền: `E:\lg-scratch\UI-0-KHAO-SAT.md` (43 controller, khoảng 62 trang, bảng menu, luồng xuất). Các số trong ADR này lấy từ đó; số kích thước là ước lượng từ mã nguồn và từ `docs/deploy-readiness.md`, chưa đo lại.

## Bối cảnh

Mục tiêu sản phẩm: **cảnh báo trademark theo project** cho seller, LEAD và CCO (OWNER), và **thay việc làm listing trên Google Sheets** (soạn trên sheet rồi copy sang file template Amazon của từng brand). Giao diện hôm nay là một "console" kỹ thuật:

- 43 controller trả HTML, khoảng 62 trang, 98 template. Menu theo chức năng hệ thống: Kiểm tra, Watchlist, Rà định kỳ, Sẵn sàng, Khoá API, Thử nghiệm, "Thêm". Danh sách chính của seller có 3 mục, của LEAD tối đa 7; phần còn lại (tới khoảng 28 mục) nằm trong "Thêm", phần lớn không phải việc của họ.
- Khoảng 20 trang không thuộc việc hằng ngày của seller, LEAD hay CCO (khoá API, sẵn sàng, thống kê, báo cáo pilot, công cụ Sheet cũ, style guide…).
- **33 trong 43 controller tự dựng `Model` từ nhiều nguồn**; chỉ 5 trang có view model thật, và 5 trang quan trọng nhất của seller (Việc cần làm, Sửa hàng loạt, Duyệt, trang bộ, trang listing) có lớp `*Views` nhưng controller vẫn đặt 37–53 thuộc tính. Một số quy tắc nằm ngoài service: mặc định trong controller xuất (`ConsoleWorkspaceExportController`), tính khả dụng theo **đường dẫn** (`ConsolePilot`, `ConsoleSheetToolsGate`), menu ở hai nơi (`RoleNavAdvice` và `layout.html`).
- Hai trang đã đúng ngưỡng 15 câu SQL (listing con 15, trang bộ 14–15), ba trang vượt HTML 150 KB (trang bộ, duyệt bộ, tài khoản), trang chủ 25–29 câu SQL.

**Quyết định của anh Đạt (2026-12-02):**
1. **Bây giờ, hướng A**: giữ Thymeleaf + htmx, làm lại cấu trúc và giao diện theo vai trò.
2. **Về sau, hướng B**: frontend mới gọi API, chuyển **từng màn hình một**, **giữ nguyên system design** (service, quyền `ProjectAccess`/`WorkspaceAccess`, dữ liệu, job, cảnh báo).
3. Vì vậy mọi màn hình làm từ bây giờ theo ba quy tắc: (1) logic trong service, mỗi màn có một view model; (2) mỗi màn có endpoint JSON nội bộ trả đúng view model đó; (3) không có quy tắc nghiệp vụ trong JavaScript.

ADR này cụ thể hoá ba quy tắc đó và xếp lộ trình. **Không chọn framework cho hướng B.**

## Quyết định

### 1. Ba quy tắc

#### 1.1. Logic trong service; mỗi màn hình một view model (record Java)

**Gói và tên.** Mã mới nằm ở gói riêng, **ngoài `console`**, để mã của hướng B không phụ thuộc vào Thymeleaf hay `Model`:

```
com.thanhdatpb.listingguard.api.app
├── Viewer.java                  người đang xem: accountId, clientId, email, vai trò client,
│                                vai trò trong từng project, locale, zone (xem 1.1.2)
├── ScreenAccess.java            MỘT nơi quyết "màn X mở cho Viewer này không" (xem 1.1.3)
├── Coded.java                   record Coded(String code, String label)
├── Page.java                    record Page(int number, int size, long totalItems, int totalPages)
├── nav/    AppNav, AppNavService       menu theo vai trò (xem §3)
├── home/   HomeScreen, MyWorkView, ProjectStatusView, RiskOverviewView
├── alerts/ AlertsScreen, AlertsView
├── listing/ListingScreen, ListingView ...
└── api/    AppApiController(s)         các endpoint /app-api (xem 1.2)
```

- Mỗi màn có **hai lớp công khai**: `XxxScreen` (`@Service`, không biết HTTP) và `XxxView` (record bất biến, là thứ JSON và template cùng dùng). Một màn có nhiều biến thể theo vai trò (trang chủ) thì mỗi biến thể là một record riêng, `Screen` chọn biến thể theo `Viewer`.
- Chữ ký: `XxxView XxxScreen.of(Viewer viewer, XxxQuery query)`. `XxxQuery` là record của tham số (đã kiểm hợp lệ, có mặc định). **Mặc định của bộ lọc nằm ở `XxxQuery`/service, không ở controller** (ví dụ trạng thái lọc mặc định của màn Xuất: APPROVED hay READY_TO_EXPORT, hôm nay do `ConsoleWorkspaceExportController` quyết).
- Service dùng lại các service hiện có (`QueueService`, `WorkspaceExports`, `BoardAssembler`…); **không viết lại nghiệp vụ**. Lớp package-private như `BoardAssembler` được mở (`public`) khi `Screen` cần.

**1.1.1. Nội dung của view model.**
- Dữ liệu thô: số, chuỗi, UUID, `Instant`/`LocalDate`, danh sách.
- **Giá trị liệt kê là `Coded(code, label)`**: `code` là tên enum ổn định (`READY_TO_EXPORT`, `HIGH`), `label` là chữ đã dịch theo ngôn ngữ của `Viewer`. Template in `label`; frontend mới dùng `code` và có thể bỏ `label`. Hôm nay nhiều record trộn hai thứ này vào một chuỗi (`statusLabel`); từ nay tách ra.
- **Quyền là dữ liệu**: mỗi view có khối `can` (ví dụ `can.edit`, `can.export`, `can.openGate`, `can.changeOwner`) do service tính từ `ProjectAccess`. Template và frontend **chỉ đọc** cờ này; không gọi `access.can(...)` và không suy ra quyền từ vai trò.
- **Hành động là dữ liệu**: nút nào hiện, bị khoá vì sao, ghi bằng `actions[{code, enabled, disabledReason: Coded|null}]` thay vì `th:if` trên vai trò.
- Không ghép câu trong view model. Câu có `{n}` vẫn là khoá `messages` (ADR-028) và do template (hoặc frontend) điền; view model chỉ đưa `n`.
- Giới hạn của trường (độ dài, đơn vị) là dữ liệu: `limits[{field, max, unit}]` với `unit` là `CODE_POINTS` hoặc `UTF8_BYTES`, thay vì số ghi trong `data-*` hay trong JS.
- Không có `Model`, `HttpServletRequest`, `ConsoleMessages` ở chữ ký công khai. Dịch nhãn dùng `ConsoleMessages` bên trong `Screen` (nó đã biết locale và múi giờ của request); `Viewer` mang locale để test không cần request.

**1.1.2. `Viewer`.** Dựng một lần từ `ConsoleUser` + `WorkspaceAccess.actor(...)` ở rìa HTTP (một `@ModelAttribute`/resolver dùng chung cho cả controller HTML và `/app-api`). Service không đọc `SecurityContextHolder`.

**1.1.3. `ScreenAccess`: tính khả dụng của màn không còn theo đường dẫn.** Hôm nay "trang X có mở không" nằm ở `ConsolePilot` (interceptor trên các đường watchlist, stats, api-keys, report, readiness), `ConsoleSheetToolsGate` (filter 404), `ConsoleModeAdvice`, và cờ đọc rải rác trong `RoleNavAdvice`. Một endpoint `/app-api` đi ngoài các đường đó nên sẽ bỏ qua cả ba. Quyết định: `ScreenAccess.check(Viewer, ScreenId)` trả `OPEN`, `FORBIDDEN` hoặc `HIDDEN` (cờ tắt hoặc không có vai trò); **cả controller HTML của màn mới và endpoint JSON gọi nó**. Quy tắc cũ (pilot chỉ ADMIN, công cụ Sheet ẩn, cờ tính năng) được chuyển vào đây **cho các màn đã chuyển**; màn chưa chuyển giữ interceptor cũ. Khi mở một màn, `FORBIDDEN` và `HIDDEN` đều ra **cùng một câu trả lời 404** (như ADR-075 §4: "một trang không phải của bạn đọc như không tồn tại"); riêng **thiếu quyền ở thao tác** (ví dụ POST sửa listing) vẫn là 403.

**1.1.4. Controller và template mỏng.**
- Một GET của controller HTML mới: đọc tham số vào `XxxQuery` → `screen.of(viewer, query)` → `model.addAttribute("view", view)` → trả template. Không `if` theo vai trò hay cờ, không gọi `WorkspaceAccess`/`ProjectAccess`/`Environment`, không tự dựng danh sách. Khung trang (tên menu đang chọn, `assetVersion`, ngôn ngữ) vẫn do các `@ControllerAdvice` hiện có.
- POST: controller gọi một phương thức của service (`XxxScreen.apply(viewer, command)`) trả `ActionResult` (xem 1.2.6); HTML chuyển hướng hoặc hiện lỗi, JSON trả đúng `ActionResult`.
- Template chỉ in `view.*`. `th:if` chỉ dùng trên **dữ liệu của view** (`view.can.export`, `view.rows.empty`), không dùng trên vai trò, cờ hay đường dẫn.
- **Giữ bằng test** (xem §2): một test quét mã nguồn cấm `WorkspaceAccess`, `ProjectAccess`, `Environment`, `SecurityContextHolder` trong các controller của màn đã chuyển, và cấm `roleNav`, `projectNav`, `#authorization` trong template của chúng.

**1.1.5. Màn cũ.** 43 controller hiện có **không đổi hàng loạt**. Một màn chỉ được chuyển khi nó được làm lại theo lộ trình §4 (hoặc khi sửa lớn). PR của từng bước UI ghi còn bao nhiêu controller ở mức A/B/C của khảo sát (1b).

#### 1.2. Endpoint JSON nội bộ `/app-api/...`

Tách khỏi `/api/v1` công khai: không API key, không nằm trong OpenAPI (`/v3/api-docs`), không SDK/MCP, **không cam kết tương thích với bên ngoài**. Frontend và backend triển khai cùng một bản phát hành nên **không có số phiên bản trong đường dẫn** ở giai đoạn này; sự ổn định do test hợp đồng (§2) giữ. (Nếu về sau frontend triển khai tách rời, thêm `/app-api/v2` chỉ khi có thay đổi phá vỡ, và giữ v1 một bản phát hành.)

**1.2.1. Đặt tên.**
- Tiền tố `/app-api/`. Danh từ số nhiều, `kebab-case`, **bỏ tiền tố `workspace`**: `/app-api/home`, `/app-api/alerts`, `/app-api/listings`, `/app-api/listings/{id}`, `/app-api/families/{id}`, `/app-api/queue`, `/app-api/reviews`, `/app-api/projects/{id}/status`, `/app-api/risk-overview`.
- Một đường mỗi **màn**, không mỗi bảng: `GET` trả **cả view model** của màn (đúng thứ template nhận). Fragment htmx không có endpoint JSON riêng; phần động nhỏ (đếm, tiến độ) là `GET /app-api/<màn>/<phần>`.
- Hành động: `POST /app-api/<màn>/<hành-động>` (`/app-api/alerts/{id}/resolve`, `/app-api/listings/{id}/export`); không `PUT`/`PATCH` ở giai đoạn A.
- `GET /app-api/me`: `Viewer` (chỉ email của chính người đó), **menu** (`AppNav`, §3), cờ tính năng công khai cho giao diện, `csrf {headerName, token}`, `locale`, `timeZone`. Đây là bước đầu tiên của mọi frontend.

**1.2.2. Phiên, quyền, CSRF.**
- **Cùng phiên đăng nhập** (cookie `LISTINGGUARDSESSION`, magic link hay Cloudflare Access): chuỗi bảo mật của console được **mở rộng thêm `/app-api/**`** trong `ApiSecurityConfig`. Hôm nay đường này rơi vào chuỗi `/**` stateless `permitAll`: **nếu quên thêm, mọi endpoint JSON mở cho mọi người**. Có test (§2) duyệt mọi đường `/app-api` và đòi 401 khi chưa đăng nhập.
- Chưa đăng nhập: **401** (problem JSON), **không** chuyển hướng `/login` như trang HTML.
- `ApiKeyFilter` bỏ qua `/app-api/**` (hôm nay chỉ bỏ qua `/console`, `/login`, `/logout`, `/brand`); `ConsoleLocaleConfig`/`ConsoleLocaleResolver` nhận `/app-api/**` (ngôn ngữ do `lang`/cookie `lg_lang`, **không** đọc `Accept-Language`, như console); `BodyLimitFilter` khai các đường có tải lên.
- **Quyền: dùng đúng `ScreenAccess` và `ProjectAccess` của trang HTML.** Không có đường "quyền riêng cho JSON". Test song song: cùng một người, cùng một id → trang HTML và JSON cho cùng kết quả (cho phép / 404).
- **CSRF**: mọi `POST` đòi header `X-CSRF-TOKEN` (cơ chế Spring Security hiện có, token theo phiên). Token lấy từ `GET /app-api/me`. Form HTML tiếp tục dùng `_csrf`. Thiếu hoặc sai token → 403 `csrf`. GET không đổi trạng thái.
- Cùng gốc (same-origin): không CORS. Frontend hướng B được phục vụ **cùng host** (cùng cookie `SameSite=Lax`, cùng Cloudflare tunnel).

**1.2.3. Định dạng JSON.**
- Bao ngoài: `{ "data": <XxxView>, "meta": { "requestId": "…", "locale": "vi", "timeZone": "Asia/Ho_Chi_Minh", "zoneLabel": "UTC+7", "generatedAt": "2026-12-02T15:33:00+07:00" } }`. `requestId` giống `Problems` (MDC `requestId`).
- **camelCase**. Mọi trường của record **luôn có mặt**; giá trị vắng là `null` (không bỏ khoá), danh sách rỗng là `[]` (không bao giờ `null`). Thêm trường là tương thích; đổi tên hay bỏ trường phải qua test hợp đồng.
- Giờ sự kiện: **ISO-8601 có offset của múi giờ console** (`listing-guard.console.time-zone`, ADR-076), ví dụ `"2026-12-02T15:33:00+07:00"`; `meta.timeZone` và `meta.zoneLabel` ("UTC+7") luôn có. **Dữ liệu vẫn lưu `Instant` UTC**; JSON chỉ đổi offset khi in. Ngày theo múi giờ console: `"2026-12-02"`. **Kỳ gồm ngày UTC trọn vẹn** (báo cáo, quota) không đổi múi: `{ "from": "2026-11-26", "to": "2026-12-02", "zone": "UTC" }` (đúng quy tắc "giữ UTC và ghi UTC" của ADR-076). **Không** dùng số epoch, **không** gửi chuỗi đã định dạng theo ngôn ngữ ("17/11/2026 15:33"): HTML định dạng bằng `ConsoleDates` từ chính `Instant` đó, frontend mới dùng `Intl` với `meta.timeZone`. Bảng điều hành (ADR-074) đếm ngày theo `listing-guard.workspace.dashboards.zone`: view của nó ghi `zone` riêng của kỳ.
- Số là số JSON, `long` không vượt `2^53`. UUID là chuỗi. Enum là `code` (`UPPER_SNAKE`).
- Chữ người dùng nhập (tiêu đề, bình luận) trả **nguyên văn**, không thoát HTML (frontend chịu trách nhiệm hiển thị an toàn; template vẫn `th:text`).
- `Cache-Control: no-store`. Không ETag ở giai đoạn A. Nén gzip như HTML. Ngân sách: JSON của một màn **< 150 KB** trước nén (cùng số với HTML); màn nào lớn hơn phải phân trang.

**1.2.4. Lỗi.** Dùng lại `ApiExceptionHandler` và `Problems.of` (RFC 7807, `type` `urn:listing-guard:problem:<code>`, `code` ổn định, `requestId`): **không viết bộ xử lý lỗi thứ hai.**

| Trạng thái | `code` | Khi nào |
| --- | --- | --- |
| 400 | `invalid-request` (kèm `fieldErrors`) | tham số hoặc thân sai |
| 401 | `unauthorized` | chưa đăng nhập hoặc phiên hết |
| 403 | `csrf` hoặc `forbidden` | thiếu token; không đủ quyền **thao tác** |
| 404 | `not-found` | không có, **hoặc không phải của bạn, hoặc màn đang tắt**: cùng một thân, không lộ khác biệt |
| 409 | `version-conflict` | listing đã đổi (kiểm `version`), trả `current` để so |
| 422 | mã nghiệp vụ, ví dụ `export-changed`, `export-accounts`, `gate-blocked` | cổng, quy tắc từ chối; kèm `reasons[]` |
| 429 | `rate-limited` | như hôm nay |
| 5xx | `internal-error`, `service-unavailable` | như hôm nay |

`fieldErrors`: `[{ "field": "price", "code": "required", "label": "…" }]` (`code` ổn định, `label` đã dịch). Mã nghiệp vụ lấy từ các khoá lỗi đã có (`export.changed`, `export.accounts`, `account.unknown`…), đổi sang `kebab-case`, **mỗi mã có đủ khoá ở cả hai bundle**.

**1.2.5. Phân trang và lọc.**
- **Phản chiếu đúng cách phân trang của trang HTML của màn đó** (không thêm kiểu thứ hai): danh sách theo số trang (Kho, Thay đổi chưa xuất) dùng `?page=1&size=50` và trả `page: { number, size, totalItems, totalPages }`; `size` tối đa 100; danh sách theo con trỏ (hàng đợi duyệt case) dùng `?cursor=…&limit=50` và trả `page: { nextCursor }`. Hai kiểu này đã có (`pageNumber`/`pageSize` ở console, `nextCursor` ở `/api/v1`).
- Bộ lọc dùng **đúng tên tham số của trang HTML** (`project`, `account`, `status`, `owner`, `q`). Cùng tham số → cùng tập kết quả và cùng thứ tự (có test song song, §2).
- Sắp xếp là tham số của `XxxQuery`, không do frontend tự sắp lại trang đã phân.

**1.2.6. Hành động.** `POST` nhận JSON `XxxCommand` (record, kiểm hợp lệ) và trả `ActionResult`: `{ "data": { "ok": true, "view": <XxxView mới> | null, "created": { "id": "…" } | null, "download": { "url": "…", "rows": 65, "blocked": 0, "expiresAt": "…" } | null }, "meta": {…} }`. Tải file xuất dùng đúng `ExportDownloads` (token 128 bit, giữ 10 phút, cho đúng người xuất); `url` trỏ `/console/workspace/families/export/download/{token}` hiện có (giữ đường cũ, không nhân đôi). Hành động nặng (xuất 2.000 dòng, sửa hàng loạt) giữ đúng cổng, khoá tài khoản và kiểm lại số đã xác nhận của service hiện có (`export-changed`).

**1.2.7. Hiệu năng.** `/app-api/<màn>` và trang HTML của màn **dùng cùng một lần dựng `XxxView`**: không thêm câu SQL nào so với trang, và vẫn ≤ 15 câu SQL (ADR-065). Listing con (15/15) và trang bộ (14–15/15) không được thêm truy vấn.

#### 1.3. Không có quy tắc nghiệp vụ trong JavaScript của trình duyệt

Giữ tinh thần của ADR-065 §3 ("JS chỉ cải thiện, không câu chữ trong script") và mở rộng:

- **Được phép trong JS**: mở/đóng hộp thoại, trả focus, chọn nhiều và đếm số đã chọn, phím tắt, sao chép clipboard, in, cuộn tới ô, nhớ vị trí cuộn, chặn gửi hai lần, đếm ký tự **với giới hạn và đơn vị do server đưa** (`limits`), gọi server để kiểm (`lg-check`, debounce).
- **Không được**: quyết ai làm được gì (không đọc vai trò để ẩn/hiện nút; dùng `view.can`/`view.actions`), tính trạng thái hay mức rủi ro, so giá trị với danh sách của template, đặt mặc định của bộ lọc, ghép câu, định dạng ngày theo múi giờ tự đoán (dùng `meta.timeZone`), tự suy ra thứ tự hay nhóm.
- **Hai chỗ cần dọn** (khảo sát 1b.5): `template-lists.js` so giá trị với danh sách hợp lệ của template ("cùng phép so của rà nền") → server trả `invalid: true` cho từng ô qua `POST /app-api/listings/{id}/check` (đã có cơ chế `lg-check` của listing; mở rộng cho ô); `editor.js` đếm code point và byte UTF-8 → giữ, vì chỉ đếm với `limits` của server, ghi rõ trong tài liệu.
- Giữ bằng test: test quét `static/console/**/*.js` đã có (không câu chữ) mở rộng cấm các chuỗi `OWNER`, `LEAD`, `SELLER`, `canEdit`, `isAdmin` trong JS; danh sách JS được phép của màn mới nằm trong mô tả PR.

### 2. Cách test

Mỗi màn có **ba lớp test** bắt buộc, cộng các test chung.

1. **Test view model** (`XxxScreenTest`, tích hợp với Testcontainers như các test `*IntegrationTest` hiện có, không qua HTTP): dữ liệu tổng hợp cố định; với **mỗi vai trò** SELLER, REVIEWER, LEAD, OWNER, ADMIN (và người ở project khác) khẳng định nội dung, thứ tự, `can`, `actions`, phân trang, và `HIDDEN`/`FORBIDDEN` khi không được xem. Đây là nơi khẳng định *quy tắc*; kết quả HTML chỉ cần kiểm in đúng `view`.
2. **Test hợp đồng JSON** (`AppApiContractTest`): với mỗi màn × vai trò, gọi `GET /app-api/<màn>` trên dữ liệu và `Clock` cố định, so với file mẫu `api/src/test/resources/app-api/<màn>/<ca>-<vai trò>.json` (cùng cách `ApiContractIntegrationTest` và `docs/api/openapi.json` giữ hợp đồng công khai). Khi so, che các trường ngẫu nhiên (`requestId`, `generatedAt`) bằng `"<masked>"`; **UUID cố định bằng dữ liệu seed xác định** (không che). Có chế độ cập nhật `-Dapp-api.update=true` ghi lại file và **đưa file vào diff của PR** để người duyệt thấy thay đổi hợp đồng. File mẫu là thứ frontend mới về sau dựa vào (và có thể sinh kiểu TypeScript từ đó). Mỗi màn thêm `docs/app-api/<màn>.md` (một trang: đường, tham số, mã lỗi, ví dụ), không vào OpenAPI công khai.
3. **Test song song HTML–JSON** (`XxxParityTest`): cùng người, cùng tham số → danh sách id hàng của bảng HTML bằng `data.rows[].id` của JSON, và `can.*` bằng với nút có/không trong HTML. Bắt lỗi lệch giữa hai nơi dùng chung `view`.

Test chung (một lần, mở rộng dần):
- **`AppApiBoundaryTest`**: duyệt mọi `@RequestMapping` dưới `/app-api` → chưa đăng nhập 401; POST thiếu CSRF 403; id của client khác 404 **cùng thân** với id không tồn tại; ngôn ngữ `vi` và `en` đều ra nhãn (không để lộ khoá thô); mọi endpoint gọi `ScreenAccess`.
- **`ThinControllerScanTest`**: quét như 1.1.4 và 1.3.
- **`ConsoleMessageBundlesTest`** (đã có) bao phủ khoá mới `app.*`: mỗi khoá có ở `messages.properties` (EN, mặc định) **và** `messages_vi.properties`; `ConsoleTextInTemplatesTest` cấm chữ cứng trong template mới.
- Test ngân sách SQL hiện có (`Console*QueryBudgetTest`) thêm một phép đo qua `/app-api` để chứng minh không tăng câu.

### 3. Cấu trúc thông tin theo vai trò (đề xuất, chờ duyệt)

Nguyên tắc: **menu là tên việc của người dùng, không phải tên chức năng hệ thống**; mỗi mục chính là một nhóm trang có tab; **bỏ hẳn nhóm "Thêm"**. Menu là **view model** (`AppNav`) do `AppNavService` dựng từ `Viewer` và `ScreenAccess`, thay `RoleNavAdvice`, `ProjectNavAdvice` và phần menu của `layout.html`; HTML dựng từ `AppNav`, `GET /app-api/me` trả cùng `AppNav`.

| Vai trò | Menu chính (thứ tự) | Ghi chú |
| --- | --- | --- |
| **SELLER** | **Việc của tôi** · **Listing** · **Cảnh báo** · **Xuất file** | Việc của tôi = việc cần làm (listing có lỗi/cảnh báo/rủi ro mới, thay đổi chưa xuất, góp ý của người duyệt) chỉ của mình. Listing gồm Kho, Tạo mới, Nhập dữ liệu. Xuất file gồm "Xuất" và "Thay đổi chưa xuất". |
| **LEAD / REVIEWER** | như SELLER **thêm** **Duyệt** · **Tình hình project** | REVIEWER không có Xuất file (và Việc của tôi là việc duyệt): Q3. Duyệt gồm Hàng đợi duyệt và Thông báo duyệt. Tình hình project = bảng điều hành của project (ADR-074). |
| **OWNER (CCO)** | **Tổng quan rủi ro trademark** (4 project) · **Cảnh báo toàn công ty** · **Cài đặt** | Từ Tổng quan đi sâu vào Tình hình của từng project, từ đó tới Kho/listing; Ctrl+K vẫn tìm mọi listing (Q2). |
| **ADMIN** | **Quản trị** | Gom trang kỹ thuật (đoạn dưới). ADMIN không thuộc project thì không có menu việc; nếu cũng là LEAD thì thêm menu LEAD. |

Thanh trên mọi trang: chọn project (khi có nhiều), tìm nhanh Ctrl+K (đã có), ngôn ngữ, tài khoản. **Cài đặt** (OWNER, LEAD): tab Project, Thành viên, Brand, Tài khoản & template, Hồ sơ rule, Mẫu SKU. **Quản trị** (ADMIN): Watchlist, Thống kê, Báo cáo, Báo cáo pilot, Khoá API, Sẵn sàng, Rà nền (audit), Thay đổi chính sách, Hàng duyệt case, POD, Kiểm cụm từ, Kiểm nhanh, công cụ Sheet cũ (khi bật), Style guide (khi bật). **"Đồng bộ trademark", "ruleset", "backtest" hôm nay không có trang trong console** (chạy bằng profile/CLI); ADR này **không tạo** các trang đó, chỉ chừa chỗ trong Quản trị (Q8).

**Giữ mọi đường cũ, không 404.** Mọi `/console/...` hiện có vẫn trả đúng trang; chỉ **mục menu được đánh dấu "đang ở đây"** đổi theo bảng `active` → nhóm mới (mỗi `active` hiện có thuộc đúng một nhóm), và trang cũ mở được bằng liên kết, Ctrl+K hoặc tab trong nhóm. Đường mới chỉ thêm (`/app-api/...`; về sau `/app/...` ở hướng B).

**Bảng tên cũ → tên mới** (khoá ở **cả hai bundle**: `messages.properties` là EN, `messages_vi.properties` là VI; khoá mới tiền tố `app.nav.`; khoá cũ giữ cho màn classic):

| Tên cũ (khoá) | Tên mới VI (khoá mới) | EN | Ghi chú |
| --- | --- | --- | --- |
| Việc cần làm (`nav.ws.queue`) | Việc của tôi (`app.nav.mywork`) | My work | |
| Kho (`nav.ws.listings`) | Listing (`app.nav.listings`) | Listings | gồm Tạo mới (`nav.ws.new`), Nhập dữ liệu (`workspace.nav.import`) thành tab/nút |
| Xuất file (`nav.ws.export`) + Thay đổi chưa xuất (`nav.ws.changes`) | Xuất file (`app.nav.export`) | Export | hai tab |
| (chưa có) | Cảnh báo (`app.nav.alerts`) | Alerts | ADR-077 |
| Hàng đợi duyệt (`lrv.nav.queue`) + Thông báo duyệt (`lrv.nav.notices`) | Duyệt (`app.nav.review`) | Review | hai tab |
| Bảng điều hành (`nav.ws.board`) | Tình hình project (`app.nav.projectstatus`) | Project status | |
| (chưa có) | Tổng quan rủi ro trademark (`app.nav.risk`) | Trademark risk overview | CCO |
| (chưa có) | Cảnh báo toàn công ty (`app.nav.alerts.company`) | Company alerts | CCO |
| Cài đặt project (`nav.project.settings`), Thành viên (`nav.project.members`), Brand (`nav.project.brands`), Hồ sơ rule (`nav.project.rules`), Tài khoản & template (`nav.ws.accounts`) | Cài đặt (`app.nav.settings`) | Settings | năm tab |
| Watchlist (`nav.watchlist`), Thống kê (`nav.stats`), Báo cáo (`nav.report`), Khoá API (`nav.keys`), Sẵn sàng (`nav.readiness`), Rà nền (`workspace.nav.audit`), … | Quản trị (`app.nav.admin`) | Administration | các mục thành tab, nhóm theo loại |
| Kiểm nhanh (`nav.ws.quick`), Hàng loạt, Sửa trước/sau, Lịch sử, Rà theo file | Thử nghiệm (`app.nav.labs`), trong Quản trị | Labs | ẩn mặc định ở workspace |
| Trang chủ (`nav.dashboard`) | (bỏ khỏi menu; logo dẫn về trang đầu theo vai trò) | | `/console?view=home` vẫn mở được |

Tên mới **chưa được người bản ngữ đọc**; chữ VI cần được đọc lại trước khi dùng cho seller thật (như ADR-075).

**Tên sản phẩm.** "Console" → **"Listing Guard"** trên tiêu đề tab (`<title>`), logo/lockup, trang đăng nhập, e-mail và chữ "mở console" trong thông báo. Là khoá `app.name` (cả hai bundle). **Đường dẫn `/console` giữ nguyên ở giai đoạn A** (liên kết trong e-mail, bookmark, cookie, Cloudflare Access đều trỏ vào đó). Chế độ classic giữ nguyên chữ "Console" (file golden ADR-064).

**Cờ và cách ly.** `listing-guard.app.nav.enabled` (mặc định **tắt** ở bản đầu để bản đang chạy không đổi; bật ở demo trước, rồi cho LEAD, rồi seller). Tắt = menu của ADR-075 như cũ.

### 4. Lộ trình UI-1 → UI-5

Công ước lượng bằng **ngày công của một người**, đã gồm test (§2) và tài liệu; **sai số khoảng ±40%**, chưa đo; mỗi bước là một PR (hoặc hai) và một ADR hoặc phụ lục. Tổng không kể GRID-1: **khoảng 41–54 ngày công**, trong đó phần do ba quy tắc ở §7.

| Bước | Màn hình | View model | Endpoint `/app-api` | Công |
| --- | --- | --- | --- | --- |
| **UI-1 Khung app + menu theo vai trò** | khung trang, menu mới, tên "Listing Guard", cờ `app.nav` | `Viewer`, `ScreenAccess`, `AppNav`, `Coded`, `Page` | `GET /app-api/me` | **6–8**: mở rộng chuỗi bảo mật, `ApiKeyFilter`, locale, lỗi (1,5); `Viewer` và `ScreenAccess` (1,5); `AppNav` thay `RoleNavAdvice` và menu `layout.html` (2); khung test hợp đồng + quét controller mỏng (1,5); khoá vi/en, tài liệu (0,5–1) |
| **UI-2 Trang chủ theo vai trò** | **Việc của tôi** (SELLER); **Tình hình project** (LEAD, REVIEWER; dùng lại `BoardAssembler`); **Tổng quan rủi ro trademark** (CCO, 4 project) | `MyWorkView`, `ProjectStatusView`, `RiskOverviewView` | `GET /app-api/home`, `/app-api/projects/{id}/status`, `/app-api/risk-overview` | **8–12**: mỗi màn 2–3 ngày, test và ngân sách 2. **Trang chủ hôm nay 25–29 câu SQL**: màn mới đọc bảng của bảng điều hành (V71, ADR-074) và hàng đợi, **không** dùng `HealthReportService`, đích ≤ 15 |
| **UI-3 Cảnh báo** (cùng ALERT-1 / ADR-077) | **Cảnh báo** (SELLER: của mình; LEAD: project, nhóm theo seller; CCO: toàn công ty theo project); "Cần sửa ngay" và "Theo dõi"; cảnh báo nhóm; "Báo nhầm" cần LEAD/OWNER | `AlertsView` | `GET /app-api/alerts`, `POST /app-api/alerts/{id}/resolve`, `/dismiss` | **6–8 cho phần UI**, sau khi ALERT-1 (V72, bốn bảng, job cron) có service; làm cùng ALERT-1 thì viết `AlertsScreen` ngay từ đầu để service và màn chung một chỗ. **Phụ thuộc ALERT-1 chưa có mã** và nguồn trạng thái đơn nhãn (câu hỏi mở của ADR-077) |
| **UI-4 Trang listing, xuất một bấm, rồi lưới** | (a) **Trang listing**: chữ trùng nhãn tô sáng kèm **lý do** và **link USPTO**; (b) **nút "Xuất file template" một bấm** trên listing và trang bộ; (c) sau đó **lưới nhập kiểu sheet (GRID-1)** | `ListingView` (trường có `segments`, `findings[{field, range, severity, rule, mark, reason: Coded, source: {label, url}}]`, `limits`, `can`, `actions`), `ExportResultView`, `GridView` | `GET /app-api/listings/{id}`, `POST /app-api/listings/{id}/check`, `POST /app-api/listings/{id}/export`, `POST /app-api/families/{id}/export`; GRID-1: `GET/POST /app-api/families/{id}/grid`… | **(a) 8–10, (b) 5–6, (c) GRID-1 15–25 (rất thô; một ADR riêng)**. (a) dựa vào `WorkspaceAuditViews.Detail/FieldView/SegmentView` đã có (đoạn chữ, mức, gợi ý) và `FindingSources`/`sourceLinks` đã có link TSDR trong kết quả kiểm; **trang listing hôm nay 15/15 SQL và 47 thuộc tính** nên phần trích view model là phần tốn nhất (+3–5 ngày, đã tính). (b) tận dụng toàn bộ `WorkspaceExports`/`FamilyExports`/`ExportDownloads`. (c) nới ngân sách JS **riêng trang lưới** (Q7); quy tắc 3 buộc mọi kiểm giá trị đi qua server (`/check` theo lô) |
| **UI-5 Thống nhất màu/chữ/khoảng cách, dùng tốt trên điện thoại** | rà `tokens`, cỡ chữ, khoảng cách, trạng thái; **CCO mở từ e-mail trên điện thoại**: Tổng quan rủi ro, Cảnh báo, một listing | không thêm view mới | không thêm | **8–10**: nợ của `ui-audit.md` (bảng 390 px → thẻ, trang bộ ba nút chính, `landmark-unique`, chữ VI còn `HIGH/ERROR`), liên kết e-mail → đăng nhập → quay lại đúng trang (hôm nay login luôn chuyển về `/console`, Q11), thử trên Safari/Firefox/điện thoại thật (chưa từng làm) |

**Thứ tự và phụ thuộc:** UI-1 trước mọi thứ; UI-2 và UI-3 độc lập sau UI-1 (UI-3 chờ ALERT-1); UI-4(a) cần UI-1; UI-4(b) cần UI-4(a) hoặc làm riêng trên trang hiện có; UI-5 cuối nhưng token màu/chữ nên chốt sớm (đầu UI-2) để khỏi làm lại. ALERT-1, PR1b (ADR-078) và catalog delta (ADR-079) **không bị chặn** bởi ADR này và không chặn UI-1/UI-2.

### 5. Lộ trình hướng B (về sau)

Không chọn framework. Chỉ ghi điều kiện và cách chạy song song.

**Điều kiện bắt đầu (cả năm phải đúng):**
1. UI-1 đến UI-3 đã chạy ổn **ít nhất một bản phát hành** ở HappyC, test hợp đồng xanh, không lỗi phát sinh do lệch HTML–JSON.
2. **Ít nhất ba màn** có `/app-api` và file mẫu hợp đồng, kể cả một màn có hành động ghi (xuất, xử lý cảnh báo).
3. Có người/đội nhận bảo trì frontend (kỹ năng và thời gian thật).
4. Quyết xong cách phục vụ: **cùng gốc với backend** (cùng cookie, cùng tunnel, không CORS).
5. Migration Jackson 2 → 3 (ADR-020) **đã xong hoặc có kế hoạch** (rủi ro 4): hợp đồng JSON là thứ bảo vệ việc chuyển này.

**Chạy song song, từng màn:**
- Mỗi màn mới có đường đẹp `/app/<màn>` (frontend) cạnh `/console/<màn cũ>` (Thymeleaf). **Cùng đăng nhập, cùng cookie, cùng `/app-api`**; không có phiên thứ hai.
- Cờ **theo màn và theo nhóm người dùng**: `listing-guard.app.<màn>.enabled`, danh sách client hoặc vai trò được thấy. HappyC: LEAD trước, seller sau.
- Trang HTML cũ hiện một dải "Dùng bản mới" khi màn mới bật cho người đó; bản mới có nút "Về bản cũ" **trong suốt giai đoạn song song**.
- Bước đầu chọn màn **ít ghi và nhiều đọc** (Tổng quan rủi ro, Cảnh báo); màn nặng (trang listing, lưới) sau cùng.

**Khi nào gỡ template cũ** (từng màn, đủ cả bốn):
(a) màn mới bật cho mọi người dùng thật ≥ 2 bản phát hành; (b) bộ test song song HTML–JSON và test hợp đồng xanh suốt thời gian đó; (c) số lượt mở trang cũ trong 14 ngày dưới ngưỡng thoả thuận (ghi bộ đếm trước khi gỡ) và không có yêu cầu hỗ trợ về màn; (d) người duyệt đồng ý. Gỡ nghĩa là: đường cũ **trả chuyển hướng 301/302 sang đường mới** (không 404, giữ bookmark và liên kết e-mail), xoá template, CSS, JS và phần controller; **giữ `Screen`, `View`, quyền, dữ liệu**.

**Tiêu chí chọn framework** (chưa chọn): đội hiện có biết hoặc học nhanh; không phụ thuộc CDN hay dịch vụ ngoài (console hôm nay không gọi ra ngoài); gói đầu trang nhỏ trên điện thoại yếu (CCO mở từ e-mail); truy cập (axe, bàn phím, đọc màn hình) đạt như hôm nay; **sinh kiểu từ file mẫu hợp đồng JSON** hoặc đọc JSON Schema; hai ngôn ngữ và nhãn từ server (`Coded.label`) không phải dịch lại; có thành phần lưới nhập cho GRID-1 hoặc dễ nhúng một cái; build chạy trên Windows và trong CI hiện có, kiểm thử được bằng Playwright đã dùng; giấy phép và vòng đời hỗ trợ; in được (báo cáo bảng điều hành có bản in); cùng gốc và cùng phiên (không CORS).

### 6. Ngân sách và cách ly (giữ nguyên)

ADR-065 vẫn đúng cho trang HTML: HTML < 150 KB, JS < 30 KB nén, ≤ 15 câu SQL. Màn mới thêm: JSON < 150 KB trước nén; trang lưới (GRID-1) **xin ngân sách JS riêng** (đề xuất ≤ 60 KB nén, chỉ cho trang đó, Q7). Ba trang đang vượt HTML 150 KB (trang bộ, duyệt bộ, tài khoản) là nợ có từ trước, không thuộc ADR này; khi chuyển các màn đó sang view model thì **phân trang trong view** là lúc xử lý.

## Rủi ro và phần công thêm

### 7. Phần công thêm mỗi màn khi theo ba quy tắc

| Việc thêm | Màn mới | Màn cũ phải trích |
| --- | --- | --- |
| Trích view model + service (quy tắc 1) | +10–15% | **+3–5 ngày** với trang listing (47 thuộc tính), trang bộ (53), duyệt (44), hàng đợi (37); +1–2 với trang nhỏ |
| Endpoint JSON + file mẫu hợp đồng + tài liệu (quy tắc 2) | +10–15% | như nhau |
| Test view model theo vai trò, song song, biên (§2) | +10% | như nhau |
| Dọn JS có quy tắc (quy tắc 3) | +0–5% | `template-lists.js`: 1–2 ngày |

**Tổng: khoảng +25–35% công cho một màn mới so với làm thẳng bằng controller/template**, rẻ hơn viết lại màn lúc chuyển sang B (lúc đó chỉ còn phần frontend). Phần cố định 6–8 ngày của UI-1 trả một lần.

### 8. Rủi ro

1. **Làm hai lần.** Tránh bằng: không viết endpoint JSON cho màn chưa chuyển view model; `/app-api` chỉ có sau khi `Screen` tồn tại. Nếu hướng B không bao giờ làm, `Screen`/`View` vẫn là code tốt (test được, ít ràng buộc với Thymeleaf); **phần mất chỉ là controller JSON mỏng và file mẫu**.
2. **Lệch HTML–JSON.** Hai đầu ra phải dùng **cùng một `view`**; test song song (§2.3) bắt lệch.
3. **Nhãn và ngôn ngữ.** `Coded.label` theo ngôn ngữ của người xem; nếu frontend mới tự dịch từ `code` thì phải giữ hai bundle đồng bộ (đã có test).
4. **Jackson 2 → 3** (`preferred-json-mapper: jackson2` còn trong `application.yml`; Boot 4.2 cần bước này). Cách viết JSON có thể đổi âm thầm (định dạng ngày, thứ tự khoá, `null`). Test hợp đồng JSON so sánh **sau chuẩn hoá** nên bắt được. Không thêm annotation riêng của một phiên bản Jackson vào record.
5. **Cổng theo đường dẫn bị bỏ qua** (`ConsolePilot`, `ConsoleSheetToolsGate`): nếu `/app-api` không qua `ScreenAccess`, người bị chặn ở HTML vẫn xem được qua JSON. `AppApiBoundaryTest` chặn việc này.
6. **Quên thêm `/app-api` vào chuỗi bảo mật** → mở cho mọi người (chuỗi `/**` là `permitAll`). Có test 401 cho mọi đường, và nên thêm kiểm tra khởi động (`ConsoleStartupSafetyCheck` có tiền lệ).
7. **Ngân sách SQL.** Trang listing và trang bộ không còn chỗ; trang chủ mới phải ≤ 15 (hôm nay 25–29). Màn mới đọc từ bảng đã tổng hợp (ADR-074) thay vì tính lại.
8. **Người dùng thật đang dùng** (15–18 seller sắp vào): đổi tên menu gây nhầm. Cờ `app.nav`, bật dần (demo → LEAD → seller), giữ đường cũ, dải thông báo một tuần. Chữ VI chưa được người bản ngữ đọc.
9. **Cookie `SameSite=Lax` và CORS.** Nếu frontend về sau chạy ở origin khác thì phiên và CSRF vỡ. Chốt "cùng gốc" là điều kiện bắt đầu (§5).
10. **Đăng nhập từ e-mail**: `ConsoleLoginController` luôn chuyển về `/console`; CCO bấm liên kết cảnh báo trong e-mail sẽ rơi về trang đầu. Cần tham số quay lại (chỉ nhận đường nội bộ) (Q11).
11. **Hai menu cùng tồn tại** trong giai đoạn bật cờ từng phần: test kiểm mọi `active` thuộc đúng một nhóm mới.
12. **Phạm vi lan.** ADR này **không** sửa 33 controller cũ; sửa hàng loạt là ADR khác.

## Hệ quả

- Cấu trúc menu theo việc của người dùng: seller thấy 4 mục, CCO 3 mục, thay vì 3–7 mục chính cộng tới 28 mục trong "Thêm".
- Từ UI-1 mỗi màn có **một view model và một đầu ra JSON** cùng quyền; hướng B trở thành việc **viết frontend** chứ không phải viết lại backend.
- Quy tắc "trang X mở cho ai" có **một nơi** (`ScreenAccess`) thay vì interceptor, filter, `th:if` và advice.
- Thêm một gói `app` và khoảng 25–35% công mỗi màn mới; khung (UI-1) 6–8 ngày một lần.
- Không đổi dữ liệu, quyền, job, cảnh báo, `/api/v1`. Chế độ classic không đổi byte.

## Chưa làm / câu hỏi cần quyết

Mỗi câu có **một đề xuất** (không tự chọn hướng lớn); câu 1, 2, 3, 6, 7 cần anh Đạt chốt trước khi bắt đầu UI-1.

1. **Tên sản phẩm** "Listing Guard" thay "Console" trên tiêu đề, logo, đăng nhập, e-mail. *Đề xuất: đồng ý.*
2. **CCO không có mục "Listing" trong menu** (đi sâu từ Tổng quan → Tình hình project → listing, hoặc Ctrl+K). *Đề xuất: giữ ba mục như yêu cầu; theo dõi trong pilot.*
3. **Menu REVIEWER**: Duyệt · Listing · Cảnh báo (không có Xuất file). *Đề xuất: như vậy; REVIEWER không xuất (quyền đã không có).*
4. **Không đặt số phiên bản** trong `/app-api` ở giai đoạn A. *Đề xuất: đồng ý, thêm `v2` chỉ khi frontend triển khai tách rời.*
5. **Giờ trong JSON**: offset của múi giờ console (`+07:00`) cộng `meta.timeZone`, hay UTC `Z`. *Đề xuất: offset console (người đọc JSON và file mẫu thấy giờ địa phương; dữ liệu vẫn là UTC).*
6. **Chuỗi "Sẵn sàng xuất → (duyệt) → Xuất"** (khảo sát 1f): hôm nay seller bấm "Sẵn sàng xuất" riêng, rồi (có duyệt) chờ, rồi mới xuất; nút "Xuất file" một bấm không được bỏ qua cổng. *Đề xuất: nút Xuất file chạy cổng và, khi project **không** bật duyệt và listing đủ điều kiện, chuyển "Sẵn sàng" và xuất trong **một giao dịch**; khi bật duyệt thì nút chỉ mở khi đã Đã duyệt. Đổi hành vi ADR-062/063, cần ADR hoặc phụ lục riêng.*
7. **Ngân sách JS riêng cho trang lưới (GRID-1)**: ≤ 60 KB nén chỉ cho trang đó (các trang khác giữ 30 KB). *Đề xuất: đồng ý, quyết trong ADR của GRID-1.*
8. **Trang "đồng bộ trademark", "ruleset", "backtest"** chưa có trong console. *Đề xuất: không tạo trong ADR này; Quản trị chỉ gom các trang đã có.*
9. **Link USPTO**: các phát hiện hôm nay đã có `sourceLinks` (TSDR) trong kết quả kiểm; chưa kiểm bằng mắt rằng link mở đúng hồ sơ với catalog thật, và ADR-079 có thể đổi nguồn. *Đề xuất: UI-4(a) dùng `sourceLinks` hiện có, thêm test mẫu; xác minh với nhãn thật trước khi ra seller.*
10. **Mở "Báo cáo/Thống kê" cho CCO** (hiện là `manage`: ADMIN khi pilot). *Đề xuất: không mở ở UI-1; CCO dùng Tổng quan rủi ro; xem lại sau pilot.*
11. **Liên kết trong e-mail → đăng nhập → quay lại đúng trang** (tham số `next`, chỉ đường nội bộ). *Đề xuất: làm trong UI-3 (cảnh báo e-mail trỏ vào đó), không đợi UI-5.*
12. **Công cụ Sheet cũ** (bulk, so sánh, lịch sử, rà theo file) trong Quản trị > Thử nghiệm, hay bỏ hẳn khỏi menu. *Đề xuất: giữ đường (không 404), bỏ khỏi menu cho đến khi HappyC xác nhận không dùng.*
13. **Người bản ngữ đọc chữ VI/EN** của tên mới trước khi bật cho seller.

Chưa kiểm, ghi để khỏi hiểu nhầm: chưa đo kích thước HTML/JS và số SQL bằng app chạy (số lấy từ mã và `deploy-readiness.md`); chưa đọc từng dòng của 43 controller (phân loại A/B/C là phép đếm); chưa thử với seller, LEAD hay CCO thật; chưa thử trên điện thoại thật, Safari, Firefox hay trình đọc màn hình.
