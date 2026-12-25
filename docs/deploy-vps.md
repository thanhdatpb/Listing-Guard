# Triển khai trên một VPS (Ubuntu 24.04, Cloudflare Tunnel + Access)

Tài liệu này đi từ một VPS trống tới một URL chạy được, bằng các file trong `scripts/vps/` và `.env.vps.example`. Đây là
cách bản demo đang chạy (2026-12: Ubuntu 24.04 amd64, 4 vCPU / 8 GB / 160 GB, Docker Compose, Cloudflare Tunnel, đăng nhập
console chỉ bằng Cloudflare Access). Phần nào [deploy-oracle.md](deploy-oracle.md) đã viết kỹ thì ở đây chỉ dẫn link;
khác biệt so với Oracle được ghi rõ.

| Đã chạy thật | Chưa thử |
|---|---|
| Ubuntu 24.04 amd64, 8 GB; build image tại máy; catalog Hugging Face; danh sách từ thông thường và ADR-082; seed demo; chuyển từ demo sang client thật; Access One-time PIN; lg-update.sh `main`, `rollback`, tự quay lui | arm64 bằng `scripts/vps/bootstrap.sh`; máy 4 GB và 16 GB (giá trị RAM trong `.env.vps.example` là ước lượng); `lg-update.sh branch`/`tag`; restore thật khi rollback qua migration |

Mục lục: [1. Máy](#1-máy-cần-mua) · [2. Bootstrap](#2-bootstrap) · [3. Clone](#3-clone-repo) · [4. .env](#4-tạo-env) ·
[5. Image và khởi động](#5-image-và-khởi-động) · [6. Cloudflare](#6-cloudflare) · [7. Kiểm tra](#7-kiểm-tra) ·
[8. Dữ liệu](#8-dữ-liệu-demo-hoặc-dữ-liệu-rỗng) · [9. Catalog trademark](#9-catalog-trademark) ·
[10. Backup, cập nhật](#10-backup-restore-và-cập-nhật) · [11. Chuyển máy](#11-chuyển-sang-máy-khác) · [12. Sự cố](#12-sự-cố-thường-gặp) ·
[13. Lỗi đã biết](#13-lỗi-đã-biết)

## 1. Máy cần mua

| | Tối thiểu | Đang dùng (khuyên) | Ghi chú |
|---|---|---|---|
| CPU | 2 vCPU | 4 vCPU | build image tại máy mất ~1 phút 15 giây với 4 vCPU |
| RAM | 4 GB | 8 GB | 8 GB: API 2 GB + PostgreSQL 3 GB, còn ~5 GB trống khi rảnh; đủ để build image và chạy `hf-convert` (3 GB) |
| Đĩa | 40 GB | 160 GB | image ~1,5 GB, mỗi version catalog HF ~300 MB trong DB và trong mỗi dump |
| OS | Ubuntu 24.04 LTS amd64 | | arm64: dùng [deploy/oracle/bootstrap.sh](../deploy/oracle/bootstrap.sh) hoặc `ALLOW_ARM64=1` (chưa thử) |

- Firewall của nhà cung cấp (Linode Cloud Firewall, Security Group...): **chỉ mở cổng 22 vào**. Không mở 80/443/8080:
  cloudflared tự kết nối ra ngoài. Không cần IP tĩnh riêng.
- Thêm khoá SSH công khai khi tạo máy (đăng nhập root bằng khoá).
- Một tên miền đã ở Cloudflare (trạng thái Active) và quyền vào Zero Trust (gói Free đủ).
- Ghi lại ngày hết hạn credit/hợp đồng của VPS: trước ngày đó làm [mục 11](#11-chuyển-sang-máy-khác).

## 2. Bootstrap

Đăng nhập bằng root (hoặc user có sudo) rồi chạy:

```bash
apt-get update && apt-get install -y git
git clone https://github.com/thanhdatpb/Listing-Guard.git /tmp/lg && cd /tmp/lg
sudo bash scripts/vps/bootstrap.sh            # tuỳ chọn: SWAP_SIZE=4G TIMEZONE=Asia/Ho_Chi_Minh DEPLOY_USER=deploy
```

[`scripts/vps/bootstrap.sh`](../scripts/vps/bootstrap.sh) chạy lại nhiều lần không hỏng. Script làm các việc sau:
- cập nhật Ubuntu, đặt timezone;
- cài Docker Engine + compose plugin từ repo chính thức của Docker, cùng git và tmux;
- tạo user `deploy` (sudo, nhóm docker) và chép khoá SSH của root sang;
- tạo swap 2 GB, bật unattended-upgrades, bật fail2ban cho sshd;
- cuối cùng siết SSH: `PasswordAuthentication no`, `KbdInteractiveAuthentication no`, `PermitRootLogin prohibit-password`.

**Không tự khoá mình:** script dừng nếu `deploy` chưa có khoá SSH. Trước khi reload sshd, script chạy `sshd -t` rồi yêu cầu
bạn mở **một cửa sổ SSH mới** bằng `deploy` (và chạy `sudo -v` trong đó). Chỉ khi gõ `ok` script mới reload; gõ khác thì
script gỡ cấu hình mới. Chưa đặt mật khẩu cho `deploy` thì `sudo` không dùng được: đặt bằng `passwd deploy` (với quyền root)
trước khi xác nhận.

Đăng nhập lại bằng `deploy` để nhóm docker có hiệu lực: `ssh deploy@<IP>`. Nên làm việc trong `tmux` (`tmux new -s lg`,
lần sau `tmux attach -t lg`) để một lệnh dài không chết khi SSH rớt.

## 3. Clone repo

```bash
cd ~ && git clone https://github.com/thanhdatpb/Listing-Guard.git listing-guard && cd listing-guard
sudo install -d -o 10001 -g 10001 -m 775 catalogs/raw    # job một lần trong image chạy với uid 10001
```

Repo private: tạo **deploy key read-only** (`ssh-keygen -t ed25519 -f ~/.ssh/lg_deploy`, dán `~/.ssh/lg_deploy.pub` vào
GitHub > Settings > Deploy keys, không tick write) rồi clone bằng `git@github.com:...`. Khác với Oracle (`/opt/listing-guard`,
thư mục do bootstrap tạo sẵn), ở đây repo nằm ở `~/listing-guard` và mọi lệnh chạy từ đó.

## 4. Tạo .env

```bash
cp .env.vps.example .env && chmod 600 .env
nano .env       # thay mọi PENDING; KHÔNG commit, không dán token vào dòng lệnh
```

[`.env.vps.example`](../.env.vps.example) có mọi biến bản demo dùng, kèm chú thích. Danh sách đầy đủ và mặc định nằm ở
[deploy/env.prod.example](../deploy/env.prod.example).

- **RAM:** chọn theo máy 4/8/16 GB (bảng trong file).
- **`LISTING_GUARD_CONSOLE_BULK_MAX_ROWS`:** 50 với 8 GB.
- **`TUNNEL_TOKEN`:** điền ở [mục 6](#6-cloudflare). Compose đọc đúng tên này, không phải `CLOUDFLARE_TUNNEL_TOKEN`.
- **Access AUD, team domain, `ALLOWED_EMAILS`:** điền sau khi tạo Access app ở [mục 6](#6-cloudflare).
- **Cờ tính năng:** workspace, projects, queue, dashboards, app.web, app.nav, trademark, Quick Check và workbench bật trong file demo; AI sidecar, OCR, embedding, LLM tắt. Compose mặc định tắt hai route Trademark và Quick Check.
- **Dải "DỮ LIỆU DEMO":** xem [mục 8](#8-dữ-liệu-demo-hoặc-dữ-liệu-rỗng). Không có cờ riêng cho dải này.

## 5. Image và khởi động

Compose chọn image `ghcr.io/thanhdatpb/listing-guard:${LISTING_GUARD_VERSION}`. **CI chỉ publish image khi có tag
`vX.Y.Z`** ([release-image.yml](../.github/workflows/release-image.yml): tag `X.Y.Z` và `latest`); commit trên `main` không có
image. Hai cách:

- **Bản release:** `LISTING_GUARD_VERSION=0.11.0` (ví dụ), rồi `docker compose --profile prod pull`.
- **`main` hoặc bản chưa release** (cách bản demo đang chạy): để [`scripts/vps/lg-update.sh`](../scripts/vps/lg-update.sh) build tại máy.
  Tag phải có dạng `X.Y.Z[-hậu tố]` (ADR-022), nếu không API dừng ngay lúc khởi động.

```bash
install -m 700 scripts/vps/lg-update.sh ~/lg-update.sh
# lần đầu: build image cho commit đang checkout rồi ghi tag vào .env
TAG=0.11.0-main.$(git rev-parse --short=8 HEAD)
docker build --build-arg LISTING_GUARD_RELEASE=$TAG -t ghcr.io/thanhdatpb/listing-guard:$TAG .
sed -i "s/^LISTING_GUARD_VERSION=.*/LISTING_GUARD_VERSION=$TAG/" .env

docker compose --profile prod up -d        # postgres, api, cloudflared; restart: unless-stopped
docker compose --profile prod ps           # api và postgres "healthy"
curl -fsS http://127.0.0.1:18080/health     # {"status":"UP"}
```

Từ lần sau, cập nhật bằng `~/lg-update.sh main` (xem [mục 10](#10-backup-restore-và-cập-nhật)). Chưa có tunnel thì bỏ
`docker-compose.prod.cloudflared.yml` khỏi `COMPOSE_FILE`; API vẫn chạy ở loopback.

## 6. Cloudflare

Giao diện 2026-12; nhãn có thể đổi. Chi tiết và lý do của từng quyết định nằm ở [deploy-oracle.md mục 5](deploy-oracle.md#5-configure-cloudflare-tunnel-and-access).

1. **Tên miền:** thêm vào Cloudflare, đổi nameserver ở nhà đăng ký, chờ trạng thái **Active**.
2. **Tunnel:** Zero Trust > Networking > Tunnels > Create a tunnel > Cloudflared. Chép token (chuỗi `eyJ...`) vào
   `TUNNEL_TOKEN` trong `.env`, rồi `docker compose --profile prod up -d cloudflared`. Log phải có `Registered tunnel connection`
   (`docker compose --profile prod logs --tail=30 cloudflared`).
3. **Public hostname (route):** trong tunnel > Public hostname > Add. Subdomain/Domain là tên miền của bạn, Path để trống,
   Service **HTTP** `api:8080` (tức `http://api:8080`, tên service trong mạng compose; không phải localhost, không phải 18080).
   Cloudflare tự tạo bản ghi DNS.
4. **Access cho console:** Zero Trust > Access controls > Applications > Add > **Self-hosted**: hostname của bạn, path
   **`/console/*`**. Policy **Allow**, Include **Emails** = danh sách người dùng. Login method **One-time PIN**. Lưu, rồi chép
   **AUD tag** và **team domain** (`https://<team>.cloudflareaccess.com`) vào `.env`, cùng `ALLOWED_EMAILS` trùng với policy.
   Sau đó `docker compose --profile prod up -d --no-deps api`.
   - Nhân viên mở **bare domain** để vào trang đăng nhập. Chỉ gắn Access vào `/console/*`; `/` và `/login` luôn public để hiện form, nhận link email và đăng xuất.
   - **Không đặt `/app/*` sau Access:** trang đăng nhập ở `/` tải script và style từ `/app/assets/*`, và app tự đưa người chưa đăng nhập ở `/app/**` về `/`.
     Nếu `/` hiện trang trắng, kiểm tra không có Access app nào phủ `/app/*`.
   - **Không đặt `/login` sau Access:** đó là nơi một danh tính bị từ chối đọc email đang dùng và đăng xuất. Với
     `LISTING_GUARD_CONSOLE_AUTH_MODE=BOTH`, đó còn là trang nhận link qua email.
5. **Bypass cho health:** app thứ hai, path `health`, policy **Bypass**, Include **Everyone**, để uptime monitor gọi `/health`.
6. **Không tạo Access app cho `/api/v1/*`** và không phủ Access lên cả hostname: MCP server và backend chỉ gửi `X-API-Key`
   (ADR-019). API tự trả 401 khi thiếu key.

### 6a. Bật đăng nhập email + mật khẩu (BOTH)

Mặc định VPS chạy `LISTING_GUARD_CONSOLE_AUTH_MODE=CLOUDFLARE_ACCESS`: chỉ có nút Google. Chế độ `BOTH` thêm form email + mật khẩu
vào cùng trang `/login`, nút Google vẫn đi qua Access (ADR-103, [ADR-108](adr/ADR-108-sign-in-hardening.md)).

1. **SMTP.** Link đặt mật khẩu gửi qua email, nên cần máy chủ thư. Các biến đã có trong `docker-compose.prod.yml`; điền vào `.env`
   (ví dụ Gmail với mật khẩu ứng dụng, bật xác minh 2 bước rồi tạo mật khẩu ứng dụng ở Tài khoản Google > Bảo mật > Mật khẩu ứng dụng):

   ```bash
   SPRING_MAIL_HOST=smtp.gmail.com
   SPRING_MAIL_PORT=587
   SPRING_MAIL_USERNAME=<địa chỉ gmail dùng để gửi>
   SPRING_MAIL_PASSWORD=<mật khẩu ứng dụng 16 ký tự, không phải mật khẩu đăng nhập Gmail>
   LISTING_GUARD_CONSOLE_MAIL_FROM=<địa chỉ gmail dùng để gửi>
   LISTING_GUARD_CONSOLE_BASE_URL=https://<tên miền của bạn>
   ```

   `LISTING_GUARD_CONSOLE_BASE_URL` là gốc của link trong thư; thiếu hoặc sai thì link trỏ nhầm chỗ. STARTTLS và xác thực SMTP đã bật sẵn.
2. **Bật chế độ.** Đặt `LISTING_GUARD_CONSOLE_AUTH_MODE=BOTH`, rồi `docker compose --profile prod up -d --no-deps api`.
3. **Access chỉ ở `/console/*`.** Một Access app `/console/*`, dành cho nút Google. **Không bao giờ đặt `/login` hay `/app/*` sau Access**:
   `/login` là trang nhận email + mật khẩu và link, và trang đăng nhập tải asset từ `/app/assets/*`. Nút Google luôn đi qua `/console/`, nên Access chỉ phủ `/console/*`.
4. **Người trong đội lấy mật khẩu đầu tiên thế nào.** Link chỉ được gửi cho email **đã có tài khoản**; nhập email chưa có tài khoản vẫn thấy
   cùng một trang nhưng không có thư và không tạo gì. Tài khoản có từ một trong hai đường: người đó đăng nhập bằng Google một lần (khi
   `LISTING_GUARD_CONSOLE_ACCESS_AUTO_CREATE=true`, họ thành MEMBER của client mặc định), hoặc bạn nhập tài khoản ([mục 8b](#8b-thêm-hoặc-xoá-tài-khoản)).
   Sau đó họ vào `/login` > **Quên mật khẩu?**, mở link trong thư (dùng một lần, 15 phút) và đặt mật khẩu. Đặt hoặc đổi mật khẩu sẽ
   đăng xuất các trình duyệt khác của chính tài khoản đó.
5. **Siết lại về sau.** Khi đã đủ tài khoản: đặt `LISTING_GUARD_CONSOLE_ACCESS_AUTO_CREATE=false` (Google không còn tự tạo tài khoản mới), giữ
   `LISTING_GUARD_CONSOLE_ACCESS_ALLOWED_EMAILS` đúng danh sách người được vào, và trong Cloudflare dùng policy Allow với **Emails** thay vì cả
   tên miền. Tạo lại API sau khi đổi `.env`.

Kiểm: mở `/login` ở cửa sổ ẩn danh phải thấy Email, Mật khẩu, "Quên mật khẩu?", nút Đăng nhập, dòng "hoặc" rồi nút Google viền trắng; mở thẳng
`/app` khi chưa đăng nhập phải ra trang này không có dòng lỗi.

## 7. Kiểm tra

Tạo một client riêng cho smoke check, tên `smoke`, rồi tạo key trên client đó (key in một lần; lưu vào `.env`, không gõ lên dòng lệnh):

```bash
docker compose --profile prod --profile admin run --rm admin client create smoke
docker compose --profile prod --profile admin run --rm admin key create smoke --label="smoke"
```

Client `smoke` mới tạo mặc định ở gói FREE (20 lần kiểm một tháng, chỉ pack
`listing-rules`, ADR-013) — đủ cho smoke check, vì smoke check chỉ gọi
`POST /api/v1/checks`. Không cần `plan set smoke FREE` vì đó đã là mặc định, và
không được hạ gói của `happyc` để lấy hạn ngạch cho smoke check.

Key này chỉ dùng để kiểm sau deploy, và thu hồi riêng được (`key revoke <keyId>`) mà không
đụng tới key hay hạn ngạch của `happyc`. Hạn chế: client riêng có cache riêng, nên lần kiểm
đầu tiên tốn 1 đơn vị; các lần sau gửi cùng một listing tổng hợp nên là cache hit và
không bị tính phí (ADR-013). Gói FREE không gồm pack `trademark-risk`, nên smoke check không
kiểm trademark — đúng như thiết kế, vì smoke check chỉ kiểm listing. Khi plans tắt (mặc định),
hạn ngạch không được áp dụng. Ghi key vào `.env` (file đã `chmod 600`):

```dotenv
LG_SMOKE_API_KEY=<key vừa in ra>
```

Chạy smoke check bằng script của repo ([scripts/vps/smoke-check.sh](../scripts/vps/smoke-check.sh),
OPS-1), một lần trên máy với cổng loopback, và một lần từ ngoài với `https://<hostname>`
(nếu chạy từ ngoài, đặt `LG_SMOKE_BASE` thành hostname đó):

```bash
~/lg-update.sh smoke            # chạy scripts/vps/smoke-check.sh trên bản đang chạy
# hoặc chạy thẳng từ repo:
cd ~/listing-guard && bash scripts/vps/smoke-check.sh
```

Script kiểm `/health`, `/api/v1/capabilities` (không key → 401, có key → 200), `/`
(200 trang đăng nhập, hoặc 302/303 cùng origin đến `/app/` nếu đã đăng nhập, đến `/console/` khi app tắt),
`/app/` (khi `LISTING_GUARD_APP_WEB_ENABLED=true`: 200, hoặc 302/303 cùng origin có đường dẫn đúng
`/`, `/login` hoặc `/console/login`). HTTP 404, 5xx hoặc redirect đến nơi khác làm probe thất bại. Script kiểm
đích mà không đi theo redirect và không in query của Location. Script cũng kiểm `/console/`
(200 hoặc 302), `POST /api/v1/checks`
với một listing tổng hợp (200 và có `rulesetVersion`), và Flyway trong DB bằng migration lớn
nhất của image. Nó in một bảng kết quả từng bước và trả mã khác 0 nếu có bước hỏng. Không có
`LG_SMOKE_API_KEY` thì các bước cần key được bỏ qua và ghi "bỏ qua". Từ OPS-1,
`lg-update.sh` cũng chạy smoke check này sau `/health` mỗi lần cập nhật, và quay lui khi nó hỏng
(xem [mục 10](#10-backup-restore-và-cập-nhật)).

Cài lại `~/lg-update.sh` từ repo sau khi cập nhật repo (script ở nhà chỉ là bản cài, repo mới là gốc):

```bash
cd ~/listing-guard && git pull
install -m 700 scripts/vps/lg-update.sh ~/lg-update.sh
```

Chạy [smoke test của deploy-readiness.md mục 5](deploy-readiness.md#5-smoke-test-after-deploy), một lần trên máy với
`BASE=http://127.0.0.1:18080` và một lần từ ngoài với `https://<hostname>`. Sau đó làm phần
[Check from outside](deploy-oracle.md#check-from-outside). Kết quả mong đợi:
- `/console/` chưa đăng nhập chuyển sang trang đăng nhập Access;
- `/health` trả 200;
- `/api/v1/*` trả 401 khi không có key, 200 khi có key.

Cuối cùng đăng nhập console trong cửa sổ ẩn danh bằng một email trong danh sách.

Tab Listing của Kiểm nhanh (ADR-087) dùng API cùng origin. Trên máy demo, `.env` cần:

```dotenv
LISTING_GUARD_APP_WEB_ENABLED=true
LISTING_GUARD_APP_NAV_ENABLED=true
LISTING_GUARD_APP_TRADEMARK_ENABLED=true
LISTING_GUARD_APP_QUICK_CHECK_ENABLED=true
LISTING_GUARD_WORKSPACE_ALERTS_MODE=project
```

Sau khi đăng nhập qua Cloudflare Access, dùng cookie jar của phiên đó để gọi cổng nội bộ (đổi `18080` nếu `API_PORT` khác):

```bash
BASE=http://127.0.0.1:18080
COOKIE_JAR=/tmp/lg-console-cookies.txt
CSRF=$(curl -fsS -b "$COOKIE_JAR" "$BASE/app-api/nav" | jq -r '.data.csrfToken')
curl -fsS -b "$COOKIE_JAR" -H "X-XSRF-TOKEN: $CSRF" -H 'Content-Type: application/json' \
  -d '{"marketplace":"ETSY","productType":"mug","data":"Title\tTags\nPlain linen cup\tlinen,cup"}' \
  "$BASE/app-api/check/listings/scan"
```

Lệnh không đăng nhập không hợp lệ: `/app-api/**` cần cùng cookie phiên và CSRF của Console. Không đưa cookie vào shell history hoặc chia sẻ nó.

## 8. Dữ liệu: demo hoặc dữ liệu rỗng

**Demo** (dữ liệu tổng hợp, tài khoản `@example.test`; [demo.md](demo.md#trên-máy-chủ)):

```bash
docker compose --profile prod --profile admin run --rm admin demo seed --weeks=6 --seed=42 --admin-email=demo-admin@example.test
```

Rồi cấp tài khoản cho người thật vào client `demo`, chạy `--dry-run` trước. Vai trò cấp client là `ADMIN` hoặc `MEMBER`;
`SELLER`, `LEAD`, `REVIEWER` là vai trò trong project ([workspace.md mục 15](workspace.md#15-project-brand-và-vai-trò-adr-066)):

```bash
cat > /tmp/accounts.csv <<'EOF'
email,role,client
admin@example.com,ADMIN,demo
seller1@example.com,MEMBER,demo
EOF
docker compose --profile prod --profile admin run --rm -v /tmp/accounts.csv:/data/accounts.csv:ro admin account import /data/accounts.csv --dry-run
#   bỏ --dry-run để chạy thật; rồi gán vai trò project:
cat > /tmp/projects.csv <<'EOF'
project,email,role
Beta Demo,seller1@example.com,SELLER
EOF
docker compose --profile prod --profile admin run --rm -v /tmp/projects.csv:/data/projects.csv:ro admin project import /data/projects.csv --client=demo
```

**Dải "DỮ LIỆU DEMO":** hiện ở mọi trang khi `LISTING_GUARD_DEMO_ENABLED=true` và client của người đăng nhập là client demo.
Không có cờ chỉ tắt dải. **Đặt cờ `false` khi tài khoản đang thuộc client demo thì mọi trang `/console` trả 404 cho họ.**
Muốn bỏ dải, chạy với dữ liệu thật: làm theo [8a](#8a-chuyển-từ-demo-sang-client-thật).

**Dữ liệu rỗng** (dùng thật): để `LISTING_GUARD_DEMO_ENABLED=false`, rồi tạo client và tài khoản bằng `account import ... --create-clients`
([deploy-oracle.md mục 11](deploy-oracle.md#11-chạy-pilot-cho-seller-project-global)).

### 8a. Chuyển từ demo sang client thật

Làm theo thứ tự, mỗi bước kiểm xong mới sang bước sau:

1. **Backup:** `./deploy/oracle/backup.sh` và `cp -p .env ~/env-backups/.env.bak-$(date +%Y%m%d%H%M)`.
2. **Client và project:**

   ```bash
   docker compose --profile prod --profile admin run --rm admin client create acme   # tên: chữ thường, số, _ và - (tối đa 32 ký tự)
   docker compose --profile prod --profile admin run --rm admin plan set acme SELLER
   printf 'project,project_code\nPilot,PT\n' > /tmp/projects.csv
   docker compose --profile prod --profile admin run --rm -v /tmp/projects.csv:/data/projects.csv:ro admin project import /data/projects.csv --client=acme
   ```

   Không có lệnh đổi tên client. Muốn đổi tên một client đã có thì dùng SQL, vẫn phải theo ràng buộc `^[a-z0-9][a-z0-9_-]{0,31}$`
   (`UPDATE client SET name='acme' WHERE name='pilot-test';`). Không đặt được tên có chữ hoa như `Acme`.
3. **Chuyển người từ client demo:** công cụ repo **không chuyển** tài khoản giữa các client (`account import` báo
   "this e-mail already belongs to another client"). Email là duy nhất trên toàn hệ thống, nên phải xoá ở client demo rồi tạo lại:

   ```sql
   -- trong psql (docker compose --profile prod exec postgres psql -U "$POSTGRES_USER" -d "$POSTGRES_DB")
   BEGIN;
   DELETE FROM account a USING client c WHERE c.id = a.client_id AND c.name = 'demo'
     AND a.email IN ('admin@example.com', 'seller1@example.com');
   COMMIT;
   ```

   Khoá ngoại tới `account` đều là `CASCADE` hoặc `SET NULL`: tuỳ chọn, thông báo và quyền project của họ ở client demo bị xoá theo;
   listing demo họ phụ trách thành "không có người phụ trách".
4. **Tạo lại tài khoản trong client mới** và gán vai trò project ([8b](#8b-thêm-hoặc-xoá-tài-khoản)).
5. **Tắt demo:** `LISTING_GUARD_DEMO_ENABLED=false` trong `.env`, rồi `docker compose --profile prod up -d --no-deps api`.
   Dải "DỮ LIỆU DEMO" biến mất; tài khoản còn lại trong client demo nhận 404 trên `/console`.

### 8b. Thêm hoặc xoá tài khoản

Một người vào được console khi có đủ **ba thứ**: email trong policy Allow của Access app `/console/*` trên Cloudflare, email trong
`LISTING_GUARD_CONSOLE_ACCESS_ALLOWED_EMAILS` (`.env`), và một tài khoản console trong DB. Thiếu một thứ là không vào được.

**Thêm:**

```bash
# 1. .env: nối email vào cuối LISTING_GUARD_CONSOLE_ACCESS_ALLOWED_EMAILS (cách nhau dấu phẩy, không khoảng trắng)
# 2. tài khoản cấp client: ADMIN (tạo tài khoản bán, template, nhập lần đầu) hoặc MEMBER
printf 'email,role,client\nlead@example.com,ADMIN,acme\nseller1@example.com,MEMBER,acme\n' > /tmp/accounts.csv
docker compose --profile prod --profile admin run --rm -v /tmp/accounts.csv:/data/accounts.csv:ro admin account import /data/accounts.csv --dry-run
#    bỏ --dry-run để ghi
# 3. vai trò trong project: LEAD, SELLER hoặc REVIEWER
printf 'project,email,role\nPilot,lead@example.com,LEAD\nPilot,seller1@example.com,SELLER\n' > /tmp/projects.csv
docker compose --profile prod --profile admin run --rm -v /tmp/projects.csv:/data/projects.csv:ro admin project import /data/projects.csv --client=acme
# 4. tạo lại API để đọc danh sách email mới
docker compose --profile prod up -d --no-deps api
```

Rồi thêm email vào policy Allow trên Cloudflare. Kiểm: `admin account list acme`, hoặc trong app ở **Quản trị → Mọi người**: bộ lọc "Chưa có project" là người vào được mà chưa thấy listing nào. Dùng **ADMIN** cho tác vụ quản trị và **OWNER** cho người theo dõi tổng quan project (xem [mục 13](#13-lỗi-đã-biết)).
Gmail bỏ qua phần `+...`: `<tên>+pilot@gmail.com` là một tài khoản riêng trong Listing Guard nhưng mã PIN của Access về hộp thư `<tên>@gmail.com`.

**Xoá:** gỡ email khỏi `.env` và policy Access, xoá tài khoản (`DELETE FROM account WHERE email = 'seller1@example.com';`, khoá ngoại như
ở 8a), rồi tạo lại API. Chỉ đổi vai trò: `admin account role <email> ADMIN|MEMBER`, có hiệu lực ở trang kế tiếp.

Xoá các file CSV tạm (`/tmp/accounts.csv`, `/tmp/projects.csv`) sau khi chạy: chúng chứa email.

Lệnh admin có thể **không tự thoát** sau khi in kết quả (ví dụ `Demo command completed.`). Thấy dòng kết quả thì `Ctrl+C`,
hoặc `docker ps --filter name=admin-run` rồi `docker stop <tên>`.

## 9. Catalog trademark

Không có catalog thì trademark check trả `503 trademark-not-configured`. Mọi việc của phần này nằm trong một script
([ADR-116](adr/ADR-116-server-setup-of-the-trademark-check.md)). Dán từng dòng; bước đã xong thì được bỏ qua. Trước khi sửa `.env`, script nói sẽ
làm gì và hỏi, chép `.env` ra chỗ khác, và đặt lại bản cũ nếu `/health` không đạt. Nó không in giá trị nào của `.env`.

```bash
cd ~/listing-guard
T=scripts/vps/trademark-setup.sh
bash $T status                                     # đang bật gì, có gì trong database (chỉ đọc)
bash $T words                                      # tải SCOWL, kiểm SHA-256, dựng và nạp danh sách từ thông thường
M=<yyyy-mm>                                        # SỬA dòng này trước khi dán: tháng của dữ liệu trong file
bash $T catalog catalogs/raw/hf-uspto-$M.jsonl          # nhập, in số nhãn và ngày nguồn, chưa dùng
bash $T catalog catalogs/raw/hf-uspto-$M.jsonl --pin    # dùng bản đó, nhớ bản cũ; về lại: bash $T catalog --back
bash $T noise on                                   # giảm nhiễu, tên nổi tiếng, nhãn dài (cần words trước)
bash $T designs on                                 # kiểm thiết kế và kho ảnh; không cần sidecar, không cần 12 GB RAM
bash $T preview on                                 # tab "Xem trước" của listing và kho ảnh; cũng không cần sidecar
bash $T takedowns on                               # thiết kế đã bị gỡ (cần designs on hoặc preview on trước, không cần sidecar)
bash $T pictures text                              # từ 8 GB RAM: AI sidecar chỉ đọc chữ trên ảnh, người gửi xác nhận chữ máy đọc; kèm mọi phần của designs on
bash $T pictures on                                # CHỈ khi máy có từ 12 GB RAM: AI sidecar đọc chữ và tìm vật thể trong ảnh, kèm mọi phần của designs on
bash $T logos on                                   # so ảnh với thư viện logo (cần pictures on trước)
bash $T check                                      # kiểm mọi phần đang bật; có lỗi thì trả mã 1
```

**Máy từ 8 đến dưới 12 GB RAM** không chạy được `pictures on`, nhưng chạy được `pictures text`: sidecar chỉ đọc chữ (trần 2 GB). Máy đọc chữ trên ảnh, người gửi thiết kế xem ảnh, gõ thêm chữ máy bỏ
sót hoặc đọc sai rồi xác nhận; vật thể, nhân vật và logo không được kiểm ([ADR-133](adr/ADR-133-reading-the-text-of-designs-on-an-8-gb-server.md)). Máy 8 GB nên đặt `POSTGRES_MEM_LIMIT=3g` như bảng ở mục 1.

**Máy dưới 8 GB RAM** thì dừng ở `takedowns on`. Kiểm thiết kế chạy được, nhưng máy không đọc ảnh, nên người gửi thiết kế phải:

1. gõ hết chữ trên ảnh rồi bấm xác nhận "Đây là tất cả chữ trên ảnh";
2. tự nhìn ảnh tìm logo, nhân vật và sản phẩm của người khác.

`check` nói đúng việc đó ở dòng `WARN  Kiểm thiết kế bật, không có AI sidecar`.

**Tắt từng phần.** `pictures off` chỉ tắt những gì cần sidecar: chữ và vật thể đọc từ ảnh, thư viện logo và chính sidecar; muốn có lại logo thì chạy `logos on` sau khi bật lại
`pictures`. `designs off`, `preview off` và `takedowns off` tắt đúng phần đó. Các phần dùng chung một kho ảnh: tắt một phần thì kho vẫn bật khi phần khác còn dùng, và script nói phần nào.
Ảnh và kết quả đã có luôn được giữ, bật lại là thấy. `designs on` và `preview on` cần menu của app; thiếu dòng nào trong `.env` thì script nói tên dòng đó, không đổi gì.

**Quay về bản cũ.** Trước khi quay về một bản chưa có `pictures text` (`lg-update.sh rollback`), chạy `pictures off`: bản cũ nạp mọi mô hình của sidecar, dưới trần 2 GB thì hết RAM.
Quay về một bản trước [ADR-136](adr/ADR-136-reading-more-text-from-designs.md) khi đang chạy `pictures text` cũng vậy: sidecar cũ cần hơn 1,5 GB với ảnh lớn. Chạy `pictures off`, lùi bản, rồi chạy lại `pictures text`.

Trong app, **Quản trị → Tổng quan** nói phần kiểm nào đang chạy, đang tắt hay có lỗi, và nhân viên phải tự làm gì khi một phần tắt. Khối **Chất lượng kiểm** ở đó nói tỉ lệ listing ở mỗi
mức, thời gian kiểm một listing, tỉ lệ "Báo nhầm" và nguyên nhân giữ lại nhiều listing nhất; `bash $T check` in cùng các tổng đó cho từng công ty, hơn một nửa "Cần sửa ngay" là dòng `WARN`
([ADR-132](adr/ADR-132-the-server-shows-how-well-the-check-does.md)). Cách dùng:
[kiểm thiết kế](design-check.md), [thiết kế đã bị gỡ](taken-down-designs.md), [thư viện logo](logo-gallery.md) (thư viện trống thì `logos on` chỉ báo và vẫn bật).

**Catalog mỗi tháng.** Nhập lại tháng đang dùng không đổi gì: cùng file thì script nói "Catalog này đã có sẵn trong database", thêm `--pin` thì
"Catalog này đang được dùng", `.env` giữ nguyên. File khác mà cùng tên thì bị từ chối. Muốn có dữ liệu mới thì làm trọn các bước dưới đây với tháng
mới: thư mục mới `catalogs/raw/hf-<yyyy-mm>`, tên file mới, nhập, rồi `--pin`. Lần đầu cũng làm như vậy. `bash $T status` cho biết bản đang dùng.

```bash
cd ~/listing-guard
T=scripts/vps/trademark-setup.sh
M=<yyyy-mm>                                        # SỬA: tháng của dữ liệu trong bản mới
D=catalogs/raw/hf-$M
REV=$(curl -fsSL --retry 3 https://huggingface.co/api/datasets/illeatmyhat/uspto-trademarks | python3 -c 'import json,sys; print(json.load(sys.stdin)["sha"])')
echo "REV=$REV"                                    # commit mới nhất của dataset, ghi lại số này
B=https://huggingface.co/datasets/illeatmyhat/uspto-trademarks/resolve/$REV
mkdir -p $D/profile && curl -fsSL --retry 3 "$B/profile/build_lineage.json" -o $D/profile/build_lineage.json
DAY=$(python3 -c 'import json,sys; print(json.load(open(sys.argv[1]))["data_current_through"])' $D/profile/build_lineage.json)
if [[ -n $REV && $DAY == $M-* ]]; then
  echo "Dữ liệu tới ngày $DAY, đúng tháng $M. Tải file lớn."
  for f in lookups/status_codes.csv lookups/_sources.json data/intl_class/data_0.parquet data/case_file/data_0.parquet; do
    mkdir -p "$D/$(dirname $f)" && curl -fL --retry 3 "$B/$f" -o "$D/$f" || { echo "DỪNG: tải $f lỗi."; break; }
  done
else echo "DỪNG: dữ liệu tới ngày '$DAY', không thuộc tháng $M. Chưa tải file lớn. Sửa M rồi làm lại từ đầu, hoặc đợi bản mới."; fi
docker compose --profile prod --profile tools run --rm --build hf-convert --input=hf-$M --output=hf-uspto-$M.jsonl \
  --distinctiveness=distinctiveness-2026-11        # tên của một bộ ngưỡng, không phải tháng: giữ nguyên
bash $T catalog catalogs/raw/hf-uspto-$M.jsonl          # nhập, in số nhãn và ngày nguồn, chưa dùng
bash $T catalog catalogs/raw/hf-uspto-$M.jsonl --pin    # dùng bản mới; về lại bản cũ: bash $T catalog --back
bash $T check
```

- Thấy `DỪNG` thì đừng chạy các dòng sau.
- `hf-convert` in `the conversion is INCOMPLETE` thì không nhập: đọc các dòng lý do nó in ra, tải lại rồi chuyển đổi lại. Lỡ dán tiếp cũng không sao: `catalog` đọc báo cáo cạnh file,
  từ chối và nói "Chưa đổi gì"; bản đang dùng giữ nguyên.
- `REV` là bản mới nhất lúc chạy. Đọc card ở [trang dataset](https://huggingface.co/datasets/illeatmyhat/uspto-trademarks) khi có bản mới: điều khoản có thể đổi.

Bản mới có thể có thêm file hoặc tên file khác: xem danh sách file ở trang dataset và [trademark-catalog.md](trademark-catalog.md#hugging-face-source-hf-convert).
Script lấy tên nguồn, giấy phép và ngày từ báo cáo mà `hf-convert` ghi cạnh file. File từ nguồn khác thì ghi rõ
`--source=`, `--url=`, `--license=` và `--source-date=`. Máy 8 GB convert được tại chỗ (64 giây); máy 4 GB thì convert ở máy khác.

**Đo trên thiết kế thật**, ngay trên máy chủ, chỉ in tổng số, không lưu gì:

```bash
bash scripts/vps/measure-designs.sh ~/designs ~/designs-labels.csv     # file nhãn không bắt buộc: "tên file,FIX|WATCH|OK"
```

Cần biết trước khi bật:

- **Giấy phép:** dataset card của `illeatmyhat/uspto-trademarks` ghi `license: other`, `license_name: us-government-work`
  ("United States government work — public domain"). Đây là bản dựng lại của bên thứ ba, chưa ai kiểm chứng điều khoản thay bạn. Đọc file `Copyright` của
  SCOWL trước khi nạp: phân phối lại phải kèm thông báo bản quyền.
- **Không giảm nhiễu thì gần như mọi listing ra `HIGH`** (20/20 khi đo với catalog HF). Những gì giảm nhiễu làm và không làm:
  [trademark-noise-reduction.md](trademark-noise-reduction.md).
- **Thời gian đo trên 8 GB, ruleset cũ:** trung bình 0,68 giây mỗi listing, p95 0,92 giây. Bản `12f` tra thêm cụm dài; chưa đo trên máy chủ.
- **Ảnh:** thiết kế và kết quả đo là của riêng bạn, đừng commit. Độ đúng trên thiết kế thật chưa ai biết; `measure-designs.sh` là để đo nó.

## 10. Backup, restore và cập nhật

- **Backup hằng ngày:** `crontab scripts/vps/backup.cron.example` (02:00 theo giờ máy, giữ `BACKUP_RETENTION_COUNT` bản trong `backups/`).
  Script và cách restore: [deploy-oracle.md mục 6](deploy-oracle.md#6-back-up-restore-and-update) (`deploy/oracle/backup.sh`, `restore.sh`).
- **Cập nhật:**

  ```bash
  ~/lg-update.sh status                       # đang chạy gì, Flyway, lịch sử, backup của lg-update
  ~/lg-update.sh main                         # commit mới nhất của origin/main (pull GHCR nếu có, không thì build)
  ~/lg-update.sh tag v0.11.0                  # bản release
  ~/lg-update.sh branch <nhánh>               # thử một nhánh (detached, không merge)
  ~/lg-update.sh rollback [--restore|--no-restore]
  ```

  Mỗi lần chạy, script làm lần lượt:
  - `pg_dump` vào `update/` (giữ 5 bản, kèm `.meta` ghi image, commit, version Flyway; tách khỏi `backups/` của cron);
  - đổi commit và `LISTING_GUARD_VERSION`, rồi `up -d`;
  - chờ `/health` tối đa 180 giây; không đạt thì **tự quay về bản trước**;
  - sau `/health` chạy `scripts/vps/smoke-check.sh` (OPS-1); smoke check hỏng thì **tự quay về bản trước**
    như khi `/health` hỏng. Chạy riêng smoke check trên bản đang chạy: `~/lg-update.sh smoke`;
  - khi `.env` bật AI sidecar: dựng sidecar ở cùng commit rồi chạy nó. Sidecar lỗi thì chỉ được báo, API ở lại bản mới
    ([ADR-116](adr/ADR-116-server-setup-of-the-trademark-check.md)).

  `~/lg-update.sh` là bản chép: sau khi script trong repo đổi, cài lại bằng `install -m 700 scripts/vps/lg-update.sh ~/lg-update.sh`.

  Khi `rollback`, nếu DB đã chạy migration mới hơn bản đích, script cảnh báo, liệt kê các migration đó và hỏi có restore
  backup phù hợp trong `update/` không. Restore xoá sạch schema `public` rồi `pg_restore`, để không sót bảng của migration mới.
  Repo phải sạch, vì vậy manifest catalog để ngoài repo ([mục 9](#9-catalog-trademark)).

## 11. Chuyển sang máy khác

1. **Máy mới:** làm mục 1–3. Chép `.env` cũ sang qua kênh an toàn: `scp deploy@<IP-cũ>:listing-guard/.env .`, rồi `chmod 600 .env`.
2. **Image:** máy mới cần đúng image của `LISTING_GUARD_VERSION`. Bản release thì `pull`. Bản tự build thì build lại
   ([mục 5](#5-image-và-khởi-động)), hoặc chép image sang máy mới:
   `docker save ghcr.io/thanhdatpb/listing-guard:<tag> | gzip > lg-image.tgz`, rồi `scp`, rồi `gunzip -c lg-image.tgz | docker load`.
3. **Máy cũ:** dừng ghi (`docker compose --profile prod stop api`), rồi `./deploy/oracle/backup.sh`. Chép dump sang máy mới:
   `scp deploy@<IP-cũ>:listing-guard/backups/<file>.dump ~/listing-guard/backups/`.
   Chép thêm `~/lg-catalogs/` và `catalogs/raw/*.jsonl` nếu muốn import lại catalog (catalog đã nằm trong dump).
4. **Máy mới:** chạy `docker compose --profile prod up -d postgres`, rồi `./deploy/oracle/restore.sh backups/<file>.dump`
   (script hỏi xác nhận, restore xong sẽ bật API). Kiểm tra `curl -fsS http://127.0.0.1:18080/health` và [mục 7](#7-kiểm-tra) trên loopback.
5. **Đổi tunnel:**
   - Cách đơn giản là dùng lại token cũ: `docker compose --profile prod up -d cloudflared` trên máy mới, rồi **dừng
     cloudflared trên máy cũ**. Hai connector cùng chạy thì Cloudflare chia request cho cả hai.
   - Nếu máy cũ có thể bị lộ, xoay token: tunnel > Refresh token, ghi token mới vào `.env` máy mới.
   - Hostname, Access app và AUD giữ nguyên.
6. Kiểm tra từ ngoài, cài cron backup, rồi xoá máy cũ (sau khi đã giữ một dump ở chỗ khác).

## 12. Sự cố thường gặp

| Triệu chứng | Cách xử lý |
|---|---|
| Không dán được vào console web của nhà cung cấp (Linode Lish/Weblish trên Windows) | Console web không nhận clipboard. Dùng SSH từ Windows Terminal (`ssh deploy@<IP>`) rồi dán bằng chuột phải hoặc Ctrl+Shift+V. Console web chỉ dùng khi SSH hỏng. |
| SSH timeout ngay sau `sudo reboot` | Bình thường: máy cần 1–2 phút. Chờ rồi thử lại. Quá 5 phút thì mở console web của nhà cung cấp xem máy đã lên chưa (fail2ban có chặn IP của bạn không: `sudo fail2ban-client status sshd`). Container tự lên lại (`restart: unless-stopped`). |
| Lệnh `admin` / `trademark-import` in xong nhưng không trả dấu nhắc | Lỗi đã biết của job. Thấy dòng kết quả thì Ctrl+C, hoặc `docker ps --filter name=-run-` rồi `docker stop <tên>`. |
| API không lên, log có `The release version of this build is not usable as X-Listing-Guard-Version` | Tag image không có dạng `X.Y.Z[-hậu tố]`. Build lại với tag đúng (lg-update.sh tự đặt). |
| `service "trademark-import" depends on undefined service "postgres"` | Thêm `--profile prod` vào lệnh có `--profile tools`/`--profile admin`. |
| URL báo 1033/502 | `docker compose --profile prod logs cloudflared`; route của tunnel phải là `http://api:8080`. |
| `/console/` báo 403 hoặc trang "Email này chưa có quyền" sau khi qua Access | Email chưa có trong `LISTING_GUARD_CONSOLE_ACCESS_ALLOWED_EMAILS` hoặc chưa có tài khoản console; AUD/team domain sai. |
| Mọi trang `/console` trả 404 | Tài khoản thuộc client demo nhưng `LISTING_GUARD_DEMO_ENABLED=false` ([mục 8](#8-dữ-liệu-demo-hoặc-dữ-liệu-rỗng)). |
| `lg-update.sh` báo repo có thay đổi | Có file đã track bị sửa (thường là `catalogs/manifest.yaml`). Đưa thay đổi ra ngoài repo ([mục 9](#9-catalog-trademark)), rồi `git checkout -- <file>`. |
| Trademark check trả 503 | `TRADEMARK_CATALOG_VERSION` trống hoặc sai tên version ([mục 9](#9-catalog-trademark)). |
| Console báo “Không mở được trang này” | Tìm “Mã yêu cầu” trong log API theo [mục 13](#13-lỗi-đã-biết). |

### 12a. Log debug tạm

Để thấy URL và ngoại lệ của một lỗi 403/404, tạo override **ngoài repo** rồi tạo lại API với nó:

```bash
cat > ~/lg-debug-override.yml <<'EOF'
services:
  api:
    environment:
      LOGGING_LEVEL_ORG_SPRINGFRAMEWORK_WEB_SERVLET_MVC_METHOD_ANNOTATION_EXCEPTIONHANDLEREXCEPTIONRESOLVER: DEBUG
      LOGGING_LEVEL_ORG_SPRINGFRAMEWORK_WEB_SERVLET_DISPATCHERSERVLET: DEBUG
      LOGGING_LEVEL_COM_THANHDATPB_LISTINGGUARD_API_CONSOLE: DEBUG
EOF
A=""; for f in $(grep '^COMPOSE_FILE=' .env | cut -d= -f2 | tr ':' ' '); do A="$A -f $f"; done
docker compose $A -f ~/lg-debug-override.yml --profile prod up -d --no-deps api
docker compose --profile prod logs -f api        # cho người dùng thử lại trang lỗi
```

**Gỡ ngay khi xong** (log debug ghi URL của từng request, lâu dài không nên giữ):

```bash
rm ~/lg-debug-override.yml
docker compose --profile prod up -d --no-deps api
docker inspect listing-guard-api-1 --format '{{range .Config.Env}}{{println .}}{{end}}' | grep -c LOGGING_LEVEL   # phải là 0
```

`lg-update.sh` luôn dùng cấu hình chuẩn, nên một lần cập nhật cũng gỡ override.

## 13. Lỗi đã biết

Các mục dưới đây ghi lại thay đổi sau lần kiểm tra trên VPS ngày 05/12/2026.

| Lỗi | Cách xử lý hiện tại |
|---|---|
| Trang mở đầu cho OWNER | Trong chế độ workspace, OWNER mở Bảng điều hành khi tính năng này đã bật và client có project. Khi bảng chưa bật hoặc chưa có project, OWNER mở **Quản trị → Tổng quan**. Trang mở đầu chỉ trình bày thông tin tổng quan. |
| Thiếu log 403/404 | `/console` và `/app-api` ghi WARN cho 403 và INFO cho 404. Tra theo mã yêu cầu. Log ghi phương thức, mẫu đường dẫn, mã tài khoản, vai trò và lý do ngắn. Đường dẫn chưa khớp route hiện dưới dạng `{unmapped}`. |
| Lệnh nạp từ thông thường báo `Unknown command` | Dùng lệnh chuẩn ở [mục 9a](#9a-danh-sách-từ-thông-thường-và-adr-082). |
| Tên client chỉ là slug | V81 thêm `client.display_name` và lấy slug làm giá trị ban đầu. Console và ô chọn project của `/app` dùng tên hiển thị. |
| Chân menu hiện tên client ở dòng đầu | V82 thêm tên tùy chọn cho tài khoản. Dòng đầu dùng tên tài khoản, hoặc email nếu chưa có tên. Dòng phụ dùng tên client. Khi chuyển sang đăng nhập Google qua Cloudflare Access, một thay đổi sau có thể lấy tên tài khoản từ danh tính Access. |

Sau khi cập nhật, đặt tên hiển thị cho client `happyc` và tra log bằng mã trên trang lỗi.

```bash
~/lg-update.sh main
curl -fsS http://127.0.0.1:18080/health   # đổi theo API_PORT nếu cần
docker compose --profile prod --profile admin run --rm admin client display-name happyc "HappyC"
docker compose --profile prod logs --since 10m api | grep -F 'requestId=<Mã yêu cầu>'
```

Nếu bật `/app` lần đầu để kiểm ô chọn project, dùng các cờ trong [hướng dẫn frontend](frontend.md#bật-trên-vps-demo); Access vẫn chỉ phủ `/console/*`. Sau đó đăng nhập với vai OWNER và mở `/console/` để kiểm trang mở đầu.

## Cảnh báo qua email

Thiết lập UptimeRobot gói miễn phí để kiểm tra `/health` qua đường bypass Cloudflare đã cấu hình. Thiết lập Healthchecks.io với URL ping trong `HEALTHCHECK_BACKUP_URL`; `offsite-backup.sh` gửi ping khi sao lưu thành công và gửi `/fail` khi thất bại. Chọn **chỉ email** ở cả hai dịch vụ. [KIỂM TRA] Tạo một lần thất bại giả lập và xác nhận hai email đến đúng người trực trước pilot.
