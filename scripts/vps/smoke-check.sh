#!/usr/bin/env bash
# smoke-check.sh — smoke test after deploy for Listing Guard (docs/deploy-vps.md, OPS-1).
#
# Checks a running deployment on its loopback port and prints one row per step. It only
# needs curl and jq for the HTTP checks; the Flyway step also uses the database, through
# `docker compose exec postgres psql` when that works, else a local `psql`.
#
#   scripts/vps/smoke-check.sh [--env FILE] [--base http://127.0.0.1:18080]
#   LG_REPO=... LG_ENV_FILE=... LG_SMOKE_BASE=... LG_SMOKE_API_KEY=... scripts/vps/smoke-check.sh
#
# It reads API_PORT, LG_SMOKE_API_KEY (optional) and LISTING_GUARD_APP_WEB_ENABLED from
# the deployment's .env (default: $LG_REPO/.env). The key is never printed. Without a key
# the steps that need one are skipped and reported as "bỏ qua".
# Exit code: 0 when every step that ran passed, 1 when any step failed.
set -euo pipefail

# ---- configuration ----
SCRIPT_DIR=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
if [[ -n ${LG_REPO:-} ]]; then
  REPO=$LG_REPO
elif [[ $SCRIPT_DIR == */scripts/vps ]]; then
  REPO=${SCRIPT_DIR%/scripts/vps}
elif [[ -r $HOME/listing-guard/.env ]]; then
  REPO=$HOME/listing-guard
else
  REPO=$PWD
fi
ENV_FILE=${LG_ENV_FILE:-}
if [[ -z $ENV_FILE ]]; then
  if [[ -r $REPO/.env ]]; then ENV_FILE=$REPO/.env; elif [[ -r $PWD/.env ]]; then ENV_FILE=$PWD/.env; fi
fi
BASE=${LG_SMOKE_BASE:-}
TIMEOUT=${LG_SMOKE_TIMEOUT:-10}
MIGRATIONS_DIR=$REPO/api/src/main/resources/db/migration

while [[ $# -gt 0 ]]; do
  case $1 in
    --env) ENV_FILE=${2:?--env needs a file}; shift 2 ;;
    --base) BASE=${2:?--base needs a URL}; shift 2 ;;
    -h|--help) sed -n '2,/^set -euo/p' "$0" | sed '$d' | sed 's/^# \{0,1\}//'; exit 0 ;;
    *) echo "unknown option: $1 (use --help)" >&2; exit 2 ;;
  esac
done

env_get() {   # $1 key, $2 default: one KEY=value line of the .env, quotes stripped
  local file=${ENV_FILE:-} value=""
  if [[ -n $file && -r $file ]]; then
    value=$(awk -F= -v k="$1" '$1==k {v=substr($0, index($0,"=")+1); gsub(/^"|"$/, "", v); gsub(/^'"'"'|'"'"'$/, "", v); print v; exit}' "$file")
  fi
  printf '%s' "${value:-$2}"
}

PORT=$(env_get API_PORT 8080)
BASE=${BASE:-http://127.0.0.1:$PORT}
BASE=${BASE%/}
KEY=${LG_SMOKE_API_KEY:-$(env_get LG_SMOKE_API_KEY "")}
APP_WEB=$(env_get LISTING_GUARD_APP_WEB_ENABLED false)

# ---- results table ----
declare -a ROW_NAME=() ROW_RESULT=() ROW_DETAIL=()
record() { ROW_NAME+=("$1"); ROW_RESULT+=("$2"); ROW_DETAIL+=("$3"); }
pass() { record "$1" "ĐẠT" "$2"; }
fail() { record "$1" "HỎNG" "$2"; FAILED=1; }
skip() { record "$1" "bỏ qua" "$2"; }
FAILED=0

http_code() {   # $1 url, $2.. extra curl args: the status, or 000 when curl fails
  local url=$1; shift
  curl -q -s -o /dev/null -m "$TIMEOUT" -w '%{http_code}' "$@" "$url" 2>/dev/null || echo 000
}
http_code_and_loc() {   # $1 url: in "CODE LOCATION" (LOCATION rỗng khi không chuyển hướng)
  curl -q -s -o /dev/null -m "$TIMEOUT" -w '%{http_code} %{redirect_url}' "$1" 2>/dev/null || printf '000 '
}
# curl resolves relative redirects without following them. Compare the complete
# authority and scheme, ignoring only the default port and hostname casing.
# Never print Location, which may include a sensitive query string.
redirect_path() {
  local url='^(https?)://([^/?#@]+)(/[^?#]*)?(\?[^#]*)?$'
  local location=$1 scheme authority path base_authority base_path default_port
  [[ $location =~ $url ]] || return 1
  scheme=${BASH_REMATCH[1]} authority=${BASH_REMATCH[2],,} path=${BASH_REMATCH[3]:-/}
  [[ $BASE =~ $url && ${BASH_REMATCH[1]} == "$scheme" ]] || return 1
  base_authority=${BASH_REMATCH[2],,} base_path=${BASH_REMATCH[3]}
  if [[ $scheme == http ]]; then default_port=:80; else default_port=:443; fi
  [[ ${authority%"$default_port"} == "${base_authority%"$default_port"}" && $path == "$base_path/"* ]] || return 1
  printf '%s' "${path#"$base_path"}"
}
http_body() {   # $1 url, $2.. extra curl args: the body, empty when curl fails
  local url=$1; shift
  curl -q -s -m "$TIMEOUT" "$@" "$url" 2>/dev/null || true
}

# ---- 1. /health ----
health_body=$(http_body "$BASE/health")
health_status=$(printf '%s' "$health_body" | jq -r '.status // empty' 2>/dev/null || true)
if [[ $health_status == UP ]]; then
  pass "/health" "200, status UP"
else
  code=$(http_code "$BASE/health")
  fail "/health" "trả $code (muốn 200, status UP)"
fi

# ---- 2. /api/v1/capabilities: no key -> 401, with key -> 200 ----
code=$(http_code "$BASE/api/v1/capabilities")
if [[ $code == 401 ]]; then
  pass "/api/v1/capabilities (không key)" "401"
else
  fail "/api/v1/capabilities (không key)" "trả $code (muốn 401)"
fi
if [[ -z $KEY ]]; then
  skip "/api/v1/capabilities (có key)" "không có LG_SMOKE_API_KEY"
else
  code=$(http_code "$BASE/api/v1/capabilities" -H "X-API-Key: $KEY")
  if [[ $code == 200 ]]; then
    pass "/api/v1/capabilities (có key)" "200"
  else
    fail "/api/v1/capabilities (có key)" "trả $code (muốn 200)"
  fi
fi

# ---- 3. /: public sign-in page (or the signed-in app) ----
read -r root_code root_loc < <(http_code_and_loc "$BASE/") || true
case $root_code in
  200) pass "/" "200 (sign-in page)" ;;
  302|303)
    root_path=$(redirect_path "$root_loc") || root_path=
    if [[ $root_path == /app/ ]] || [[ $APP_WEB != true && $root_path == /console/ ]]; then
      pass "/" "$root_code đến $root_path (đã đăng nhập)"
    else
      fail "/" "$root_code đến đích không hợp lệ (muốn /app/, hoặc /console/ khi APP_WEB tắt)"
    fi ;;
  *) fail "/" "returned $root_code (expected 200 or 302/303 to /app/)" ;;
esac

# ---- 4. /app/ ----
if [[ $APP_WEB != true ]]; then
  skip "/app/" "APP_WEB tắt (LISTING_GUARD_APP_WEB_ENABLED=$APP_WEB)"
else
  read -r app_code app_loc < <(http_code_and_loc "$BASE/app/") || true
  case $app_code in
    200) pass "/app/" "200" ;;
    302|303)
      app_path=$(redirect_path "$app_loc") || app_path=
      case $app_path in
        /|/login|/console/login) pass "/app/" "$app_code về trang đăng nhập ($app_path)" ;;
        *) fail "/app/" "$app_code đến đích không hợp lệ (muốn trang đăng nhập cùng origin)" ;;
      esac ;;
    *) fail "/app/" "trả $app_code (muốn 200 hoặc 302/303 về trang đăng nhập)" ;;
  esac
fi

# ---- 5. /console/ ----
code=$(http_code "$BASE/console/")
if [[ $code == 200 || $code == 302 ]]; then
  pass "/console/" "$code (200 đã đăng nhập, 302 về trang đăng nhập)"
else
  fail "/console/" "trả $code (muốn 200 hoặc 302)"
fi

# ---- 6. POST /api/v1/checks ----
# The synthetic listing of ApiExamples.ETSY_REQUEST: a test posts it to the real endpoint,
# so it cannot drift from what the API accepts.
read -r -d '' CHECK_BODY <<'EOF' || true
{"marketplace":"ETSY","listing":{"title":"Handmade Ceramic Mug","description":"Hand-thrown stoneware mug, 350 ml.","tags":["mug","Mug","gift_idea"],"price":{"amount":1999,"divisor":100,"currency_code":"USD"},"taxonomy_path":["Home & Living","Kitchen & Dining","Mugs"],"materials":["stoneware"],"images":["https://example.com/mug-1.jpg"],"quantity":0}}
EOF
if [[ -z $KEY ]]; then
  skip "POST /api/v1/checks" "không có LG_SMOKE_API_KEY"
else
  check_body=$(curl -q -s -m "$TIMEOUT" -H "X-API-Key: $KEY" -H 'Content-Type: application/json' \
    -d "$CHECK_BODY" -w '\n%{http_code}' "$BASE/api/v1/checks" 2>/dev/null || true)
  check_code=$(printf '%s' "$check_body" | tail -1)
  check_json=$(printf '%s' "$check_body" | head -n -1)
  ruleset=$(printf '%s' "$check_json" | jq -r '.rulesetVersion // empty' 2>/dev/null || true)
  if [[ $check_code == 200 && -n $ruleset ]]; then
    pass "POST /api/v1/checks" "200, rulesetVersion $ruleset"
  elif [[ $check_code == 200 ]]; then
    fail "POST /api/v1/checks" "200 nhưng không có rulesetVersion"
  else
    fail "POST /api/v1/checks" "trả $check_code (muốn 200)"
  fi
fi

# ---- 6. Flyway: the database is at the largest migration of the image ----
# The image is built from the checkout, so its migrations are the checkout's.
max_migration() {
  local f n max=0
  for f in "$MIGRATIONS_DIR"/V*__*.sql; do
    [[ -e $f ]] || continue
    n=${f##*/V}; n=${n%%__*}
    [[ $n =~ ^[0-9]+$ ]] && (( n > max )) && max=$n
  done
  if (( max == 0 )) && command -v git >/dev/null && git -C "$REPO" rev-parse --is-inside-work-tree >/dev/null 2>&1; then
    local list
    list=$(git -C "$REPO" ls-tree --name-only HEAD api/src/main/resources/db/migration/ | sed -nE 's#.*/V([0-9]+)__.*#\1#p')
    max=$(printf '%s' "$list" | sort -n | tail -1)
  fi
  printf '%s' "${max:-}"
}
db_flyway() {   # the largest successful migration in the database, empty when it cannot be read
  local sql="select coalesce(max(version::int),0) from flyway_schema_history where success and version ~ '^[0-9]+\$';"
  local v=""
  if command -v docker >/dev/null && [[ -r $REPO/docker-compose.prod.yml ]]; then
    v=$(cd "$REPO" && docker compose --profile prod exec -T postgres sh -c 'psql -U "$POSTGRES_USER" -d "$POSTGRES_DB" -v ON_ERROR_STOP=1 -At' <<< "$sql" 2>/dev/null | tr -d '[:space:]') || v=""
  fi
  if [[ -z $v ]] && command -v psql >/dev/null; then
    local user db host port
    user=$(env_get POSTGRES_USER listingguard); db=$(env_get POSTGRES_DB listingguard)
    host=${LG_SMOKE_PGHOST:-127.0.0.1}; port=${LG_SMOKE_PGPORT:-5432}
    v=$(PGPASSWORD=$(env_get POSTGRES_PASSWORD "") psql -h "$host" -p "$port" -U "$user" -d "$db" -v ON_ERROR_STOP=1 -At -c "$sql" 2>/dev/null | tr -d '[:space:]' || true)
  fi
  printf '%s' "$v"
}
expected=$(max_migration)
if [[ -z $expected ]]; then
  skip "Flyway trong DB" "không đọc được migration trong $REPO"
else
  actual=$(db_flyway)
  if [[ -z $actual ]]; then
    skip "Flyway trong DB" "không đọc được database (cần docker compose hoặc psql)"
  elif [[ $actual == "$expected" ]]; then
    pass "Flyway trong DB" "V$actual, bằng migration lớn nhất V$expected"
  else
    fail "Flyway trong DB" "V$actual, migration lớn nhất là V$expected"
  fi
fi

# ---- 7. MCP server (ADR-145): when it is on, /mcp refuses a request without a sign-in ----
if [[ -z $(env_get LISTING_GUARD_MCP_PUBLIC_HOST "") ]]; then
  skip "MCP /mcp (không đăng nhập)" "chưa bật (LISTING_GUARD_MCP_PUBLIC_HOST trống)"
elif ! grep -q '^  mcp:' "$REPO/docker-compose.prod.yml" 2>/dev/null; then
  skip "MCP /mcp (không đăng nhập)" "commit này chưa có MCP server"
else
  # no published port: asked from inside its own container
  code=$(cd "$REPO" && docker compose --profile prod --profile mcp exec -T mcp \
    curl -s -o /dev/null -m "$TIMEOUT" -w '%{http_code}' -X POST http://127.0.0.1:8765/mcp 2>/dev/null || true)
  if [[ $code == 401 ]]; then
    pass "MCP /mcp (không đăng nhập)" "401"
  else
    fail "MCP /mcp (không đăng nhập)" "trả ${code:-không trả lời} (muốn 401)"
  fi
fi

# ---- report ----
printf '\n%-38s %-8s %s\n' "bước" "kết quả" "chi tiết"
printf '%-38s %-8s %s\n' "--------------------------------------" "--------" "--------"
ok=0; skipped=0
for i in "${!ROW_NAME[@]}"; do
  printf '%-38s %-8s %s\n' "${ROW_NAME[$i]}" "${ROW_RESULT[$i]}" "${ROW_DETAIL[$i]}"
  [[ ${ROW_RESULT[$i]} == "ĐẠT" ]] && ok=$((ok+1))
  [[ ${ROW_RESULT[$i]} == "bỏ qua" ]] && skipped=$((skipped+1))
done
printf '\n%d bước: %d ĐẠT, %d bỏ qua, %d HỎNG\n' "${#ROW_NAME[@]}" "$ok" "$skipped" "$(( ${#ROW_NAME[@]} - ok - skipped ))"
if [[ $FAILED -ne 0 ]]; then
  echo "smoke-check: HỎNG" >&2
  exit 1
fi
echo "smoke-check: ĐẠT"
