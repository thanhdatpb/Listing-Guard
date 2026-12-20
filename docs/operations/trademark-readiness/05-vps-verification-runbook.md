# Runbook kiểm tra trên VPS

Cloud không có kết nối VPS hoặc quyền đọc pilot/production được cấp cho Task 01. Tình trạng dữ liệu thật là **UNKNOWN**. Dùng checkout có tool Task 01 trong thư mục Compose của deployment, hoặc dùng project name và đường dẫn env file đúng khi checkout ở thư mục khác.

## 1. Kiểm kê ngắn từ các service đang chạy

Tool cần Bash và Python 3. Dùng Docker Compose cho chế độ container hoặc psql cho role đọc trực tiếp. Bước đối chiếu runtime dùng curl và jq. Tool đọc danh sách cờ được phép từ container API, rồi kết nối PostgreSQL trong service postgres. Nếu quyền được cấp chỉ cho role đọc, dùng phần 3.

```bash
umask 077
bash scripts/vps/trademark-readiness.sh --compose --env-file .env
bash scripts/vps/trademark-readiness.sh --compose --env-file .env --json > trademark-readiness-base.json
```

Kết quả dùng biến môi trường của container đang chạy và mặc định mã nguồn. Nếu deploy dùng Spring profile tùy biến, tham số CLI, file cấu hình, JVM system properties hoặc nhiều instance, lấy binding hiệu lực qua quy trình hiện có. Quan sát runtime từng instance phục vụ.

## 2. Đối chiếu runtime và kiểm tra sâu

Dùng API key vận hành đã có. Lệnh Bash đưa header qua stdin và chỉ lấy các trường cho phép. Nhập port thực của API nội bộ.

```bash
set +x
set -o pipefail
read -r -p 'API localhost port: ' lg_readiness_port
[[ $lg_readiness_port =~ ^[0-9]{1,5}$ ]] || exit 2
lg_readiness_base="http://127.0.0.1:${lg_readiness_port}"
read -r -s -p 'Existing authorized API key: ' lg_readiness_key
printf '\n'
[[ $lg_readiness_key =~ ^[A-Za-z0-9._-]+$ ]] || { unset lg_readiness_key; exit 2; }

lg_readiness_get() {
  printf 'header = "X-API-Key: %s"\n' "$lg_readiness_key" |
    curl --config - --header "Cache-Control: no-cache" --fail --silent --show-error --max-time 10 -- "$lg_readiness_base$1"
}
lg_readiness_state=$(lg_readiness_get /api/v1/capabilities |
  jq -er '.trademarkCatalog.state | select(test("^(READY|REFUSED|DISABLED)$"))') ||
  { unset lg_readiness_key; exit 2; }
lg_readiness_versions=$(lg_readiness_get /api/v1/data-versions |
  jq -ec '{catalog: (.catalog.version // null), ruleset: .scorer.rulesetVersion}
    | with_entries(.value |= if type == "string" and test("^[A-Za-z0-9][A-Za-z0-9._-]{0,99}$") then . else null end)') ||
  { unset lg_readiness_key; exit 2; }
unset lg_readiness_key
unset -f lg_readiness_get

lg_readiness_catalog=$(jq -r '.catalog // empty' <<< "$lg_readiness_versions")
lg_readiness_ruleset=$(jq -r '.ruleset // empty' <<< "$lg_readiness_versions")

umask 077
lg_readiness_result=0
bash scripts/vps/trademark-readiness.sh --compose --env-file .env --deep --json \
  --app-state "$lg_readiness_state" --app-version "$lg_readiness_catalog" \
  --app-ruleset-version "$lg_readiness_ruleset" > trademark-readiness-aggregate.json || lg_readiness_result=$?
printf 'trademark-readiness exit %s\n' "$lg_readiness_result"
```

`/api/v1/data-versions` đọc metadata theo ID trong snapshot runtime. Nếu bản deploy chưa có endpoint, chạy phần 1 và giữ runtime là UNKNOWN. Các request HTTP và SQL không dùng chung snapshot. Nếu có activation trong lúc đo, ghi giờ UTC và đo lại sau refresh. Dùng tenant vận hành ngoài demo.

Chế độ sâu quét một version, đếm status, dữ liệu thiếu và source IDs lặp. Chạy theo cửa sổ vận hành đã cấp quyền. Mặc định chỉ đọc metadata và EXISTS. SQL dùng `REPEATABLE READ READ ONLY`, timeout khóa 1 giây, timeout câu SQL 5 giây ở bước cơ bản và 30 giây/câu ở bước sâu. Client có thêm giới hạn tổng thời gian. Khi bước sâu timeout, giữ báo cáo cơ bản riêng.

## 3. Kết nối PostgreSQL qua role đọc đã cấp

Dùng service libpq hiện có với quyền SELECT trên `public.trademark_catalog_version`, `public.trademark_catalog_activation`, `public.trademark_catalog_source`, `public.trademark_entry` và `public.uspto_sync_run`. Cấp cho script các biến Spring từ binding hiệu lực đã xác nhận. Không dùng file env để ngầm tạo kết nối.

```bash
read -r -p 'Existing libpq service name: ' PGSERVICE
export PGSERVICE
read -r -p 'Effective catalog pin (empty for follow/disabled): ' LISTING_GUARD_TRADEMARK_CATALOG_VERSION
read -r -p 'Effective activation follow (true/false): ' LISTING_GUARD_TRADEMARK_ACTIVATION_FOLLOW
read -r -p 'Effective trademark ruleset resource: ' LISTING_GUARD_TRADEMARK_RULESET
export LISTING_GUARD_TRADEMARK_CATALOG_VERSION LISTING_GUARD_TRADEMARK_ACTIVATION_FOLLOW LISTING_GUARD_TRADEMARK_RULESET

umask 077
bash scripts/vps/trademark-readiness.sh --deep --json \
  --app-state "$lg_readiness_state" --app-version "$lg_readiness_catalog" \
  --app-ruleset-version "$lg_readiness_ruleset" > trademark-readiness-aggregate.json
```

Có thể dùng `PGHOST`, `PGDATABASE`, `PGUSER` và xác thực libpq đã có thay cho `PGSERVICE`. Khi chạy ngoài Compose, đối chiếu các cờ trong output với deployment. Kiểm tra HTTP status của `GET /app-api/trademark` và tải `/app/trademark` trong phiên đăng nhập được cấp quyền. Chỉ ghi status, role và giờ UTC.

## 4. Mã trả về và báo cáo được phép gửi

| Mã | Trạng thái | Ý nghĩa |
| --- | --- | --- |
| 0 | VERIFIED | Các phép kiểm sâu đạt, có dữ liệu hoạt động, version runtime quan sát được khớp DB |
| 1 | FAILED | Bản thiếu/trống/demo, cấu hình xung đột, sai dữ liệu hoặc lệch với runtime quan sát |
| 2 | UNKNOWN | Thiếu phép đo sâu/runtime. Lỗi cú pháp CLI cũng dùng mã 2 và in usage |
| 3 | NOT_CONFIGURED | Disabled hoặc follow chưa có activation và không quan sát app READY |
| 4 | UNKNOWN | Không truy cập được database/cấu hình, timeout, thiếu quyền, schema lạ hoặc lỗi client |

Chỉ gửi `trademark-readiness-aggregate.json` và nếu cần `trademark-readiness-base.json`, cùng giờ UTC và role đã ẩn danh. Kiểm lại tệp. Lược bỏ tên bản catalog/ruleset nếu quy định nội bộ coi chúng là bí mật. Giữ key, DSN, URL nguồn, log thô, listing, owner, serial và file USPTO ngoài hồ sơ chia sẻ. Có thể gửi thêm kết quả đối chiếu nguồn chính thức theo số lô, loại file, khoảng ngày và số dòng từng class. Mã 0 chưa xác minh `real_catalog_readiness`.

Kiểm thử tổng hợp bằng `bash scripts/vps/trademark-readiness-test.sh` và `bash scripts/vps/pilot-readiness-test.sh`. Fixture dùng PostgreSQL cách ly, không mở port, không dùng credential deploy. [Mã công cụ](../../../scripts/vps/trademark-readiness.sh)
