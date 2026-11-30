# ADR-070 — Family SKU patterns, added variations, family export and unexported changes

- Trạng thái: Proposed
- Liên quan: ADR-059 (kho listing), ADR-062 (trình soạn, nhân bản, lịch sử, cổng), ADR-063 (xuất, `SheetWriter`, `WorkspaceExports`), ADR-064 (`exported_hash`, "Cần xuất lại"), ADR-065 (component, ngân sách),
  ADR-066 (`ProjectSettings`, `brand.code`, `ProjectAccess`), ADR-067 (cổng theo hồ sơ rule), ADR-068 (`DraftChecker`), ADR-069 (bộ sản phẩm Amazon: khoá bộ là listing parent).
- Phạm vi: **F-2** — mẫu SKU theo project, thêm child vào bộ đã đăng, ngừng child, xuất theo bộ (ba phạm vi), màn "Thay đổi chưa xuất", customize theo bộ, lệnh `workspace roundtrip --simulate-*`.
  **Không** gồm: luồng duyệt và góp ý theo bộ (P-2; màn hình này chỉ để chỗ cho "trạng thái duyệt" ở cột trạng thái), xuất cả nhiều tài khoản trong một file, đồng bộ với sàn (không gọi API của sàn).
  Không đổi `/api/v1`, SDK, MCP, ruleset, `analysisVersion`, OpenAPI.
- Số ADR và migration: 038 để dành, 069/V66 là F-1 (đã merge); **070 và V67** là số trống tiếp theo trên `origin/main`. Đã kiểm `git ls-remote --heads origin` và cây `docs/adr`,
  `api/src/main/resources/db/migration` của mọi nhánh còn mở: không nhánh nào thêm `ADR-070`… hay `V67`….

## Bối cảnh

Mỗi project của HappyC đặt SKU một kiểu, thường là *brand + tháng năm hoàn tất + số thứ tự bộ + "N" + số thứ tự child*. Thêm biến thể (child) sau khi đã đăng "là cơm bữa"; khi chỉ 1–2 child sai, seller muốn
chỉ tải đúng các child đó; customize làm cho từng child hoặc cả bộ. Chưa có template Amazon thật. Giá trị riêng so với Google Sheet: seller không phải tự lọc dòng nào cần tải lên — hệ thống biết child nào mới, đã
sửa, đã ngừng kể từ lần xuất trước và dựng file từ đúng các dòng đó.

## Quyết định

### 1. Cờ và nguyên tắc "tắt là như cũ"

`listing-guard.workspace.families.variations.enabled` (mặc định `false`; cần workspace, console, `listing-page`, **families** và **projects**, vì mẫu SKU là cài đặt của project và brand của nó). Mọi bean mới mang
`@VariationsEnabled`. **Tắt thì: không bean, mọi route mới 404, không mục menu, không nút, không chip, không chế độ SKU mới ở trang nhân bản, V67 không được đọc hay ghi.** Chỗ đổi template chỉ thêm
`th:if` / phần tử có `th:if` **cùng dòng** với phần tử cũ, nên HTML không đổi từng byte. `VariationsDisabledIntegrationTest` (không bean, route, không dấu trên trang, bảng V67 rỗng), và so sánh từng byte HTML
của các trang cũ giữa `origin/main` và nhánh này với cờ tắt (xem "Đã làm để chứng minh").

Một ngoại lệ có chủ ý, **không phụ thuộc cờ**: trường chuẩn mới `operation` (xem §6). Nó chỉ có chữ trong danh sách trường của bước ánh xạ cột; không cột nào của template đang có được tự gán thêm trừ khi
tên cột chuẩn hoá là `updatedelete` hoặc `thaotac`, và `StandardFields` không đọc nó nên `fields`, hash và kết quả rà không đổi.

### 2. Mẫu SKU theo project

- Hai cài đặt của project (`ProjectSettings`, kiểu STRING, mặc định rỗng = "project chưa có mẫu", làm như cũ): `sku.parent-pattern` và `sku.child-pattern`. Chúng **không** nằm trong `ProjectSettings.all()` (danh sách chung của
  trang cài đặt): có trang riêng `/console/projects/{id}/sku-patterns` (OWNER, ADMIN sửa; ai thấy project thì đọc).
- Token: `{BRAND}` (`workspace_brand.code` của brand tài khoản, ADR-066), `{YYYY}` `{YY}` `{MM}` (tháng năm **tạo bộ**, múi giờ `variations.zone`, mặc định `Asia/Ho_Chi_Minh`), `{SEQ:n}` (số thứ tự bộ theo
  project + brand + tháng, đệm số 0 đến độ rộng `n`, không bao giờ cắt), `{PARENT}`, `{CHILD:n}` (số thứ tự child trong bộ), chữ cố định (`N`). Mẫu mặc định *gợi ý* (nút "Dùng mẫu gợi ý", không tự đặt):
  parent `{BRAND}{MM}{YY}{SEQ:2}`, child `{PARENT}N{CHILD}`.
- `SkuPattern` là lớp thuần (không DB): đọc mẫu, **liệt kê mọi lỗi một lúc** (token lạ, ngoặc không đóng, độ rộng 1–9, token của mẫu kia, thiếu `{SEQ}` ở parent, thiếu `{CHILD}` hoặc `{PARENT}` ở child, dấu cách, dài quá
  100 ký tự); sinh SKU; so khớp một SKU với mẫu (mã brand và SKU parent so như **chữ**, không bao giờ như regex); đọc số child từ một SKU. Mẫu có lỗi không lưu được (422) và, nếu một mẫu đã lưu hỏng về sau, bị
  bỏ qua kèm một dòng log chứ không làm gãy trang.
- **Bộ đếm** `workspace_sku_counter` (V67; khoá `(project, brand, tháng)`, khoá ngoại ghép `(project_id, client_id)` và `(brand_id, project_id)`). `SkuNumbers.lock` tạo hàng rồi `SELECT … FOR UPDATE`; ghi `advance`
  (`GREATEST`, không bao giờ lùi). Cấp số **trong giao dịch ghi bộ**, nên số không bao giờ bị cấp hai lần và không mất vì một lần ghi thất bại. Xem trước chỉ **đọc** bộ đếm (số có thể đổi nếu người khác cấp trong lúc
  đó; lần ghi tính lại và kiểm lại). Bộ đếm là **theo brand** nên nhiều tài khoản cùng brand dùng chung số; SKU vẫn duy nhất theo tài khoản.
- **Kiểm trùng luôn luôn trước khi ghi**: mỗi số được thử với `workspace_listing` của tài khoản (và với các SKU đã cấp trong cùng lô); số mà SKU đã có (ví dụ seller gõ tay `HP112602`) bị **bỏ qua**, tối đa
  `seq-attempts` (1000) lần. SKU nhập tay luôn được; SKU từ file **không khớp mẫu** là **INFO** trên trang bộ ("n SKU không phải do mẫu tạo ra", chip "SKU ngoài mẫu" ở dòng đó), không chặn gì.
- Giao diện (`project-sku-patterns.html`): hai ô, **chip token** (bấm chèn tại con trỏ; `sku-pattern.js`, module nhỏ), **lỗi ngay dưới ô** (vùng `aria-live`, htmx gọi xem trước mỗi lần đổi; không script thì nút "Xem trước"),
  **3 SKU kế tiếp** (3 bộ kế tiếp của brand đang chọn trong tháng, và 3 child đầu của bộ đầu tiên), **drawer giải thích token** (bảng token, dùng ở mẫu nào, luật đệm số và bỏ qua SKU đã có).

### 3. Áp dụng mẫu

- **Bộ mới**: ở `/console/workspace/new` của tài khoản Amazon mà project có mẫu parent, **để trống SKU** thì `FamilyNew` lấy SKU kế tiếp (số lấy trong cùng giao dịch với việc tạo, dưới khoá tài khoản); gõ SKU thì
  `ListingEditor.create` như cũ, không lấy số.
- **Nhân bản** (thay cách đặt SKU của ADR-062 khi project có mẫu): `SkuPlan.Mode.PROJECT`, `CloneSkuPatterns.forClone`. Mỗi parent (hoặc listing đứng một mình) nhận một số bộ mới, mỗi child nhận `{PARENT}` mới và số
  thứ tự trong bộ mới (hoặc, với child chọn lẻ giữ parent cũ, số kế tiếp sau các child đã có). Mặc định của trang nhân bản là chế độ này **khi project có mẫu cho loại dòng đang nhân bản**; chọn "theo mẫu" hay "gõ tay" của
  ADR-062 vẫn được. Xem trước **không** lấy số; `clone/commit` lấy số dưới khoá tài khoản đích rồi kiểm trùng lại như cũ.
- **Thêm child**: §4.

### 4. Thêm child vào bộ (drawer ba bước, `/console/workspace/families/{id}/add-children`)

Cùng một địa chỉ và một form với và không có script (htmx chỉ đổi phần thân drawer); điều đã chọn ở các bước trước đi theo hidden field. Quyền: ghi listing mới vào tài khoản (`IMPORT`) **và** sửa được parent
(`FamilyVariations.mayAdd`); REVIEWER, người ngoài project: 403/404. Không bước nào ghi gì trước nút "Tạo N child".

1. **Chọn child mẫu** (mặc định child đầu theo SKU): bảng tóm tắt 12 cột đầu có giá trị.
2. **Cột biến thể và giá trị**: chọn cột (cột thuộc tính/theme/color/size lên đầu) và dán mỗi dòng một giá trị. Ngay khi dán hiện **số hợp lệ, số trùng với child đã có** (so không phân biệt hoa thường), **số trùng trong
   danh sách dán, số dòng rỗng**, cùng "bộ có n trên 65 child". Mẫu title tuỳ chọn dùng đúng `FamilyOps.pattern` của F-1 (`{base} - {color}`; tên lạ → không điền gì).
3. **Xem trước lưới các child sẽ tạo**: SKU theo mẫu (sửa tay được; ô được đánh dấu "theo mẫu"), giá trị, title, và **kết quả `DraftChecker.checkNew`** từng dòng (không ghi DB, không tính quota, một lượt cho giới hạn tần
   suất). Dòng có SKU rỗng, quá dài, đã có trong tài khoản hay lặp trong lô là lỗi của dòng và nút "Tạo N child" bị khoá.

**Ghi** (`FamilyVariations.create`, một giao dịch dưới khoá tài khoản): kế hoạch được dựng lại, số child phải đúng số đã xem (`variations.changed`), SKU được kiểm lại (`variations.invalid`). Child là bản sao của child
mẫu **qua `ListingEditor.childOf`** (cùng `ListingContent` với nhập và lưu; bỏ cột người phụ trách và cột thao tác), `source = CLONE`, `cloned_from` = child mẫu, người phụ trách = của parent, ghi lịch sử `CLONE`, sự kiện
`ListingsImported` cho rà nền, một dòng `workspace_family_save` loại `ADD` buộc vào lịch sử của từng child. Một bộ tối đa **parent + 65 child**. **Trạng thái của child mới**: bộ đang Nháp → Nháp; bộ đang **Sẵn sàng xuất → cả bộ về Nháp**
(cái đã duyệt không còn là cái đang có), child mới Nháp; bộ đã **Xuất/Đang bán → child mới mang đúng trạng thái đó** (để trang bộ không báo "lệch trạng thái") **và nhãn "mới"** cho đến lần xuất kế tiếp.
Sau khi tạo, trang bộ mở với `?focus=<child đầu>&added=n`: cuộn tới và nhấn mạnh (thanh bên + nền + chip chữ "Mới") các dòng mới.

**Ngừng child** (`POST …/stop`, `to=stop|resume`, chọn bằng ô tick ở cột SKU, hộp xác nhận nêu số lượng): đặt/xoá `discontinued_at`, tăng version, lịch sử `STATUS`, một dòng save `STOP`. **Không xoá hàng, không xoá
SKU, không xoá lịch sử.** Parent không ngừng được.

### 5. Dấu "mới / đã sửa / ngừng" (V67 `added_at`, `discontinued_at`; không bảng trạng thái)

Ba dấu **suy ra** từ cột đã có và hai cột nullable mới (`FamilyChanges.classify`, hàm thuần):

| Dấu | Điều kiện |
| --- | --- |
| **mới** | `added_at` có, **chưa có** `exported_hash`, không ngừng — và bộ **đã từng xuất** (có thành viên có `exported_hash`) |
| **đã sửa** | có `exported_hash`, `exported_hash <> content_hash`, không ngừng (cùng phép thử với "Cần xuất lại", ADR-064) |
| **ngừng** | `discontinued_at` có, đã từng xuất, và `exported_at < discontinued_at` (sàn vẫn còn child này) |

Bộ **có thay đổi** khi đã từng xuất và có ít nhất một dòng ở một trong ba dấu; đầu trang bộ ghi "3 child chưa xuất" (hoặc "3 dòng chưa xuất" khi parent cũng đổi), chip "Có thay đổi" bên cạnh trạng thái, và liên kết tới màn hình
§8 (P-2 sẽ dùng nó để duyệt phần thay đổi). Một child ngừng mà chưa từng xuất thì không có gì để báo sàn. Một bộ chưa từng xuất **không có** "kể từ lần xuất trước": mọi dòng của nó được coi là *mới* khi chọn phạm vi (b).

### 6. Xuất theo bộ (`/console/workspace/families/export`)

Chọn một hoặc nhiều bộ (hoặc listing Amazon đứng một mình) **của một tài khoản** (khác tài khoản → `export.accounts`; tối đa 200 bộ; Etsy không có bộ). Ba phạm vi (`FamilyExports.Scope`), mỗi radio có **số dòng** cạnh nó:

- **(a) Cả bộ**: mọi child chưa ngừng.
- **(b) Chỉ child mới hoặc đã đổi** kể từ lần xuất trước (so `exported_hash`; xem §5).
- **(c) Chỉ child đang có Lỗi / cảnh báo / rủi ro mới** (kết quả rà đã lưu, `errorCount`, `warningCount` hoặc `newCount` > 0) **hoặc đã sửa sau lần xuất**. *Hệ thống không lưu kết quả rà tại thời điểm xuất nên "đã sửa sau cảnh báo"
  được xấp xỉ bằng "đã sửa sau lần xuất"*; nói rõ trong tên lựa chọn và ở "Chưa làm".

Tuỳ chọn: **kèm dòng parent** (mặc định có; với phạm vi (b) và (c) parent đi kèm khi có ít nhất một child được chọn hoặc chính nó đã đổi; một listing đứng một mình là dòng của chính nó); **kèm child đã ngừng như một dòng thao
tác "xoá"**; **giá trị cho cột thao tác**; loại: listing (bulk) hay các dòng **Amazon Custom** của cùng SKU; định dạng `.xlsm`/`.xlsx`, `.txt` (kèm bảng mã), hay text để dán (kèm dòng header, thoát `= + - @` mặc định bật ở chế độ workspace),
kiểm giá trị theo danh sách của template — **đúng các tuỳ chọn và file của ADR-063/064**, vì `FamilyExports` chỉ chọn dòng rồi trao cho `WorkspaceExports` (`Request.family`), không dựng file thứ hai.

- **Cổng**: một cổng (`ListingStatusService.verdictsOf`), **chỉ hỏi các dòng được xuất**, không hỏi cả bộ. Ở chế độ bộ, trạng thái hợp lệ của một dòng là **Sẵn sàng xuất, Đã xuất hoặc Đang bán** (một bộ đã đăng
  được xuất lại phần đã đổi mà **không** phải về Nháp rồi duyệt lại; `exported_hash <> content_hash` đã nói rõ nội dung đổi); **Nháp** vẫn bị chặn `not_ready`. Quyền `EXPORT` theo từng dòng như cũ. Dòng bị chặn hiện **riêng**, kèm
  lý do và liên kết tới dòng của nó trên trang bộ (`#row-<id>`; cổng nói về cả dòng chứ không về một ô); các dòng còn lại vẫn đi.
- **Cột thao tác**: trường chuẩn mới `operation` (kind `ACTION`, `standard-targets.yaml`, **chưa xác minh**: đoán tên cột `update_delete`; người dùng gán lại được ở ánh xạ cột). Ô của dòng được xuất mang giá trị người
  dùng nhập (mặc định để trống = **giữ nguyên giá trị của listing**); dòng ngừng mang giá trị xoá (mặc định `Delete`). Template không có cột này thì dòng xoá **không** xuất được (`operation.nocolumn`, nói rõ trong hộp
  thoại), các dòng khác không bị ảnh hưởng. Mọi chỗ ghi giá trị này có nhãn **"Chưa xác minh với template thật"** và trỏ tới `workspace roundtrip --simulate-*` (§10).
- **Sau khi xuất** (cùng giao dịch, dưới khoá tài khoản, tính lại kế hoạch và so với số đã xác nhận → `export.changed`): `WorkspaceListings.exportRow` đặt `exported_at` và `exported_hash = content_hash` của **đúng các dòng
  trong file** (dòng Sẵn sàng → Đã xuất như `release`; dòng đã Xuất/Đang bán giữ trạng thái), tăng version, lịch sử `EXPORT`; dòng bị chặn hay không chọn **không đổi gì**. Xuất Custom không đổi trạng thái hay dấu.
- **Hộp thoại**: `data-dialog-open` trên trang bộ và trên màn hình §8 (htmx đổ nội dung vào hộp; không script thì là trang). Danh sách dòng sẽ xuất **gom theo bộ, kèm lý do** (cả bộ / mới / đã sửa / ngừng / đang có phát hiện / parent);
  nút "Xuất N dòng". Sau khi xuất, **toast có số dòng và liên kết tải lại**; để tải lại được, `ExportDownloads` giữ file **trong bộ nhớ**, cho đúng người đã xuất (client + tài khoản console), `variations.download-keep` (mặc
  định 10 phút, 0 = không giữ), tối đa 50 file hoặc 64 MB, token 128 bit. Không ghi đĩa, không ghi log. Trang kết quả `/families/export/done/{token}` nói số dòng, số bị chặn, số chưa kiểm trademark; nếu không giữ file thì
  nói thẳng "file không được giữ".

### 7. Customize theo bộ (`/console/workspace/families/{id}/customize`)

Tab "Customize" của trang bộ: mỗi thành viên, có dòng customize (`workspace_customization`, theo SKU) hay chưa và nội dung tóm tắt. **"Áp dụng customize của dòng này cho cả bộ / cho các child đã chọn"**
(`FamilyCustomize.apply`): sao chép dòng nguồn **chỉ đổi ô SKU**, theo template version của dòng nguồn; **cả bộ = các child** (parent không nhận); target đã có đúng dòng đó không bị ghi lại (đếm "đã giống"); cần
`canEdit` mọi target, một dòng không được thì **cả lần không ghi gì**. Có bước **xác nhận nêu số dòng ghi và số dòng bị thay**. Xuất customize theo cùng phạm vi §6 (loại "Amazon Custom"; dòng ngừng không nằm trong đó).

### 8. Màn "Thay đổi chưa xuất" (`/console/workspace/changes`)

Theo project đang chọn (bộ chọn project của ADR-066; lọc tài khoản, người phụ trách). **Mỗi dòng là một bộ** (hoặc listing đứng một mình): số child **mới / đã sửa / ngừng**, trạng thái của bộ (cột "trạng thái cổng"; P-2
thay bằng trạng thái duyệt), lần xuất gần nhất, người phụ trách. Rỗng thì nói **"Không còn thay đổi chưa xuất"** và vì sao. Mở rộng một dòng (htmx; không script thì trang `…/changes/diff?member=`) cho **khác biệt từng
child so với bản lúc xuất**: bản lúc xuất được **tìm trong lịch sử của child** là phiên bản mà `ListingContent.hash(data, role)` **bằng `exported_hash`** (role của listing rồi các role khác: lịch sử không lưu role). Lịch sử
chỉ giữ `history-keep` bản; không thấy bản nào thì **ghi "không có bản lúc xuất", không đoán** từ phiên bản kề, thời gian hay lần xuất cuối. **Không thêm cột vào lịch sử** (một cột `content_hash` chỉ có cho phiên bản
ghi sau V67, và vô dụng cho mọi lần xuất trước nó). Child mới và ngừng được nói bằng chữ, không có khác biệt. Chọn nhiều bộ **cùng tài khoản** → "Xuất phần đã đổi" mở hộp thoại §6 với phạm vi (b). Liên kết từ thanh menu
(chế độ classic và workspace, chỉ khi cờ bật) và từ đầu trang bộ. Etsy không có ô chọn (đăng tay).

### 9. Dữ liệu (V67, chỉ thêm)

- `workspace_listing.added_at`, `discontinued_at` (TIMESTAMPTZ null); hai index một phần (`exported_hash IS NOT NULL`, `added_at IS NOT NULL`) để màn §8 không quét cả bảng.
- `workspace_sku_counter` (client, project, brand, tháng `YYYYMM`, số kế tiếp); khoá ngoại ghép; tên bắt đầu `workspace_`.
- `ck_workspace_family_save_kind` thêm `ADD` và `STOP` (thay cùng tên, mọi hàng cũ vẫn hợp lệ; `FamiliesSchemaTest` đọc V66, `VariationsSchemaTest` đọc V67).
- `workspace purge` xoá bảng bộ đếm trước brand và project; `workspace export` ghi thêm `sku-counters.json` (chỉ số) và `added_at`/`discontinued_at` vào JSON của listing (chỉ khi có). Không có text listing trong bảng mới.

### 10. Lệnh `workspace roundtrip` mô phỏng xuất phạm vi (b)

`workspace roundtrip --file=<template> [--field-row=n] --simulate-changed=<sku,sku> [--simulate-stopped=<sku,sku>] [--simulate-no-parent] [--simulate-update=<chữ>] [--simulate-delete=<chữ>]`: từ **file thật của người
dùng**, dựng đúng file mà xuất phạm vi (b) sẽ dựng (các dòng được chỉ định, parent đi kèm, cột thao tác điền giá trị), ghi `simulate.xlsm|xlsx` và `simulate.txt` vào thư mục tạm và in từng dòng với giá trị cột thao tác. Không DB, không
mạng, vẫn **chưa xác minh với template thật**: đó là cách người dùng kiểm bằng file của mình.

### 11. Hiệu năng và quyền

Mục tiêu: màn §8 p95 < 500 ms và ≤ 15 câu SQL trên dữ liệu `seed-perf-data`; hộp thoại xuất cho bộ 65 child < 1 s. Số đo ở [deploy-readiness](../deploy-readiness.md#bộ-sản-phẩm-amazon-adr-070-thêm-child-xuất-theo-bộ).
Quyền: mọi truy vấn lọc `client_id` và theo project được thấy; id ngoài tầm là 404; `ProjectAccess` là nơi duy nhất quyết định (`IMPORT` để thêm child, `EDIT` để ngừng child và áp customize, `EXPORT` để xuất).

## Hệ quả

- Seller thêm 20 màu cho một bộ đã đăng bằng một lần dán, thấy từng child được kiểm thử trước khi ghi, và tải lên sàn **chỉ các dòng cần tải**, không phải tự lọc.
- Một child mới của bộ đã đăng mang trạng thái của bộ chứ không "Nháp": đổi lại, trang bộ không báo lệch. Nhãn "mới" dựa vào `added_at` và `exported_hash IS NULL`, không dựa vào trạng thái.
- Dòng "xoá" của child ngừng chỉ đúng khi template có cột thao tác và giá trị đúng; vì chưa có template thật nên đây là **mặc định có thể sai**, được ghi rõ ở mọi nơi nó xuất hiện.
- Một bộ đã đăng xuất lại phần đã đổi **không** đi qua Nháp → Sẵn sàng; cổng vẫn chặn dòng có lỗi. Đây là thay đổi cách dùng so với ADR-063 §10 (xuất lại cần về Nháp), chỉ ở chế độ bộ (cờ bật).
- Bộ nhớ giữ file xuất vài phút (cho đúng người đó): một phiên bản của cùng file mà export đã gửi đi, không phải kho lưu mới.

## Chưa làm / chưa xác minh / câu hỏi mở

- **Chưa xác minh với template Amazon thật**: tên cột thao tác (`update_delete`), các giá trị `Update`/`PartialUpdate`/`Delete`, việc Amazon có nhận dòng parent không đổi kèm các child đổi, và tên cột trong test (giả). `workspace roundtrip --simulate-*` là cách kiểm.
- Phạm vi (c): "đã sửa sau cảnh báo" được xấp xỉ bằng "đã sửa sau lần xuất" (không lưu kết quả rà theo phiên bản xuất).
- Customize: chưa có `exported_hash` riêng nên phạm vi (b) của customize theo **dòng listing** đã đổi; việc dòng customize tự nó đổi sau lần xuất customize chưa được theo dõi. Sao chép customize chưa gồm "thêm child kèm customize của child mẫu".
- Stop child còn bị cổng chặn như mọi thành viên khi "Sẵn sàng xuất" cả bộ; chưa có "bỏ qua child ngừng". Một bộ trên 66 listing vẫn mở được nhưng "Kiểm thử" từ chối (ADR-069).
- Mẫu SKU: một child có `{BRAND}` ở mẫu child dùng mã của brand tài khoản; chưa hỗ trợ ký tự thoát cho dấu ngoặc nhọn trong chữ cố định. SKU của bộ mới tạo lúc tháng đổi dùng tháng của lúc ghi.
- Chữ VI/EN chưa được người bản ngữ xem lại. Chưa chạy bằng Docker/Testcontainers (chạy trên PostgreSQL cục bộ của `scripts/test-db-local.sh`); CI chạy phần cần Docker.
- Câu hỏi mở: (1) có nên cho bỏ qua child ngừng khi tính cổng của cả bộ? (2) nút "Xuất phần đã đổi" có nên đồng thời đưa bộ về "Có thay đổi" cho đến khi seller xác nhận đã tải lên sàn (P-2)? (3) giữ file xuất trong bộ nhớ có nên
  tắt ở môi trường nhiều replica (mỗi replica một bộ nhớ riêng)?

## Đã làm để chứng minh

- **Test** (PostgreSQL cục bộ của `scripts/test-db-local.sh`; chưa chạy bằng Docker/Testcontainers): `SkuPatternTest` (10, không DB), `VariationsSchemaTest` (2), `VariationsServiceIntegrationTest` (13: sinh SKU, **bộ đếm song song không trùng ở DB**,
  nhập tay, ngoài mẫu, thêm nhiều child có dòng trùng/rỗng, trạng thái "Có thay đổi", ngừng child), `FamilyExportIntegrationTest` (13: từng phạm vi ra đúng các dòng, `exported_hash` chỉ ở dòng đã xuất, có và không có dòng parent, cột thao tác,
  dòng bị cổng chặn), `VariationsPagesIntegrationTest` (13: màn Thay đổi chưa xuất, số đếm, diff, "không có bản lúc xuất", quyền, hai ngôn ngữ), `VariationsCloneIntegrationTest` (6), `VariationsCustomizeIntegrationTest` (6: customize cả bộ / child chọn,
  xuất cùng phạm vi), `VariationsDataIntegrationTest`, `VariationsDisabledIntegrationTest` (3: cờ tắt = không bean, không route, bảng V67 trống, các trang như cũ), `WorkspaceRoundtripTest` (thêm các ca `--simulate-*`), `WorkspaceRulesTest` (V67 có
  trong bảng theo client). `ConsoleVariationsQueryBudgetTest` giữ số câu SQL. Trình duyệt (`LG_RUN_WORKSPACE_BROWSER=1`): `VariationsBrowserIntegrationTest` (thêm child 3 bước, hộp thoại xuất, màn Thay đổi chưa xuất có dữ liệu và rỗng, sáng/tối, VI,
  390 px; đọc DB sau luồng) và `VariationsBeforeBrowserIntegrationTest` (ảnh "trước" với cờ tắt).
- **Hiệu năng** ([docs/deploy-readiness.md](../deploy-readiness.md#bộ-sản-phẩm-amazon-adr-070-thêm-child-xuất-theo-bộ)): màn Thay đổi chưa xuất p95 255 ms, 9 câu SQL; hộp thoại xuất bộ 65 child p95 45 ms, 17 câu; trang bộ 65 child p95 79 ms, 16 câu
  (một so với ngân sách 15; ghi ở đó). Lần đo đầu của hộp thoại cho 29 câu vì tính kế hoạch hai lần; đã sửa.
- **Cờ tắt giống như cũ**: `scripts` của phiên này tải 24 trang (trang chủ, danh sách theo từng dòng và theo bộ có tìm/lọc/trang cuối, tài khoản, tạo mới, nhập, xuất, trang project, trang bộ, các dòng của bộ, lịch sử, trang listing Etsy và Amazon,
  trang sửa) từ cùng một database bằng jar của `origin/main` rồi jar của nhánh với cờ tắt, bỏ CSRF, `?v=` và id. **23 trên 24 giống từng byte**. Trang bộ khác ở đúng **thứ tự hai thuộc tính** `checked`/`disabled` của hộp chọn cột (dòng không đổi trong
  template): cùng jar nhánh với cờ **bật** cho thứ tự của `main`, nên thứ tự phụ thuộc vào lần chạy của JVM (Thymeleaf), không vào cờ; sau khi đổi thứ tự thì hai bản giống từng byte. Các route mới (`/changes`, `/families/export`, `/customize`, `/sku-patterns`)
  cho 404/400 y như `main`. Trang nhân bản bằng POST không so được bằng tài khoản ADMIN của seed (không có quyền nhân bản listing của seed): phần đó chỉ có `VariationsDisabledIntegrationTest` (chế độ "theo mẫu của project" không xuất hiện).
- **Giao diện**: ảnh trước/sau, sáng/tối, rộng 1440 / hẹp 390, VI, trạng thái rỗng, lỗi ở trường, ở [docs/images/console/](../images/console/) (`workspace-variations-*.png`). axe-core (cài ở phiên, không nằm trong repo) không báo lỗi serious/critical
  ở trang mẫu SKU, màn Thay đổi chưa xuất (có dữ liệu và rỗng), trang bộ, hộp thoại xuất và drawer thêm child.

## Bổ sung bởi ADR-072

- **Câu hỏi mở (1)**: [ADR-072](ADR-072-listing-review-workflow.md) §3 trả lời: child ngừng **không tính vào cổng gửi duyệt** và không được duyệt; vẫn hiện, ghi "Ngừng". Cổng "Sẵn sàng xuất" của project không yêu cầu duyệt không đổi.
- **Câu hỏi mở (2)**: không thêm xác nhận "đã tải lên sàn"; "Có thay đổi" giữ định nghĩa suy ra của §5, và ADR-072 thêm chip riêng "Có thay đổi chờ duyệt".
- Màn "Thay đổi chưa xuất" hiện trạng thái duyệt và số dòng đã duyệt / chưa duyệt.
