#!/usr/bin/env bash
# lg-update.sh — cập nhật Listing Guard trên một VPS chạy Docker Compose, có backup và tự quay lui (docs/deploy-vps.md).
# Không sửa code, không push, không in bí mật. Cài ra ngoài repo rồi chạy bản đó:
#   install -m 700 scripts/vps/lg-update.sh ~/lg-update.sh
# (script đổi commit của chính repo; chạy thẳng từ repo thì nó tự chép mình ra file tạm trước).
#
#   lg-update.sh main [--rebuild]            commit mới nhất của origin/main (image GHCR nếu có, không thì build)
#   lg-update.sh branch <tên> [--rebuild]    checkout nhánh (detached, không merge), build local, chạy để test
#   lg-update.sh tag <vX.Y.Z> [--rebuild]    bản release (image GHCR X.Y.Z nếu có, không thì build tại tag)
#   lg-update.sh rollback [--restore|--no-restore]
#                                            về bản (image + commit) trước đó; nếu DB đã có migration mới hơn bản đích
#                                            thì cảnh báo và hỏi có restore backup chụp trước lần cập nhật không
#   lg-update.sh smoke                       chỉ chạy smoke check (scripts/vps/smoke-check.sh) trên bản đang chạy
#   lg-update.sh status                      đang chạy gì, lịch sử, các backup của lg-update
#
# Mỗi lần: pg_dump vào ~/listing-guard/update (giữ 5 bản, tách khỏi 7 bản của cron trong backups/) -> đổi
# LISTING_GUARD_VERSION trong .env -> docker compose up -d -> chờ /health 200 (tối đa 180 s) -> chạy
# scripts/vps/smoke-check.sh -> không đạt thì tự quay về bản trước. Database không tự restore khi tự quay lui:
# script in cảnh báo nếu migration mới đã chạy.
# Khi .env bật AI sidecar (LISTING_GUARD_AI_SIDECAR_BASE_URL), sidecar được dựng ở cùng commit và chạy sau khi API đạt.
# Sidecar lỗi thì chỉ được báo: API vẫn ở bản mới, ảnh chờ tới khi sidecar chạy lại.
# Khi .env có LISTING_GUARD_MCP_PUBLIC_HOST, MCP server (profile mcp, docs/claude-connector.md) được dựng ở cùng commit trước
# smoke check. Nó là một phần của bản: MCP server hỏng thì cả lần cập nhật quay lui, và quay lui đưa nó về cùng bản trước.
#
# Biến (tuỳ chọn):
#   LG_REPO=$HOME/listing-guard            thư mục checkout đang chạy (có .env)
#   LG_IMAGE=ghcr.io/thanhdatpb/listing-guard   phải trùng image của docker-compose.prod.yml
#   LG_STATE_DIR=$HOME/.lg-update           lịch sử, log, khoá
#   LG_UPDATE_DIR=$LG_REPO/update           backup của lg-update (git-ignored)
#   LG_UPDATE_KEEP=5                        số backup giữ trong LG_UPDATE_DIR
#   LG_HEALTH_TIMEOUT=180                   giây chờ /health
#   LG_SIDECAR_TIMEOUT=300                  giây chờ AI sidecar nạp xong mô hình
#   LG_MCP_TIMEOUT=90                       giây chờ MCP server healthy
#   LG_SMOKE_KEY_FILE=$HOME/.lg-smoke-key   file chứa một API key để đọc X-Listing-Guard-Version (không bắt buộc)
set -euo pipefail

REPO=${LG_REPO:-$HOME/listing-guard}
REPO=$(cd "$REPO" 2>/dev/null && pwd) || { echo "Không có thư mục repo: ${LG_REPO:-$HOME/listing-guard} (đặt LG_REPO)" >&2; exit 1; }
# Chạy từ bên trong repo thì chép ra file tạm: git checkout có thể đổi chính file này khi bash còn đang đọc nó.
self=$(readlink -f "$0")
if [[ $self == "$REPO"/* && -z ${LG_UPDATE_REEXEC:-} ]]; then
  copy=$(mktemp "${TMPDIR:-/tmp}/lg-update.XXXXXX.sh"); cp "$self" "$copy"; chmod 700 "$copy"
  LG_UPDATE_REEXEC=1 exec bash "$copy" "$@"
fi
IMAGE=${LG_IMAGE:-ghcr.io/thanhdatpb/listing-guard}
STATE_DIR=${LG_STATE_DIR:-$HOME/.lg-update}
SMOKE_KEY_FILE=${LG_SMOKE_KEY_FILE:-$HOME/.lg-smoke-key}
HISTORY=$STATE_DIR/history          # mỗi dòng: thời_điểm<TAB>chế_độ<TAB>ref<TAB>commit<TAB>image_tag<TAB>kết_quả
LOG=$STATE_DIR/update.log
HEALTH_TIMEOUT=${LG_HEALTH_TIMEOUT:-180}
UPDATE_DIR=${LG_UPDATE_DIR:-$REPO/update}   # backup của lg-update (không phải backups/ của cron)
UPDATE_KEEP=${LG_UPDATE_KEEP:-5}
MIGRATIONS=api/src/main/resources/db/migration
mkdir -p "$STATE_DIR"; chmod 700 "$STATE_DIR"

exec 9>"$STATE_DIR/lock"
flock -n 9 || { echo "Một lần cập nhật khác đang chạy." >&2; exit 1; }
exec > >(tee -a "$LOG") 2>&1

say()  { printf '\n[%s] %s\n' "$(date '+%F %T')" "$*"; }
die()  { printf '\n[%s] LỖI: %s\n' "$(date '+%F %T')" "$*" >&2; exit 1; }
dc()   { docker compose --profile prod "$@"; }
envget() { awk -F= -v k="$1" '$1==k {print substr($0, index($0,"=")+1); exit}' "$REPO/.env"; }
envset() {   # chỉ đổi đúng một dòng KEY=, không in giá trị khác
  local k=$1 v=$2 tmp; tmp=$(mktemp "$REPO/.env.XXXX"); chmod 600 "$tmp"
  awk -F= -v k="$k" -v v="$v" 'BEGIN{d=0} $1==k {print k"="v; d=1; next} {print} END{if(!d) print k"="v}' "$REPO/.env" > "$tmp"
  mv "$tmp" "$REPO/.env"
}
remote_has() { timeout 30 docker manifest inspect "$IMAGE:$1" >/dev/null 2>&1; }
local_has()  { docker image inspect "$IMAGE:$1" >/dev/null 2>&1; }
local_tag_for_commit() {   # một tag local bất kỳ kết thúc bằng sha8 (ví dụ 0.11.0-main.bb039b09)
  docker images "$IMAGE" --format '{{.Tag}}' | grep -E "[.-]$1\$" | head -1 || true
}
running_tag() { envget LISTING_GUARD_VERSION; }
describe() { git -C "$REPO" describe --tags --always --dirty 2>/dev/null; }
current_ref() { git -C "$REPO" symbolic-ref -q --short HEAD || echo "detached@$(git -C "$REPO" rev-parse --short=8 HEAD)"; }

wait_health() {
  local port url t=0 code
  port=$(envget API_PORT); url="http://127.0.0.1:${port:-8080}/health"
  say "Chờ $url trả 200 (tối đa ${HEALTH_TIMEOUT}s)..."
  while (( t < HEALTH_TIMEOUT )); do
    code=$(curl -s -o /dev/null -m 5 -w '%{http_code}' "$url" || true)
    [[ $code == 200 ]] && { echo "  /health 200 sau ${t}s"; return 0; }
    sleep 5; t=$((t+5))
  done
  echo "  /health chưa đạt sau ${HEALTH_TIMEOUT}s (mã cuối: ${code:-none})"; return 1
}

# ---- AI sidecar (ADR-081): không có image nào được phát hành, nên dựng từ chính commit đang chạy ----
SIDECAR_STATE="tắt"
sidecar_on() { local url; url=$(envget LISTING_GUARD_AI_SIDECAR_BASE_URL | tr -d '"'"'"'\r '); [[ $url == http://ai-sidecar:* || $url == http://ai-sidecar ]]; }
# Dựng (tag của .env, đã đặt cho bản mới) và chạy sidecar. Không bao giờ làm hỏng lần cập nhật: mọi lỗi chỉ được báo.
update_sidecar() {
  SIDECAR_STATE="tắt"
  sidecar_on || return 0
  local id t=0 health=""
  SIDECAR_STATE="LỖI, API không bị ảnh hưởng"
  say "Dựng và chạy AI sidecar tại $(git -C "$REPO" rev-parse --short=8 HEAD)"
  if ! dc --profile ai build ai-sidecar || ! dc --profile ai up -d --no-deps ai-sidecar; then
    echo "  CẢNH BÁO: không dựng hoặc không chạy được sidecar. API vẫn chạy bản mới; ảnh chờ tới khi sidecar chạy lại."
    return 0
  fi
  while (( t < ${LG_SIDECAR_TIMEOUT:-300} )); do
    id=$(dc --profile ai ps -q ai-sidecar 2>/dev/null | head -1) || id=""
    [[ -z $id ]] || health=$(docker inspect -f '{{if .State.Health}}{{.State.Health.Status}}{{end}}' "$id" 2>/dev/null || true)
    if [[ $health == healthy ]]; then SIDECAR_STATE="sẵn sàng"; echo "  Sidecar sẵn sàng sau ${t}s"; return 0; fi
    sleep 5; t=$((t+5))
  done
  echo "  CẢNH BÁO: sidecar chưa sẵn sàng sau ${LG_SIDECAR_TIMEOUT:-300}s. API vẫn chạy bản mới. Xem: docker compose --profile prod --profile ai logs --tail=100 ai-sidecar"
}

# ---- MCP server cho Claude (ADR-145): dựng từ commit đang checkout, như sidecar; bật khi .env có tên miền của nó ----
MCP_STATE="tắt"
mcp_on() { [[ -n $(envget LISTING_GUARD_MCP_PUBLIC_HOST | tr -d '"'"'"'\r ') ]]; }
# Dựng (tag của .env) và chạy lại. Khác sidecar: lỗi ở đây trả về 1, để cả lần cập nhật quay lui.
update_mcp() {
  MCP_STATE="tắt"
  mcp_on || return 0
  local id t=0 health=""
  if ! dc --profile mcp config --services | grep -x mcp >/dev/null; then MCP_STATE="commit này chưa có MCP server"; return 0; fi
  MCP_STATE="LỖI"
  say "Dựng và chạy MCP server tại $(git -C "$REPO" rev-parse --short=8 HEAD)"
  if ! dc --profile mcp build mcp || ! dc --profile mcp up -d --no-deps mcp; then
    echo "  LỖI: không dựng hoặc không chạy được MCP server."; return 1
  fi
  while (( t < ${LG_MCP_TIMEOUT:-90} )); do
    id=$(dc --profile mcp ps -q mcp 2>/dev/null | head -1) || id=""
    [[ -z $id ]] || health=$(docker inspect -f '{{if .State.Health}}{{.State.Health.Status}}{{end}}' "$id" 2>/dev/null || true)
    if [[ $health == healthy ]]; then MCP_STATE="sẵn sàng"; echo "  MCP server sẵn sàng sau ${t}s"; return 0; fi
    sleep 5; t=$((t+5))
  done
  echo "  LỖI: MCP server chưa sẵn sàng sau ${LG_MCP_TIMEOUT:-90}s. Xem: docker compose --profile prod --profile mcp logs --tail=100 mcp"
  return 1
}

run_smoke_check() {   # smoke test sau /health (OPS-1); hỏng thì quay lui như khi /health hỏng
  local script=$REPO/scripts/vps/smoke-check.sh
  # The script is run with bash below, so it does not need the executable bit.
  if [[ ! -f $script ]]; then
    say "CẢNH BÁO: không có $script ở commit này, bỏ qua smoke check."
    return 0
  fi
  say "Smoke check sau deploy (scripts/vps/smoke-check.sh)..."
  LG_REPO="$REPO" LG_ENV_FILE="$REPO/.env" bash "$script"
}

print_running() {
  local port key ver
  port=$(envget API_PORT)
  say "Đang chạy"
  echo "  git     : $(describe)  ($(current_ref))"
  echo "  image   : $IMAGE:$(running_tag)"
  if [[ -r $SMOKE_KEY_FILE ]]; then
    key=$(tr -d '[:space:]' < "$SMOKE_KEY_FILE")
    ver=$(curl -sSI -m 10 -H "X-API-Key: $key" "http://127.0.0.1:${port}/api/v1/usage" | awk -F': ' 'tolower($1)=="x-listing-guard-version"{print $2}' | tr -d '\r')
    echo "  API báo : X-Listing-Guard-Version ${ver:-?}"
  fi
  dc ps -a --format '  {{.Service}}: {{.Status}}'
  if [[ ${1:-} == updated ]] && sidecar_on; then echo "  ai-sidecar (cùng commit): $SIDECAR_STATE"; fi
  if [[ ${1:-} == updated ]] && mcp_on; then echo "  mcp (cùng commit): $MCP_STATE"; fi
}

require_clean_tree() {
  local dirty; dirty=$(git -C "$REPO" status --porcelain --untracked-files=no)
  [[ -z $dirty ]] || die "Repo có thay đổi chưa commit, không đổi commit:\n$dirty"
}

build_image() {   # $1 tag; build tại commit đang checkout
  local tag=$1 t0 t1
  local avail; avail=$(awk '/MemAvailable/ {print int($2/1024)}' /proc/meminfo)
  say "Build image $IMAGE:$tag tại $(git -C "$REPO" rev-parse --short=8 HEAD) (RAM khả dụng ${avail} MiB)"
  (( avail >= 2500 )) || echo "  CẢNH BÁO: RAM khả dụng dưới 2,5 GB, build có thể chậm hoặc dùng swap."
  t0=$(date +%s)
  DOCKER_BUILDKIT=1 docker build --pull --build-arg "LISTING_GUARD_RELEASE=$tag" -t "$IMAGE:$tag" "$REPO"
  t1=$(date +%s)
  echo "  Build xong trong $((t1-t0)) s"
  echo "$(date '+%F %T')	build	$tag	$((t1-t0))s" >> "$STATE_DIR/builds"
}

# ---- deploy với quay lui ----
PREV_TAG=""; PREV_COMMIT=""; PREV_REF=""
remember_previous() {
  PREV_TAG=$(running_tag); PREV_COMMIT=$(git -C "$REPO" rev-parse HEAD); PREV_REF=$(current_ref)
}
checkout_commit() {   # $1 commit hoặc tên nhánh local
  if [[ $1 == main ]]; then git -C "$REPO" checkout -q main; else git -C "$REPO" checkout -q --detach "$1"; fi
}
restore_previous() {
  say "QUAY LUI về $IMAGE:$PREV_TAG tại ${PREV_REF}"
  if [[ $PREV_REF == main ]]; then git -C "$REPO" checkout -q main; git -C "$REPO" reset -q --keep "$PREV_COMMIT"
  else git -C "$REPO" checkout -q --detach "$PREV_COMMIT"; fi
  envset LISTING_GUARD_VERSION "$PREV_TAG"
  dc up -d --remove-orphans   # commit cũ chưa có service mcp thì container mcp bị gỡ ở đây
  wait_health || echo "  CẢNH BÁO: bản cũ cũng chưa healthy. Xem: docker compose --profile prod logs --tail=200 api"
  update_mcp || echo "  CẢNH BÁO: MCP server của bản cũ chưa chạy lại."
}

deploy() {   # $1 mode, $2 ref, $3 image tag (đã có local)
  local mode=$1 ref=$2 tag=$3 commit
  commit=$(git -C "$REPO" rev-parse --short=8 HEAD)
  dc config -q || { restore_previous; die "Compose của commit mới không hợp lệ với .env hiện tại (thiếu biến?). Đã quay lui."; }
  envset LISTING_GUARD_VERSION "$tag"
  say "Khởi động $IMAGE:$tag ($mode $ref @ $commit)"
  dc up -d --remove-orphans
  if wait_health && update_mcp && run_smoke_check; then
    printf '%s\t%s\t%s\t%s\t%s\tok\n' "$(date '+%F %T')" "$mode" "$ref" "$commit" "$tag" >> "$HISTORY"
    update_sidecar
    print_running updated
  else
    fail_deploy "$mode" "$ref" "$tag" "$commit"
  fi
}

fail_deploy() {   # $1 mode, $2 ref, $3 tag, $4 commit: /health hoặc smoke check hỏng -> quay về bản trước
  local mode=$1 ref=$2 tag=$3 commit=$4
  echo "--- 80 dòng log cuối của api ---"; dc logs --tail=80 api | tail -80
  if mcp_on; then echo "--- 40 dòng log cuối của mcp ---"; dc --profile mcp logs --tail=40 mcp | tail -40 || true; fi
  printf '%s\t%s\t%s\t%s\t%s\tFAILED\n' "$(date '+%F %T')" "$mode" "$ref" "$commit" "$tag" >> "$HISTORY"
  restore_previous
  print_running
  local dbv pv; dbv=$(db_flyway || echo 0); pv=$(commit_flyway "$PREV_COMMIT"); pv=${pv:-0}
  if (( dbv > pv )); then
    say "CẢNH BÁO: bản lỗi đã chạy migration V$((pv+1))..V$dbv, bản cũ ($PREV_TAG) chỉ biết tới V$pv."
    echo "  Nếu bản cũ chạy sai, restore backup chụp trước lần cập nhật này:"
    echo "    cd $REPO && ./deploy/oracle/restore.sh $LAST_BACKUP"
  fi
  die "Bản $tag không healthy, MCP server hoặc smoke check hỏng, đã quay về $PREV_TAG."
}

# ---- database: version Flyway, backup riêng, restore ----
psql_at() { dc exec -T postgres sh -c 'psql -U "$POSTGRES_USER" -d "$POSTGRES_DB" -v ON_ERROR_STOP=1 -At' ; }
db_flyway() {   # migration lớn nhất đã chạy thành công trong DB
  echo "select coalesce(max(version::int),0) from flyway_schema_history where success and version ~ '^[0-9]+\$';" | psql_at
}
commit_flyway() {   # migration lớn nhất có trong commit $1
  git -C "$REPO" ls-tree --name-only "$1" "$MIGRATIONS/" | sed -nE 's#.*/V([0-9]+)__.*#\1#p' | sort -n | tail -1
}
migrations_between() {   # tên migration > $1 và <= $2, đọc từ commit đang checkout
  git -C "$REPO" ls-tree --name-only HEAD "$MIGRATIONS/" | sed -nE 's#.*/(V([0-9]+)__.*)#\2 \1#p' | sort -n \
    | awk -v a="$1" -v b="$2" '$1>a && $1<=b {print "    " $2}'
}

LAST_BACKUP=""
backup_first() {   # pg_dump giống deploy/oracle/backup.sh, nhưng vào update/ và giữ UPDATE_KEEP bản
  local reason=${1:-update} ts f tmp fv
  say "Backup trước cập nhật (vào $UPDATE_DIR, giữ $UPDATE_KEEP bản)"
  mkdir -p "$UPDATE_DIR"; chmod 700 "$UPDATE_DIR"
  ts=$(date -u +%Y%m%dT%H%M%SZ); f=$UPDATE_DIR/lg-update-$ts.dump
  [[ -e $f ]] && { sleep 1; ts=$(date -u +%Y%m%dT%H%M%SZ); f=$UPDATE_DIR/lg-update-$ts.dump; }
  tmp=$(mktemp "$UPDATE_DIR/.lg-update-$ts.XXXX"); chmod 600 "$tmp"
  if ! dc exec -T postgres sh -c 'PGPASSWORD="$POSTGRES_PASSWORD" pg_dump -U "$POSTGRES_USER" -d "$POSTGRES_DB" -Fc' > "$tmp"; then
    rm -f "$tmp"; die "pg_dump lỗi, dừng (chưa đổi gì)."
  fi
  mv "$tmp" "$f"
  if [[ $(envget LISTING_GUARD_WORKSPACE_ASSETS_ENABLED) == true ]]; then
    dc run --rm --no-deps -T --entrypoint sh api -c 'tar -C "${LISTING_GUARD_WORKSPACE_ASSETS_DIRECTORY:-/data/assets}" --exclude=./.tmp -cf - .' \
      > "${f%.dump}.assets.tar" && chmod 600 "${f%.dump}.assets.tar"
  fi
  fv=$(db_flyway)
  printf 'created=%s\nreason=%s\nimage_tag=%s\ncommit=%s\nref=%s\nflyway=%s\n' \
    "$(date '+%F %T')" "$reason" "$(running_tag)" "$(git -C "$REPO" rev-parse --short=8 HEAD)" "$(current_ref)" "$fv" > "${f%.dump}.meta"
  chmod 600 "${f%.dump}.meta"
  LAST_BACKUP=$f
  echo "  backup trước cập nhật: $f  (image $(running_tag), Flyway V$fv, $(du -h "$f" | cut -f1))"
  local old
  for old in $(ls -1 "$UPDATE_DIR"/lg-update-*.dump 2>/dev/null | sort -r | tail -n +$((UPDATE_KEEP+1))); do
    rm -f -- "$old" "${old%.dump}.meta" "${old%.dump}.assets.tar"
  done
}
meta() { sed -n "s/^$2=//p" "${1%.dump}.meta" 2>/dev/null; }

restore_candidate() {   # $1 image tag đích, $2 Flyway lớn nhất của commit đích: backup mới nhất chụp khi DB không mới hơn đích
  local f best=""
  for f in $(ls -1 "$UPDATE_DIR"/lg-update-*.dump 2>/dev/null | sort -r); do
    [[ $f == "$LAST_BACKUP" ]] && continue
    local fv; fv=$(meta "$f" flyway); if [[ -z $fv ]] || (( fv > $2 )); then continue; fi
    if [[ $(meta "$f" image_tag) == "$1" ]]; then echo "$f"; return; fi
    [[ -z $best ]] && best=$f
  done
  echo "$best"
}

restore_dump() {   # thay toàn bộ schema public bằng dump $1. Dừng api trước; KHÔNG bật lại api (deploy làm việc đó).
  local f=$1
  say "Restore database từ $f"
  dc exec -T postgres sh -c 'pg_restore --list' < "$f" >/dev/null || die "Dump không đọc được: $f (chưa đổi database)"
  dc stop api
  # pg_restore --clean chỉ xoá object có trong dump: bảng của migration mới hơn sẽ sót lại và làm hỏng lần nâng cấp sau.
  # Vì vậy xoá sạch schema public rồi mới restore.
  if ! { echo 'DROP SCHEMA public CASCADE; CREATE SCHEMA public;' | psql_at >/dev/null \
         && dc exec -T postgres sh -c 'PGPASSWORD="$POSTGRES_PASSWORD" pg_restore -U "$POSTGRES_USER" -d "$POSTGRES_DB" --no-owner --exit-on-error' < "$f"; }; then
    die "Restore lỗi. API đang DỪNG. Đưa database về trạng thái ngay trước rollback bằng:
    cd $REPO && ./deploy/oracle/restore.sh $LAST_BACKUP   (sau đó chạy lại ~/lg-update.sh main)"
  fi
  [[ -f ${f%.dump}.assets.tar ]] && echo "  CẢNH BÁO: có ${f%.dump}.assets.tar nhưng script không restore ảnh; dùng deploy/oracle/restore.sh nếu cần."
  echo "  Database đã về Flyway V$(db_flyway)"
}

ensure_history_seed() {   # lần đầu: ghi bản đang chạy làm mốc để rollback được
  [[ -s $HISTORY ]] && return
  printf '%s\t%s\t%s\t%s\t%s\tok\n' "$(date '+%F %T')" "initial" "$(current_ref)" "$(git -C "$REPO" rev-parse --short=8 HEAD)" "$(running_tag)" >> "$HISTORY"
}

# ---- lệnh ----
cmd=${1:-}; shift || true
REBUILD=0; RESTORE=ask; ARGS=()
for a in "$@"; do
  case $a in --rebuild) REBUILD=1 ;; --restore) RESTORE=yes ;; --no-restore) RESTORE=no ;; *) ARGS+=("$a") ;; esac
done
cd "$REPO"
[[ -r .env ]] || die "Không đọc được $REPO/.env"

case $cmd in
  smoke)
    run_smoke_check
    exit $? ;;
  status)
    print_running
    echo "  Flyway  : DB ở V$(db_flyway), commit có tới V$(commit_flyway HEAD)"
    say "Lịch sử (mới nhất cuối)"; tail -10 "$HISTORY" 2>/dev/null || echo "  (trống)"
    say "Backup của lg-update ($UPDATE_DIR, giữ $UPDATE_KEEP)"
    for f in $(ls -1 "$UPDATE_DIR"/lg-update-*.dump 2>/dev/null | sort -r); do
      printf '  %s  %-6s image %-45s Flyway V%s\n' "$(basename "$f")" "$(du -h "$f" | cut -f1)" "$(meta "$f" image_tag)" "$(meta "$f" flyway)"
    done
    exit 0 ;;
  main|branch|tag)
    require_clean_tree; ensure_history_seed; remember_previous
    say "git fetch"; git fetch -q --prune --tags origin
    case $cmd in
      main)
        ref=main; target=$(git rev-parse origin/main) ;;
      branch)
        ref=${ARGS[0]:-}; [[ -n $ref ]] || die "Dùng: lg-update.sh branch <tên>"
        git rev-parse -q --verify "origin/$ref^{commit}" >/dev/null || die "Không có nhánh origin/$ref"
        target=$(git rev-parse "origin/$ref") ;;
      tag)
        ref=${ARGS[0]:-}; [[ $ref =~ ^v[0-9]+\.[0-9]+\.[0-9]+$ ]] || die "Dùng: lg-update.sh tag vX.Y.Z"
        git rev-parse -q --verify "$ref^{commit}" >/dev/null || die "Không có tag $ref"
        target=$(git rev-parse "$ref^{commit}") ;;
    esac
    sha8=${target:0:8}
    # Tag image = X-Listing-Guard-Version, phải khớp X.Y.Z hoặc X.Y.Z-<[0-9A-Za-z.-]> (ADR-022, ServerVersion.java).
    # Bản chưa release: tag vX.Y.Z gần nhất của commit, tăng minor (v0.10.0 -> 0.11.0-main.<sha8>).
    last=$(git describe --tags --abbrev=0 --match 'v[0-9]*.[0-9]*.[0-9]*' "$target" 2>/dev/null || echo v0.0.0)
    IFS=. read -r M m _ <<< "${last#v}"; next="$M.$((m+1)).0"
    case $cmd in
      main)   candidates=("main-$target" "sha-${target:0:7}" "$next-main.$sha8"); build_tag="$next-main.$sha8" ;;
      branch) safe=$(printf '%s' "$ref" | tr -c 'A-Za-z0-9-' '-' | sed -E 's/-+/-/g; s/^-|-$//g' | cut -c1-50)
              candidates=(); build_tag="$next-br.$safe.$sha8" ;;
      tag)    candidates=("${ref#v}"); build_tag="${ref#v}" ;;
    esac
    backup_first "$cmd $ref"
    say "Checkout $cmd $ref @ $sha8 (đang ở $PREV_REF)"
    if [[ $cmd == main ]]; then git checkout -q main && git merge -q --ff-only origin/main
    else git checkout -q --detach "$target"; fi
    tag=""
    if (( ! REBUILD )); then
      for c in "${candidates[@]}"; do
        if remote_has "$c"; then say "GHCR có $IMAGE:$c, pull"; docker pull -q "$IMAGE:$c" >/dev/null && tag=$c && break; fi
      done
      if [[ -z $tag ]]; then
        lt=$(local_tag_for_commit "$sha8")
        [[ -n $lt ]] && { say "Đã có image local $IMAGE:$lt cho $sha8, dùng lại"; tag=$lt; }
      fi
    fi
    if [[ -z $tag ]]; then
      [[ $cmd != branch ]] && say "GHCR không có image cho $sha8, build từ source"
      if [[ $build_tag == "$PREV_TAG" ]] && local_has "$PREV_TAG"; then   # build đè tag đang chạy: giữ bản cũ để quay lui
        keep="$PREV_TAG.prev$(date +%Y%m%d%H%M%S)"; docker tag "$IMAGE:$PREV_TAG" "$IMAGE:$keep"
        say "Tag đang chạy sẽ bị build đè: giữ bản cũ là $IMAGE:$keep"
        sed -i "s/\t${PREV_TAG//./\\.}\tok\$/\t$keep\tok/" "$HISTORY"   # lịch sử trỏ về bản cũ đã giữ
        PREV_TAG=$keep
      fi
      if ! build_image "$build_tag"; then restore_previous; die "Build lỗi, đã quay về bản trước."; fi
      tag=$build_tag
    fi
    [[ $cmd == branch ]] && say ">>> ĐANG CHẠY NHÁNH TEST: $ref ($sha8). Về main: lg-update.sh main  |  về bản trước: lg-update.sh rollback"
    deploy "$cmd" "$ref" "$tag" ;;
  rollback)
    require_clean_tree; remember_previous
    # dòng ok cuối cùng là bản đang chạy; lấy dòng ok trước nó
    line=$(grep -P '\tok$' "$HISTORY" 2>/dev/null | tail -2 | head -1 || true)
    [[ -n $line && $(grep -cP '\tok$' "$HISTORY") -ge 2 ]] || die "Không có bản trước trong $HISTORY"
    IFS=$'\t' read -r _ pmode pref pcommit ptag _ <<< "$line"
    local_has "$ptag" || remote_has "$ptag" || die "Không còn image $IMAGE:$ptag"
    say "Rollback về $pmode $pref @ $pcommit, image $ptag"
    dbv=$(db_flyway); tv=$(commit_flyway "$pcommit"); tv=${tv:-0}
    echo "  Flyway: database đang ở V$dbv, bản đích có migration tới V$tv"
    do_restore=no; cand=""
    if (( dbv > tv )); then
      say "CẢNH BÁO: database có migration MỚI HƠN bản đích (bản đích không biết các migration này):"
      migrations_between "$tv" "$dbv"
      echo "  Chạy bản cũ trên schema mới có thể lỗi hoặc ghi sai dữ liệu. Migration Flyway không tự hoàn tác."
      cand=$(restore_candidate "$ptag" "$tv")
      if [[ -z $cand ]]; then
        echo "  Không có backup nào trong $UPDATE_DIR chụp ở Flyway <= V$tv, nên không restore được tự động."
        [[ $RESTORE == yes ]] && die "Đã yêu cầu --restore nhưng không có backup phù hợp. Không đổi gì."
        if [[ $RESTORE == ask ]]; then
          ( : </dev/tty ) 2>/dev/null || die "Không có terminal để hỏi. Chạy lại với --no-restore nếu vẫn muốn rollback."
          printf '  Vẫn rollback mà KHÔNG restore? [y/N] ' > /dev/tty
          read -r ans < /dev/tty
          [[ $ans =~ ^(y|Y|yes|YES)$ ]] || die "Đã huỷ rollback. Không đổi gì."
        fi
      else
        echo "  Backup phù hợp: $cand"
        echo "    chụp $(meta "$cand" created), image $(meta "$cand" image_tag), Flyway V$(meta "$cand" flyway)"
        echo "    Restore sẽ MẤT mọi dữ liệu ghi sau thời điểm đó (trạng thái hiện tại vẫn được backup trước)."
        case $RESTORE in
          yes) do_restore=yes ;;
          no)  do_restore=no ;;
          ask)
            ( : </dev/tty ) 2>/dev/null || die "Không có terminal để hỏi. Chạy lại với --restore hoặc --no-restore."
            printf '  Restore backup này trước khi chạy bản cũ? [y/N] ' > /dev/tty
            read -r ans < /dev/tty
            [[ $ans =~ ^(y|Y|yes|YES)$ ]] && do_restore=yes ;;
        esac
      fi
      [[ $do_restore == no ]] && echo "  -> KHÔNG restore: bản cũ sẽ chạy trên schema V$dbv."
    fi
    backup_first "trước rollback"
    if [[ $pmode == main || $pref == main ]]; then git checkout -q main; git reset -q --keep "$pcommit"
    else git checkout -q --detach "$pcommit"; fi
    local_has "$ptag" || docker pull -q "$IMAGE:$ptag" >/dev/null
    [[ $do_restore == yes ]] && restore_dump "$cand"
    deploy rollback "$pref" "$ptag" ;;
  *)
    sed -n '2,13p' "$0" | sed 's/^# \{0,1\}//'; exit 2 ;;
esac
