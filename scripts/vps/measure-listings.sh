#!/usr/bin/env bash
# measure-listings.sh — đo các listing đã lưu trên máy chủ này (ADR-137): tổng theo mức, theo phần (kiểm nhãn hiệu / trường thiếu và quy tắc sàn) và theo
# nhóm nguyên nhân, riêng cho Etsy và Amazon.
#
#   measure-listings.sh
#
# Đọc kết quả của lượt kiểm đã lưu: không kiểm lại listing nào. Mọi việc nằm trong một transaction được ROLLBACK, nên database không đổi. Chỉ in số đếm:
# vai trò đọc tạm của lượt đo không đọc được title, SKU, nhãn hiệu, nội dung phát hiện, tên shop hay tên khách. Dừng sau tối đa 5 phút.
#
# Biến (tuỳ chọn): LG_REPO=$HOME/listing-guard
set +x
set -euo pipefail
umask 077

die() { printf 'LỖI: %s\n' "$*" >&2; exit 1; }
REPO=$(cd "${LG_REPO:-$HOME/listing-guard}" 2>/dev/null && pwd) || die "Không có thư mục repo: đặt LG_REPO"
SQL=$(cd "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)/measure-listings.sql
[[ $# -eq 0 ]] || die "Dùng: measure-listings.sh (không có tuỳ chọn)"
[[ -r $SQL ]] || die "Không đọc được measure-listings.sql cạnh script."
cd "$REPO"
[[ -r .env ]] || die "Không đọc được .env trong repo."

out=$(mktemp); err=$(mktemp)
trap 'rm -f -- "$out" "$err"' EXIT
# cả lượt đo tối đa 5 phút; test dùng số nhỏ hơn
seconds=${LG_MEASURE_SECONDS:-290}
[[ $seconds =~ ^[1-9][0-9]*$ ]] && (( seconds <= 290 )) || seconds=290
started=$SECONDS
rc=0
timeout --kill-after=5 "$seconds" docker compose --profile prod exec -T postgres \
  sh -c 'exec psql -X -q -U "$POSTGRES_USER" -d "$POSTGRES_DB" -v ON_ERROR_STOP=1 -At' < "$SQL" > "$out" 2> "$err" || rc=$?
if (( rc != 0 )); then
  # chỉ những câu cố định: dòng lỗi của database không được in ra
  if (( rc == 124 || rc == 137 )); then die "Đo quá $seconds giây nên đã dừng. Chạy lại lúc máy chủ rảnh."; fi
  if grep -qF 'statement timeout' "$err"; then die "Truy vấn quá 4 phút nên đã dừng. Chạy lại lúc máy chủ rảnh."; fi
  if grep -qF -e 'lock timeout' -e 'lg_measure_tmp" already exists' "$err"; then
    die "Database đang bận: một lượt đo khác, hoặc đang cập nhật. Chạy lại sau ít phút."
  fi
  if grep -qF 'does not exist' "$err"; then die "Database chưa có đủ bảng hoặc cột: cập nhật ứng dụng trước (lg-update.sh main)."; fi
  die "Không đo được. Postgres có đang chạy không (docker compose ps)?"
fi
echo '=== Listing đã lưu trên máy chủ này (không gồm listing đã xóa hay ngừng bán) ==='
echo 'Số lấy từ lượt kiểm đã lưu, không kiểm lại. Một listing có thể nằm ở nhiều nhóm nguyên nhân.'
echo
cat "$out"
echo
echo "Đo trong $((SECONDS - started)) giây. Không có gì được ghi vào database."
