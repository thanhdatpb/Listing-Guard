#!/usr/bin/env bash
# The baseline of the React-only app (docs/ui-baseline/): a local PostgreSQL with the synthetic fixture, the built JAR, then
# web/e2e/baseline.spec.ts. Linux only (it installs PostgreSQL through scripts/test-db-local.sh). Needs the JAR
# (./mvnw -B -pl api -am -DskipTests package), Java 21, Node >= 22 and Chromium for Playwright.
# For an already running local synthetic DB, supply LG_TEST_JDBC_{URL,USER,PASSWORD} and a readable LG_PG_LOG.
# Configure that server with log_statement=all before invoking this script.
#
#   scripts/ui-journeys/react-baseline.sh <output-directory>
#
# It writes baseline.json and baseline.md to the output directory and leaves the report to be copied into docs/ui-baseline/.
set -euo pipefail
cd "$(dirname "$0")/../.."
out="$(mkdir -p "${1:?output directory}" && cd "$1" && pwd)"
if [ -z "${LG_TEST_JDBC_URL:-}" ]; then
  database_env="$(scripts/test-db-local.sh)"
  eval "$database_env"
  if [ "$(id -u)" -eq 0 ]; then
    data="${LG_TEST_PGDATA:-/var/lib/postgresql/listing-guard-test}"
  else
    data="${LG_TEST_PGDATA:-$HOME/.cache/listing-guard/pgdata}"
  fi
  LG_PG_LOG="$data/server.log"
  configure_logging=true
fi

[[ "$LG_TEST_JDBC_URL" =~ ^jdbc:postgresql://127\.0\.0\.1:[0-9]+/lg_(test|perf)_[a-zA-Z0-9_]+$ ]] || {
  echo "Use a local synthetic database named lg_test_* or lg_perf_*." >&2
  exit 1
}
export PGPASSWORD="$LG_TEST_JDBC_PASSWORD"
pg() { psql "${LG_TEST_JDBC_URL#jdbc:}" -U "$LG_TEST_JDBC_USER" -v ON_ERROR_STOP=1 "$@"; }
if [ "${configure_logging:-false}" = true ]; then
  pg -qc "ALTER SYSTEM SET log_statement = 'all'" -c "SELECT pg_reload_conf()" >/dev/null
fi
if [[ ! -r "${LG_PG_LOG:-}" ]] || [[ "$(pg -Atc 'SHOW log_statement')" != all ]]; then
  echo "SQL measurement requires a readable LG_PG_LOG and log_statement=all." >&2
  exit 1
fi

export LISTING_GUARD_PHRASE_SCREENING_ENABLED=true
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
trap 'kill "$server" 2>/dev/null || true' EXIT
wait_up
kill "$server"; wait "$server" 2>/dev/null || true
scripts/ui-journeys/seed.sh > "$out/seed.log" 2>&1
LG_UX_AUDIT_AUTO_START=false scripts/ui-journeys/serve.sh "$port" > "$out/server.log" 2>&1 &
server=$!
wait_up

cd web
export LG_WEB_E2E_URL="http://127.0.0.1:$port" LG_WEB_E2E_LOG="$out/server.log" LG_PG_LOG LG_BASELINE_OUT="$out/baseline.json"
status=0
npx playwright test baseline.spec.ts --reporter=line || status=$?
[ -f "$out/baseline.json" ] && node scripts/baseline-report.mjs "$out/baseline.json" "$out/baseline.md"
exit "$status"
