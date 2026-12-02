# ADR-071 — Template requirements: required columns and valid values from the account's template

- Trạng thái: Proposed
- Liên quan: ADR-006 (mức của Amazon), ADR-039 (rule nội bộ), ADR-052 (phạm vi nội dung), ADR-059 (kho listing, template theo tài khoản), ADR-061 (rà nền, khoá phân tích), ADR-062 (template theo version, header rows),
  ADR-063 (xuất, `SheetValidations`, cổng), ADR-065 (component, ngân sách), ADR-066 (`WorkspaceAccess.canManage`), ADR-067 (hồ sơ rule, `RuleDefaults`, §6 khoá phân tích, §7 nguồn và mức),
  ADR-068 (`DraftChecker`, `findingsPanel`), ADR-069 (lưới bộ), ADR-070 (xuất theo bộ).
- Phạm vi: **T-1** — đọc **mức yêu cầu của từng cột** và **danh sách giá trị hợp lệ** từ chính file template `.xlsx`/`.xlsm` mà tài khoản dùng; lưu theo version template; đánh dấu tay có lý do và lịch sử; ba rule mới
  (`template_required_missing`, `template_invalid_value`, `template_conditional_review`) ở rà nền, `DraftChecker`, cổng và xuất; tab "Yêu cầu của template"; dấu cột bắt buộc, ô chọn giá trị và bộ lọc trên lưới bộ và trang listing đơn;
  lệnh `workspace template requirements`. **Không** gồm: gọi API của sàn (SP-API), gửi text kho ra dịch vụ ngoài, đọc yêu cầu của template Etsy (cột cố định) hay `AMAZON_CUSTOM`, tự sửa listing.
  Không đổi `/api/v1`, SDK, MCP, YAML ruleset (và hash), `analysisVersion` của `/checks`, OpenAPI.
- Số ADR và migration: 038 để dành, 069/V66 là F-1 và 070/V67 là F-2 (đã merge); **071 và V68** là số trống tiếp theo trên `origin/main`. Đã kiểm `git ls-remote --heads origin` và cây `docs/adr`,
  `api/src/main/resources/db/migration` của mọi nhánh còn mở: không nhánh nào thêm `ADR-071`… hay `V68`….

## Bối cảnh

Seller của HappyC nói: *"chỉ vài điều bắt buộc của Amazon mới coi là lỗi; cảnh báo sai là mất tin."* ADR-067 đã chốt: chỉ rule có mức gốc `ERROR` **và** nguồn `verified` mới là `ERROR` mặc định, và ở ruleset hiện có
Amazon chỉ có `required_fields` (`product_type`). Còn lại, thứ chính thức nhất HappyC có là **chính file template `.xlsm` của Amazon mà mỗi tài khoản dùng**, và hệ thống đã lưu nguyên file đó theo từng version (ADR-059/062).
File này thường có (a) một sheet định nghĩa trường (vd "Data Definitions") với cột tên trường và cột mức yêu cầu (vd "Required?": Required / Conditionally Required / Preferred / Optional), và (b) danh sách giá trị hợp lệ trong data validation
hoặc một sheet "Valid Values". **Cấu trúc này khác nhau giữa template cũ và mới và chưa được xác minh với template thật của HappyC; repo không có template thật.** Vì vậy mọi chỗ chưa chắc thì báo "không rõ", không đoán.

Những điều đã kiểm trong code (và có ảnh hưởng đến thiết kế):

- `SheetValidations` (ADR-063 §6) chỉ được `WorkspaceExports.validate` và `workspace roundtrip` dùng, và trả `Set.copyOf` (thứ tự không ổn định). Danh sách giờ giữ thứ tự của file (một danh sách hiện cho người đọc không được đổi thứ tự giữa hai lần chạy).
- **`AuditHasher.input` chỉ băm các `fields` chuẩn của listing.** Một cột không được gán trường chuẩn (vd `item_type_keyword`) nằm ở `data`, không ở `fields`. Nếu chỉ thêm rule mà không đổi băm thì sửa đúng ô đó **không làm rà lại listing** và cổng
  vẫn tin kết quả cũ. §6 xử lý chỗ này.
- Cổng, rà nền và `DraftChecker` đều đi qua `ListingAuditor` (`audit` và `evaluate`); xuất đi qua cổng. Đặt rule ở đó là đủ để bốn đường cho cùng kết quả.

## Quyết định

### 1. Cờ và nguyên tắc "tắt là như cũ"

`listing-guard.workspace.template-requirements.enabled` (mặc định `false`, `LISTING_GUARD_WORKSPACE_TEMPLATE_REQUIREMENTS_ENABLED`; cần `listing-guard.workspace.enabled`; trang cần thêm console). Mọi bean mới mang `@TemplateRequirementsEnabled`
(hoặc `@TemplateRequirementsConsoleEnabled`). **Tắt thì: không bean; ba bảng V68 không được đọc hay ghi bởi ứng dụng; tab và các route của nó là 404; trang tài khoản không có liên kết "Yêu cầu"; `Env.requirements` là null nên `analysisVersion`
và băm đầu vào là công thức cũ; cổng không so version yêu cầu; `RuleCatalog` không có ba rule của template (hồ sơ rule của project không có hàng cho chúng); lưới bộ và trang listing không có dấu, ô chọn hay nhóm "Template"; HTML của các trang hiện có
không đổi từng byte** (mọi chỗ thêm vào template Thymeleaf đều nằm sát liền phần tử đã có trong `th:block th:if` để khi tắt không thêm khoảng trắng; `ConsoleClassic*GoldenTest` giữ). Ngoại lệ có chủ đích: lệnh admin `workspace purge` đếm và xoá, và
`workspace export` đọc ba bảng mới (để dữ liệu đã tạo khi cờ bật không mắc kẹt khi tắt); cột `workspace_listing_audit.template_requirements_version` luôn được ghi (NULL khi cờ tắt).
Bằng chứng: `TemplateRequirementsDisabledIntegrationTest` (không bean, 404, ba bảng rỗng sau khi tải một template có sheet định nghĩa và rà một listing, `analysis_version` và `input_hash` bằng công thức cũ, không finding của pack, không rule trong hồ sơ).

### 2. Đọc yêu cầu từ file template (`workspace-sheets`, `TemplateRequirements`)

Không chạy macro, không đánh giá công thức, theo giới hạn hiện có (`SheetLimits`, khoá POI chung). Không Spring, không DB, không mạng. Chỉ file Excel; TSV/CSV không có gì để đọc.

- **Sheet định nghĩa**: tìm theo danh sách tên cấu hình được (`template-requirements.definition-sheets`, mặc định `Data Definitions`), không phân biệt hoa thường. Trong 40 dòng đầu của sheet, **dòng tiêu đề** là dòng đầu tiên có một ô thuộc `field-headers`
  (mặc định `Field Name`, `Attribute Name`, `Attribute`, `Field`) và một ô thuộc `level-headers` (mặc định `Required?`, `Required`, `Requirement`, `Requirement Level`). Mọi dòng dưới có tên trường thì cho một (tên, chữ mức); dòng không có tên bị bỏ qua.
  Không có dòng tiêu đề như vậy thì **template không có sheet định nghĩa** (không đoán).
- **Ghép tên trường với cột của template**: trước hết theo **dòng tên thuộc tính** (`field_row`), sau đó theo các dòng khác trong `header_rows` (dòng nhãn), dòng gần dòng tên nhất trước. **Chỉ ghép khi bằng nhau** sau khi bỏ khoảng trắng đầu cuối, gộp
  khoảng trắng và không phân biệt hoa thường; tên chỉ *gần giống* không được ghép (một lần ghép sai là một cảnh báo sai). Một tên ghép được nhiều cột (nhãn lặp) thì áp cho mọi cột đó. Tên không ghép được ghi vào độ phủ (tối đa 20 tên mẫu).
  Hai dòng nói hai mức khác nhau về cùng một cột thì cột đó là `UNKNOWN`, chữ gốc ghi cả hai.
- **Chuẩn hoá mức**: `REQUIRED` (`Required`), `CONDITIONAL` (`Conditionally Required`, `Conditional`), `RECOMMENDED` (`Preferred`, `Desired`, `Recommended`), `OPTIONAL` (`Optional`), `UNKNOWN` (mọi chữ khác và ô trống). Danh sách chữ cấu hình được.
  **Chữ gốc được giữ** để hiển thị và để nêu nguồn.
- **Giá trị hợp lệ**: (1) data validation dạng danh sách của sheet template, dùng lại `SheetValidations` (literal, vùng, tên đã đặt; công thức `INDIRECT`/`OFFSET`, danh sách dài hơn 5.000 và luật ở `extLst` được đếm là *không đọc được*, không đoán); (2) cho **cột chưa có danh sách ở (1)**,
  sheet "Valid Values" nếu có (`valid-values-sheets`). Bố cục sheet này **chưa biết**, nên đọc theo cả hai kiểu và để chính template quyết định: *một dòng mỗi trường* (ô đầu là tên trường, các ô sau là giá trị) hoặc *một cột mỗi trường* (dòng đầu là tên, các ô dưới là giá trị);
  kiểu nào ghép được nhiều cột của template hơn thì được đọc; không kiểu nào ghép được thì sheet được báo *không đọc được*. Luật data validation thắng sheet (Excel chỉ ép luật). Giá trị so sánh sau khi bỏ khoảng trắng hai đầu, **phân biệt hoa thường**
  (đúng như ADR-063 §6), bằng **một hàm duy nhất** `TemplateRequirements.invalid`, do cả rà nền và xuất dùng (`SheetValidations.invalid` gọi nó).
- **Độ phủ** (`Coverage`): số cột của template; số cột có mức (ghép được một dòng định nghĩa); số cột không ghép được; số cột `UNKNOWN`; số cột có danh sách; tên sheet định nghĩa và số tên của nó; các tên không ghép được; các danh sách không đọc được
  (mã: `VALIDATION_UNRESOLVED:n`, `VALIDATION_EXTENSION:n`, `VALIDATION_FAILED`, `VALID_VALUES_UNTIED:<sheet>`, `VALID_VALUES_FAILED:<sheet>`, `LIST_TOO_LONG:n`). "Không rõ" trên giao diện = không ghép được + `UNKNOWN`.

### 3. Lưu theo version template (V68, chỉ thêm)

| Bảng | Nội dung |
| --- | --- |
| `workspace_template_requirement_set` | một hàng mỗi version template đã đọc: `version` (tăng 1 mỗi thay đổi có thể đổi kết quả), `status` (`READ`, `NO_FILE`, `FAILED`), `read_at`, các số của độ phủ, tên sheet, danh sách tên không ghép được và danh sách không đọc được (jsonb). |
| `workspace_template_requirement` | một hàng mỗi cột có mức **hoặc** có danh sách: khoá cột, chỉ số, `level` (đang hiệu lực, NULL = file không nói), `source` (`READ`/`MANUAL`), `raw_text` và `file_level` (điều file nói, giữ nguyên dưới đánh dấu tay), `matched_by`, `applies_to_parent`, `valid_values` (jsonb) và nguồn, `reason`, `needs_confirm`, `carried_from`, người sửa, thời điểm. |
| `workspace_template_requirement_event` | lịch sử chỉ thêm: `READ`, `MANUAL`, `PARENT`, `CLEAR`, `CARRY`, `CONFIRM`, `DROP`, mức từ/đến, lý do, ai, version. |
| `workspace_listing_audit` (+1 cột) | `template_requirements_version INTEGER` null: version yêu cầu đã áp khi rà. |

Mọi bảng mang `client_id` và trỏ tới template bằng khoá ngoại ghép `(template_id, client_id)`; tên bắt đầu `workspace_` nên `workspace purge` (ba bảng đứng **trước** `workspace_template`) và `workspace export` (`template-requirements.json`: mức, chữ gốc, đánh dấu tay kèm lý do,
**số** giá trị của mỗi danh sách chứ không phải giá trị, và lịch sử; chỉ khi có hàng) xử lý chúng. Không bảng nào có text listing: lý do là chữ của người dùng (tối đa 300 ký tự; hộp nhập ghi "đừng dán nội dung listing vào đây"; không vào log).

- **Tính một lần**: khi tải template hoặc một version mới (`TemplateService.insertVersion` gọi `TemplateRequirementService.onNewVersion` trong cùng giao dịch). File đọc không được **không bao giờ làm hỏng việc tải lên**: ghi `FAILED`.
  Template tải trước khi bật cờ không có hàng; nút **"Đọc lại từ file"** của tab (người quản lý template) và lệnh `workspace template requirements --client=… [--template=…] --refresh` tính lại cho chúng.
- **Lệnh admin** (profile `admin`): `workspace template requirements --file=<template> [--sheet=…] [--field-row=…]` chỉ in báo cáo độ phủ và bảng cột (mức, chữ gốc, cách ghép, danh sách), **không DB, không mạng, không đọc dòng dữ liệu nào**, để kiểm template thật trên PC;
  `--client=…` in cái đã lưu (cần cờ bật), `--refresh` đọc lại và giữ đánh dấu tay.
- **Cache**: `snapshot` của template giữ trong bộ nhớ (`cache-size` 256 template, `cache-ttl` 60 s; thay đổi của chính tiến trình được xoá **sau commit**). Rà nền, `DraftChecker`, cổng và các trang chỉ hỏi cache; **không bao giờ mở file**.

### 4. Đánh dấu tay

Người có quyền quản lý template của tài khoản (`WorkspaceAccess.canManage`: ADMIN khi chưa bật project; **LEAD hoặc OWNER** khi bật project) sửa **mức** (`REQUIRED`, `CONDITIONAL`, `RECOMMENDED`, `OPTIONAL`; `UNKNOWN` không phải một câu trả lời nên không đặt được) và
**cờ "áp dụng cho parent"** của từng cột, **bắt buộc kèm lý do**. Mỗi thay đổi là một dòng lịch sử, tăng `version` và xếp hàng rà lại đúng các listing của template đó (§6). Bỏ đánh dấu (`CLEAR`, cũng cần lý do) trả cột về điều file nói
(hoặc xoá hàng nếu file không nói gì và cột không có danh sách). Template không có sheet định nghĩa thì **đây là cách duy nhất**. Đọc lại file giữ mọi đánh dấu tay (cập nhật chữ gốc và danh sách theo file).
**Lên version mới**: đánh dấu tay được **giữ cho các cột còn tồn tại** (khớp theo khoá cột), đánh dấu `needs_confirm` và đang có hiệu lực; tab hiện danh sách "N đánh dấu cần xác nhận" với nút xác nhận (`CONFIRM`; không đổi version, không rà lại).
Đánh dấu của cột không còn nữa không đi theo; lịch sử ghi `DROP` kèm lý do cũ.

### 5. Ba rule mới

**Một pack mới, không phải pack có sẵn:** `template-requirements` (pack nội bộ như `clone-leftover`, ADR-039). Không nằm trong YAML của ruleset nào, `/api/v1/checks` không bao giờ chạy nó, nên **YAML ruleset, hash và `analysisVersion` của `/checks` không đổi**.
Khoá trong hồ sơ rule: `template-requirements:AMAZON:<ruleId>`. Hàm duy nhất `TemplateChecks.evaluate(snapshot, template, listing, levelOf)` tạo finding; `ListingAuditor.audit` và `ListingAuditor.evaluate` đều gọi nó.

| Rule | Khi nào | Mặc định | Tối đa project đặt được |
| --- | --- | --- | --- |
| `template_required_missing` | cột `REQUIRED` trống ở dòng **child** hoặc listing đơn (parent: chỉ khi cột được đánh dấu "áp dụng cho parent") | `ERROR` | `ERROR` |
| `template_invalid_value` | giá trị khác trống và không thuộc danh sách của cột (mọi dòng, parent cũng vậy) | `ERROR` | `ERROR` |
| `template_conditional_review` | cột `CONDITIONAL` trống ở dòng được kiểm | **`OFF`** | `WARNING` |

`RECOMMENDED` và `OPTIONAL` không sinh finding. Cột `UNKNOWN` hay không ghép được không bao giờ sinh finding.

- **Bổ sung ADR-067 §3**: thêm loại **`TEMPLATE`** vào `RuleDefaults`/`RuleEntry.Kind`: nguồn là template Amazon của chính tài khoản, **coi như verified** (đó là yêu cầu của chính sàn, đúng chính sách mức của ADR-006). Dòng của bảng §3:
  loại `TEMPLATE`, mức gốc `ERROR` → mặc định `ERROR`, tối đa `ERROR`; mức gốc `WARNING` (nhắc điều kiện) → mặc định `OFF`, tối đa `WARNING`. Ba rule vào `RuleCatalog` **chỉ khi cờ bật** (trang "Hồ sơ rule" hiện chúng là "Template của tài khoản"), nên project chỉnh mức qua hồ sơ rule như mọi rule (R-1:
  lý do, lịch sử, hạ được xuống `INFO` hoặc `OFF`).
- **Finding**: `pack = template-requirements`, `field` là trường chuẩn của cột khi **đúng một** cột có trường đó (nên finding nằm cùng nhóm và cùng ô với các finding khác và với `required_fields`), ngược lại `col:<chỉ số cột>`. `message` không phải một câu mà là **các sự thật** (`tpl1:{json}`: tên cột, tên file,
  version, sheet, chữ gốc, người đánh dấu, lý do) để trang nói đúng ngôn ngữ của request và nêu nguồn: *"Template <tên> v<version>, sheet <sheet>, chữ gốc '<Required>'"*, hoặc *"Đánh dấu tay bởi <người>: <lý do>"*. Không có text listing nào trong finding.
- **Gộp với `required_fields`**: finding `required_fields` cũ và finding `template_required_missing` của **cùng một trường** mà finding của template có mức **không thấp hơn** là một thứ: panel hiện **một mục** (`FindingsPanel.sameThing`, như ADR-039), và
  `ListingAuditor` **đếm một lần** (`TemplateMerge.mergedAway`) nên cổng và số lỗi không đếm đôi. **Dữ liệu đã lưu không đổi**: cả hai finding vẫn được lưu. Nếu project hạ rule của template xuống thấp hơn `required_fields` thì hai finding không gộp.
- **Đưa phần kiểm đang có ở `WorkspaceExports` vào rà nền**: lúc xuất vẫn kiểm đúng như cũ (cảnh báo nội bộ, không chặn) bằng cùng hàm so sánh; rà nền nay biến cùng kiểm tra đó thành finding `template_invalid_value`.

### 6. Áp dụng ở mọi đường

- **Khoá phân tích** (bổ sung ADR-067 §6): `Env.analysisVersion` = công thức cũ, **bọc thêm `template.id:version yêu cầu`** khi template có yêu cầu (và cả `cloneAnalysisVersion`). Đổi template (version mới → listing mới thuộc template mới) hay đánh dấu tay (version yêu cầu tăng) làm **đúng các listing của template đó**
  được rà lại; listing của template khác, tài khoản khác không đổi. Vì context key của tài khoản không đổi nên `AuditTriggers.checkDrift` không thấy; thay đổi **tự xếp hàng một lượt rà** (`Reason.RULESET`, đúng các `listing_id` của template) và toast nói số listing.
- **Băm đầu vào** (xem Bối cảnh): `AuditHasher.input(fields, extra)` thêm **vai trò và giá trị đã `strip()` của các cột mà yêu cầu của template nhìn vào** (`TemplateChecks.signature`); null (không có cột nào) thì là băm cũ. `ListingStatusService.inputHash` là điểm duy nhất cổng, trang listing, lưới bộ dùng để biết kết quả còn hiện hành.
- **Cổng** (`ListingStatusService`): một kết quả chỉ hiện hành khi `template_requirements_version` của nó bằng version yêu cầu **đang hiệu lực** của template của listing (đọc từ cache). Vừa đổi mà chưa rà lại thì listing là `STALE` và bị chặn như "Chưa kiểm": cổng không bao giờ chạy theo yêu cầu cũ.
  Với kết quả hiện hành, `errorCount` (đã gộp) quyết định như cũ.
- **`DraftChecker`** dùng `ListingAuditor.evaluate`, nên cho đúng finding mà rà nền sẽ lưu (test `theTestOfUnsavedTextAndTheAuditAndTheGateSayTheSameThing`). **Xuất**: cổng như cũ; kiểm giá trị lúc xuất dùng cùng hàm `invalid`.
- **Vị trí ô để tô**: lưới bộ gắn `col:<n>` vào ô của cột đó (`FamilyPageViews.bindingsFor(…, template)`), trang listing vào input của cột (`bindings(groups, passthrough, template)`); finding của trường chuẩn gắn như mọi finding.

### 7. Giao diện

- **Tab "Yêu cầu của template"** (`/console/workspace/templates/{id}/requirements`, liên kết "Yêu cầu" ở bảng version của trang tài khoản): thanh độ phủ (component mới `coverageBar`, vd "Đọc được 142/150 cột · 8 cột không rõ", trạng thái bằng chữ và hình: Đủ / Một phần / Chưa có); bảng cột (tên cột, nhãn, mức chuẩn hoá kèm chữ gốc, nguồn "Đọc từ file"/"Đánh dấu tay" kèm người và lý do,
  số giá trị hợp lệ kèm nguồn, áp dụng cho parent); lọc theo mức và "Chưa rõ" (địa chỉ giữ trạng thái, vùng kết quả `aria-live`); **drawer** sửa mức (một drawer dùng chung, `template-requirements.js` điền theo nút; Esc đóng và trả focus); hộp xác nhận "Đọc lại và rà N listing";
  khối "N đánh dấu cần xác nhận"; lịch sử. Trạng thái: **chưa đọc** (mời đọc), **không đọc được** (cảnh báo `role=alert` và nút "Thử lại", không stacktrace), **không có file** (TSV/CSV/dựng sẵn), **không có sheet định nghĩa** (giải thích và nút "Đánh dấu tay"), **một phần**, **đủ**. Người chỉ xem thì không có nút (POST là 403;
  template của client khác hay project không được xem là 404). Sau mỗi thay đổi một thông báo nêu **số listing sẽ được rà lại**.
- **Lưới bộ và trang listing đơn**: đầu cột bắt buộc có dấu `*` (kèm chữ ẩn cho trình đọc màn hình) và `title` nêu nguồn; ô bắt buộc mà trống / giá trị ngoài danh sách là ô **Lỗi** (chữ + hình, từ finding đã gắn ô); cột có danh sách (≤ 300 giá trị) là `<input list>` với `datalist` (vẫn gõ và dán được) và
  `template-lists.js` báo **ngay** khi giá trị không có trong danh sách (`aria-invalid`, nét đứt, ghi chú có hình và chữ; cùng phép so với rà nền); bộ lọc "**Chỉ dòng thiếu cột bắt buộc**"; panel phát hiện có **nhóm "Template" riêng**; cổng và bảng "theo rule" của bộ nêu số ô thiếu theo cột ("Thiếu item_type_keyword ở 12 child").
  Chữ giao diện là khoá VI/EN (`tplreq.*`, `workspace.tpl.*`).

### 8. Hiệu năng

- **Đọc template 5 MB < 3 s, chỉ khi tải template**: `TemplateRequirementsMeasureTest` đọc một file tổng hợp 4,9 MB (150 cột, sheet định nghĩa, 40 danh sách, sheet "Valid Values" văn bản ngẫu nhiên): **1,8 s** (tốt nhất của 3 lần; test khẳng định < 3 s). Trên runner CI dùng chung, cùng file đó đọc mất từ 1,5 s đến hơn 3 s tùy lần chạy, nên khi có biến `CI` test chỉ khẳng định < 6 s để bắt hồi quy lớn; ngân sách 3 s giữ nguyên.
- **Rà một listing không đọc file**: chỉ hỏi cache; mỗi template tốn 2–3 câu SQL lần đầu (bộ + hàng + tên người) rồi 0. `ConsoleTemplateRequirementsQueryBudgetTest`: trang bộ 65 child có yêu cầu **không tốn câu SQL nào hơn** cùng trang không có yêu cầu và vẫn ≤ 15 câu (ADR-065);
  hai test của `ConsoleFamilyQueryBudgetTest` chạy lại với cờ bật.

## Hệ quả

- Seller thấy lỗi **đúng điều template của chính tài khoản nói**: cột bắt buộc để trống, giá trị ngoài danh sách; nguồn nằm ngay trên finding. Rule nhắc "bắt buộc có điều kiện" mặc định tắt nên không tạo cảnh báo mà không ai biết điều kiện.
- Bật cờ **không làm gì cho template đã có** cho tới khi đọc (nút hoặc lệnh `--refresh`): rồi listing của template đó được rà lại một lần và có thể xuất hiện nhiều Lỗi mới ở listing trước đây "sạch"; đó là mục tiêu, và danh sách cột bắt buộc nằm ở tab để người quản lý kiểm trước khi bật.
- Một lần đọc sai (ghép nhầm, hiểu sai chữ) có thể sinh Lỗi sai hàng loạt, nên: ghép chỉ khi bằng nhau, chữ lạ là `UNKNOWN` (không finding), độ phủ và chữ gốc luôn hiện, đánh dấu tay hạ được từng cột, hồ sơ rule hạ được cả rule.
- Băm đầu vào của listing của template có yêu cầu đổi (có thêm các cột được kiểm): các kết quả lưu trước đó được rà lại một lần khi yêu cầu được đọc; template không có yêu cầu giữ băm cũ.
- Cổng đọc cache của yêu cầu: sau thay đổi ở một nút khác, cổng có thể trễ tới `cache-ttl` (60 s) mới thấy version mới; triển khai hiện có một nút.

## Chưa làm / chưa xác minh / câu hỏi mở

- **Chưa xác minh với template Amazon thật** (mọi fixture là tổng hợp): tên sheet (`Data Definitions`, `Valid Values`), tên cột tiêu đề, các chữ mức, việc tên trường trong sheet định nghĩa có bằng tên thuộc tính hay nhãn của cột (ghép chỉ khi bằng nhau; template thật có thể ghi tên không kèm hậu tố `[marketplace_id=…]#1.value`
  — khi đó cột sẽ "không ghép được", **không** bị đoán), bố cục của "Valid Values", việc danh sách nằm ở `dataValidation` hay `extLst` (luật ở `extLst` chưa đọc), và việc parent của Amazon có cần cột nào của child không (mặc định **không kiểm parent**, chưa xác minh).
  **Cách kiểm trên PC**: `docker compose … admin workspace template requirements --file=/data/template.xlsm [--field-row=3]` rồi đối chiếu bảng in ra với file ([workspace.md mục 20](../workspace.md#20-yêu-cầu-của-template-adr-071), [pilot checklist 5e](../pilot-setup-checklist.md)).
- Chưa đọc yêu cầu cho template Etsy (cột cố định, không có sheet định nghĩa) và `AMAZON_CUSTOM`. Chưa có đánh dấu tay **danh sách giá trị** (chỉ mức và cờ parent). Danh sách dài hơn 300 giá trị không thành ô chọn (vẫn được kiểm).
- Không đổi bố cục `.txt` hay cách xuất; kiểm giá trị lúc xuất vẫn là cảnh báo nội bộ không chặn (đúng ADR-063), nhưng cùng giá trị đó nay là Lỗi ở rà nền nên **cổng đã chặn trước khi tới bước xuất**.
- Chữ VI/EN chưa được người bản ngữ xem lại; chưa chạy bằng Docker/Testcontainers (CI chạy các test cần Docker).

## Bổ sung cho các ADR trước

- **ADR-067 §3** (mặc định theo nguồn): thêm dòng loại `TEMPLATE` (§5 ở trên). **§6** (khoá phân tích): `Env.analysisVersion` có thêm version yêu cầu của template khi có (§6 ở trên).
- **ADR-063 §6**: danh sách của `SheetValidations` nay giữ thứ tự của file, và `SheetValidations.invalid` dùng `TemplateRequirements.invalid`, hàm mà rà nền cũng dùng.
