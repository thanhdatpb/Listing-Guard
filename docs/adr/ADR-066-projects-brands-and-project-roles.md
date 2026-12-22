# ADR-066 — Projects, brands and project roles

- Trạng thái: Proposed
- Liên quan: ADR-020 (Boot 4, `ConsoleRole`), ADR-027, ADR-031 (watchlist), ADR-053 (account import, trang Sẵn sàng), ADR-059 (quyền kho), ADR-060, ADR-061 (khoá phân tích có watchlist version),
  ADR-062, ADR-063, ADR-064, ADR-065 (thư viện component, ngân sách hiệu năng).
- Phạm vi: project, brand, thành viên theo project, cài đặt project, vai trò cấp client `OWNER`, dịch vụ quyền một chỗ, watchlist theo project, chọn project ở console, nhập theo project, lệnh admin
  thiết lập lần đầu. **Không** gồm: hồ sơ rule theo project (R-1), bộ sản phẩm và mẫu SKU (F-1/F-2), luồng duyệt và góp ý (P-2). Không đổi `/api/v1`, SDK, MCP, ruleset, `analysisVersion` của `/checks`,
  OpenAPI, cách tính kết quả kiểm.
- Số ADR và migration: 038 để dành, 065 và V62 là UX-0 (đã merge); **066 và V63** là số trống tiếp theo trên `origin/main`. Đã kiểm `git ls-remote --heads origin` và cây `docs/adr`,
  `api/src/main/resources/db/migration` của mọi nhánh còn mở: không nhánh nào thêm `ADR-066`… hay `V63`….

## Bối cảnh

HappyC có 4 project (Happy, Creative, Global, Pilot Website) và sẽ thêm nữa. Mỗi project có nhiều brand và nhiều tài khoản bán; **mỗi tài khoản Amazon có đúng một brand**. Seller R&D viết listing, người
duyệt chỉ góp ý (không sửa), seller tự tải file lên sàn sau khi được duyệt. CCO quản lý chung mọi project và đang trực tiếp quản lý hai project chưa có lead.

Hôm nay hệ thống chỉ có client → tài khoản bán → listing; vai trò `ADMIN`/`MEMBER` cấp client (MEMBER xem cả kho của client, ADR-059); brand là một ô chữ của tài khoản bán; watchlist là một danh sách cho
cả client (ADR-031). Không có cách nói "người này chỉ làm project này", và một seller không nên thấy listing của project khác.

## Quyết định

### 1. Cờ và nguyên tắc "tắt là như cũ"

`listing-guard.workspace.projects.enabled` (mặc định `false`; cần `listing-guard.workspace.enabled`). Mọi bean mới mang `@ProjectsEnabled` (`ConditionalOnExpression` của hai cờ): **tắt thì không có bean,
không có đường dẫn (404), không có mục menu, không có bộ chọn, không có ô brand, và V63 không được đọc hay ghi**. Các điểm chung được sửa (`WorkspaceAccess`, `WatchlistService`, `AuditContexts`…) gọi
cùng các câu SQL cũ khi cờ tắt; chỗ đổi markup chỉ thêm `th:if` hoặc phần tử có `th:if` đặt **cùng dòng** với phần tử cũ, nên HTML không đổi từng byte. Bằng chứng: các file golden `ConsoleClassic*GoldenTest`
(menu và trang chủ), toàn bộ test kho chạy với cờ tắt, và `ProjectsDisabledIntegrationTest` (không bean, 404, không chữ nào của project trên trang, bảng V63 rỗng sau khi dùng kho, `OWNER` không gán được).

### 2. Mô hình dữ liệu (V63, chỉ thêm)

| Bảng | Nội dung |
| --- | --- |
| `workspace_project` | client, tên (duy nhất trong client, không phân biệt hoa thường), mã ngắn, mô tả, bật/tắt. |
| `workspace_project_setting` | (project, khoá, kiểu `STRING`/`BOOLEAN`/`INTEGER`/`ENUM`, giá trị): PR sau thêm khoá, không đổi schema. Khoá và giá trị mặc định nằm ở `ProjectSettings`. |
| `workspace_brand` | client, project, tên (duy nhất trong project, không phân biệt hoa thường), **mã ngắn** (duy nhất trong project; dùng trong mẫu SKU ở F-2), bật/tắt. |
| `workspace_project_member` | (project, tài khoản console, vai trò `SELLER`/`REVIEWER`/`LEAD`); một người nhiều project. |
| `workspace_account` (+2 cột) | `project_id`, `brand_id`, đều nullable. Khoá ngoại ghép `(project_id, client_id)` và `(brand_id, project_id)`: **DB không cho** gắn brand của project khác hay của client khác. Cột chữ `brand` cũ **giữ nguyên** và được giữ khớp tên brand. |
| `workspace_project_watchlist` + `_entry` | cùng hình với watchlist client (V38), khoá theo project. |
| `workspace_project_pref` | project người dùng chọn lần cuối. |
| `workspace_listing_transfer` | mỗi lần chuyển listing của một người sang người khác: project, từ, sang, ai chuyển, số lượng. Không chứa text listing. |
| `account.role` | ràng buộc `ck_account_role` thêm `OWNER`. |

Mọi bảng mang `client_id`, con trỏ tới cha bằng `(id, client_id)`, tên bảng bắt đầu `workspace_` nên `workspace purge`/`export` xử lý (xem §9). **Không thêm `brand_id` hay `project_id` trên listing**: listing lấy
project và brand qua tài khoản bán của nó. Tài khoản Amazon **bắt buộc** một brand (kiểm ở dịch vụ khi tạo/đổi, vì tài khoản cũ chưa có); shop Etsy brand tuỳ chọn; một brand gắn được nhiều tài khoản.

**Bật cờ lần đầu** (`ProjectMigration`, một giao dịch dưới khoá hàng client, chạy lúc khởi động và, nếu sót, ở request đầu của client): client có tài khoản bán chưa thuộc project nào được project
**"Mặc định"**; mọi tài khoản vào đó; mỗi chữ brand cũ khác nhau (không phân biệt hoa thường, cắt khoảng trắng) thành một brand (mã ngắn tạo từ tên) và được gắn cho các tài khoản đã ghi chữ đó; mọi
`MEMBER` của client thành `SELLER` của project (để ai xem được gì trước đây vẫn xem được). `ADMIN` **không** được thành viên mặc định và không ai tự thành `OWNER`. Tài khoản Amazon chưa có brand được liệt
kê ở trang Tài khoản và Brand để lead gán. Chạy lại không đổi gì. Client chưa có tài khoản bán không bị đụng: project đầu tiên do OWNER/ADMIN tạo hoặc do lệnh `project import`.

### 3. Vai trò và ma trận quyền

Vai trò cấp client: **`OWNER`** (CCO: mọi project, làm việc của LEAD ở mọi project, tạo/sửa project), **`ADMIN`** (quản trị hệ thống: cấu hình, catalog, khoá API, tạo project, người dùng; **không** mặc nhiên
duyệt, sửa, nhập hay xuất listing), `MEMBER` (chỉ thấy project được giao). Vai trò trong project: `SELLER`, `REVIEWER`, `LEAD`. `OWNER` chỉ có hiệu lực khi cờ bật: với cờ tắt không job nào gán được (lệnh
`account role` và `account import` từ chối như trước, thông báo cũ giữ nguyên) và một hàng có sẵn `OWNER` bị đọc như MEMBER.

Một chỗ duy nhất quyết định: `ProjectAccess` (canView, canEdit, canReview, canExport, canManageProject và các thao tác khác, theo người dùng, project, listing), dựa trên hàm thuần `ProjectPermissions`.
`WorkspaceAccess` chỉ uỷ quyền cho nó khi cờ bật. Y = được, O = chỉ listing mình phụ trách, N = không. Cột "ADMIN" là ADMIN không thuộc project; ADMIN có tư cách thành viên thì lấy hợp của hai hàng.

| Thao tác | OWNER | ADMIN | LEAD | SELLER | REVIEWER | MEMBER ngoài project |
| --- | --- | --- | --- | --- | --- | --- |
| `VIEW` (đọc listing, tài khoản, danh sách, tìm kiếm) | Y | Y | Y | Y | Y | N |
| `EDIT` (sửa nội dung, trạng thái, khôi phục) | Y | N | Y | O (hoặc Y với `member-edit-scope=all`) | N | N |
| `IMPORT` (nhập, tạo mới, nhân bản vào tài khoản) | Y | N | Y | Y | N | N |
| `REVIEW` (góp ý; luồng duyệt ở P-2) | Y | N | Y | N | Y | N |
| `EXPORT` (file, copy Etsy, "đã đăng") | Y | N | Y | theo `export.permission` | N | N |
| `OPEN_GATE` (mở chặn "Sẵn sàng xuất" kèm lý do) | Y | N | Y | N | N | N |
| `MANAGE_PROJECT` (hồ sơ, cài đặt, tắt, tạo project) | Y | Y | N | N | N | N |
| `MANAGE_MEMBERS` (thành viên; chuyển listing) | Y | Y | Y | N | N | N |
| `MANAGE_BRANDS` | Y | Y | Y | N | N | N |
| `MANAGE_ACCOUNTS` (tài khoản bán, template, rà lại tài khoản) | Y | Y | Y | N | N | N |
| `CHANGE_OWNER` (người phụ trách, xoá listing, chuyển) | Y | N | Y | N | N | N |
| `MANAGE_WATCHLIST` (watchlist của project) | Y | Y | Y | N | N | N |

Vai trò `DESIGNER` ([ADR-111](ADR-111-design-check-before-listing.md)) là N ở mọi ô của bảng này: người thiết kế chỉ dùng màn hình "Kiểm thiết kế", qua hàm riêng `ProjectPermissions.designChecks`.

Bảng này nằm trong `ProjectPermissionsTest` dưới dạng bảng (vai trò × thao tác, từng ô), cộng các ghi chú: REVIEWER không bao giờ sửa; ADMIN không là REVIEWER; `export.permission` chỉ đổi ô `EXPORT` của SELLER.
**Project đang tắt chỉ đọc cho mọi người, OWNER cũng vậy** (mọi thao tác ghi: `EDIT`, `IMPORT`, `EXPORT`, `OPEN_GATE`, `CHANGE_OWNER`, `REVIEW` bị từ chối; quản lý thì vẫn được). Nhập thêm cần
`listing-guard.workspace.import-roles` liệt kê vai trò của người đó (`OWNER` luôn được khi cờ bật, như `ADMIN`): với `import-roles` mặc định ở chế độ workspace (chỉ ADMIN), muốn SELLER và LEAD nhập file
phải đặt `ADMIN,MEMBER`. Quyết định này thuộc về ADR này và đổi được bằng một ô của bảng.

**Cài đặt project** (`ProjectSettings`): `export.permission` (`ENUM`, mặc định `OWNER_AFTER_APPROVAL`: người phụ trách xuất listing của mình sau khi được duyệt, LEAD/OWNER xuất mọi listing; `LEAD_ONLY`;
`ANY_SELLER`) và `review.self-approve` (`BOOLEAN`, mặc định `false`; chỉ lưu, luồng duyệt ở P-2 đọc). Hôm nay "được duyệt" là cổng hiện có của `ListingStatusService` (trạng thái "Sẵn sàng xuất"); P-2 siết lại.

Quyền vẫn đọc từ DB mỗi request (`Grants` giữ trong request, không lâu hơn), nên đổi vai trò có hiệu lực ngay. **Project không được phép là 404**, không phải 403: danh sách, chi tiết, trình soạn, lịch sử,
nhân bản, trạng thái, xuất, rà nền, trang watchlist, trang thành viên/brand; nhiều id một lúc (chọn từ danh sách) coi listing không thấy như không có. Trang quản trị của một vai trò không có quyền là 403.

### 4. Truy vấn kho, rà nền và thông báo lọc theo project được thấy

- `ListingFilter` có `projectIds` (null: cả client, hành vi cũ). Danh sách, tìm kiếm, đếm và chọn id đều qua một câu `filtered(...)`; điều kiện thêm là `a.project_id IN (...)` (tập rỗng: không khớp gì).
- `WorkspaceAccess` có `listing`, `listings`, `account`, `accounts`, `scope`: mọi controller và dịch vụ (`ListingEditor`, `ListingHistory`, `ListingStatusService`, `WorkspaceExports`, `ListingCloner`,
  `ListingImportService`, `TemplateService`) lấy listing/tài khoản qua đó. `listing()` đọc listing và project của tài khoản bằng **một** câu (`findInProject`) và nhớ project của tài khoản cho cả request.
- Rà nền: `AuditStore.counts`, `newRiskCount`, `history`, `lastAuditedAt` có biến thể lọc theo project; trang Rà nền, thẻ "rủi ro mới" của menu và trang chủ theo project được thấy.
  **Email cảnh báo** (`AlertService`): người phụ trách listing nhận listing của mình; **người điều hành project** nhận mọi listing của project đó: mọi `OWNER` và `ADMIN` của client cho mọi project,
  LEAD cho project của mình. LEAD của project khác không nhận.
- Ngân sách ADR-065 giữ: danh sách ≤ 15 câu SQL (đo 12), trang một listing 14 và 15 (con), trang chủ 29 (giới hạn hiện có 28 → 32 cho bài test này); p95 trên 100.000 listing bằng cờ tắt ([deploy-readiness](../deploy-readiness.md)). `ProjectMigration` chạy `ANALYZE workspace_account` sau lần chuyển đầu (thiếu thống kê làm trang cuối của danh sách lên 922 ms). Quyền một request đọc bằng **một** câu (project, vai trò của người đó, cài đặt
  `export.permission`). `ConsoleProjectsQueryBudgetTest`.

### 5. Watchlist theo project (mở rộng ADR-031)

Watchlist của client giữ nguyên. Thêm watchlist **riêng của project** cùng hình. Một lần quét listing của project dùng **phần hợp**: mục của client và mục của project, mục project trùng dạng chuẩn hoá với mục
client thì bỏ (client thắng) để không báo hai lần. `WatchlistService` đọc/ghi một danh sách qua `WatchlistBacking` (của client hay của project): cùng kiểm tra, cùng revision, cùng thay cả danh sách;
`activeFor(client, project)` trả phần hợp (revision = tổng hai revision; phiên bản = băm các mục đã hợp). **Khoá phân tích có cả hai**: `AuditContexts.Context.watchlistVersion` là băm phần hợp, nên đổi watchlist
project A đổi khoá của tài khoản trong A và **không đổi** khoá của project khác; `AuditTriggers.checkDrift` so ngữ cảnh theo (client, sàn, project) nên chỉ xếp hàng lượt rà lại cho project đó (test kiểm số lượt
rà trong DB). `TrademarkCheckService.check(client, project, ...)` và `available(client, project)` có thêm tham số project; project `null` là đường cũ. Trang Watchlist chọn phạm vi: "cả client" (ADMIN và OWNER đổi,
người khác chỉ đọc) và từng project được thấy (LEAD, OWNER, ADMIN đổi).

### 6. Nhập (mở rộng ADR-059/062)

Bước 1 chọn project (bộ chọn) rồi tài khoản (lọc theo project, chỉ các tài khoản người đó được ghi). Cột brand trong file (trường chuẩn `brand`, ví dụ `brand_name`) khác brand của tài khoản (so sánh bỏ khoảng
trắng thừa và hoa thường) thì bước xem trước **cảnh báo từng dòng** (`brand_differs`), **không chặn**: dòng vẫn được ghi. Nhập vào tài khoản mà người đó không được ghi (SELLER của project khác, REVIEWER) bị chặn.

### 7. Console

- **Bộ chọn project** (`scopeSwitcher` của ADR-065, thêm `scopeKeep` tuỳ chọn để giữ trường khác): "Tất cả project" cho OWNER và ADMIN; người có nhiều project có "Project của tôi"; người có một project chỉ thấy tên.
  Project đang chọn ở trong địa chỉ (`?project=<id|all>`) và **nhớ theo người dùng** (`workspace_project_pref`), dùng chung cho các trang. Mọi trang kho lọc theo nó; `auto-submit.js` đổi tức thì.
- **Project** `/console/projects` (OWNER, ADMIN): danh sách, tạo, sửa, tắt, cài đặt. **Thành viên** `/console/project-members` (LEAD project mình; OWNER/ADMIN mọi project): thêm theo email với vai trò, đổi
  vai trò, gỡ, **chuyển toàn bộ listing của một người sang người khác** (xem trước số lượng rồi mới chuyển; mỗi lần ghi vào lịch sử và lịch sử từng listing). **Brand** `/console/project-brands`
  (LEAD, OWNER, ADMIN): tên, mã ngắn, tài khoản đang gắn, danh sách tài khoản Amazon chưa có brand. Trang Tài khoản và template có ô project và brand (bắt buộc brand với Amazon). Chuyển tài khoản sang project khác chỉ OWNER và ADMIN làm được (cần quyền ở cả hai project); brand của project cũ không đi theo: tài khoản Amazon đó vào danh sách "chưa có brand" của project mới để lead gán.
- Người dùng mới **không** tạo ở đây: tài khoản console đến từ `account import` (ADR-053) và email phải nằm trong chính sách Allow của Cloudflare Access (`docs/pilot-setup-checklist.md`).
- **Menu theo quyền thực tế**: `ProjectNavAdvice` cho biết người đó làm được gì ở ít nhất một project; seller không thấy mục nào của project; lead thấy Thành viên, Brand, Tài khoản.
- Giao diện dùng thư viện component của ADR-065 (`pageHeader`, `dataTable`, `emptyState`, `statusChip`, `scopeSwitcher`), chỉ biến CSS, trạng thái có chữ và hình, chữ là key VI và EN, không thêm framework JS.

### 8. Dữ liệu và vận hành

`workspace purge` xoá thêm 8 bảng (tài khoản trước brand, brand trước project); `workspace export` ghi thêm `projects.json` (project, cài đặt, brand, người theo email và vai trò, tài khoản và brand, watchlist
project, lịch sử chuyển; không có text listing) chỉ khi client có project. Lệnh admin (profile `admin`, chỉ khi cờ bật):

```
project import <file.csv> --client=<id|tên> [--dry-run]     # cột project, project_code, brand, brand_code, email, role
project list --client=<id|tên>
```

Tất cả hoặc không gì cả: mọi dòng được kiểm trước, mọi vấn đề được liệt kê kèm số dòng; chạy lại cùng file không đổi gì. Người trong file phải có sẵn tài khoản console của client.

## Hệ quả

- Hai tầng quyền (client và project) cùng tồn tại; mọi quyết định ở `ProjectAccess`. Thêm thao tác hay vai trò = thêm một ô vào bảng và một dòng test.
- `Actor` có thêm `role`; `admin` giữ nghĩa cũ (là ADMIN). Chỗ dùng `actor.admin()` cho "toàn quyền" được thay bằng câu hỏi theo project khi cờ bật.
- Một ADMIN không còn là "toàn quyền" với listing khi cờ bật: muốn làm, ADMIN cần là thành viên hoặc OWNER. Cố ý, theo yêu cầu nghiệp vụ.
- Dùng `IN (?, ?, ...)` cho tập project (vài project) nên không cần kiểu mảng.
- Một bản nhân bản của listing ở **project khác** (chỉ người thấy cả hai làm được) vẫn được rà so với bản gốc (rule `clone_leftover_from_source`, ADR-039 §13.2). Trình soạn đã ẩn phần so sánh khi người xem không thấy project của bản gốc; việc phát hiện của rà nền có
  in chữ của bản gốc hay không **chưa được kiểm kỹ** và có thể cần ẩn tương tự.
- Nợ: chưa có thao tác chuyển tài khoản bán sang project khác từ giao diện ngoài trang Tài khoản; chưa có phân trang cho danh sách project (vài chục là đủ); `review.self-approve` chưa có tác dụng; chưa đo trên 5+ nghìn
  thành viên (không cần).

## Chưa làm, chưa đo

- Chưa chạy bằng Docker/Testcontainers (chạy trên PostgreSQL cục bộ của `scripts/test-db-local.sh`); CI sẽ chạy các test cần Docker.
- Chưa có chữ VI và EN được người bản ngữ xem lại.
- Không có bằng chứng từ file thật của HappyC: tên cột `brand_name` là giả định từ `standard-targets.yaml` (`unverified`).
