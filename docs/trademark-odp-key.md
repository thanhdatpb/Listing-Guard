# Khoá USPTO Open Data Portal (ODP) cho file ngày

Việc này để catalog nhãn đã cấp cập nhật trong ngày (ADR-079). Mọi đường dẫn, tên trường và giới hạn dưới đây lấy từ tài liệu
công khai của ODP (data.uspto.gov/apis, đọc 2026-12-02). **Chưa chạy với API thật** vì chưa có khoá: lệnh `uspto odp-check` là
chỗ kiểm việc đó.

## Khoá gắn với ai

| Mục | Giá trị |
|---|---|
| Tài khoản USPTO.gov giữ khoá | _điền: e-mail của tài khoản đã xác minh ID.me của công ty_ |
| Người giữ (đăng nhập được, xem được khoá) | _điền tên_ |
| Người dự phòng | _điền tên_ |
| Nơi đặt khoá | `.env` của máy chủ, biến `LISTING_GUARD_USPTO_ODP_API_KEY`. Không commit, không dán vào chat, log hay ticket |

Theo tài liệu ODP: **một tài khoản một khoá**, không chia sẻ; khoá hiện lại bất cứ lúc nào ở "Manage API Key" khi đăng nhập;
không cần đăng nhập để *dùng* khoá. Khoá **bị xoá nếu 90 ngày không dùng**; khoá của tài khoản chưa điền đủ các trường hồ sơ
"Open Data Portal" đã bị vô hiệu từ 2026-10-08 (điền rồi bấm "Activate API Key").

**Đổi người giữ.** Khoá thuộc tài khoản, không thuộc người. Người mới đăng nhập vào *cùng tài khoản* (đổi mật khẩu và thiết bị MFA
trước) thì khoá không đổi. Nếu người mới phải dùng tài khoản riêng: tạo tài khoản USPTO.gov, xác minh ID.me (người ở ngoài Mỹ phải
gọi video), liên kết, xin khoá mới; đặt khoá mới vào `.env`, chạy `uspto odp-check`, rồi mới bỏ khoá cũ. Không để hai nơi cùng dùng
một khoá song song (ODP chỉ cho một lệnh gọi một lúc cho mỗi khoá).

## Từ lúc có khoá

1. Đăng nhập data.uspto.gov bằng tài khoản trên, vào **Manage API Key**, xin hoặc hiện khoá.
2. Đặt vào `.env`: `LISTING_GUARD_USPTO_ODP_API_KEY=<khoá>`.
3. Chạy lệnh kiểm (không ghi gì vào DB hay catalog):
   - dev: `docker compose --profile uspto-odp-check run --rm uspto-odp-check`
   - prod: `docker compose -f docker-compose.prod.yml --profile prod --profile uspto-odp-check run --rm uspto-odp-check`
   - ngoài Docker: `SPRING_PROFILES_ACTIVE=uspto-odp-check` và `--out-dir=data/daily`
4. Đọc kết quả. Mã thoát 0 và dòng `ODP check passed` là đạt. Lệnh in: 7 file ngày gần nhất (tên, ngày, byte, ngày dữ liệu,
   ngày phát hành), file nhỏ nhất đã tải vào `catalogs/raw/odp-check/daily/`, kích thước và SHA-256 (ODP không đưa checksum, nên
   là SHA-256 tính tại chỗ), số bản ghi theo sự kiện cho 10 class [9,14,16,18,20,21,24,25,26,28]: đăng ký được cấp (mã 700),
   huỷ/hết hạn, gia hạn, đơn mới; số mã trạng thái chưa có trong bản đồ; số số-đơn lặp trong file.
5. Nếu lệnh đỏ, dòng cuối nói bước nào hỏng:
   - `1. the listing failed (REFUSED)`: khoá sai, hết hạn hoặc bị vô hiệu (HTTP 401/403).
   - `has no file list at ...`: phản hồi không có dạng `bulkDataProductBag/0/productFileBag/fileDataBag`; sửa
     `download.files-pointer`.
   - `an address on host '...' is not allowed`: link ký trỏ tới máy chủ lưu trữ chưa trong `download.allowed-hosts` (mặc định
     cho `*.uspto.gov`, `*.amazonaws.com`, `*.cloudfront.net`; khoá không bao giờ gửi tới các máy chủ đó). Thêm tên máy chủ in ra.
   - `NOTE: ... do not match sync.daily-name-pattern`: tên file thật khác `apcYYMMDD`; sửa `daily-name-pattern` theo tên in ra.
   - Sửa cấu hình ở `catalogs/raw/uspto-sync.override.yml`, không sửa mã.
6. Gửi anh Đạt phần in của bước 4 (không có khoá trong đó) để điền câu trả lời TM-1: file thứ Ba có đơn vừa cấp không, giờ file
   xuất hiện, mã trạng thái thiếu.

## Bật job hằng ngày (nền Hugging Face + file ngày)

Đặt trong `.env` rồi chạy thử khô trước:

```
USPTO_SYNC_DOWNLOAD_ENABLED=true
USPTO_SYNC_HF_BASE=true
USPTO_SYNC_LICENSE=<điều khoản đã đọc>
docker compose --profile uspto-sync run --rm uspto-sync --dry-run
```

Chế độ `hf-base` chỉ tải và lưu tệp ngày sau `source_date` đã biết của catalog ghim hoặc bản trong activation log. Nếu đặt
`sync.daily-from` cùng một nền đã biết, giá trị phải là ngày kế tiếp. Nếu chưa có nền, có thể đặt ngày bắt đầu để thu thập.
Ranh giới tải không chứng minh độ phủ. Chế độ này không chuyển đổi, không nhập và không đổi catalog đang phục vụ.
Xem [cổng độ phủ nguồn](operations/trademark-catalog/source-coverage-gate.md). Lịch đề xuất:
một lần chính mỗi ngày và một lần thử lại sau vài giờ, **sau** giờ file xuất hiện đo được ở bước 4 cộng một giờ đệm.

Giới hạn đã được tôn trọng trong mã: gọi tuần tự (một lệnh một lúc); link ký sống khoảng 5 giây nên được tải ngay và không giữ;
link hết hạn thì xin link mới (tính vào số lần thử); tối đa 5 file mỗi 10 giây (`min-interval` 3 giây); không tải lại file đã
lưu; mỗi file tối đa `max-downloads-per-file` (15) lượt tải trong mọi lần chạy (ODP cho 20 lượt mỗi năm cho cùng một file và
khoá; file XML cao hơn, không ghi số); 429 chờ theo `Retry-After`; 401/403 dừng ngay và job ra mã khác 0 ("khoá ODP không hợp lệ
hoặc hết hạn").

## Sau thứ Ba đầu tiên

- `uspto-sync` kết thúc `NO_CHANGE`, thông báo "N daily file(s) after <ngày> are stored", mã thoát 0.
- File của thứ Ba nằm trong `catalogs/raw/uspto-sync/files/daily/`; chạy lại job thì không tải lại (kiểm số lượt tải).
- `uspto-sync --dry-run` không liệt kê thiếu ngày nào; không có cảnh báo khoảng trống giữa hai file.
- Chạy `uspto odp-check` lần nữa nếu muốn xem lại số đếm theo sự kiện của ngày thứ Ba (đơn vừa cấp thường rơi vào thứ Ba).

## Giữ khoá sống

Khoá bị xoá sau 90 ngày không dùng. Khi đã bật tải, nếu **không có lần chạy tải nào kết thúc tốt trong 60 ngày**, `admin catalog list`
in dòng `WARNING` và log API ghi cảnh báo mỗi vài giờ. Làm: chạy `uspto-sync` (hoặc `uspto odp-check`) ngay. Nếu khoá đã bị xoá,
lấy khoá mới theo "Từ lúc có khoá".

## Đường dự phòng: tải tay

Khi có người đăng nhập tải tay được nhưng khoá chưa có hoặc bị chặn:

1. Đăng nhập data.uspto.gov, vào dataset "Trademark Applications Daily" (`trtdxfap`), tải các file ngày **sau ngày cuối của nền**.
2. Đặt vào một thư mục con của `catalogs/raw/` (ví dụ `catalogs/raw/uspto-hand/`), file `.zip` hoặc `.xml`, tên giữ nguyên như
   trên trang (khớp `daily-name-pattern`). Mỗi lần chạy chỉ đọc đúng thư mục đó, không đọc thư mục con của nó.
3. `USPTO_SYNC_HF_BASE=true docker compose --profile uspto-sync run --rm uspto-sync --input-dir=uspto-hand`. File đã lưu không bị
   chép lại; cùng tên khác nội dung bị từ chối.
