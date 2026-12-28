#!/usr/bin/env bash
# trademark-setup.sh — bật, đổi và kiểm tra phần trademark của Listing Guard trên VPS chạy Docker Compose (docs/deploy-vps.md, mục 9).
# Chạy lại bao nhiêu lần cũng được: bước đã xong thì được bỏ qua. Dán từng dòng một.
#
#   trademark-setup.sh status                    đang bật gì, có gì trong database (chỉ đọc)
#   trademark-setup.sh words                     tải danh sách từ thông thường SCOWL, kiểm SHA-256, dựng và nạp; đếm từ của các catalog chưa đếm
#   trademark-setup.sh catalog latest --discover chỉ đọc revision, watermark và manifest dự kiến của Hugging Face
#   trademark-setup.sh catalog latest            bản mới nhất của dataset: tải, chuyển đổi, nhập, xem trước listing đổi mức, giữ catalog đang dùng
#   trademark-setup.sh catalog <file.jsonl> [--pin] [--label=<tên>] [--source-date=yyyy-mm-dd] [--license=<điều khoản>]
#                              [--source=<tên nguồn>] [--url=<địa chỉ nguồn>] [--classes=14,16,...]
#                                                nhập một catalog, in số nhãn và ngày nguồn; --pin dùng nó và nhớ bản cũ
#   trademark-setup.sh catalog --back            về lại catalog trước lần --pin gần nhất
#   trademark-setup.sh noise on|off              giảm nhiễu (docs/trademark-noise-reduction.md)
#   trademark-setup.sh designs on|off            kiểm thiết kế và kho ảnh, không có AI sidecar nên không cần 12 GB RAM: designer gõ chữ trên ảnh rồi xác nhận
#   trademark-setup.sh preview on|off            tab "Xem trước" của listing và kho ảnh, cũng không cần sidecar
#   trademark-setup.sh takedowns on|off          thiết kế đã bị gỡ (docs/taken-down-designs.md); cần kho ảnh: designs on hoặc preview on
#   trademark-setup.sh pictures on|off           mọi phần của designs on, thêm AI sidecar đọc chữ và tìm vật thể trong ảnh (cần 12 GB RAM);
#                                                off chỉ tắt những gì cần sidecar
#   trademark-setup.sh pictures text             như pictures on nhưng chỉ đọc chữ, không tìm vật thể và logo (cần 8 GB RAM)
#   trademark-setup.sh logos on|off              so ảnh với thư viện logo (docs/logo-gallery.md); cần pictures on
#   trademark-setup.sh check                     kiểm mọi phần đang bật và in số liệu chất lượng kiểm (chỉ đọc); có lỗi thì trả mã 1
#   --yes                                        không hỏi lại
#
# Trước khi sửa .env, script nói sẽ làm gì và hỏi. Nó chép .env vào ~/.lg-trademark, tạo lại API, chờ /health; không đạt thì đặt lại .env cũ.
# Script không bao giờ in một giá trị của .env.
#
# Biến (tuỳ chọn): LG_REPO=$HOME/listing-guard, LG_TRADEMARK_STATE=$HOME/.lg-trademark, LG_CATALOGS_DIR=$HOME/lg-catalogs, LG_WORDS_DIR=$HOME/lg-words,
#   LG_HEALTH_TIMEOUT=180, LG_SIDECAR_TIMEOUT=300, LG_JOB_TIMEOUT=7200 (giây), LG_POLL=5, LG_SMOKE_KEY_FILE=$HOME/.lg-smoke-key,
#   LG_DATASET_URL=https://huggingface.co, LG_CATALOG_DISK=6000000000 (byte đĩa cần thêm ngoài phần tải của catalog latest)
set +x
set -euo pipefail
umask 077

REPO=$(cd "${LG_REPO:-$HOME/listing-guard}" 2>/dev/null && pwd) || { echo "Không có thư mục repo: đặt LG_REPO" >&2; exit 1; }
STATE=${LG_TRADEMARK_STATE:-$HOME/.lg-trademark}
CATALOGS=${LG_CATALOGS_DIR:-$HOME/lg-catalogs}
WORDS=${LG_WORDS_DIR:-$HOME/lg-words}
LOCK_DIR=${LG_STATE_DIR:-$HOME/.lg-update}
HEALTH_TIMEOUT=${LG_HEALTH_TIMEOUT:-180}
SIDECAR_TIMEOUT=${LG_SIDECAR_TIMEOUT:-300}
JOB_TIMEOUT=${LG_JOB_TIMEOUT:-7200}
POLL=${LG_POLL:-5}
SMOKE_KEY_FILE=${LG_SMOKE_KEY_FILE:-$HOME/.lg-smoke-key}
MEMINFO=${LG_MEMINFO:-/proc/meminfo}
RAM_NEEDED=12000000000
# chỉ đọc chữ (ADR-133): trần RAM của sidecar và RAM máy tối thiểu, đo ở docs/ocr-and-embedding-measurement.md
TEXT_RAM_NEEDED=7500000000
TEXT_MEM=1536m
# trần của "chỉ đọc chữ": $TEXT_MEM, hoặc 2g mà bản trước ADR-136 đã đặt; pictures on và off đổi nó lại 3g
text_limit() { [[ $1 == "$TEXT_MEM" || $1 == 2g ]]; }
BY_HAND='Người gửi thiết kế phải gõ hết chữ trên ảnh và xác nhận "Đây là tất cả chữ trên ảnh", rồi tự nhìn ảnh tìm logo, nhân vật và sản phẩm.'
SCOWL=scowl-2020.12.07
SCOWL_URL=https://downloads.sourceforge.net/project/wordlist/SCOWL/2020.12.07/$SCOWL.tar.gz
WORD_LIST=$SCOWL-s20-min5
SIDECAR_URL=http://ai-sidecar:8000
YES=0
# catalog latest (ADR-140)
DATASET=illeatmyhat/uspto-trademarks
DATASET_URL=${LG_DATASET_URL:-https://huggingface.co}
DATASET_LICENSE='other us-government-work'   # license và license_name của card khi đã đọc (docs/deploy-vps.md, mục 9)
CATALOG_DISK=${LG_CATALOG_DISK:-6000000000}  # file chuyển đổi, bản tạm lúc chuyển đổi và bản mới trong database
CONVERT_RAM=2500000000                       # hf-convert: DuckDB 2 GB và Java 512 MB
STALE_DAYS=45                                # như trang Quản trị (ADR-126)

say()  { printf '\n%s\n' "$*"; }
die()  { printf '\nLỖI: %s\n' "$*" >&2; exit 1; }
dc()   { docker compose --profile prod "$@"; }
raw_get() { awk -F= -v k="$1" '$1==k {v=substr($0, index($0,"=")+1)} END{print v}' "$REPO/.env"; }
envget() { raw_get "$1" | tr -d '\r' | sed -e 's/^"\(.*\)"$/\1/' -e "s/^'\(.*\)'\$/\1/"; }
is_on()  { [[ $(envget "$1" | tr '[:upper:]' '[:lower:]') == true ]]; }
on_off() { if is_on "$1"; then echo 'bật'; else echo 'tắt'; fi; }

confirm() {   # không có --yes thì hỏi; không có ai để hỏi thì dừng
  (( YES )) && return 0
  [[ -t 0 ]] || die "Cần bạn đồng ý nhưng không có terminal để hỏi. Chạy lại với --yes nếu đồng ý."
  local answer
  read -r -p "  $1 [y/N] " answer || answer=n
  [[ $answer =~ ^([yY]|[yY][eE][sS]|[cC]|[cC][oó])$ ]] || { echo "  Đã dừng theo ý bạn."; exit 3; }
}

psql_at() { dc exec -T postgres sh -c 'exec psql -X -q -U "$POSTGRES_USER" -d "$POSTGRES_DB" -v ON_ERROR_STOP=1 -At' 2>/dev/null; }
query()   { printf '%s\n' "$1" | psql_at; }

take_lock() {   # cùng khoá với lg-update.sh: hai bên đều sửa .env
  command -v flock >/dev/null || return 0
  mkdir -p "$LOCK_DIR"; chmod 700 "$LOCK_DIR"
  exec 9>"$LOCK_DIR/lock"
  flock -n 9 || die "lg-update.sh hoặc một lần thiết lập khác đang chạy. Chưa đổi gì."
}

health_code() {
  local port; port=$(envget API_PORT)
  curl -s -o /dev/null -m 5 -w '%{http_code}' "http://127.0.0.1:${port:-8080}/health" 2>/dev/null || true
}
wait_health() {
  local t=0
  while (( t < HEALTH_TIMEOUT )); do
    [[ $(health_code) == 200 ]] && { echo "  /health trả 200."; return 0; }
    sleep "$POLL"; t=$((t + POLL))
  done
  echo "  /health chưa trả 200 sau ${HEALTH_TIMEOUT} giây."
  return 1
}

write_env() {   # KEY=VALUE...: đổi đúng các dòng này, giữ chủ và quyền của file
  local tmp pair key; tmp=$(mktemp "$REPO/.env.XXXXXX")
  cp "$REPO/.env" "$tmp.in"
  for pair in "$@"; do
    key=${pair%%=*}
    LG_LINE=$pair awk -F= -v k="$key" 'BEGIN{line=ENVIRON["LG_LINE"]} $1==k {if(!d) print line; d=1; next} {print} END{if(!d) print line}' "$tmp.in" > "$tmp"
    cp "$tmp" "$tmp.in"
  done
  rm -f "$tmp.in"
  chown --reference="$REPO/.env" "$tmp" 2>/dev/null || true
  chmod --reference="$REPO/.env" "$tmp" 2>/dev/null || chmod 600 "$tmp"
  mv "$tmp" "$REPO/.env"
}

put_back() {   # $1: bản .env đã chép
  say "Đặt lại .env cũ và tạo lại API..."
  cp "$1" "$REPO/.env"
  dc up -d --no-deps api >/dev/null 2>&1 || true
  wait_health || echo "  CẢNH BÁO: API cũng chưa lên với .env cũ. Xem: docker compose --profile prod logs --tail=100 api"
}

# $1: câu nói sẽ làm gì; còn lại KEY=VALUE. Chỉ in tên biến.
change_env() {
  local what=$1 pair copy; shift
  local changes=()
  for pair in "$@"; do [[ $(envget "${pair%%=*}") == "${pair#*=}" ]] || changes+=("$pair"); done
  if (( ${#changes[@]} == 0 )); then
    echo "  .env đã đúng, không sửa gì."
    dc up -d --no-deps api >/dev/null 2>&1 || die "Không khởi động được API. .env không bị sửa."
    wait_health || die "API chưa trả /health 200. .env không bị sửa."
    return 0
  fi
  say "$what"
  echo "  Sẽ sửa ${#changes[@]} dòng trong .env: $(printf '%s ' "${changes[@]%%=*}")"
  echo "  .env hiện tại được chép vào $STATE; API được tạo lại (gián đoạn khoảng một phút); /health không đạt thì đặt lại .env cũ."
  confirm "Làm bây giờ?"
  mkdir -p "$STATE"; chmod 700 "$STATE"
  copy=$(mktemp "$STATE/env-$(date +%Y%m%d-%H%M%S)-XXXX"); cp "$REPO/.env" "$copy"; chmod 600 "$copy"
  ls -1t "$STATE"/env-* 2>/dev/null | tail -n +11 | while IFS= read -r old; do rm -f -- "$old"; done
  write_env "${changes[@]}"
  if ! dc config -q >/dev/null 2>&1; then put_back "$copy"; die "Compose không nhận cấu hình mới. Đã đặt lại .env cũ."; fi
  if ! dc up -d --no-deps api >/dev/null 2>&1 || ! wait_health; then
    put_back "$copy"
    die "API không lên với cấu hình mới, đã đặt lại .env cũ. Xem lý do: docker compose --profile prod logs --tail=100 api"
  fi
  echo "  Xong."
}

# Chạy một job một lần. $1: mẫu của dòng kết quả; còn lại: tham số sau `docker compose run`. Đặt JOB_RESULT và JOB_OUTPUT (mọi dòng job in).
# Job có thể không tự thoát sau dòng kết quả: khi đó script dừng đúng container nó đã mở.
JOB_RESULT=''
JOB_OUTPUT=''
run_job() {
  local want=$1 name="lg-trademark-setup-$$-$RANDOM" log pid t=0 left; shift
  JOB_RESULT=''; JOB_OUTPUT=''
  mkdir -p "$STATE"; chmod 700 "$STATE"
  log=$STATE/last-job.log; : > "$log"; chmod 600 "$log"
  dc --profile admin --profile tools run --rm -T --name "$name" "$@" > "$log" 2>&1 < /dev/null &
  pid=$!
  while kill -0 "$pid" 2>/dev/null; do
    if grep -Eq "$want" "$log"; then
      for (( left = 15; left > 0; left-- )); do kill -0 "$pid" 2>/dev/null || break; sleep 1; done
      if kill -0 "$pid" 2>/dev/null; then docker stop "$name" >/dev/null 2>&1 || true; fi
      break
    fi
    if (( t >= JOB_TIMEOUT )); then docker stop "$name" >/dev/null 2>&1 || true; break; fi
    sleep 1; t=$((t + 1))
  done
  wait "$pid" 2>/dev/null || true
  JOB_RESULT=$(grep -Eo "$want" "$log" | tail -1 || true)
  [[ -n $JOB_RESULT ]] || return 1
  JOB_OUTPUT=$(< "$log")
  rm -f "$log"
}

words_loaded() { query "SELECT count(*) FROM common_english_words WHERE list_version = '$WORD_LIST';" || echo ''; }
# Cùng cách tính với trang "Chất lượng kiểm" (ADR-132): mỗi khách một dòng
# tên|Cần sửa ngay|Nên xem|Ổn|chưa kiểm đủ|ms trung vị|ms 95%|kết quả đã trả lời|trong đó Báo nhầm
sql_quality() {
  query "
WITH scoped AS (
  SELECT id, client_id, content_hash, readings_hash FROM workspace_listing WHERE deleted_at IS NULL AND discontinued_at IS NULL),
found AS (
  SELECT f.client_id, f.listing_id,
    bool_or(f.pack = 'trademark-risk' AND f.level IN ('error', 'high')) AS trademark_fix,
    bool_or(f.pack = 'trademark-risk' AND f.level IN ('warning', 'medium')) AS trademark_watch,
    bool_or(f.pack <> 'trademark-risk' AND f.level IN ('error', 'high')) AS rules_fix,
    bool_or(f.pack <> 'trademark-risk' AND f.level IN ('warning', 'medium')) AS rules_watch
  FROM workspace_listing_finding f GROUP BY f.client_id, f.listing_id),
levels AS (
  SELECT s.client_id, s.id, CASE WHEN au.trademark_reason IS NULL OR au.trademark_reason IN ('UNAVAILABLE', 'INCOMPLETE')
      OR au.content_hash IS DISTINCT FROM s.content_hash OR au.readings_hash IS DISTINCT FROM s.readings_hash THEN 'unchecked'
    WHEN au.error_count > 0 THEN 'fix' WHEN au.warning_count > 0 THEN 'watch' ELSE 'ok' END AS level
  FROM scoped s JOIN workspace_listing_audit au ON au.listing_id = s.id AND au.client_id = s.client_id),
last_run AS (
  SELECT DISTINCT ON (r.client_id) r.client_id, r.id FROM workspace_audit_run r WHERE r.status = 'DONE' AND r.done > 0
    AND EXISTS (SELECT 1 FROM workspace_listing_audit t WHERE t.client_id = r.client_id AND t.run_id = r.id AND t.check_millis IS NOT NULL)
  ORDER BY r.client_id, (r.listing_ids IS NULL) DESC, r.finished_at DESC, r.id),
times AS (
  SELECT au.client_id, round((percentile_cont(0.5) WITHIN GROUP (ORDER BY au.check_millis))::numeric)::bigint AS p50,
    round((percentile_cont(0.95) WITHIN GROUP (ORDER BY au.check_millis))::numeric)::bigint AS p95
  FROM workspace_listing_audit au JOIN last_run r ON r.client_id = au.client_id AND r.id = au.run_id
  WHERE au.check_millis IS NOT NULL GROUP BY au.client_id),
said AS (
  SELECT DISTINCT ON (v.client_id, v.listing_id, v.pack_id, v.rule_id, COALESCE(v.fingerprint, v.input_hash || ':' || v.finding_position)) v.client_id, v.verdict
  FROM workspace_finding_verdict v JOIN scoped s ON s.id = v.listing_id AND s.client_id = v.client_id
  ORDER BY v.client_id, v.listing_id, v.pack_id, v.rule_id, COALESCE(v.fingerprint, v.input_hash || ':' || v.finding_position), v.updated_at DESC, v.id DESC)
SELECT c.name, count(*) FILTER (WHERE level = 'fix'), count(*) FILTER (WHERE level = 'watch'), count(*) FILTER (WHERE level = 'ok'),
  count(*) FILTER (WHERE level = 'unchecked'), t.p50, t.p95, (SELECT count(*) FROM said WHERE said.client_id = c.id),
  (SELECT count(*) FROM said WHERE said.client_id = c.id AND verdict = 'FALSE_POSITIVE'),
  count(*) FILTER (WHERE level <> 'unchecked' AND n.trademark_fix),
  count(*) FILTER (WHERE level <> 'unchecked' AND n.trademark_watch AND NOT n.trademark_fix),
  count(*) FILTER (WHERE level <> 'unchecked' AND n.rules_fix),
  count(*) FILTER (WHERE level <> 'unchecked' AND n.rules_watch AND NOT n.rules_fix)
FROM levels JOIN client c ON c.id = levels.client_id LEFT JOIN times t ON t.client_id = c.id
  LEFT JOIN found n ON n.client_id = levels.client_id AND n.listing_id = levels.id
GROUP BY c.id, c.name, t.p50, t.p95 ORDER BY c.name;"
}
pct() { echo $(( (200 * $1 + $2) / (2 * $2) )); }   # phần trăm, làm tròn như trang
logos_loaded() { query "SELECT count(*) FROM logo_gallery;" || echo ''; }

# Bản catalog trong database chưa đếm từ (ADR-134); rỗng khi không đọc được (API chưa lên bản có phần này).
catalogs_uncounted() {
  query "SELECT count(*) FROM trademark_catalog_version v WHERE NOT EXISTS (SELECT 1 FROM trademark_catalog_word_count c WHERE c.catalog_version_id = v.id);" || echo ''
}
# Mỗi bản được đếm một lần, lúc nhập hoặc kích hoạt; bản có từ trước thì đếm ở đây. API đọc số đếm khi nạp catalog nên được khởi động lại.
count_words() {
  local left
  left=$(catalogs_uncounted)
  if [[ -z $left ]]; then echo "  Chưa đếm được từ của catalog: API đang chạy chưa có phần này. Chạy lg-update.sh rồi chạy lại lệnh này."; return 0; fi
  (( left > 0 )) || return 0
  say "Sẽ đếm từ của $left bản catalog có từ trước (mỗi bản một lần, vài phút với một triệu nhãn), rồi khởi động lại API."
  confirm "Làm bây giờ?"
  run_job 'A running API reads the counts' admin catalog word-counts || die "Không đếm được từ của catalog. Nhật ký của job: $STATE/last-job.log"
  dc restart api >/dev/null 2>&1 || die "Đã đếm, nhưng không khởi động lại được API: docker compose --profile prod restart api"
  wait_health || die "API chưa trả /health 200 sau khi khởi động lại. Xem: docker compose --profile prod logs --tail=100 api"
  echo "  Đã đếm từ của $left bản catalog."
}

# ---- lệnh ----
cmd_words() {
  local count archive pinned list
  count=$(words_loaded)
  [[ -n $count ]] || die "Không đọc được database. API và Postgres có đang chạy không?"
  if (( count > 0 )); then echo "Danh sách từ thông thường đã có trong database ($count từ)."; count_words; return 0; fi
  pinned=$(sed -n 's/^ARCHIVE_SHA256 = "\([0-9a-f]\{64\}\)"$/\1/p' "$REPO/scripts/build-common-words.py")
  [[ -n $pinned ]] || die "Không thấy SHA-256 đã ghim trong scripts/build-common-words.py"
  say "Sẽ tải danh sách từ SCOWL 2020.12.07 (khoảng 3 MB) từ SourceForge vào $WORDS, kiểm SHA-256, dựng danh sách và nạp vào database."
  echo "  .env không bị sửa. Thông báo bản quyền của SCOWL nằm cạnh danh sách (file .COPYRIGHT): đọc nó trước khi phân phối lại."
  confirm "Làm bây giờ?"
  mkdir -p "$WORDS"; archive=$WORDS/$SCOWL.tar.gz
  if [[ ! -f $archive ]] || [[ $(sha256sum "$archive" | cut -d' ' -f1) != "$pinned" ]]; then
    curl -fsSL --retry 3 -m 600 -o "$archive.part" "$SCOWL_URL" || { rm -f "$archive.part"; die "Không tải được SCOWL. Chưa đổi gì."; }
    if [[ $(sha256sum "$archive.part" | cut -d' ' -f1) != "$pinned" ]]; then
      rm -f "$archive.part"; die "File tải về không đúng SHA-256 đã ghim, đã xoá. Chưa đổi gì."
    fi
    mv "$archive.part" "$archive"
  fi
  echo "  SHA-256 của file tải về đúng."
  list=$REPO/catalogs/raw/common-words
  (umask 022; mkdir -p "$list"; python3 -I "$REPO/scripts/build-common-words.py" "$archive" "$list" >/dev/null) || die "Không dựng được danh sách từ."
  run_job '(Stored the common word list|The common word list is already loaded:)' -v "$list:/words:ro" admin catalog common-words "/words/$WORD_LIST.txt" \
    || die "Không nạp được danh sách từ. Nhật ký của job: $STATE/last-job.log"
  echo "  Đã nạp $(words_loaded) từ. Bước sau: trademark-setup.sh noise on"
  count_words
}

sql_catalogs() {
  query "SELECT version || '|' || records_loaded || '|' || source_date || '|' || imported_at::date FROM trademark_catalog_version ORDER BY id DESC LIMIT 10;"
}
# Bản đang dùng, đọc từ database: rỗng khi không ghim, hoặc bản đã ghim không có ở đó.
pinned_in_db() {
  local version; version=$(envget TRADEMARK_CATALOG_VERSION)
  [[ $version =~ ^[A-Za-z0-9][A-Za-z0-9._-]{0,99}$ ]] || return 0
  query "SELECT version FROM trademark_catalog_version WHERE version = '$version';"
}
# Ngày nguồn của bản đang dùng (ghim hoặc theo lần kích hoạt); rỗng khi không dùng bản nào.
served_date() {
  if is_on TRADEMARK_FOLLOW_ACTIVATION; then
    query "SELECT v.source_date FROM trademark_catalog_activation a JOIN trademark_catalog_version v ON v.id = a.catalog_version_id ORDER BY a.id DESC LIMIT 1;"
    return
  fi
  local version; version=$(envget TRADEMARK_CATALOG_VERSION)
  [[ $version =~ ^[A-Za-z0-9][A-Za-z0-9._-]{0,99}$ ]] || return 0
  query "SELECT source_date FROM trademark_catalog_version WHERE version = '$version';"
}

ask_value() {   # $1 giá trị đã có, $2 câu hỏi, $3 tuỳ chọn cần thêm khi không hỏi được
  if [[ -n $1 ]]; then printf '%s' "$1"; return; fi
  [[ -t 0 ]] && (( ! YES )) || die "Thiếu $3. Chưa đổi gì."
  local answer; read -r -p "  $2: " answer
  [[ -n $answer ]] || die "Thiếu $3. Chưa đổi gì."
  printf '%s' "$answer"
}

pin_catalog() {   # $1 bản trong database, hoặc @follow, @none
  local target=$1 before what
  if is_on TRADEMARK_FOLLOW_ACTIVATION; then before=@follow; else before=$(envget TRADEMARK_CATALOG_VERSION); before=${before:-@none}; fi
  if [[ $before == "$target" ]]; then echo "  Catalog này đang được dùng."; change_env '' ; return 0; fi
  case $target in
    @follow) what="Dùng lại catalog theo lần kích hoạt mới nhất."
             change_env "$what" TRADEMARK_CATALOG_VERSION= TRADEMARK_FOLLOW_ACTIVATION=true ;;
    @none)   what="Không dùng catalog nào (như trước)."
             change_env "$what" TRADEMARK_CATALOG_VERSION= TRADEMARK_FOLLOW_ACTIVATION=false ;;
    *)       what="Dùng catalog $target. Bản đang dùng vẫn nằm trong database để quay lại."
             change_env "$what" "TRADEMARK_CATALOG_VERSION=$target" TRADEMARK_FOLLOW_ACTIVATION=false ;;
  esac
  printf '%s\n' "$before" > "$STATE/catalog-previous"
  echo "  Quay lại bản trước: trademark-setup.sh catalog --back"
}

IMPORTED_VERSION=''
cmd_catalog() {
  if [[ ${1:-} == latest ]]; then
    [[ $# == 1 || ( $# == 2 && $2 == --discover ) ]] || die "catalog latest không nhận thêm tuỳ chọn nào ngoài --discover và --yes."
    catalog_latest "${2:-}"; return
  fi
  local file='' pin=0 back=0 label='' date='' license='' source='' url='' classes='' arg
  for arg in "$@"; do
    case $arg in
      --pin) pin=1 ;; --back) back=1 ;;
      --label=*) label=${arg#*=} ;; --source-date=*) date=${arg#*=} ;; --license=*) license=${arg#*=} ;;
      --source=*) source=${arg#*=} ;; --url=*) url=${arg#*=} ;; --classes=*) classes=${arg#*=} ;;
      -*) die "Không có tuỳ chọn này cho catalog. Xem phần đầu của script." ;;
      *) [[ -z $file ]] || die "Chỉ nhận một file."; file=$arg ;;
    esac
  done
  if (( back )); then
    [[ -s $STATE/catalog-previous ]] || die "Chưa có lần --pin nào để quay lại."
    pin_catalog "$(head -1 "$STATE/catalog-previous")"
    return 0
  fi
  [[ -n $file ]] || die "Dùng: trademark-setup.sh catalog <file.jsonl> [--pin]"
  [[ -f $file ]] || die "Không có file này."
  file=$(readlink -f "$file")
  local name raw=$REPO/catalogs/raw manifest=$CATALOGS/manifest.yaml report sha lines free
  name=$(basename "$file")
  [[ $name =~ ^[A-Za-z0-9][A-Za-z0-9._-]{0,99}$ && $name == *.jsonl ]] || die "Tên file chỉ dùng chữ, số, dấu chấm, gạch dưới, gạch ngang và kết thúc bằng .jsonl"
  label=${label:-$(printf '%s' "${name%.jsonl}" | tr '[:upper:]' '[:lower:]')}
  [[ $label =~ ^[a-z0-9][a-z0-9._-]{0,63}$ ]] || die "Nhãn của catalog chỉ dùng chữ thường, số, dấu chấm, gạch dưới, gạch ngang: thêm --label=<tên>"
  sha=$(sha256sum "$file" | cut -d' ' -f1); lines=$(wc -l < "$file")
  echo "File có $lines dòng, SHA-256 ${sha:0:12}…"

  # báo cáo của hf-convert nằm cạnh file: nguồn, giấy phép và ngày lấy từ đó
  report=$file.report.json
  if [[ -f $report ]]; then
    local found; found=$(python3 -I - "$report" "$sha" <<'PY'
import json, sys
report = json.load(open(sys.argv[1], encoding="utf-8"))
if report.get("outputSha256") != sys.argv[2]:
    sys.exit(3)
if report.get("completeness") == "INCOMPLETE":
    sys.exit(4)
source = report.get("source") or {}
for key in ("source_name", "url", "license", "source_date"):
    print(" ".join(str(source.get(key) or "").split()))
PY
    ) || case $? in
      3) die "Báo cáo cạnh file là của một file khác (SHA-256 khác nhau). Chưa đổi gì." ;;
      4) die "Báo cáo nói lần chuyển đổi này CHƯA ĐẦY ĐỦ. Chuyển đổi lại trước khi nhập. Chưa đổi gì." ;;
      *) die "Không đọc được báo cáo cạnh file. Chưa đổi gì." ;;
    esac
    local values; mapfile -t values <<< "$found"
    source=${source:-${values[0]:-}}; url=${url:-${values[1]:-}}; license=${license:-${values[2]:-}}; date=${date:-${values[3]:-}}
  fi

  local entry_sha=''
  [[ -f $manifest ]] && entry_sha=$(awk -v want="$label" '
    /^[[:space:]]*- version:/ {v=$3; gsub(/["\047]/, "", v); here=(v==want)}
    here && $1=="sha256:" {gsub(/["\047]/, "", $2); print $2; exit}' "$manifest")
  if [[ -n $entry_sha && $entry_sha != "$sha" ]]; then
    die "Manifest đã có nhãn $label cho một file khác. Thêm --label=<tên khác>. Chưa đổi gì."
  fi
  if [[ -z $entry_sha ]]; then
    date=$(ask_value "$date" "Ngày của dữ liệu nguồn (yyyy-mm-dd)" "--source-date=yyyy-mm-dd")
    [[ $date =~ ^[0-9]{4}-[0-9]{2}-[0-9]{2}$ ]] && date -d "$date" >/dev/null 2>&1 || die "Ngày nguồn phải là yyyy-mm-dd. Chưa đổi gì."
    source=$(ask_value "$source" "Tên nguồn dữ liệu" "--source=<tên nguồn>")
    url=$(ask_value "$url" "Địa chỉ của nguồn" "--url=<địa chỉ>")
    license=$(ask_value "$license" "Điều khoản dùng dữ liệu (bạn phải tự đọc)" "--license=<điều khoản>")
    classes=${classes:-9,14,16,18,20,21,24,25,27,28}
    [[ $classes =~ ^[0-9]{1,2}(,[0-9]{1,2})*$ ]] || die "--classes là các số Nice cách nhau bằng dấu phẩy. Chưa đổi gì."
  fi
  free=$(df -Pk "$REPO" | awk 'NR==2 {print int($4/1024)}')

  say "Sẽ nhập catalog $label vào database (bản mới, không xoá bản nào)."
  echo "  Mục manifest: $manifest (ngoài repo). Đĩa còn trống ${free} MB; một triệu nhãn cần khoảng 1 GB."
  echo "  Nhập một triệu nhãn mất vài phút. API vẫn chạy."
  confirm "Làm bây giờ?"
  if [[ $file != "$raw/$name" ]]; then
    if [[ -f $raw/$name && $(sha256sum "$raw/$name" | cut -d' ' -f1) != "$sha" ]]; then
      die "catalogs/raw đã có một file khác cùng tên. Đổi tên file rồi chạy lại. Chưa đổi gì."
    fi
    (umask 022; mkdir -p "$raw" && cp "$file" "$raw/.$name.part" && mv "$raw/.$name.part" "$raw/$name") || die "Không ghi được vào catalogs/raw của repo (quyền hoặc hết đĩa)."
  fi
  chmod a+r "$raw/$name" 2>/dev/null || true
  if [[ -z $entry_sha ]]; then
    (umask 022; mkdir -p "$CATALOGS")
    if [[ -f $manifest ]]; then
      cp "$manifest" "$manifest.before"
      sed -i 's/^catalogs:[[:space:]]*\[[[:space:]]*\][[:space:]]*$/catalogs:/' "$manifest"
      [[ -z $(tail -c 1 "$manifest") ]] || echo >> "$manifest"
    else printf 'catalogs:\n' > "$manifest"; fi
    LABEL=$label NAME=$name SOURCE=$source URL=$url LICENSE=$license DATE=$date SHA=$sha CLASSES=$classes python3 -I - >> "$manifest" <<'PY'
import json, os
e = os.environ
quoted = lambda key: json.dumps(e[key], ensure_ascii=False)
print(f"""  - version: {e['LABEL']}
    format_version: jsonl-2
    sources:
      - source_key: uspto
        file: {e['NAME']}
        source_name: {quoted('SOURCE')}
        url: {quoted('URL')}
        license: {quoted('LICENSE')}
        source_date: {e['DATE']}
        sha256: {e['SHA']}
    filters:
      include_classes: [{e['CLASSES'].replace(',', ', ')}]
      include_status: [REGISTERED, PENDING]""")
PY
    chmod a+r "$manifest"
  fi
  if ! run_job 'Trademark catalog version [A-Za-z0-9._-]+ \((ALREADY_)?IMPORTED\)' -v "$manifest:/catalogs/manifest.yaml:ro" trademark-import "--catalog=$label"; then
    if [[ -z $entry_sha ]]; then
      if [[ -f $manifest.before ]]; then mv "$manifest.before" "$manifest"; else rm -f "$manifest"; fi
    fi
    die "Không nhập được catalog. Nhật ký của job: $STATE/last-job.log. Bản đang dùng không đổi."
  fi
  rm -f "$manifest.before"
  local version row
  version=$(sed -E 's/^Trademark catalog version ([^ ]+) .*/\1/' <<< "$JOB_RESULT")
  row=$(query "SELECT records_loaded || '|' || source_date FROM trademark_catalog_version WHERE version = '$version';")
  [[ $JOB_RESULT == *ALREADY_IMPORTED* ]] && echo "  Catalog này đã có sẵn trong database."
  echo "  Bản: $version"
  echo "  Số nhãn: ${row%%|*}; ngày nguồn: ${row##*|}"
  IMPORTED_VERSION=$version
  if (( pin )); then pin_catalog "$version"
  elif [[ -z ${LATEST:-} ]]; then echo "  Chưa dùng. Để dùng: chạy lại lệnh này với --pin"; fi
}

# ---- catalog latest (ADR-140): dữ liệu mới nhất bằng một lệnh. Dừng giữa chừng thì chạy lại: file đã tải và đã chuyển đổi được dùng lại. ----
dataset_get() {   # $1: đường dẫn trên trang dataset, $2: file nhận; header của câu trả lời ở $2.head
  curl -fsSL --retry 3 -m 120 -D "$2.head" -o "$2" "$DATASET_URL/$1" < /dev/null || die "Không hỏi được $DATASET_URL (mạng?). Chưa đổi gì."
}

file_ok() {   # $1 file, $2 kích thước, $3 sha256|git, $4 mã băm như dataset ghi
  [[ -f $1 && $(stat -c %s "$1") == "$2" ]] || return 1
  if [[ $3 == sha256 ]]; then [[ $(sha256sum "$1" | cut -d' ' -f1) == "$4" ]]
  else [[ $(git hash-object --no-filters "$1") == "$4" ]]; fi
}

fetch_file() {   # $1 thư mục, $2 revision, $3 đường dẫn, $4 kích thước, $5 loại băm, $6 mã băm
  local out=$1/$3 url=$DATASET_URL/datasets/$DATASET/resolve/$2/$3 rc=0 have=0
  file_ok "$out" "$4" "$5" "$6" && return 0
  (umask 022; mkdir -p "$(dirname "$out")")
  [[ ! -f $out.part ]] || have=$(stat -c %s "$out.part")
  (( have <= $4 )) || { rm -f "$out.part"; have=0; }
  if (( have < $4 )) || [[ ! -f $out.part ]]; then
    echo "  Tải $3 ($(( $4 / 1000000 )) MB)..."
    (umask 022; curl -fL --retry 3 -C - -o "$out.part" "$url" < /dev/null) || rc=$?
    # 33: máy chủ không tải tiếp được, tải lại file này từ đầu
    if (( rc == 33 )); then rm -f "$out.part"; rc=0; (umask 022; curl -fL --retry 3 -o "$out.part" "$url" < /dev/null) || rc=$?; fi
    (( rc == 0 )) || die "Không tải được $3. Phần đã tải được giữ lại: chạy lại lệnh này để tải tiếp."
  fi
  file_ok "$out.part" "$4" "$5" "$6" || { rm -f "$out.part"; die "$3 tải về không đúng kích thước hoặc mã băm, đã xoá. Chạy lại lệnh này."; }
  mv -f "$out.part" "$out"
}

converted() {   # $1: hf-convert đã ghi xong file này và báo cáo của nó nói đủ
  [[ -f $1 && -f $1.report.json ]] || return 1
  python3 -I - "$1.report.json" "$(sha256sum "$1" | cut -d' ' -f1)" <<'PY'
import json, sys
report = json.load(open(sys.argv[1], encoding="utf-8"))
sys.exit(0 if report.get("completeness") == "COMPLETE" and report.get("outputSha256") == sys.argv[2] else 1)
PY
}

catalog_latest() {
  command -v python3 >/dev/null || die "Cần python3."
  mkdir -p "$STATE"; chmod 700 "$STATE"
  local rev license license_name day month served='' preview=0
  if [[ $1 != --discover ]]; then
    served=$(served_date) || die "Không đọc được database. API và Postgres có đang chạy không?"
  fi

  dataset_get "api/datasets/$DATASET/revision/main" "$STATE/dataset.json"
  read -r rev license license_name < <(python3 -I - "$STATE/dataset.json" <<'PY'
import json, sys
info = json.load(open(sys.argv[1], encoding="utf-8"))
card = info.get("cardData") or {}
print(info.get("sha") or "-", card.get("license") or "-", card.get("license_name") or "-")
PY
  ) || die "Không đọc được câu trả lời của dataset. Chưa đổi gì."
  [[ $rev =~ ^[0-9a-f]{40}$ ]] || die "Dataset không nói bản mới nhất. Chưa đổi gì."
  [[ "$license $license_name" == "$DATASET_LICENSE" ]] \
    || die "Card của dataset nay ghi giấy phép khác: $license, $license_name (khi đọc: ${DATASET_LICENSE/ /, }). Đọc $DATASET_URL/datasets/$DATASET; nếu đồng ý thì làm theo docs/deploy-vps.md mục 9. Chưa đổi gì."

  dataset_get "datasets/$DATASET/resolve/$rev/profile/build_lineage.json" "$STATE/dataset-lineage.json"
  day=$(python3 -I -c 'import json, sys; print(json.load(open(sys.argv[1], encoding="utf-8")).get("data_current_through") or "")' "$STATE/dataset-lineage.json") || day=''
  [[ $day =~ ^[0-9]{4}-[0-9]{2}-[0-9]{2}$ ]] || die "Dataset không nói dữ liệu tới ngày nào. Chưa đổi gì."
  month=${day%-*}
  if [[ -n $served && ! $day > $served ]]; then
    say "Không có gì mới: đang dùng dữ liệu tới ngày $served, bản mới nhất của dataset tới ngày $day."
    return 0
  fi

  dataset_get "api/datasets/$DATASET/tree/$rev?recursive=true" "$STATE/dataset-tree.json"
  # shortcut: đọc một trang của API (dataset có vài chục file); có trang sau thì dừng, không tải thiếu
  ! grep -qi '^link:.*rel="next"' "$STATE/dataset-tree.json.head" || die "Danh sách file của dataset dài hơn một trang: tải theo docs/deploy-vps.md mục 9. Chưa đổi gì."
  python3 -I - "$STATE/dataset-tree.json" > "$STATE/dataset-files" <<'PY' || die "Danh sách file của dataset không như mong đợi. Chưa đổi gì."
import json, re, sys
keep = {"lookups/status_codes.csv", "lookups/_sources.json", "profile/build_lineage.json"}
tables = set()
seen = set()
for entry in json.load(open(sys.argv[1], encoding="utf-8")):
    path = entry.get("path", "")
    table = re.fullmatch(r"data/(case_file|intl_class)/[A-Za-z0-9._-]+\.parquet", path)
    if entry.get("type") != "file" or not (table or path in keep):
        continue
    if path in seen:
        sys.exit(1)
    seen.add(path)
    lfs = entry.get("lfs") or {}
    kind, digest = ("sha256", lfs.get("oid", "")) if lfs else ("git", entry.get("oid", ""))
    size = int(lfs.get("size", entry.get("size", -1)))
    length = 64 if lfs else 40
    if not re.fullmatch(r"[0-9a-f]{%d}" % length, digest) or size < 0:
        sys.exit(1)
    if table:
        tables.add(table.group(1))
    print(path, size, kind, digest)
if tables != {"case_file", "intl_class"} or not keep <= seen:
    sys.exit(1)
PY

  if [[ $1 == --discover ]]; then
    local manifest_sha files
    manifest_sha=$(LC_ALL=C sort "$STATE/dataset-files" | sha256sum | cut -d' ' -f1)
    files=$(wc -l < "$STATE/dataset-files")
    say "Hugging Face (bản dựng lại): revision $rev, watermark do nguồn công bố $day."
    echo "  Manifest dự kiến ($files file, SHA-256 $manifest_sha): $STATE/dataset-files"
    echo "  Chưa đối chiếu độ phủ với USPTO và chưa kiểm tra bytes dữ liệu."
    return 0
  fi

  # thư mục của riêng bản này: hai bản của một tháng không trộn file
  local raw=$REPO/catalogs/raw dir out total=0 remaining=0 path size kind hash have
  dir=$raw/hf-$month-${rev:0:8}
  out=hf-uspto-$month-${rev:0:8}.jsonl
  while read -r path size kind hash; do
    total=$((total + size))
    [[ -f $dir/$path && $(stat -c %s "$dir/$path") == "$size" ]] && continue
    have=0; [[ ! -f $dir/$path.part ]] || have=$(stat -c %s "$dir/$path.part")
    (( have <= size )) || have=0
    remaining=$((remaining + size - have))
  done < "$STATE/dataset-files"

  local free ram probe=$raw
  while [[ ! -d $probe ]]; do probe=$(dirname "$probe"); done
  [[ -w $probe ]] || die "Không ghi được vào catalogs/raw của repo. Chạy một lần: sudo chgrp $(id -gn) catalogs/raw && sudo chmod 2775 catalogs/raw, rồi chạy lại. Chưa đổi gì."
  free=$(( $(df -Pk "$REPO" | awk 'NR==2 {print $4}') * 1024 ))
  (( free >= remaining + CATALOG_DISK )) \
    || die "Thiếu đĩa: còn $((free / 1000000000)) GB, cần khoảng $(( (remaining + CATALOG_DISK) / 1000000000 )) GB (tải $((remaining / 1000000)) MB, chuyển đổi và database phần còn lại). Chưa đổi gì."
  ram=$(awk '/^MemAvailable:/ {printf "%.0f", $2 * 1024}' "$MEMINFO")
  (( ${ram:-0} >= CONVERT_RAM )) \
    || die "Máy còn $(( ${ram:-0} / 1000000 )) MB RAM trống, bước chuyển đổi cần khoảng $((CONVERT_RAM / 1000000)) MB. Tắt tạm thứ đang tốn RAM (ví dụ AI sidecar: pictures off) rồi chạy lại. Chưa đổi gì."
  if is_on LISTING_GUARD_WORKSPACE_ENABLED && is_on LISTING_GUARD_WORKSPACE_AUDIT_ENABLED && is_on LISTING_GUARD_CONSOLE_ENABLED; then
    # API cũ hơn script không có bước xem trước: biết ngay, trước khi tải gì
    dc exec -T api grep -q 'workspace/audit/CatalogPreviewRunner.class' /app/app.jar < /dev/null > /dev/null 2>&1 \
      || die "API chưa chạy, hoặc đang chạy bản cũ chưa có bước xem trước: cập nhật bằng lg-update.sh rồi chạy lại. Chưa đổi gì."
    preview=1
  fi

  say "Bản mới nhất của dataset $DATASET: dữ liệu tới ngày $day (tháng $month), bản ${rev:0:8}. Đang dùng: ${served:+dữ liệu tới ngày $served}${served:-chưa có}."
  echo "  Phải tải $((remaining / 1000000)) MB (cả bản: $((total / 1000000)) MB). Đĩa còn trống $((free / 1000000000)) GB."
  echo "  Giấy phép theo card: $license, $license_name (\"United States government work — public domain\"). Đây là bản dựng lại của bên thứ ba, chưa ai kiểm chứng điều khoản thay bạn."
  echo "  Card: $DATASET_URL/datasets/$DATASET"
  echo "  Sẽ tải, chuyển đổi, nhập vào database (bản mới, không xoá bản nào), đếm từ, xem trước listing, và giữ catalog đang dùng."
  confirm "Bạn đã đọc điều khoản và đồng ý tải?"

  say "Tải vào catalogs/raw/$(basename "$dir") (dừng giữa chừng được, chạy lại thì tải tiếp)..."
  local files line
  mapfile -t files < "$STATE/dataset-files"
  for line in "${files[@]}"; do
    read -r path size kind hash <<< "$line"
    fetch_file "$dir" "$rev" "$path" "$size" "$kind" "$hash"
  done

  if converted "$raw/$out"; then echo "  Đã chuyển đổi rồi: $out."
  else
    say "Chuyển đổi (vài phút; lần đầu còn dựng image hf-convert)..."
    run_job '^sha256: [0-9a-f]{64}' --build --user "$(id -u):$(id -g)" hf-convert "--input=$(basename "$dir")" "--output=$out" \
      --distinctiveness=distinctiveness-2026-11 --overwrite \
      || die "Chuyển đổi không xong. Nhật ký: $STATE/last-job.log. Chạy lại lệnh này."
  fi

  local asked=$YES version LATEST=1
  YES=1; cmd_catalog "$raw/$out"; count_words; YES=$asked
  version=$IMPORTED_VERSION

  if (( preview )); then
    say "Xem trước: kiểm tối đa 200 listing đang bán với catalog đang dùng rồi với bản mới, không ghi gì..."
    run_job '^=== catalog-preview: end ===' -e SPRING_PROFILES_ACTIVE=prod,catalog-preview -e SPRING_MAIL_HOST=localhost \
      -e LISTING_GUARD_WORKSPACE_AUDIT_AUTO_START=false -e LISTING_GUARD_TSDR_RECHECK_ENABLED=false -e JAVA_TOOL_OPTIONS=-Xmx768m api "--catalog=$version" \
      || die "Không xem trước được, nên chưa dùng bản mới. Nhật ký: $STATE/last-job.log. Chạy lại lệnh này."
    sed -n '/^=== catalog-preview ===$/,/^=== catalog-preview: end ===$/{//!p}' <<< "$JOB_OUTPUT" | sed 's/^/  /'
  else
    echo "  Không xem trước được: kho listing hoặc kiểm tra nền đang tắt."
  fi

  echo "  Đã chuẩn bị ứng viên $version. Catalog đang dùng không đổi."
  echo "  Dữ liệu dựng lại từ Hugging Face chưa chứng minh độ phủ USPTO. Cần review riêng trước khi đổi catalog."
}

cmd_noise() {
  case ${1:-} in
    on)
      local count; count=$(words_loaded)
      [[ -n $count ]] || die "Không đọc được database. API và Postgres có đang chạy không?"
      (( count > 0 )) || die "Chưa có danh sách từ thông thường: chạy trademark-setup.sh words trước. Chưa đổi gì."
      count_words
      change_env "Bật giảm nhiễu. Mọi listing trong kho được kiểm lại một lượt ở nền." LISTING_GUARD_TRADEMARK_NOISE_REDUCTION_ENABLED=true ;;
    off)
      change_env "Tắt giảm nhiễu. Mọi listing trong kho được kiểm lại một lượt ở nền." LISTING_GUARD_TRADEMARK_NOISE_REDUCTION_ENABLED=false ;;
    *) die "Dùng: trademark-setup.sh noise on|off" ;;
  esac
}

# Phần nào khác đang dùng kho ảnh: rỗng khi không có phần nào. $1: biến của phần sắp tắt, không tính nó.
using_store() {
  local parts=''
  if [[ $1 != LISTING_GUARD_WORKSPACE_LISTING_PREVIEW_ENABLED ]] && is_on LISTING_GUARD_WORKSPACE_LISTING_PREVIEW_ENABLED; then parts+=', tab "Xem trước"'; fi
  if [[ $1 != LISTING_GUARD_WORKSPACE_DESIGN_CHECK_ENABLED ]] && is_on LISTING_GUARD_WORKSPACE_DESIGN_CHECK_ENABLED; then parts+=', kiểm thiết kế'; fi
  if is_on LISTING_GUARD_WORKSPACE_DESIGN_OBJECTS_ENABLED; then parts+=', vật thể trong ảnh'; fi
  if is_on LISTING_GUARD_WORKSPACE_TAKEDOWNS_ENABLED; then parts+=', thiết kế đã bị gỡ'; fi
  if is_on LISTING_GUARD_WORKSPACE_LOGO_GALLERY_ENABLED; then parts+=', thư viện logo'; fi
  if [[ -n $(envget LISTING_GUARD_AI_SIDECAR_BASE_URL) ]]; then parts+=', AI sidecar'; fi
  printf '%s' "${parts#, }"
}

# Màn hình của app chỉ có khi kho listing và menu của app bật (AppNavEnabled), cộng những biến nêu ở đây: in dòng .env đang thiếu, không in giá trị đang có.
app_missing() {
  local key missing=''
  for key in LISTING_GUARD_CONSOLE_ENABLED LISTING_GUARD_WORKSPACE_ENABLED LISTING_GUARD_WORKSPACE_PROJECTS_ENABLED LISTING_GUARD_APP_NAV_ENABLED "$@"; do
    is_on "$key" || missing+=" $key=true"
  done
  [[ $(envget LISTING_GUARD_CONSOLE_MODE | tr '[:upper:]' '[:lower:]') == workspace ]] || missing+=' LISTING_GUARD_CONSOLE_MODE=workspace'
  printf '%s' "${missing# }"
}
preview_missing() { app_missing LISTING_GUARD_WORKSPACE_FAMILIES_ENABLED LISTING_GUARD_WORKSPACE_LISTING_PAGE_ENABLED; }   # ListingPreviewScreen
designs_missing() { app_missing LISTING_GUARD_WORKSPACE_AUDIT_ENABLED; }   # DesignCheckConfig, AppNavEnabled

cmd_preview() {
  local missing used changes
  case ${1:-} in
    on)
      missing=$(preview_missing)
      [[ -z $missing ]] || die "Tab \"Xem trước\" nằm trên trang listing của app. .env còn thiếu: $missing. Chưa đổi gì."
      changes=(LISTING_GUARD_WORKSPACE_LISTING_PREVIEW_ENABLED=true LISTING_GUARD_WORKSPACE_ASSETS_ENABLED=true)
      [[ -n $(envget LISTING_GUARD_WORKSPACE_ASSETS_DIRECTORY) ]] || changes+=(LISTING_GUARD_WORKSPACE_ASSETS_DIRECTORY=/data/assets)
      change_env "Bật tab \"Xem trước\" và kho ảnh của listing. Không dùng AI sidecar: chữ trên ảnh chỉ được đọc khi có pictures on." "${changes[@]}" ;;
    off)
      used=$(using_store LISTING_GUARD_WORKSPACE_LISTING_PREVIEW_ENABLED)
      if [[ -n $used ]]; then
        change_env "Tắt tab \"Xem trước\". Kho ảnh vẫn bật vì còn phần đang dùng: $used." LISTING_GUARD_WORKSPACE_LISTING_PREVIEW_ENABLED=false
      else
        change_env "Tắt tab \"Xem trước\" và kho ảnh, tab \"Ảnh\" của listing cũng ẩn. Ảnh đã có được giữ lại, bật lại là thấy." \
          LISTING_GUARD_WORKSPACE_LISTING_PREVIEW_ENABLED=false LISTING_GUARD_WORKSPACE_ASSETS_ENABLED=false
      fi ;;
    *) die "Dùng: trademark-setup.sh preview on|off" ;;
  esac
}

cmd_designs() {
  local missing used changes
  case ${1:-} in
    on)
      missing=$(designs_missing)
      [[ -z $missing ]] || die "Kiểm thiết kế cần kho listing, project, kiểm tra nền và menu của app. .env còn thiếu: $missing. Chưa đổi gì."
      changes=(LISTING_GUARD_WORKSPACE_DESIGN_CHECK_ENABLED=true LISTING_GUARD_WORKSPACE_ASSETS_ENABLED=true)
      [[ -n $(envget LISTING_GUARD_WORKSPACE_ASSETS_DIRECTORY) ]] || changes+=(LISTING_GUARD_WORKSPACE_ASSETS_DIRECTORY=/data/assets)
      change_env "Bật kiểm thiết kế và kho ảnh." "${changes[@]}"
      if [[ -z $(envget LISTING_GUARD_AI_SIDECAR_BASE_URL) ]]; then
        echo "  Không có AI sidecar: máy không đọc ảnh. $BY_HAND"
      fi ;;
    off)
      used=$(using_store LISTING_GUARD_WORKSPACE_DESIGN_CHECK_ENABLED)
      if [[ -n $used ]]; then
        change_env "Tắt kiểm thiết kế. Kho ảnh vẫn bật vì còn phần đang dùng: $used. Thiết kế và kết quả đã có được giữ lại, bật lại là thấy." \
          LISTING_GUARD_WORKSPACE_DESIGN_CHECK_ENABLED=false
      else
        change_env "Tắt kiểm thiết kế và kho ảnh, tab \"Ảnh\" của listing cũng ẩn. Ảnh, thiết kế và kết quả đã có được giữ lại, bật lại là thấy." \
          LISTING_GUARD_WORKSPACE_DESIGN_CHECK_ENABLED=false LISTING_GUARD_WORKSPACE_ASSETS_ENABLED=false
      fi ;;
    *) die "Dùng: trademark-setup.sh designs on|off" ;;
  esac
}

sidecar_health() {
  local id; id=$(dc --profile ai ps -q ai-sidecar 2>/dev/null | head -1)
  [[ -n $id ]] || { echo none; return; }
  docker inspect -f '{{if .State.Health}}{{.State.Health.Status}}{{else}}{{.State.Status}}{{end}}' "$id" 2>/dev/null || echo none
}
wait_sidecar() {
  local t=0
  while (( t < SIDECAR_TIMEOUT )); do
    [[ $(sidecar_health) == healthy ]] && { echo "  Sidecar sẵn sàng."; return 0; }
    sleep "$POLL"; t=$((t + POLL))
  done
  return 1
}

text_only() { [[ $(envget AI_SIDECAR_ENGINES) == ocr ]]; }
ram_total() { awk '/^MemTotal:/ {printf "%.0f", $2 * 1024}' "$MEMINFO"; }

# $1: RAM máy cần (byte), $2: câu nói cần bao nhiêu. Thiếu RAM hoặc thiếu phần phải bật sẵn thì dừng, chưa đổi gì.
pictures_needs() {
  local total missing=() key
  total=$(ram_total)
  (( ${total:-0} >= $1 )) || die "Máy có $(( ${total:-0} / 1000000000 )) GB RAM, $2 Kiểm thiết kế không cần sidecar: chạy trademark-setup.sh designs on. Chưa đổi gì."
  for key in LISTING_GUARD_CONSOLE_ENABLED LISTING_GUARD_WORKSPACE_ENABLED LISTING_GUARD_WORKSPACE_AUDIT_ENABLED LISTING_GUARD_WORKSPACE_PROJECTS_ENABLED; do
    is_on "$key" || missing+=("$key")
  done
  (( ${#missing[@]} == 0 )) || die "Kiểm thiết kế cần kho listing, kiểm tra nền và project. Đang tắt: ${missing[*]}. Chưa đổi gì."
}

# Sidecar theo .env chưa bị sửa: như trước lệnh này, hoặc dừng nếu trước đó không dùng.
restore_sidecar() {
  if [[ -n $(envget LISTING_GUARD_AI_SIDECAR_BASE_URL) ]]; then dc --profile ai up -d --no-deps ai-sidecar >/dev/null 2>&1 || true
  else dc --profile ai stop ai-sidecar >/dev/null 2>&1 || true; fi
}

# $1: phần sidecar nạp, $2: trần RAM của nó, $3: câu nói của change_env, còn lại: KEY=VALUE. Dựng sidecar của commit này, chạy nó với $1 và $2, rồi mới sửa .env.
pictures_start() {
  local engines=$1 memory=$2 what=$3 folder; shift 3
  local changes=(LISTING_GUARD_WORKSPACE_ASSETS_ENABLED=true LISTING_GUARD_WORKSPACE_DESIGN_CHECK_ENABLED=true "LISTING_GUARD_AI_SIDECAR_BASE_URL=$SIDECAR_URL" "$@")
  folder=$(envget LISTING_GUARD_WORKSPACE_ASSETS_DIRECTORY)
  [[ -n $folder ]] || changes+=(LISTING_GUARD_WORKSPACE_ASSETS_DIRECTORY=/data/assets)
  echo "  Lần dựng đầu tải vài GB thư viện và mô hình, mất 10 đến 30 phút, và cần khoảng 10 GB đĩa (còn trống $(df -Pk "$REPO" | awk 'NR==2 {print int($4/1048576)}') GB)."
  confirm "Làm bây giờ?"
  dc --profile ai build ai-sidecar || die "Không dựng được sidecar. .env chưa bị sửa."
  (export AI_SIDECAR_ENGINES="$engines" AI_SIDECAR_MEM_LIMIT="$memory"; dc --profile ai up -d --no-deps ai-sidecar >/dev/null 2>&1) \
    || { restore_sidecar; die "Không chạy được sidecar. .env chưa bị sửa."; }
  wait_sidecar || { restore_sidecar
    die "Sidecar chưa sẵn sàng sau ${SIDECAR_TIMEOUT} giây. .env chưa bị sửa. Xem: docker compose --profile prod --profile ai logs --tail=100 ai-sidecar"; }
  # API không lên thì sidecar cũng về như trước lệnh này
  if ! (YES=1; change_env "$what" "${changes[@]}"); then restore_sidecar; exit 1; fi
}

cmd_pictures() {
  # hai phần cần sidecar; kiểm thiết kế thì không, nên off không tắt nó
  local flags=(LISTING_GUARD_WORKSPACE_IMAGE_TEXT_COLUMNS LISTING_GUARD_WORKSPACE_DESIGN_OBJECTS_ENABLED)
  local confirm_text=LISTING_GUARD_WORKSPACE_DESIGN_CHECK_CONFIRM_READ_TEXT changes memory
  case ${1:-} in
    on)
      pictures_needs "$RAM_NEEDED" 'AI sidecar đầy đủ cần 12 GB (chỉ đọc chữ: trademark-setup.sh pictures text, từ 8 GB).'
      memory=$(envget AI_SIDECAR_MEM_LIMIT)
      if [[ -z $memory ]] || text_limit "$memory"; then memory=3g; fi
      changes=("${flags[@]/%/=true}")
      # những dòng pictures text đã thêm thì đổi lại
      [[ -z $(envget AI_SIDECAR_ENGINES) ]] || changes+=(AI_SIDECAR_ENGINES=all)
      ! text_limit "$(envget AI_SIDECAR_MEM_LIMIT)" || changes+=(AI_SIDECAR_MEM_LIMIT=3g)
      [[ -z $(envget "$confirm_text") ]] || changes+=("$confirm_text=false")
      say "Sẽ dựng và chạy AI sidecar trên máy này (đọc chữ và tìm vật thể trong ảnh; chỉ mạng nội bộ), rồi bật kho ảnh, kiểm thiết kế và vật thể."
      echo "  Độ nhạy của phần tìm vật thể trên thiết kế thật chưa được đo."
      pictures_start all "$memory" "Bật kho ảnh, kiểm thiết kế và vật thể trong ảnh." "${changes[@]}" ;;
    text)
      pictures_needs "$TEXT_RAM_NEEDED" 'đọc chữ trong ảnh cần 8 GB.'
      say "Sẽ dựng và chạy AI sidecar trên máy này chỉ để đọc chữ trong ảnh (chỉ mạng nội bộ, trần RAM $TEXT_MEM), rồi bật kho ảnh và kiểm thiết kế."
      echo "  Vật thể, nhân vật và logo trong ảnh KHÔNG được kiểm: người gửi thiết kế phải xem ảnh và xác nhận chữ máy đọc."
      # trần mặc định của PostgreSQL là 4 GB: cùng API và sidecar thì quá 8 GB
      local db=$(envget POSTGRES_MEM_LIMIT); db=${db,,}
      if (( $(ram_total) < RAM_NEEDED )) && [[ -z $db || $db =~ ^(([4-9]|[1-9][0-9]+)g|([4-9][0-9]{3}|[1-9][0-9]{4,})m)$ ]]; then
        echo "  PostgreSQL đang được dùng tới ${db:-4g}. Máy 8 GB nên đặt POSTGRES_MEM_LIMIT=3g trong .env (docs/deploy-vps.md, mục 1); lệnh này không sửa database."
      fi
      pictures_start ocr "$TEXT_MEM" "Bật đọc chữ trên ảnh; tắt tìm vật thể và thư viện logo." \
        LISTING_GUARD_WORKSPACE_IMAGE_TEXT_COLUMNS=true LISTING_GUARD_WORKSPACE_DESIGN_OBJECTS_ENABLED=false LISTING_GUARD_WORKSPACE_LOGO_GALLERY_ENABLED=false \
        "$confirm_text=true" AI_SIDECAR_ENGINES=ocr "AI_SIDECAR_MEM_LIMIT=$TEXT_MEM" ;;
    off)
      # chỉ những gì cần sidecar; thư viện logo so bằng phần tìm vật thể nên tắt cùng một lần. Kiểm thiết kế, thiết kế đã bị gỡ và kho ảnh giữ nguyên
      changes=("${flags[@]/%/=false}" LISTING_GUARD_WORKSPACE_LOGO_GALLERY_ENABLED=false LISTING_GUARD_AI_SIDECAR_BASE_URL=)
      [[ -z $(envget "$confirm_text") ]] || changes+=("$confirm_text=false")
      # sidecar trở về mặc định: bản cũ hơn không hiểu AI_SIDECAR_ENGINES, nạp cả mô hình vật thể dưới trần của "chỉ đọc chữ" thì hết RAM
      [[ -z $(envget AI_SIDECAR_ENGINES) ]] || changes+=(AI_SIDECAR_ENGINES=all)
      ! text_limit "$(envget AI_SIDECAR_MEM_LIMIT)" || changes+=(AI_SIDECAR_MEM_LIMIT=3g)
      change_env "Tắt đọc chữ và tìm vật thể trong ảnh, thư viện logo và AI sidecar. Kho ảnh, kiểm thiết kế và thiết kế đã bị gỡ giữ nguyên như đang bật hay tắt. Kết quả đã có được giữ lại." "${changes[@]}"
      dc --profile ai stop ai-sidecar >/dev/null 2>&1 || true
      echo "  Đã dừng sidecar. pictures on không bật lại thư viện logo: chạy logos on nếu cần."
      if is_on LISTING_GUARD_WORKSPACE_DESIGN_CHECK_ENABLED; then echo "  Kiểm thiết kế vẫn chạy, máy không đọc ảnh nữa. $BY_HAND Tắt: designs off."; fi ;;
    *) die "Dùng: trademark-setup.sh pictures on|text|off" ;;
  esac
}

cmd_takedowns() {
  case ${1:-} in
    on)
      is_on LISTING_GUARD_WORKSPACE_ASSETS_ENABLED \
        || die "Phần này cần kho ảnh, đang tắt: chạy trademark-setup.sh designs on hoặc trademark-setup.sh preview on trước, cả hai không cần sidecar. Chưa đổi gì."
      change_env "Bật phần thiết kế đã bị gỡ. Một job ở nền đọc từng ảnh đã có để so sánh được; không cần sidecar." LISTING_GUARD_WORKSPACE_TAKEDOWNS_ENABLED=true ;;
    off)
      change_env "Tắt phần thiết kế đã bị gỡ. Những lần gỡ đã ghi được giữ lại, bật lại là thấy." LISTING_GUARD_WORKSPACE_TAKEDOWNS_ENABLED=false ;;
    *) die "Dùng: trademark-setup.sh takedowns on|off" ;;
  esac
}

cmd_logos() {
  case ${1:-} in
    on)
      local missing='' count
      is_on LISTING_GUARD_WORKSPACE_ASSETS_ENABLED || missing+=', kho ảnh'
      is_on LISTING_GUARD_WORKSPACE_DESIGN_OBJECTS_ENABLED || missing+=', vật thể trong ảnh'
      [[ -n $(envget LISTING_GUARD_AI_SIDECAR_BASE_URL) ]] || missing+=', AI sidecar'
      [[ -z $missing ]] || die "Phần này cần những phần đang tắt: ${missing#, }. Chạy trademark-setup.sh pictures on trước. Chưa đổi gì."
      [[ $(sidecar_health) == healthy ]] || die "AI sidecar chưa sẵn sàng: chạy trademark-setup.sh pictures on, nó mở lại sidecar. Chưa đổi gì."
      count=$(logos_loaded)
      [[ -n $count ]] || die "Không đọc được thư viện logo trong database. API và Postgres có đang chạy không? Chưa đổi gì."
      if (( count == 0 )); then
        say "CẢNH BÁO: thư viện logo đang trống, nên bật lên vẫn chưa so với logo nào và màn hình sẽ nói như vậy. Cách nạp logo: docs/logo-gallery.md"
      fi
      change_env "Bật so ảnh với thư viện logo ($count logo). Khi thư viện có logo, ảnh đã xem trước đó được xem lại một lượt ở nền." \
        LISTING_GUARD_WORKSPACE_LOGO_GALLERY_ENABLED=true ;;
    off)
      change_env "Tắt so ảnh với thư viện logo. Thư viện và câu trả lời đã có được giữ lại." LISTING_GUARD_WORKSPACE_LOGO_GALLERY_ENABLED=false ;;
    *) die "Dùng: trademark-setup.sh logos on|off" ;;
  esac
}

cmd_status() {
  local count pinned rows logos left
  say "Phần trademark trên máy này"
  echo "  /health                : $( [[ $(health_code) == 200 ]] && echo '200' || echo 'chưa đạt')"
  count=$(words_loaded)
  echo "  Từ thông thường        : ${count:-không đọc được database}${count:+ từ trong database}"
  echo "  Giảm nhiễu             : $(on_off LISTING_GUARD_TRADEMARK_NOISE_REDUCTION_ENABLED)"
  left=$(catalogs_uncounted)
  if [[ -n $left ]]; then
    if (( left > 0 )); then echo "  Đếm từ của catalog     : còn $left bản chưa đếm (trademark-setup.sh words)"; else echo "  Đếm từ của catalog     : đủ"; fi
  fi
  if is_on TRADEMARK_FOLLOW_ACTIVATION; then echo "  Catalog đang dùng      : theo lần kích hoạt mới nhất"
  elif [[ -z $(envget TRADEMARK_CATALOG_VERSION) ]]; then echo "  Catalog đang dùng      : không có"
  else
    pinned=$(pinned_in_db || true)
    echo "  Catalog đang dùng      : ${pinned:-bản ghi trong .env không có trong database}"
  fi
  rows=$(sql_catalogs || true)
  if [[ -n $rows ]]; then
    echo "  Catalog trong database (mới nhất trước; bản | số nhãn | ngày nguồn | ngày nhập):"
    sed 's/^/    /; s/|/ | /g' <<< "$rows"
  fi
  echo "  Kho ảnh                : $(on_off LISTING_GUARD_WORKSPACE_ASSETS_ENABLED)"
  echo "  Kiểm thiết kế          : $(on_off LISTING_GUARD_WORKSPACE_DESIGN_CHECK_ENABLED)"
  echo "  Vật thể trong ảnh      : $(on_off LISTING_GUARD_WORKSPACE_DESIGN_OBJECTS_ENABLED)"
  echo "  Hai cột chữ trên ảnh   : $(on_off LISTING_GUARD_WORKSPACE_IMAGE_TEXT_COLUMNS)"
  if [[ -n $(envget LISTING_GUARD_AI_SIDECAR_BASE_URL) ]]; then echo "  AI sidecar             : bật, $( [[ $(sidecar_health) == healthy ]] && echo 'sẵn sàng' || echo 'CHƯA sẵn sàng')$(text_only && echo ', chỉ đọc chữ')"
  else echo "  AI sidecar             : tắt"; fi
  echo "  Thiết kế đã bị gỡ      : $(on_off LISTING_GUARD_WORKSPACE_TAKEDOWNS_ENABLED)"
  logos=$(logos_loaded)
  echo "  Thư viện logo          : $(on_off LISTING_GUARD_WORKSPACE_LOGO_GALLERY_ENABLED), ${logos:-không đọc được database}${logos:+ logo trong database}"
  echo "  Xem trước listing      : $(on_off LISTING_GUARD_WORKSPACE_LISTING_PREVIEW_ENABLED)"
  [[ -s $STATE/catalog-previous ]] && echo "  Có thể về catalog trước: trademark-setup.sh catalog --back"
  return 0
}

# Gọi từ cmd_check, dùng report của nó. Cảnh báo cùng mức với trang: hơn một nửa listing "Cần sửa ngay".
check_quality() {
  local rows name fix watch ok unchecked p50 p95 answered wrong tfix twatch rfix rwatch judged line why
  if ! rows=$(sql_quality); then report WARN 'Chưa đọc được số liệu chất lượng kiểm (API chưa lên bản có nó?)'; return 0; fi
  if [[ -z $rows ]]; then report PASS 'Chất lượng kiểm: chưa có listing nào được kiểm'; return 0; fi
  while IFS='|' read -r name fix watch ok unchecked p50 p95 answered wrong tfix twatch rfix rwatch; do
    judged=$((fix + watch + ok))
    if (( judged == 0 )); then report WARN "Chất lượng kiểm ($name): $unchecked listing chưa kiểm đủ, chưa có tỉ lệ"; continue; fi
    line="Chất lượng kiểm ($name): Cần sửa ngay $(pct "$fix" "$judged")% ($fix), Nên xem $(pct "$watch" "$judged")% ($watch), Ổn $(pct "$ok" "$judged")% ($ok)"
    (( unchecked == 0 )) || line+=", chưa kiểm đủ $unchecked"
    # hai phần tách riêng (ADR-137): một listing có thể bị giữ bởi cả hai
    line+="; kiểm nhãn hiệu: Cần sửa ngay $(pct "$tfix" "$judged")% ($tfix), Nên xem $(pct "$twatch" "$judged")% ($twatch)"
    line+="; trường thiếu và quy tắc sàn: Cần sửa ngay $(pct "$rfix" "$judged")% ($rfix), Nên xem $(pct "$rwatch" "$judged")% ($rwatch)"
    [[ -z $p50 ]] || line+="; kiểm một listing: trung vị $p50 ms, 95% $p95 ms"
    (( answered == 0 )) || line+="; Báo nhầm $wrong/$answered"
    if (( 2 * fix <= judged )); then report PASS "$line"; continue; fi
    if (( 2 * tfix > judged && 2 * rfix > judged )); then why='vì kiểm nhãn hiệu, và cũng hơn một nửa vì trường thiếu và quy tắc sàn'
    elif (( 2 * tfix > judged )); then why='vì kiểm nhãn hiệu'
    elif (( 2 * rfix > judged )); then why='vì trường thiếu và quy tắc sàn'
    else why='khi cộng cả hai phần'; fi
    report WARN "$line. Hơn một nửa listing đang \"Cần sửa ngay\" $why: xem trang Chất lượng kiểm."
  done <<< "$rows"
}

cmd_check() {
  local failed=0 count pinned code key state
  report() { printf '%-5s %s\n' "$1" "$2"; [[ $1 != FAIL ]] || failed=1; }
  if [[ $(health_code) == 200 ]]; then report PASS '/health trả 200'; else report FAIL '/health không trả 200'; fi
  for key in LISTING_GUARD_APP_TRADEMARK_ENABLED LISTING_GUARD_WORKSPACE_ENABLED LISTING_GUARD_CONSOLE_ENABLED LISTING_GUARD_WORKSPACE_AUDIT_ENABLED LISTING_GUARD_WORKSPACE_PROJECTS_ENABLED; do
    is_on "$key" || report WARN "Trang Trademark cần $key=true"
  done
  [[ $(envget LISTING_GUARD_WORKSPACE_ALERTS_MODE) == project ]] || report WARN 'Trang Trademark cần LISTING_GUARD_WORKSPACE_ALERTS_MODE=project'
  count=$(words_loaded)
  if [[ -z $count ]]; then report FAIL 'Không đọc được database'
  elif (( count > 0 )); then report PASS "Danh sách từ thông thường: $count từ"
  elif is_on LISTING_GUARD_TRADEMARK_NOISE_REDUCTION_ENABLED; then report FAIL 'Giảm nhiễu bật nhưng chưa có danh sách từ'
  else report WARN 'Chưa nạp danh sách từ thông thường (trademark-setup.sh words)'; fi
  if is_on LISTING_GUARD_TRADEMARK_NOISE_REDUCTION_ENABLED; then report PASS 'Giảm nhiễu bật'; else report WARN 'Giảm nhiễu tắt (trademark-setup.sh noise on)'; fi
  if is_on LISTING_GUARD_TRADEMARK_NOISE_REDUCTION_ENABLED; then
    count=$(catalogs_uncounted)
    if [[ -n $count ]] && (( count > 0 )); then report WARN "$count bản catalog chưa đếm từ: từ hay gặp trong catalog chưa được hạ mức (trademark-setup.sh words)"; fi
  fi
  if is_on TRADEMARK_FOLLOW_ACTIVATION; then
    if [[ -n $(envget TRADEMARK_CATALOG_VERSION) ]]; then report FAIL 'Vừa ghim catalog vừa đi theo lần kích hoạt'; else report PASS 'Catalog theo lần kích hoạt mới nhất'; fi
  elif [[ -z $(envget TRADEMARK_CATALOG_VERSION) ]]; then report FAIL 'Chưa dùng catalog nào (trademark-setup.sh catalog <file.jsonl> --pin)'
  else
    pinned=$(pinned_in_db || true)
    if [[ -n $pinned ]]; then report PASS "Catalog đang ghim có trong database: $(query "SELECT records_loaded || ' nhãn, ngày nguồn ' || source_date FROM trademark_catalog_version WHERE version = '$pinned';")"
    else report FAIL 'Catalog đang ghim không có trong database'; fi
  fi
  local day age
  day=$(served_date || true)
  if [[ -n $day ]]; then
    age=$(( ($(date -u +%s) - $(date -u -d "$day" +%s)) / 86400 ))
    (( age < STALE_DAYS )) || report WARN "Dữ liệu nhãn hiệu tới ngày $day, đã $age ngày: chạy trademark-setup.sh catalog latest"
  fi
  if [[ -r $SMOKE_KEY_FILE ]]; then
    key=$(tr -d '[:space:]' < "$SMOKE_KEY_FILE"); code=$(envget API_PORT)
    state=$(printf 'header = "X-API-Key: %s"\n' "$key" | curl -s -m 10 -K - "http://127.0.0.1:${code:-8080}/api/v1/capabilities" \
      | python3 -I -c 'import json,sys; print((json.load(sys.stdin).get("trademarkCatalog") or {}).get("state", ""))' 2>/dev/null || true)
    if [[ $state == READY ]]; then report PASS 'API nói catalog READY'; else report FAIL 'API không nói catalog READY'; fi
  else report WARN 'Chưa hỏi API về catalog: không có file key của smoke check'; fi
  if is_on LISTING_GUARD_WORKSPACE_ASSETS_ENABLED; then
    report PASS 'Kho ảnh bật'
    if [[ -z $(envget LISTING_GUARD_AI_SIDECAR_BASE_URL) ]]; then report WARN 'Kho ảnh bật nhưng không có sidecar: ảnh không được đọc chữ'
    elif [[ $(sidecar_health) == healthy ]]; then report PASS 'AI sidecar sẵn sàng'
    else report FAIL 'AI sidecar chưa sẵn sàng'; fi
  else report WARN 'Kho ảnh tắt (trademark-setup.sh designs on hoặc preview on; pictures text từ 8 GB RAM, pictures on từ 12 GB)'; fi
  if ! is_on LISTING_GUARD_WORKSPACE_DESIGN_CHECK_ENABLED; then report WARN 'Kiểm thiết kế tắt (trademark-setup.sh designs on)'
  elif [[ -n $(designs_missing) ]]; then report FAIL "Kiểm thiết kế bật nhưng không chạy được, .env còn thiếu: $(designs_missing)"
  elif ! is_on LISTING_GUARD_WORKSPACE_ASSETS_ENABLED; then report FAIL 'Kiểm thiết kế bật nhưng kho ảnh tắt: API không khởi động được'
  elif [[ -z $(envget LISTING_GUARD_AI_SIDECAR_BASE_URL) ]]; then report WARN "Kiểm thiết kế bật, không có AI sidecar. $BY_HAND"
  elif [[ $(sidecar_health) != healthy ]]; then report WARN "Kiểm thiết kế bật, AI sidecar chưa sẵn sàng. Tới lúc đó: $BY_HAND"
  elif text_only; then report PASS 'Kiểm thiết kế bật, máy chỉ đọc chữ trên ảnh: vật thể và logo không được kiểm, người gửi xác nhận chữ máy đọc'
  else report PASS 'Kiểm thiết kế bật, máy đọc chữ trên ảnh'; fi
  if ! is_on LISTING_GUARD_WORKSPACE_TAKEDOWNS_ENABLED; then report WARN 'Phần thiết kế đã bị gỡ tắt (trademark-setup.sh takedowns on)'
  elif is_on LISTING_GUARD_WORKSPACE_ASSETS_ENABLED; then report PASS 'Phần thiết kế đã bị gỡ bật'
  else report FAIL 'Phần thiết kế đã bị gỡ bật nhưng kho ảnh tắt: API không khởi động được'; fi
  if ! is_on LISTING_GUARD_WORKSPACE_LOGO_GALLERY_ENABLED; then report WARN 'Thư viện logo tắt (trademark-setup.sh logos on)'
  elif ! is_on LISTING_GUARD_WORKSPACE_ASSETS_ENABLED || ! is_on LISTING_GUARD_WORKSPACE_DESIGN_OBJECTS_ENABLED || [[ -z $(envget LISTING_GUARD_AI_SIDECAR_BASE_URL) ]]; then
    report FAIL 'Thư viện logo bật nhưng kho ảnh, vật thể trong ảnh hoặc AI sidecar tắt: không ảnh nào được so'
  else
    count=$(logos_loaded)
    if [[ -z $count ]]; then report FAIL 'Không đọc được thư viện logo trong database'
    elif (( count > 0 )); then report PASS "Thư viện logo bật: $count logo"
    else report WARN 'Thư viện logo bật nhưng đang trống: chưa so với logo nào (docs/logo-gallery.md)'; fi
  fi
  if ! is_on LISTING_GUARD_WORKSPACE_LISTING_PREVIEW_ENABLED; then report WARN 'Tab "Xem trước" tắt (trademark-setup.sh preview on)'
  elif [[ -n $(preview_missing) ]]; then report FAIL "Tab \"Xem trước\" bật nhưng không hiện, .env còn thiếu: $(preview_missing)"
  elif is_on LISTING_GUARD_WORKSPACE_ASSETS_ENABLED; then report PASS 'Tab "Xem trước" bật'
  else report WARN 'Tab "Xem trước" bật nhưng kho ảnh tắt: ô ảnh để trống (trademark-setup.sh preview on)'; fi
  if is_on LISTING_GUARD_WORKSPACE_ENABLED && is_on LISTING_GUARD_WORKSPACE_AUDIT_ENABLED; then check_quality; fi
  if (( failed )); then echo; echo 'KẾT QUẢ: có lỗi.'; return 1; fi
  echo; echo 'KẾT QUẢ: đạt.'
}

args=()
for a in "$@"; do if [[ $a == --yes ]]; then YES=1; else args+=("$a"); fi; done
set -- "${args[@]+"${args[@]}"}"
cmd=${1:-}; shift || true
[[ $cmd =~ ^(status|words|catalog|noise|designs|pictures|takedowns|logos|preview|check)$ ]] || { sed -n '2,28p' "$0" | sed 's/^# \{0,1\}//'; exit 2; }
[[ -r $REPO/.env ]] || die "Không đọc được .env trong repo."
cd "$REPO"
mkdir -p "$STATE"; chmod 700 "$STATE"
case $cmd in status|check) ;; *) take_lock ;; esac
"cmd_$cmd" "$@"
