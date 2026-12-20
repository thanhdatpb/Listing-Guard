#!/usr/bin/env bash
# Uses a disposable PostgreSQL container and only fabricated rows. No host database port.
set -euo pipefail
ROOT=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/../.." && pwd)
tool="$ROOT/scripts/vps/trademark-readiness.sh"
tmp=$(mktemp -d)
container=''
cleanup() {
  if [[ -n $container ]]; then docker rm -f "$container" >/dev/null; fi
  rm -rf -- "$tmp"
}
trap cleanup EXIT
container=$(docker run -d --network none -e POSTGRES_HOST_AUTH_METHOD=trust pgvector/pgvector:pg16)
for ((attempt=0; attempt<60; attempt++)); do
  if docker exec "$container" pg_isready -h 127.0.0.1 -U postgres -q; then break; fi
  sleep 1
done
migrations="$ROOT/api/src/main/resources/db/migration"
{
  cat "$migrations"/V{15,16,18,31,32}__*.sql
  cat "$ROOT/scripts/vps/fixtures/trademark-readiness.sql"
} | docker exec -i "$container" psql -Xq -U postgres -v ON_ERROR_STOP=1

mkdir "$tmp/bin"
cat > "$tmp/bin/psql" <<'SH'
#!/usr/bin/env bash
if [[ $PGHOST == unreachable ]]; then
  printf 'psql: connection failed for %s\n' "$PGPASSWORD" >&2
  exit 2
fi
exec docker exec -i "$READINESS_FIXTURE_CONTAINER" psql -U "$PGUSER" -d "$PGDATABASE" "$@"
SH
chmod +x "$tmp/bin/psql"
export PATH="$tmp/bin:$PATH" READINESS_FIXTURE_CONTAINER="$container"
unset PGSERVICE
export PGHOST=fixture PGDATABASE=postgres PGUSER=readiness_reader
export LISTING_GUARD_TRADEMARK_ACTIVATION_FOLLOW=false

case_of() {
  local expected=$1 reason=$2 rc=0
  shift 2
  "$tool" --json "$@" > "$tmp/report" 2> "$tmp/stderr" || rc=$?
  if [[ $rc != "$expected" ]]; then cat "$tmp/report"; return 1; fi
  python3 - "$tmp/report" "$reason" <<'PY'
import json
import sys
report = json.load(open(sys.argv[1]))
assert report["reason"] == sys.argv[2], report
assert report["real_catalog_readiness"] == "UNKNOWN", report
PY
  [[ ! -s $tmp/stderr ]]
}
export LISTING_GUARD_TRADEMARK_CATALOG_VERSION=''
case_of 3 NO_CATALOG_SELECTED
LISTING_GUARD_TRADEMARK_CATALOG_VERSION=fixture-missing case_of 1 SELECTED_CATALOG_NOT_FOUND
LISTING_GUARD_TRADEMARK_CATALOG_VERSION=fixture-empty case_of 1 EMPTY_CATALOG
LISTING_GUARD_TRADEMARK_CATALOG_VERSION=demo-fixture case_of 1 DEMO_CATALOG --deep
LISTING_GUARD_TRADEMARK_CATALOG_VERSION=fixture-partial case_of 1 ENTRY_COUNT_DIFFERS_FROM_IMPORT --deep
LISTING_GUARD_TRADEMARK_CATALOG_VERSION=fixture-valid case_of 2 DEEP_OR_RUNTIME_EVIDENCE_MISSING
LISTING_GUARD_TRADEMARK_ACTIVATION_FOLLOW=true case_of 1 APPLICATION_DATABASE_MISMATCH --app-state READY --app-version fixture-old
LISTING_GUARD_TRADEMARK_ACTIVATION_FOLLOW=true case_of 0 DATABASE_INVENTORY_AND_OBSERVED_RUNTIME_AGREE \
  --deep --app-state READY --app-version fixture-valid --app-ruleset-version trademark-risk-fixture
python3 - "$tmp/report" <<'PY'
import json
import sys
report = json.load(open(sys.argv[1]))
assert report["latest_imported_version"] == "demo-fixture"
assert report["latest_activated_version"] == "fixture-valid"
assert report["configured_catalog_version"] == "NOT_CONFIGURED"
assert report["total_records"] == 3
assert report["eligible_records"] == 2
assert report["status_counts"] == {"REGISTERED": 1, "PENDING": 1, "EXPIRED": 1, "CANCELLED": 0}
assert report["duplicate_record_identifiers"] == 1
assert report["import_completion"] == "VERIFIED"
assert report["catalog_origin"] == "UNKNOWN"
assert "zonqora" not in open(sys.argv[1]).read()
PY
PGUSER=readiness_denied case_of 4 DATABASE_PERMISSION_DENIED
PGHOST=unreachable PGPASSWORD='fixture-secret-for-disclosure-test' case_of 4 DATABASE_UNAVAILABLE_OR_QUERY_FAILED
if grep -q 'fixture-secret-for-disclosure-test' "$tmp/report" "$tmp/stderr"; then exit 1; fi

rc=0
"$tool" --app-state 'fixture-secret-for-disclosure-test' > "$tmp/invalid-out" 2> "$tmp/invalid-err" || rc=$?
[[ $rc == 2 ]]
if grep -q 'fixture-secret-for-disclosure-test' "$tmp/invalid-out" "$tmp/invalid-err"; then exit 1; fi

LISTING_GUARD_TRADEMARK_CATALOG_VERSION=fixture-valid \
  "$tool" --deep --app-state READY --app-version fixture-valid > "$tmp/human"
grep -q '^VERIFIED' "$tmp/human"
echo 'trademark-readiness-test: PASS'
