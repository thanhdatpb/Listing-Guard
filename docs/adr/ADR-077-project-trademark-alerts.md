# ADR-077 — Cảnh báo trademark theo project

- Trạng thái: **Bản nháp, chờ duyệt.** Viết ngày 2026-12-01; sửa ngày 2026-12-02 theo các quyết định của người duy trì (mục "Đã quyết").
  Chưa có mã.
- Liên quan:
  - **thay** §7 "Email" của [ADR-061](ADR-061-workspace-background-audit-highlights-and-email-alerts.md) và câu "Email cảnh báo" của
    [ADR-066](ADR-066-projects-brands-and-project-roles.md);
  - giữ cách tính "rủi ro mới" của [ADR-035](ADR-035-periodic-reaudit.md);
  - dùng góp ý "Báo nhầm" của ADR-068 §5, trạng thái USPTO của ADR-009 mục "TSDR status check" (job `tsdr-status`, bảng `tsdr_status`,
    V34), bảng điều hành của ADR-074, múi giờ console của ADR-076.
- Phạm vi:
  - email và bản ghi cảnh báo trademark của kho listing;
  - migration **V72**, chỉ thêm bảng, không sửa bảng cũ.
  - Không đổi `/api/v1`, SDK, MCP, ruleset, `analysisVersion`, luật "rủi ro mới" hay cổng xuất.
- Số:
  - **ADR-077** và **V72** chưa dùng trên `origin/main` (`aa1c9f2d`) và trên các nhánh chưa merge (quét ngày 2026-12-02).
  - ADR-078 và V73 dành cho PR1b.
- **Phụ thuộc:** giờ gửi bản tin dùng `listing-guard.console.time-zone` của ADR-076. PR2 đã merge vào main (#179, `aa1c9f2d`).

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
| OWNER (CCO) | **Bản tổng hợp theo từng project**: số cảnh báo mới, số "Cần sửa ngay", số chưa xử lý quá hạn. Không trích nội dung listing |
| ADMIN | **Mặc định không nhận.** Chỉ nhận theo vai trò của mình trong project, nếu là thành viên (ví dụ LEAD) |
| REVIEWER, SELLER không phụ trách, người ở project khác | Không nhận |
| Listing chưa có người phụ trách | LEAD của project; project không có LEAD thì OWNER |

- Người đã tắt mail (`workspace_alert_pref`) không nhận email, nhưng vẫn thấy cảnh báo trong Console.
- **ADMIN không còn mặc nhiên nhận.** Đây là điểm đổi so với ADR-066.

### 2. Mức của cảnh báo theo trạng thái đơn nhãn

Catalog lưu **trạng thái đơn nhãn** và **ngày đổi trạng thái**:
- với USPTO là `tsdr_status` (V34: `status_code`, `status_date`, `status_class`), qua bảng ánh xạ mã trạng thái hiện có;
- với catalog DEMO là trường tương ứng mà lệnh demo ghi (mục 8).

Mỗi cảnh báo mang trạng thái đơn nhãn tại lúc mở:

| Trạng thái đơn nhãn | Mức cảnh báo | Ý nghĩa |
|---|---|---|
| Đã cấp (registered) | **Cần sửa ngay** | Listing đang dùng một nhãn đã được bảo hộ |
| Đang chờ (pending) | **Theo dõi** | Chưa phải lỗi chặn ngay. **Báo lại** khi catalog ghi nhãn đã được cấp, theo ngày đổi trạng thái; khi đó mức chuyển thành "Cần sửa ngay" |

Mức này không đổi cổng xuất: lỗi chặn vẫn theo rule và trademark như hiện nay.

### 3. Lịch gửi

- **Gửi ngay** khi có rủi ro **HIGH** (mức `ERROR` hoặc `HIGH`) trên listing **đang bán** (`LIVE`).
  - Tính theo `daily-cap` của từng người; vượt trần thì vào bản tóm tắt hôm sau.
  - Tiêu chí HIGH là tạm thời: **SCORE-1 sẽ thay** bằng điểm rủi ro.
- **Phần còn lại vào bản tóm tắt 08:00 hằng ngày**, mỗi người tối đa một bản mỗi ngày.
  - "Phần còn lại" gồm HIGH trên listing đã xuất mà chưa bán, listing nháp, và mọi mức thấp hơn.
  - Cron `listing-guard.workspace.alerts.digest-cron`, mặc định `0 0 8 * * *`, theo `listing-guard.console.time-zone` (ADR-076).
  - Bản tóm tắt gồm các cảnh báo **mà người đó chưa nhận** (mục 5), không phải các cảnh báo "chưa ai nhận".
- **Bỏ** việc gửi sau mỗi lần lưu: người lưu đã thấy kết quả trên trang.

### 4. Cảnh báo nhóm

- Khi **một nhãn hoặc một mục watchlist chạm hơn K listing của một project** trong cùng một ngày (K mặc định **20**, cấu hình
  `listing-guard.workspace.alerts.group-threshold`), các cảnh báo đó gộp thành **một cảnh báo nhóm**.
- Cảnh báo nhóm chỉ gửi cho **LEAD và CCO**: "nhãn X chạm N listing", link tới Kho đã lọc theo nhãn.
- **Seller không nhận email riêng** cho nhãn đó, nhưng vẫn thấy từng listing trong Console như hiện nay.
- Mỗi cảnh báo con vẫn có trạng thái riêng.
- Lý do: một nhãn rất chung (một từ thông dụng) sẽ làm ngập hộp thư; lead quyết định một lần cho cả nhóm.

### 5. Dữ liệu (V72, chỉ thêm)

| Bảng | Cột chính | Ghi chú |
|---|---|---|
| `workspace_alert` | `id`, `client_id`, `project_id`, `listing_id`, `subject_kind` (CATALOG / WATCHLIST), `mark_norm` hoặc `watchlist_entry_id`, `mark_label`, `level`, `urgency` (FIX_NOW / WATCH), `mark_status`, `mark_status_date`, `status`, `group_id`, `opened_at`, `resolved_at`, `resolved_by`, `resolution_note` | Một dòng cho mỗi cặp (nhãn hoặc mục watchlist, listing); `UNIQUE (client_id, listing_id, subject_kind, subject)`. `status`: **NEW / IN_PROGRESS / FIXED / FALSE_POSITIVE / ACCEPTED** (Mới / Đang xử lý / Đã sửa / Báo nhầm / Chấp nhận rủi ro) |
| `workspace_alert_group` | `id`, `client_id`, `project_id`, `subject_kind`, `subject`, `listing_count`, `opened_at` | Cảnh báo nhóm (mục 4) |
| `workspace_alert_delivery` | `id`, `client_id`, `alert_id` hoặc `group_id`, `recipient_id`, `channel` (EMAIL), `kind` (IMMEDIATE / DIGEST / REMINDER / OVERDUE / ESCALATED), `sent_at`, `sent_on` | Giao nhận **theo từng người nhận**; `UNIQUE (alert_or_group, recipient_id, kind)`. Thay vai trò của `alerted_at` |
| `workspace_alert_dismissal` | `id`, `client_id`, `project_id`, `alert_id`, `mark_norm`, `phrase_norm`, `reason`, `requested_by`, `requested_at`, `confirmed_by`, `confirmed_at`, `rejected_by`, `rejected_at` | Yêu cầu và xác nhận "Báo nhầm" theo bộ (nhãn, cụm từ, project) |

- Người bị trần ngày hoặc đã tắt mail **vẫn nhận khi trần mở lại hoặc khi bật lại**: bản tóm tắt lấy các cảnh báo còn mở mà người đó chưa
  có dòng `delivery`.
- `workspace_listing_audit.alerted_at` vẫn được ghi để tương thích (chế độ cũ, rollback) nhưng không còn là nguồn sự thật.
- Index theo `(client_id, project_id, status)` và `(client_id, recipient_id, sent_on)`.

### 6. Quy tắc trạng thái

- **Mở:** khi lượt rà đánh dấu rủi ro mới cho một (nhãn hoặc mục watchlist, listing) chưa có cảnh báo mở, theo luật ADR-035, thì tạo **NEW**,
  với mức theo mục 2.
- **Đang xử lý:** khi có người bấm "Đã xem", hoặc sửa listing mà phát hiện vẫn còn.
- **Đã sửa:** tự động, khi **lần kiểm lại** listing không còn phát hiện đó. Ghi `resolved_at` và người sửa (lấy từ lịch sử).
- **Báo nhầm cần LEAD hoặc OWNER xác nhận:**
  - Ai thấy cảnh báo cũng gửi được yêu cầu "Báo nhầm" (góp ý ADR-068 §5).
  - **Trong lúc chờ, cảnh báo vẫn hiện** (trong Console và bản tóm tắt) với nhãn "Chờ xác nhận báo nhầm", và vẫn tính quá hạn.
  - LEAD của project hoặc OWNER xác nhận: cảnh báo thành **FALSE_POSITIVE**, và bộ (nhãn, cụm từ, project) **không báo lại**.
  - Họ từ chối: yêu cầu đóng lại, cảnh báo giữ trạng thái cũ.
  - Seller không tự xác nhận được yêu cầu của chính mình.
- **Chấp nhận rủi ro:** LEAD hoặc OWNER đóng kèm lý do; thường đi cùng việc mở cổng xuất (ADR-063).
- **Báo lại** một cảnh báo, kể cả đã báo nhầm hay đã chấp nhận, khi **nhãn nâng trạng thái**:
  - đơn từ **đang chờ sang đã cấp**, theo ngày đổi trạng thái của catalog: mức thành "Cần sửa ngay";
  - hoặc mức phát hiện tăng (WARNING lên HIGH hoặc ERROR).
- **Ngày làm việc:** thứ Hai đến thứ Sáu, theo múi giờ console, **trừ danh sách ngày lễ** `listing-guard.workspace.alerts.holidays`
  (ngày ISO `yyyy-MM-dd`, mặc định rỗng).
- **Quá hạn:**
  - cảnh báo NEW hoặc IN_PROGRESS quá **2 ngày làm việc** thì nhắc LEAD một lần (`kind = REMINDER`);
  - quá **5 ngày làm việc** thì vào mục **"Quá hạn"** của bản tóm tắt CCO.

### 7. Hiệu năng

- `AlertService` đọc trong **số câu cố định**, không phụ thuộc số project hay số người:
  1. cảnh báo mở của client;
  2. **mọi** thành viên project của client, một câu;
  3. tài khoản của client;
  4. những người đã tắt mail;
  5. số email đã gửi hôm nay theo người nhận, một câu `GROUP BY`;
  6. đoạn trích, theo lô.
- Bỏ `ProjectAccess.runners` gọi mỗi project một câu và `sentOn` gọi mỗi người một câu.
- Test đếm câu SQL: không đổi khi số project tăng từ 2 lên 20.

### 8. Demo và kiểm thử

- **Demo seed:** thêm một **project hư cấu thứ hai** ("Beta Demo"), có lead và seller dùng địa chỉ `@example.test`, kèm tài khoản bán và vài
  listing riêng.
- **Lệnh admin** `demo catalog add-mark --mark=<nhãn hư cấu> --status=registered|pending [--status-date=yyyy-MM-dd]`:
  - nạp một "nhãn mới" hư cấu vào **catalog DEMO** (`/catalogs/demo`, không phải USPTO), kèm trạng thái đơn và ngày đổi trạng thái;
  - bật phiên bản catalog mới; lượt rà CATALOG tự chạy.
  - Chạy lại với `--status=registered` cho một nhãn đang chờ là kịch bản "nhãn được cấp".

**Sáu kịch bản test** (`ProjectAuditIntegrationTest` mở rộng, cùng một test mới cho bản tóm tắt, `Clock` cố định 08:00 theo múi giờ console):

1. **Cổng project:** nhãn mới chạm L1 của project A, L2 của B sạch.
   - Nhận: seller A (L1), LEAD A (L1), CCO (khối A).
   - Không nhận: seller B, LEAD B, REVIEWER A, ADMIN không thuộc project, người của client khác.
   - Không email nào chứa SKU của B.
2. **Theo từng người nhận:** seller A đã chạm trần ngày.
   - LEAD A vẫn nhận.
   - Hôm sau seller A nhận L1 trong bản tóm tắt.
   - Seller A bật lại mail sau khi đã tắt thì nhận các cảnh báo còn mở.
3. **Gửi ngay:** HIGH trên listing LIVE thì gửi ngay. HIGH trên listing đã xuất mà chưa bán, HIGH trên listing nháp, và WARNING trên
   listing đang bán đều vào bản tóm tắt 08:00.
4. **Cảnh báo nhóm:** một nhãn chạm 21 listing của A (K = 20).
   - LEAD A và CCO nhận một cảnh báo nhóm; seller A không nhận email riêng cho nhãn đó.
   - Với 20 listing thì không gộp.
5. **Vòng đời và trạng thái đơn:**
   - Sửa listing và kiểm lại sạch thì cảnh báo thành FIXED, có `resolved_at`.
   - Seller gửi "Báo nhầm": cảnh báo **vẫn hiện**, vẫn vào bản tóm tắt. LEAD xác nhận thì thành FALSE_POSITIVE và không báo lại cho (nhãn,
     cụm từ, project). LEAD từ chối thì cảnh báo giữ nguyên.
   - Nhãn đang chờ thì cảnh báo mức "Theo dõi". Khi nhãn được cấp, cảnh báo được báo lại với mức "Cần sửa ngay".
6. **Quá hạn và hiệu năng:**
   - Mở quá 2 ngày làm việc thì LEAD nhận nhắc một lần.
   - Một ngày lễ trong `holidays` không được tính.
   - Quá 5 ngày làm việc thì vào "Quá hạn" của CCO.
   - Số câu SQL của một lần gửi không đổi khi có 2 hay 20 project.

### 9. Tương thích và rollback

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

- Seller, lead và CCO nhận đúng phần của mình, mỗi sáng một lần; chỉ rủi ro HIGH trên listing đang bán mới gửi ngay. ADMIN không thuộc
  project hết nhận mail.
- Nhãn đã cấp và nhãn đang chờ được tách bạch: "Cần sửa ngay" và "Theo dõi". Nhãn đang chờ được báo lại đúng lúc được cấp.
- Đo được thời gian xử lý (từ `opened_at` tới `resolved_at`) theo project và theo người. Bảng điều hành (ADR-074) có thể hiện trung vị sau.
- Thêm 4 bảng và một job cron. Phải giữ hai chế độ cho tới khi bỏ `legacy`.

## Đã quyết (2026-12-02)

1. "Báo nhầm" cần LEAD hoặc OWNER xác nhận; trong lúc chờ, cảnh báo vẫn hiện (mục 6).
2. Catalog lưu trạng thái đơn nhãn và ngày đổi trạng thái. Nhãn đã cấp là "Cần sửa ngay"; nhãn đang chờ là "Theo dõi" và được báo lại khi
   được cấp (mục 2).
3. Ngày làm việc là thứ Hai đến thứ Sáu, cộng setting danh sách ngày lễ, mặc định rỗng (mục 6).
4. Rủi ro HIGH trên listing đang bán thì gửi ngay; phần còn lại vào bản tóm tắt 08:00 hằng ngày (mục 3).

## Chưa quyết

- **Nguồn trạng thái đơn của nhãn USPTO.**
  - `tsdr_status` chỉ có dữ liệu khi job `tsdr-status` (ADR-009) chạy. Job này mặc định tắt và chưa có API key TSDR.
  - Khi chưa biết trạng thái đơn, đề xuất coi là **"Cần sửa ngay"** (an toàn hơn), và ghi "chưa rõ trạng thái" trong email.
  - Cần người duy trì quyết.
