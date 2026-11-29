# ADR-069 — Amazon product families

- Trạng thái: Proposed
- Liên quan: ADR-059 (kho listing, `parent_sku`, role), ADR-062 (trình soạn, lịch sử, khoá lạc quan, nhân bản nhóm, cổng), ADR-063/064 (xuất, `exported_hash`), ADR-065 (component, ngân sách),
  ADR-066 (`ProjectAccess`), ADR-067 (cổng theo hồ sơ rule), ADR-068 (trang listing hợp nhất, `DraftChecker`, panel phát hiện).
- Phạm vi: **F-1** — bộ sản phẩm Amazon: khái niệm bộ, danh sách theo bộ, trang bộ dạng lưới, lưu cả bộ một giao dịch, trạng thái và người phụ trách của bộ, cổng theo bộ, lịch sử bộ, nhân bản bộ.
  **Không** gồm: thêm child vào bộ đã đăng và mẫu SKU (F-2), luồng duyệt và góp ý theo bộ (P-2; ADR này chỉ để chỗ: khoá của bộ là listing parent), xuất chỉ các child đã đổi (đã có `exported_hash` theo
  từng listing, màn hình xuất không đổi). Không đổi `/api/v1`, SDK, MCP, ruleset, `analysisVersion`, OpenAPI.
- Số ADR và migration: 038 để dành, 066/V63, 067/V64, 068/V65 đã merge; **069 và V66** là số trống tiếp theo trên `origin/main`. Đã kiểm `git ls-remote --heads origin` và
  `git diff --name-only origin/main...<nhánh>` của các nhánh còn mở, và không có PR mở nào thêm `ADR-069`… hay `V66`….

## Bối cảnh

Seller HappyC quản lý Amazon theo **bộ**: một parent và 2–65 child, mọi cột có thể khác nhau giữa các child (puzzle 500/1000 piece có title khác nhau; jersey khác màu nhưng dùng chung bảng size).
Sai thường sai cả bộ, đôi khi chỉ 1–2 child; thêm child sau khi đăng rất thường xuyên; **duyệt nguyên bộ**; seller tự tải file lên sàn nên có thể xuất chỉ các child đã đổi. Hôm nay danh sách và trang
chi tiết coi mỗi child là một listing riêng (ADR-068 §2 để lại đúng chỗ này cho F-1: `eligible()`), nên sửa một cột ở 30 child là 30 lần mở trang.

## Quyết định

### 1. Cờ và nguyên tắc "tắt là như cũ"

`listing-guard.workspace.families.enabled` (mặc định `false`; cần workspace, console **và** `listing-page.enabled`, vì lưới dựng từ `DraftChecker` và panel phát hiện của ADR-068). Mọi bean mới mang
`@FamiliesEnabled`. **Tắt thì: không bean, route `/console/workspace/families/**` là 404, danh sách có một dòng cho mỗi listing như cũ và không có nút chuyển, trang chi tiết và trang soạn của parent và child là
trang cũ (không chuyển hướng), "Sẵn sàng" và "Về Nháp" theo từng listing như cũ, V66 không được đọc hay ghi.** Bằng chứng: `FamiliesDisabledIntegrationTest` (bean, route, trang, danh sách, trạng thái, bảng
V66 rỗng), so sánh từng byte HTML của danh sách, trang chi tiết và trang soạn giữa `origin/main` và nhánh này với cờ tắt (ghi ở "Đã làm để chứng minh"), và bộ test kho chạy với cờ tắt. Chỗ đổi
template thêm `th:if`/`th:unless` hoặc phần tử có `th:if` **cùng dòng** với phần tử cũ, nên HTML không đổi.

### 2. Khái niệm bộ và thiết kế: dòng parent làm gốc, không có bảng `workspace_family`

Một **bộ** là dòng parent của một tài khoản Amazon và các listing có `parent_sku` bằng SKU của nó (cùng tài khoản, chưa xoá). Listing Amazon không có parent và không có child là **bộ một dòng** và
giữ trang listing của ADR-068; Etsy không có bộ (một listing = một SKU, nhiều lựa chọn bên trong). Bộ **không phải** một bảng: nó được suy ra từ `(account_id, parent_sku)`.

Đã cân nhắc hai thiết kế:

| | Bảng `workspace_family` (id, trạng thái, người phụ trách) | **Dòng parent làm gốc** (chọn) |
| --- | --- | --- |
| Nguồn sự thật của trạng thái và người phụ trách | Hai chỗ: bảng bộ và cột `status`/`owner_account_id` của từng listing (xuất, cổng, danh sách, lọc đều đọc cột của listing) → phải giữ khớp | **Một chỗ**: cột của dòng parent; child đi theo |
| Chỗ phải bảo trì khi `parent_sku` đổi | Nhập, trình soạn, khôi phục, nhân bản, F-2 (thêm child) đều phải nhớ gán/gỡ `family_id` | Không có gì để bảo trì: `parent_sku` **là** quan hệ |
| Bộ có child mồ côi | Hàng bảng bộ không có parent, ý nghĩa mơ hồ | Là trạng thái tự nhiên: không có dòng parent |
| Khoá cho P-2 (duyệt, góp ý theo bộ) | `family_id` | `id` của listing parent (khoá ngoại ghép `(id, client_id)` đã có) |
| Nhược | — | Khoá bộ đổi nếu parent bị xoá rồi tạo lại (các lượt lưu của bộ vẫn theo `parent_sku`); `role` có thể cũ (xem dưới) |

Điều kiện đã đòi và cách đạt:

- **Một nguồn sự thật**: trạng thái và người phụ trách của bộ là của dòng parent. Child **đi theo**: đổi trạng thái hay người phụ trách của bộ ghi **mọi** thành viên trong **một giao dịch** dưới khoá tài khoản
  (`FamilyService.markReady/markDraft/changeOwner`). Cột của child vẫn tồn tại vì xuất, danh sách và cổng đọc theo listing, nhưng không ai đặt nó riêng:
  - **Về Nháp lây**: sửa nội dung một thành viên đang "Sẵn sàng xuất" (`ListingEditor.write`), hay đưa một thành viên về Nháp (`ListingStatusService.markDraft`), đưa các thành viên khác về Nháp theo
    (`FamilyHooks.followDraft`; chỉ thành viên "Sẵn sàng xuất" với sửa nội dung, mọi thành viên chưa Nháp với "Về Nháp"). Thành viên đã Xuất/Đang bán mà được sửa thì **giữ trạng thái**, và thành viên đó hiện "Cần xuất lại"
    nhờ `exported_hash` như cũ.
  - **Sẵn sàng chỉ ở bộ**: `ListingStatusService.markReady` với một thành viên của bộ trả `Result.FAMILY` ("thuộc một bộ: đổi trạng thái ở trang của bộ") và không đổi gì.
  - Nếu dữ liệu cũ hay một đường khác để lệch (child không cùng trạng thái hoặc người phụ trách với parent), trang bộ **báo lệch** ("n child không cùng trạng thái…") và cách chữa duy nhất là "Đưa cả bộ về Nháp".
- **Child mồ côi** (parent_sku không có listing) được gom lại thành một bộ không có gốc: trang bộ báo "Thiếu parent", **không có trạng thái** và không nút Sẵn sàng/Về Nháp/Người phụ trách (không có nguồn sự thật để
  ghi), nhưng lưới vẫn sửa và lưu được (để chữa `parent_sku`). Địa chỉ của bộ mồ côi là listing child đầu tiên theo SKU. Danh sách hiện chip "Thiếu parent" trên dòng bộ.
  Nhập file từ chối child có parent không có trong file hay tài khoản (như cũ), nên mồ côi sinh ra khi parent bị xoá.
- **`role` không phải căn cứ**: `role` của parent chỉ đặt lúc nhập, và trình soạn không cập nhật nó khi một child được thêm sau. Vì vậy "listing này có trong bộ không" là câu hỏi
  `WorkspaceListings.familyKeyOf` (một câu, theo `parent_sku` và theo child tồn tại), không đọc `role`. Một parent chưa có child, hay một child "không có parent" (role CHILD nhưng parent_sku trống bị
  trình soạn từ chối từ trước), được trang listing đón; `ConsoleWorkspaceListingController.shows` thay `eligible` khi cờ bật.

### 3. Dữ liệu (V66, chỉ thêm)

`workspace_family_save` (mỗi lượt lưu, đổi trạng thái hay đổi người phụ trách cả bộ: client, tài khoản, `parent_sku`, listing gốc, loại `SAVE`/`STATUS`/`OWNER`, ai, khi nào, số listing đã ghi và giữ nguyên;
**không có text**), cột `workspace_listing_history.family_save_id` (null cho mọi lượt cũ, khoá ngoại ghép, `ON DELETE SET NULL (family_save_id)`), và `workspace_family_pref` (theo từng người: kiểu hiển thị
của danh sách và cột người đó thêm vào lưới của một template). Mọi bảng có `client_id`, con trỏ tới cha bằng `(id, client_id)`, tên bắt đầu `workspace_`; `workspace purge` xoá hai bảng (trước
`workspace_listing`), `workspace export` ghi `family-saves.json` (số liệu, không text). Khi cờ tắt `snapshot()` giữ nguyên câu SQL cũ (không nhắc cột mới).

### 4. Danh sách theo bộ

Tài khoản Amazon **mặc định hiện một dòng mỗi bộ**; Etsy và listing Amazon đứng một mình là dòng đơn. Hai câu SQL, **không phụ thuộc số child**: trang các bộ (`GROUP BY` tài khoản và khoá bộ, cùng bộ lọc
`filtered()` của danh sách, nên **lọc và tìm kiếm khớp cả child nhưng trả về bộ**; đếm theo bộ) và số liệu của các bộ trên trang (`unnest` + một lần `LEFT JOIN` kết quả rà: parent, số child, tiêu đề và
trạng thái của parent, trạng thái rà xấu nhất — `NEW_RISK` > `ERROR` > `WARNING` > chưa đủ > chưa rà > sạch — kèm số thành viên ở mỗi trạng thái, người phụ trách, lần đổi cuối). Mở rộng để xem child là
htmx (`GET /families/{id}/rows`, nút có liên kết dự phòng khi không có script). Nút **Theo bộ / Theo từng dòng** (`?view=`) nhớ theo người dùng. Trong kiểu theo bộ, thanh thao tác chỉ còn "Nhân bản" (kèm child);
đổi trạng thái và xuất là việc ở trang của bộ (chọn một dòng bộ không chọn 66 listing).

### 5. Trang bộ `/console/workspace/families/{id}`

`{id}` là listing parent (hay child đầu tiên của bộ mồ côi); id của **bất kỳ** thành viên nào cũng mở được và chuyển (302) về `{root}?focus={id}` (link cũ, thông báo email, tìm kiếm; `/listings/{id}` và
`/listings/{id}/edit` của parent hay child cũng vậy, kèm query của danh sách và thông báo flash). Listing đứng một mình chuyển về trang listing. Project không được phép là 404; REVIEWER, SELLER không phụ trách
và project đang tắt chỉ đọc (không ô nhập, không nút ghi); POST bị từ chối 403 (404 ngoài project).

- **Đầu trang**: parent SKU, project, tài khoản, brand, số child, trạng thái bộ (của parent), người phụ trách, tóm tắt rà theo số child (lỗi / rủi ro mới / cảnh báo / sạch / chưa rà), nút Lưu cả bộ, Kiểm thử,
  Nhân bản bộ, Xuất (POST màn hình xuất với mọi thành viên), Lịch sử. Chỗ cho Thêm child (F-2) và Gửi duyệt (P-2) chưa có phần tử.
- **Lưới**: dòng là parent rồi từng child; cột là các trường đã gán (title, bullet, từ khoá, mô tả, giá, số lượng), thuộc tính biến thể (màu, size), và các cột người dùng thêm (`workspace_family_pref`, theo người
  và template). Tên ô `v.<id listing>.<khoá cột>`, phiên bản `ver.<id>`. Cột có giá trị giống nhau ở **mọi child** (không tính parent, và cần ≥ 2 child) hiện nhãn **Chung** kèm ô sửa ở đầu cột;
  cột khác nhau hiện "các child khác nhau". Cột dài mở trong drawer (script chép chữ vào và ra; không có script thì ô là textarea bình thường).
- **Ba thao tác trên cột**, đều là hàm thuần `FamilyOps` (test không cần server) và đều **xem trước rồi mới áp dụng** (bảng "hiện tại / sẽ thành", tổng số ô, các vấn đề), áp dụng chỉ **điền vào lưới** (chưa lưu):
  1. *Chung*: cùng một giá trị cho mọi child (parent không đổi).
  2. *Áp dụng giá trị này cho cả bộ*: chép một ô sang cùng cột của mọi dòng khác, **kể cả parent** (ô đang chọn do script ghi vào một ô ẩn; không có script thì dùng "Chung").
  3. *Mẫu theo cột*: `{base} - {color}`; `{base}` là giá trị của parent ở **cột đang điền**; tên khác là cột đang hiện, so như khi đoán cột (không dấu, chữ và số; `color` cũng là `color_name`). Tên không có cột
     nào → **không điền gì** và nêu tên; child có giá trị trống ở tên đó bị **bỏ qua và nêu SKU** (không bao giờ ghi title có lỗ hổng). Không có escape cho dấu ngoặc nhọn (chưa cần).
  Ô thuộc dòng người dùng không được sửa không bao giờ nằm trong kế hoạch.
- **Rà**: kiểm thử các dòng **đã đổi** (`DraftChecker`, một lần tính một yêu cầu cho giới hạn tần suất, không ghi DB); `DraftChecker.MAX_LISTINGS` **tăng từ 65 lên 66** (parent + 65 child: ADR-068 ghi
  "64 child", số của seller là 65). Ô có phát hiện được tô bằng **chữ + hình + kiểu viền** (liền cho lỗi, đứt cho cảnh báo), không chỉ màu; bảng **tóm tắt theo rule** ("Lỗi X — 12 listing") bấm để lọc
  dòng (liên kết `?rule=` hoạt động không cần script, script lọc tại chỗ); panel chi tiết của một dòng là `findingsPanel` của ADR-068, tải khi mở (kết quả đã lưu) hay in ngay (kết quả kiểm thử, có chữ
  "chưa lưu" và không có nút phản hồi).
- **Lưu cả bộ** (`FamilyService.save`): một giao dịch dưới khoá tài khoản. Listing mà chữ gõ vào không đổi → **không ghi** (không version, lịch sử, sự kiện); mỗi listing đổi đi qua `ListingEditor.save`
  (`ListingContent`, version, lịch sử kèm `family_save_id` chung, sự kiện `ListingSaved` cho rà nền). Một listing không lưu được (ô quá dài, parent không có…) → **không ghi gì** (422, nêu SKU).
  Bộ đang "Sẵn sàng xuất" mà có listing đổi → **cả bộ về Nháp trước khi ghi** (cũng để version mà các bước sau dùng là version mới).
- **Khoá lạc quan theo từng listing**: mỗi dòng gửi version nó được dựng từ. Dòng bị người khác lưu sau đó mà người dùng **không đổi ô nào** (so với bản lịch sử ở version đó) không phải xung đột và **không bị
  ghi đè**; dòng người dùng đổi mà version đã khác → **409, không ghi gì**, trang liệt kê **mọi** ô trùng (bảng "lần lưu kia đổi gì" và "bạn đã gõ gì" bằng `diffViewer`), chữ đã gõ còn nguyên trong lưới và
  version giữ là version cũ (lưu lại cùng chữ vẫn bị từ chối cho đến khi tải lại).
- **Lịch sử bộ** `…/history` và `…/history/{lượt lưu}`: các lượt lưu (loại, ai, khi nào, số listing đã ghi/giữ nguyên) và, cho một lượt, khác biệt theo từng child và từng ô (đọc từ lịch sử của listing ở
  version đó và version trước). Lịch sử của listing chỉ giữ `history-keep` bản mới nhất; lượt lưu cũ hơn nói rõ "không còn" thay vì bịa.

### 6. Cổng theo bộ

Chuyển bộ sang "Sẵn sàng xuất" (`FamilyService.markReady`) chỉ khi **mọi** thành viên qua cổng của `ListingStatusService` (cổng theo hồ sơ rule của ADR-067, hay lý do còn hiệu lực của người có quyền
`OPEN_GATE`), và parent đang là Nháp. Có thành viên bị chặn → **không ghi gì**, màn hình nêu từng listing và lý do (cùng câu chữ với trang trạng thái); LEAD/OWNER có thể mở chặn kèm lý do cho cả bộ
(lý do lưu cho đúng các listing cần). Thành viên người dùng không được đổi (người phụ trách khác), hay đổi giữa chừng → **cả bộ không chuyển** (`StatusAborted`, giao dịch rollback). "Về Nháp" cả bộ không qua
cổng. Không có đường nào làm một thành viên Sẵn sàng một mình (§2).

### 7. Nhân bản bộ

Nút "Nhân bản bộ" mở **luồng nhân bản có sẵn** (`ListingCloner`, `withChildren`, kế hoạch SKU, xem trước, giữ các cột chưa gán) với parent đã chọn; sau khi ghi, `clone/commit` mở **thẳng trang bộ mới**.
Listing Amazon có parent mở từ bất kỳ đâu chuyển tới trang bộ, cuộn tới dòng của child đó (§5).

### 8. Hiệu năng

Mục tiêu: trang bộ 65 child p95 < 600 ms và ≤ 15 câu SQL (tải theo lô: listing của bộ một câu, kiểm quyền và tài khoản, template, kết quả rà một câu, phát hiện một câu, cổng một câu cộng lý do khi có chặn, hồ sơ
một câu, cần xuất lại một câu, email, tuỳ chọn cột); danh sách theo bộ trong ngân sách danh sách của FE-1 (≤ 15 câu, p95 < 500 ms ở 100.000 listing). Số đo ở
[deploy-readiness](../deploy-readiness.md#bộ-sản-phẩm-amazon-adr-069). `ConsoleFamilyQueryBudgetTest` giữ số câu.

## Hệ quả

- Seller sửa một cột của 30 child trong một màn hình, thấy phát hiện theo ô trước khi lưu, và duyệt/gửi cả bộ.
- Hai nơi vẫn lưu trạng thái (cột của listing), nhưng chỉ **một** nơi được đặt (parent), và các đường ghi khác bị buộc đi theo; lệch (dữ liệu cũ, ghi tay vào DB) được báo chứ không tự sửa.
- Trang bộ là trang nặng theo bản chất (66 dòng × ~14 cột chữ): HTML của nó có thể vượt 150 KB của ngân sách chung (ghi trong số đo); các phần phụ (panel phát hiện của dòng) tải khi mở.
- F-2 (thêm child) chỉ cần đặt `parent_sku` và kế thừa trạng thái và người phụ trách của parent; P-2 lấy `id` của parent làm khoá bộ.

## Chưa làm / chưa xác minh / câu hỏi mở

- **Chưa xác minh với seller thật** và với file Amazon thật (tên cột trong test là giả; các trường mặc định của lưới theo `standard-targets.yaml`, mọi tên là đoán, `unverified`).
- Xuất chỉ các child đã đổi: màn hình xuất không đổi (liệt kê mọi thành viên; `exported_hash` vẫn theo từng listing); chọn "chỉ child cần xuất lại" là việc của lần sau.
- "Áp dụng giá trị này cho cả bộ" cần script (ô đang chọn); không script thì dùng "Chung". Mẫu theo cột chưa có escape cho dấu ngoặc nhọn và chỉ đọc cột đang hiện.
- Một bộ lớn hơn 66 listing mở được và lưu được nhưng "Kiểm thử" từ chối (`check.too_many`); chưa có phân trang của lưới.
- Chữ VI/EN chưa được người bản ngữ xem lại. Chưa chạy bằng Docker/Testcontainers (chạy trên PostgreSQL cục bộ của `scripts/test-db-local.sh`); CI chạy phần cần Docker.
- Component mới của thư viện: không thêm. Lưới dùng `dataTable`, `statusChip`/`auditState`, `drawerPanel`, `diffViewer`, `findingsPanel`, `tabs`, `stickyAside`; ô của lưới (`lg-fam-*`) là CSS của trang
  `workspace-family.css` — nợ: đưa `gridCell` vào thư viện và `/console/_components` khi trang thứ hai cần nó.
