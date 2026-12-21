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
follow=$(env_get TRADEMARK_FOLLOW_ACTIVATION)
if [[ ${follow:-false} == true && -n $version ]]; then
  report FAIL 'Choose a pinned catalog or follow activation'
elif [[ ${follow:-false} != true && ( -z $version || $version == demo-* || $version == REPLACE* ) ]]; then
  report FAIL 'Pinned trademark catalog is missing or demo'
else
  catalog_status=0
  bash "$ROOT/scripts/vps/trademark-readiness.sh" --compose --env-file "$ENV_FILE" --json >/dev/null || catalog_status=$?
  case $catalog_status in
    0) report PASS 'Trademark catalog inventory and runtime verified' ;;
    2) report WARN 'Catalog inventory found; verify the serving runtime using trademark-readiness.sh' ;;
    *) report FAIL 'Trademark catalog unavailable or inventory check failed' ;;
  esac
fi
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
if [[ $(env_get LISTING_GUARD_WORKSPACE_PROJECTS_ENABLED) == true && $(env_get LISTING_GUARD_WORKSPACE_ALERTS_MODE) == project &&
      $(env_get LISTING_GUARD_CONSOLE_ENABLED) == true && $(env_get LISTING_GUARD_WORKSPACE_ENABLED) == true &&
      $(env_get LISTING_GUARD_WORKSPACE_AUDIT_ENABLED) == true ]]; then
  report PASS 'Project alert recording configured'
else report WARN 'Project alert recording not configured'; fi
auto_start=$(env_get LISTING_GUARD_WORKSPACE_AUDIT_AUTO_START)
if [[ $(env_get LISTING_GUARD_WORKSPACE_AUDIT_ENABLED) == true && ${auto_start:-true} == true ]]; then
  report PASS 'Background audit worker configured; confirm it in Settings'
else report FAIL 'Background audit worker disabled'; fi
if [[ $(env_get LISTING_GUARD_WORKSPACE_ALERTS_EMAIL_ENABLED) == true ]]; then
  report WARN 'Optional email enabled; delivery has not been tested'
else report PASS 'Optional email delivery disabled'; fi
if [[ $(env_get LISTING_GUARD_WORKSPACE_ASSETS_ENABLED) == true && -n $(env_get LISTING_GUARD_AI_SIDECAR_BASE_URL) ]]; then
  report WARN 'Optional OCR configured; verify sidecar health separately'
else report PASS 'Optional OCR not configured'; fi
exit "$failed"
