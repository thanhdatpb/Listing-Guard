#!/usr/bin/env bash
# restore-test.sh — restore.sh và restore-drill.sh phục hồi được dump có GRANT cho một role mà máy mới không có (ADR-137, câu 5).
# Cần Docker; database là một container tạm, mọi dữ liệu là dữ liệu bịa.
#
#   bash scripts/vps/restore-test.sh
set -euo pipefail

ROOT=$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)
TMP=$(mktemp -d "${TMPDIR:-/tmp}/restore-test.XXXXXX")
export SERVER=lg-restore-test-$$
export REAL_DOCKER; REAL_DOCKER=$(command -v docker)
trap '"$REAL_DOCKER" rm -fv "$SERVER" >/dev/null 2>&1 || true; rm -rf -- "${TMP:?}"' EXIT
fail() { echo "FAIL: $1"; [[ ! -s $TMP/out ]] || cat "$TMP/out"; exit 1; }

# một bản sao của repo chỉ gồm những file hai script đọc
REPO=$TMP/repo
DUMP=$REPO/backups/listing-guard-20260101000000.dump
mkdir -p "$REPO/deploy/oracle" "$REPO/scripts/vps" "$REPO/backups" "$TMP/bin"
cp "$ROOT/deploy/oracle/restore.sh" "$REPO/deploy/oracle/"
cp "$ROOT/scripts/vps/restore-drill.sh" "$REPO/scripts/vps/"
cp "$ROOT/docker-compose.prod.yml" "$REPO/"
: > "$REPO/.env"
IMAGE=$(sed -n '/^  postgres:/,/^  [a-z]/s/^    image: //p' "$ROOT/docker-compose.prod.yml" | head -1)

# máy đã làm ra dump: một bảng được cấp quyền cho một role riêng (như lg_eval của runbook đo)
"$REAL_DOCKER" run -d --name "$SERVER" -e POSTGRES_USER=lg -e POSTGRES_PASSWORD=made-up -e POSTGRES_DB=lg "$IMAGE" >/dev/null
for _ in {1..60}; do "$REAL_DOCKER" exec "$SERVER" pg_isready -q -h 127.0.0.1 -U lg -d lg && break; sleep 1; done
sql() { "$REAL_DOCKER" exec -i "$SERVER" psql -X -q -At -v ON_ERROR_STOP=1 -U lg -d lg; }
sql <<'SQL'
CREATE TABLE made_up (id int PRIMARY KEY, word text NOT NULL);
INSERT INTO made_up VALUES (1, 'zonqora'), (2, 'velmira');
CREATE ROLE report_reader;
GRANT SELECT ON made_up TO report_reader;
SQL
"$REAL_DOCKER" exec "$SERVER" pg_dump -U lg -d lg -Fc > "$DUMP"
# máy mới: không có role đó
echo 'DROP TABLE made_up; DROP ROLE report_reader;' | sql

# dump thật sự nêu role ấy: phục hồi giữ quyền thì dừng
if "$REAL_DOCKER" exec -i "$SERVER" pg_restore -U lg -d lg --no-owner --clean --if-exists --exit-on-error < "$DUMP" > "$TMP/out" 2>&1; then
  fail 'dump không nêu role thiếu'
fi
grep -q 'role "report_reader" does not exist' "$TMP/out" || fail 'phục hồi dừng vì lý do khác'

# restore.sh thật: lệnh `docker compose ... exec -T postgres` của nó chạy trong container, stop và up không có gì để làm
cat > "$TMP/bin/docker" <<'EOF'
#!/usr/bin/env bash
# Keep the drill's socket-only bootstrap server up long enough for a readiness probe to see it.
if [[ $1 == run && ${4:-} == listing-guard-restore-drill-* ]]; then
  shift
  exec "$REAL_DOCKER" run --entrypoint bash "$@" -c '
    echo "sleep 4" > /docker-entrypoint-initdb.d/hold-startup.sh
    exec docker-entrypoint.sh postgres
  '
fi
if [[ $1 == exec && ${2:-} == -i && ${3:-} == listing-guard-restore-drill-* && ${4:-} == pg_restore ]]; then
  "$REAL_DOCKER" exec "$3" pg_isready -q -h 127.0.0.1 -U drill -d drill ||
    { echo 'Restore started before PostgreSQL was ready over TCP' >&2; exit 1; }
fi
[[ $1 == compose ]] || exec "$REAL_DOCKER" "$@"
shift
while [[ $1 == --env-file || $1 == -f || $1 == --profile ]]; do shift 2; done
case "$1 ${2:-} ${3:-}" in
  'exec -T postgres') shift 3; exec "$REAL_DOCKER" exec -i "$SERVER" "$@" ;;
  'stop api '*|'up -d api') exit 0 ;;
esac
echo "unexpected: compose $*" >&2; exit 1
EOF
chmod +x "$TMP/bin/docker"
PATH=$TMP/bin:$PATH ENV_FILE=$REPO/.env bash "$REPO/deploy/oracle/restore.sh" "$DUMP" --yes > "$TMP/out" 2>&1 || fail 'restore.sh dừng'
[[ $(echo 'SELECT count(*) FROM made_up;' | sql) == 2 ]] || fail 'restore.sh không phục hồi dữ liệu'

# restore-drill.sh thật, với cùng dump, trong container riêng của nó (nó cần python3 để chọn cổng)
if ! python3 -c '' 2>/dev/null; then
  mkdir "$TMP/py"; printf '#!/usr/bin/env bash\nset -o pipefail\npython "$@" | tr -d "\\r"\n' > "$TMP/py/python3"; chmod +x "$TMP/py/python3"
  PATH=$TMP/py:$PATH
fi
PATH=$TMP/bin:$PATH ENV_FILE=$REPO/.env bash "$REPO/scripts/vps/restore-drill.sh" > "$TMP/out" 2>&1 || fail 'restore-drill.sh dừng'
grep -q 'Restore drill passed' "$TMP/out" || fail 'restore-drill.sh không nói đạt'

echo 'restore-test: PASS'
