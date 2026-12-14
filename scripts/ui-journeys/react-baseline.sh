#!/usr/bin/env bash
# The baseline of the React-only app (docs/ui-baseline/): a local PostgreSQL with the synthetic fixture, the built JAR, then
# web/e2e/baseline.spec.ts. Linux only (it installs PostgreSQL through scripts/test-db-local.sh). Needs the JAR
# (./mvnw -B -pl api -am -DskipTests package), Java 21, Node >= 22 and Chromium for Playwright (LG_CHROMIUM_PATH if it is not downloaded).
#
#   scripts/ui-journeys/react-baseline.sh <output-directory>
#
# It writes baseline.json and baseline.md to the output directory and leaves the report to be copied into docs/ui-baseline/.
set -euo pipefail
cd "$(dirname "$0")/../.."
out="$(mkdir -p "${1:?output directory}" && cd "$1" && pwd)"
eval "$(scripts/test-db-local.sh)"
data="${LG_TEST_PGDATA:-/var/lib/postgresql/listing-guard-test}"
export PGPASSWORD="$LG_TEST_JDBC_PASSWORD"
psql "${LG_TEST_JDBC_URL#jdbc:}" -U "$LG_TEST_JDBC_USER" -qc "ALTER SYSTEM SET log_statement = 'all'" -c "SELECT pg_reload_conf()" >/dev/null

port=8099
wait_up() {
  for _ in $(seq 1 120); do
    curl -fs "http://127.0.0.1:$port/health" 2>/dev/null | grep -q UP && return 0
    sleep 2
  done
  echo "the server did not come up" >&2
  exit 1
}
# First start makes the schema (Flyway); the fixture is loaded; the second start reads it.
LG_UX_AUDIT_AUTO_START=false scripts/ui-journeys/serve.sh "$port" > "$out/server-first.log" 2>&1 &
server=$!
wait_up
kill "$server"; wait "$server" 2>/dev/null || true
scripts/ui-journeys/seed.sh > "$out/seed.log" 2>&1
LG_UX_AUDIT_AUTO_START=false scripts/ui-journeys/serve.sh "$port" > "$out/server.log" 2>&1 &
server=$!
trap 'kill "$server" 2>/dev/null || true' EXIT
wait_up

cd web
export LG_WEB_E2E_URL="http://127.0.0.1:$port" LG_WEB_E2E_LOG="$out/server.log" LG_PG_LOG="$data/server.log" LG_BASELINE_OUT="$out/baseline.json"
status=0
npx playwright test baseline.spec.ts --reporter=line || status=$?
[ -f "$out/baseline.json" ] && node scripts/baseline-report.mjs "$out/baseline.json" "$out/baseline.md"
exit "$status"
