# ADR-067 — Project rule profiles and warning precision

- Trạng thái: Proposed
- Liên quan: ADR-001 (rule trong YAML), ADR-002 (ruleset bất biến), ADR-006 (mức của Amazon), ADR-010 (khoá phân tích), ADR-034 (phản hồi finding, thống kê báo nhầm), ADR-039 (rule nội bộ, `optional`),
  ADR-043 và ADR-046 (trademark theo tầng, tín hiệu catalog), ADR-052, ADR-059, ADR-060, ADR-061 (rà nền, khoá phân tích), ADR-062, ADR-063 và ADR-064 (cổng "Sẵn sàng xuất"),
  ADR-065 (thư viện component, ngân sách hiệu năng), ADR-066 (project, vai trò, `ProjectAccess`).
- Phạm vi: **hồ sơ rule theo project** (R-1): mức hiệu lực `OFF | INFO | WARNING | ERROR` của từng rule trong kho listing, mặc định theo độ chắc của nguồn, allowlist nhãn trademark theo project,
  khoá phân tích có version hồ sơ, hiển thị nguồn của từng phát hiện, trang "Hồ sơ rule". **Không** đổi `/api/v1`, SDK, MCP, ruleset (YAML và hash), `analysisVersion` của `/checks`,
  OpenAPI, cách chấm của `rule-engine` và `trademark-scanner`.
- Số ADR và migration: 038 để dành, 065/V62 là UX-0, 066/V63 là P-1 (đã merge); **067 và V64** là số trống tiếp theo trên `origin/main`. Đã kiểm `git ls-remote --heads origin` và cây
  `docs/adr`, `api/src/main/resources/db/migration` của mọi nhánh còn mở: không nhánh nào thêm `ADR-067`… hay `V64`….

## Bối cảnh

Seller của HappyC nói: *"ngoài trademark, mọi cảnh báo khác phải đảm bảo đúng; cảnh báo mà vô coi thấy sai là bị chửi. Mỗi project viết khác nhau nên chỉ vài cái bắt buộc của Amazon mới coi là lỗi."*

Hôm nay mức của một rule **cố định theo ruleset cho cả client**, kể cả rule mà ruleset ghi nguồn `secondary` hoặc `unverified` và rule nội bộ (ADR-039: hygiene, so bản nhân bản). Hệ quả đo được trong code:
một rule `ERROR` có nguồn `secondary` (ví dụ `tag_count`, `tag_length` của Etsy) chặn "Sẵn sàng xuất" của mọi project (ADR-063 §1 chặn mọi `ERROR`); một project viết listing kiểu khác không có cách nào nói
"rule này không áp cho chúng tôi"; và nếu một rule báo nhầm nhiều thì chỉ có thể đổi ruleset (một version mới cho **tất cả** client). ADR-034 đã thu phản hồi "Báo nhầm" nhưng không có chỗ nào dùng nó để quyết định.

Trademark là chuyện khác: một nhãn bị bỏ sót là rủi ro pháp lý, nên mức của scanner không được hạ bằng cấu hình.

## Quyết định

### 1. Cờ và nguyên tắc "tắt là như cũ"

`listing-guard.workspace.rule-profiles.enabled` (mặc định `false`; cần `listing-guard.workspace.enabled` **và** `listing-guard.workspace.projects.enabled`, vì hồ sơ là của project). Mọi bean mới mang
`@RuleProfilesEnabled` (`ConditionalOnExpression` của ba cờ). **Tắt thì: không bean, không bảng V64 nào được đọc hay ghi, `/console/rule-profile` là 404, không mục menu, không khối "nguồn và mức hiệu lực"
trong trang listing, `AuditContexts.Context` có `ruleProfile = null` nên `key()` và `analysisVersion` là đúng công thức cũ, và `ListingAuditor`/`ListingStatusService` đi đúng đường cũ.** Bật cờ lần đầu làm mọi listing
của project bị rà lại một lần (khoá phân tích đổi, §6), như ADR-039 §6 và ADR-063 §1 đã làm; seller thấy kết quả đúng như mức mặc định ở §3.
Bằng chứng: các file golden `ConsoleClassic*GoldenTest`, `AuditContextKeyTest` (công thức cũ viết cứng), toàn bộ test kho chạy với cờ tắt và `RuleProfilesDisabledIntegrationTest` (không bean, 404, bảng V64 rỗng sau khi
dùng kho và rà nền, `analysis_version` bằng công thức cũ, cùng kết quả rà với cùng listing).

### 2. Mức hiệu lực và khoá của một rule

- **Mức** (`RuleLevel`): `OFF` (rule không chạy trong rà nền của project: không sinh finding, không lưu), `INFO` (hiện trong bảng phát hiện, không tô đỏ, không tính vào trạng thái, không chặn),
  `WARNING`, `ERROR`. Chỉ `ERROR` (và HIGH của trademark) chặn "Sẵn sàng xuất" (ADR-063 §1, không đổi).
- **Khoá** của một rule trong hồ sơ: `<pack>:<sàn>:<ruleId>`: `listing-rules:AMAZON:title_length`, `listing-rules:ETSY:title_length`, `clone-leftover:ANY:clone_leftover_from_source`. Sàn nằm trong khoá vì cùng một `ruleId`
  có mức gốc và nguồn khác nhau ở hai sàn (`title_length` là `ERROR` có nguồn verified ở Etsy, `WARNING` secondary ở Amazon).
- **Danh mục rule** (`RuleCatalog`) lấy từ chính ruleset đang chạy (`ActiveRulesets`): với mỗi rule, `severity` (mức gốc), `source.status`, `source.urls`, và loại:
  `PLATFORM` (rule của ruleset có nguồn), `INTERNAL` (rule có `source.note` mở đầu bằng câu cố định của ADR-039 §1 *và* `unverified`, cộng `clone_leftover_from_source`), `TRADEMARK` (rule của scanner:
  `catalog_exact`, `catalog_phrase`, `catalog_fuzzy`, `geo_sport_combination`, `color_name_contains_mark`, `pure_color_description`, `watchlist_match`). Danh mục **không** thêm khoá vào YAML và không đổi hash.
  Một rule mà ruleset đang chạy không khai (ruleset cũ) thì không có trong danh mục; hàng của nó trong DB được giữ.
- Tên tiếng Việt của rule là key `rulename.<ruleId>` (VI và EN); lời giải thích là `rule.<ruleId>` có sẵn (`rules*.properties`).

### 3. Mặc định theo nguồn (đây là chính sách; bảng và lý do nằm trong code `RuleDefaults` và test)

| Loại | Điều kiện | Mức mặc định | Mức tối đa project đặt được |
| --- | --- | --- | --- |
| PLATFORM | mức gốc `ERROR` **và** nguồn `verified` | `ERROR` | `ERROR` |
| PLATFORM | mức gốc `ERROR` nhưng nguồn `secondary`/`unverified` | `WARNING` (hạ) | `WARNING` |
| PLATFORM | mức gốc `WARNING` | `WARNING` | `ERROR` chỉ khi nguồn `verified`, còn lại `WARNING` |
| PLATFORM | mức gốc `INFO` | `OFF` (rà nền chưa bao giờ hiện INFO; bật `INFO` là việc của project) | như dòng trên |
| INTERNAL | mọi rule nội bộ (hygiene, so bản nhân bản và rule nội bộ về sau) | mức gốc, tối đa `WARNING` | `WARNING` |
| TRADEMARK | mọi rule của scanner | mức của scanner | **không đổi được** (khoá) |

Nói gọn: **chỉ rule là yêu cầu bắt buộc của sàn (mức gốc `ERROR` và có nguồn `verified`, đúng chính sách mức của ADR-006) mới là `ERROR` theo mặc định**; rule nguồn `secondary`/`unverified` tối đa `WARNING`;
rule nội bộ tối đa `WARNING` và project bật/tắt được. Project **hạ** được mọi rule không phải trademark xuống `INFO` hoặc `OFF` (mỗi project viết khác nhau, kể cả rule bắt buộc: lý do và lịch sử ghi lại),
nhưng **không nâng** quá mức tối đa. Ở ruleset đang dùng của repo, rule `ERROR` mặc định của Amazon chỉ là `required_fields` (xem [docs/rulesets.md](../rulesets.md)).

**Trademark.** Mức của scanner (HIGH, MEDIUM) không đọc từ hồ sơ: `ListingAuditor` không hỏi hồ sơ cho finding của pack `trademark-risk` (một test kiểm), và API sửa mức của rule khoá trả `locked`.
Cách duy nhất để một project bỏ qua một finding trademark là **allowlist nhãn** (§4). Allowlist chỉ áp cho finding từ **catalog** (dữ liệu công khai của USPTO); **không bao giờ** cho `watchlist_match`
(watchlist là danh sách nhãn mà client hay project cố ý đưa vào: project không được âm thầm tắt mục của client).

### 4. Allowlist nhãn theo project

Một mục = `(project, nhãn đã chuẩn hoá bằng đúng TextNormalizer của scanner, nhãn hiển thị, lý do bắt buộc, ai, lúc nào)`. Chỉ OWNER và LEAD của project thêm/gỡ; mỗi lần thêm hoặc gỡ là một dòng
lịch sử (kèm lý do). Gỡ là đặt `removed_at` (mục giữ lại để xem lịch sử). Một mục cho nhãn đang có finding làm finding đó **không được ghi** trong rà nền của project (không phải hạ mức: finding biến mất,
và trang hồ sơ ghi số lần mục đã loại finding trong 30 ngày khi có). Allowlist không đi theo khi sao chép hồ sơ (§7): mỗi ngoại lệ do chính project đó chịu trách nhiệm.

### 5. Dữ liệu (V64, chỉ thêm)

| Bảng | Nội dung |
| --- | --- |
| `workspace_rule_profile` | một hàng mỗi project: `version` (tăng 1 mỗi thay đổi), `updated_at`, `updated_by`. |
| `workspace_rule_level` | `(project, rule_key)` → `level`, `reason` (null khi là mặc định), `updated_at`, `updated_by`. Khi tạo project, một hàng cho **mỗi rule của danh mục** với mức mặc định (§3). |
| `workspace_rule_allow` | allowlist nhãn: nhãn chuẩn hoá và hiển thị, `reason`, `created_by/at`, `removed_by/at`. Duy nhất `(project, nhãn)` khi chưa gỡ. |
| `workspace_rule_event` | lịch sử chỉ thêm: `kind` (`SEED`, `LEVEL`, `ALLOW_ADD`, `ALLOW_REMOVE`, `COPY`), `rule_key` hoặc nhãn, mức từ/đến, lý do, ai, lúc nào, `profile_version` sau thay đổi. |
| `workspace_listing_audit` (+1 cột) | `rule_profile_version INTEGER` null: version hồ sơ đã áp khi rà (null khi cờ tắt). |
| `ck_workspace_listing_finding_level` | thêm `'info'`. |
| `ck_workspace_audit_run_reason` | giữ nguyên: lượt rà vì đổi hồ sơ ghi lý do `RULESET` (cấu hình rule của project). |

Mọi bảng mới mang `client_id`, con trỏ tới project bằng `(project_id, client_id)`, tên bắt đầu `workspace_` (nên `workspace purge`/`export` xử lý, §9). Không có text listing trong bảng nào:
lý do là chữ của người dùng (tối đa 300 ký tự, hộp nhập ghi "đừng dán nội dung listing vào đây", không bao giờ vào log).

**Seed.** `ProjectStore.createProject` phát `ProjectCreated`; `RuleProfileSeeder` (một giao dịch, idempotent) tạo hồ sơ version 1 và một hàng cho mỗi rule ở mức mặc định, kèm sự kiện `SEED`.
Project có trước khi bật cờ (kể cả "Mặc định" của `ProjectMigration`) được seed lúc khởi động (`RuleProfileStartup`) và, nếu sót, ở lần đọc đầu (`RuleProfiles.view` gọi `ensure`); chạy lại không đổi gì.
Rule xuất hiện sau (ruleset mới) chưa có hàng: đọc ra mức mặc định của nó, và được ghi khi người dùng đổi nó hay khi sao chép hồ sơ.

### 6. Áp dụng: rà nền, kiểm thử trước khi lưu, cổng, khoá phân tích

- **Một điểm áp**: `ListingAuditor.ruleFindings` và `cloneFindings` hỏi `RuleProfiles.View` (đọc **một lần** cho mỗi lượt rà của tài khoản, cùng `Env`): `OFF` thì bỏ, ngược lại finding mang mức hiệu lực.
  `trademarkFindings` bỏ finding catalog có nhãn trong allowlist. **Kiểm thử trước khi lưu** (UX-1) **chưa có trên `main`**; đường "lưu rồi rà ngay" của editor (`WorkspaceAudit.auditNow`, ADR-061 §3) đi qua đúng
  `ListingAuditor` và `Env` của project nên đã theo hồ sơ; UX-1 sẽ dùng cùng `Env` (ghi trong "Chưa làm").
- **Khoá phân tích.** `Context` có thêm `ruleProfile` (`<projectId>:<version>` đã băm; null khi cờ tắt hoặc tài khoản chưa có project). Khi khác null nó nằm trong `baseKey()`, khi null danh sách băm là danh sách cũ.
  Đổi hồ sơ của project A làm khoá của tài khoản trong A đổi và **không đổi** khoá của project khác (cùng cơ chế watchlist của ADR-066 §5). `AuditTriggers.checkDrift` so ngữ cảnh theo (client, sàn, project) nên chỉ xếp
  hàng lượt rà của project đó; lý do `RULESET`. Test kiểm số lượt rà trong DB. **`analysisVersion` của `/api/v1/checks` không đổi** (hồ sơ không vào `CheckService`; `CheckApiIntegrationTest` giữ nguyên).
- **Cổng.** Chỉ có một cổng, `ListingStatusService.verdictsOf`. Khi hồ sơ bật, một kết quả rà chỉ được coi là hiện hành nếu `rule_profile_version` của nó bằng version hồ sơ **hiện tại** của project của tài khoản
  (một câu SQL cho cả lô); hồ sơ vừa đổi mà chưa rà lại thì listing là `STALE` và bị chặn như "Chưa kiểm" (khoảng một chu kỳ so ngữ cảnh, 30 giây): cổng không bao giờ chạy theo mức của hồ sơ cũ.
  Với kết quả hiện hành, `errorCount` (đã tính bằng mức hiệu lực) quyết định như cũ: chỉ `ERROR` và HIGH chặn. Kết quả lưu trước khi bật cờ có `rule_profile_version` null nên được rà lại một lần.
- **Mức hiệu lực vào trạng thái và email**: trạng thái listing (`State`) và số đếm lỗi/cảnh báo tính từ finding đã mang mức hiệu lực; `INFO` có trọng số 1 nên không đếm. Email cảnh báo (ADR-061 §7) chỉ nói về
  rủi ro mới của trademark, không đổi.

### 7. Hiển thị nguồn của mỗi phát hiện

Trang chi tiết listing (bảng phát hiện) thêm hai ô cho mỗi finding của pack `listing-rules`/`clone-leftover` khi cờ bật:

- **Nguồn**: "Chính sách sàn" kèm host của link (`developers.etsy.com`) và nhãn *đã xác minh / nguồn phụ / chưa xác minh* (dùng lại `FindingSources`), hoặc "Quy tắc nội bộ của project" cho rule `INTERNAL`
  (và câu "không phải chính sách của sàn" của ADR-039). Finding trademark giữ cách hiển thị hiện có (đã có nguồn catalog/watchlist).
- **Mức**: mức hiệu lực; khi khác mức gốc của ruleset, hiện thêm "mức gốc X, project đặt Y" và **lý do** (lý do của người đổi, hoặc câu mặc định "nguồn chưa xác minh nên tối đa Cảnh báo" /
  "quy tắc nội bộ tối đa Cảnh báo").

### 8. Trang "Hồ sơ rule" (`/console/rule-profile?project=`)

- **Ai**: LEAD của project mình và OWNER của mọi project (thao tác mới `MANAGE_RULE_PROFILE` trong `ProjectPermissions`, một ô của ma trận ADR-066 §3 và một dòng của `ProjectPermissionsTest`). ADMIN không là LEAD
  thì không mở được (403; project không được phép là 404). Project đang tắt: vẫn quản lý được (như các thao tác `MANAGE_*`).
- **Bảng** (component `dataTable`): tên rule tiếng Việt (và `ruleId` nhỏ bên dưới), sàn, nguồn (chính sách sàn kèm trạng thái, hoặc nội bộ), mức gốc, **mức hiệu lực** (chọn trong các mức cho phép, kèm lý do), số lần
  xuất hiện 30 ngày của project (đếm finding hiện lưu của listing được rà trong 30 ngày), **tỉ lệ Báo nhầm** (từ `finding_verdict`, ADR-034: `FALSE_POSITIVE / tất cả phản hồi`, kèm số phản hồi), chip "cần xem lại"
  khi tỉ lệ > ngưỡng (mặc định 20%) và số phản hồi ≥ tối thiểu (mặc định 10). Lọc theo sàn và "chỉ rule cần xem lại"; rule trademark ở nhóm riêng (không đổi được, ghi lý do khoá).
- **Đổi mức** là một `POST` với lý do bắt buộc; kiểm ở dịch vụ (quyền, rule có trong danh mục, mức nằm trong khoảng cho phép, không phải hàng khoá), ghi hàng, ghi sự kiện, tăng version, trong một giao dịch.
- **Allowlist**, **lịch sử** (50 dòng gần nhất: ai, lúc nào, rule hoặc nhãn, từ → đến, lý do) và **"Sao chép hồ sơ từ project khác"**: chọn project nguồn trong số project mà người đó cũng quản lý được
  (OWNER: mọi project), lý do bắt buộc; sao chép mức và lý do của từng rule (không sao chép allowlist, §4) và ghi một sự kiện `COPY` cùng một sự kiện cho mỗi rule đổi.
- Giao diện dùng thư viện component (ADR-065), chỉ biến CSS, trạng thái có chữ và hình, chữ là key VI/EN, không thêm framework JS và không script riêng: mỗi thay đổi là một form `POST` rồi chuyển hướng về trang (như trang Brand).

**Tỉ lệ báo nhầm là của client, không phải của project**: `finding_verdict` (V37) không có project và phản hồi đến từ API, trình soạn và kiểm hàng loạt; ADR này không đổi bảng đó. Số lần xuất hiện thì theo project.
Hai cửa sổ cấu hình được (`rule-profiles.occurrence-days` 30, `rule-profiles.feedback-days` 90).

### 9. Dữ liệu và vận hành

`workspace purge` xoá thêm 4 bảng (trước `workspace_project`); `workspace export` thêm hồ sơ (mức, allowlist, lịch sử, **không** text listing) vào `projects.json`. Các truy vấn mới đều lọc theo `client_id`; id
project/rule/nhãn của client khác là 404. Không đổi `ProjectAccess` ngoài thêm một thao tác. Không thêm dependency.

### 10. Ngân sách hiệu năng

Hồ sơ đọc bằng **ba** câu cho mỗi lượt rà của một tài khoản (version, mức đã lưu, allowlist) và **một** câu cho mỗi lần dựng bảng của cổng (version theo tài khoản); trang listing đọc hồ sơ ba câu như vậy khi có finding. Ngân sách số câu SQL của trang listing đo lại ở PR. Trang Hồ sơ rule thêm hai
câu thống kê (xuất hiện, phản hồi) cho cả bảng, không N+1. Ngân sách ADR-065 không đổi; số đo ghi trong [deploy-readiness](../deploy-readiness.md).

## Hệ quả

- Mặc định bật cờ: **ít rule là `ERROR` hơn trước** (rule nguồn `secondary` hết chặn "Sẵn sàng xuất"), nên số listing bị chặn giảm; đó là mục tiêu, và danh sách rule `ERROR` mặc định nằm ở tài liệu.
- Đổi hồ sơ rà lại mọi listing của project đó (tốn hạn mức phân tích như mọi lượt rà; trademark có cache của nó).
- Hai project cùng client có thể thấy hai kết quả khác nhau cho cùng một câu chữ: cố ý, và trang listing nói rõ nguồn và mức.
- `Level` của rà nền có thêm `INFO`; `AuditSchemaTest` đọc ràng buộc cuối cùng (V64) cho `ck_workspace_listing_finding_level`.
- Một rule `ERROR` verified có thể bị project tắt: dành cho nhóm viết listing kiểu khác; lịch sử giữ ai tắt và vì sao, và `OWNER` thấy mọi project.

## Chưa làm / chưa xác minh / câu hỏi mở

- **Trùng tiêu đề** và **giá trị hợp lệ của template** là hai kiểm tra nội bộ mà yêu cầu nhắc, nhưng **chưa có trong rà nền** (trùng tiêu đề chưa tồn tại; giá trị hợp lệ chỉ là cảnh báo lúc xuất, `WorkspaceExports.validate`).
  Danh mục có chỗ cho chúng (`INTERNAL`) khi chúng thành finding của rà nền; tắt bước "kiểm giá trị" của màn hình xuất theo hồ sơ chưa làm.
- **UX-1** (kiểm thử trước khi lưu) chưa có trên `main`; khi có, nó phải dùng `Env` và `RuleProfiles.View` của project (như `auditNow`).
- Ngưỡng 20% / 10 phản hồi là mặc định chưa đo trên dữ liệu thật; tỉ lệ báo nhầm là của cả client (xem §8).
- Rule của kho chưa có trong ruleset (`clone_leftover_from_source`) có mức gốc `WARNING` đọc từ pack của nó; hai rule `optional` của ADR-039 chỉ xuất hiện khi ruleset đang chạy khai chúng.
- Danh sách rule `ERROR` mặc định suy ra từ `severity` + `source.status` của ruleset đang chạy; chưa ai đối chiếu từng rule với trang chính thức của sàn bằng tay (nguồn Amazon cần đăng nhập Seller Central).
- Chữ VI/EN chưa được người bản ngữ xem lại; chưa chạy bằng Docker/Testcontainers (CI chạy các test cần Docker).

## Bổ sung bởi ADR-068

[ADR-068](ADR-068-unified-workspace-listing-page-and-shared-editing-parts.md) trả lời hai chỗ "chưa có" của ADR này và **thay** một chỗ của §8:

- **§6 và "Chưa làm" (UX-1)**: kiểm thử trước khi lưu giờ có (`DraftChecker`) và dùng đúng `Env` và `RuleProfiles.View` của project như `auditNow`: mức hiệu lực, allowlist nhãn, watchlist chung và của project; nó không ghi gì và không gọi LLM judge.
- **§8, tỉ lệ báo nhầm** (thay câu "tỉ lệ báo nhầm là của client, không phải của project"): khi trang listing hợp nhất bật, phản hồi trên phát hiện **của kho** (`workspace_finding_verdict`, V65) được tính vào số phản hồi và tỉ lệ của rule, **theo project của listing** (listing → tài khoản → project), cộng với
  phản hồi `finding_verdict` của cả client như trước. Bảng ghi thêm "trong đó n từ kho". Rule `clone-leftover` tính cùng cách (`clone-leftover:ANY:…`). Cờ tắt: trang hồ sơ đúng như cũ (`RuleProfileService.Row.fromWorkspace` luôn 0).
- **§10**: trang listing đọc hồ sơ bằng **một** câu (`RuleProfiles.viewForDisplay`: phiên bản và mức, không có allowlist) thay vì ba, vì trang chỉ hiện mức. Rà nền vẫn đọc đủ ba (`RuleProfiles.view`).

## Bổ sung bởi ADR-071

[ADR-071](ADR-071-template-requirements-required-columns-and-valid-values.md) thêm vào đây hai chỗ và **không đổi** chỗ nào khác:

- **§3 (mặc định theo nguồn)**: thêm loại **`TEMPLATE`** — ba rule của pack `template-requirements` làm từ template Amazon của chính tài khoản, **coi như verified**. `template_required_missing` và `template_invalid_value`: mặc định `ERROR`, tối đa `ERROR`;
  `template_conditional_review`: mặc định `OFF`, tối đa `WARNING`. Khoá `template-requirements:AMAZON:<ruleId>`; ba rule chỉ có trong `RuleCatalog` khi `listing-guard.workspace.template-requirements.enabled` bật.
- **§6 (khoá phân tích)**: khi template của listing có yêu cầu, `Env.analysisVersion` được bọc thêm `<template.id>:<version yêu cầu>` (và `cloneAnalysisVersion` cũng vậy); cổng chỉ coi một kết quả là hiện hành khi `workspace_listing_audit.template_requirements_version` bằng version đang hiệu lực. Với cờ tắt hay template không có yêu cầu, công thức là công thức cũ.

