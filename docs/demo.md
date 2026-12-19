# Không gian demo nội bộ

Client `demo` có dữ liệu POD tự đặt để trình bày Listing Guard. Các chỉ số lấy từ kết quả kiểm listing, sửa rồi kiểm lại, rà định kỳ và kiểm keyword. Watchlist có tên đội công khai để minh họa tình huống bán theo màu đội. Catalog DEMO chứa nhãn hư cấu. Console gắn băng **DỮ LIỆU DEMO** và từ chối cấp API key cho client này.

## Windows và Docker Desktop

1. Mở Docker Desktop ở chế độ Linux containers. Trong PowerShell, chuyển vào thư mục repository.
2. Sao chép file mẫu và chạy script. Dùng email riêng cho tài khoản demo.

   ```powershell
   Copy-Item deploy/env.demo-local.example .env.demo
   powershell -ExecutionPolicy Bypass -File .\scripts\demo-local.ps1 -AdminEmail demo-admin@example.test
   ```

3. Mở `http://localhost:8088/console`, nhập email ở bước 2 và tìm dòng `Development sign-in link` bằng lệnh dưới đây. Yêu cầu link tại `http://localhost:8088/login/forgot`, mở link trên chính máy demo và đặt mật khẩu (ít nhất 10 ký tự). Giữ log bên máy demo vì link là thông tin đăng nhập dùng một lần.

   ```powershell
   docker compose --env-file .env.demo logs --tail=100 api
   ```

4. Chạy lại với `-Reset` để xóa và tạo lại client demo. Dùng `-Weeks 6 -Seed 42` để chọn khoảng thời gian và seed. Thoát tài khoản demo rồi đăng nhập bằng email riêng của client thật, hoặc mở hai hồ sơ trình duyệt để so sánh.

| Vấn đề | Cách xử lý |
| --- | --- |
| Docker chưa chạy | Mở Docker Desktop, chờ Engine rồi chạy `docker info`. |
| Cổng bận | Đổi `API_PORT` hoặc `POSTGRES_PORT` trong `.env.demo`, sau đó chạy lại script. |
| Hết chỗ đĩa | Kiểm tra ổ repository và dung lượng ảnh đĩa của Docker Desktop trong Settings → Resources. |
| Không tìm thấy magic link | Gửi lại yêu cầu đăng nhập cùng email đã seed và xem 100 dòng log gần nhất. |
| Seed từ chối email hoặc tên | Chọn email chưa thuộc client khác. Nếu trùng tên với client thật, đổi `LISTING_GUARD_DEMO_CLIENT_NAME`. |

## Workbench ba cột (ADR-081)

File mẫu demo bật `LISTING_GUARD_WORKSPACE_WORKBENCH_ENABLED=true`: bấm một listing ở danh sách, Việc cần làm hoặc tìm nhanh sẽ mở Workbench; "Trang chi tiết" ở
đầu màn mở trang cũ. `.env.demo` tạo từ trước chưa có dòng này: thêm vào rồi chạy `docker compose --env-file .env.demo up -d --build api`.

## Bật menu theo vai trò (ADR-080)

Mặc định tắt. Cờ cần bản mã có UI-1, chế độ `LISTING_GUARD_CONSOLE_MODE=workspace` và projects bật (file mẫu demo đã có cả hai).

1. Trong `.env.demo`, bỏ dấu `#` ở dòng `LISTING_GUARD_APP_NAV_ENABLED=true` (chưa có thì thêm).
2. Dựng lại và khởi động lại API: `docker compose --env-file .env.demo up -d --build api`.
3. Đăng nhập lại và mở `http://localhost:8088/console`. Menu theo vai trò trong **project**: tài khoản chưa thuộc project nào chỉ thấy "Listing", ADMIN chưa thuộc project chỉ thấy "Quản trị". Thêm vai trò ở
   trang Thành viên của project.
4. Tắt: đặt lại `false` rồi khởi động lại API. Không có dữ liệu nào bị đổi.

## Nhãn mới được cấp, cảnh báo đúng người (ADR-077)

1. Trong `.env.demo`, bỏ dấu `#` ở `LISTING_GUARD_WORKSPACE_ALERTS_MODE=project` và `LISTING_GUARD_WORKSPACE_ALERTS_EMAIL_ENABLED=true` (chưa có thì thêm).
2. Dựng lại: `docker compose --env-file .env.demo up -d --build api`. Chạy lại `demo seed` (script `demo-local.ps1`, không cần `-Reset`) để có project
   **Beta Demo**. Chờ khoảng một phút cho lượt rà đầu của Beta Demo xong (trang Rà nền): lần rà đầu không có rủi ro mới.
3. Đưa nhãn hư cấu vào catalog DEMO ở trạng thái đang chờ:

   ```powershell
   docker compose --env-file .env.demo --profile tools run --rm admin demo catalog add-mark --mark=Vellumquist --status=pending
   ```

   Sau lượt rà: listing Beta Demo có phát hiện, nhưng **không** có email (chỉ nhãn đã cấp mới cảnh báo).
4. Cấp nhãn:

   ```powershell
   docker compose --env-file .env.demo --profile tools run --rm admin demo catalog add-mark --mark=Vellumquist --status=registered
   ```

5. Xem email trong log: `docker compose --env-file .env.demo logs --tail=200 api`, tìm `Development alert e-mail`. `beta-lead@example.test` và
   `beta-seller@example.test` nhận ngay cảnh báo của `BETA-001` (đang bán). `BETA-002` (đã xuất, chưa bán) vào bản tóm tắt 08:00; muốn xem ngay thì đặt
   `LISTING_GUARD_WORKSPACE_ALERTS_DIGEST_CRON` sang vài phút tới rồi khởi động lại API. Người của project khác và tài khoản ADMIN demo không nhận gì.

Lệnh admin có thể không trả lại dấu nhắc sau khi in kết quả (lỗi đã biết của job admin); khi đã thấy dòng `Demo command completed.` thì bấm Ctrl+C.

## Kịch bản 5 phút

1. Mở **Tổng quan** với tài khoản ADMIN demo. Chọn 30 ngày, chỉ ra băng demo, số listing có lỗi chặn và phần tình trạng dữ liệu.
2. Mở **Báo cáo cho quản lý**, chọn **In / lưu PDF**, xem một trang A4. Tải CSV nếu cần bảng chi tiết.
3. Vào **Kiểm keyword**, nạp [CSV mẫu](samples/demo-keywords.csv) và xem nhóm cảnh báo do catalog hoặc watchlist kích hoạt.
4. Kiểm lại áo có từ `Zibblefrax`, rồi bỏ từ đó trong chế độ sửa. So sánh hai kết quả.
5. Chuyển sang phiên MEMBER đã cấp riêng để xem **Việc của tôi**. Dùng kỳ 90 ngày trong phiên ADMIN để xem toàn bộ lượt seed từ 6 tuần.

## Kiểm thử trình duyệt

Sau khi seed, chạy `scripts/test-console-demo-workspace.py` với `LG_DEMO_STORAGE_STATE` trỏ đến file phiên Playwright đã đăng nhập. Có thể đặt thêm `LG_REAL_STORAGE_STATE` để đối chiếu với một client thật. Giữ hai file phiên bên máy chạy kiểm thử.

Để kiểm tra trang chủ theo vai trò, chạy `python scripts/test-console-role-home.py` với `LG_MANAGER_STORAGE_STATE` và `LG_MEMBER_STORAGE_STATE`. Dùng tài khoản MEMBER thử nghiệm riêng vì script sẽ ẩn hướng dẫn trên tài khoản đó. Có thể đặt `LG_DEMO_URL` nếu đổi cổng.

## Trên máy chủ

Dùng đúng bản phát hành chứa V55 và checkout tương ứng để mount `catalogs/demo/`. Cờ `LISTING_GUARD_DEMO_ENABLED` mặc định `false`. Để bật, đặt cờ thành `true`, bật Console và pilot, duy trì cơ chế xác thực, HTTPS và cookie secure hiện có. Với Cloudflare Access, email demo phải nằm trong allowlist. Bật `LISTING_GUARD_PHRASE_SCREENING_ENABLED` nếu cần lượt kiểm keyword. Giữ cấu hình catalog thật hoặc chế độ theo activation đang dùng. Tùy chỉnh tỷ lệ feedback bằng `LISTING_GUARD_DEMO_FEEDBACK_PERCENT` và tỷ lệ Báo nhầm trong số feedback bằng `LISTING_GUARD_DEMO_FALSE_POSITIVE_PERCENT`.

```bash
docker compose -f docker-compose.prod.yml --profile prod up -d api
docker compose -f docker-compose.prod.yml --profile prod --profile admin run --rm admin demo seed --weeks=6 --seed=42 --admin-email="demo-admin@example.test"
docker compose -f docker-compose.prod.yml --profile prod --profile admin run --rm admin demo reset
```

Chạy lệnh reset khi kết thúc demo, rồi tắt cờ và khởi động lại API. Trên máy chủ dùng ruleset 2026-12, catalog DEMO jsonl-1 không có tier nên coverage có thể hiện chưa đầy đủ. Chưa chạy đo trên catalog thật hoặc xác minh Docker Desktop Windows trong Codex Cloud.
