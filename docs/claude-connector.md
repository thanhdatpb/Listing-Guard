# Thêm Listing Guard vào Claude

Sau khi làm xong, một nhân viên thêm một địa chỉ vào Claude, đăng nhập Google, dán một listing hoặc một danh sách ý tưởng và
nhận câu trả lời ngắn: **Ổn**, **Nên xem** hoặc **Cần sửa ngay**. Mức do Listing Guard quyết định. "Ổn" chỉ có nghĩa là các bước
kiểm không thấy gì, không phải là được phép bán. Web app không có trang mới. Quyết định thiết kế: [ADR-145](adr/ADR-145-review-a-listing-from-a-chat.md).

> Đăng nhập thật qua Cloudflare và Claude **chưa được thử** khi viết tài liệu này. Các bước dưới đây theo tài liệu của Cloudflare
> và Claude đọc ngày 2026-12-27; nhãn trên màn hình có thể đổi.

Chữ mà nhân viên dán vào chat được Claude (Anthropic) xử lý. Không dán tên, địa chỉ hay lời nhắn của người mua.

## Cần có trước

- Listing Guard đang chạy theo [deploy-vps.md](deploy-vps.md), với Cloudflare Tunnel **chạy trong Docker Compose**
  (`docker-compose.prod.cloudflared.yml` nằm trong `COMPOSE_FILE`). MCP server không mở cổng nào ra máy chủ, nên chỉ tunnel
  trong Compose gọi được nó.
- Server đã chạy bản có tính năng này (lệnh `key names-caller` ở bước a chỉ có từ bản đó), cùng script cập nhật mới. Đừng
  `git pull` trước: script cần biết bản đang chạy để quay lui được.

  ```bash
  cd ~/listing-guard && git fetch && git show origin/main:scripts/vps/lg-update.sh > ~/lg-update.sh && chmod 700 ~/lg-update.sh
  ~/lg-update.sh main
  ```

Các lệnh dưới đây chạy trong thư mục `~/listing-guard` trên server.

## a. Tạo key

Dùng client mà công ty đang dùng (danh sách theo dõi nhãn hiệu của client đó cũng được áp dụng cho chat). Thay `<client>` bằng tên
client:

```bash
docker compose --profile prod --profile admin run --rm admin key create <client> --label=claude
docker compose --profile prod --profile admin run --rm admin key list <client>
docker compose --profile prod --profile admin run --rm admin key names-caller <keyId> on
```

- Lệnh đầu in key **một lần**: chép ngay vào `.env` ở bước b, không gửi qua chat hay email.
- `key list` cho biết `<keyId>` của key vừa tạo.
- `names-caller ... on` cho phép key này nói cho API biết người nào đang hỏi. Chỉ bật cho key này.

## b. Điền `.env`

Thêm vào `.env` trên server (hai giá trị của Access có ở bước c):

```bash
LISTING_GUARD_MCP_PUBLIC_HOST=mcp.<tên miền của bạn>
LISTING_GUARD_MCP_API_KEY=<key ở bước a>
LISTING_GUARD_MCP_ACCESS_TEAM_DOMAIN=<team>.cloudflareaccess.com
LISTING_GUARD_MCP_ACCESS_AUD=<AUD tag ở bước c>
# để lọc được danh sách ý tưởng; nếu tắt, Claude sẽ nói chức năng đang tắt
LISTING_GUARD_PHRASE_SCREENING_ENABLED=true
```

Đổi `LISTING_GUARD_PHRASE_SCREENING_ENABLED` thì chạy thêm `docker compose --profile prod up -d --no-deps api`.

## c. Cloudflare

Làm đúng thứ tự: **khoá cửa trước (Access), mở đường sau (route)**.

1. **Đăng nhập Google** (bỏ qua nếu đã có): Zero Trust > Integrations > Identity providers > Add new identity provider >
   Google. Cần Client ID và Client secret tạo trong Google Cloud, theo
   [trang hướng dẫn của Cloudflare](https://developers.cloudflare.com/cloudflare-one/integrations/identity-providers/google/).
2. **Access application riêng cho MCP:** Zero Trust > Access controls > Applications > Create new application > Self-hosted and
   private > Add public hostname: `mcp.<tên miền>`, để trống path. Policy **Allow**, Include **Emails** = danh sách nhân viên
   được dùng. Cách đăng nhập: Google. Lưu.
   - Application này chỉ cho tên `mcp.<tên miền>`. Không dùng chung với app của `/console/*`, và **không bao giờ đặt Access lên
     `/api/v1/*`**.
3. **Bật Managed OAuth** (để Claude đăng nhập được): ở application vừa tạo, ⋮ > Edit > tab Advanced settings > bật **Managed
   OAuth** ([tài liệu](https://developers.cloudflare.com/cloudflare-one/access-controls/applications/http-apps/managed-oauth/)):
   - **Allowed redirect URIs:** `https://claude.ai/api/mcp/auth_callback`
   - Chỉ khi có người dùng **Claude Code**: bật **Allow localhost clients** và **Allow loopback clients** (Claude Code quay về
     `http://localhost/callback` và `http://127.0.0.1/callback`,
     [theo tài liệu của Claude](https://claude.com/docs/connectors/building/authentication)).
   - **Access token lifetime:** để mặc định (15 phút). **Grant session duration:** 1 tuần là hợp lý (Cloudflare gợi ý 1–2 tuần).
4. **Chép AUD tag** của application này: Edit > Additional settings > **Application Audience (AUD) Tag**. Điền vào
   `LISTING_GUARD_MCP_ACCESS_AUD`. `<team>` là tên team ở Zero Trust > Settings.
5. **Route:** Zero Trust > Networking > Tunnels > chọn tunnel đang dùng > Routes > Add route > Published application. Subdomain
   `mcp`, Domain là tên miền của bạn, Service URL **`http://mcp:8765`**. Lưu.
6. **Chạy server:**

   ```bash
   docker compose --profile prod --profile mcp up -d --build mcp
   ~/lg-update.sh smoke
   ```

   Smoke check phải có dòng `MCP /mcp (không đăng nhập) ĐẠT 401`. Từ lần cập nhật sau, `lg-update.sh` tự dựng lại MCP server
   cùng bản mới; MCP server hỏng thì cả lần cập nhật tự quay lui.

Kiểm từ máy của bạn: `curl -i -X POST https://mcp.<tên miền>/mcp` **không được** trả 200.

Nếu WAF hoặc Bot Fight Mode của Cloudflare chặn Claude, cho phép
[các địa chỉ IP của Anthropic](https://platform.claude.com/docs/en/api/ip-addresses#outbound-ip-addresses).

## d. Thêm vào Claude

Địa chỉ cần thêm: `https://mcp.<tên miền>/mcp`
([hướng dẫn của Claude](https://claude.com/docs/connectors/custom/add-unlisted)).

- **Tài khoản cá nhân:** <https://claude.ai/customize/connectors> > Add > Add custom connector > dán địa chỉ > Continue > Add >
  Connect > đăng nhập Google. (Gói Free chỉ thêm được một connector kiểu này.)
- **Team hoặc Enterprise:** một Owner vào <https://claude.ai/admin-settings/connectors> > Add > custom connector (loại Web) >
  dán địa chỉ. Sau đó mỗi người vào <https://claude.ai/customize/connectors/yours> và bấm **Connect**.

Không bắt buộc: thêm skill [listing-guard-staff](../skills/listing-guard-staff/SKILL.md) vào Claude. Server đã gửi cho Claude
các quy tắc ngắn khi kết nối.

## e. Ba câu để thử

1. `Kiểm giúp listing Etsy này. Tiêu đề: Linen table runner for long dining room. Tag: linen, table runner`
2. `Sửa tiêu đề này cho Amazon, tối đa 3 phương án: <tiêu đề của bạn>`
3. `Lọc danh sách ý tưởng này: áo mèo đọc sách, cốc cho giáo viên, poster núi`

Câu trả lời đúng bắt đầu bằng mức, rồi mới tới nguyên nhân, và không nói thứ gì là "an toàn".

## f. Thu quyền và tắt

**Bớt một người:**

1. Cloudflare: Zero Trust > Access controls > Policies > sửa policy của application MCP > bỏ email của người đó.
2. Zero Trust > Team & Resources > Users > chọn người đó > Action > **Revoke**
   ([tài liệu](https://developers.cloudflare.com/cloudflare-one/access-controls/access-settings/session-management/)).
3. Tài liệu không nói Revoke có huỷ ngay phiên mà Claude đang giữ hay không. Để chắc chắn: Access controls > Applications >
   application MCP > Edit > **Revoke existing tokens** (mọi người phải đăng nhập lại).

**Tắt hẳn:**

```bash
docker compose --profile prod --profile mcp rm -sf mcp
```

Rồi xoá (hoặc để trống) `LISTING_GUARD_MCP_PUBLIC_HOST` trong `.env` để lần cập nhật sau không bật lại; xoá route và
application ở Cloudflare; thu key: `docker compose --profile prod --profile admin run --rm admin key revoke <keyId>`; bỏ
connector trong Claude (⋮ > Remove).

## Ai đã dùng

```bash
docker compose --profile prod --profile admin run --rm admin review stats --weeks=8
```

Mỗi tuần: số người, số lần kiểm, tỉ lệ từng mức. Không lưu chữ nào của listing; nhật ký (gồm email người hỏi) tự xoá sau 90 ngày
cùng việc dọn dữ liệu trademark.

## Khi không chạy

| Thấy gì | Làm gì |
| --- | --- |
| Khi cập nhật thấy `mcp (cùng commit): LỖI`, hoặc container khởi động lại liên tục | `docker compose --profile prod --profile mcp logs --tail=50 mcp`. Dòng `... is not set` là thiếu biến trong `.env`. |
| Đăng nhập xong vẫn bị từ chối (401) | `LISTING_GUARD_MCP_ACCESS_AUD` phải là AUD của application **MCP**, không phải của console; kiểm cả team domain. |
| Lỗi 421 | `LISTING_GUARD_MCP_PUBLIC_HOST` khác tên miền của route. |
| Công cụ báo `caller-not-allowed` | Chưa chạy `key names-caller <keyId> on` cho đúng key (đợi 30 giây sau khi bật). |
| Công cụ báo `rate-limited` | Mỗi người 30 lần/phút, cả key 300 lần/phút; đợi một phút. |
| Lọc ý tưởng báo đang tắt | Đặt `LISTING_GUARD_PHRASE_SCREENING_ENABLED=true` (bước b). |
| Claude không kết nối được | Route phải là `http://mcp:8765`; `docker compose --profile prod --profile mcp ps mcp` phải `healthy`. |
