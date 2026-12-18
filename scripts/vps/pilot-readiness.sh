#!/usr/bin/env bash
set -euo pipefail
ROOT=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/../.." && pwd)
ENV_FILE=${ENV_FILE:-$ROOT/.env}
[[ -r $ENV_FILE ]] || { echo 'FAIL .env unreadable'; exit 1; }
env_get() { awk -F= -v k="$1" '$1==k {print substr($0,index($0,"=")+1); exit}' "$ENV_FILE" | tr -d '\r' | sed -e 's/^"//' -e 's/"$//'; }
failed=0
report() { printf '%-5s %s\n' "$1" "$2"; [[ $1 != FAIL ]] || failed=1; }
port=$(env_get API_PORT); port=${port:-8080}
health=$(curl -fsS -m 10 "http://127.0.0.1:$port/health" 2>/dev/null || true)
if [[ $health == *'"UP"'* ]]; then report PASS '/health is UP'; else report FAIL '/health is not UP'; fi
version=$(env_get TRADEMARK_CATALOG_VERSION)
if [[ -z $version || $version == demo-* || $version == REPLACE* ]]; then
  report FAIL 'Pinned trademark catalog is missing or demo'
elif command -v docker >/dev/null && docker compose --env-file "$ENV_FILE" -f "$ROOT/docker-compose.prod.yml" --profile prod exec -T postgres \
    sh -c 'psql -U "$POSTGRES_USER" -d "$POSTGRES_DB" -At -v ON_ERROR_STOP=1 -v version="$1" -c "SELECT 1 FROM trademark_catalog_version WHERE version = :'\''version'\'' LIMIT 1"' sh "$version" 2>/dev/null | grep -qx 1; then
  report PASS 'Pinned trademark catalog exists'
else report FAIL 'Pinned trademark catalog not found (or database unavailable)'; fi
mapfile -t dumps < <(find "$ROOT/backups" -maxdepth 1 -name 'listing-guard-*.dump' -type f 2>/dev/null | sort -r)
if (( ${#dumps[@]} )) && (( $(date +%s) - $(stat -c %Y "${dumps[0]}") < 93600 )); then
  report PASS 'Local dump is under 26 h old'
else report FAIL 'Local dump missing or at least 26 h old'; fi
repository=$(env_get RESTIC_REPOSITORY)
if [[ -n $repository && $repository != REPLACE* ]]; then
  export RESTIC_REPOSITORY=$repository RESTIC_PASSWORD_FILE AWS_ACCESS_KEY_ID AWS_SECRET_ACCESS_KEY
  RESTIC_PASSWORD_FILE=$(env_get RESTIC_PASSWORD_FILE); AWS_ACCESS_KEY_ID=$(env_get AWS_ACCESS_KEY_ID)
  AWS_SECRET_ACCESS_KEY=$(env_get AWS_SECRET_ACCESS_KEY)
  snapshot_time=$(restic snapshots --tag listing-guard-pilot --latest 1 --json 2>/dev/null | python3 -c 'import json,sys,datetime; a=json.load(sys.stdin); print(int(datetime.datetime.fromisoformat(a[0]["time"].replace("Z","+00:00")).timestamp()) if a else 0)' 2>/dev/null || echo 0)
  if (( $(date +%s) - snapshot_time < 93600 && snapshot_time > 0 )); then report PASS 'Off-site snapshot is under 26 h old';
  else report FAIL 'Off-site snapshot missing or at least 26 h old'; fi
else report WARN 'Off-site repository not configured'; fi
disk=$(df -P "$ROOT" | awk 'NR==2 {gsub(/%/,"",$5); print $5}')
if (( disk >= 85 )); then report FAIL "Disk usage $disk%"; elif (( disk >= 70 )); then report WARN "Disk usage $disk%";
else report PASS "Disk usage $disk%"; fi
ram=$(awk '/MemAvailable:/ {print int($2/1024)}' /proc/meminfo)
if [[ -n $ram ]]; then report PASS "Free RAM ${ram} MiB"; else report WARN 'Free RAM unavailable'; fi
for key in LISTING_GUARD_CONSOLE_ENABLED LISTING_GUARD_APP_NAV_ENABLED LISTING_GUARD_APP_WEB_ENABLED LISTING_GUARD_WORKSPACE_ENABLED LISTING_GUARD_WORKSPACE_AUDIT_ENABLED LISTING_GUARD_CONSOLE_PILOT; do
  if [[ $(env_get "$key") == true ]]; then report PASS "$key=true"; else report FAIL "$key must be true"; fi
done
exit "$failed"
