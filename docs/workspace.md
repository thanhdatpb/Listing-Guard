# Kho listing (Listing workspace)

Tài liệu này mô tả kho listing của ADR-059: nơi lưu listing để hệ thống rà và cảnh báo trên dữ liệu đã lưu, thay cho Google Sheet. PR nền này
làm **kho, template theo tài khoản và nhập dữ liệu**. **Rà nền, tô đỏ và email cảnh báo (W2, ADR-061) có ở [mục 9](#9-rà-nền-tô-đỏ-và-email-adr-061)** và tắt mặc định.
**Trình soạn, tạo mới, nhân bản, lịch sử, trạng thái "Sẵn sàng xuất" và xung đột khi nhập lại (W3, ADR-062) có ở [mục 11](#11-trình-soạn-tạo-mới-nhân-bản-adr-062).** **Xuất file theo template của tài khoản, xuất Amazon Custom, copy từng mục Etsy và cổng điều chỉnh (W4, ADR-063) có ở [mục 12](#12-xuất-theo-template-của-tài-khoản-adr-063).** **Project, brand và vai trò theo project (P-1, ADR-066) có ở [mục 15](#15-project-brand-và-vai-trò-adr-066)** và tắt mặc định.

> **Chưa xác minh với template Amazon thật.** Repo chưa có template Amazon của HappyC. Mọi fixture là tổng hợp, và danh sách tên cột dùng để
> *đoán* (`api/src/main/resources/workspace/standard-targets.yaml`) đều ghi `unverified`. Đoán chỉ điền sẵn, người dùng luôn xác nhận.
> Chưa rõ Amazon của HappyC nhận `.xlsm` hay `.txt`: kho đọc cả hai, và định dạng xuất mặc định của từng tài khoản (`XLSM`/`TXT`) chỉ được dùng ở W4.

## 1. Khái niệm

| Khái niệm | Ý nghĩa |
| --- | --- |
| **Tài khoản bán** | Một tài khoản Amazon hoặc một shop Etsy của client (không phải tài khoản đăng nhập Console). Có sàn, tên, brand tuỳ chọn, định dạng xuất mặc định, bật/tắt. |
| **Template** | Của một tài khoản, theo loại (`AMAZON_BULK` bulk file, `AMAZON_CUSTOM` cấu hình Amazon Custom, `ETSY_FIELDS` các mục chính của Etsy) và theo **version**. Một version là *đúng dòng tên field*: header khác (thêm, bớt, đổi thứ tự, đổi chữ) là version mới; version cũ vẫn dành cho listing đang dùng. |
| **Listing** | Một dòng dữ liệu của tài khoản, duy nhất theo `(tài khoản, SKU)` khi chưa xoá. Lưu mọi cột của template (cột chưa gán trường chuẩn được giữ nguyên: *passthrough*) và các trường chuẩn (`title`, `bullet_points`, `description`, `search_terms`/`tags`...) theo `docs/input-schema.md` để kiểm sau này. |
| **Vai trò** | `PARENT` / `CHILD` / `STANDALONE`, suy từ cột parent/child (nếu có) và cột SKU cha. |
| **Người phụ trách** | Tài khoản Console của client chịu trách nhiệm về listing. |
| **Trạng thái** | Nháp, Sẵn sàng xuất, Đã xuất, Đang bán. Listing mới nhập lấy trạng thái chọn ở bước 1 (mặc định Nháp); listing đã có giữ trạng thái cũ. |
| **Nguồn** | Nhập từ file (`IMPORT`), nhân bản (`CLONE`), tạo mới (`NEW`) ([mục 11](#11-trình-soạn-tạo-mới-nhân-bản-adr-062)). |
| **Customize** | Dòng của sheet Amazon Custom, nối với listing theo SKU khi đọc. Dòng chưa có listing vẫn được giữ và được báo. |
| **Lịch sử** | Giữ bản ghi thuộc N phiên bản gần nhất (mặc định 20, `listing-guard.workspace.history-keep`) hoặc mới hơn số ngày giữ lịch sử (mặc định 14, `listing-guard.workspace.history-keep-days`, env `LISTING_GUARD_WORKSPACE_HISTORY_KEEP_DAYS`). |

Kho là **nơi duy nhất** lưu text listing. API kiểm (`/api/v1/checks`...), Kiểm hàng loạt, chế độ sửa, rà định kỳ và báo cáo vẫn không lưu text listing và không đọc kho.

## 2. Bật tính năng

Tắt mặc định. Khi tắt: không có menu "Kho listing", mọi đường dẫn `/console/workspace/**` trả 404 và hành vi cũ giữ nguyên.

| Biến môi trường | Mặc định | Ý nghĩa |
| --- | --- | --- |
| `LISTING_GUARD_WORKSPACE_ENABLED` | `false` | Bật kho. Cần `LISTING_GUARD_CONSOLE_ENABLED=true`. |
| `LISTING_GUARD_WORKSPACE_MEMBER_EDIT_SCOPE` | `own` | `own`: thành viên chỉ sửa listing mình phụ trách; `all`: sửa mọi listing của client. ADMIN luôn toàn quyền. |
| `LISTING_GUARD_WORKSPACE_MAX_TEMPLATE_BYTES` | `10MB` | File template lớn nhất. |
| `LISTING_GUARD_WORKSPACE_IMPORT_MAX_BYTES` | `20MB` | File hoặc vùng dán lớn nhất của một lần nhập. |
| `LISTING_GUARD_WORKSPACE_IMPORT_MAX_ROWS` | `10000` | Số dòng dữ liệu tối đa. Vượt trần thì từ chối cả file, không cắt. |
| `LISTING_GUARD_WORKSPACE_HISTORY_KEEP` | `20` | Số phiên bản giữ cho mỗi listing. |
| `LISTING_GUARD_WORKSPACE_HISTORY_KEEP_DAYS` | `14` | Giữ các bản mới hơn số ngày này dù vượt quá số phiên bản. |
| `LISTING_GUARD_CONSOLE_MODE` | `classic` | `classic`: menu và trang chủ như mọi phiên bản trước. `workspace`: console bắt đầu từ kho (mục [14](#14-chế-độ-console-workspace-adr-064)); chỉ có hiệu lực khi kho bật. Đọc lúc khởi động. |
| `LISTING_GUARD_CONSOLE_SHEET_TOOLS` | `false` ở `workspace` | `true`: giữ các công cụ Sheet (Kiểm tra hàng loạt, Sửa listing, Rà định kỳ, Lịch sử) ở chế độ `workspace`. Không đọc ở `classic`. |
| `LISTING_GUARD_WORKSPACE_IMPORT_ROLES` | `ADMIN` ở `workspace`; `ADMIN,MEMBER` ở `classic` | Vai được nhập dữ liệu vào kho. ADMIN luôn được. |
| `LISTING_GUARD_MULTIPART_MAX_FILE_SIZE` / `LISTING_GUARD_MULTIPART_MAX_REQUEST_SIZE` | `10MB` / `60MB` (theo ảnh) | Trần upload của Spring. **Phải ≥ trần nhập/template**: mặc định 20 MB cần đặt `25MB`; ứng dụng không khởi động nếu thấp hơn và báo đúng tên biến. |

## 3. Quyền

- Thành viên (MEMBER) của client **xem toàn bộ kho** của client.
- MEMBER **chỉ sửa listing mình phụ trách** (với `own`). "Sửa" là nhập dữ liệu ghi đè listing đã có, **sửa trong trình soạn**, khôi phục một phiên bản và chuyển trạng thái; listing mới nhập, tạo mới hoặc nhân bản bởi MEMBER được giao cho chính họ. Dòng thuộc listing của người khác bị báo lỗi và không ghi. MEMBER **nhân bản được listing của người khác** (bản nhân bản là nháp của chính họ) và mở listing đó ở dạng chỉ đọc.
- Mở chặn "Sẵn sàng xuất" kèm lý do là việc của ADMIN ([mục 11.6](#116-trạng-thái-sẵn-sàng-xuất)).
- ADMIN toàn quyền: quản lý tài khoản bán, tải template và đổi ánh xạ cột, nhập cột người phụ trách, đổi người phụ trách, xoá (xoá mềm), tải file template gốc.
- MEMBER không tạo template và không đổi ánh xạ; khi header của file khác version hiện hành, việc nhập bị chặn với lời nhắc nhờ ADMIN tải template mới.
- Vai trò đọc từ cơ sở dữ liệu ở mỗi request. Listing của client khác luôn là 404, không phải 403.

## 4. Tải template (ADMIN)

1. **Kho listing → Tài khoản và template** → *Thêm tài khoản bán* (tên, sàn, brand, định dạng xuất). Tài khoản Etsy tự có template là danh sách mục chính cố định (`workspace/etsy-fields.yaml`, `unverified`), không cần tải file.
2. Với tài khoản Amazon: *Tải template* → chọn loại (`Amazon bulk file` hoặc `Amazon Custom`) và file `.xlsm`, `.xlsx`, `.tsv` hoặc `.csv`.
3. **Sheet và dòng**: hệ thống liệt kê các sheet và **đoán** sheet template cùng dòng tên field (dòng có nhiều ô viết liền như `item_sku`). Ô đoán có nhãn *Đoán*. Bạn xác nhận sheet, dòng tên field, dòng dữ liệu đầu tiên và cột SKU.
4. **Cột**: xác nhận từng cột là gì (SKU, SKU cha, cha/con, kiểu biến thể, tiêu đề, bullet point, mô tả, từ khóa, thuộc tính biến thể...). Cột để *Giữ nguyên* vẫn nằm trong listing.
5. *Lưu template*. Với file Excel, **nguyên file gốc** được lưu (kèm sha256, tên sheet, dòng tên field, dòng dữ liệu đầu tiên). Với mọi định dạng, các dòng phía trên dòng dữ liệu (dòng cài đặt, dòng nhãn, dòng tên field) và thứ tự cột được giữ **nguyên văn**.

File có cùng dòng tên field với version hiện hành không tạo version mới (chỉ cập nhật ánh xạ). Header khác tạo version mới. `.xlsm`: macro không bao giờ được chạy; file được giữ nguyên byte để W4 xuất lại có macro. Template tối đa 10 MB; file nhập kèm dữ liệu lớn hơn mức này không dùng làm template được: hãy tải file template không kèm dòng dữ liệu.

## 5. Nhập lần đầu từ Excel hoặc Google Sheet

Từ Google Sheet: **File → Download → Microsoft Excel (.xlsx)** (hoặc `.tsv`), rồi tải file lên. Cũng có thể sao chép vùng ô và dán vào ô *Hoặc dán vùng ô* (kèm dòng tên field).

1. **Chọn và tải lên**: tài khoản, loại sheet, người phụ trách mặc định (MEMBER: luôn là chính họ), trạng thái của listing mới, file hoặc vùng dán.
2. **Sheet và dòng**: xác nhận sheet, dòng tên field, dòng dữ liệu đầu tiên và **cột SKU** (đoán theo tên kiểu `item_sku`, `sku`, `seller sku`; có nhãn *Đoán*).
3. **Cột**: ánh xạ cột → trường chuẩn. Ánh xạ được nhớ theo template (như Kiểm hàng loạt nhớ ánh xạ), lần sau chỉ cần xem lại. Cột có chữ *Đoán* chỉ là gợi ý. Với Etsy, nhiều cột `TAG1…TAG13` cùng gán cho `Tags` thì thành danh sách; cột không đặt được vào mục cố định nào được giữ làm passthrough.
4. **Xem trước**: số dòng **mới / cập nhật / không đổi / lỗi**, từng lỗi kèm số dòng, và việc sẽ làm với template. Chỉ khi bấm *Ghi vào kho* mới ghi.


<picture>
  <source media="(prefers-color-scheme: dark)" srcset="images/console/workspace-import-sheet-dark.png">
  <img src="images/console/workspace-import-sheet-light.png" alt="Xác nhận sheet Template, dòng tên field, dòng dữ liệu đầu và cột SKU của một file Excel tổng hợp, kèm các dòng đầu của sheet.">
</picture>

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="images/console/workspace-mapping-dark.png">
  <img src="images/console/workspace-mapping-light.png" alt="Xác nhận từng cột của file: tên field, trường chuẩn được chọn, nguồn của lựa chọn, và nút sang bước xem trước.">
</picture>

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="images/console/workspace-preview-dark.png">
  <img src="images/console/workspace-preview-light.png" alt="Xem trước nhập lại một file vào tài khoản thứ hai: số dòng mới, cập nhật, không đổi và lỗi, cùng bảng giải thích dòng không có SKU.">
</picture>

Chưa có template Amazon cho tài khoản: lần nhập đầu (ADMIN) tạo template từ chính file đó.

Chạy lại cùng file **không nhân đôi** và không đổi phiên bản listing. Lỗi theo dòng (dòng lỗi không bị ghi và không bị đoán): thiếu SKU, SKU quá dài, **SKU trùng trong file** (mọi dòng có SKU đó), SKU cha trùng chính nó, **parent không tồn tại** (không có trong file cũng không có trong tài khoản), dòng "con" không có SKU cha, người phụ trách không phải tài khoản của nhóm, listing của người khác (MEMBER, `own`). Việc ghi chạy trong một giao dịch, tuần tự theo tài khoản bán; listing bị người khác sửa giữa lúc xem trước và ghi được giữ nguyên và báo là xung đột.

Giới hạn mặc định: 10.000 dòng, 20 MB, 1.500 cột. File có mật khẩu hoặc mã hóa, file `.xls` cũ, file hỏng, file quá lớn và zip bomb bị từ chối với lý do. Công thức được đọc theo giá trị đã lưu trong ô, không tính lại.

File Etsy không có cột nào được ghép vào một trường bắt buộc: bước xem trước nêu tên các trường và số listing sẽ bị "Cần sửa ngay" vì thiếu (listing tạo mới, cập nhật hoặc ghi đè), trước khi ghi gì; không chặn. Project có hồ sơ rule hạ hoặc tắt rule đó thì không có cảnh báo ([ADR-137](adr/ADR-137-clearer-import-and-quality-screens.md)).

## 6. Trang của Console

- **Danh sách listing**: lọc theo tài khoản, sàn, trạng thái, người phụ trách; tìm theo SKU hoặc tiêu đề; listing con nằm dưới listing cha; phân trang 50 dòng. Cột *Kiểm tra* là **Chưa kiểm** khi rà nền tắt; khi bật là **Sạch / Cảnh báo / Lỗi / Rủi ro mới / Chưa rà đủ** (chữ và biểu tượng) kèm bộ lọc theo trạng thái rà ([mục 9](#9-rà-nền-tô-đỏ-và-email-adr-061)).

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="images/console/workspace-list-dark.png">
  <img src="images/console/workspace-list-light.png" alt="Danh sách listing của các tài khoản bán với bộ lọc, listing cha và con, người phụ trách, trạng thái Nháp hoặc Sẵn sàng xuất và cột Kiểm tra gồm Sạch, Cảnh báo, Lỗi, Rủi ro mới và Chưa rà đủ.">
</picture>

- **Danh sách dựng từ thư viện component (ADR-065)**: bộ lọc là form GET vẫn chạy khi không có script; có script thì htmx chỉ đổi khối kết quả và đẩy địa chỉ (nút Back và liên kết giữ bộ lọc). Hộp ở đầu cột chọn cả trang (nửa chọn khi chỉ chọn vài dòng), thanh thao tác đếm số dòng đã chọn, phím `/` đưa con trỏ vào ô tìm. Tìm theo SKU hoặc tiêu đề dùng chỉ mục trigram (V62): từ khoá từ ba chữ trở lên đọc chỉ mục, ngắn hơn thì quét bảng như trước. Bảng listing 100.000 dòng đo ở [deploy-readiness](deploy-readiness.md#console-hiệu-năng-adr-065).
- **Rà nền** (chỉ khi bật): tiến độ x/y theo tài khoản bán, lịch sử lượt rà, nút Rà lại tài khoản (ADMIN), công tắc email của riêng bạn.
- **Chi tiết**: các trường theo thứ tự template (cột passthrough có nhãn), listing con, dòng Amazon Custom, lịch sử, và nút **Sửa**, **Nhân bản**, **Lịch sử**. ADMIN đổi người phụ trách hoặc xoá. Cột đầu của danh sách là ô chọn: **Nhân bản đã chọn** và **Chuyển Sẵn sàng xuất**; nút **Tạo listing mới** ở đầu trang.
- **Tài khoản và template**: danh sách tài khoản, các version template (ADMIN tải được file gốc), form thêm/sửa tài khoản.
- **Nhập dữ liệu**: bốn bước ở mục 5.

## 7. Sao lưu, xuất, xoá dữ liệu

- **Sao lưu**: kho nằm trong PostgreSQL nên bản sao lưu PostgreSQL hiện có (xem `docs/deploy-readiness.md`) **đã gồm kho, kể cả file template gốc** (`bytea`) và file nhập đang chờ giữa các bước. Không có kho lưu riêng.
- **Xuất** (job `admin`, một lần):

  ```bash
  docker compose run --rm admin workspace export --client=<id|tên-client> [--out=<thư-mục>] [--include-deleted]
  ```

  Ghi vào thư mục mới: mỗi version template một file `<tài-khoản>__<loại>__v<N>.tsv` (các dòng phía trên dữ liệu nguyên văn, dòng tên field thêm cột `_json`, mỗi listing một dòng kèm JSON đầy đủ), file template gốc trong `templates/`, và `manifest.json`. Giá trị được ghi như đã lưu; mở file như dữ liệu, không bấm đúp mở bằng Excel.
- **Xoá** (xác nhận hai bước, không hoàn tác):

  ```bash
  docker compose run --rm admin workspace purge --client=<id|tên-client>                    # chỉ đếm, in mã xác nhận
  docker compose run --rm admin workspace purge --client=<id|tên-client> --confirm=<mã>     # xoá
  ```

  Xoá mọi hàng `workspace_*` của client trong một giao dịch (listing, lịch sử, Amazon Custom, template kèm file, file chờ, tài khoản bán) và không đụng bảng nào khác. Mã phụ thuộc số lượng hiện tại: dữ liệu đổi giữa hai lần chạy thì mã không còn khớp và lệnh từ chối. Hai lệnh dùng được cả khi cờ đã tắt.
- Xoá một listing trên Console là xoá mềm: listing biến khỏi danh sách, lịch sử còn, SKU được dùng lại được. Chỉ `purge` xoá hẳn.

## 8. Chưa làm, chưa đo

- Chưa chạy bằng Docker/Testcontainers và trình duyệt thật cho W3 (xem [mục 11.8](#118-chưa-làm-chưa-đo)).
- Chưa đối chiếu với file Excel/template Amazon thật (số sheet, tên sheet, số dòng cài đặt, tên cột `item_sku`...). Cần file thật của HappyC để chuyển các đoán sang `verified`.
- Chưa đo bộ nhớ và thời gian khi nhập 10.000 dòng thật. Để đo: bật `LISTING_GUARD_WORKSPACE_ENABLED=true` và hai biến multipart `25MB`/`60MB` trong `.env`, chạy `docker compose up --build`, nhập một file 10.000 dòng bằng trang Nhập dữ liệu và ghi `docker stats` của container `api` cùng thời gian từ lúc bấm *Ghi vào kho* đến khi trang trả lời.
- Test giao diện bằng Playwright dùng Testcontainers và dữ liệu tổng hợp. Xem [cách chụp lại ảnh](#10-chụp-lại-ảnh).
- Dung lượng ước tính: xem `docs/deploy-readiness.md`, mục kho listing.

## 9. Rà nền, tô đỏ và email (ADR-061)

Tắt mặc định, và chỉ có nghĩa khi kho và Console đã bật. **Khi tắt: không có hàng đợi, không có worker, không có trang "Rà nền", cột Kiểm tra vẫn là "Chưa kiểm", `/console/workspace/audit/**` trả 404, và không bảng nào của rà nền được đọc hay ghi** (test chứng minh). `/api/v1`, SDK, MCP, ruleset và `analysisVersion` không đổi.

### 9.1 Bật

| Biến môi trường | Mặc định | Ý nghĩa |
| --- | --- | --- |
| `LISTING_GUARD_WORKSPACE_AUDIT_ENABLED` | `false` | Bật rà nền. Cần `LISTING_GUARD_WORKSPACE_ENABLED=true` và Console. |
| `LISTING_GUARD_WORKSPACE_AUDIT_CONCURRENCY` | `2` | Số lượt rà chạy cùng lúc (1 đến 8), mỗi lượt một luồng. |
| `LISTING_GUARD_WORKSPACE_AUDIT_SCHEDULE_CRON` | rỗng | Lịch rà định kỳ mọi tài khoản, biểu thức cron của Spring theo UTC, ví dụ `0 0 3 * * *`. Rỗng: không có lịch. |
| `LISTING_GUARD_WORKSPACE_AUDIT_POLL_INTERVAL` / `_LEASE` / `_DRIFT_INTERVAL` | `5s` / `2m` / `30s` | Worker hỏi hàng đợi bao lâu một lần; lượt rà không gia hạn quá lâu này thì bị nhận lại; bao lâu so ngữ cảnh một lần. |
| `LISTING_GUARD_WORKSPACE_AUDIT_KEEP_RUNS` | `30` | Số lượt đã xong giữ cho mỗi tài khoản bán. |
| `LISTING_GUARD_WORKSPACE_AUDIT_MAX_FINDINGS` | `100` | Số phát hiện tối đa giữ cho một listing. |
| `LISTING_GUARD_WORKSPACE_ALERTS_EMAIL_ENABLED` | `false` | Bật email cảnh báo. Cần rà nền bật. |
| `LISTING_GUARD_WORKSPACE_ALERTS_EMAIL_DAILY_CAP` | `3` | Số email tối đa một người nhận mỗi ngày (UTC). |
| `LISTING_GUARD_WORKSPACE_ALERTS_EMAIL_EXCERPT_CHARS` / `_MAX_ROWS` | `40` / `40` | Số ký tự trích mỗi bên chỗ khớp; số dòng tối đa của bảng trong một email. |

Mẫu cho máy chủ pilot nằm ở `deploy/env.pilot.example`. Chạy **một instance**, không cần message broker.

### 9.2 Hàng đợi và các lý do kích hoạt

Hàng đợi là bảng PostgreSQL `workspace_audit_run` (V58): một hàng là một lượt rà của một tài khoản bán, nhận bằng `SELECT ... FOR UPDATE SKIP LOCKED` và giữ bằng lease. Lượt đang chạy mà worker chết (tắt máy chủ, khởi động lại) được nhận lại khi lease hết hạn và chạy tiếp an toàn: listing đã rà xong mà không đổi thì bị bỏ qua, nên không rà đôi và không email trùng phần đã báo. Một tài khoản chỉ có một lượt chạy tại một thời điểm; các lượt đang chờ của cùng tài khoản được gộp.

| Lý do | Khi nào |
| --- | --- |
| Sau khi nhập | Chỉ các listing mới hoặc đổi của lần nhập. |
| Sau khi lưu | Rà ngay, đồng bộ, một listing (trình soạn W3 sẽ gọi; ở W2 là `WorkspaceAudit.auditNow` và sự kiện `ListingSaved`). |
| Catalog mới | Catalog được phục vụ đổi (activate, rollback, hoặc khởi động lại với catalog khác). |
| Watchlist đổi | Revision hoặc nội dung các mục đang bật của watchlist client đổi. |
| Quy tắc đổi | Version ruleset listing hoặc trademark đổi. |
| Theo lịch | `..._AUDIT_SCHEDULE_CRON`. |
| Quản trị viên bấm | Nút **Rà lại tài khoản** (chỉ ADMIN) trên trang Rà nền. |

Ba lý do giữa (catalog, watchlist, quy tắc) được **phát hiện bằng cách so ngữ cảnh**, không bắt sự kiện: cứ mỗi `DRIFT_INTERVAL` (và một lần ngay khi khởi động) worker so ngữ cảnh phân tích hiện tại của client với ngữ cảnh của lượt rà gần nhất của từng tài khoản. Lý do: catalog được activate bởi job ngoài tiến trình API và API chỉ biết khi đọc lại nhật ký; so sánh bắt được cả thay đổi xảy ra lúc API tắt. Hệ quả: sau khi đổi watchlist, lượt rà bắt đầu trong tối đa một chu kỳ (mặc định 30 giây).

### 9.3 Rà cái gì, bỏ qua cái gì

Mỗi listing đi qua đúng `CheckService.checkDetailed` (phạm vi **nội dung**, chỉ các trường mà template có, ADR-052) và `TrademarkCheckService.check` như Kiểm hàng loạt; cache, hạn mức, pack theo gói là của hai dịch vụ đó. Đổi catalog nghĩa là mỗi listing tốn một phân tích trademark mới. Listing có **hash đầu vào và phiên bản phân tích không đổi** thì bị bỏ qua. Hết hạn mức giữa chừng thì lượt rà dừng với ghi chú `quota`, các listing chưa rà giữ kết quả cũ.

Listing mà phần trademark không chạy được (không có catalog và không có watchlist, gói không gồm pack, ...) **không bao giờ hiện "Sạch"**: nó là **Chưa rà đủ**.

### 9.4 Trạng thái và "Rủi ro mới"

| Trạng thái | Nghĩa |
| --- | --- |
| Sạch | Không có lỗi, cảnh báo hay rủi ro, và mọi phần đã chạy. |
| Cảnh báo | Có WARNING của quy tắc hoặc MEDIUM của trademark. |
| Lỗi | Có ERROR của quy tắc hoặc HIGH của trademark. |
| Rủi ro mới | Có rủi ro mới chưa ai đánh dấu đã xem; ưu tiên hơn Lỗi và Cảnh báo. |
| Chưa rà đủ | Một phần phân tích chưa chạy. |
| Chưa kiểm | Chưa có lượt rà nào. |

Mỗi trạng thái có **chữ và biểu tượng**, màu chỉ là phụ. Một rủi ro là **mới** theo cách của ADR-035: nhãn catalog hoặc mục watchlist gây ra nó không có trong những gì lần rà trước *của chính listing đó* dùng. Nên **listing rà lần đầu không có rủi ro mới** ("chưa so sánh", không phải "không có"), nhập 5.000 listing không tạo 5.000 cảnh báo. Rủi ro mới được giữ cho đến khi người có quyền sửa bấm **Đánh dấu đã xem rủi ro mới** hoặc nội dung listing đổi, để lượt rà tiếp theo không xóa nó trước khi ai đó thấy.

### 9.5 Tô đỏ trong nội dung

Trang chi tiết có khối **Nội dung đã rà**: mỗi trường (tiêu đề, bullet, tag, mô tả, search terms, brand) được in đúng như đã lưu, kể cả khoảng trắng thừa; đoạn khớp được bọc trong `<mark>` có **biểu tượng, gạch chân (liền cho Lỗi/rủi ro cao, lượn sóng cho Cảnh báo/trung bình) và tooltip** (nhãn, nguồn, mức, serial, liên kết TSDR khi ruleset có mẫu) mô tả bằng `aria-describedby`; tooltip hiện khi rê chuột và khi focus. Vị trí là offset trong **text gốc của kho** (UTF-16): kết quả trademark nằm trên text chuẩn hoá (NFC, bỏ khoảng trắng hai đầu) và được ánh xạ về text gốc theo cụm ký tự; nếu không chứng minh được vị trí thì để trống và chỉ đánh dấu ở **mức trường**. Ba luật khớp chữ (`banned_words`, `prohibited_content`, `title_promotional_terms`) báo vị trí; luật độ dài, số lượng, ký tự lặp, thiếu trường chưa có vị trí.


<picture>
  <source media="(prefers-color-scheme: dark)" srcset="images/console/workspace-detail-dark.png">
  <img src="images/console/workspace-detail-light.png" alt="Chi tiết listing có chữ tô đỏ, tooltip đang mở bằng focus và bảng phát hiện.">
</picture>

### 9.6 Email

> Đây là chế độ `legacy` (mặc định) của `LISTING_GUARD_WORKSPACE_ALERTS_MODE`. Chế độ `project` thay cách gửi này: xem [mục 26](#26-cảnh-báo-trademark-theo-project-adr-077).

Sau mỗi lượt có rủi ro mới, mỗi người nhận **tối đa một email** một lượt: người phụ trách listing nhận listing của mình; **mọi ADMIN** của client nhận tất cả (kể cả listing chưa có người phụ trách) kèm số listing theo tài khoản bán. Bảng `SKU | Tài khoản | Trường | Nhãn | Mức`, một **đoạn ngắn** quanh chỗ khớp, link mở Console. Không bao giờ gửi cả listing, tiêu đề đầy đủ hay mô tả. Mỗi người **tự tắt** trên trang Rà nền. Vượt trần ngày thì không gửi và phần chưa báo vào email lần sau. Gửi bằng SMTP của đăng nhập magic link (`SPRING_MAIL_HOST`, `LISTING_GUARD_CONSOLE_MAIL_FROM`); ứng dụng không khởi động nếu bật email mà thiếu hai biến này (trừ profile `dev`). **Profile `dev` (demo-local) ghi email ra log** như link đăng nhập, và chỉ nên dùng với dữ liệu tổng hợp. Ngôn ngữ email là `LISTING_GUARD_CONSOLE_DEFAULT_LOCALE` (`en` mặc định).


<picture>
  <source media="(prefers-color-scheme: dark)" srcset="images/console/workspace-audit-dark.png">
  <img src="images/console/workspace-audit-light.png" alt="Trang rà nền với tiến độ theo tài khoản, lịch sử lượt rà và công tắc email cá nhân.">
</picture>

### 9.7 Xoá, xuất, đo

- `workspace purge` xoá cả các bảng của rà nền (đều `workspace_*`) và `workspace export` thêm trạng thái và phát hiện vào JSON của từng listing đã rà.
- **Đo trên dữ liệu tổng hợp, không cần Docker** (catalog in-memory, 5.000 listing): xem `docs/deploy-readiness.md`, mục "Rà nền kho listing". Lệnh:

  ```bash
  ./mvnw -B -pl api test -Dtest=WorkspaceAuditMeasureTest -Dworkspace.audit.measure=true \
      -Dworkspace.audit.measure.listings=5000 -Dworkspace.audit.measure.marks=500000
  # kết quả: api/target/workspace-audit-measure.md
  ```

- **Chưa đo**: thời gian và RAM của một lượt rà thật trên PostgreSQL thật và catalog USPTO thật (lệnh ở `docs/deploy-readiness.md`).
- Chưa xác minh: câu chữ VI và EN chưa được người bản ngữ xem lại; chưa kiểm email qua SMTP thật.

## 10. Chụp lại ảnh

Ảnh trong README và tài liệu này được chụp từ **bộ dữ liệu tổng hợp** của kho, qua đúng các dịch vụ nhập, sửa, nhân bản, đổi trạng thái và rà nền, không sửa tay dữ liệu.

### 10.1 Bộ dữ liệu tổng hợp

- **Dữ liệu** nằm ở `api/src/main/resources/demo/workspace/`: `people.csv` (bốn người phụ trách, email `@example.test`, một ADMIN) và `listings.csv` (23 listing POD: cốc, túi tote, poster, vỏ gối; có cha/con). Đặt trong tài nguyên của `api` để **cả test lẫn lệnh seed demo (W6) đọc cùng một văn bản**.
- **Dựng và nạp**: `api/src/test/java/.../workspace/WorkspaceDemoDataset.java`. Hai tài khoản Amazon (template `.xlsm` tổng hợp có dòng cài đặt, dòng nhãn, data validation và cột `occasion`; template `.xlsx` thứ hai với cột khác và cột `fabric_note`) và một shop Etsy. Nạp bằng `ListingImportService`, `ListingEditor`, `ListingCloner` và `ListingStatusService`, rồi chạy rà nền thật. W6 chuyển phần dựng này sang `main` khi cần.
- **Thứ tự nạp** để mỗi trạng thái có lý do thật: nhập đầu với catalog DEMO được phục vụ; watchlist thêm một từ nên hai listing mang từ đó thành **Rủi ro mới**; nhân bản (một bản giữ tiêu đề gốc, một bản sang tài khoản có template khác, một bản được sửa nên có hai phiên bản) và sửa trong kho; chuyển các nháp sạch sang **Sẵn sàng xuất**; cuối cùng nhập ba listing khi catalog **không** được phục vụ nên chúng là **Chưa rà đủ**.
- Kết quả: 28 listing (23 nhập, 5 nhân bản): 16 Sạch, 4 Cảnh báo, 3 Lỗi, 2 Rủi ro mới, 3 Chưa rà đủ; 6 Sẵn sàng xuất, 22 Nháp. `WorkspaceDemoDatasetIntegrationTest` kiểm trạng thái cuối trong DB (mọi lượt rà `DONE`, mỗi listing có bản rà, đủ năm trạng thái).
- Tên là bịa; watchlist và catalog dùng các từ hư cấu của catalog DEMO; không có brand hay tên đội thật trong text listing. **Chưa xác minh với file Amazon thật**: cấu trúc file chỉ giống một flat file.

### 10.2 Chạy

Cần Java 21, Python và Chromium. Test tự khởi động server Spring Boot cổng ngẫu nhiên; trình duyệt chỉ truy cập server cục bộ. Cơ sở dữ liệu: Testcontainers (cần Docker), hoặc PostgreSQL cục bộ theo [docs/testing.md](testing.md) (`eval "$(scripts/test-db-local.sh)"`). Email dùng profile `dev` để ghi log.

Windows (PowerShell):

```powershell
py -m pip install playwright
py -m playwright install chromium
$env:LG_WORKSPACE_PYTHON = "py"
$env:LG_RUN_WORKSPACE_BROWSER = "1"
$env:LG_WORKSPACE_SCREENSHOTS = "docs/images/console"
./mvnw.cmd -B -pl api -am "-Dtest=WorkspaceBrowserIntegrationTest" "-Dsurefire.failIfNoSpecifiedTests=false" test
```

Linux (bash), có Docker:

```bash
python3 -m pip install playwright pillow
python3 -m playwright install chromium
LG_RUN_WORKSPACE_BROWSER=1 LG_WORKSPACE_SCREENSHOTS=docs/images/console \
  ./mvnw -B -pl api -am -Dtest=WorkspaceBrowserIntegrationTest -Dsurefire.failIfNoSpecifiedTests=false test
```

Linux không có Docker (phiên cloud): thêm `eval "$(scripts/test-db-local.sh)"` trước lệnh trên; nếu không tải được Chromium của Playwright thì đặt `LG_CHROMIUM_PATH` (ví dụ `/opt/pw-browsers/chromium-*/chrome-linux64/chrome`, hoặc kết quả của `which chromium google-chrome`). Chỉ chạy **`WorkspaceBrowserIntegrationTest`** khi chụp vào `docs/images/console`: `WorkspaceEditorBrowserIntegrationTest` (ADR-062) có script riêng và vài tên ảnh trùng (`workspace-clone`, `workspace-status`, `workspace-history`), nên bỏ `LG_WORKSPACE_SCREENSHOTS` khi chạy cả hai.

Bỏ `LG_WORKSPACE_SCREENSHOTS` để chỉ kiểm luồng trên trình duyệt. Khi `LG_RUN_WORKSPACE_BROWSER` không bằng `1`, JUnit bỏ qua cả test. Mọi trang đều tiếng Anh, ở chế độ sáng và tối, khung 1280 px; cửa sổ cao bằng trang (tối thiểu 820 px, trang dài lấy tối đa 1.800 px, bảng không bị cắt ở 32 rem). Nếu máy có Pillow, script tối ưu PNG không mất dữ liệu. Script không ghi gì vào kho: nhập lại, nhân bản và đổi trạng thái đều dừng ở bước xem trước hoặc trước nút cuối.

### 10.3 Mười hai ảnh

| Ảnh (có `-light` và `-dark`) | Trang | Nằm ở |
| --- | --- | --- |
| `workspace-list` | Danh sách, đủ năm trạng thái rà, Nháp và Sẵn sàng xuất | README, mục 6 |
| `workspace-detail` | Chi tiết, chữ tô đỏ, tooltip mở bằng focus, bảng phát hiện | README, mục 9.5 |
| `workspace-audit` | Rà nền: tiến độ, lịch sử lượt rà, công tắc email | README, mục 9.6 |
| `workspace-import-sheet`, `workspace-mapping`, `workspace-preview` | Ba bước đầu của một lần nhập lại vào tài khoản thứ hai | mục 5 |
| `workspace-editor` | Trình soạn: bộ đếm theo ruleset và chữ tô đỏ (ẩn bớt nhóm cột, xem mục 11.1) | README, mục 11.1 |
| `workspace-clone` | Xem trước nhân bản sang tài khoản khác: SKU mới, cột chưa có đối ứng | mục 11.3 |
| `workspace-compare` | Bản nhân bản: cột Chưa sửa và cảnh báo trùng tiêu đề | README, mục 11.4 |
| `workspace-history` | Hai phiên bản và khác biệt từng cột | mục 11.5 |
| `workspace-listing` | Trang listing hợp nhất: form, cổng, bảng phát hiện của chữ chưa lưu (ADR-068, chụp bằng `ListingPageBrowserIntegrationTest`) | README, mục 17 |
| `workspace-listing-before-detail`, `workspace-listing-before-edit` | Trang chi tiết và trang soạn cũ của cùng listing, cờ tắt (`ListingPageBeforeBrowserIntegrationTest`) | mục 17 |
| `workspace-status` | Chuyển Sẵn sàng xuất: dòng bị chặn, ô lý do của ADMIN | README, mục 11.6 |
| `workspace-conflict` | Xem trước nhập lại có dòng "Đã sửa trong kho" | mục 11.7 |

Sau khi chụp, mở từng ảnh: đúng trang, đúng sáng/tối, bảng không trống, chữ không chồng nhau, không có dữ liệu thật. Bảng danh sách rộng hơn khung nên cột cuối ("Cập nhật") bị cắt: đó là thanh cuộn ngang của bảng thật. Cột "What was found" của bảng phát hiện trademark vẫn bằng tiếng Việt vì câu đó do bộ quét sinh ra, không qua bộ thông điệp của Console.

## 11. Trình soạn, tạo mới, nhân bản (ADR-062)

Nằm sau cùng cờ `LISTING_GUARD_WORKSPACE_ENABLED`: **tắt thì mọi đường dẫn mới là 404, không bảng nào bị đọc và các trang cũ giữ nguyên**. Không đổi `/api/v1`, SDK, MCP, ruleset hay `analysisVersion`.

| Biến môi trường | Mặc định | Ý nghĩa |
| --- | --- | --- |
| `LISTING_GUARD_WORKSPACE_BLOCK_ON_ERROR` | `true` | Listing còn Lỗi, trademark HIGH hoặc chưa rà đủ không chuyển được sang "Sẵn sàng xuất" cho đến khi ADMIN mở chặn. Chỉ có nghĩa khi rà nền bật; `false` tắt hẳn cổng. |

### 11.1 Sửa (`/console/workspace/listings/{id}/edit`)

- Bạn sửa **theo cột của template**. Cột đã gán trường chuẩn được nhóm theo trường (bullet 1–5 cạnh nhau); mỗi ô hiện **tên cột gốc** (đúng chữ trong file) và nhóm hiện nhãn trường chuẩn. Cột chưa gán trường nằm trong phần thu gọn. SKU và người phụ trách hiện nhưng không sửa ở đây.
- Bộ đếm ký tự lấy giới hạn từ **ruleset đang chạy của sàn** (giống trang Kiểm tra); chỉ là gợi ý nhìn, luật mới là nơi quyết định.
- **Lưu** ghi một phiên bản mới (khoá lạc quan theo `version`, khoá theo tài khoản như nhập, lịch sử `Sửa`), dựng lại trường chuẩn, tiêu đề và `content_hash` **bằng đúng hàm của phần nhập** từ các cột đã lưu, rồi rà nền chạy ngay trên nội dung vừa lưu (nếu bật). **Lưu mà không sửa gì không ghi gì**: không phiên bản mới, không lịch sử, không rà lại.
- Trang hiện kết quả rà mới nhất (tô đỏ của [mục 9.5](#95-tô-đỏ-trong-nội-dung)) và **Gợi ý sửa**: các câu gợi ý của quy tắc đi kèm phát hiện (ADR-014). Hệ thống **không tự sửa** và không gọi AI cho nội dung kho.
- Người khác lưu trước bạn: trang báo (409) và hiện từng cột có khác biệt (lúc bạn mở / bạn đã nhập / đang lưu); chép phần cần giữ rồi bấm **Tải lại**.
- MEMBER mở listing của người khác: chỉ đọc, có nút **Nhân bản về cho tôi**.
- Sửa nội dung listing đang "Sẵn sàng xuất" đưa nó về "Nháp".

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="images/console/workspace-editor-dark.png">
  <img src="images/console/workspace-editor-light.png" alt="Trình soạn một listing cốc: bộ đếm tiêu đề báo 96 trên 75 ký tự và vượt giới hạn, bullet và search terms với bộ đếm riêng; bên dưới form là nội dung đã rà, từ đầu của tiêu đề được tô đỏ là rủi ro cao.">
</picture>

Ảnh trên ẩn các nhóm cột không có bộ đếm và phần cột chưa gán trường (trang thật dài khoảng 4.000 px) để bộ đếm và chữ tô đỏ nằm chung một khung 1.800 px; markup của trang không đổi.

### 11.2 Tạo mới (`/console/workspace/new`)

Chọn tài khoản bán rồi điền form dựng từ **template mới nhất** của tài khoản (Etsy: các mục chính cố định). SKU bắt buộc và không trùng trong tài khoản. Bạn là người phụ trách, trạng thái Nháp. Tài khoản Amazon chưa có template thì ADMIN tải template trước.

### 11.3 Nhân bản

Từ danh sách (chọn nhiều), trang sửa hoặc trang chi tiết: **một listing**, **cả nhóm** (parent kèm mọi child; `parent_sku` của child đổi theo SKU parent mới) hoặc **nhiều listing đã chọn**. Bản nhân bản là nháp của bạn, ghi `cloned_from`, tối đa 500 listing mỗi lần và cùng một tài khoản nguồn.

1. **Đích**: cùng tài khoản, hoặc tài khoản khác **cùng sàn**.
2. **Cột** (khi sang tài khoản khác): cột thứ n gán trường X bên nguồn → cột thứ n gán trường X bên đích; cột chưa gán trường ghép theo cùng tên header. Cột nguồn **có giá trị mà không có cột tương ứng** được liệt kê để bạn **bỏ qua** hoặc **chép vào một cột trống của đích** trước khi tạo.
3. **SKU mới**: gõ tay từng cái hoặc theo mẫu (thay chuỗi, tiền tố, hậu tố, đánh số từ n, đệm số 0). Trang xem trước liệt kê từng SKU và báo SKU **trống, quá dài, trùng trong tài khoản đích, trùng trong lô**; còn lỗi thì không ghi.
4. **Customize** (Amazon): tuỳ chọn nhân bản dòng Amazon Custom của SKU gốc sang SKU mới.
5. Cả lô ghi trong **một giao dịch**; rà nền nhận các listing mới như sau một lần nhập.

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="images/console/workspace-clone-dark.png">
  <img src="images/console/workspace-clone-light.png" alt="Trang nhân bản một nhóm cha–con sang tài khoản khác cùng sàn: đích, mẫu SKU thay TOTE bằng BAG, hai cột nguồn chưa có cột tương ứng ở đích, và bảng SKU mới của bốn listing.">
</picture>

### 11.4 So với bản gốc

Listing nhân bản mà bản gốc còn tồn tại: cột còn **giống hệt bản gốc** được đánh dấu **Chưa sửa** (hay gặp: quên sửa tiêu đề, sót thông tin bản cũ). Tiêu đề giống hệt bản gốc hoặc listing khác cùng tài khoản hiện **cảnh báo trùng**: đây là kiểm tra nội bộ của kho, **không phải chính sách của sàn**. Tính khi hiển thị, không đổi kết quả rà. Rule bắt thông tin sót (size, số lượng, người nhận, loại sản phẩm) là việc của W5, xem [mục 13](#13-rule-bắt-thông-tin-sót-của-bản-nhân-bản-adr-039).

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="images/console/workspace-compare-dark.png">
  <img src="images/console/workspace-compare-light.png" alt="Trình soạn một bản nhân bản có thông báo về listing gốc, cảnh báo tiêu đề giống hệt bản gốc và nhãn Chưa sửa ở mỗi cột còn giống bản gốc.">
</picture>

### 11.5 Lịch sử (`…/history`)

Danh sách phiên bản còn giữ (`LISTING_GUARD_WORKSPACE_HISTORY_KEEP`), **khác biệt từng cột** giữa hai phiên bản bất kỳ, và **Khôi phục**: ghi các cột của phiên bản đó thành một phiên bản **mới**, không ghi đè bản nào. SKU và người phụ trách không được khôi phục; cột template hiện tại không còn thì bỏ và được báo.

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="images/console/workspace-history-dark.png">
  <img src="images/console/workspace-history-light.png" alt="Lịch sử một bản nhân bản: hai phiên bản (Nhân bản, Sửa), khác biệt từng cột giữa chúng và nút Khôi phục.">
</picture>

### 11.6 Trạng thái "Sẵn sàng xuất"

Chọn listing ở danh sách (hoặc nút ở trang sửa) → **Chuyển Sẵn sàng xuất**: trang liệt kê từng listing và vì sao bị chặn, rồi mới chuyển. Chỉ listing Nháp bạn được sửa mới chuyển. Cổng này là **một**: xuất file ([mục 12](#12-xuất-theo-template-của-tài-khoản-adr-063)) và nút "Đã đăng" của Etsy hỏi đúng nó. Từ ADR-063 cổng chặn **theo nguyên nhân**:

| Chặn vì | Nghĩa |
| --- | --- |
| Còn Lỗi / rủi ro HIGH | Kết quả rà của đúng nội dung hiện tại có ERROR của quy tắc hoặc HIGH của trademark. Luôn chặn. |
| Chưa kiểm | Chưa có kết quả rà, kết quả là của nội dung cũ, hoặc **rà nền đang tắt** (khi đó mọi listing là "Chưa kiểm"). Luôn chặn. |
| Phần trademark chưa chạy (tạm thời) | Catalog đang nạp hoặc bị từ chối, check không trả lời, một rule lỗi, chỉ có watchlist mà chưa có catalog (từ ADR-064 §3 trường hợp này **không** chặn nữa, xem [14.5](#145-cổng-với-client-chỉ-có-watchlist)), hoặc kết quả cũ chưa ghi nguyên nhân (được rà lại một lần). Chặn. |
| Client chưa cấu hình trademark | Không có catalog READY và không có mục watchlist lúc rà, hoặc gói không có pack trademark. **Không chặn**; trang trạng thái, màn hình xác nhận xuất và nhật ký xuất ghi **"chưa kiểm trademark"**. |

`LISTING_GUARD_WORKSPACE_BLOCK_ON_ERROR=false` tắt hẳn cổng (kể cả khi rà nền tắt). Cảnh báo (WARNING/MEDIUM) không chặn. **ADMIN mở chặn** bằng cách tick và nhập **lý do bắt buộc**; hệ thống lưu người mở, thời điểm, `content_hash` và trạng thái rà lúc mở. **Lý do hết hiệu lực ngay khi nội dung listing đổi** (listing về Nháp và bị chặn lại), và có hiệu lực lại nếu khôi phục đúng nội dung đó.

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="images/console/workspace-status-dark.png">
  <img src="images/console/workspace-status-light.png" alt="Trang chuyển Sẵn sàng xuất với bốn nháp: một không bị chặn, hai còn Lỗi (một kèm rủi ro HIGH), một chưa rà đủ; có ô mở chặn và ô lý do của ADMIN.">
</picture>

### 11.7 Xung đột khi nhập lại

Dòng của file mà listing **đã được sửa, tạo mới, nhân bản hoặc khôi phục trong kho sau lần nhập gần nhất của nó** sẽ hiện ở bước xem trước là **Đã sửa trong kho**, không tính vào "cập nhật", và **mặc định bị bỏ qua**. Tick **Ghi đè** từng dòng hoặc **Ghi đè cả nhóm** (parent kèm child) nếu file mới hơn. Dòng không xung đột như cũ.

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="images/console/workspace-conflict-dark.png">
  <img src="images/console/workspace-conflict-light.png" alt="Xem trước khi nhập lại file của tài khoản thứ nhất: hai dòng "Đã sửa trong kho" với ô Ghi đè, bị bỏ qua mặc định, và chín dòng không đổi.">
</picture>

### 11.8 Chưa làm, chưa đo

- **Chưa xác minh với template Amazon thật**: phép ghép cột khi nhân bản sang tài khoản khác chỉ được thử trên file tổng hợp.
- Kịch bản `scripts/test-console-workspace-editor.py` (Playwright) đã chạy trên Chromium thật (`WorkspaceEditorBrowserIntegrationTest`) cùng bộ ảnh ở [mục 10](#10-chụp-lại-ảnh); các trang chỉ được thử trên dữ liệu tổng hợp, bằng tiếng Anh.
- Các test đã chạy trên PostgreSQL 16 cục bộ **có pgvector** ([docs/testing.md](testing.md)); một số test vẫn chỉ chạy được với Docker, danh sách ở đó. CI GitHub Actions chạy bằng Testcontainers.
- Chưa đo thời gian nhân bản 500 listing và bộ nhớ.

## 12. Xuất theo template của tài khoản (ADR-063)

> **Chưa xác minh với file Amazon thật.** Mọi thử nghiệm dùng file tổng hợp. Bạn kiểm trên máy của mình bằng [bài kiểm round-trip](#124-bài-kiểm-round-trip-và---clone-to-với-file-thật).

### 12.1 Cách xuất

**Kho listing → Xuất file** (hoặc chọn listing ở danh sách → *Xuất các listing đã chọn*), chọn **một** tài khoản Amazon. Mặc định lọc **Sẵn sàng xuất**; tối đa `LISTING_GUARD_WORKSPACE_EXPORT_MAX_LISTINGS` (2000) listing mỗi lần. Màn hình xác nhận (chưa ghi gì) nói: số listing xuất, **số bị chặn kèm lý do**, **số chưa kiểm trademark**, số đi qua nhờ lý do mở của ADMIN, child không có parent trong lô, listing của version khác, cảnh báo giá trị hợp lệ và số ô `.txt` sẽ bị thay. Nút cuối cùng tính lại dưới khoá tài khoản; nếu số listing đã đổi so với lúc xác nhận thì dừng và hiện lại.

Chỉ listing **Sẵn sàng xuất** mà bạn **được sửa** và cổng cho đi mới được xuất; còn lại được liệt kê kèm lý do.

| Dạng | Làm gì |
| --- | --- |
| **Bản sao workbook** (`.xlsm`/`.xlsx`) | Mở bản sao file template gốc của đúng version listing đang dùng, xoá các dòng từ dòng dữ liệu đầu, ghi dữ liệu theo thứ tự cột. Giữ nguyên dòng phía trên, sheet khác, data validation, tên đã đặt, định dạng ô và part `vbaProject` (đúng từng byte). Template tạo từ TSV/CSV không có file gốc nên không chọn được dạng này (giao diện nói lý do và dùng `.txt`). |
| **`.txt` tab-delimited** | Các dòng header của template nguyên văn rồi dòng dữ liệu, CR LF. Bảng mã chọn được: UTF-8 (mặc định, `LISTING_GUARD_WORKSPACE_EXPORT_TEXT_ENCODING`), UTF-8 có BOM, UTF-16LE, ISO-8859-1, Windows-1252; ký tự không ghi được thì từ chối cả file. **Tab hoặc xuống dòng trong ô được thay bằng một dấu cách** và số ô bị thay được báo. |
| **Text để dán vào Sheet** | TSV của các dòng dữ liệu (tuỳ chọn kèm header) hiện trong ô chỉ đọc kèm nút **Sao chép**. Ô có tab/xuống dòng/dấu nháy được bọc `"…"` nên không bị thay. Dán: bấm vào ô đầu của Sheet rồi dán. |

Số: ô thuộc cột bạn gán **giá** hoặc **số nguyên** mà giá trị là số thật được ghi **ô kiểu số** (và dạng chuẩn `19.5`, `5`, không `.0`, không số mũ trong `.txt`); mọi ô khác là chữ (mã như `007` giữ nguyên; chữ `=…` không bao giờ thành công thức). Listing thuộc nhiều version template: mỗi version một file (gói `.zip`), hoặc chọn một version; text để dán chỉ nhận một version. **Parent đứng trước child.** Cột passthrough giữ nguyên.

Sau khi xuất, listing sang **Đã xuất** kèm thời điểm và một mục lịch sử `EXPORT`; **Đánh dấu đang bán** (Đang bán) hiện ở trang listing; **Đưa về Nháp** dùng được cho listing Sẵn sàng, Đã xuất và Đang bán (để xuất lại nếu tải file hỏng). File không được lưu. **Nhật ký xuất** chỉ lưu số đếm (tài khoản, version template, dạng, số listing, số bị chặn, số chưa kiểm trademark, người xuất, thời điểm), hiện ở trang xuất, và được `workspace export` (tệp `export-log.tsv`) và `workspace purge` xử lý.

**Kiểm giá trị hợp lệ (tuỳ chọn):** đọc data validation dạng danh sách của sheet template (danh sách trực tiếp, hoặc vùng ở sheet khác, kể cả qua tên đã đặt) và cảnh báo giá trị listing không nằm trong danh sách (phân biệt hoa thường). Chỉ là **cảnh báo nội bộ, chưa xác minh với Amazon**, không chặn xuất. Công thức (`INDIRECT`, `OFFSET`), tên không phải vùng, danh sách quá 5.000 giá trị và luật nằm ở phần mở rộng của sheet được đếm là "chưa đọc được", không đoán; template không có luật nào đọc được thì bỏ qua và ghi rõ.

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="images/console/workspace-export-dark.png">
  <img src="images/console/workspace-export-light.png" alt="Màn hình xác nhận xuất: số listing xuất và không xuất, bảng listing bị giữ lại kèm lý do (chưa Sẵn sàng xuất, có Lỗi, rủi ro HIGH), các lựa chọn dạng xuất.">
</picture>

### 12.2 Amazon Custom

Chọn **Loại sheet: Amazon Custom**: xuất dòng customize của các SKU đã chọn theo template `AMAZON_CUSTOM` của tài khoản, cùng ba dạng trên và cùng cổng (SKU của listing Sẵn sàng xuất). **Không đổi trạng thái listing**, nên xuất Custom **trước**, rồi mới xuất bulk.

### 12.3 Etsy

Etsy đăng tay. Trang listing và trang soạn của listing Etsy có panel **Copy từng mục** theo đúng thứ tự `etsy-fields.yaml`, mỗi mục một nút **Copy** (tags nối bằng dấu phẩy), kèm số tag và số ký tự theo ruleset đang chạy. Khi đã đăng, bấm **Đã đăng**: listing Sẵn sàng xuất chuyển sang **Đang bán** qua cùng cổng như xuất, kèm thời điểm, mục lịch sử `EXPORT` và một dòng nhật ký (`ETSY_POSTED`).

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="images/console/workspace-etsy-copy-dark.png">
  <img src="images/console/workspace-etsy-copy-light.png" alt="Panel Copy từng mục của một listing Etsy: từng mục theo thứ tự form Etsy, số ký tự và số tag, cảnh báo vượt giới hạn tiêu đề, nút Copy.">
</picture>

### 12.4 Bài kiểm round-trip và `--clone-to` với file thật

Lệnh admin này **không ghi gì vào DB và không gọi mạng**; chạy trên máy của bạn với template thật (jar của `api`, profile `admin`):

```bash
java -jar api/target/listing-guard-api.jar --spring.profiles.active=admin workspace roundtrip \
  --file=<template> [--sheet=<tên sheet>] [--field-row=<n>] [--clone-to=<template 2>]
```

Lệnh đọc file, đoán cột như lúc nhập, xuất lại `.xlsm`/`.xlsx` và `.txt` vào một thư mục tạm (in đường dẫn), đọc lại và in **khác biệt từng ô** (kể cả "cùng số, ghi khác chữ", ví dụ `19.50` và `19.5`) và **các part của gói bị đổi** (sheet, shared strings, styles đổi theo thiết kế; macro phải "kept byte for byte"; data validation và sheet phụ phải còn). Với `--clone-to`, in **bảng ghép cột** giữa hai template theo đúng phép ghép của lúc nhân bản: cột ghép được, cột của template đầu **không có chỗ**, cột của template sau **còn trống**. Việc cần bạn làm: chạy lệnh với file `.xlsm`/`.txt` thật của từng tài khoản, tải thử file `roundtrip.*` lên Amazon (tài khoản thử), và ghi kết quả vào ADR-063 (mục chưa xác minh).

File `.csv` (bảng listing Etsy: một dòng tên cột ở trên cùng) được đoán cột theo Etsy, ghi lại thành `roundtrip.csv` (UTF-8, ô có dấu phẩy, ngoặc kép hay xuống dòng được đặt trong ngoặc kép) và so từng ô. Số đo trên 5 mẫu hư cấu của repo (3 `.xlsm`, 2 `.csv`): [ocr-and-embedding-measurement.md](ocr-and-embedding-measurement.md#round-trip-template-hư-cấu).

### 12.5 Chưa làm, chưa đo

- Chưa xác minh với template Amazon thật: kiểu ô số, ô có xuống dòng, dòng header của `.txt`, vị trí data validation (`dataValidation` hay `extLst`).
- Xuất Excel dựng workbook trong bộ nhớ (khác phần đọc dùng SAX); chưa đo bộ nhớ với 2000 listing × template thật.
- Hai ảnh trên chụp bằng cùng kịch bản của [mục 10](#10-chụp-lại-ảnh) (`export_screen`, `etsy_copy_screen`), trên dữ liệu tổng hợp, tiếng Anh.

## 13. Rule bắt thông tin sót của bản nhân bản (ADR-039)

Seller nhân bản listing cũ rồi sửa; lỗi hay gặp là **sót thông tin của bản cũ** (size 11oz ở tiêu đề, 15oz ở mô tả) và lỗi sao chép dán. Có hai phần, cả hai là **quy tắc chất lượng nội bộ, không phải chính sách của sàn**
(nguồn `unverified`, mức mặc định **WARNING**, không bao giờ chặn "Sẵn sàng xuất").

### 13.1 Trong cùng một listing: version ruleset mới

Mười rule (`mojibake`, `placeholder_leftover`, `whitespace`, `unbalanced_brackets`, `repeated_word`, `all_caps_ratio`, `size_unit_conflict`, `quantity_conflict`, `recipient_conflict`, `product_noun_conflict`)
nằm trong `etsy-2026-12b` và `amazon-2026-12d` ([bảng và những gì cố ý bỏ qua](rulesets.md#content-hygiene-and-clone-leftover-rules-adr-039)). Chúng là version **opt-in**: đặt
`LISTING_GUARD_ETSY_RULESET=classpath:rulesets/etsy-2026-12b.yaml` và `LISTING_GUARD_AMAZON_RULESET=classpath:rulesets/amazon-2026-12d.yaml` (như `deploy/env.pilot.example`). Rà nền, trình soạn và
`/api/v1/checks` đều dùng ruleset đang chạy, nên khi bật, rà nền báo các rule này và **tô đỏ** đúng chỗ (rule khớp chữ có vị trí). Đổi version ruleset làm rà nền rà lại mọi listing một lần (ADR-061).

Bốn rule `*_conflict` so **tiêu đề với từng chỗ khác** (mô tả, gạch đầu dòng, tag) và đặt finding ở chỗ khác, ghi cả hai giá trị và hai trường; chỉ một chỗ có thông tin thì bỏ qua.
Chỉ `whitespace` có gợi ý sửa (tiêu đề và tag: bản đã bỏ khoảng trắng thừa); Listing Guard không bao giờ tự áp dụng.

### 13.2 So với bản gốc: `clone_leftover_from_source`

Chỉ chạy trong rà nền của kho, cho listing có `cloned_from` mà bản gốc còn tồn tại (chưa xoá mềm). Không nằm trong rule-engine, nên `/api/v1/checks`, SDK và MCP không đổi.

- **Khi nào có finding.** Bản nhân bản đổi một **cột thuộc tính biến thể** (cột được gán trường chuẩn `attribute`, như Size) sang kích cỡ, số lượng hoặc người nhận khác bản gốc, hoặc đổi **loại sản phẩm / danh mục** sang một nhóm sản phẩm khác;
  trong khi một chữ của bản nhân bản (tiêu đề, bullet, tag, mô tả, search terms...) **còn ghi giá trị của bản gốc và không ghi giá trị mới**. Ví dụ: cột Size của bản nhân bản là `15oz` (bản gốc `11oz`) nhưng tiêu đề còn `11oz`.
  Giá trị không đọc được là một sự kiện (màu, `M`) thì bỏ qua; câu liệt kê lựa chọn ("available in 11oz or 15oz") cũng bỏ qua.
- **Bằng chứng** (trong chữ của finding): tên cột, giá trị mới, giá trị bản gốc, trường còn sót, và "chữ này còn giống hệt bản gốc" khi cột nguồn của trường đó chưa sửa. **Vị trí** là chỗ giá trị cũ trong chữ đã lưu, nên Console tô đỏ đúng chỗ.
- **Khác template**: các cột được ghép bằng đúng phép ghép của [mục 11.3](#113-nhân-bản) và [11.4](#114-so-với-bản-gốc) (`ListingComparison.aligned`), không có phép ghép thứ hai.
- **Etsy** chỉ có cột loại sản phẩm (`category`): template Etsy cố định không có cột thuộc tính biến thể. Size, số lượng, người nhận chỉ so được ở Amazon.
- **Bật/tắt.** `LISTING_GUARD_WORKSPACE_AUDIT_CLONE_LEFTOVER=true` (`listing-guard.workspace.audit.clone-leftover`), mặc định `false`, cần rà nền bật. **Tắt**: hành vi, kết quả đã lưu và khoá phân tích giữ nguyên từng byte, không listing nào bị rà lại.
  **Bật**: mỗi bản nhân bản được rà lại **đúng một lần** (khoá phân tích của nó gồm pack `clone-leftover-2026-12` và nội dung của bản gốc); listing không phải bản nhân bản không bị rà lại. Sau đó bản nhân bản được rà lại khi nội dung của nó, pack hoặc bản gốc đổi;
  sửa bản gốc chỉ rà lại chính bản gốc ngay, còn bản nhân bản theo sau ở lượt rà kế tiếp (theo lịch, nút "Rà lại tài khoản" hoặc khi ngữ cảnh đổi).
- **Pack** `clone-leftover-2026-12` (`api/src/main/resources/workspace/clone-leftover-2026-12.yaml`): danh sách đơn vị, biểu thức số lượng, trục người nhận, bảng danh từ và danh sách trường được quét. Bất biến như ruleset: đổi là file mới với version mới.
  Kết quả ghi `pack = clone-leftover`, `rule_id = clone_leftover_from_source`, mức WARNING.
- **Chưa xác minh với file template Amazon thật** (mọi fixture là tổng hợp; cột thuộc tính được tìm bằng đoán tên cột trong `standard-targets.yaml`). Chưa đo tỉ lệ báo nhầm trên listing thật.

## 14. Chế độ console `workspace` (ADR-064)

Seller làm listing ngay trong kho thì không cần các màn hình xoay quanh Google Sheet. Chế độ này **ẩn** chúng; mã nguồn và API không đổi, và `classic` (mặc định) giữ mọi thứ từng byte.

### 14.1 Bật

```bash
LISTING_GUARD_CONSOLE_MODE=workspace
LISTING_GUARD_WORKSPACE_ENABLED=true      # bắt buộc: không có kho thì console giữ classic và log một cảnh báo lúc khởi động
LISTING_GUARD_CONSOLE_SHEET_TOOLS=false   # mặc định ở workspace; true để giữ lại bốn công cụ Sheet
LISTING_GUARD_WORKSPACE_IMPORT_ROLES=ADMIN  # mặc định ở workspace; ADMIN,MEMBER để cho thành viên nhập
```

Khởi động lại sau khi đổi. `deploy/env.pilot.example` đã đặt `LISTING_GUARD_CONSOLE_MODE=workspace`; ai không dùng kho bỏ dòng đó (hoặc đặt `classic`).

### 14.2 Menu (ảnh chụp: `docs/images/console/console-menu-*`)

| Nhóm | Mục |
| --- | --- |
| (đầu) | Trang chủ |
| Kho listing | Listing (kèm "Rủi ro mới: n" của bạn khi rà nền bật) · Tạo mới · Xuất file |
| Công cụ | Kiểm keyword (nếu bật) · Kiểm nhanh (trang kiểm một listing) |
| Theo dõi | Rà nền (nếu bật); chỗ cho Thông báo (UX-4) |
| Quản lý | Tài khoản & template · Nhập dữ liệu · Watchlist · Thống kê · Báo cáo · Sẵn sàng · Khoá API |
| Thử nghiệm | như hiện tại |

Nhóm **Quản lý** theo quy tắc cũ: ADMIN khi pilot bật (khi pilot tắt các trang này mở cho mọi người). MEMBER chỉ thấy **Nhập dữ liệu** khi `IMPORT_ROLES` có `MEMBER`.

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="images/console/console-menu-workspace-admin-dark.png">
  <img src="images/console/console-menu-workspace-admin-light.png" alt="Trang chủ quản lý ở chế độ workspace: menu bắt đầu bằng Kho listing với số Rủi ro mới, rồi Công cụ, Theo dõi và Quản lý; không có Kiểm tra hàng loạt, Sửa listing, Lịch sử hay Rà định kỳ.">
</picture>

Cùng trang ở chế độ `classic` (để so sánh):

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="images/console/console-menu-classic-admin-dark.png">
  <img src="images/console/console-menu-classic-admin-light.png" alt="Trang chủ quản lý ở chế độ classic: nhóm Kiểm tra có Kiểm tra listing, Kiểm tra hàng loạt và Sửa listing; Kho listing ở giữa; Theo dõi có Lịch sử và Rà định kỳ.">
</picture>

### 14.3 Công cụ Sheet bị ẩn

Kiểm tra hàng loạt (`/console/bulk`), Sửa listing / so sánh dán trước-sau (`/console/check/edit`), Rà định kỳ bằng tải file (`/console/reaudit`) và Lịch sử kiểm của console (`/console/history`) **không có trong menu và các đường dẫn đó trả 404**
(cả `GET` và `POST`, cả khi chưa đăng nhập). `LISTING_GUARD_CONSOLE_SHEET_TOOLS=true` đưa chúng về. **Bookmark** cũ tới Lịch sử sẽ 404: đó là chủ ý.

Không đổi: `/api/v1/*` (kể cả `batch-check`), SDK, MCP, job, Kiểm nhanh (`/console/check`), Kiểm keyword. Trang chủ thành viên có lối tắt Kho listing và Tạo mới thay cho hai nút Sheet; danh sách "Cần sửa" và "Gần đây" của trang chủ in
chữ không có liên kết (UX-4 sẽ thay bằng hàng đợi việc).

### 14.4 Nhập dữ liệu

Mặc định chỉ ADMIN nhập (mọi bước của `/console/workspace/import/**` trả 403 cho MEMBER). Đặt `LISTING_GUARD_WORKSPACE_IMPORT_ROLES=ADMIN,MEMBER` để cho thành viên nhập vào template đã có (như ở `classic`); tạo template vẫn chỉ của ADMIN.

### 14.5 Cổng với client chỉ có watchlist

Client có watchlist mà chưa có catalog trademark `READY` **không còn bị chặn** vì "chưa rà đủ". Listing được ghi **"Chưa kiểm catalog"** ở trang trạng thái, màn hình xuất, trang dán và nhật ký xuất. Nếu watchlist trúng mức HIGH thì listing vẫn bị chặn như mọi HIGH.
Áp dụng cả ở `classic` khi kho bật (ADR-064 §3).

### 14.6 "Cần xuất lại"

Sửa listing **Đã xuất** hoặc **Đang bán** không đổi trạng thái. Từ nay hệ thống nhớ băm nội dung lúc xuất (V61 `exported_hash`) và listing có nội dung khác lần xuất gần nhất hiện chip **Cần xuất lại** (cảnh báo, chữ và icon) ở trang listing và cột trạng thái
của danh sách; sửa lại đúng nội dung đã xuất thì dấu mất. Để xuất lại: **Đưa về Nháp** → rà → **Sẵn sàng xuất** → Xuất (vẫn qua cổng). Listing xuất trước V61 chỉ hiện dấu với các lần sửa **sau** V61.

### 14.7 Thoát ô bắt đầu bằng `= + - @` khi dán vào Sheet

Ở màn hình xuất dạng **Copy để dán vào Sheet** của console `workspace`, hộp **Thoát ô bắt đầu bằng = + - @** bật sẵn: ô chữ bắt đầu bằng một trong bốn ký tự có thêm dấu nháy đơn ở đầu để Sheet giữ là chữ, không hiểu là công thức (ô số không đổi).
File `.xlsm`/`.xlsx`/`.txt` không đổi. `classic` không có hộp này và giữ text như cũ.

### 14.8 Chưa làm, chưa đo

- Chưa thử với seller thật; thứ tự menu theo yêu cầu của HappyC. Trang Thông báo và hàng đợi việc là UX-4.
- Ảnh menu chụp từ dữ liệu tổng hợp ở chế độ pilot, tiếng Anh (`ConsoleMenu*BrowserIntegrationTest`); menu tiếng Việt do `ConsoleWorkspaceModeTest` kiểm.

## 15. Project, brand và vai trò (ADR-066)

Tắt mặc định. **Khi tắt: không có bộ chọn project, không có trang Project/Thành viên/Brand (404), không có ô brand, các bảng V63 không được đọc hay ghi, và console hiển thị như cũ từng byte** (test chứng minh).
Quyết định thiết kế, mô hình dữ liệu và **ma trận quyền đầy đủ** nằm ở [ADR-066](adr/ADR-066-projects-brands-and-project-roles.md).

### 15.1 Bật

| Biến môi trường | Mặc định | Ý nghĩa |
| --- | --- | --- |
| `LISTING_GUARD_WORKSPACE_PROJECTS_ENABLED` | `false` | Bật project, brand và vai trò theo project. Cần `LISTING_GUARD_WORKSPACE_ENABLED=true` và Console. Đọc lúc khởi động. |
| `LISTING_GUARD_WORKSPACE_IMPORT_ROLES` | (xem [mục 2](#2-bật-tính-năng)) | Vai trò cấp client được nhập file. Đặt `ADMIN,MEMBER` để SELLER và LEAD nhập được; `OWNER` luôn được khi cờ bật. Việc được ghi vào tài khoản nào còn do project quyết định. |

**Lần bật đầu tiên**, mỗi client có tài khoản bán được chuyển vào project **"Mặc định"**: mọi tài khoản vào đó, mỗi chữ brand cũ khác nhau thành một brand (cột chữ cũ vẫn giữ), mọi MEMBER thành SELLER của project (nên ai xem
được gì trước đây vẫn xem được). ADMIN không được thêm làm thành viên và không ai tự thành OWNER (gán bằng `account role <email> OWNER`). Các tài khoản Amazon chưa có brand hiện ở đầu trang **Tài khoản và template**
và ở trang **Brand** để lead gán. Chạy lại không đổi gì.

### 15.2 Vai trò

| Cấp | Vai trò | Làm được gì |
| --- | --- | --- |
| Client | **OWNER** (CCO) | Mọi project, việc của LEAD ở mọi project, tạo/sửa/tắt project. |
| Client | **ADMIN** (quản trị hệ thống) | Cấu hình, catalog, khoá API, tạo project, người dùng, thấy mọi project để cấu hình. **Không** mặc nhiên sửa, nhập, xuất hay duyệt listing: cần là thành viên (hoặc OWNER). |
| Client | MEMBER | Chỉ thấy project được giao. |
| Project | **SELLER** | Viết listing; sửa và xuất listing mình phụ trách (xuất theo `export.permission`). |
| Project | **REVIEWER** | Đọc mọi listing của project, góp ý (luồng ở PR sau); **không sửa nội dung**. |
| Project | **LEAD** | Điều hành project: thành viên, brand, tài khoản bán, template, người phụ trách, xuất mọi listing, mở chặn "Sẵn sàng xuất". |

Mọi quyết định đi qua một dịch vụ (`ProjectAccess`); quyền đọc từ DB ở mỗi request. **Project không được phép là 404**, không phải 403: một seller mở listing, trang sửa, lịch sử, xuất hay watchlist của project khác
đều nhận 404, và danh sách, tìm kiếm, xuất, rà nền, thẻ rủi ro mới và email cảnh báo không bao giờ chứa listing của project đó. Project đang tắt chỉ đọc cho mọi người.

**Cài đặt project** (trang một project): `export.permission` (mặc định `OWNER_AFTER_APPROVAL`: người phụ trách xuất listing của mình sau khi được duyệt, LEAD/OWNER xuất mọi listing; `LEAD_ONLY`; `ANY_SELLER`) và
`review.self-approve` (mặc định tắt; để dành cho luồng duyệt).

### 15.3 Các trang

- **Bộ chọn project** ở đầu danh sách, Rà nền, Nhập, Tài khoản, Watchlist, Thành viên, Brand. Project đang chọn nằm trong địa chỉ (`?project=<id>` hoặc `all`) và được nhớ theo người dùng. OWNER và ADMIN có "Tất cả
  project"; người có một project chỉ thấy tên.

  ![Danh sách với bộ chọn project, OWNER chọn tất cả project](images/projects/workspace-after-light.png)

  Trước khi có project (cùng dữ liệu, cờ tắt):

  ![Danh sách khi cờ tắt](images/projects/workspace-before-light.png)

- **Project** `/console/projects` (OWNER, ADMIN): danh sách, tạo, và trang một project (hồ sơ, tắt, cài đặt).

  ![Trang Project](images/projects/project-list-light.png)

- **Thành viên** `/console/project-members` (LEAD project mình; OWNER và ADMIN mọi project): thêm người **đã có tài khoản console của client** với một vai trò, đổi vai trò, gỡ, và **chuyển toàn bộ listing của một
  người sang người khác** (xem trước số lượng, rồi mới chuyển; mỗi lần chuyển ghi vào lịch sử của project và vào lịch sử từng listing, mục "Người phụ trách"). Người nhận phải là SELLER hoặc LEAD của project.

  ![Thành viên của một project](images/projects/project-members-light.png)

- **Brand** `/console/project-brands` (LEAD, OWNER, ADMIN): tên và **mã ngắn** (duy nhất trong project, không phân biệt hoa thường; dùng trong mẫu SKU ở PR sau), các tài khoản bán đang gắn, và danh sách tài khoản Amazon
  chưa có brand để gán.

  ![Brand của một project](images/projects/project-brands-light.png)

- **Tài khoản và template**: ô project và brand. Tài khoản Amazon **bắt buộc đúng một brand** của project; shop Etsy có thể không có; một brand gắn được nhiều tài khoản; DB không cho gắn brand của project khác.

  ![Tài khoản và template với project và brand](images/projects/workspace-accounts-after-light.png)

- **Watchlist**: chọn phạm vi "cả client" hoặc một project. Một lần quét listing của project dùng **phần hợp** của watchlist client và watchlist project (mục trùng thì lấy của client). Đổi watchlist một project chỉ rà lại
  tài khoản của project đó. ADMIN và OWNER đổi watchlist client; LEAD, OWNER và ADMIN đổi watchlist project; người khác chỉ đọc.
- **Nhập**: chọn project rồi tài khoản (chỉ các tài khoản mình được ghi). Cột brand trong file (ví dụ `brand_name`) khác brand của tài khoản thì **mỗi dòng đó có cảnh báo ở bước xem trước**; dòng vẫn được ghi.
- **Menu** chỉ hiện việc mình làm được: seller không thấy mục project nào; lead thấy Thành viên, Brand, Tài khoản; OWNER thấy cả Project. Ở `/app`, OWNER và ADMIN có mục **Quản trị** gom mọi trang này
  ([ADR-126](adr/ADR-126-administration-menu.md)): **Mọi người** là bảng mọi tài khoản của client kèm project, vai trò và số listing phụ trách, lọc được "Chưa có project" và "Đang khóa", và thêm người vào
  project ngay tại đó.

### 15.4 Người dùng mới và danh sách email của Cloudflare Access

Trang Thành viên **không tạo người dùng**. Tài khoản console tạo bằng `account import` ([ADR-053](adr/ADR-053-pilot-onboarding-kit.md)), và email phải nằm trong **chính sách Allow của Cloudflare Access** của ứng dụng pilot
cùng `LISTING_GUARD_CONSOLE_ACCESS_ALLOWED_EMAILS` (hoặc `..._ALLOWED_DOMAINS`). Thứ tự khi thêm một người: (1) thêm email vào chính sách Allow của Cloudflare Access (Zero Trust → Access → Applications → Policies);
(2) chạy `account import` với `role=MEMBER` (lệnh in danh sách email để dán vào `LISTING_GUARD_CONSOLE_ACCESS_ALLOWED_EMAILS` nếu dùng danh sách riêng); (3) mở **Thành viên** (OWNER và ADMIN: **Quản trị → Mọi người → Chưa có project**) và thêm người đó vào project với vai trò.
Gỡ một người: gỡ khỏi project (mất quyền xem project ngay), rồi gỡ khỏi chính sách Allow nếu họ nghỉ hẳn; trước đó dùng **Chuyển listing** để giao lại listing họ phụ trách.

### 15.5 Lệnh admin: thiết lập lần đầu từ CSV

```bash
docker compose --env-file .env.pilot -p listing-guard-pilot --profile prod --profile admin run --rm \
  -v "$PWD/projects.csv:/data/projects.csv:ro" admin project import /data/projects.csv --client=<tên-client> --dry-run
# đọc kết quả; khi không còn "Problem", bỏ --dry-run để ghi
docker compose ... admin project list --client=<tên-client>
```

Cột (dòng đầu là tiêu đề, thứ tự tuỳ ý): `project` (bắt buộc), `project_code`, `brand`, `brand_code`, `email`, `role` (`SELLER`, `REVIEWER`, `LEAD`). Một dòng có thể chỉ có project, hoặc project và brand, hoặc project và một
người (email + vai trò). Project hoặc brand đã có (cùng tên, không phân biệt hoa thường) được giữ nguyên; người đã ở trong project nhận vai trò trong file. Người trong file phải có sẵn tài khoản console của client. Tất cả hoặc không
gì cả, chạy lại cùng file không đổi gì. Mẫu: [`docs/samples/projects-template.csv`](samples/projects-template.csv). Lệnh chỉ có khi cờ bật.

### 15.6 Sao lưu, xuất, xoá

Các bảng V63 đều `workspace_*` và mang `client_id`: `workspace purge` xoá thêm chúng (tài khoản trước brand, brand trước project) và `workspace export` ghi thêm `projects.json` (project, cài đặt, brand, người theo email và vai
trò, tài khoản và brand, watchlist project, lịch sử chuyển; không có text listing) chỉ khi client có project. Hai lệnh dùng được cả khi cờ đã tắt.

### 15.7 Chưa làm, chưa đo

- Chưa chạy bằng Docker/Testcontainers (chạy trên PostgreSQL cục bộ); CI chạy các test cần Docker.
- Luồng duyệt và góp ý (REVIEWER hôm nay chỉ đọc), bộ sản phẩm và mẫu SKU là các PR sau (hồ sơ rule theo project: [mục 16](#16-hồ-sơ-rule-theo-project-adr-067)). `review.self-approve` chỉ lưu.
- Chữ VI và EN chưa được người bản ngữ xem lại. Tên cột `brand_name` là giả định chưa xác minh với file Amazon thật của HappyC.
- Số đo hiệu năng trên 100.000 listing ở [deploy-readiness](deploy-readiness.md#console-hiệu-năng-adr-065) (mục project).

## 16. Hồ sơ rule theo project (ADR-067)

Mỗi project có một **hồ sơ rule**: mức hiệu lực `Tắt | Thông tin | Cảnh báo | Lỗi` của từng rule. Lý do: mỗi project viết listing một kiểu, nên chỉ vài yêu cầu bắt buộc của sàn mới nên là **Lỗi** (Lỗi chặn
"Sẵn sàng xuất"), còn cảnh báo thì phải đúng, không thì seller mất tin. Tắt mặc định. **Khi tắt: không có trang Hồ sơ rule (404), không có mục menu, không có nguồn và mức trong bảng phát hiện, các bảng V64 không
được đọc hay ghi, khoá phân tích và kết quả rà nền là đúng như trước.** Quyết định thiết kế ở [ADR-067](adr/ADR-067-project-rule-profiles-and-warning-precision.md).

### 16.1 Bật

| Biến môi trường | Mặc định | Ý nghĩa |
| --- | --- | --- |
| `LISTING_GUARD_WORKSPACE_RULE_PROFILES_ENABLED` | `false` | Bật hồ sơ rule. Cần `LISTING_GUARD_WORKSPACE_ENABLED=true`, `LISTING_GUARD_WORKSPACE_PROJECTS_ENABLED=true` và Console. Đọc lúc khởi động. |
| `LISTING_GUARD_WORKSPACE_RULE_PROFILES_OCCURRENCE_DAYS` | `30` | Số ngày đếm "số lần xuất hiện" của rule trong project. |
| `LISTING_GUARD_WORKSPACE_RULE_PROFILES_FEEDBACK_DAYS` | `90` | Số ngày phản hồi (ADR-034) tính tỉ lệ Báo nhầm. |
| `LISTING_GUARD_WORKSPACE_RULE_PROFILES_FALSE_POSITIVE_THRESHOLD` | `0.20` | Rule có tỉ lệ Báo nhầm **trên** ngưỡng này được đánh dấu "cần xem lại". |
| `LISTING_GUARD_WORKSPACE_RULE_PROFILES_MIN_VERDICTS` | `10` | Số phản hồi tối thiểu để tính tỉ lệ. |

**Lần bật đầu tiên**: mỗi project được tạo hồ sơ mặc định (phiên bản 1) lúc khởi động; project mới được tạo hồ sơ ngay khi tạo. Khoá phân tích của mọi tài khoản trong project đổi, nên **mọi listing được rà lại một lần**
(như khi bật ADR-039 hay ADR-063). Trong lúc đó, listing có kết quả cũ bị chặn như "Chưa kiểm" (khoảng 30 giây cộng thời gian rà), vì cổng không quyết định theo mức của hồ sơ cũ.

### 16.2 Mức mặc định

Mặc định theo nguồn của rule trong ruleset đang chạy (bảng từng rule ở [rulesets](rulesets.md#default-level-per-project-adr-067)):

| Rule | Mặc định | Project đặt được tối đa |
| --- | --- | --- |
| Yêu cầu bắt buộc của sàn: mức gốc `ERROR` **và** nguồn `verified` | **Lỗi** | Lỗi |
| Mức gốc `ERROR` nhưng nguồn `secondary`/`unverified` (ví dụ `tag_count`, `tag_length` của Etsy) | Cảnh báo | Cảnh báo |
| Mức gốc `WARNING` | Cảnh báo | Lỗi nếu nguồn verified, ngược lại Cảnh báo |
| Rule nội bộ (hygiene, so với bản gốc) | Cảnh báo | Cảnh báo; project bật/tắt được |
| Mức gốc `INFO` | Tắt (rà nền chưa bao giờ hiện INFO) | như trên |
| Rule trademark của scanner | mức của scanner | **không đổi được** |

Ở Amazon chỉ `required_fields` (`product_type`) là Lỗi theo mặc định; ở Etsy là các rule có nguồn verified ([danh sách](rulesets.md#default-level-per-project-adr-067)). Rule đã tắt trong ruleset (`banned_words`
của Etsy, `bullet_length` của Amazon) không có trong hồ sơ. **Chưa có** trong rà nền: kiểm "trùng tiêu đề" và "giá trị hợp lệ của template" (cái sau chỉ là cảnh báo lúc xuất), nên chưa có dòng nào cho chúng.

### 16.3 Trang "Hồ sơ rule"

`/console/rule-profile?project=<id>`: **LEAD của project mình và OWNER của mọi project** (ADMIN không phải thành viên thì không vào được; project không được phép là 404, vai trò không đủ là 403).
Bảng có: tên rule (và `ruleId`), sàn, nguồn (chính sách sàn kèm liên kết và trạng thái verified/nguồn phụ/chưa xác minh, hoặc "quy tắc nội bộ"), mức gốc, **mức hiệu lực**, số lần xuất hiện trong 30 ngày của project,
tỉ lệ Báo nhầm kèm số phản hồi và chip **"Cần xem lại"** khi tỉ lệ **trên** 20% từ ít nhất 10 phản hồi. Lọc theo sàn và "chỉ rule cần xem lại".

- **Đổi mức**: chọn mức trong các mức rule cho phép, **bắt buộc có lý do** (tối đa 300 ký tự, đừng dán nội dung listing). Ghi hàng, ghi lịch sử, tăng phiên bản hồ sơ trong một giao dịch.
- **Nhãn bỏ qua** (allowlist): chỉ nhãn của **catalog** (không bao giờ mục của watchlist), mỗi mục có lý do, người thêm và thời điểm; gỡ cũng cần lý do và mục được giữ trong lịch sử. Nhãn bỏ qua làm finding
  của nhãn đó không được ghi cho project này; project khác vẫn thấy ở mức của scanner. Mức của rule trademark **không đổi được**.
- **Sao chép hồ sơ từ project khác**: chỉ từ project mà người đó cũng quản lý (OWNER: mọi project); sao chép mức và lý do của từng rule, **không** sao chép nhãn bỏ qua.
- **Lịch sử**: 50 thay đổi gần nhất (ai, lúc nào, rule hay nhãn, từ mức nào sang mức nào, lý do, phiên bản).

Tỉ lệ Báo nhầm lấy từ phản hồi của cả client ([ADR-034](adr/ADR-034-finding-feedback-and-value-dashboard.md) không ghi project) **cộng** phản hồi trên phát hiện của kho **của project này** khi trang listing hợp nhất bật
([mục 17](#17-trang-listing-hợp-nhất-kiểm-thử-trước-khi-lưu-và-phản-hồi-adr-068)); ô ghi thêm "trong đó n từ kho". Số lần xuất hiện là của project.

Ảnh chụp bằng trình duyệt thật (`scripts/capture-workspace-screens.py`, dữ liệu tổng hợp; xem [mục 10](#10-chụp-lại-ảnh)): danh sách rule của Etsy
([sáng](images/console/rule-profile-list-light.png), [tối](images/console/rule-profile-list-dark.png)), rule cần xem lại ([sáng](images/console/rule-profile-review-light.png)), nhãn bỏ qua
([sáng](images/console/rule-profile-allowlist-light.png)), lịch sử ([tối](images/console/rule-profile-history-dark.png)), trang bằng tiếng Việt ([sáng](images/console/rule-profile-vi-light.png)).

### 16.4 Áp dụng

- **Rà nền** (và "lưu rồi rà ngay" của trình soạn): rule `Tắt` không sinh finding; mức khác được ghi vào finding. Trang listing hiện **nguồn** của từng finding (chính sách sàn kèm liên kết và trạng thái, hoặc "quy tắc
  nội bộ của project") và, khi mức khác mức gốc của ruleset, mức gốc, mức của project và **lý do**. Finding `Thông tin` có trong bảng phát hiện, không tô đỏ, không đếm. Bảng phát hiện **trước** ([sáng](images/console/rule-profile-listing-before-light.png)) và **sau**
  ([sáng](images/console/rule-profile-listing-light.png), [tối](images/console/rule-profile-listing-dark.png)).
- **Khoá phân tích** có phiên bản hồ sơ của project: đổi hồ sơ rà lại listing của **project đó** (lý do lượt rà ghi `RULESET`), không project khác.
- **Cổng "Sẵn sàng xuất"**: vẫn chỉ chặn Lỗi (và HIGH của trademark). Kết quả rà chỉ được tính khi nó áp đúng phiên bản hồ sơ hiện tại của project; hồ sơ vừa đổi mà chưa rà lại thì listing bị chặn như "Chưa kiểm".
- `/api/v1/checks`, SDK, MCP, ruleset và `analysisVersion` của `/checks` **không đổi**.

### 16.5 Sao lưu, xuất, xoá

Bốn bảng V64 (`workspace_rule_profile`, `_level`, `_allow`, `_event`) đều `workspace_*` và mang `client_id`: `workspace purge` xoá chúng trước project; `workspace export` ghi hồ sơ (mức, lý do, nhãn bỏ qua, lịch sử,
không có text listing) vào `projects.json`.

### 16.6 Chưa làm, chưa đo

- Kiểm thử trước khi lưu (UX-1, [mục 17](#17-trang-listing-hợp-nhất-kiểm-thử-trước-khi-lưu-và-phản-hồi-adr-068)) dùng cùng hồ sơ của project với rà nền.
- Kiểm "trùng tiêu đề" và "giá trị hợp lệ của template" chưa là finding của rà nền, nên chưa có mức hiệu lực.
- Ngưỡng 20% / 10 phản hồi chưa đo trên dữ liệu thật; chữ VI/EN chưa được người bản ngữ xem lại; chưa chạy bằng Docker/Testcontainers (CI chạy).

## 17. Trang listing hợp nhất, kiểm thử trước khi lưu và phản hồi (ADR-068)

Một trang `/console/workspace/listings/{id}` cho **xem và sửa**, dành cho listing **Etsy** và listing **Amazon không có parent**. Trước đây seller phải lưu rồi mới thấy chữ bị tô đỏ, không có điều hướng sang listing kế, và phát hiện của
kho không có nút phản hồi. **Tắt mặc định. Khi tắt: trang chi tiết và trang soạn là đúng như cũ, không có route mới (404), danh sách không thêm query vào liên kết, bảng V65 không được đọc hay ghi.** Quyết định thiết kế ở
[ADR-068](adr/ADR-068-unified-workspace-listing-page-and-shared-editing-parts.md).

### 17.1 Bật

| Biến môi trường | Mặc định | Ý nghĩa |
| --- | --- | --- |
| `LISTING_GUARD_WORKSPACE_LISTING_PAGE_ENABLED` | `false` | Bật trang. Cần `LISTING_GUARD_WORKSPACE_ENABLED=true` và Console; "Kiểm thử" và phản hồi cần thêm rà nền (`LISTING_GUARD_WORKSPACE_AUDIT_ENABLED`). Đọc lúc khởi động. |
| `LISTING_GUARD_WORKSPACE_LISTING_PAGE_CHECK_PER_MINUTE` | `20` | Mỗi người được kiểm thử bao nhiêu lần trong một phút (nút và kiểm tự động khi rời ô); quá thì HTTP 429. |
| `LISTING_GUARD_WORKSPACE_LISTING_PAGE_OPTION_HEADER_PATTERN` | `(?i)^\s*(variations?\|options?)\b.*` | Biểu thức chính quy: cột Etsy ngoài các trường cố định mà tiêu đề khớp được hiện trong khối "Lựa chọn". |

Bật mà không có rà nền: trang vẫn mở, sửa và lưu được, nhưng không có bảng phát hiện, nút Kiểm thử và phản hồi.

### 17.2 Trang nào là trang này

- **Listing Etsy và listing Amazon không có parent** (vai trò `STANDALONE`) dùng trang mới. **Listing Amazon là parent hoặc child** giữ trang chi tiết và trang soạn hiện tại khi bộ sản phẩm chưa bật; khi bật ([mục 18](#18-bộ-sản-phẩm-amazon-adr-069)) chúng dùng trang của bộ, còn parent chưa có child và listing đứng một mình vẫn dùng trang này.
- `…/edit` của listing dùng trang mới **chuyển hướng (302)** tới trang mới, giữ query và thông báo (flash). `POST …/edit` cũ vẫn chạy.
- Lưu là `POST /console/workspace/listings/{id}` qua `ListingEditor.save`: khoá tài khoản, khoá lạc quan theo `version`, lịch sử `EDIT`, rà ngay sau khi lưu. Sửa theo **cột template**, không sửa ngược từ `fields`.
  Người khác đã lưu trước thì HTTP **409**: trang hiện khác biệt từng cột (lần lưu kia đã đổi gì, chữ bạn đã gõ) và **chữ bạn gõ vẫn nằm trong form**.

### 17.3 Ai làm được gì

| Người xem | Trang |
| --- | --- |
| Có `EDIT` (LEAD, OWNER, SELLER với listing mình) | Ô sửa được ngay; nút Lưu, Kiểm thử, Chuyển Sẵn sàng xuất / Đưa về Nháp, Nhân bản, Lịch sử |
| SELLER xem listing của người khác | Chỉ đọc, kèm **"Nhân bản về cho tôi"** |
| REVIEWER, ADMIN không thuộc project | Chỉ đọc, không nút ghi nào |
| Ngoài project (hoặc client khác) | **404** |
| Project đang tắt | Chỉ đọc cho mọi người, kể cả OWNER (ADR-066 §3) |

Phản hồi (mục 17.6) mở cho mọi người **thấy** listing, vì nó không đổi nội dung.

### 17.4 Bố cục

Đầu trang: SKU, project, tài khoản, **brand của tài khoản (chỉ đọc)**, người phụ trách, chip trạng thái (Nháp / Sẵn sàng xuất / Đã xuất / Đang bán / Cần xuất lại), chip trạng thái rà. Bên trái: ô sửa theo trường chuẩn,
bộ đếm theo ruleset của sàn, **lỗi hiện ngay dưới ô liên quan**, cột passthrough trong phần thu gọn, khối **Lựa chọn** (Etsy, nếu có cột khớp mẫu cấu hình), **Copy từng mục** (Etsy) và Customize (Amazon). Bên phải (dính khi cuộn,
xuống dưới khi màn hình hẹp): **cổng** (vì sao bị chặn), **phát hiện** và "So với bản gốc" của bản nhân bản. Phím tắt: `Ctrl/Cmd+S` lưu, `j` listing tiếp, `k` listing trước, `?` danh sách phím tắt.

Ảnh ([sáng](images/console/workspace-listing-light.png), [tối](images/console/workspace-listing-dark.png)); **trước** là trang chi tiết ([sáng](images/console/workspace-listing-before-detail-light.png)) và trang soạn
([sáng](images/console/workspace-listing-before-edit-light.png)) cũ của cùng listing.

### 17.5 Kiểm thử trước khi lưu

Nút **Kiểm thử** (và tự kiểm khi rời một ô có chữ đổi, htmx, trễ 0,7 giây) chạy các kiểm tra trên **chữ đang gõ**, chưa lưu, và đặt kết quả ở cột phải ghi rõ **"chưa lưu"**:

- **Không ghi gì**: không kết quả kiểm (`listing_check`, `trademark_check`), không rà nền, không lịch sử, không sự kiện, không trừ hạn mức. Có test đếm dòng của mọi bảng trước và sau.
- **Đúng đường của rà nền**: cùng mức hiệu lực của hồ sơ rule của project, cùng allowlist nhãn, watchlist chung **cộng** watchlist của project, cùng phạm vi nội dung của template, và so với bản gốc nếu là bản nhân bản.
  Khác duy nhất: **không gọi LLM judge** (nó chỉ hạ mức; chữ kho không đi ra ngoài), nên một mức trademark có thể thấp hơn sau khi lưu, không bao giờ cao hơn. Vị trí đoạn chữ là vị trí trong chữ đang gõ.
- Giới hạn tần suất theo người dùng (mặc định 20 lần một phút); quá thì 429 và câu "thử lại sau n giây". Kết quả kiểm thử **không có nút phản hồi**.
- Service dùng chung cho F-1: `DraftChecker.check(actor, List<Draft>)` nhận tối đa **65** listing một lần (một bộ), `Draft = (listingId, data theo khoá cột template)`.
- Một lần kiểm thử một listing (rule, so bản gốc, quét trademark): p50 153 ms, p95 202 ms với catalog tổng hợp 50.000 nhãn ([deploy-readiness](deploy-readiness.md#trang-listing-hợp-nhất-adr-068)).

### 17.6 Phản hồi Đúng / Báo nhầm / Không hữu ích trên phát hiện của kho

Mỗi phát hiện của kết quả rà **đã lưu** có cùng nút phản hồi của ADR-034 (`feedback.html`; ba giá trị `CORRECT`, `FALSE_POSITIVE`, `NOT_USEFUL`, ghi chú tối đa 280 ký tự). Phản hồi gắn với **người, listing, nội dung đã rà
(`input_hash`), nhãn gói, rule và vị trí**: một người một phản hồi mỗi phát hiện, sửa được; sửa chữ listing đổi `input_hash` nên phản hồi của chữ cũ không hiện cho chữ mới. Bảng riêng `workspace_finding_verdict` (V65), có khoá
ngoại `(listing_id, client_id)`, không có text listing. Client hoặc project khác, phát hiện không có, hay nội dung không còn hiện hành: **404**. Phản hồi tính vào **tỉ lệ Báo nhầm của trang Hồ sơ rule của project** ([mục 16.3](#163-trang-hồ-sơ-rule)).
`workspace export` ghi verdict (không ghi chú) vào listing; `workspace purge` xoá chúng trước listing.

### 17.7 Bảng phát hiện, gộp, điều hướng

- Phát hiện nhóm theo **ô**, mỗi cái có **nguồn** (chính sách sàn kèm trạng thái, rule nội bộ của project, catalog, watchlist) và **mức hiệu lực** kèm "mức gốc X, project đặt Y" và lý do (ADR-067 §7). Bấm "Tới ô này" cuộn tới ô và
  **chọn đúng đoạn chữ** (với danh sách nằm trong một ô, như tags của Etsy, chỉ chọn cả ô).
- Phát hiện `clone_leftover_from_source` và một phát hiện `*_conflict` **trùng chỗ** (cùng ô, khoảng chữ chồng nhau) được **gộp khi hiển thị** thành một mục (ADR-039, câu hỏi mở 1); dữ liệu không đổi, mỗi phát hiện bên trong vẫn có phản hồi riêng.
- **Trước / Tiếp** theo đúng bộ lọc và thứ tự của danh sách vừa mở: danh sách ghi bộ lọc (và project) vào liên kết của từng dòng (`nav=1`), trang tìm hàng kề bằng khoá của thứ tự (một câu SQL), breadcrumb về danh sách đã lọc.
  Mở trang không từ danh sách thì không có Trước/Tiếp.
- Xuất: Etsy có **Copy từng mục** ngay trên trang (kèm danh sách lựa chọn); Amazon không parent có liên kết **Xuất** tới màn hình xuất của tài khoản, đã chọn sẵn SKU.

### 17.8 Chưa làm, chưa đo

- Chưa thử với seller thật; chưa có file Etsy thật có cột lựa chọn: mẫu `option-header-pattern` là suy đoán. Trang bộ Amazon (parent + child) là [mục 18](#18-bộ-sản-phẩm-amazon-adr-069); luồng duyệt là P-2 (trang chừa chỗ nhưng chưa in gì).
- Kiểm thử không chạy LLM judge. Giới hạn tần suất nằm trong bộ nhớ của một tiến trình.
- Trang CSS riêng `css/pages/workspace-listing.css` **chưa được trang cũ nào nạp** (trang mới nạp nó): ô nhóm và tô đỏ của trang chi tiết/soạn cũ không có style này; nằm ngoài PR này.
- Chữ VI/EN chưa được người bản ngữ xem lại; chưa chạy bằng Docker/Testcontainers (CI chạy các test cần Docker).

## 18. Bộ sản phẩm Amazon (ADR-069)

Amazon quản lý theo **bộ**: một parent và 2–65 child, mọi cột có thể khác nhau giữa các child, thêm child sau khi đăng rất thường xuyên, duyệt nguyên bộ. Trước đây danh sách và trang chi tiết coi mỗi child là một listing riêng,
nên sửa một cột ở 30 child là 30 lần mở trang. **Tắt mặc định. Khi tắt: danh sách, trang chi tiết và trang soạn của parent và child là đúng như cũ, không route nào của bộ (404), "Sẵn sàng" và "Về Nháp" theo từng listing như cũ,
bảng V66 không được đọc hay ghi.** Quyết định và lý do: [ADR-069](adr/ADR-069-amazon-product-families.md).

**Trước (cờ tắt) và sau (cờ bật)** trên cùng dữ liệu tổng hợp (parent `MUG-P` với 4 child):

| Trước: một dòng cho mỗi listing | Sau: một dòng cho mỗi bộ, mở ra thấy child |
| --- | --- |
| ![Danh sách trước](images/console/workspace-families-before-list-light.png) | ![Danh sách theo bộ](images/console/workspace-families-list-light.png) |

| Trước: trang chi tiết chỉ đọc của parent | Sau: trang bộ (kết quả kiểm thử, ô bị tô, tóm tắt theo rule) |
| --- | --- |
| ![Trang parent trước](images/console/workspace-families-before-detail-light.png) | ![Trang bộ](images/console/workspace-family-light.png) |

Ảnh tối cùng tên với đuôi `-dark`. Chụp bằng `scripts/capture-workspace-screens.py` (khoá `families` và `familiesBefore`, qua `FamilyBrowserIntegrationTest` và `FamilyBeforeBrowserIntegrationTest` với `LG_RUN_WORKSPACE_BROWSER=1`).

### 18.1 Bật

| Biến môi trường | Mặc định | Ý nghĩa |
| --- | --- | --- |
| `LISTING_GUARD_WORKSPACE_FAMILIES_ENABLED` | `false` | Bật bộ sản phẩm. Cần workspace, Console **và** trang listing hợp nhất (`LISTING_GUARD_WORKSPACE_LISTING_PAGE_ENABLED`, mục 17: lưới dùng kiểm thử trước khi lưu và panel phát hiện). Đọc lúc khởi động. |
| `LISTING_GUARD_WORKSPACE_FAMILIES_HISTORY_LIMIT` | `50` | Trang lịch sử của bộ liệt kê bao nhiêu lượt lưu. |
| `LISTING_GUARD_WORKSPACE_FAMILIES_PREVIEW_ROWS` | `30` | Bản xem trước của một thao tác trên cột liệt kê từng ô cho tới bấy nhiêu ô (tổng số luôn đếm đủ). |

### 18.2 Bộ là gì

- Một **bộ** là dòng parent của một tài khoản Amazon và các listing có `parent_sku` bằng SKU của nó. Không có bảng "bộ": bộ được suy ra từ `parent_sku`, nên không có gì phải giữ khớp khi nhập, sửa, khôi phục hay nhân bản.
- **Trạng thái và người phụ trách của bộ là của dòng parent** (một nguồn sự thật). Đổi trạng thái hay người phụ trách của bộ ghi **mọi** listing của bộ trong một giao dịch. Sửa chữ của một listing đang "Sẵn sàng xuất", hay đưa một listing về Nháp, đưa
  **cả bộ** về Nháp; "Sẵn sàng xuất" chỉ làm ở trang của bộ (ở danh sách theo từng dòng, một listing của bộ báo "thuộc một bộ"). Listing đã Xuất/Đang bán được sửa vẫn giữ trạng thái và hiện "Cần xuất lại" như cũ.
- Nội dung, kết quả rà và `exported_hash` vẫn **theo từng listing**.
- **Child mồ côi** (không listing nào có SKU của parent): các child được gom thành một bộ không có parent, trang bộ và danh sách báo "Thiếu parent". Bộ đó không có trạng thái để đổi nhưng lưới vẫn sửa và lưu được (để chữa `parent_sku`).
- **Bộ một dòng**: listing Amazon không có parent và không có child (kể cả parent chưa có child), và mọi listing Etsy. Chúng là một dòng trong danh sách và dùng trang listing của mục 17.

### 18.2.1 Danh sách

Tài khoản Amazon mặc định hiện **một dòng mỗi bộ**: parent SKU, title parent, số child, trạng thái của bộ, trạng thái rà xấu nhất kèm số listing ở từng trạng thái, người phụ trách, lần đổi cuối. Nút mũi tên mở các child ngay dưới (htmx;
không có script thì SKU là liên kết tới trang bộ). **Lọc và tìm kiếm khớp cả child nhưng trả về bộ.** Nút **Theo bộ / Theo từng dòng** nhớ theo người dùng. Ở kiểu theo bộ, thanh thao tác chỉ còn "Nhân bản" (kèm child); đổi trạng thái và xuất là việc ở trang của bộ.

### 18.3 Trang bộ `/console/workspace/families/{id}`

`{id}` là listing parent. **Địa chỉ của bất kỳ listing nào của bộ** (link cũ, thông báo, tìm kiếm, `…/edit`) chuyển tới trang bộ và cuộn tới dòng của listing đó (`?focus=`).

- **Đầu trang**: parent SKU, project, tài khoản, brand, số child, trạng thái và người phụ trách của bộ, tóm tắt rà theo số child (lỗi / rủi ro mới / cảnh báo / sạch / chưa rà); nút **Lưu cả bộ**, **Kiểm thử**, **Nhân bản bộ**, **Xuất**, **Lịch sử**.
- **Lưới**: một dòng cho parent và mỗi child; cột là các trường đã gán (title, bullet, từ khoá, mô tả, giá, số lượng), thuộc tính biến thể (màu, size) và các cột bạn thêm ("Cột của lưới", nhớ theo bạn và template). Cột dài mở trong ngăn bên.
  Cột có giá trị **giống nhau ở mọi child** có nhãn **Chung** và một ô sửa ở đầu cột; "Áp dụng cho mọi child" điền giá trị đó cho mọi child.
- **Ba thao tác trên cột**, đều **xem trước số ô đổi** rồi mới điền vào lưới (chưa lưu):
  1. *Chung*: một giá trị cho mọi child.
  2. *Áp dụng giá trị này cho cả bộ*: chọn một ô rồi bấm nút ở khung "Điền một cột": chép ô đó sang cùng cột của mọi dòng khác, parent cũng được.
  3. *Mẫu theo cột*: chọn cột và gõ mẫu như `{base} - {color}` hay `{base} {size}`. `{base}` là giá trị của parent ở cột đang điền; tên khác là một cột đang hiện (so không dấu, `color` cũng là `color_name`).
     Xem trước thấy giá trị từng child. Tên không có cột nào: không điền gì và nêu tên. Child để trống ở tên đó bị bỏ qua và nêu SKU.
- **Rà**: **Kiểm thử** chỉ kiểm các dòng đã đổi, không ghi gì (tối đa 66 listing một lần, cùng giới hạn tần suất mục 17). Ô có phát hiện được tô và có **chữ + hình + kiểu viền** (liền cho lỗi, đứt cho cảnh báo). Ở `/app`, bảng theo rule được thay
  bằng "Còn n việc trước khi gửi duyệt": một thẻ cho mỗi nguyên nhân, kèm việc nên làm ([ADR-125](adr/ADR-125-what-is-left-by-cause.md)); "Chỉ hiện các dòng này" vẫn lọc lưới. Nút "Phát hiện (n)" của một dòng mở panel của mục 17.4 (có phản hồi cho kết quả đã lưu; kết quả kiểm thử ghi "chưa lưu").
- **Lưu cả bộ**: một giao dịch dưới khoá tài khoản. Listing không đổi thì **không ghi**; mỗi listing đổi đi qua trình soạn (version, lịch sử có mã lượt lưu chung, rà nền). Một listing không lưu được thì không ghi gì (422, nêu SKU).
  Có người lưu listing của bộ sau khi bạn mở và bạn đã đổi ô của nó thì **409, không ghi gì**, và trang liệt kê **mọi** ô trùng; chữ bạn gõ còn nguyên. Dòng người khác đổi mà bạn không đụng tới không bị ghi đè.
- **Cổng**: "Chuyển cả bộ Sẵn sàng xuất" chỉ khi **mọi** listing của bộ qua cổng của ADR-062/067 (hay có lý do mở chặn còn hiệu lực, LEAD/OWNER); trang nêu từng listing bị chặn và vì sao. "Đưa cả bộ về Nháp" không qua cổng.
- **Người phụ trách cả bộ**: chọn một người (người có quyền đổi người phụ trách của tài khoản).
- **Lịch sử** `…/history`: các lượt lưu của bộ (lưu, đổi trạng thái, đổi người phụ trách) và, cho một lượt, khác biệt theo từng child và từng ô. Lịch sử của một listing giữ các bản thuộc `history-keep` phiên bản mới nhất hoặc mới hơn `history-keep-days` ngày; lượt đã bị dọn nói rõ "không còn".
- **Nhân bản bộ** mở luồng nhân bản có sẵn (kèm child, kế hoạch SKU, xem trước) rồi mở **thẳng trang của bộ mới**.

### 18.4 Ai làm được gì

Cùng ma trận của ADR-066 (mục 15.2) cho từng listing: người có `EDIT` sửa; **SELLER không phụ trách**, **REVIEWER** và project đang tắt chỉ đọc (không ô nhập, không nút ghi; POST bị từ chối 403); ngoài project là **404**. Đổi người phụ trách cả bộ cần quyền đổi người phụ trách;
mở chặn cần `OPEN_GATE`; xuất cần `EXPORT`; nhân bản cần `IMPORT`.

### 18.5 Sao lưu, xuất, xoá

`workspace purge` xoá `workspace_family_save` và `workspace_family_pref`. `workspace export` ghi `family-saves.json` (ai, khi nào, bao nhiêu listing; không có text) khi có lượt lưu.

### 18.6 Chưa làm, chưa đo

- Chưa thử với seller thật và với file Amazon thật (tên cột trong test là giả). Thêm child sau khi đăng (F-2), luồng duyệt và góp ý theo bộ (P-2) chưa có; trang chừa chỗ nhưng chưa in gì.
- "Áp dụng giá trị này cho cả bộ" cần script (ô đang chọn). Mẫu theo cột chưa có cách viết dấu ngoặc nhọn nguyên chữ. Màn hình xuất liệt kê mọi listing của bộ (chưa có "chỉ child cần xuất lại").
- Lưới không phân trang (bộ lớn hơn 66 listing mở và lưu được nhưng "Kiểm thử" từ chối). Số đo ở [deploy-readiness](deploy-readiness.md#bộ-sản-phẩm-amazon-adr-069).
- Chữ VI/EN chưa được người bản ngữ xem lại; chưa chạy bằng Docker/Testcontainers (CI chạy các test cần Docker).

## 19. Mẫu SKU, thêm child, xuất theo bộ và thay đổi chưa xuất (ADR-070)

Seller HappyC đặt SKU một kiểu cho mỗi project (brand, tháng năm hoàn tất, số thứ tự bộ, "N", số thứ tự child), thêm child vào bộ đã đăng "là cơm bữa", và khi chỉ 1–2 child sai thì chỉ muốn tải đúng các child đó. Mục này nói cách làm trong kho:
hệ thống biết child nào **mới, đã sửa, đã ngừng** kể từ lần xuất trước và dựng file từ đúng các dòng đó, nên seller không phải tự lọc. **Tắt mặc định. Khi tắt: mọi trang giữ nguyên từng byte, mọi route mới là 404, V67 không được đọc hay ghi.**
Quyết định và lý do: [ADR-070](adr/ADR-070-family-sku-patterns-added-variations-and-export.md). **Chưa xác minh với template Amazon thật** (xem 19.7).

### 19.1 Bật

| Biến môi trường | Mặc định | Ý nghĩa |
| --- | --- | --- |
| `LISTING_GUARD_WORKSPACE_FAMILIES_VARIATIONS_ENABLED` | `false` | Bật các tính năng của mục này. Cần workspace, Console, trang listing hợp nhất (mục 17), bộ sản phẩm (mục 18) **và** project (mục 15). Đọc lúc khởi động. |
| `LISTING_GUARD_WORKSPACE_FAMILIES_VARIATIONS_MAX_NEW` | `65` | Một lần "Thêm child" tạo tối đa bấy nhiêu child (một bộ chứa tối đa parent + 65 child). |
| `LISTING_GUARD_WORKSPACE_FAMILIES_VARIATIONS_SEQ_ATTEMPTS` | `1000` | Số lần thử số của mẫu trước khi bỏ cuộc (số mà SKU đã có trong tài khoản được bỏ qua). |
| `LISTING_GUARD_WORKSPACE_FAMILIES_VARIATIONS_ZONE` | `Asia/Ho_Chi_Minh` | Múi giờ quyết định tháng và năm của `{YYYY}` `{YY}` `{MM}` khi tạo bộ. |
| `LISTING_GUARD_WORKSPACE_FAMILIES_VARIATIONS_DOWNLOAD_KEEP` | `10m` | File xuất được giữ **trong bộ nhớ**, cho đúng người xuất, bấy lâu để tải lại; `0` là không giữ gì. |

### 19.2 Mẫu SKU của project (`/console/projects/{id}/sku-patterns`)

Mở trang **Project → (project) → Mẫu SKU** (OWNER và ADMIN sửa; người thấy project đọc). Có hai ô: mẫu **parent** và mẫu **child**. Để trống thì project làm SKU như trước.

| Token | Nghĩa | Dùng ở |
| --- | --- | --- |
| `{BRAND}` | mã ngắn của brand của tài khoản bán (đặt ở trang Brand) | parent, child |
| `{YYYY}` `{YY}` `{MM}` | năm (4 hay 2 chữ số) và tháng (01–12) **lúc tạo bộ** | parent |
| `{SEQ:n}` | số thứ tự của bộ theo project + brand + tháng, đệm số 0 đến `n` chữ số, không bao giờ cắt (`{SEQ:2}`: 07, 107). Mỗi tháng đếm lại từ 1 | parent |
| `{PARENT}` | SKU của parent | child |
| `{CHILD:n}` | số thứ tự của child trong bộ, từ 1 | child |

Mọi chữ khác là chữ cố định (ví dụ `N`; không dấu cách, không ngoặc nhọn). Mẫu gợi ý: parent `{BRAND}{MM}{YY}{SEQ:2}`, child `{PARENT}N{CHILD}`, cho `ZB112607` và `ZB112607N3`.

- Bấm một **chip token** để chèn tại con trỏ; "Dùng mẫu gợi ý" điền cả mẫu. **Lỗi hiện ngay dưới ô** (token lạ, thiếu `{SEQ}` ở parent, thiếu `{CHILD}` hoặc `{PARENT}` ở child, độ rộng...), tất cả một lúc; mẫu có lỗi không lưu được. Dưới hai ô là
  **3 SKU kế tiếp** (của brand chọn ở ô dưới) và nút **Ý nghĩa từng token** mở drawer giải thích.
- **Số của bộ do cơ sở dữ liệu cấp dưới khoá** (bộ đếm theo project + brand + tháng): hai người tạo bộ cùng lúc không bao giờ được cùng một số. SKU mà một listing của tài khoản **đã có** (ví dụ seller gõ tay) bị **bỏ qua**, không gây trùng.
- **SKU nhập tay luôn được.** SKU từ file không khớp mẫu chỉ là **thông tin** trên trang bộ ("n SKU không phải do mẫu của project tạo ra"; chip "SKU ngoài mẫu" ở dòng đó), không chặn gì.
- Mẫu được dùng khi: **tạo bộ mới** (để trống ô SKU ở `/console/workspace/new` của tài khoản Amazon), **nhân bản** (mặc định của trang nhân bản khi project có mẫu: parent nhận số bộ mới, child nhận `{PARENT}` mới và số trong bộ mới; chọn kiểu của ADR-062 vẫn được), và **thêm child**.

### 19.3 Thêm child (nút **Thêm child** ở trang bộ)

Một drawer ba bước (không có script thì là một trang, cùng form). **Chưa ghi gì cho đến nút "Tạo N child".**

1. **Child mẫu**: chọn child để sao chép (mặc định child đầu); bảng tóm tắt các cột có giá trị.
2. **Cột biến thể và giá trị**: chọn cột (màu, size…) và dán **mỗi dòng một giá trị**. Hiện ngay: số giá trị thêm được, số **trùng child đã có**, số **lặp trong danh sách**, số **dòng trống**, và bộ đang có n trên 65 child. Mẫu title tuỳ chọn (`{base} - {color}`, như mục 18.3).
3. **Xem trước lưới các child**: SKU theo mẫu (sửa tay được), giá trị biến thể, title, và **kết quả kiểm thử từng dòng** (như nút Kiểm thử ở mục 17: không ghi gì, không tính quota). Dòng thiếu SKU, SKU quá dài, trùng trong tài khoản hay trùng trong lô thì nút bị khoá.

Tạo xong, trang bộ **cuộn tới và nhấn mạnh** các dòng mới (chip **Mới**). Child mới là bản sao của child mẫu, cùng người phụ trách với parent. **Trạng thái**: bộ Nháp → child Nháp; bộ **Sẵn sàng xuất → cả bộ về Nháp** (cái đã duyệt không còn là cái đang có);
bộ **Đã xuất/Đang bán → child mới mang trạng thái đó** nhưng có nhãn **Mới** và bộ hiện **Có thay đổi** cho đến lần xuất kế tiếp.

**Ngừng child**: tick các child ở cột SKU, bấm **Ngừng child**, đọc hộp xác nhận (nêu số lượng). Child được đánh dấu, **không xoá gì**; lần xuất kế tiếp có thể gửi nó thành dòng thao tác xoá (19.4). **Bỏ ngừng** ở cùng hộp.

### 19.4 Xuất theo bộ (nút **Xuất theo phạm vi** ở trang bộ, hoặc từ màn 19.5)

Chọn một hoặc nhiều bộ **cùng tài khoản**. Ba phạm vi, mỗi phạm vi có **số dòng cạnh nó**:

- **Cả bộ**.
- **Chỉ child mới hoặc đã đổi** (so `exported_hash`, cùng phép thử với "Cần xuất lại" ở mục 14.6). Bộ chưa từng xuất coi mọi dòng là mới.
- **Chỉ child đang có Lỗi/cảnh báo hoặc đã sửa sau lần xuất** (hệ thống không lưu kết quả rà lúc xuất nên "đã sửa sau cảnh báo" là "đã sửa sau lần xuất").

Tuỳ chọn: **kèm dòng parent** (mặc định có), **kèm child đã ngừng thành dòng thao tác "xoá"**, **giá trị cho cột thao tác** (ví dụ `Update`/`PartialUpdate`; để trống thì mỗi dòng giữ giá trị của nó; dòng xoá mặc định `Delete`), loại (listing hay **Amazon Custom**),
và định dạng `.xlsm`/`.xlsx`, `.txt`, hay text để dán — như mục 12. **Cột thao tác** là cột bạn gán trường chuẩn **"Thao tác của dòng"** ở bước ánh xạ cột của template (tên cột đoán là `update_delete`); template chưa có cột này thì không xuất được dòng xoá (hộp
thoại nói rõ). **Mọi giá trị ở đây chưa xác minh với template thật.**

- **Chỉ các dòng được xuất mới qua cổng** (cổng của mục 11.6, không có cổng thứ hai). Dòng bị chặn hiện **riêng**, kèm lý do và liên kết tới dòng của nó; các dòng còn lại vẫn xuất. Một bộ đã Xuất/Đang bán xuất lại phần đã đổi **không phải về Nháp**.
- Danh sách dòng sẽ xuất **gom theo bộ, kèm lý do** (cả bộ / mới / đã sửa / ngừng / đang có phát hiện / parent). Nút **Xuất N dòng**; sau khi xuất có **toast** (số dòng, liên kết **Tải lại file**) — file được giữ trong bộ nhớ vài phút cho đúng người xuất.
- **Sau khi xuất, đúng các dòng trong file** có `exported_hash` mới và `exported_at`; dòng bị chặn hay không chọn không đổi. Xuất Custom không đổi trạng thái hay dấu.

### 19.5 Thay đổi chưa xuất (`/console/workspace/changes`, mục **Thay đổi chưa xuất** của menu)

Theo project đang chọn (lọc tài khoản và người phụ trách). Mỗi dòng là một bộ (hoặc listing đứng một mình) có thay đổi chưa xuất: số child **mới / đã sửa / ngừng**, trạng thái của bộ, lần xuất gần nhất, người phụ trách. Mở một dòng để xem **khác biệt từng child so với
bản lúc xuất**: bản đó được tìm trong lịch sử là phiên bản có nội dung đúng `exported_hash`; **lịch sử đã cắt mất thì ghi "không có bản lúc xuất", không đoán.** Chọn nhiều bộ cùng tài khoản rồi **Xuất phần đã đổi** mở hộp ở 19.4 với phạm vi "mới hoặc đã đổi". Rỗng thì
nói **"Không còn thay đổi chưa xuất"**. Đầu trang bộ có dòng "n child chưa xuất" trỏ về đây.

### 19.6 Customize theo bộ (tab **Customize** của trang bộ)

Xem dòng customize của từng member. **Áp dụng customize của dòng này cho cả bộ** (các child) **hoặc cho các child đã chọn**: sao chép dòng, chỉ đổi ô SKU; có bước xác nhận nêu số dòng ghi và số dòng bị thay. Xuất customize theo cùng ba phạm vi (loại "Amazon Custom").

### 19.7 Kiểm với template thật: `workspace roundtrip --simulate-*`

```bash
docker compose ... admin workspace roundtrip --file=/data/template.xlsm --field-row=3 \
  --simulate-changed=HP112607N2,HP112607N5 --simulate-stopped=HP112607N9 \
  --simulate-update=PartialUpdate --simulate-delete=Delete
```

Lệnh dựng đúng file mà phạm vi "mới hoặc đã đổi" sẽ dựng từ **file thật của bạn** (các child nêu tên, parent đi kèm trừ khi `--simulate-no-parent`, cột thao tác điền giá trị), ghi `simulate.xlsm|xlsx` và `simulate.txt` vào thư mục tạm, in từng dòng
với giá trị cột thao tác. Không DB, không mạng. Hãy tải thử file đó lên sàn trước khi tin vào các giá trị mặc định.

Thêm `--simulate-only-changed-cells --simulate-previous=/data/lan-xuat-truoc.xlsm` (ADR-101, xem §30.3) thì mỗi dòng tìm thấy trong file lần xuất trước chỉ ghi ô khóa, ô bắt buộc và ô đã đổi, và lệnh in **từng ô sẽ được ghi**. Dòng không có trong file trước được
ghi đủ. Template không có giá trị cập nhật một phần thì lệnh nói vậy và không dựng file. **Chưa xác minh bằng một lần tải lên thật.**

### 19.8 Sao lưu, xuất, xoá

`workspace purge` xoá `workspace_sku_counter` (trước brand và project). `workspace export` ghi `sku-counters.json` (số kế tiếp của từng brand và tháng) và `added_at`/`discontinued_at` trong JSON của listing (chỉ khi có). Không bảng nào có text listing.

### 19.9 Chưa làm, chưa đo

- Chưa thử với seller và file Amazon thật: tên cột thao tác, giá trị `Update`/`PartialUpdate`/`Delete`, việc sàn có nhận dòng parent không đổi kèm các child đổi. Dùng 19.7.
- Customize chưa có dấu "đã xuất" riêng (phạm vi theo dòng listing). "Sẵn sàng xuất" cả bộ vẫn qua cổng của mọi child, kể cả child đã ngừng. Chưa có luồng duyệt phần thay đổi (P-2).
- Số đo hiệu năng ở [deploy-readiness](deploy-readiness.md#bộ-sản-phẩm-amazon-adr-070-thêm-child-xuất-theo-bộ). Chữ VI/EN chưa được người bản ngữ xem lại; chưa chạy bằng Docker/Testcontainers (CI chạy các test cần Docker).

## 20. Yêu cầu của template (ADR-071)

Mỗi tài khoản Amazon dùng một template `.xlsx`/`.xlsm` của chính Amazon, và hệ thống đã lưu nguyên file đó theo từng version. Mục này dùng **chính file đó** để biết (a) cột nào bắt buộc và (b) giá trị nào hợp lệ, thay vì đoán. Seller nói "chỉ vài điều bắt buộc
của Amazon mới coi là Lỗi": nên chỉ cột mà **template của tài khoản** ghi là bắt buộc mới thành Lỗi, và cột nào hệ thống không đọc chắc chắn thì **không bao giờ** bị báo lỗi.

**Bật**: `LISTING_GUARD_WORKSPACE_TEMPLATE_REQUIREMENTS_ENABLED=true` (mặc định tắt; cần kho và console; nên bật cùng rà nền và hồ sơ rule). Tắt thì mọi thứ như cũ từng byte (xem ADR-071 §1). Bật không làm gì cho template đã có cho tới khi bạn **đọc** nó (20.2).

### 20.1 Hệ thống đọc gì từ file

- **Sheet định nghĩa** (mặc định tên `Data Definitions`, cấu hình được): dòng tiêu đề có cột tên trường (`Field Name`, `Attribute Name`, ...) và cột mức yêu cầu (`Required?`, ...). Mỗi dòng cho một (tên, chữ mức).
- **Ghép với cột của template**: tên phải **bằng** tên thuộc tính (dòng tên trường) hoặc nhãn (các dòng header khác) của một cột, không phân biệt hoa thường. Tên gần giống **không** được ghép. Chữ mức được chuẩn hoá: `Required` là **Bắt buộc**; `Conditionally Required` là **Bắt buộc có điều kiện**;
  `Preferred`/`Desired`/`Recommended` là **Khuyến nghị**; `Optional` là **Tuỳ chọn**; chữ khác là **Chưa rõ**. Chữ gốc luôn được giữ và hiện ra.
- **Giá trị hợp lệ**: các ô chọn (data validation dạng danh sách) của sheet template và, cho cột chưa có, sheet `Valid Values` nếu có. Công thức, `INDIRECT`, danh sách ở phần mở rộng của sheet không đọc được và được **đếm**, không đoán.
- Không chạy macro, không tính công thức, theo giới hạn dung lượng như phần nhập.

### 20.2 Tab "Yêu cầu của template"

Mở từ trang **Tài khoản và template**, bấm **Yêu cầu** ở dòng version của template Amazon (ai thấy tài khoản cũng đọc được).

- **Thanh độ phủ**: "Đọc được 142/150 cột · 8 cột không rõ", kèm trạng thái **Đủ** / **Một phần** (bằng chữ và hình). Dưới đó: sheet định nghĩa đã dùng, số cột đã đánh dấu tay, số cột có danh sách, lúc đọc, các danh sách **không đọc được**, và các tên trong sheet định nghĩa **không khớp cột nào**.
- **Bảng cột**: tên cột, nhãn, mức (kèm chữ gốc), nguồn (**Đọc từ file** hoặc **Đánh dấu tay** kèm người và lý do), số giá trị hợp lệ (kèm nguồn), áp dụng cho parent. Lọc theo mức hoặc **Chưa rõ**.
- Các trạng thái: *chưa đọc* (nút **Đọc từ file**), *không đọc được* (nút **Thử lại**), *không có file Excel gốc* (template nhập từ TSV/CSV: chỉ đánh dấu tay), *không có sheet định nghĩa* (nút **Đánh dấu tay**), *một phần*, *đủ*.
- **Đọc lại từ file** (hộp xác nhận nêu "rà lại N listing"): giữ nguyên đánh dấu tay.

### 20.3 Đánh dấu tay

Người quản lý template của tài khoản (ADMIN; khi bật project là LEAD của project hoặc OWNER) bấm **Sửa** ở một cột: chọn mức, tuỳ chọn **Áp dụng cho dòng parent**, và **ghi lý do** (bắt buộc, tối đa 300 ký tự; đừng dán nội dung listing). Mỗi thay đổi vào **Lịch sử** và một thông báo nói
**bao nhiêu listing sẽ được rà lại**. **Bỏ đánh dấu tay** trả cột về điều file nói. Template không có sheet định nghĩa thì đây là cách duy nhất. Khi tải **version mới** của template, đánh dấu tay được **giữ cho các cột còn tồn tại** và hiện "N đánh dấu cần xác nhận"; bấm **Xác nhận** khi bạn thấy chúng vẫn đúng
(đánh dấu của cột không còn thì không đi theo; lịch sử ghi lại).

### 20.4 Ba rule mới

| Rule | Khi nào | Mặc định |
| --- | --- | --- |
| `template_required_missing` | cột **Bắt buộc** trống ở dòng child hoặc listing đơn | **Lỗi** |
| `template_invalid_value` | giá trị không thuộc danh sách hợp lệ của cột | **Lỗi** |
| `template_conditional_review` | cột **Bắt buộc có điều kiện** trống ("bắt buộc có điều kiện: kiểm lại") | **Tắt** (project bật được, tối đa Cảnh báo) |

Dòng **parent** mặc định **không** bị kiểm (parent của Amazon thường không cần đủ cột của child; chưa xác minh), trừ cột bạn đánh dấu "áp dụng cho parent". Mức **Khuyến nghị** và **Tuỳ chọn** không tạo phát hiện. Project chỉnh mức ba rule này ở trang **Hồ sơ rule** như mọi rule (kèm lý do).
Phát hiện cũ `required_fields` của cùng một ô được **gộp khi hiển thị** và cổng **chỉ tính một lần**. Mỗi phát hiện nêu nguồn: *"Template <tên> v<version>, sheet <sheet>, chữ gốc 'Required'"* hoặc *"Đánh dấu tay bởi <người>: <lý do>"*.

### 20.5 Trên lưới bộ và trang listing

Đầu cột bắt buộc có dấu `*` và `title` nêu nguồn. Ô bắt buộc mà trống, hoặc giá trị ngoài danh sách, được tô **Lỗi** (chữ và hình). Cột có danh sách là **ô chọn** (vẫn gõ và dán được; giá trị không có trong danh sách được báo ngay). Panel phát hiện và cổng có nhóm **Template** nêu số ô thiếu theo cột
("Thiếu item_type_keyword ở 12 child"), và nút **Chỉ dòng thiếu cột bắt buộc** lọc lưới. Đổi template hoặc đánh dấu tay rà lại **đúng các listing của template đó** (cổng coi chúng là "Chưa kiểm" cho tới khi rà xong).

### 20.6 Kiểm template thật trên PC: `workspace template requirements --file`

```bash
docker compose ... admin workspace template requirements --file=/data/template.xlsm [--sheet=Template] [--field-row=3]
```

In **báo cáo độ phủ** và bảng từng cột (mức, chữ gốc, ghép theo tên thuộc tính hay nhãn, số giá trị hợp lệ), các tên **không ghép được**, các danh sách **không đọc được**, và vài giá trị mẫu của mỗi danh sách. **Không ghi DB, không gọi mạng, không đọc dòng dữ liệu nào.** Làm bước này với template **thật** của HappyC
trước khi bật cờ: nếu nhiều cột "không ghép được" thì tên trong sheet định nghĩa khác tên cột (hãy gửi lại báo cáo để chỉnh cấu hình), và ở lúc đó hệ thống đúng ra **không** báo lỗi cho các cột ấy. Cũng có: `workspace template requirements --client=<id|name> [--template=<id>] [--refresh]` in
cái đã lưu và (với `--refresh`) đọc lại các template tải lên trước khi bật cờ.

### 20.7 Sao lưu, xuất, xoá, và chưa làm

`workspace purge` xoá ba bảng mới (trước `workspace_template`); `workspace export` ghi `template-requirements.json` (mức, chữ gốc, đánh dấu tay và lý do, **số** giá trị của mỗi danh sách, lịch sử; chỉ khi có). Không có text listing.
**Chưa xác minh với template Amazon thật** (xem ADR-071, "Chưa làm"): tên sheet, tiêu đề cột, chữ mức, bố cục `Valid Values`, và parent có cần cột của child không. Chưa đọc yêu cầu cho template Etsy và Amazon Custom; chưa có đánh dấu tay danh sách giá trị.

## 21. Luồng duyệt (ADR-072)

Có khi projects, trang listing và bộ sản phẩm cùng bật. Mỗi project có cài đặt **Phải duyệt trước khi xuất** (`review.required`, mặc định bật). Tắt thì dùng "Sẵn sàng xuất" như mục trên.

**Seller.** Trang bộ (hoặc trang listing với Etsy) có phần **Duyệt**: nút "Gửi duyệt N dòng" (sau lần duyệt đầu: "Gửi duyệt phần thay đổi"). Từ danh sách có thể chọn nhiều bộ rồi "Gửi duyệt". Chỉ các dòng chưa duyệt phải qua cổng; child ngừng không tính. Khi **Cần sửa**: banner nói số góp ý chưa giải quyết, "Góp ý kế tiếp" (phím `n`), "Đi tới ô", "Đánh dấu đã sửa", trả lời; sửa xong gửi lại. Sửa bộ đang **Chờ duyệt** rút bộ về Nháp. Sửa bộ **Đã duyệt / Đã xuất / Đang bán** giữ trạng thái, dòng sửa hiện "Có thay đổi chờ duyệt" và chưa xuất được. Chỉ dòng được duyệt đúng nội dung hiện tại mới xuất được.

Gửi duyệt nhiều bộ từ danh sách, và xoá một mẫu góp ý, đều hỏi trước trong hộp thoại: nêu số lượng và hệ quả, nút xác nhận ghi động từ và số. Với listing đơn (Etsy), khối **Duyệt** nằm ngay trên form. Khi mọi tài khoản trong danh sách đều yêu cầu duyệt thì không còn nút "Chuyển Sẵn sàng xuất". Dòng chưa được duyệt bị để lại ở lần xuất đầu của bộ vẫn nằm trong **Thay đổi chưa xuất** và trong file "chỉ child mới hoặc đã đổi" cho đến khi được xuất.

**Người duyệt** (Reviewer, Lead, Owner). **Hàng đợi duyệt** theo project, cũ nhất trước. Trang duyệt: trái là các dòng chờ (mới, đã sửa) và đã duyệt; giữa là khác biệt từng ô so với bản được duyệt; phải là góp ý và phát hiện. Bấm ô để góp ý, chèn mẫu góp ý của project (lead và owner sửa, xoá mẫu). "Duyệt N dòng" duyệt đúng những gì đang xem; nếu dòng đã đổi thì được yêu cầu xem lại. "Yêu cầu sửa" cần ít nhất một góp ý. Duyệt nhiều bộ một lúc chỉ cho bộ sạch. Không tự duyệt bộ của mình trừ khi project bật. Phím: `j`/`k` dòng kế/trước, `c` góp ý ô, `a` duyệt, `r` yêu cầu sửa, `?` danh sách phím.

**Thông báo.** Trang "Thông báo": bộ được duyệt, cần sửa, hoặc bị rút khỏi hàng đợi. Email cần người vận hành bật `LISTING_GUARD_WORKSPACE_REVIEW_EMAIL_ENABLED=true` và cấu hình SMTP; mỗi người tắt được email gộp, người duyệt tự bật tóm tắt hằng ngày.

**Lưu ý khi bật.** Bộ đã xuất hoặc đang bán từ trước chưa có dòng nào "đã duyệt": phải gửi duyệt một lần trước khi xuất lại. Project chưa muốn đổi cách làm thì tắt cài đặt trước.

![Hàng đợi duyệt](images/console/workspace-review-queue-light.png)
![Trang duyệt có khác biệt](images/console/workspace-review-set-diff-light.png)
![Bộ cần sửa phía seller](images/console/workspace-review-set-sent-back-light.png)

## 22. Việc cần làm, sửa hàng loạt và bằng chứng (ADR-073)

Bật bằng `LISTING_GUARD_WORKSPACE_QUEUE_ENABLED=true`, cùng workspace, Console, projects, rà nền, trang listing, bộ sản phẩm và `families.variations`. Mặc định tắt.

**Việc cần làm** (`/console/workspace/queue`) gộp việc theo **nguyên nhân**, không theo listing: một nhãn trademark (kèm nguồn: ai thêm vào watchlist, khi nào, hoặc phiên bản catalog), một rule đang là Lỗi hoặc Cảnh báo, góp ý và bộ Cần sửa, bộ Chờ duyệt, thay đổi chờ duyệt, và phần đã duyệt chưa xuất. Mỗi thẻ ghi số bộ, số child, người phụ trách, tuổi và trạng thái; **Vì sao ở đây** nêu từng phần của điểm. Công thức ở ADR-073 §4: mức rủi ro × trạng thái (đang bán, đã xuất đứng trước) + tuổi + số child.

- **Seller** thấy việc của mình; chuyển sang "Cả project" thì chỉ xem. **Lead/Owner** xem cả project, và **Giao cho…** cả nhóm hoặc vài bộ (tối đa 200 bộ một lần, lịch sử ghi ai đổi). **Reviewer** thấy góp ý và bộ chờ duyệt.
- Ở chế độ `workspace`, seller mở Console vào thẳng trang này; đổi ở cuối trang. Số cạnh mục menu là số nhóm của mình.
- Sau khi watchlist, catalog hay rule đổi, trang báo đang rà lại bao nhiêu listing và tự tải lại khi xong.
- Khối **Thay đổi từ phản hồi**: rule nào đổi mức trong 30 ngày sau khi có phản hồi Báo nhầm.

**Trước khi lưu.** Trang Watchlist của project có nút **Xem số listing bị ảnh hưởng** khi thêm nhãn. Hồ sơ rule có **Xem tác động** cho mức mới của một rule. Hai nút này chỉ đếm, không lưu.

**Sửa hàng loạt** (từ một nhóm, hoặc chọn bộ trên danh sách theo bộ):

1. **Chọn thao tác**: thay cụm từ, xoá cụm từ, điền cột bắt buộc đang trống, hoặc áp gợi ý của rule. Mặc định chỉ sửa ô dính phát hiện; có thể chọn cột. Không bao giờ sửa SKU, parent SKU, parent/child, người phụ trách hay lệnh của file.
2. **Xem trước**: từng ô trước và sau, kết quả kiểm lại từng dòng (Sạch; Không có phát hiện, chưa kiểm đủ; hoặc còn phát hiện), phát hiện mới nếu có. Bỏ chọn được từng dòng hoặc cả bộ. Tác động nằm ngay trên nút áp dụng. Xem trước không ghi gì. Tối đa 2.000 listing một lượt; mỗi người một lượt xem trước đang chạy.
3. **Áp dụng**: mỗi bộ ghi trong một giao dịch riêng. Dòng người khác vừa sửa, hoặc bộ không có quyền, bị bỏ qua và nêu lý do. Bộ đang chờ duyệt về Nháp; dòng đã duyệt bị đổi phải duyệt lại. Lượt rất lớn mất tới khoảng một phút; đừng đóng trang.

**Hoàn tác cả lượt** trong 24 giờ, từ trang kết quả (người tạo lượt, hoặc Lead/Owner). Dòng chưa ai sửa tiếp được đưa về bản trước (thành một phiên bản mới); dòng đã sửa tiếp được liệt kê và giữ nguyên. Khi các bộ đủ điều kiện, trang kết quả có **Xuất phần đã đổi**. Người dùng tự tải file lên sàn.

**Bằng chứng.** Mỗi phát hiện ở hàng đợi, trang bộ, trang listing và trang duyệt có liên kết **Bằng chứng**: rule, nguồn, mức và lý do; với trademark là nhãn, serial, trạng thái, nhóm và liên kết tra cứu chính thức nếu có (catalog không lưu chủ sở hữu và ngày nộp); mục watchlist; yêu cầu của template; tỉ lệ Báo nhầm và phản hồi gần nhất. Trademark ở đây là cảnh báo tham khảo, không phải kết luận pháp lý.

![Việc cần làm](images/console/workspace-queue-work-light.png)
![Xem trước một lượt sửa](images/console/workspace-queue-preview-light.png)
![Bằng chứng của một phát hiện](images/console/workspace-queue-evidence-light.png)

## 23. Bảng điều hành và bảng project (ADR-074)

Bật: mọi cờ của mục 22 và `LISTING_GUARD_WORKSPACE_DASHBOARDS_ENABLED=true`. Mục menu **Bảng điều hành** hiện cho OWNER và lead.

| Ai | Thấy gì |
| --- | --- |
| OWNER | mọi project ("Tất cả project"), hoặc bảng của một project |
| Lead | các project mình lead; một project thì mở thẳng bảng project |
| Seller, người duyệt, ADMIN không làm lead, project khác | 404 |

**Đọc từ trên xuống.** Tắc ở đâu (bộ chờ duyệt, tuổi chờ trung vị và lâu nhất, child mới chờ xuất, bị chặn, rủi ro mới, bộ theo trạng thái, nhóm việc mở theo mức, việc làm trong kỳ) → trademark (sau mỗi lần catalog hoặc watchlist đổi: bao nhiêu listing, đã xử lý bao nhiêu, mất bao lâu) → độ chính xác cảnh báo → template dưới 100% → xu hướng 12 tuần → rule và nhãn đang chặn. Amazon đếm theo **bộ**, Etsy theo **listing**; riêng khối trademark đếm theo listing.

**Bấm vào số** có gạch chân để mở đúng danh sách đã lọc. Số không gạch chân không có danh sách tương ứng.

**Kỳ** 7, 30 hoặc 90 ngày (theo giờ Việt Nam, gồm hôm nay), nằm trong địa chỉ nên gửi liên kết được. Số "hiện trạng" không phụ thuộc kỳ.

**Cập nhật.** Thường vài giây sau một thay đổi; mọi số được đếm lại từ dữ liệu gốc mỗi 15 phút. Dòng "Cập nhật lúc" là lần đếm cũ nhất trong các tài khoản đang hiện. Lần đầu bật, trang báo "Đang đếm lần đầu".

**Bảng project** thêm số bộ, số lần bị yêu cầu sửa, thời gian chờ duyệt trung vị và nhóm việc mở theo brand, tài khoản, seller. Tắt phần theo seller ở **Project → Cài đặt → Hiển thị số liệu theo từng người**.

**Báo cáo cho quản lý:** nút **Báo cáo in A4** ở đầu bảng, chọn một project hoặc tất cả, rồi **In hoặc lưu PDF**.

![Bảng điều hành](images/console/workspace-dashboard-portfolio-light.png)

![Bảng project](images/console/workspace-dashboard-project-light.png)

![Báo cáo trên giấy A4](images/console/workspace-dashboard-print-light.png)

| Biến (tiền tố `LISTING_GUARD_WORKSPACE_DASHBOARDS_`) | Mặc định | Ý nghĩa |
| --- | --- | --- |
| `ENABLED` | `false` | bật bảng và việc đếm |
| `REFRESH_DELAY` | `3s` | gom thay đổi rồi đếm lại |
| `RECONCILE_INTERVAL` | `15m` | đếm lại mọi tài khoản từ dữ liệu gốc |
| `HISTORY_DAYS` | `100` | số ngày được dựng lại khi đối soát (91–400) |
| `ZONE` | `Asia/Ho_Chi_Minh` | ngày và tuần tính theo múi giờ này |

Compose chỉ truyền `ENABLED`; bốn biến còn lại dùng mặc định trong container.

## 24. Menu theo vai trò, trang mở đầu và tìm nhanh (ADR-075)

Ở chế độ Console `workspace`, khi project bật:

| Vai trò | Menu chính | Mở console vào |
| --- | --- | --- |
| Seller | Việc cần làm, Kho, Thay đổi chưa xuất | Việc cần làm |
| Reviewer | Hàng đợi duyệt, Kho | Hàng đợi duyệt |
| Lead, chủ sở hữu | Bảng điều hành, Việc cần làm, Hàng đợi duyệt, Kho, Thay đổi chưa xuất, Hồ sơ rule; chủ sở hữu thêm Cài đặt project | Bảng điều hành |

Mục chỉ hiện khi phần tương ứng bật. Mọi trang khác bạn được mở nằm dưới **Thêm**. Trang mở đầu theo vai trò cần hàng đợi (mục 22) bật; muốn luôn mở Trang chủ thì chọn ở cuối trang "Việc cần làm".

**Tìm nhanh:** bấm `Ctrl+K` (macOS: `Cmd+K`) hoặc nút "Tìm nhanh". Gõ ít nhất 2 ký tự của SKU, tiêu đề hoặc parent SKU; chỉ thấy listing của project bạn được xem (và đúng project đang chọn trên địa chỉ). Cũng tìm được tên trang trong menu của bạn và vài lệnh (Xuất file, Thêm child, Tạo listing, Nhập dữ liệu). Mũi tên để chọn, `Enter` để mở, `Esc` để đóng.

<p align="center">
  <img src="images/console/ui8-menu-owner-light.png" alt="Trang Việc cần làm của chủ sở hữu: menu ngắn gồm nút Tìm nhanh, Bảng điều hành, Việc cần làm, Hàng đợi duyệt kèm số đang chờ, Kho, Thay đổi chưa xuất, Hồ sơ rule, Cài đặt project và mục Thêm đang đóng.">
</p>
<p align="center">
  <img src="images/console/ui8-menu-seller-dark.png" alt="Chế độ tối, vai trò seller: menu chỉ có Việc cần làm kèm số nhóm, Kho, Thay đổi chưa xuất và mục Thêm; cuối trang là lựa chọn trang mở đầu.">
</p>
<p align="center">
  <img src="images/console/ui8-menu-more-open-light.png" alt="Mục Thêm đang mở, liệt kê các trang còn lại người dùng được mở; phía trên là Hàng đợi duyệt có một bộ.">
</p>
<p align="center">
  <img src="images/console/ui8-palette-light.png" alt="Hộp Tìm nhanh đang tìm PERF-BIG: tám kết quả, dòng đầu là bộ, các dòng sau là child kèm parent SKU, dưới cùng là hướng dẫn phím.">
</p>
<p align="center">
  <img src="images/console/ui8-error-light.png" alt="Trang lỗi: Không mở được trang này, một câu nói cách xử lý, nút Thử lại và Về trang đầu.">
</p>

## 25. Chế độ làm việc phẳng (FLAT-1)

Seller không cần duyệt: ai viết thì tự đưa listing tới "Sẵn sàng xuất", và content của một project là của chung project. Ví dụ: A viết content, B thêm
biến thể sau. Rule và trademark vẫn là lớp bảo vệ: lỗi chặn vẫn không cho xuất, trừ khi người có quyền mở cổng kèm lý do. Mã duyệt (ADR-072) vẫn giữ;
mặc định `review.required` trong mã **không đổi**.

**Bật cho một project, theo thứ tự:**

1. **Tắt duyệt ở trang cài đặt project** (Cài đặt project → project → bỏ chọn "Phải duyệt trước khi xuất" → Lưu cài đặt). Không sửa thẳng trong
   database: lưu cài đặt mới chạy phần dọn các bộ đang dở. Bộ đang chờ duyệt hoặc bị trả về sửa quay về Nháp; lượt duyệt đang chờ được rút và người
   duyệt nhận thông báo. Bộ đã duyệt chuyển thành "Sẵn sàng xuất", và cổng kiểm lại khi xuất.
2. **`LISTING_GUARD_WORKSPACE_MEMBER_EDIT_SCOPE=all`** (biến của bản triển khai, áp cho mọi project). Seller sửa được mọi listing của các project
   mình là thành viên, kể cả thêm biến thể vào bộ do người khác phụ trách. Người ở project khác vẫn không thấy và không sửa được.
3. **"Ai được xuất listing" = "Mọi seller của project"** (`export.permission=ANY_SELLER`) ở cùng trang cài đặt.

**Giao diện.**
- Khi không project nào người xem thấy còn bật duyệt:
  - menu "Hàng đợi duyệt", thông báo duyệt, nút "Gửi duyệt" và bộ lọc trạng thái duyệt tự ẩn;
  - bảng điều hành ẩn các ô chờ duyệt (số bộ, trung vị, lâu nhất), các ô gửi/duyệt/trả về, biểu đồ của chúng, và các ô trạng thái "Chờ duyệt" và
    "Đã duyệt" khi không có bộ nào.
- Trang listing và trang bộ ghi **"Sửa lần cuối: email · giờ"**, lấy từ lịch sử. Mỗi trang thêm một câu SQL, vẫn trong ngân sách ADR-065.

**Chưa làm.**
- Phạm vi sửa theo từng project.
- Bảng tổng quan và bảng theo người của bảng điều hành vẫn còn các cột về duyệt.
- REVIEWER trong một project tắt duyệt chỉ còn quyền xem.

## 26. Cảnh báo trademark theo project (ADR-077)

Mỗi sáng mỗi người biết listing nào của mình vừa bị nhãn mới chạm tới. Phần lõi: bản ghi cảnh báo, người nhận, lịch gửi, cảnh báo nhóm, nhắc quá hạn,
báo nhầm. **Chưa có màn hình Cảnh báo** (UI-3): trạng thái cảnh báo hiện đi qua service; listing và Kho hiển thị như trước.

### 26.1 Bật và các cờ

Cần kho, Console, rà nền và projects đang bật. Bật `mode=project` mà projects tắt thì ứng dụng không khởi động.

| Biến (`LISTING_GUARD_WORKSPACE_ALERTS_…`) | Mặc định | Nghĩa |
| --- | --- | --- |
| `MODE` | `legacy` | `legacy`: email của ADR-061/066 như cũ. `project`: mục này. Đặt lại `legacy` rồi khởi động lại là rollback; bảng V72 nằm yên |
| `EMAIL_ENABLED` | `false` | công tắc chung của email, dùng cho cả hai chế độ. Tắt thì cảnh báo vẫn được ghi |
| `EMAIL_DAILY_CAP` | `3` | số email mỗi người một ngày (theo múi giờ console); quá trần thì phần còn lại vào bản tóm tắt |
| `INCLUDE_PENDING` | `false` | `true`: nhãn đang chờ cũng mở cảnh báo mức "Theo dõi", và được báo lại "Cần sửa ngay" khi được cấp |
| `GROUP_THRESHOLD` | `20` | một nhãn chạm **hơn** số này listing của một project trong một ngày thì gộp thành một cảnh báo nhóm |
| `DIGEST_CRON` | `0 0 8 * * *` | giờ bản tóm tắt, đọc theo `LISTING_GUARD_CONSOLE_TIME_ZONE` |
| `HOLIDAYS` | rỗng | ngày nghỉ `yyyy-MM-dd`, cách nhau dấu phẩy, không tính là ngày làm việc |
| `REMINDER_DAYS` / `OVERDUE_DAYS` | `2` / `5` | mở quá số ngày làm việc này thì nhắc LEAD một lần / vào "Quá hạn" của CCO |

Email viết bằng `LISTING_GUARD_CONSOLE_DEFAULT_LOCALE` (đặt `vi` để có tiếng Việt). Profile `dev` ghi email ra log, gồm địa chỉ người nhận và đoạn
trích: chỉ dùng với dữ liệu tổng hợp. Profile khác gửi bằng SMTP và log chỉ ghi id và số đếm.

### 26.2 Khi nào mở, đóng, báo lại

- Mở: lượt rà đánh dấu rủi ro mới (ADR-035) cho một cặp (nhãn hoặc mục watchlist, listing). Nhãn catalog phải là **REGISTERED**. Nhãn chuyển từ đang chờ
  sang đã cấp giữa hai version catalog cũng mở cảnh báo, với listing đã có từ trước và không đổi từ đó.
- "Đã xem" trên trang listing, hoặc sửa listing mà phát hiện vẫn còn: **Đang xử lý**.
- Lần kiểm lại không còn phát hiện: **Đã sửa** (người sửa lấy từ lịch sử). Nhãn hết hiệu lực mà listing không đổi: đóng bởi hệ thống,
  `resolution_note = mark_ended:catalog=<version>` (khi có ADR-079 sẽ là `mark_ended:lot=N`). Không phát hiện được vì phần trademark không chạy thì **không** đóng.
- Báo lại một cảnh báo đã đóng bằng báo nhầm hoặc chấp nhận: chỉ khi mức tăng.

### 26.3 Ai nhận gì

| Người | Nhận |
| --- | --- |
| Người phụ trách listing (SELLER hoặc LEAD của project, hoặc OWNER) | listing của mình |
| LEAD | mọi cảnh báo của project mình lead, nhóm theo seller; nhắc quá hạn; cảnh báo nhóm |
| OWNER (CCO) | tổng hợp **theo project**: số mới, số cần sửa ngay, số quá hạn, không trích listing; cảnh báo nhóm |
| ADMIN, REVIEWER, người ở project khác | không nhận (ADMIN chỉ nhận theo vai trò trong project) |
| Listing chưa có người phụ trách (hoặc người đó không còn trong project) | LEAD; không có LEAD thì OWNER |

- **Gửi ngay**: HIGH hoặc ERROR trên listing **đang bán** (`LIVE`), sau lượt rà, khi project không còn lượt rà đang chờ. Lưu listing không gửi gì.
- **Bản tóm tắt 08:00**: mọi thứ người đó **chưa nhận**, tối đa một bản mỗi ngày.
- Người đã tắt mail (trang Rà nền) không nhận email; bật lại thì nhận các cảnh báo còn mở.
- **Báo nhầm**: người thấy cảnh báo gửi yêu cầu; trong lúc chờ cảnh báo vẫn hiện và vẫn tính quá hạn. LEAD hoặc OWNER xác nhận thì bộ
  (nhãn, cụm từ, project) không báo lại; từ chối thì giữ nguyên.

`workspace purge` xoá và `workspace export` ghi (`alerts.json`) bốn bảng `workspace_alert*` của V72.

### 26.4 Demo: thêm một nhãn mới

`demo seed` (khi kho và projects bật) tạo thêm project hư cấu **Beta Demo**: `beta-lead@example.test`, `beta-seller@example.test`, tài khoản bán và ba
listing. Lệnh admin đưa một nhãn hư cấu vào **catalog DEMO**:

```text
demo catalog add-mark --mark=Vellumquist --status=registered|pending [--status-date=yyyy-MM-dd]
```

Lệnh tạo một version catalog DEMO mới và trỏ workspace demo vào đó; API đang chạy tự rà lại sau tối đa một chu kỳ so ngữ cảnh. Lệnh từ chối mọi client
không được đánh dấu demo và mọi catalog không phải DEMO; nó không đụng nhật ký activation. Các bước: [docs/demo.md](demo.md).

## 27. Ảnh mockup và design của listing (ADR-081 §1.4)

Cờ `listing-guard.workspace.assets.enabled` (mặc định `false`; cần workspace và console) cùng thư mục `listing-guard.workspace.assets.directory`. Bật thì mỗi
listing có trang ảnh `/console/workspace/listings/{id}/assets`: xem, thêm, xoá (Workbench §28 có liên kết "Ảnh" tới trang này; trang listing chưa có liên kết).
Ảnh do ứng dụng trả về, `no-store`, `nosniff`, không có địa chỉ công khai. Bảng `workspace_listing_asset` (V79).

- Nhận JPEG, PNG theo nội dung file, tối đa 10 MB và 25 megapixel (kiểm từ phần đầu file, không giải mã); tối đa 20 ảnh mỗi listing; cùng một ảnh cùng loại không lưu hai lần.
- Quyền như listing: thấy listing mới thấy ảnh, sửa được mới thêm và xoá. Không thấy là "không có".
- File nằm ở `<thư mục>/<client>/<listing>/<ảnh>`: không SKU, không tên file người dùng. Ảnh được giữ nguyên từng byte, **gồm cả metadata EXIF** của file gốc.
- Xoá ảnh: file bị xoá, dòng được đánh dấu đã xoá, chữ đã đọc bị bỏ. `workspace purge` xoá cả file; `workspace export` ghi `assets/` và `assets.json`. Client còn ảnh mà
  job `admin` không có thư mục thì purge và export **từ chối**, không xoá gì.
- **Ảnh không nằm trong `pg_dump`.** `deploy/oracle/backup.sh` gói thư mục thành `listing-guard-<giờ>.assets.tar` cạnh dump khi cờ đang `true`; `restore.sh` đổ lại khi thấy
  file đó cạnh dump (thư mục bị làm rỗng trước). Tắt cờ thì lượt sao lưu không gói ảnh cũ nữa. Hai script **chưa được chạy trên server thật**.
- Kho đối tượng (R2) làm sau (ADR-081, quyết định 4).

## 28. Workbench ba cột (ADR-081 §2)

Cờ `listing-guard.workspace.workbench.enabled` (mặc định `false`; cần workspace, console, rà nền và trang listing hợp nhất). Bật thì có màn
`/console/workbench/{id}`: danh sách SKU bên trái, ô soạn ở giữa, cổng và phát hiện bên phải. Dữ liệu lấy từ `WorkbenchScreen` (`api/app/workbench`).

Trên màn: đổi SKU không tải lại trang (đang có chữ chưa lưu thì hỏi); dừng gõ 600 ms thì kiểm chữ đang gõ và tô đoạn khớp sau ô; "Kiểm thử"; Lưu (Ctrl/Cmd+S);
người khác lưu trước thì 409 kèm bảng khác biệt, chữ đã gõ giữ nguyên; điền gợi ý đã kiểm vào ô (không tự lưu).

Khi kho ảnh (§27) bật, dưới các ô soạn có phần ảnh: xem ảnh, tải ảnh mới và đọc chữ, đọc lại ảnh đã có (`POST /console/workbench/{id}/ocr`). Chỉ phần ảnh và
nhóm "Chữ trên ảnh" được thay, chữ đang gõ giữ nguyên. Sidecar tắt thì ảnh vẫn được lưu, màn ghi "chưa bật". Test giữ ≤ 15 câu SQL cho một lượt đọc (sidecar giả).
**Chưa thử với sidecar thật.**

Bật cờ thì liên kết listing ở danh sách (kể cả dòng đơn của danh sách theo bộ), Việc cần làm (bằng chứng), tìm nhanh và Trước/Tiếp trỏ tới màn này
(`ListingLinks`). Trang listing cũ vẫn còn, đầu Workbench có "Trang chi tiết". Liên kết của luồng duyệt (ADR-072), thay đổi của bộ và e-mail vẫn tới trang cũ.

**Báo nhầm** (ADR-081 §2.8, ADR-077 §6): dưới mỗi phát hiện **đã lưu, đúng nội dung hiện tại** có "Báo nhầm". Kết quả kiểm chữ chưa lưu không có nút này; lưu
hoặc mở lại listing để thấy. Ai thấy listing cũng gửi được, và luôn thành góp ý "Báo nhầm" của người đó (ADR-068 §5). Khi `alerts.mode=project` và nhãn của phát
hiện đang có cảnh báo mở trên listing: cần lý do (tối đa 280 ký tự), thành yêu cầu chờ lead của project hoặc owner xác nhận hay từ chối; người gửi không tự trả
lời, kể cả khi là lead. Cảnh báo và cổng "sẵn sàng xuất" giữ nguyên trong lúc chờ; xác nhận chỉ đóng cảnh báo, không đổi kết quả rà hay cổng. Không có cảnh báo
mở thì chỉ ghi góp ý. Chưa có màn liệt kê các yêu cầu đang chờ: lead thấy khi mở listing.

Trên Compose: biến `LISTING_GUARD_WORKSPACE_WORKBENCH_ENABLED` (mặc định `false`). File mẫu demo bật; file mẫu pilot và production để tắt vì còn thiếu các
phần dưới đây. Tắt lại: đặt `false` rồi khởi động lại API, không đổi dữ liệu.

**Chưa có:** golden; test Playwright và axe; đo p95.

- `open` / `panes`: thanh đầu, các ô nhập theo trường chuẩn (cùng bộ dựng với trình sửa), chỗ cần tô trong từng ô, kết quả rà **đã lưu**, lý do chưa được "sẵn sàng
  xuất", lớp Nice, chữ đọc từ ảnh. Chưa rà thì ghi "chưa kiểm", không bao giờ là sạch. Không ghi gì, không tự rà. Không thấy listing thì 404.
- `sidebar`: parent hay child của bộ Amazon thì là các dòng của bộ; ngoài ra là listing cùng tài khoản theo bộ lọc của danh sách. Tối đa `sidebar-window` (25) trước
  và sau, listing đang mở luôn có.
- `live`: chạy bộ kiểm trên chữ chưa lưu, **không ghi gì**; tối đa `check-per-minute` (60) lượt mỗi người mỗi phút, cách nhau ít nhất `min-gap` (1 giây).
- `save`: lưu qua `ListingEditor` (khóa tài khoản, phiên bản, lịch sử).
- `read`: đọc chữ trên một ảnh khi bật OCR (ADR-082 §2), tối đa `ocr-per-minute` (5) ảnh mỗi người mỗi phút, mỗi lúc một ảnh. Chữ trong ảnh chỉ là gợi ý, không vào
  cổng hay cảnh báo.
- Số câu SQL đo qua HTTP (test): trang 10 (ngân sách 21), `panes` 9 (15), `sidebar` 6 (6), `live-check` 12 (**mục tiêu ADR là 10, chưa đạt**: đường kiểm dùng chung
  đọc watchlist ba lần). Có cảnh báo theo project, người xem là lead: trang 15, `panes` 14; gửi báo nhầm thành yêu cầu 13 (**mục tiêu ADR là 10, chưa đạt**: 3 câu
  của mọi yêu cầu, 4 đọc listing và phát hiện, 2 đọc cảnh báo, 1 ghi góp ý, 3 của `AlertActions.ask`).

## 29. Trùng nội bộ (ADR-082 §3)

Cờ `listing-guard.workspace.duplicates.enabled` (mặc định `false`; cần workspace). Cột và chỉ mục: migration **V80** (`content_embedding vector(384)`, HNSW
cosine). So **trong một client, cùng marketplace, theo quyền project**; listing giống ở nơi người xem không thấy chỉ thành một câu "có listing giống ở project khác".

- Có AI sidecar (`listing-guard.ai.sidecar.base-url`): worker nền lập vector; so theo nội dung từ ngưỡng `threshold` (0,78, **chưa được đo**, phụ thuộc model).
- Không có sidecar: chỉ tìm tiêu đề gần nguyên văn (pg_trgm ≥ 0,80), trạng thái ghi "chưa bật".
- **Không nói "không có trùng" khi chưa so đủ.** Chỉ là thông tin: không chặn cổng, không cảnh báo.
- Xem ở tab "Trùng nội bộ" của Workbench (§28; tải khi mở, test giữ ≤ 8 câu SQL) và `GET /app-api/listings/{id}/duplicates`.
- Quản trị: `workspace duplicates status|rebuild [--client=<id|tên>]`.
- Số đo thời gian truy vấn: [ocr-and-embedding-measurement.md](ocr-and-embedding-measurement.md). p95 của tab qua HTTP **chưa đo**.

## 30. Trạng thái file, gợi ý xử lý lỗi, chỉ ghi ô đã đổi (ADR-101)

### 30.1 Trạng thái file (**Xuất file → Trạng thái file**)

Mỗi file đã xuất (file hàng loạt, file gỡ, file quảng cáo) một dòng, mới nhất trước, tối đa 200: thời điểm, người, tài khoản, loại, số dòng, trạng thái. Lọc theo tài khoản, loại, trạng thái. Trạng thái **suy ra, không ai nhập tay**:

| Trạng thái | Khi nào |
| --- | --- |
| **Đã xuất, chờ kết quả Amazon** | chưa gắn Processing Report (hoặc file kết quả quảng cáo) |
| **Hoàn tất** | report mới nhất của file không có dòng `ERROR` |
| **Có lỗi (n)** | report mới nhất có n dòng `ERROR`; bấm để mở report hoặc kết quả đã lưu |

Khi tải Processing Report, chọn **lần xuất mà report thuộc về** (mặc định là lần xuất gần nhất trước đó). Nhật ký xuất vẫn chỉ có số lượng, không có SKU. Trạng thái chỉ nói điều đã được tải vào Listing Guard, không phải điều Amazon đã làm.

### 30.2 Gợi ý xử lý lỗi (**Cài đặt → Gợi ý xử lý lỗi**)

Lead (project của mình) và ADMIN/OWNER (mọi project và cả công ty) thêm, sửa, xoá gợi ý: nguồn (Processing Report hoặc kết quả quảng cáo), **mã lỗi** (bắt buộc), "message chứa" (tuỳ chọn), gợi ý tiếng Việt. Từ một dòng report hoặc kết quả có nút
**Thêm gợi ý cho mã lỗi này**. Gợi ý luôn đứng **cạnh message gốc của Amazon**, không thay message. Hệ thống không cài sẵn gợi ý nào: chỉ nhập từ ca thật, và đừng dán dữ liệu người mua. Gợi ý của project thắng gợi ý cả công ty.
`workspace export` ghi `error-hints.json`; `workspace purge` xoá bảng `workspace_error_hint`.

### 30.3 Chỉ ghi ô đã đổi

Ở hộp xuất theo bộ (§19.4), phạm vi **mới hoặc đã đổi**, loại file hàng loạt, khi danh sách của cột thao tác trong template có giá trị cập nhật một phần: đánh dấu **Chỉ ghi ô đã đổi**. Mỗi dòng ghi cột khóa (SKU, parent SKU, parent/child,
variation theme, loại sản phẩm, thao tác), cột mà *Data Definitions* ghi là bắt buộc, và ô khác với **bản lúc xuất**; ô khác để trống. Dòng chưa từng xuất được ghi đủ. Mất bản lúc xuất trong lịch sử thì ghi đủ dòng và bản xem trước nêu SKU.
Ô đã xoá trắng vẫn để trống nên Amazon giữ giá trị cũ; bản xem trước đếm các ô này. **Chưa xác minh bằng một lần tải lên thật**: kiểm bằng §19.7 và một lần tải thử trước khi dựa vào.

## 31. Nhập sheet theo dõi listing

Dùng khi công ty đang theo dõi listing bằng một sheet riêng (Excel hoặc Google Sheet tải về `.xlsx` hoặc `.csv`), không biết trước tên cột. Đây không phải file
flat của Amazon (mục 5). Cần quyền nhập như mục 5. Mở **Nhập file → Nhập sheet theo dõi** (`/app/import/tracking`).

1. Tải file. Hệ thống đoán sheet và dòng tiêu đề cột; sửa được.
2. Chọn mỗi cột đưa vào đâu: SKU (bắt buộc), tài khoản hoặc cửa hàng, ASIN, người phụ trách, tiêu đề, loại sản phẩm, trạng thái listing, trạng thái trên sàn,
   link hoặc mã design, ghi chú, ngày đăng. Cột không chọn bị bỏ qua và được liệt kê. Không có cột tài khoản thì chọn một tài khoản cho cả file.
3. Với cột trạng thái và trạng thái trên sàn, chọn ý nghĩa của từng giá trị (tối đa 50) hoặc **Bỏ qua**.
4. **Xem trước**: số dòng mới, cập nhật, không đổi, không ghi, và lý do từng dòng. Chưa có gì được ghi.
5. **Ghi vào kho**.

Quy tắc:

- Một listing là (tài khoản, SKU). Nhập lại cùng sheet không tạo trùng. Ô trống không xoá giá trị đã có.
- Lựa chọn cột và giá trị được lưu theo project và được gợi ý lại lần sau.
- Listing đã có: chỉ cập nhật người phụ trách, ASIN, trạng thái trên sàn, design, ghi chú, ngày đăng. Tiêu đề và loại sản phẩm chỉ ghi khi đánh dấu
  **Cập nhật nội dung**. Trạng thái listing (quy trình) chỉ đặt cho listing mới.
- Listing chỉ thành **Đang đăng** khi một giá trị được bạn gán như vậy. Project bật duyệt: listing mới chỉ có thể là Nháp, Đã xuất hoặc Đang bán; giá trị khác ghi là Nháp
  và có cảnh báo.
- Người phụ trách khớp theo email, hoặc theo tên hiển thị khi chỉ một người có tên đó. Tên không khớp được liệt kê, không tạo người mới.
- Tài khoản và người phụ trách trong ô gộp dọc áp cho mọi dòng của ô gộp; cột khác không tự điền.
- Ngày viết `dd/mm/yyyy` hoặc `yyyy-mm-dd`. Nếu cả cột chỉ đọc được theo tháng trước ngày thì đọc như vậy.
- Tài khoản Amazon chưa có template: listing mới dùng một template tối thiểu (SKU, tiêu đề, loại sản phẩm). Nó không xuất được thành file Amazon thật;
  tải template của Amazon (mục 4) trước khi cần xuất.
- Thay đổi vào lịch sử như một lần nhập, và rà nền chạy như nhập file. Người phụ trách, ASIN, design, ghi chú, ngày đăng không có bản lịch sử riêng.
- Design, ghi chú, ngày đăng hiện ở khối **Theo dõi** của trang listing.
