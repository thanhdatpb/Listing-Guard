# Checklist dựng pilot cho seller (dành cho lead)

Làm theo thứ tự. Mỗi bước có cách kiểm tra; đừng sang bước sau khi bước trước chưa đạt. Quyết định thiết kế: [ADR-053](adr/ADR-053-pilot-onboarding-kit.md).

**1. Deploy.** Sao chép [`deploy/env.pilot.example`](../deploy/env.pilot.example) thành `.env.pilot`, `chmod 600`, điền placeholder, rồi chạy Compose theo
[deploy-oracle.md mục 11](deploy-oracle.md). Kiểm tra: `/health` trả `UP`, đăng nhập Cloudflare Access thấy nhãn **Pilot**, ngôn ngữ tiếng Việt.

**2. Đo và ghim catalog.** Trên image `0.11.0`, chạy [runbook kích hoạt catalog](catalog-activation-runbook.md)
để convert, import và chạy cổng 47 ca trên catalog thật với hai ruleset. **Trạng thái hiện tại: chưa đo.** Sau khi đạt cổng,
ghi lại phiên bản đầy đủ (gồm digest), ghim vào `TRADEMARK_CATALOG_VERSION` và tạo lại `api`. Giữ
`LISTING_GUARD_TRADEMARK_RULESET=classpath:rulesets/trademark-risk-2026-12.yaml`. Kiểm tra lại sau bước 5.

**3. Nhập account.** Soạn `accounts.csv` từ [`docs/samples/accounts-template.csv`](samples/accounts-template.csv) (cột `email`, `role`, `display_name`, `client`; một ADMIN cho lead,
còn lại MEMBER). Chạy thử trước, rồi chạy thật:

```bash
docker compose --env-file .env.pilot -p listing-guard-pilot --profile prod --profile admin run --rm \
  -v "$PWD/accounts.csv:/data/accounts.csv:ro" admin account import /data/accounts.csv --create-clients --dry-run
# đọc kết quả; khi không còn "Problem", bỏ --dry-run để ghi
```

Lệnh không gửi email. Nó in danh sách email: **dán danh sách đó vào `LISTING_GUARD_CONSOLE_ACCESS_ALLOWED_EMAILS`** (và vào chính sách Allow của Cloudflare Access), rồi tạo lại `api`.
Chạy lại cùng file không tạo bản sao; đổi vai trò trong file thì lần chạy sau cập nhật vai trò. `display_name` chỉ để bạn ghi chú, không được lưu.

**4. Nhập watchlist.** Điền [`docs/samples/watchlist-template.csv`](samples/watchlist-template.csv) theo [hướng dẫn](pilot-watchlist-guide.md): tên đội, biệt danh, slogan, nhãn từng bị claim.
Đăng nhập bằng ADMIN, mở **Watchlist → Nhập từ Sheet**, đọc bảng xem trước, xác nhận.

**5. Mở trang Sẵn sàng.** Đăng nhập bằng ADMIN, mở **Quản lý → Sẵn sàng**. Mục tiêu là **mọi dòng Đạt**. Mỗi dòng Thiếu có một dòng *Cách làm* ngay bên cạnh.
Catalog phải có tier và wordlist, ruleset là `trademark-risk-2026-12`, watchlist có ít nhất một mục đang bật, có ADMIN và MEMBER đều được phép đăng nhập, phạm vi kiểm mặc định là nội dung,
các cờ AI tắt.

![Trang Sẵn sàng khi mọi mục đã đạt](images/pilot-readiness.png)

**5b. Bật chế độ workspace (khi seller làm listing trong kho, không qua Sheet).** [`deploy/env.pilot.example`](../deploy/env.pilot.example) đã có `LISTING_GUARD_CONSOLE_MODE=workspace`; chế độ này chỉ có hiệu lực khi
`LISTING_GUARD_WORKSPACE_ENABLED=true` (và đặt `LISTING_GUARD_MULTIPART_MAX_FILE_SIZE=25MB`, `LISTING_GUARD_MULTIPART_MAX_REQUEST_SIZE=60MB`, xem [workspace.md mục 2](workspace.md#2-bật-tính-năng)); nếu kho tắt, console giữ `classic` và log một cảnh báo lúc
khởi động. Tạo lại `api`. Kiểm tra: đăng nhập bằng ADMIN thấy menu bắt đầu bằng **Kho listing** (Listing, Tạo mới, Xuất file), **Công cụ → Kiểm nhanh**, và **không** có *Kiểm tra hàng loạt*, *Sửa listing*, *Lịch sử*, *Rà định kỳ*
(mở `/console/bulk` trả 404); đăng nhập bằng MEMBER không thấy **Nhập dữ liệu** và **Quản lý**. Muốn giữ lại bốn công cụ Sheet: `LISTING_GUARD_CONSOLE_SHEET_TOOLS=true`; muốn cho thành viên nhập dữ liệu:
`LISTING_GUARD_WORKSPACE_IMPORT_ROLES=ADMIN,MEMBER`. Chi tiết: [workspace.md mục 14](workspace.md#14-chế-độ-console-workspace-adr-064). Không dùng kho thì để `classic`.

**5c. Dựng project cho HappyC (khi bật project, [ADR-066](adr/ADR-066-projects-brands-and-project-roles.md)).** Làm sau 5b; chi tiết ở [workspace.md mục 15](workspace.md#15-project-brand-và-vai-trò-adr-066).
HappyC có bốn project: **Happy, Creative, Global, Pilot Website** (và sẽ thêm).

1. **Bật cờ.** Đặt `LISTING_GUARD_WORKSPACE_PROJECTS_ENABLED=true` và `LISTING_GUARD_WORKSPACE_IMPORT_ROLES=ADMIN,MEMBER` (để SELLER và LEAD nhập file), tạo lại `api`. Lần khởi động đầu, mọi tài khoản bán hiện có vào project
   **Mặc định**, mọi MEMBER thành SELLER của project đó, mỗi chữ brand cũ thành một brand. Kiểm tra: đăng nhập ADMIN, mở **Quản lý → Project** thấy "Mặc định" kèm số tài khoản và số người.
2. **Gán CCO là OWNER.** `docker compose ... admin account role <email-cco> OWNER`. Kiểm tra: đăng nhập bằng CCO thấy bộ chọn có **Tất cả project**, menu có **Project**, **Thành viên project**, **Brand**.
3. **Tạo project, brand và gán người từ một file.** Soạn `projects.csv` từ [`docs/samples/projects-template.csv`](samples/projects-template.csv) (cột `project`, `project_code`, `brand`, `brand_code`, `email`, `role`): bốn project; mỗi project các brand;
   mỗi lead là `LEAD`, seller là `SELLER`, người chỉ góp ý là `REVIEWER`. **Người trong file phải có sẵn tài khoản console** (bước 3 ở trên). Chạy thử rồi chạy thật:

   ```bash
   docker compose --env-file .env.pilot -p listing-guard-pilot --profile prod --profile admin run --rm \
     -v "$PWD/projects.csv:/data/projects.csv:ro" admin project import /data/projects.csv --client=<tên-client> --dry-run
   # đọc kết quả; khi không còn "Problem", bỏ --dry-run để ghi;  admin project list --client=<tên-client> để xem lại
   ```

   Hai project chưa có lead do CCO quản lý trực tiếp: không có dòng `LEAD` cho chúng, CCO (OWNER) làm việc của lead ở đó. Kiểm tra: **Project** liệt kê đủ bốn project với số brand và số người.
4. **Đưa tài khoản bán về đúng project và gán brand.** Mỗi tài khoản **Amazon** có đúng **một** brand: mở **Tài khoản và template**, đổi project và brand của từng tài khoản (OWNER hoặc ADMIN đổi được project, và brand của project cũ không đi theo nên tài khoản Amazon đó cần được gán lại brand ở trang **Brand**; lead chỉ gán brand
   trong project của mình). Trang **Brand** liệt kê tài khoản Amazon còn thiếu brand. Kiểm tra: dòng "Còn N tài khoản Amazon chưa có brand" biến mất.
5. **Thêm người sau này.** Thêm email vào **chính sách Allow của Cloudflare Access** (và `LISTING_GUARD_CONSOLE_ACCESS_ALLOWED_EMAILS` nếu dùng danh sách riêng), chạy `account import`, rồi thêm vào project ở trang **Thành viên
   project**. Người nghỉ việc: **Chuyển listing** sang người khác (có xem trước), rồi gỡ khỏi project và khỏi chính sách Allow.
6. **Watchlist.** Mục dùng chung cho cả client vẫn ở **Watchlist → Cả client** (ADMIN, OWNER). Mục chỉ cho một project: chọn project ở bộ chọn của trang Watchlist (lead của project, OWNER hoặc ADMIN). Đổi watchlist một project chỉ
   rà lại tài khoản của project đó.
7. **Kiểm tra cách ly.** Đăng nhập bằng một seller của Happy: danh sách, tìm kiếm và Xuất chỉ có listing của Happy; mở listing của Global ra 404.

**6. Gửi hướng dẫn cho seller.** Gửi [hướng dẫn một trang](pilot-seller-guide.md) và địa chỉ pilot. Nhắc seller ba điều: bảng chỉ cần cột `SKU`, `Title`, `Description`, `Tags` (kiểm nội dung);
**Đạt (nội dung)** chưa phải sẵn sàng đăng; liên kết **Giải thích kết quả** ở trang kết quả nói rõ ý nghĩa và lời miễn trừ.

Sau đó: mỗi tuần mở **Thống kê → Báo cáo pilot**; khi kết thúc, xuất báo cáo cuối và gỡ quyền Access (deploy-oracle.md mục 11).
