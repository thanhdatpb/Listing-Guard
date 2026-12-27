#!/usr/bin/env bash
# lg-update-test.sh — test phần AI sidecar của scripts/vps/lg-update.sh, không cần Docker, mạng hay database: `docker` và `curl` là
# bản giả trong thư mục tạm, còn git là git thật trên một repo bịa.
#
#   bash scripts/vps/lg-update-test.sh
set -euo pipefail

ROOT=$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)
SCRIPT=$ROOT/scripts/vps/lg-update.sh
if ! command -v flock >/dev/null; then echo 'lg-update-test: BỎ QUA (máy không có flock)'; exit 0; fi
TMP=$(mktemp -d "${TMPDIR:-/tmp}/lg-update-test.XXXXXX")
trap 'rm -rf -- "${TMP:?}"' EXIT
mkdir -p "$TMP/bin"
export GIT_CONFIG_GLOBAL=$TMP/gitconfig GIT_CONFIG_NOSYSTEM=1
git config --global user.name test; git config --global user.email test@example.invalid
git config --global init.defaultBranch main; git config --global advice.detachedHead false

# ---- bản giả ----
cat > "$TMP/bin/docker" <<'EOF'
#!/usr/bin/env bash
# docker giả: ghi lại lời gọi cùng tag đang có trong .env, giữ trạng thái bằng file trong $FAKE
printf '%s | %s\n' "$(sed -n 's/^LISTING_GUARD_VERSION=//p' "$LG_REPO/.env")" "$*" >> "$FAKE/calls"
case $1 in
  manifest|pull) exit 1 ;;
  images|build) exit 0 ;;
  image) exit 0 ;;
  inspect) if [[ $* == *mcp-id* ]]; then echo healthy; else cat "$FAKE/sidecar"; fi; exit 0 ;;
esac
shift
while [[ $1 == --profile ]]; do shift 2; done
command=$1; shift
case $command in
  exec) if [[ $* == *pg_dump* ]]; then echo dump; else cat > /dev/null; echo 1; fi ;;
  config) [[ $* != *--services* || -f $FAKE/no-mcp-service ]] || echo mcp ;;
  build)
    if [[ $* == mcp ]]; then [[ ! -f $FAKE/mcp-bad || $(sed -n 's/^LISTING_GUARD_VERSION=//p' "$LG_REPO/.env") == 1.0.0 ]]
    else [[ ! -f $FAKE/build-bad ]]; fi ;;
  up)
    if [[ $* == *ai-sidecar* ]]; then cat "$FAKE/next-sidecar" > "$FAKE/sidecar"; exit 0; fi
    if [[ -f $FAKE/api-bad && $(sed -n 's/^LISTING_GUARD_VERSION=//p' "$LG_REPO/.env") != 1.0.0 ]]; then echo 503; else echo 200; fi > "$FAKE/health" ;;
  ps) if [[ $* == *ai-sidecar* ]]; then echo sidecar-id; elif [[ $* == *mcp* ]]; then echo mcp-id; fi ;;
esac
EOF
cat > "$TMP/bin/curl" <<'EOF'
#!/usr/bin/env bash
cat "$FAKE/health"
EOF
printf '#!/usr/bin/env bash\nexit 0\n' > "$TMP/bin/sleep"
chmod +x "$TMP/bin/docker" "$TMP/bin/curl" "$TMP/bin/sleep"
export PATH=$TMP/bin:$PATH LG_HEALTH_TIMEOUT=10 LG_SIDECAR_TIMEOUT=10

# ---- một origin bịa với một bản mới, và một máy đang chạy bản cũ ----
git init -q "$TMP/work"
mkdir -p "$TMP/work/scripts/vps" "$TMP/work/api/src/main/resources/db/migration"
printf 'echo smoke >> "$FAKE/calls"\n' > "$TMP/work/scripts/vps/smoke-check.sh"
echo 'select 1;' > "$TMP/work/api/src/main/resources/db/migration/V1__first.sql"
printf '.env\nupdate/\n' > "$TMP/work/.gitignore"
git -C "$TMP/work" add -A; git -C "$TMP/work" commit -qm one; git -C "$TMP/work" tag v1.0.0
git clone -q --bare "$TMP/work" "$TMP/origin.git"
git clone -q "$TMP/origin.git" "$TMP/old"
echo two > "$TMP/work/two"; git -C "$TMP/work" add -A; git -C "$TMP/work" commit -qm two
git -C "$TMP/work" push -q "$TMP/origin.git" main
NEW=$(git -C "$TMP/work" rev-parse HEAD); OLD=$(git -C "$TMP/work" rev-parse v1.0.0); TAG=1.1.0-main.${NEW:0:8}

round=0
reset() {   # $1 = dòng .env của sidecar
  round=$((round + 1))
  export FAKE=$TMP/$round/fake LG_REPO=$TMP/$round/repo HOME=$TMP/$round/home LG_STATE_DIR=$TMP/$round/state
  mkdir -p "$FAKE" "$HOME"; cp -r "$TMP/old" "$LG_REPO"
  printf 'LISTING_GUARD_VERSION=1.0.0\nAPI_PORT=18080\nPOSTGRES_PASSWORD=secret-password\n%s\n' "$1" > "$LG_REPO/.env"
  : > "$FAKE/calls"; echo 200 > "$FAKE/health"; echo healthy > "$FAKE/next-sidecar"; echo none > "$FAKE/sidecar"
}
run() { rc=0; bash "$SCRIPT" "$@" > "$TMP/out" 2>&1 < /dev/null || rc=$?; command -p sleep 0.2; }
fail() { echo "FAIL: $1"; echo '--- output'; cat "$TMP/out"; echo '--- calls'; cat "$FAKE/calls"; exit 1; }
says() { grep -qF -- "$1" "$TMP/out" || fail "thiếu câu: $1"; }
line() { grep -nF -- "$1" "$FAKE/calls" | head -1 | cut -d: -f1; }
version() { sed -n 's/^LISTING_GUARD_VERSION=//p' "$LG_REPO/.env"; }
SIDECAR='LISTING_GUARD_AI_SIDECAR_BASE_URL=http://ai-sidecar:8000'

# ---- sidecar tắt: không có lời gọi nào tới nó ----
for off in '' 'LISTING_GUARD_AI_SIDECAR_BASE_URL=' 'LISTING_GUARD_AI_SIDECAR_BASE_URL=https://ai.example.invalid'; do
  reset "$off"; run main
  [[ $rc == 0 && $(version) == "$TAG" ]] || fail "cập nhật khi sidecar tắt (mã $rc)"
  ! grep -q ai-sidecar "$FAKE/calls" || fail 'sidecar tắt mà vẫn được gọi'
done

# ---- sidecar bật: dựng ở đúng commit mới, sau khi API và smoke check đạt ----
reset "$SIDECAR"; run main
[[ $rc == 0 && $(version) == "$TAG" && $(git -C "$LG_REPO" rev-parse HEAD) == "$NEW" ]] || fail "cập nhật khi sidecar bật (mã $rc)"
built=$(line "$TAG | compose --profile prod --profile ai build ai-sidecar"); started=$(line "$TAG | compose --profile prod --profile ai up -d --no-deps ai-sidecar")
[[ -n $built && -n $started ]] || fail 'sidecar không được dựng và chạy với tag của bản mới'
smoke=$(line smoke); (( smoke < built && built < started )) || fail 'sidecar được dựng trước khi API đạt'
says 'ai-sidecar (cùng commit): sẵn sàng'

# ---- sidecar lỗi: chỉ được báo, API ở lại bản mới ----
for how in build health; do
  reset "$SIDECAR"
  if [[ $how == build ]]; then touch "$FAKE/build-bad"; else echo starting > "$FAKE/next-sidecar"; fi
  run main
  [[ $rc == 0 && $(version) == "$TAG" && $(git -C "$LG_REPO" rev-parse HEAD) == "$NEW" ]] || fail "sidecar lỗi ($how) đã kéo API theo (mã $rc)"
  says 'CẢNH BÁO: '; says 'LỖI, API không bị ảnh hưởng'
  tail -1 "$LG_STATE_DIR/history" | grep -q "$TAG	ok\$" || fail 'lịch sử không ghi bản mới là ok'
done

# ---- API lỗi: quay lui như trước, sidecar không bị động tới ----
reset "$SIDECAR"; touch "$FAKE/api-bad"; run main
[[ $rc != 0 && $(version) == 1.0.0 && $(git -C "$LG_REPO" rev-parse HEAD) == "$OLD" ]] || fail "API lỗi mà không quay lui (mã $rc)"
! grep -q ai-sidecar "$FAKE/calls" || fail 'sidecar bị động tới khi API lỗi'

! grep -q secret- "$TMP/out" "$LG_STATE_DIR"/* || fail 'đã in một giá trị của .env'

# ---- MCP server: tắt thì không có lời gọi nào; bật thì dựng ở commit mới trước smoke check ----
reset ''; run main
! grep -q -- '--profile mcp' "$FAKE/calls" || fail 'MCP server tắt mà vẫn được gọi'

MCP='LISTING_GUARD_MCP_PUBLIC_HOST=mcp.example.test'
reset "$MCP"; run main
[[ $rc == 0 && $(version) == "$TAG" ]] || fail "cập nhật khi MCP server bật (mã $rc)"
built=$(line "$TAG | compose --profile prod --profile mcp build mcp"); started=$(line "$TAG | compose --profile prod --profile mcp up -d --no-deps mcp")
[[ -n $built && -n $started ]] || fail 'MCP server không được dựng và chạy với tag của bản mới'
smoke=$(line smoke); (( built < started && started < smoke )) || fail 'smoke check chạy trước MCP server'
says 'mcp (cùng commit): sẵn sàng'

# ---- MCP server hỏng: cả bản quay lui, và MCP server về cùng bản trước ----
reset "$MCP"; touch "$FAKE/mcp-bad"; run main
[[ $rc != 0 && $(version) == 1.0.0 && $(git -C "$LG_REPO" rev-parse HEAD) == "$OLD" ]] || fail "MCP server hỏng mà không quay lui (mã $rc)"
[[ -n $(line "1.0.0 | compose --profile prod --profile mcp up -d --no-deps mcp") ]] || fail 'MCP server không được đưa về bản trước'

# ---- commit chưa có service mcp: bỏ qua, không hỏng ----
reset "$MCP"; touch "$FAKE/no-mcp-service"; run main
[[ $rc == 0 && $(version) == "$TAG" ]] || fail "commit không có MCP server làm hỏng cập nhật (mã $rc)"
! grep -q 'build mcp' "$FAKE/calls" || fail 'dựng một service không có'

! grep -q secret- "$TMP/out" "$LG_STATE_DIR"/* || fail 'đã in một giá trị của .env'
echo 'lg-update-test: PASS'
