# Gói triển khai cho HappyC (bản chạy chính thức, một bản cài riêng)

Tài liệu này dựa trên [deploy-vps.md](deploy-vps.md) (Ubuntu 24.04, Docker Compose, Cloudflare Tunnel + Access) và chỉ ghi
**phần khác** cho bản chạy chính thức của HappyC, khách đầu tiên của Listing Guard theo mô hình một bản cài riêng cho mỗi khách
([ADR-091](adr/ADR-091-proprietary-license-and-per-customer-deployment.md)). Cấu hình mẫu: [`.env.happyc.example`](../.env.happyc.example).

**Không có dữ liệu thật trong repo.** Mọi tên, email, domain, brand, tài khoản bán và listing dưới đây là ví dụ tổng hợp
(`example.com`, "Project A", "Brand A1"). Giá trị thật chỉ nằm trong `.env` trên máy chủ của HappyC. Việc cấp quyền sử dụng
cho HappyC do một thoả thuận riêng bằng văn bản quy định ([LICENSE](../LICENSE)); tài liệu này không thay thế thoả thuận đó.

Mục lục: [1. Máy](#1-cấu-hình-máy-đề-nghị) · [2. Repo private](#2-repo-private-deploy-key-chỉ-đọc-và-build-ngay-trên-vps) ·
[3. Tên miền, Cloudflare](#3-tên-miền-cloudflare-tunnel-và-access) · [4. Cờ .env](#4-cờ-env-bật-cho-happyc) ·
[5. Khởi tạo dữ liệu](#5-khởi-tạo-dữ-liệu) · [6. Smoke check](#6-smoke-check-backup-restore-rollback) ·
[7. Chuyển máy](#7-chuyển-từ-linode-demo-sang-vps-chính-thức) · [8. Dữ liệu của khách](#8-dữ-liệu-thuộc-về-khách) ·
[9. Việc còn thiếu](#9-lệnh-quản-trị-còn-thiếu-và-việc-chưa-đo)

## 1. Cấu hình máy đề nghị

Số đo có sẵn trong repo: bản demo chạy thật trên Ubuntu 24.04 amd64, 4 vCPU / 8 GB / 160 GB (API 2 GB + PostgreSQL 3 GB, còn
khoảng 5 GB trống khi rảnh; [deploy-vps.md](deploy-vps.md#1-máy-cần-mua)). Trademark check: trung bình 0,68 giây một listing,
p95 0,92 giây trên máy 8 GB. Danh sách 100.000 listing p95 phía server dưới 500 ms
([deploy-readiness.md](deploy-readiness.md)). OCR của ai-sidecar: RAM đỉnh 1,85 GiB trong container giới hạn 3 GB
([đo](ocr-and-embedding-measurement.md)).

| | Không có ai-sidecar (khuyên cho bắt đầu) | Có ai-sidecar (OCR, embedding) |
|---|---|---|
| CPU | 4 vCPU | 4 vCPU |
| RAM | **8 GB**: API 2g + PostgreSQL 3g, như bản demo | **16 GB**: API 4g + PostgreSQL 6g + sidecar 3g (ước lượng, chưa đo cả bộ) |
| Đĩa | **80 GB** tối thiểu, 160 GB thoải mái | 160 GB (thêm ảnh listing và image sidecar) |
| Ghi chú | Cột 8 GB đã chạy thật | Chưa chạy thật cả bộ; cờ AI tắt mặc định |

- **15–18 seller:** chưa đo với số seller đồng thời thật. Lượng tải ước tính là vài chục lượt kiểm mỗi phút vào giờ cao điểm,
  nhẹ hơn mức 20 `POST /api/v1/checks` đồng thời mà [deploy-readiness.md](deploy-readiness.md) gợi ý đo. **Việc cần làm trước khi
  mở cho cả nhóm:** đo 20 lượt đồng thời trên máy chính thức và ghi `docker stats --no-stream`.
- **Đĩa:** image khoảng 1,5 GB; mỗi version catalog Hugging Face khoảng 300 MB trong DB và trong mỗi dump. Backup cron giữ
  `BACKUP_RETENTION_COUNT` bản (7), `lg-update.sh` giữ thêm 5 bản trong `update/`: tính 12 dump cộng dữ liệu listing. Đặt cảnh
  báo khi đĩa trên 70%.
- **Firewall:** chỉ mở cổng 22. Cloudflared tự kết nối ra ngoài. Giới hạn SSH theo IP văn phòng nếu có thể.
- Ghi ngày hết hạn hợp đồng VPS vào lịch.

## 2. Repo private, deploy key chỉ đọc và build ngay trên VPS

Repo chuyển sang private (việc của chủ repo, ngoài code). VPS không dùng tài khoản GitHub của ai: dùng **deploy key chỉ đọc**.

```bash
# trên VPS, user deploy
ssh-keygen -t ed25519 -N '' -C 'listing-guard-vps-readonly' -f ~/.ssh/lg_deploy
cat ~/.ssh/lg_deploy.pub     # dán vào GitHub > repo > Settings > Deploy keys > Add. KHÔNG tick "Allow write access"
cat >> ~/.ssh/config <<'EOF'
Host github.com-lg
  HostName github.com
  User git
  IdentityFile ~/.ssh/lg_deploy
  IdentitiesOnly yes
EOF
chmod 600 ~/.ssh/config ~/.ssh/lg_deploy
ssh -T git@github.com-lg     # "Hi <repo>! You've successfully authenticated, but GitHub does not provide shell access."
git clone git@github.com-lg:<chủ-repo>/<tên-repo>.git ~/listing-guard && cd ~/listing-guard
```

- **Bootstrap lần đầu:** `scripts/vps/bootstrap.sh` chạy trước khi có user `deploy` và khoá. Chép nó từ máy của bạn
  (`scp scripts/vps/bootstrap.sh root@<IP>:/root/`) rồi `sudo bash /root/bootstrap.sh`, thay cho bước `git clone https` của
  [deploy-vps.md mục 2](deploy-vps.md#2-bootstrap) (đó là lệnh của repo public).
- **`lg-update.sh` fetch qua SSH:** script chạy `git fetch -q --prune --tags origin` trong repo; `origin` đã là địa chỉ SSH
  ở trên nên không cần đổi script. Một deploy key chỉ đọc đủ cho `fetch`, `checkout` và `merge --ff-only`.
- **Image build ngay trên VPS, không cần ghcr:** với `main`, `tag` hay `branch`, script thử `docker manifest inspect
  ghcr.io/...`; image private thì lệnh đó không có quyền, script **tự build từ source** (khoảng 1 phút 15 giây với 4 vCPU, cần
  RAM trống, xem [deploy-vps.md mục 5](deploy-vps.md#5-image-và-khởi-động)). **Không chạy `docker login ghcr.io` trên VPS.**
  Nếu một package ghcr còn public từ thời repo public, script có thể kéo image cũ trùng tag: đặt package private (ngoài code)
  trước khi chạy `lg-update.sh` lần đầu.
- **Tag phát hành:** `lg-update.sh tag v0.11.0`; CI không còn đẩy image ([ADR-091](adr/ADR-091-proprietary-license-and-per-customer-deployment.md)).
  Giữ repo sạch (`git status` trống) vì script từ chối chạy trên cây bẩn.
- **Thu hồi:** xoá deploy key trên GitHub và `rm ~/.ssh/lg_deploy*` khi dừng dịch vụ hay đổi máy.

## 3. Tên miền, Cloudflare Tunnel và Access

Làm theo [deploy-vps.md mục 6](deploy-vps.md#6-cloudflare). Phần riêng cho HappyC:

1. **Tên miền:** một hostname dành cho Listing Guard (ví dụ `listing.example.com`), tên miền nằm trong Cloudflare. Đặt
   `LISTING_GUARD_CONSOLE_BASE_URL` đúng hostname đó.
2. **Tunnel:** public hostname → HTTP `api:8080`. Token vào `TUNNEL_TOKEN` trong `.env`.
3. **Access app, policy Allow (email hoặc nhóm), một path: `/console/*`.** Không phủ `/app`, `/app/*` hay `/app-api/*`: trang đăng nhập ở `/` tải
   script và style từ `/app/assets/*` (Access ở đó làm `/` trắng), app tự đưa người chưa đăng nhập ở `/app/**` về `/`, và `/app-api` trả 401 khi không có phiên.
4. **Bypass `health`** cho uptime monitor (Include Everyone).
5. **Không đặt Access cho `/api/v1/*`** và không phủ Access lên cả hostname: MCP server và các tích hợp chỉ gửi `X-API-Key` (ADR-019).
   API tự trả 401 khi thiếu key. Không đặt `/login` sau Access.
6. **Đăng nhập hiện tại: One-time PIN qua email.** Đặt `LISTING_GUARD_CONSOLE_ACCESS_PROVIDER=email` (chỉ đổi chữ trên nút).
   Mỗi người cần cả ba thứ: email trong policy Access, email trong `LISTING_GUARD_CONSOLE_ACCESS_ALLOWED_EMAILS`, và một tài khoản
   console trong DB ([deploy-vps.md mục 8b](deploy-vps.md#8b-thêm-hoặc-xoá-tài-khoản)).

### Chuyển sang Google cho domain công ty (làm sau)

Chưa làm trong lần cài đầu. Khi sẵn sàng:

1. Zero Trust > Settings > Authentication > Login methods > **Add new > Google**; tạo OAuth client trong Google Cloud (loại Web,
   redirect `https://<team>.cloudflareaccess.com/cdn-cgi/access/callback`) và dán Client ID/Secret.
2. Trong Access app (cả ba path), bật Google, bỏ One-time PIN khi mọi người đã dùng được; đổi policy thành
   **Emails ending in `@<domain công ty>`** hoặc một nhóm Google.
3. `.env`: `LISTING_GUARD_CONSOLE_ACCESS_PROVIDER=google`, thêm domain vào `LISTING_GUARD_CONSOLE_ACCESS_ALLOWED_DOMAINS`.
   `LISTING_GUARD_CONSOLE_ACCESS_AUTO_CREATE` giữ `false`: mỗi người vẫn cần tài khoản console do ADMIN tạo.
4. Tạo lại API (`docker compose --profile prod up -d --no-deps api`), thử bằng cửa sổ ẩn danh với một tài khoản Google thật.
5. Tên hiển thị tài khoản lấy từ danh tính Access chưa có; hiện đặt bằng cột `display_name` của `account import` (V82).

## 4. Cờ .env bật cho HappyC

Chép [`.env.happyc.example`](../.env.happyc.example) thành `.env` (`chmod 600`, không commit) rồi thay mọi `PENDING`. Cờ chính:

| Cờ | Giá trị | Ghi chú |
|---|---|---|
| `LISTING_GUARD_APP_WEB_ENABLED` | `true` | Giao diện `/app` |
| `LISTING_GUARD_APP_NAV_ENABLED` | `true` | Menu theo vai |
| `LISTING_GUARD_APP_TRADEMARK_ENABLED` | `true` | Màn Trademark; cần catalog `READY` |
| `LISTING_GUARD_APP_QUICK_CHECK_ENABLED` | `true` | Kiểm nhanh listing (ADR-087) |
| `LISTING_GUARD_WORKSPACE_ALERTS_MODE` | `project` | Cảnh báo theo project |
| `LISTING_GUARD_CONSOLE_ACCESS_PROVIDER` | `email` (sau này `google`) | Chữ trên trang đăng nhập |
| `LISTING_GUARD_DEMO_ENABLED` | `false` | Bản chính thức không có dải demo |
| `LISTING_GUARD_LLM_ENABLED` | `false` | **Tắt mặc định.** Chỉ bật khi CCO của HappyC đồng ý bằng văn bản |
| `LISTING_GUARD_LLM_<NHÀ CUNG CẤP>_LISTING_TEXT_ALLOWED` | `false` | Chỉ đặt `true` sau khi đọc điều khoản nhà cung cấp **và** CCO đồng ý: tiêu đề, tag và phát hiện của listing sẽ đi ra ngoài |
| AI sidecar, OCR, embedding, ảnh | tắt | Bật riêng khi đã chọn máy 16 GB |

**Smoke key (OPS-1):**

```bash
docker compose --profile prod --profile admin run --rm admin client create smoke
docker compose --profile prod --profile admin run --rm admin key create smoke --label="smoke"   # khoá hiện một lần
install -m 600 /dev/null ~/.lg-smoke-key && nano ~/.lg-smoke-key    # dán khoá, một dòng; `lg-update.sh status` đọc file này
nano .env                                                           # LG_SMOKE_API_KEY=<cùng khoá>; smoke check sau mỗi lần cập nhật đọc biến này
```

Hai chỗ cùng một khoá vì `lg-update.sh status` đọc `~/.lg-smoke-key` còn `smoke-check.sh` đọc `LG_SMOKE_API_KEY` trong `.env`.
Client `smoke` ở gói FREE và tách khỏi client của HappyC (cache và hạn ngạch riêng, thu hồi riêng bằng `key revoke`).

## 5. Khởi tạo dữ liệu

Mô hình của HappyC: **nhiều project; mỗi project có nhiều brand và nhiều tài khoản bán; mỗi tài khoản Amazon gắn đúng một brand**
(shop Etsy có thể không có brand). Bật `LISTING_GUARD_WORKSPACE_PROJECTS_ENABLED=true` (đã có trong `.env.happyc.example`).
Chi tiết: [workspace.md mục 15](workspace.md#15-project-brand-và-vai-trò-adr-066). Mọi lệnh chạy từ `~/listing-guard`; các file CSV tạm
chứa email, xoá sau khi chạy.

```bash
# 1. Client duy nhất của bản cài, tên hiển thị hiện ở chân menu và ô chọn project
docker compose --profile prod --profile admin run --rm admin client create happyc
docker compose --profile prod --profile admin run --rm admin client display-name happyc "<tên hiển thị>"
docker compose --profile prod --profile admin run --rm admin plan set happyc SELLER     # chỉ cần khi LISTING_GUARD_PLANS_ENABLED=true

# 2. Người dùng cấp client: ADMIN (quản trị) và MEMBER (người dùng thường); cột display_name là tuỳ chọn
printf 'email,role,client,display_name\nadmin@example.com,ADMIN,happyc,Admin A\nlead-a@example.com,MEMBER,happyc,Lead A\nseller-a1@example.com,MEMBER,happyc,Seller A1\n' > /tmp/accounts.csv
docker compose --profile prod --profile admin run --rm -v /tmp/accounts.csv:/data/accounts.csv:ro admin account import /data/accounts.csv --dry-run
#    bỏ --dry-run để ghi

# 3. Project, brand và vai trò trong project: SELLER, LEAD, REVIEWER (mỗi dòng có thể chỉ có project, hoặc project + brand, hoặc project + người)
cat > /tmp/projects.csv <<'EOF'
project,project_code,brand,brand_code,email,role
Project A,PA,,,,
Project A,,Brand A1,A1,,
Project A,,Brand A2,A2,,
Project A,,,,lead-a@example.com,LEAD
Project A,,,,seller-a1@example.com,SELLER
Project B,PB,,,,
EOF
docker compose --profile prod --profile admin run --rm -v /tmp/projects.csv:/data/projects.csv:ro admin project import /data/projects.csv --client=happyc --dry-run
#    bỏ --dry-run để ghi
rm /tmp/accounts.csv /tmp/projects.csv
docker compose --profile prod up -d --no-deps api      # sau khi sửa LISTING_GUARD_CONSOLE_ACCESS_ALLOWED_EMAILS
```

4. **Tài khoản bán (Amazon, Etsy):** ADMIN hoặc LEAD tạo trong giao diện, **Kho listing → Tài khoản và template → Thêm tài khoản
   bán** (tên, sàn, project, brand, định dạng xuất). Chưa có lệnh dòng lệnh cho việc này ([mục 9](#9-lệnh-quản-trị-còn-thiếu-và-việc-chưa-đo)).
5. **Mời thành viên theo vai trò:**

| Người | Vai cấp client | Vai trong project | Làm được |
|---|---|---|---|
| Quản trị hệ thống | `ADMIN` | không bắt buộc | Cấu hình, catalog, khoá API, tạo project và người dùng. Không mặc nhiên sửa hay duyệt listing |
| Trưởng nhóm (lead) | `MEMBER` | `LEAD` | Điều hành project: thành viên, brand, tài khoản bán, template, xuất mọi listing |
| Seller | `MEMBER` | `SELLER` | Làm listing của mình, kiểm tra, xuất khi sẵn sàng |
| Người duyệt | `MEMBER` | `REVIEWER` | Duyệt |
| Người xem tổng quan | `OWNER` (`account role <email> OWNER`, nếu bản cài cho phép) | | Bảng điều hành mọi project |

6. Thêm email vào policy Allow của Cloudflare Access và vào `LISTING_GUARD_CONSOLE_ACCESS_ALLOWED_EMAILS`
   ([deploy-vps.md mục 8b](deploy-vps.md#8b-thêm-hoặc-xoá-tài-khoản)). Kiểm: `admin account list happyc`.
7. **Catalog trademark:** [deploy-vps.md mục 9](deploy-vps.md#9-catalog-trademark) và, trước khi cho nhân viên dùng thật,
   [chính sách từ thông thường (ADR-082)](deploy-vps.md#9a-danh-sách-từ-thông-thường-và-adr-082). Không có catalog thì
   trademark check trả `503`.

## 6. Smoke check, backup, restore, rollback

**Sau mỗi lần cài hay cập nhật:**

- [ ] `curl -fsS http://127.0.0.1:18080/health` trả `{"status":"UP"}`
- [ ] `~/lg-update.sh smoke` (tự chạy sau `/health` mỗi lần cập nhật và tự quay lui khi hỏng) có mọi bước "đạt"
- [ ] Từ ngoài: `/health` 200; `/console/` chưa đăng nhập chuyển sang trang Access; `/api/v1/capabilities` không key trả 401
- [ ] `/api/v1/capabilities` báo `trademarkCatalog READY`
- [ ] Đăng nhập cửa sổ ẩn danh bằng một email thật trong danh sách, mở `/app` và một listing

**Backup:**

- [ ] `crontab scripts/vps/backup.cron.example` (02:00 giờ máy, giữ 7 bản trong `backups/`)
- [ ] Chép một dump ra **ngoài VPS** mỗi tuần (máy khác hoặc kho lưu trữ của HappyC); dump nằm cùng đĩa với DB thì không phải backup
- [ ] Sau khi cài: chạy `./deploy/oracle/backup.sh` một lần, **restore thử** vào một máy tạm

**Restore** ([deploy-oracle.md mục 6](deploy-oracle.md#6-back-up-restore-and-update)): `docker compose --profile prod up -d postgres`,
rồi `./deploy/oracle/restore.sh backups/<file>.dump` (hỏi xác nhận, dừng API, `pg_restore --clean`, bật lại API).

**Rollback:** `~/lg-update.sh rollback`. Nếu DB đã chạy migration mới hơn bản đích, script liệt kê migration đó và hỏi có restore dump
`update/` phù hợp không. Khi nghi dữ liệu hỏng, chọn restore; khi chỉ lỗi giao diện, quay lui image là đủ.
`lg-update.sh` tự quay lui khi `/health` hoặc smoke check hỏng nhưng **không tự restore DB**.

## 7. Chuyển từ Linode demo sang VPS chính thức

Hạn: **trước 25/01/2027** (hết credit của Linode demo). Làm theo [deploy-vps.md mục 11](deploy-vps.md#11-chuyển-sang-máy-khác), với khác biệt của
repo private. Checklist từng bước:

- [ ] **Từ hôm nay đến 15/01/2027:** mua máy chính thức ([mục 1](#1-cấu-hình-máy-đề-nghị)), bootstrap, tạo deploy key, clone, `.env` mới
- [ ] **Hai máy cùng chạy:** máy mới dùng **tunnel và hostname thử** (không dùng token tunnel cũ), để kiểm tra không ảnh hưởng người đang dùng
- [ ] `docker build` cho commit sẽ chạy (hoặc `lg-update.sh main`), điền `LISTING_GUARD_VERSION`
- [ ] **Dữ liệu demo không chuyển:** bản demo có client `demo` và dữ liệu `@example.test`. Chỉ chuyển nếu bản demo đã chạy trên client thật; nếu không, khởi tạo mới theo [mục 5](#5-khởi-tạo-dữ-liệu)
- [ ] **Ngày chuyển (giờ thấp điểm):** thông báo cho seller; trên máy cũ `docker compose --profile prod stop api`, rồi `./deploy/oracle/backup.sh`
- [ ] `scp` dump sang máy mới; `docker compose --profile prod up -d postgres`; `./deploy/oracle/restore.sh backups/<file>.dump`
- [ ] Chép `~/lg-catalogs/` nếu muốn import lại catalog (catalog đã nằm trong dump)
- [ ] Kiểm tra trên loopback máy mới ([mục 6](#6-smoke-check-backup-restore-rollback)), rồi đổi tunnel: dùng lại token cũ trên máy mới và **dừng cloudflared ở máy cũ** (hai connector cùng chạy thì Cloudflare chia request cho cả hai); xoay token nếu máy cũ có thể bị lộ
- [ ] Kiểm tra từ ngoài; cài cron backup; chạy lại smoke key và `account list`
- [ ] **Giữ máy cũ ít nhất 7 ngày** (tắt, không xoá) và một dump ở chỗ khác, rồi mới xoá; gỡ deploy key của máy cũ khỏi GitHub nếu có
- [ ] Ghi ngày chuyển và địa chỉ máy mới vào sổ vận hành

## 8. Dữ liệu thuộc về khách

- **Của ai:** listing, tên brand, tài khoản bán, kết quả kiểm, người dùng và cấu hình do HappyC nhập là dữ liệu của HappyC.
  Tác giả không có bản sao nào trên máy của mình; bản cài chạy trên máy chủ của khách.
- **Lưu ở đâu:** trong PostgreSQL (volume Docker của máy chủ) và các dump trong `backups/` và `update/`; ảnh listing (nếu bật) trong
  volume `/data/assets`. Không có dữ liệu listing trong log ([CLAUDE.md](../CLAUDE.md)). Nội dung listing chỉ rời máy khi bật LLM
  hoặc embedding ngoài, vốn tắt mặc định ([mục 4](#4-cờ-env-bật-cho-happyc)).
- **Xuất trả khi ngừng dùng:** `docker compose --profile prod --profile admin run --rm admin workspace export --client=happyc --out=<thư mục>`
  ghi listing, kết quả kiểm và `projects.json` (project, brand, thành viên theo email, tài khoản, watchlist; không có text listing
  trong `projects.json`) ([workspace.md](workspace.md)). Cộng thêm một dump `pg_dump` đầy đủ trao cho HappyC.
- **Xoá khi chấm dứt:** `admin workspace purge --client=happyc` (chạy không có `--confirm` thì chỉ đếm và in mã xác nhận), rồi
  xoá các dump trong `backups/` và `update/`, volume Docker và máy chủ. Xoá deploy key và token tunnel.
- **Sau khi trả:** xác nhận bằng văn bản với HappyC rằng đã xoá, theo điều khoản của thoả thuận.

## 9. Lệnh quản trị còn thiếu và việc chưa đo

Chưa có lệnh dòng lệnh (không tự viết trong đợt này):

| Thiếu | Hiện làm bằng |
|---|---|
| Tạo tài khoản bán (Amazon, Etsy) và gắn brand | Giao diện **Tài khoản và template** (ADMIN hoặc LEAD) |
| Đổi tên client (slug) | SQL ([deploy-vps.md mục 8a](deploy-vps.md#8a-chuyển-từ-demo-sang-client-thật)); tên hiển thị đổi được bằng `client display-name` |
| Chuyển tài khoản console giữa các client | Xoá rồi tạo lại ([deploy-vps.md mục 8a](deploy-vps.md#8a-chuyển-từ-demo-sang-client-thật)) |
| Xoá tài khoản console | SQL `DELETE FROM account ...` ([deploy-vps.md mục 8b](deploy-vps.md#8b-thêm-hoặc-xoá-tài-khoản)) |
| Đổi vai trò trong project | `project import` với email đã có (người đã trong project nhận vai trò trong file); thành viên project cũng đổi được ở giao diện **Thành viên** |
| Xác thực Access theo nhóm Google | Chưa có; hiện theo danh sách email |
| Xuất toàn bộ dữ liệu một lệnh (DB và listing) | `workspace export` cộng `pg_dump` |

Chưa đo hoặc chưa xác minh: tải 15–18 seller đồng thời; máy 16 GB chạy cả ai-sidecar; kích thước image ai-sidecar (có model bên trong);
catalog thật trên dữ liệu của HappyC (số đo hiện có dùng catalog Hugging Face); Google làm nhà cung cấp đăng nhập của Access
(chỉ mới chạy One-time PIN).
