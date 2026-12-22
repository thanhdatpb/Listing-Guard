#!/usr/bin/env bash
# measure-designs-test.sh — test của scripts/vps/measure-designs.sh, không cần Docker: `docker` là bản giả trả lời như job design-measure.
# Bản thân job được kiểm bằng DesignMeasureJobTest.
set -euo pipefail
ROOT=$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)
SCRIPT=$ROOT/scripts/vps/measure-designs.sh
TMP=$(mktemp -d "${TMPDIR:-/tmp}/measure-designs-test.XXXXXX")
trap 'rm -rf -- "${TMP:?}"' EXIT
export FAKE=$TMP/fake LG_REPO=$TMP/repo TMPDIR=$TMP/tmp
mkdir -p "$FAKE" "$LG_REPO" "$TMPDIR" "$TMP/bin" "$TMP/designs"
touch "$LG_REPO/.env" "$TMP/designs/secret-name.png"
printf 'secret-name.png,FIX\n' > "$TMP/labels.csv"
cat > "$TMP/bin/docker" <<'EOF'
#!/usr/bin/env bash
printf '%s\n' "$*" >> "$FAKE/calls"
if [[ $1 == stop ]]; then touch "$FAKE/stopped"; exit 0; fi
case $(cat "$FAKE/mode") in
  ok) printf 'log line with secret-name.png\n=== design-measure ===\nẢnh theo mức\n=== design-measure: end ===\nlater secret-mark\n' ;;
  hang) printf '=== design-measure ===\nẢnh theo mức\n=== design-measure: end ===\n'; while [[ ! -f $FAKE/stopped ]]; do sleep 0.2; done ;;
  sidecar) printf 'secret-name.png\njava.lang.IllegalStateException: The AI sidecar is not ready: start it first\n'; exit 1 ;;
  labels) printf 'Caused by: Line 7 of the labels has no level (FIX, WATCH or OK).\n'; exit 1 ;;
  other) printf 'boom secret-mark\n'; exit 1 ;;
esac
EOF
chmod +x "$TMP/bin/docker"; export PATH=$TMP/bin:$PATH
fail() { echo "FAIL: $1"; cat "$TMP/out"; exit 1; }
run() { local mode=$1 rc=0; shift; echo "$mode" > "$FAKE/mode"; rm -f "$FAKE/stopped"; : > "$FAKE/calls"
  bash "$SCRIPT" "$@" > "$TMP/out" 2>&1 < /dev/null || rc=$?; echo $rc > "$TMP/rc"
  ! grep -q 'secret-' "$TMP/out" || fail 'đã in tên file, chữ hoặc nhãn hiệu'
  [[ -z $(ls -A "$TMPDIR") ]] || fail 'để lại file tạm'; }
ok() { [[ $(cat "$TMP/rc") == 0 ]] || fail "$1"; }
no() { [[ $(cat "$TMP/rc") != 0 ]] || fail "$1: phải trả lỗi"; }

run ok "$TMP/designs" "$TMP/labels.csv" --marketplace=amazon --no-objects; ok 'một lần đo'
grep -qF 'Ảnh theo mức' "$TMP/out" && ! grep -q '===' "$TMP/out" || fail 'không in đúng phần báo cáo'
for want in "$TMP/designs:/designs:ro" "$TMP/labels.csv:/labels.csv:ro" '--labels=/labels.csv' '--marketplace=amazon' '--objects=false' 'design-measure'; do
  grep -qF -- "$want" "$FAKE/calls" || fail "docker không nhận: $want"; done
run ok "$TMP/designs"; ok 'không có nhãn'; ! grep -q labels "$FAKE/calls" || fail 'tự thêm nhãn'
run hang "$TMP/designs"; ok 'job không tự thoát'; grep -q '^stop lg-design-measure-' "$FAKE/calls" || fail 'job không được dừng'
run sidecar "$TMP/designs"; no sidecar; grep -qF 'AI sidecar chưa sẵn sàng' "$TMP/out" || fail 'không nói sidecar'
run labels "$TMP/designs" "$TMP/labels.csv"; no labels; grep -qF 'dòng 7' "$TMP/out" || fail 'không nói dòng nhãn'
run other "$TMP/designs"; no 'lỗi khác'
run ok; no 'không có thư mục'
run ok "$TMP/none"; no 'thư mục không tồn tại'
run ok "$TMP/designs" --bogus; no 'tuỳ chọn lạ'
echo 'measure-designs-test: PASS'
