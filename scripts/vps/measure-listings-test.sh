#!/usr/bin/env bash
# measure-listings-test.sh — test của scripts/vps/measure-listings.sh, không cần Docker: `docker` là bản giả. Câu SQL thật chạy trên schema thật trong
# MeasureListingsSqlTest (module api).
set -euo pipefail
ROOT=$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)
SCRIPT=$ROOT/scripts/vps/measure-listings.sh
SQL=$ROOT/scripts/vps/measure-listings.sql
TMP=$(mktemp -d "${TMPDIR:-/tmp}/measure-listings-test.XXXXXX")
trap 'rm -rf -- "${TMP:?}"' EXIT
export FAKE=$TMP/fake LG_REPO=$TMP/repo TMPDIR=$TMP/tmp
mkdir -p "$FAKE" "$LG_REPO" "$TMPDIR" "$TMP/bin"
touch "$LG_REPO/.env"
cat > "$TMP/bin/docker" <<'EOF'
#!/usr/bin/env bash
printf '%s\n' "$*" > "$FAKE/calls"
cat > "$FAKE/sql"
case $(cat "$FAKE/mode") in
  ok) printf 'Tất cả: 3 listing\n' ;;
  slow) sleep 20 ;;
  statement) echo 'ERROR:  canceling statement due to statement timeout' >&2; exit 3 ;;
  lock) echo 'ERROR:  canceling statement due to lock timeout' >&2; exit 3 ;;
  busy) echo 'ERROR:  role "lg_measure_tmp" already exists' >&2; exit 3 ;;
  old) echo 'ERROR:  column au.readings_hash does not exist secret-word' >&2; exit 3 ;;
  down) echo 'service "postgres" is not running secret-word' >&2; exit 1 ;;
esac
EOF
chmod +x "$TMP/bin/docker"; export PATH=$TMP/bin:$PATH
fail() { echo "FAIL: $1"; cat "$TMP/out"; exit 1; }
run() { local mode=$1 rc=0; shift; echo "$mode" > "$FAKE/mode"; : > "$FAKE/calls"; : > "$FAKE/sql"
  bash "$SCRIPT" "$@" > "$TMP/out" 2>&1 < /dev/null || rc=$?; echo $rc > "$TMP/rc"
  ! grep -q 'secret-' "$TMP/out" || fail 'đã in dòng lỗi của database'
  [[ -z $(ls -A "$TMPDIR") ]] || fail 'để lại file tạm'; }
ok() { [[ $(cat "$TMP/rc") == 0 ]] || fail "$1"; }
no() { [[ $(cat "$TMP/rc") != 0 ]] || fail "$1: phải trả lỗi"; }
says() { grep -qF -- "$1" "$TMP/out" || fail "không nói: $1"; }

run ok; ok 'một lượt đo'; says 'Tất cả: 3 listing'; says 'Không có gì được ghi vào database'
cmp -s "$FAKE/sql" "$SQL" || fail 'không gửi đúng measure-listings.sql'
grep -qF -- 'compose --profile prod exec -T postgres' "$FAKE/calls" || fail 'không chạy trong container postgres'

# câu SQL: không giữ lại gì, có giới hạn thời gian, đọc bằng vai trò không đăng nhập được và không có cột nào chứa nội dung
[[ $(tail -n 1 "$SQL") == 'ROLLBACK;' ]] || fail 'không kết thúc bằng ROLLBACK'
! grep -qE '^COMMIT' "$SQL" || fail 'có COMMIT'
for want in "SET LOCAL statement_timeout = '240s';" 'CREATE ROLE lg_measure_tmp NOLOGIN;' 'SET LOCAL ROLE lg_measure_tmp;' 'SET TRANSACTION READ ONLY;'; do
  grep -qxF -- "$want" "$SQL" || fail "thiếu: $want"; done
grants=$(grep '^GRANT SELECT' "$SQL")
! grep -qwE 'title|sku|mark|message|suggestion|name|description|serial|email' <<<"$grants" || fail 'vai trò đọc được cột nội dung'
[[ $(grep -c '^GRANT SELECT (' "$SQL") == $(grep -c '^GRANT SELECT' "$SQL") ]] || fail 'có GRANT cả bảng'

LG_MEASURE_SECONDS=1 run slow; no 'quá giờ'; says 'Đo quá 1 giây'
run statement; no 'statement timeout'; says 'quá 4 phút'
run lock; no 'lock timeout'; says 'Database đang bận'
run busy; no 'lượt đo khác'; says 'Database đang bận'
run old; no 'database cũ'; says 'lg-update.sh main'
run down; no 'postgres tắt'; says 'docker compose ps'
run ok extra; no 'tham số lạ'
LG_REPO=$TMP/none run ok; no 'không có repo'
echo 'measure-listings-test: PASS'
