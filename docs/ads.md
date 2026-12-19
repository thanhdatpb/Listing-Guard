# Ads bulk files: Sponsored Products, Brands and Display

Disabled by default. No Ads credentials or network client is needed: the module writes a file that a person uploads in the
Ads console. [ADR-097](adr/ADR-097-sponsored-products-bulksheets.md) records the plan and file formats and what is unverified;
[ADR-100](adr/ADR-100-ads-screen-roles-suggested-bids.md) records the screen, the roles and the suggested bids;
[ADR-102](adr/ADR-102-sponsored-brands-and-display.md) adds Sponsored Brands and Sponsored Display. The
[flow diagram](images/ads-sp-flow.md) shows the local boundaries. The account must be an enabled Amazon workspace seller account.

Each ad product has its own switch: `LISTING_GUARD_ADS_SP_ENABLED`, `LISTING_GUARD_ADS_SB_ENABLED`, `LISTING_GUARD_ADS_SD_ENABLED`
(`listing-guard.ads.sp|sb|sd.enabled`), used with the existing workspace, Console, app nav, projects and Console workspace mode. The
menu shows **Quảng cáo** (`/app/ads`) while any of the three is on. With more than one on, **Loại quảng cáo** on the page picks the
product; a batch keeps the product it was made with. Keywords, brand names and headlines also need
`listing-guard.phrase-screening.enabled=true` and the existing trademark plan and quota: without them a keyword is
"Cần sửa ngay" and the file cannot be exported.

## Hướng dẫn cho người mới

Mở **Quảng cáo** trên menu, chọn tài khoản Amazon. Trang có ba tab: **Đợt quảng cáo**, **Mẫu & chỉ mục**, **Quy tắc**.

### Trước lần đầu (trưởng dự án hoặc ADMIN)

1. Tab **Mẫu & chỉ mục** > **Mẫu và chỉ mục thực thể**: chọn mẫu Sponsored Products (XLSX) tải từ Ads console.
2. Chọn đúng **Trang tính** và **Dòng tiêu đề** (nhìn các dòng đầu hiện ra). Xem bảng **Cột trong tệp / Được hiểu là**: cột ghi
   "Không dùng" sẽ để trống trong tệp xuất.
3. Nếu trang hỏi "các giá trị cho phép" (kiểu khớp, chiến lược giá thầu), gõ đúng các giá trị Ads console dùng, cách nhau bằng dấu phẩy.
4. Muốn **Cập nhật** quảng cáo đang chạy: tải tệp hiện có từ Ads console, đánh dấu "Tệp này tải từ Ads console…". Tệp đó trở thành
   mẫu mới và chỉ mục thực thể mới. Số liệu chi tiêu trong tệp không được lưu.
5. Bấm **Lưu mẫu**.
6. (Không bắt buộc) **Bid gợi ý**: tải tệp XLSX hoặc CSV làm tay, có cột `Keyword`, `Low`, `Suggested`, `High`, thêm `Match Type`
   nếu có; số dùng dấu chấm (0.45). Tệp mới thay tệp cũ. Định dạng này chưa được xác minh với tệp nào của Amazon.
7. Tab **Quy tắc**: xem giới hạn ngân sách và bid, mẫu đặt tên, mức của từ khóa trùng tên thương hiệu, mức bid gợi ý mặc định.

### Lập một đợt

1. Tab **Đợt quảng cáo** > **Tạo đợt mới**. Đặt **Tên đợt**, chọn **Thị trường**.
2. **Chiến dịch**: bấm **Thêm chiến dịch**, hoặc mở "Tạo tên chiến dịch theo mẫu". Điền ngân sách ngày, ngày bắt đầu, nhắm mục tiêu
   (MANUAL nếu có từ khóa, AUTO nếu không), chiến lược giá thầu, trạng thái.
3. **Nhóm quảng cáo**: thêm nhóm, chọn đúng tên chiến dịch, điền bid mặc định.
4. **Quảng cáo sản phẩm**: mở "Chọn SKU từ listing", chọn chiến dịch và nhóm, tìm SKU. Mỗi SKU có mức và tình trạng trên sàn.
   Không thêm được thì trang ghi lý do: chưa LIVE, chưa kiểm, còn mục Cần sửa ngay, là biến thể cha, hoặc thuộc tài khoản khác.
5. **Từ khóa**: mở "Dán từ khóa từ bảng tính". Chép từ bảng tính ba cột: từ khóa, kiểu khớp, bid; dán vào, bấm **Thêm các từ khóa này**.
6. (Không bắt buộc) Chọn mức Thấp / Gợi ý / Cao, bấm **Điền bid theo gợi ý**. Từ khóa không có gợi ý giữ bid đang có, hoặc lấy bid
   mặc định của nhóm, và khi kiểm sẽ ghi **Nên xem** "chưa có bid gợi ý". Hệ thống không tự đặt bid.
7. Bấm **Lưu và kiểm**. Bảng kết quả chia **Cần sửa ngay**, **Nên xem**, **Ổn**; bấm tên dòng để đến chỗ cần sửa.
8. Khi không còn **Cần sửa ngay**, bấm **Xuất file**. Đợt chuyển sang chỉ xem. Muốn làm tiếp: **Tạo đợt mới từ đợt này**.
9. Đăng tệp bằng tay lên Ads console.
10. Ads console trả tệp kết quả: mở lại đợt > **Kết quả** > chọn tệp, **Tải tệp kết quả lên**. Lỗi khớp được hiện ngay dưới dòng;
    lỗi không khớp hoặc khớp nhiều dòng được liệt kê riêng.

Với đợt **Cập nhật**: đổi **Thao tác** của dòng sang "Cập nhật", gõ đúng tên như trong tệp đã tải, chỉ đổi bid, ngân sách hoặc
trạng thái (Tạm dừng, Lưu trữ). Không có xóa.

## Sponsored Brands

Layout unverified: no file of the Ads console has been read. Switch: `LISTING_GUARD_ADS_SB_ENABLED=true`.

1. Chọn **Loại quảng cáo: Sponsored Brands**. Trưởng dự án hoặc ADMIN tải mẫu Sponsored Brands ở tab **Mẫu & chỉ mục** (mẫu riêng,
   không dùng chung với Sponsored Products). Nếu trang hỏi giá trị cho phép (kiểu khớp, loại ngân sách, định dạng quảng cáo), gõ đúng
   giá trị Ads console dùng.
2. Tab **Quy tắc**: **Thêm thị trường** và điền giới hạn ngân sách, bid cho Sponsored Brands. Không có giới hạn thì lưu được đợt
   nhưng không xuất được.
3. **Chiến dịch**: loại và số ngân sách, ngày, trạng thái, định dạng quảng cáo, brand entity ID; trang đích là địa chỉ trang cửa
   hàng (`https://…`) hoặc để trống khi chiến dịch có quảng cáo sản phẩm. Brand name, headline, logo asset ID, custom image asset ID,
   video asset ID do người dùng tự gõ. Listing Guard không tải lên, không lưu ảnh hay video.
4. Nhóm quảng cáo, sản phẩm (chọn SKU từ listing), từ khóa (kể cả phủ định) và **Mục tiêu** (biểu thức sản phẩm hoặc danh mục), mỗi
   từ khóa và mục tiêu có bid.
5. Headline và brand name được kiểm như từ khóa: tên thương hiệu của công ty khác ghi **Nên xem** theo mức đặt ở **Quy tắc**.

## Sponsored Display

Layout unverified: no file of the Ads console has been read. Switch: `LISTING_GUARD_ADS_SD_ENABLED=true`.

1. Chọn **Loại quảng cáo: Sponsored Display**, tải mẫu Sponsored Display. Tactic, cost type và bid optimisation chỉ được chọn từ
   giá trị cho phép của mẫu (hoặc giá trị đã gõ khi tải mẫu); hệ thống không tự đặt ra giá trị.
2. Điền giới hạn ngân sách và bid cho Sponsored Display ở tab **Quy tắc**.
3. **Chiến dịch** (tactic, cost type, ngân sách, ngày), **Nhóm quảng cáo** (bid optimisation, bid mặc định), **Quảng cáo sản phẩm**
   và **Mục tiêu**: mỗi mục tiêu là một biểu thức sản phẩm/danh mục hoặc một audience ID, không cả hai. Không có từ khóa.

## Rules shared by the three products

A Create uses the exact parent names of the plan; an Update takes its IDs from a console download of the same ad product and changes
only bid, budget and state. The states are Paused or Archived; nothing is deleted. A product ad needs a SKU that is live with a clean
check. The campaign cap, the results upload with leader hints ([ADR-101](adr/ADR-101-file-status-hints-partial-update.md)) and the roles
below are the same. Each product has its own template, entity index, column aliases and labels (`sb-*.json`, `sd-*.json`) and its own
limits in the account policy (`productLimits.SB`, `productLimits.SD`); Sponsored Products keeps `marketplaces`. No limits ship for
Brands or Display, and Sponsored Products limits are never borrowed. Only the current dialect exists for them.

## Who may do what

The account's policy setting **role mapping** (`roleMapping`, per account) is `PROJECT_ROLES` by default. A role is the one in the
account's project; a client OWNER counts as lead. This mapping is provisional until the company confirms it. There is no approval step.

| Who | Template, index, suggested bids, rules | Batches |
| --- | --- | --- |
| ADMIN | yes | all; assigns |
| Lead | yes | all; assigns to a seller of the project |
| Seller | no | creates; sees, edits, checks and exports only the ones they made or were given |
| Reviewer | no | reads all |

With `ADMIN_ONLY`, or without projects, only ADMIN writes; others who see the account read. A policy saved before ADR-100 (with
`exportRoles`) is read as `PROJECT_ROLES`; choose `ADMIN_ONLY` to keep it to ADMIN.

## Routes

Session authentication, CSRF and current database roles are identical to other `/app-api` operations. `GET /app-api/ads/accounts`
lists the accounts. The routes below start with `/app-api/ads/accounts/{account}` and return the standard `AppResponse` envelope,
except XLSX export and RFC 7807 failures. `/setup`, `/preview` and `/templates` take `product=SP|SB|SD`; `Draft` and the fill request
carry `product`. Without it the first product that is on is meant. A product that is off answers 404.

| Method | Suffix | Input / result |
| --- | --- | --- |
| GET | `/setup?product=` | Policy, the person's rights, template summary, index size, suggested-bid summary, sellers to assign (leads) |
| GET / PUT | `/policy` | Read / replace `AdsModels.Policy`: naming pattern, maximum campaigns/file, brand finding level, marketplace currency/budget/bid bounds, role mapping, default bid level |
| POST | `/preview` | Multipart XLSX `file`, `sheet`, `headerRow` → sheets, first rows, how columns are read; stores nothing |
| POST | `/suggested-bids` | Multipart XLSX or CSV `file` → replaces the account's suggested bids |
| POST | `/suggested-bids/fill` | `{marketplace, level, rows}` → rows with suggested bids, clamped and rounded to 0.01; saves nothing |
| GET | `/skus` | `q`, `page` → SKUs of the account with level, live state and why one cannot be advertised |
| POST | `/batches/{batch}/copy` | `{name}` → new draft with the same rows |
| PUT | `/batches/{batch}/assignee` | `{assignee}` (a seller of the project, or null); leads and ADMIN |
| POST | `/names` | Token-value JSON object → proposed name; does not save anything |
| POST | `/templates` | Multipart `file`, `sheet`, `headerRow` (1-based, default 1), `index` (default false), optional JSON part `validValues` → immutable template ID/map and index count |
| GET / POST | `/batches` | Summaries (newest 200) / `Draft` JSON → saved batch |
| GET / PUT | `/batches/{batch}` | Read / replace draft with `?version=N`; rows carry stable UUIDs |
| POST | `/batches/{batch}/validate` | Findings; may use existing screening quota; does not export |
| POST | `/batches/{batch}/export?version=N` | Revalidate → `ads-<sp\|sb\|sd>.xlsx`; a FIX returns 422 with findings and leaves the draft unchanged |
| POST | `/batches/{batch}/results` | Multipart XLSX `file`, `sheet`, `headerRow` → matched/ambiguous/unmatched error rows |
| GET | `/batches/{batch}/results/{result}` | Read an attached result, scoped to that batch/account |

Sponsored Products plan rules: row entity is CAMPAIGN/AD_GROUP/PRODUCT_AD/KEYWORD; operation CREATE/UPDATE; state ENABLED/PAUSED/ARCHIVED.
A campaign Create needs budget, start date, targeting AUTO/MANUAL and a template-valid bidding strategy. Ad groups need a
default bid; positive keywords need a bid and a template-valid match type. Negative keywords use `negative=true`. A product ad
needs a SKU of this account that is live on the marketplace (not a variation parent, not discontinued) and whose current check
has nothing to fix now. Campaign and ad group references are case sensitive. Export checks everything again. Updates resolve
IDs from the imported index and write only bid, budget and state. Exported batches cannot change.

Configuration lives in `api/src/main/resources/ads/`: aliases, dialect labels and initial policy. Account policy overrides the initial
policy as a whole; preserve desired marketplace entries when replacing it. No non-US fallback exists. The naming example is provisional:
`[SKU][ddmmyy][firstname][type]-[subtype]-[kw/ASIN][desc]`. The generator requires every referenced token and six digits for `ddmmyy`.
Names that fail the pattern are WATCH, never automatically changed. Marketplace limits and valid-value lists are data, not Java constants.

Uploads use the workspace's byte, row, column and zip bounds and require XLSX. Set the servlet multipart limits consistently with workspace
limits. JSON bodies retain the normal API body bound. No bulk file is partially imported or truncated. A template version is pinned to each
batch; replacing a template affects new batches. Result messages are limited to 2,000 characters and codes to 200.

The synthetic test suite covers both layouts, index projection, update restrictions, limits, account isolation, the roles,
suggested bids, export state, clean-workbook output and error attachment. Use a scoped run:

```sh
./mvnw -B -pl api -am -Dskip.web=true '-Dtest=Ads*Test' -Dsurefire.failIfNoSpecifiedTests=false test
(cd web && npx vitest run src/screens/ads)
```

Before production use: obtain a real template and results file, confirm all exported labels/date conventions in the Ads console,
and resolve ad types, naming ownership, the suggested-bid file format, brand keyword policy and the role mapping. Performance
reports and automatic bid optimisation are not part of this module.

## Review corrections after PR #300

See the [requirement review](implementation/ads-sp-review.md). Keyword screening reuses the existing normalizer and preparation,
checks a repeated normalized phrase once per validation, and applies findings to every matching plan row. Requests fit both phrase
and fuzzy budgets. A fuzzy budget of zero still means incomplete catalog screening blocks export; no check is bypassed.
Each screening request uses its own transaction: availability/plan/quota refusals become FIX findings without corrupting the batch
transaction, and completed lookups consume the existing quota even if export later fails.

Current-format index rows must explicitly name Sponsored Products in Product. Duplicate IDs and contradictory parent IDs are refused;
reimport a corrected download if an older index fails validation. Informational campaign/group name columns can supply missing read values,
while exports use the writable name columns. Result files may identify a row by Entity or unambiguous identity fields, and must contain
Error Code or Error Message (aliases apply). Conflicting known IDs never fall back to a name match.
