#!/usr/bin/env bash
# measure-designs.sh — đo "Kiểm thiết kế" trên một thư mục thiết kế của chính bạn, ngay trên máy chủ này.
#
#   measure-designs.sh <thư mục ảnh> [nhãn.csv] [--marketplace=etsy|amazon] [--no-objects]
#
# Mỗi ảnh JPEG hoặc PNG nằm ngay trong thư mục được đọc chữ, kiểm chữ và tìm vật thể như trên màn hình. Script chỉ in tổng số: số ảnh theo mức, số phát
# hiện theo quy tắc, thời gian mỗi ảnh; có file nhãn thì thêm số bỏ sót và báo nhầm. Nó không in tên file, chữ hay nhãn hiệu nào, không lưu gì vào
# database hay kho ảnh, và không gửi ảnh ra khỏi máy.
#
# nhãn.csv: mỗi dòng "tên file,mức"; mức là FIX (Cần sửa ngay), WATCH (Nên xem) hoặc OK (Ổn).
# Watchlist và danh sách cho phép của khách không được dùng: job không thuộc khách nào.
#
# Biến (tuỳ chọn): LG_REPO=$HOME/listing-guard
set +x
set -euo pipefail
umask 077

die() { printf 'LỖI: %s\n' "$*" >&2; exit 1; }
REPO=$(cd "${LG_REPO:-$HOME/listing-guard}" 2>/dev/null && pwd) || die "Không có thư mục repo: đặt LG_REPO"
folder=''; labels=''; extra=()
for a in "$@"; do
  case $a in
    --marketplace=etsy|--marketplace=amazon) extra+=("$a") ;;
    --no-objects) extra+=(--objects=false) ;;
    -*) die "Không có tuỳ chọn này. Dùng: measure-designs.sh <thư mục ảnh> [nhãn.csv] [--marketplace=etsy|amazon] [--no-objects]" ;;
    *) if [[ -z $folder ]]; then folder=$a; elif [[ -z $labels ]]; then labels=$a; else die "Chỉ nhận một thư mục và một file nhãn."; fi ;;
  esac
done
[[ -n $folder ]] || { sed -n '2,15p' "$0" | sed 's/^# \{0,1\}//'; exit 2; }
[[ -d $folder ]] || die "Không có thư mục ảnh này."
folder=$(cd "$folder" && pwd)
mounts=(-v "$folder:/designs:ro")
if [[ -n $labels ]]; then
  [[ -f $labels ]] || die "Không có file nhãn này."
  mounts+=(-v "$(readlink -f "$labels"):/labels.csv:ro"); extra+=(--labels=/labels.csv)
fi
cd "$REPO"
[[ -r .env ]] || die "Không đọc được .env trong repo."

out=$(mktemp); name="lg-design-measure-$$-$RANDOM"
finish() { rm -f -- "$out"; docker stop "$name" >/dev/null 2>&1 || true; }
trap finish EXIT
echo "Đang đo. Mỗi ảnh mất vài giây; Ctrl+C để dừng."
# chạy bằng chính người gọi, nên thư mục riêng của họ vẫn đọc được; job không ghi gì
docker compose --profile prod --profile tools run --rm -T --name "$name" --user "$(id -u):$(id -g)" "${mounts[@]}" design-measure \
  --dir=/designs "${extra[@]+"${extra[@]}"}" > "$out" 2>/dev/null < /dev/null &
pid=$!
while kill -0 "$pid" 2>/dev/null; do
  # job có thể không tự thoát sau khi in xong
  if grep -q '^=== design-measure: end ===$' "$out"; then sleep 2; break; fi
  sleep 1
done
if ! grep -q '^=== design-measure: end ===$' "$out"; then
  # chỉ những câu cố định của job; không in dòng nào khác, vì dòng khác có thể chứa tên hoặc chữ
  for known in 'The AI sidecar is not ready' 'The folder has no JPEG or PNG file' 'A file of the folder could not be read' 'of the labels has no level'; do
    if grep -qF "$known" "$out"; then
      case $known in
        'The AI sidecar'*) die "AI sidecar chưa sẵn sàng: chạy trademark-setup.sh pictures on, hoặc đợi nó nạp xong." ;;
        'The folder'*) die "Thư mục không có file JPEG hoặc PNG nào." ;;
        'A file'*) die "Có file trong thư mục không đọc được (quyền?)." ;;
        *) die "File nhãn có dòng không ghi mức FIX, WATCH hoặc OK (dòng $(grep -oE 'Line [0-9]+ of the labels' "$out" | head -1 | tr -dc 0-9))." ;;
      esac
    fi
  done
  die "Job không chạy xong. API và Postgres có đang chạy không? Image có phải bản mới không (lg-update.sh main)?"
fi
echo
sed -n '/^=== design-measure ===$/,/^=== design-measure: end ===$/p' "$out" | sed '1d;$d'
