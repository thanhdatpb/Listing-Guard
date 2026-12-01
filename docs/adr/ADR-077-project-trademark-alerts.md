# ADR-077 — Cảnh báo trademark theo project

- Trạng thái: **Bản nháp, chờ duyệt** (2026-12-01). Chưa có mã.
- Liên quan:
  - **thay** §7 "Email" của [ADR-061](ADR-061-workspace-background-audit-highlights-and-email-alerts.md) và câu "Email cảnh báo" của
    [ADR-066](ADR-066-projects-brands-and-project-roles.md);
  - giữ cách tính "rủi ro mới" của [ADR-035](ADR-035-periodic-reaudit.md);
  - dùng góp ý "Báo nhầm" của ADR-068 §5, bảng điều hành của ADR-074, múi giờ console của ADR-076.
- Phạm vi:
  - email và bản ghi cảnh báo trademark của kho listing;
  - migration **V72**, chỉ thêm bảng, không sửa bảng cũ.
  - Không đổi `/api/v1`, SDK, MCP, ruleset, `analysisVersion`, luật "rủi ro mới" hay cổng xuất.
- Số: **ADR-077** và **V72** trống trên `origin/main` (`e56bd591`). PR1b chuyển sang ADR-078 và V73.
- **Phụ thuộc:** giờ gửi bản tin dùng `listing-guard.console.time-zone` của ADR-076 (PR2, nhánh `fix/console-local-time`, **chưa merge**).
  Mã của ADR này chỉ merge sau PR2. Nếu PR2 không merge thì bản tin chạy theo UTC và ADR này phải sửa lại.

## Bối cảnh

Giá trị cốt lõi cho HappyC là: mỗi sáng mỗi người biết **listing nào của mình** vừa bị nhãn mới chạm tới.
- Seller nhận listing mình phụ trách.
- Lead nhận cả project.
- CCO (vai trò OWNER, ADR-066) nhận bản tổng hợp mọi project.
- Người ở project khác không nhận gì.

Hiện trạng (khảo sát ALERT-0, mã ở `e56bd591`):
- `AlertService.send` chạy **sau mỗi lượt rà và mỗi lần lưu**.
- Người nhận: người phụ trách listing, LEAD của project, cùng **mọi OWNER và mọi ADMIN** của client (`ProjectAccess.runners`). CCO nhận
  chung mẫu "admin" (một bảng phẳng).
- Dấu "đã báo" là `workspace_listing_audit.alerted_at`, **theo listing**:
  - người bị trần ngày (`daily-cap` 3, ngày UTC) hoặc đã tắt mail không bao giờ nhận, nếu người khác đã nhận;
  - không có trạng thái xử lý, nên không đo được thời gian xử lý.
- N+1: mỗi project một câu (`runners`), mỗi người một câu (`sentOn`).

## Quyết định

### 1. Người nhận

| Người | Nhận |
|---|---|
| SELLER là người phụ trách listing | Cảnh báo về **listing của mình**, ở mọi project |
| LEAD | Mọi cảnh báo của **project mình lead**, nhóm theo seller |
| OWNER (CCO) | **Bản tổng hợp theo từng project**: số cảnh báo mới, số mức cao, số chưa xử lý quá hạn. Không trích nội dung listing |
| ADMIN | **Mặc định không nhận.** Chỉ nhận theo vai trò của mình trong project, nếu là thành viên (ví dụ LEAD) |
| REVIEWER, SELLER không phụ trách, người ở project khác | Không nhận |
| Listing chưa có người phụ trách | LEAD của project; project không có LEAD thì OWNER |

- Người đã tắt mail (`workspace_alert_pref`) không nhận email, nhưng vẫn thấy cảnh báo trong Console.
- **ADMIN không còn mặc nhiên nhận.** Đây là điểm đổi so với ADR-066.

### 2. Lịch gửi

- **Bản tin buổi sáng**, mỗi người tối đa một bản mỗi ngày.
  - Cron `listing-guard.workspace.alerts.digest-cron`, mặc định `0 0 8 * * *`, theo `listing-guard.console.time-zone` (ADR-076).
  - Bản tin gồm các cảnh báo **mà người đó chưa nhận** (xem mục 4), không phải các cảnh báo "chưa ai nhận".
- **Gửi ngay** khi có rủi ro **HIGH** (mức `ERROR` hoặc `HIGH`) trên listing **đang bán (LIVE) hoặc đã xuất (EXPORTED)**.
  - Tính theo `daily-cap` của từng người; vượt trần thì cảnh báo vào bản tin hôm sau.
  - Tiêu chí này là tạm thời: **SCORE-1 sẽ thay** bằng điểm rủi ro.
- **Bỏ** việc gửi sau mỗi lần lưu: người lưu đã thấy kết quả trên trang.

### 3. Cảnh báo nhóm

- Khi **một nhãn hoặc một mục watchlist chạm hơn K listing của một project** trong cùng một ngày (K mặc định **20**, cấu hình
  `listing-guard.workspace.alerts.group-threshold`), các cảnh báo đó gộp thành **một cảnh báo nhóm**.
- Cảnh báo nhóm chỉ gửi cho **LEAD và CCO**: "nhãn X chạm N listing", link tới Kho đã lọc theo nhãn.
- **Seller không nhận email riêng** cho nhãn đó, nhưng vẫn thấy từng listing trong Console như hiện nay.
- Mỗi cảnh báo con vẫn có trạng thái riêng.
- Lý do: một nhãn rất chung (một từ thông dụng) sẽ làm ngập hộp thư; lead quyết định một lần cho cả nhóm, ví dụ "Báo nhầm" ở mức project.

### 4. Dữ liệu (V72, chỉ thêm)

| Bảng | Cột chính | Ghi chú |
|---|---|---|
| `workspace_alert` | `id`, `client_id`, `project_id`, `listing_id`, `subject_kind` (CATALOG / WATCHLIST), `mark_norm` hoặc `watchlist_entry_id`, `mark_label`, `level`, `status`, `group_id`, `opened_at`, `resolved_at`, `resolved_by`, `resolution_note` | Một dòng cho mỗi cặp (nhãn hoặc mục watchlist, listing); `UNIQUE (client_id, listing_id, subject_kind, subject)`. `status`: **NEW / IN_PROGRESS / FIXED / FALSE_POSITIVE / ACCEPTED** (Mới / Đang xử lý / Đã sửa / Báo nhầm / Chấp nhận rủi ro) |
| `workspace_alert_group` | `id`, `client_id`, `project_id`, `subject_kind`, `subject`, `listing_count`, `opened_at` | Cảnh báo nhóm (mục 3) |
| `workspace_alert_delivery` | `id`, `client_id`, `alert_id` hoặc `group_id`, `recipient_id`, `channel` (EMAIL), `kind` (IMMEDIATE / DIGEST / REMINDER / OVERDUE), `sent_at`, `sent_on` | Giao nhận **theo từng người nhận**; `UNIQUE (alert_or_group, recipient_id, kind)`. Thay vai trò của `alerted_at` |
| `workspace_alert_dismissal` | `client_id`, `project_id`, `mark_norm`, `phrase_norm`, `reason`, `created_by`, `created_at` | "Báo nhầm" theo bộ (nhãn, cụm từ, project) |

- Người bị trần ngày hoặc đã tắt mail **vẫn nhận khi trần mở lại hoặc khi bật lại**: bản tin lấy các cảnh báo còn mở mà người đó chưa có
  dòng `delivery`.
- `workspace_listing_audit.alerted_at` vẫn được ghi để tương thích (chế độ cũ, rollback) nhưng không còn là nguồn sự thật.
- Index theo `(client_id, project_id, status)` và `(client_id, recipient_id, sent_on)`.

### 5. Quy tắc trạng thái

- **Mở:** khi lượt rà đánh dấu rủi ro mới cho một (nhãn hoặc mục watchlist, listing) chưa có cảnh báo mở, theo luật ADR-035, thì tạo **NEW**.
- **Đang xử lý:** khi có người bấm "Đã xem", hoặc sửa listing mà phát hiện vẫn còn.
- **Đã sửa:** tự động, khi **lần kiểm lại** listing không còn phát hiện đó. Ghi `resolved_at` và người sửa (lấy từ lịch sử).
- **Báo nhầm:**
  - khi có người chọn "Báo nhầm" (góp ý ADR-068 §5) và người có quyền (LEAD, OWNER) xác nhận;
  - ghi một dòng `dismissal` (nhãn, cụm từ, project), và **không báo lại** cho cùng bộ đó;
  - góp ý của một seller một mình không đóng cảnh báo.
- **Chấp nhận rủi ro:** LEAD hoặc OWNER đóng kèm lý do; thường đi cùng việc mở cổng xuất (ADR-063).
- **Báo lại** một cảnh báo đã đóng, kể cả đã báo nhầm hay đã chấp nhận, khi **nhãn nâng trạng thái**: mức phát hiện tăng (WARNING lên HIGH
  hoặc ERROR), hoặc nhãn trong catalog chuyển từ đơn đang chờ sang đã đăng ký.
- **Quá hạn**, tính bằng ngày làm việc (thứ Hai đến thứ Sáu, theo múi giờ console; chưa tính ngày lễ):
  - cảnh báo NEW hoặc IN_PROGRESS quá **2 ngày làm việc** thì nhắc LEAD một lần (`kind = REMINDER`);
  - quá **5 ngày làm việc** thì vào mục **"Quá hạn"** của bản tin CCO.

### 6. Hiệu năng

- `AlertService` đọc trong **số câu cố định**, không phụ thuộc số project hay số người:
  1. cảnh báo mở của client;
  2. **mọi** thành viên project của client, một câu;
  3. tài khoản của client;
  4. những người đã tắt mail;
  5. số email đã gửi hôm nay theo người nhận, một câu `GROUP BY`;
  6. đoạn trích, theo lô.
- Bỏ `ProjectAccess.runners` gọi mỗi project một câu và `sentOn` gọi mỗi người một câu.
- Test đếm câu SQL: không đổi khi số project tăng từ 2 lên 20.

### 7. Demo và kiểm thử

- **Demo seed:** thêm một **project hư cấu thứ hai** ("Beta Demo"), có lead và seller dùng địa chỉ `@example.test`, kèm tài khoản bán và vài
  listing riêng.
- **Lệnh admin** `demo catalog add-mark --mark=<nhãn hư cấu> [--class=…]`:
  - nạp một "nhãn mới" hư cấu vào **catalog DEMO** (`/catalogs/demo`, không phải USPTO), bật phiên bản catalog mới;
  - lượt rà CATALOG tự chạy.
  - Từ đó chạy được kịch bản: project A nhận, project B không nhận, CCO có bản tin.

**Sáu kịch bản test** (`ProjectAuditIntegrationTest` mở rộng, cùng một test mới cho bản tin, `Clock` cố định 08:00 theo múi giờ console):

1. **Cổng project:** nhãn mới chạm L1 của project A, L2 của B sạch.
   - Nhận: seller A (L1), LEAD A (L1), CCO (khối A).
   - Không nhận: seller B, LEAD B, REVIEWER A, ADMIN không thuộc project, người của client khác.
   - Không email nào chứa SKU của B.
2. **Theo từng người nhận:** seller A đã chạm trần ngày.
   - LEAD A vẫn nhận.
   - Hôm sau seller A nhận L1 trong bản tin.
   - Seller A bật lại mail sau khi đã tắt thì nhận các cảnh báo còn mở.
3. **Gửi ngay:** HIGH trên listing LIVE hoặc EXPORTED thì gửi ngay; HIGH trên listing nháp và WARNING trên listing đang bán thì chờ bản tin.
4. **Cảnh báo nhóm:** một nhãn chạm 21 listing của A (K = 20).
   - LEAD A và CCO nhận một cảnh báo nhóm; seller A không nhận email riêng cho nhãn đó.
   - Với 20 listing thì không gộp.
5. **Vòng đời:**
   - Sửa listing và kiểm lại sạch thì cảnh báo thành FIXED, có `resolved_at`.
   - "Báo nhầm" được LEAD xác nhận thì không báo lại cho (nhãn, cụm từ, project).
   - Nhãn nâng từ WARNING lên HIGH thì báo lại.
6. **Quá hạn và hiệu năng:**
   - Mở quá 2 ngày làm việc thì LEAD nhận nhắc một lần.
   - Quá 5 ngày thì vào "Quá hạn" của CCO.
   - Số câu SQL của một lần gửi không đổi khi có 2 hay 20 project.

### 8. Tương thích và rollback

- **Cờ mới** `listing-guard.workspace.alerts.mode`: `legacy` (mặc định, hành vi ADR-061/066 giữ nguyên) hoặc `project` (ADR này).
- Cờ cũ `listing-guard.workspace.alerts.email.enabled` vẫn là công tắc chung của email. `daily-cap`, `excerpt-chars`, `max-rows` và
  `workspace_alert_pref` dùng chung cho cả hai chế độ.
- **Rollback:** đặt `mode=legacy` rồi khởi động lại.
  - Mã cũ chạy như trước.
  - Các bảng V72 nằm yên; không cần migration ngược, vì `alerted_at` vẫn được ghi ở cả hai chế độ.
  - Muốn bỏ hẳn thì một migration sau (V7x) mới được xoá bảng, sau khi chắc chắn không quay lại.
- Bật lại `project` sau một thời gian ở `legacy` thì cảnh báo mở được dựng lại từ các phát hiện `is_new` hiện có, không gửi trùng.
  Bảng `delivery` giữ những gì đã gửi.

## Hệ quả

- Seller, lead và CCO nhận đúng phần của mình, mỗi sáng một lần; chỉ việc nghiêm trọng mới gửi ngay. ADMIN không thuộc project hết nhận mail.
- Đo được thời gian xử lý (từ `opened_at` tới `resolved_at`) theo project và theo người. Bảng điều hành (ADR-074) có thể hiện trung vị sau.
- Thêm 4 bảng và một job cron. Phải giữ hai chế độ cho tới khi bỏ `legacy`.

## Chưa quyết, cần duyệt

- Có cần duyệt "Báo nhầm" (LEAD hoặc OWNER xác nhận), hay góp ý của seller đủ để đóng cảnh báo?
- "Nhãn nâng trạng thái": catalog DEMO và USPTO có ghi trạng thái đơn (đang chờ, đã đăng ký) đủ để so sánh không? Nếu không, chỉ xét mức tăng.
- Danh sách ngày lễ cho "ngày làm việc".
