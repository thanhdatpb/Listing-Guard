#!/usr/bin/env bash
# trademark-setup-test.sh — test của scripts/vps/trademark-setup.sh, không cần Docker, mạng hay database: `docker` và `curl` là bản giả
# trong thư mục tạm, và mọi dữ liệu là dữ liệu bịa.
#
#   bash scripts/vps/trademark-setup-test.sh
set -euo pipefail

ROOT=$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)
SCRIPT=$ROOT/scripts/vps/trademark-setup.sh
TMP=$(mktemp -d "${TMPDIR:-/tmp}/trademark-setup-test.XXXXXX")
SERVER=''
trap '[[ -z $SERVER ]] || kill "$SERVER" 2>/dev/null || true; rm -rf -- "${TMP:?}"' EXIT
mkdir -p "$TMP/bin"
export REAL_CURL; REAL_CURL=$(command -v curl)
# Windows: "python3" có thể chỉ là lối tắt tới cửa hàng, và Python ở đó in CRLF
PYTHON=python3
if ! python3 -c '' 2>/dev/null; then
  PYTHON=$(command -v python)
  printf '#!/usr/bin/env bash\nset -o pipefail\n"%s" -X utf8 "$@" | tr -d "\\r"\n' "$PYTHON" > "$TMP/bin/python3"
  chmod +x "$TMP/bin/python3"
fi

# ---- bản giả ----
cat > "$TMP/bin/docker" <<'EOF'
#!/usr/bin/env bash
# docker giả: ghi lại lời gọi, giữ trạng thái bằng file trong $FAKE
printf '%s\n' "$*" >> "$FAKE/calls"
case $1 in
  inspect) cat "$FAKE/sidecar"; exit 0 ;;
  stop) touch "$FAKE/stopped-$2"; exit 0 ;;
esac
shift
while [[ $1 == --profile ]]; do shift 2; done
command=$1; shift
case $command in
  exec)
    if [[ ${2:-} == api ]]; then [[ ! -f $FAKE/old-api ]]; exit; fi
    sql=$(cat)
    [[ ! -f $FAKE/db-down ]] || exit 1
    case $sql in
      *check_millis*) cat "$FAKE/quality" ;;
      *trademark_catalog_word_count*) cat "$FAKE/uncounted" ;;
      *common_english_words*) cat "$FAKE/words" ;;
      *logo_gallery*) cat "$FAKE/logos" ;;
      *"SELECT source_date FROM"*|*"SELECT v.source_date FROM"*) cat "$FAKE/served-date" 2>/dev/null || true ;;
      *"ORDER BY id DESC LIMIT 10"*) while read -r v; do echo "$v|3|2026-10-01|2026-12-22"; done < "$FAKE/catalogs" ;;
      *"SELECT version FROM"*) want=$(sed -E "s/.*version = '([^']*)'.*/\1/" <<< "$sql"); grep -xF "$want" "$FAKE/catalogs" || true ;;
      *"' nhãn, ngày nguồn '"*) echo '3 nhãn, ngày nguồn 2026-10-01' ;;
      *records_loaded*) echo '3|2026-10-01' ;;
    esac ;;
  config) exit 0 ;;
  up)
    if [[ $* == *ai-sidecar* ]]; then [[ ! -f $FAKE/sidecar-bad ]] || exit 1; echo healthy > "$FAKE/sidecar"
      echo "${AI_SIDECAR_ENGINES:-} ${AI_SIDECAR_MEM_LIMIT:-}" > "$FAKE/sidecar-env"; exit 0; fi
    cp "$LG_REPO/.env" "$FAKE/running-env"
    if [[ -s $FAKE/bad-setting ]] && grep -qxF "$(cat "$FAKE/bad-setting")" "$FAKE/running-env"; then echo 503 > "$FAKE/health"
    # như API thật: không khởi động khi kiểm thiết kế, tìm vật thể hoặc phần thiết kế đã bị gỡ bật mà kho ảnh tắt
    elif grep -qxE 'LISTING_GUARD_WORKSPACE_(TAKEDOWNS|DESIGN_CHECK|DESIGN_OBJECTS)_ENABLED=true' "$FAKE/running-env" && ! grep -qx 'LISTING_GUARD_WORKSPACE_ASSETS_ENABLED=true' "$FAKE/running-env"; then
      echo 503 > "$FAKE/health"
    else echo 200 > "$FAKE/health"; fi ;;
  build) [[ ! -f $FAKE/sidecar-bad ]] ;;
  stop) echo none > "$FAKE/sidecar" ;;
  ps) [[ $(cat "$FAKE/sidecar") == none ]] || echo sidecar-id ;;
  run)
    name=''; manifest=''; words=''
    while (( $# )); do
      case $1 in
        --name) name=$2; shift 2 ;;
        -v) case $2 in *:/catalogs/manifest.yaml:ro) manifest=${2%%:/catalogs*} ;; *:/words:ro) words=${2%%:/words*} ;; esac; shift 2 ;;
        --rm|-T|--build) shift ;;
        --user) shift 2 ;;
        -e) echo "$2" >> "$FAKE/run-env"; shift 2 ;;
        *) break ;;
      esac
    done
    if [[ $1 == admin && $3 == word-counts ]]; then
      [[ ! -f $FAKE/count-bad ]] || { echo 'count failed: secret-in-log'; exit 1; }
      echo "Counted: old-9z (5 words in at least 10 marks)"; echo 0 > "$FAKE/uncounted"
      echo "A running API reads the counts when it loads a catalog: restart it to use them for the served version."
    elif [[ $1 == admin ]]; then
      [[ -s $words/${4##*/} ]] || exit 1
      wc -l < "$words/${4##*/}" | tr -d ' ' > "$FAKE/words"
      echo "Stored the common word list x"
    elif [[ $1 == hf-convert ]]; then
      input=''; output=''
      for a in "$@"; do case $a in --input=*) input=${a#*=} ;; --output=*) output=${a#*=} ;; esac; done
      raw=$LG_REPO/catalogs/raw
      [[ -f $raw/$input/data/case_file/data_1.parquet ]] || exit 1
      printf '{"mark":"zonqora"}\n' > "$raw/$output"
      sha=$(sha256sum "$raw/$output" | cut -d' ' -f1)
      printf '{"completeness":"COMPLETE","outputSha256":"%s","source":{"source_name":"Fake","url":"https://example.invalid","license":"synthetic","source_date":"2026-11-30"}}' "$sha" > "$raw/$output.report.json"
      echo "sha256: $sha"
    elif [[ $1 == api ]]; then
      [[ ! -f $FAKE/preview-bad ]] || { echo 'preview failed: secret-in-log'; exit 1; }
      printf '%s\n' 'starting: secret-in-log' '=== catalog-preview ===' "Xem trước catalog ${2#--catalog=}: kiểm thử 2 trên 2 listing đang bán, không ghi gì." 'Đổi mức: 1' '=== catalog-preview: end ==='
    else
      label=${2#--catalog=}
      grep -q "version: $label\$" "$manifest" || { echo "no such catalog"; exit 1; }
      [[ ! -f $FAKE/import-bad ]] || { echo 'import failed: secret-in-log'; exit 1; }
      if grep -qxF "$label-0a1b" "$FAKE/catalogs"; then echo "Trademark catalog version $label-0a1b (ALREADY_IMPORTED). To serve it"
      else sed -i "1i $label-0a1b" "$FAKE/catalogs"; [[ -s $FAKE/catalogs ]] || echo "$label-0a1b" > "$FAKE/catalogs"; echo "Trademark catalog version $label-0a1b (IMPORTED). To serve it"; fi
    fi
    # job không tự thoát: chờ tới khi script dừng đúng container của nó
    while [[ -f $FAKE/hang && ! -f $FAKE/stopped-$name ]]; do sleep 0.2; done ;;
esac
EOF
cat > "$TMP/bin/curl" <<'EOF'
#!/usr/bin/env bash
printf 'curl %s\n' "$*" >> "$FAKE/calls"
out=''; for ((i = 1; i <= $#; i++)); do [[ ${!i} == -o ]] && { j=$((i + 1)); out=${!j}; }; done
case "$*" in
  *"${LG_DATASET_URL:-no-dataset}"/*) exec "$REAL_CURL" "$@" ;;
  */health*) cat "$FAKE/health" ;;
  *capabilities*) cat > /dev/null; echo '{"trademarkCatalog":{"state":"READY"}}' ;;
  *SCOWL*) cp "$FAKE/scowl.tar.gz" "$out" ;;
esac
EOF
chmod +x "$TMP/bin/docker" "$TMP/bin/curl"
export PATH=$TMP/bin:$PATH LG_POLL=1 LG_HEALTH_TIMEOUT=1 LG_SIDECAR_TIMEOUT=2

# ---- dữ liệu bịa ----
python3 -I - "$TMP/scowl.tar.gz" <<'PY'
import io, sys, tarfile
with tarfile.open(sys.argv[1], "w:gz") as out:
    for name, text in {"final/english-words.10": "garden\nmeadow\ncat\n", "final/english-words.20": "window\n", "final/american-words.10": "color\n",
                       "final/american-words.20": "", "Copyright": "notice\n"}.items():
        data = text.encode()
        info = tarfile.TarInfo("scowl-2020.12.07/" + name); info.size = len(data)
        out.addfile(info, io.BytesIO(data))
PY
sed "s/^ARCHIVE_SHA256 = .*/ARCHIVE_SHA256 = \"$(sha256sum "$TMP/scowl.tar.gz" | cut -d' ' -f1)\"/" "$ROOT/scripts/build-common-words.py" > "$TMP/build-common-words.py"
printf '{"mark":"zonqora"}\n{"mark":"velmira"}\n{"mark":"quorin"}\n' > "$TMP/marks-2026-10.jsonl"

round=0
reset() {   # một máy mới: repo, thư mục nhà và trạng thái giả của riêng nó
  round=$((round + 1)); REPO=$TMP/$round/repo
  export LG_REPO=$REPO HOME=$TMP/$round/home FAKE=$TMP/$round/fake LG_MEMINFO=$TMP/$round/fake/meminfo
  mkdir -p "$REPO/scripts" "$HOME" "$FAKE"
  cp "$TMP/build-common-words.py" "$REPO/scripts/"; cp "$TMP/scowl.tar.gz" "$FAKE/"
  cat > "$REPO/.env" <<'EOF'
# ghi chú của người vận hành
POSTGRES_DB=secret-database
POSTGRES_PASSWORD=secret-password=with=equals
API_PORT=18080
TRADEMARK_CATALOG_VERSION=old-9z
LISTING_GUARD_CONSOLE_ENABLED=true
LISTING_GUARD_WORKSPACE_ENABLED=true
LISTING_GUARD_WORKSPACE_AUDIT_ENABLED="true"
LISTING_GUARD_WORKSPACE_PROJECTS_ENABLED=true
LISTING_GUARD_APP_NAV_ENABLED=true
LISTING_GUARD_CONSOLE_MODE=workspace
LISTING_GUARD_TSDR_API_KEY=secret-key
EOF
  echo 0 > "$FAKE/words"; echo 0 > "$FAKE/uncounted"; echo 0 > "$FAKE/logos"; : > "$FAKE/quality"; echo old-9z > "$FAKE/catalogs"; echo 200 > "$FAKE/health"; echo none > "$FAKE/sidecar"
  printf 'MemTotal:       16000000 kB\nMemAvailable:   12000000 kB\n' > "$FAKE/meminfo"; : > "$FAKE/calls"
}
ALL=$TMP/all-output; : > "$ALL"
run() { local rc=0; bash "$SCRIPT" "$@" > "$TMP/out" 2>&1 < /dev/null || rc=$?; cat "$TMP/out" >> "$ALL"; echo $rc > "$TMP/rc"; }
fail() { echo "FAIL: $1"; echo "--- output"; cat "$TMP/out"; exit 1; }
ok()   { [[ $(cat "$TMP/rc") == 0 ]] || fail "$1 (mã $(cat "$TMP/rc"))"; }
no()   { [[ $(cat "$TMP/rc") != 0 ]] || fail "$1: phải trả lỗi"; }
says() { grep -qF -- "$1" "$TMP/out" || fail "thiếu câu: $1"; }
same_env() { cmp -s "$REPO/.env" "$TMP/env-before" || fail "$1: .env đã bị sửa"; }
keep_env() { cp "$REPO/.env" "$TMP/env-before"; }
env_has() { grep -qxF -- "$1" "$REPO/.env" || fail ".env thiếu một dòng mong đợi (${1%%=*})"; }
says_not() { ! grep -qF -- "$1" "$TMP/out" || fail "thừa câu: $1"; }
one_line() { [[ $(diff "$TMP/env-before" "$REPO/.env" | grep -c '^>') == 1 ]] || fail "$1 sửa nhiều hơn một dòng"; }
runs_env() { cmp -s "$REPO/.env" "$FAKE/running-env" || fail "$1: API không chạy với .env này"; }

# ---- status và lời gọi sai ----
reset; keep_env
run status; ok status; says 'Giảm nhiễu             : tắt'; says 'old-9z'; same_env status
run bogus; no bogus
run; no 'không có lệnh'

# ---- words ----
run noise on --yes; no 'noise on khi chưa có từ'; says 'words trước'; same_env 'noise on khi chưa có từ'
run words; no 'không có ai để hỏi'; says '--yes'; [[ $(cat "$FAKE/words") == 0 ]] || fail 'đã nạp khi chưa được đồng ý'
touch "$FAKE/hang"
run words --yes; ok words; says 'Đã nạp 4 từ'; grep -q '^stop lg-trademark-setup-' "$FAKE/calls" || fail 'job treo không được dừng'
rm "$FAKE/hang"; : > "$FAKE/calls"
run words --yes; ok 'words lần hai'; says 'đã có trong database'; ! grep -q ' run ' "$FAKE/calls" || fail 'words lần hai vẫn chạy job'
same_env words
# ---- đếm từ của catalog có từ trước (ADR-134) ----
echo 1 > "$FAKE/uncounted"; : > "$FAKE/calls"
run status; says 'còn 1 bản chưa đếm'
run words; no 'đếm từ khi không có ai để hỏi'; ! grep -q ' run ' "$FAKE/calls" || fail 'đã đếm khi chưa được đồng ý'
touch "$FAKE/count-bad"; run words --yes; no 'job đếm hỏng'; says 'Không đếm được từ'; says_not 'secret-in-log'; rm "$FAKE/count-bad"
run words --yes; ok 'đếm từ'; says 'Đã đếm từ của 1 bản catalog'; grep -q ' restart api' "$FAKE/calls" || fail 'API không được khởi động lại sau khi đếm'
: > "$FAKE/calls"; run words --yes; ok 'đếm từ lần hai'; ! grep -qE ' run | restart ' "$FAKE/calls" || fail 'đếm lại catalog đã đếm'
same_env 'đếm từ'
reset; keep_env; echo changed >> "$FAKE/scowl.tar.gz"
run words --yes; no 'SHA sai'; says 'SHA-256'; [[ $(cat "$FAKE/words") == 0 && ! -e $HOME/lg-words/scowl-2020.12.07.tar.gz ]] || fail 'file sai SHA vẫn được dùng'

# ---- noise ----
echo 4 > "$FAKE/words"
run noise on; no 'noise on không --yes'; same_env 'noise on không --yes'
run noise on --yes; ok 'noise on'; env_has LISTING_GUARD_TRADEMARK_NOISE_REDUCTION_ENABLED=true
[[ $(diff "$TMP/env-before" "$REPO/.env" | grep -c '^[<>]') == 1 ]] || fail 'noise on sửa nhiều hơn một dòng'
cmp -s "$TMP/env-before" "$(ls "$HOME"/.lg-trademark/env-* | head -1)" || fail 'không có bản chép .env'
cmp -s "$REPO/.env" "$FAKE/running-env" || fail 'API không chạy với .env mới'
keep_env; run noise on --yes; ok 'noise on lần hai'; says 'không sửa gì'; same_env 'noise on lần hai'
echo LISTING_GUARD_TRADEMARK_NOISE_REDUCTION_ENABLED=false > "$FAKE/bad-setting"
run noise off --yes; no 'API không lên'; says 'đã đặt lại .env cũ'; same_env 'API không lên'
cmp -s "$REPO/.env" "$FAKE/running-env" || fail 'API không chạy lại với .env cũ'
rm "$FAKE/bad-setting"; run noise off --yes; ok 'noise off'; env_has LISTING_GUARD_TRADEMARK_NOISE_REDUCTION_ENABLED=false
run noise maybe --yes; no 'noise maybe'

# ---- catalog ----
reset; keep_env
run catalog "$TMP/marks-2026-10.jsonl" --yes; no 'thiếu ngày nguồn'; says '--source-date'; [[ ! -e $HOME/lg-catalogs ]] || fail 'đã ghi manifest'
facts=(--source-date=2026-10-01 --source='Nguồn "bịa"' --url=https://example.invalid/x --license='synthetic: test')
run catalog "$TMP/marks-2026-10.jsonl" "${facts[@]}" --yes; ok catalog
says 'marks-2026-10-0a1b'; says 'Số nhãn: 3; ngày nguồn: 2026-10-01'; same_env 'catalog không --pin'
manifest=$HOME/lg-catalogs/manifest.yaml
grep -qF 'source_name: "Nguồn \"bịa\""' "$manifest" && grep -qF "sha256: $(sha256sum "$TMP/marks-2026-10.jsonl" | cut -d' ' -f1)" "$manifest" || fail 'mục manifest sai'
cmp -s "$TMP/marks-2026-10.jsonl" "$REPO/catalogs/raw/marks-2026-10.jsonl" || fail 'file không nằm trong catalogs/raw'
cp "$manifest" "$TMP/manifest-before"
run catalog "$TMP/marks-2026-10.jsonl" --pin --yes; ok 'catalog --pin'; says 'đã có sẵn'; env_has TRADEMARK_CATALOG_VERSION=marks-2026-10-0a1b
cmp -s "$manifest" "$TMP/manifest-before" || fail 'manifest có mục trùng'
keep_env; run catalog "$TMP/marks-2026-10.jsonl" --pin --yes; ok 'nhập lại tháng đang dùng'; says 'đang được dùng'; says 'không sửa gì'; same_env 'nhập lại tháng đang dùng'
cmp -s "$manifest" "$TMP/manifest-before" || fail 'nhập lại tháng đang dùng đã sửa manifest'
grep -qxF old-9z "$FAKE/catalogs" || fail 'bản cũ không còn'
run catalog --back --yes; ok 'catalog --back'; env_has TRADEMARK_CATALOG_VERSION=old-9z
run catalog --back --yes; ok 'catalog --back lần hai'; env_has TRADEMARK_CATALOG_VERSION=marks-2026-10-0a1b
printf '{"mark":"other"}\n' > "$TMP/other.jsonl"
run catalog "$TMP/other.jsonl" --label=marks-2026-10 "${facts[@]}" --yes; no 'nhãn đã dùng cho file khác'; says 'nhãn marks-2026-10'
cp "$manifest" "$TMP/manifest-before"; touch "$FAKE/import-bad"
run catalog "$TMP/other.jsonl" "${facts[@]}" --yes; no 'import lỗi'; cmp -s "$manifest" "$TMP/manifest-before" || fail 'import lỗi để lại mục manifest'
rm "$FAKE/import-bad"
sha=$(sha256sum "$TMP/other.jsonl" | cut -d' ' -f1)
printf '{"completeness":"COMPLETE","outputSha256":"%s","source":{"source_name":"Fake","url":"https://example.invalid","license":"synthetic","source_date":"2026-11-02"}}' "$sha" > "$TMP/other.jsonl.report.json"
run catalog "$TMP/other.jsonl" --yes; ok 'catalog có báo cáo'; grep -qF 'source_date: 2026-11-02' "$manifest" || fail 'không lấy ngày từ báo cáo'
sed -i "s/$sha/0000/" "$TMP/other.jsonl.report.json"
run catalog "$TMP/other.jsonl" --label=third --yes; no 'báo cáo của file khác'
# hf-convert nói INCOMPLETE: không nhập, không pin, không động tới manifest và .env
printf '{"completeness":"INCOMPLETE","outputSha256":"%s","source":{"source_name":"Fake","url":"https://example.invalid","license":"synthetic","source_date":"2026-11-02"}}' "$sha" > "$TMP/other.jsonl.report.json"
cp "$manifest" "$TMP/manifest-before"; keep_env; : > "$FAKE/calls"
run catalog "$TMP/other.jsonl" --label=third --pin --yes; no 'bản chuyển đổi chưa đầy đủ'; says 'CHƯA ĐẦY ĐỦ'; says 'Chưa đổi gì'; same_env 'bản chuyển đổi chưa đầy đủ'
cmp -s "$manifest" "$TMP/manifest-before" || fail 'bản chuyển đổi chưa đầy đủ đã sửa manifest'
! grep -q trademark-import "$FAKE/calls" || fail 'bản chuyển đổi chưa đầy đủ đã được nhập'
run catalog "$TMP/none.jsonl" --yes; no 'không có file'

# ---- pictures text (ADR-133): chỉ đọc chữ, từ 8 GB ----
sidecar_runs() { [[ $(cat "$FAKE/sidecar-env") == "$1" ]] || fail "$2: sidecar chạy với '$(cat "$FAKE/sidecar-env")'"; }
reset; keep_env
echo 'MemTotal:        7000000 kB' > "$FAKE/meminfo"
run pictures text --yes; no '7 GB RAM'; says '8 GB'; same_env '7 GB RAM'; ! grep -q ai-sidecar "$FAKE/calls" || fail 'đã động tới sidecar'
echo 'MemTotal:        8000000 kB' > "$FAKE/meminfo"
echo LISTING_GUARD_WORKSPACE_DESIGN_CHECK_CONFIRM_READ_TEXT=true > "$FAKE/bad-setting"
run pictures text --yes; no 'API không lên khi chỉ đọc chữ'; same_env 'API không lên khi chỉ đọc chữ'; [[ $(cat "$FAKE/sidecar") == none ]] || fail 'sidecar vẫn chạy'
rm "$FAKE/bad-setting"
run pictures text --yes; ok 'pictures text'; sidecar_runs 'ocr 1536m' 'pictures text'; says 'KHÔNG được kiểm'; says 'POSTGRES_MEM_LIMIT=3g'
for line in LISTING_GUARD_WORKSPACE_ASSETS_ENABLED=true LISTING_GUARD_AI_SIDECAR_BASE_URL=http://ai-sidecar:8000 LISTING_GUARD_WORKSPACE_IMAGE_TEXT_COLUMNS=true \
  LISTING_GUARD_WORKSPACE_DESIGN_CHECK_ENABLED=true LISTING_GUARD_WORKSPACE_DESIGN_OBJECTS_ENABLED=false LISTING_GUARD_WORKSPACE_DESIGN_CHECK_CONFIRM_READ_TEXT=true \
  AI_SIDECAR_ENGINES=ocr AI_SIDECAR_MEM_LIMIT=1536m; do env_has "$line"; done
keep_env; run pictures text --yes; ok 'pictures text lần hai'; same_env 'pictures text lần hai'
run status; ok status; says 'bật, sẵn sàng, chỉ đọc chữ'
echo 4 > "$FAKE/words"; run check; says 'máy chỉ đọc chữ trên ảnh'
run logos on --yes; no 'logos on khi chỉ đọc chữ'; says 'vật thể trong ảnh'
echo 'MemTotal:       16000000 kB' > "$FAKE/meminfo"
echo LISTING_GUARD_WORKSPACE_DESIGN_OBJECTS_ENABLED=true > "$FAKE/bad-setting"
keep_env; run pictures on --yes; no 'API không lên khi bật đầy đủ'; same_env 'API không lên khi bật đầy đủ'; [[ $(cat "$FAKE/sidecar") == healthy ]] || fail 'sidecar chỉ đọc chữ đã dừng'
sidecar_runs ' ' 'về sidecar theo .env'
rm "$FAKE/bad-setting"
run pictures on --yes; ok 'pictures on sau pictures text'; sidecar_runs 'all 3g' 'pictures on sau pictures text'
for line in LISTING_GUARD_WORKSPACE_DESIGN_OBJECTS_ENABLED=true LISTING_GUARD_WORKSPACE_DESIGN_CHECK_CONFIRM_READ_TEXT=false AI_SIDECAR_ENGINES=all AI_SIDECAR_MEM_LIMIT=3g; do env_has "$line"; done
run pictures text --yes; ok 'pictures text sau pictures on'; run pictures off --yes; ok 'pictures off sau pictures text'
env_has LISTING_GUARD_WORKSPACE_DESIGN_CHECK_CONFIRM_READ_TEXT=false; env_has LISTING_GUARD_AI_SIDECAR_BASE_URL=; [[ $(cat "$FAKE/sidecar") == none ]] || fail 'sidecar chưa dừng'
env_has AI_SIDECAR_ENGINES=all; env_has AI_SIDECAR_MEM_LIMIT=3g
# trần 2g mà bản trước ADR-136 đã đặt vẫn là trần "chỉ đọc chữ": pictures on đổi lại 3g
sed -i 's/^AI_SIDECAR_ENGINES=all$/AI_SIDECAR_ENGINES=ocr/; s/^AI_SIDECAR_MEM_LIMIT=3g$/AI_SIDECAR_MEM_LIMIT=2g/' "$REPO/.env"
run pictures on --yes; ok 'pictures on sau trần cũ'; sidecar_runs 'all 3g' 'trần cũ 2g'; env_has AI_SIDECAR_MEM_LIMIT=3g

# ---- pictures ----
reset; keep_env
echo 'MemTotal:        8000000 kB' > "$FAKE/meminfo"
run pictures on --yes; no '8 GB RAM'; says '12 GB'; says 'designs on'; same_env '8 GB RAM'; ! grep -q ai-sidecar "$FAKE/calls" || fail 'đã động tới sidecar'
echo 'MemTotal:       12200000 kB' > "$FAKE/meminfo"
sed -i 's/^LISTING_GUARD_WORKSPACE_PROJECTS_ENABLED=true/LISTING_GUARD_WORKSPACE_PROJECTS_ENABLED=false/' "$REPO/.env"; keep_env
run pictures on --yes; no 'project tắt'; says LISTING_GUARD_WORKSPACE_PROJECTS_ENABLED; same_env 'project tắt'
sed -i 's/^LISTING_GUARD_WORKSPACE_PROJECTS_ENABLED=false/LISTING_GUARD_WORKSPACE_PROJECTS_ENABLED=true/' "$REPO/.env"; keep_env
touch "$FAKE/sidecar-bad"; run pictures on --yes; no 'sidecar không dựng được'; same_env 'sidecar không dựng được'; rm "$FAKE/sidecar-bad"
echo LISTING_GUARD_WORKSPACE_DESIGN_OBJECTS_ENABLED=true > "$FAKE/bad-setting"
run pictures on --yes; no 'API không lên với ảnh'; same_env 'API không lên với ảnh'; [[ $(cat "$FAKE/sidecar") == none ]] || fail 'sidecar vẫn chạy'
rm "$FAKE/bad-setting"
run pictures on --yes; ok 'pictures on'
for line in LISTING_GUARD_WORKSPACE_ASSETS_ENABLED=true LISTING_GUARD_WORKSPACE_ASSETS_DIRECTORY=/data/assets LISTING_GUARD_AI_SIDECAR_BASE_URL=http://ai-sidecar:8000 \
  LISTING_GUARD_WORKSPACE_IMAGE_TEXT_COLUMNS=true LISTING_GUARD_WORKSPACE_DESIGN_CHECK_ENABLED=true LISTING_GUARD_WORKSPACE_DESIGN_OBJECTS_ENABLED=true; do env_has "$line"; done
keep_env; run pictures on --yes; ok 'pictures on lần hai'; same_env 'pictures on lần hai'
run status; ok status; says 'bật, sẵn sàng'

# ---- check ----
echo 4 > "$FAKE/words"; run check; ok check; says 'KẾT QUẢ: đạt'; says 'chưa có listing nào được kiểm'
# hai khách bịa: một nửa trở xuống thì đạt, hơn một nửa "Cần sửa ngay" thì cảnh báo; số và cách làm tròn như trang
printf 'alpha|2|1|1|0|45|210|0|0|1|0|2|1\nbeta|5|1|1|2|||3|1|5|0|1|0\ngamma|6|0|4|0|||0|0|3|0|3|0\n' > "$FAKE/quality"
run check; ok 'check có số liệu'
says 'PASS  Chất lượng kiểm (alpha): Cần sửa ngay 50% (2), Nên xem 25% (1), Ổn 25% (1); kiểm nhãn hiệu: Cần sửa ngay 25% (1), Nên xem 0% (0); trường thiếu và quy tắc sàn: Cần sửa ngay 50% (2), Nên xem 25% (1); kiểm một listing: trung vị 45 ms, 95% 210 ms'
says 'WARN  Chất lượng kiểm (beta): Cần sửa ngay 71% (5), Nên xem 14% (1), Ổn 14% (1), chưa kiểm đủ 2; kiểm nhãn hiệu: Cần sửa ngay 71% (5)'
says 'Báo nhầm 1/3. Hơn một nửa listing đang "Cần sửa ngay" vì kiểm nhãn hiệu: xem trang'
says 'Hơn một nửa listing đang "Cần sửa ngay" khi cộng cả hai phần: xem trang'
: > "$FAKE/quality"
echo secret-smoke-key > "$HOME/.lg-smoke-key"; run check; ok 'check có key'; says 'catalog READY'
echo none > "$FAKE/sidecar"; run check; no 'sidecar chết'; says 'AI sidecar chưa sẵn sàng'
echo healthy > "$FAKE/sidecar"; echo other > "$FAKE/catalogs"; run check; no 'catalog không có trong database'
touch "$FAKE/db-down"; run check; no 'database không đọc được'; rm "$FAKE/db-down"
ASSETS=LISTING_GUARD_WORKSPACE_ASSETS_ENABLED OBJECTS=LISTING_GUARD_WORKSPACE_DESIGN_OBJECTS_ENABLED SIDECAR=LISTING_GUARD_AI_SIDECAR_BASE_URL
DESIGNS=LISTING_GUARD_WORKSPACE_DESIGN_CHECK_ENABLED COLUMNS_TEXT=LISTING_GUARD_WORKSPACE_IMAGE_TEXT_COLUMNS
echo old-9z > "$FAKE/catalogs"; run check; ok 'check khi máy đọc ảnh'; says 'PASS  Kiểm thiết kế bật, máy đọc chữ trên ảnh'
run pictures off --yes; ok 'pictures off'; [[ $(cat "$FAKE/sidecar") == none ]] || fail 'sidecar chưa dừng'; runs_env 'pictures off'
for line in "$COLUMNS_TEXT=false" "$OBJECTS=false" "$SIDECAR=" "$ASSETS=true" "$DESIGNS=true"; do env_has "$line"; done
says 'Kiểm thiết kế vẫn chạy'; says 'Đây là tất cả chữ trên ảnh'; says_not "$DESIGNS"; says_not "$ASSETS"
run check; ok 'check sau pictures off'; says 'WARN  Kiểm thiết kế bật, không có AI sidecar'; says 'Đây là tất cả chữ trên ảnh'

# ---- takedowns và logos ----
TAKEDOWNS=LISTING_GUARD_WORKSPACE_TAKEDOWNS_ENABLED LOGOS=LISTING_GUARD_WORKSPACE_LOGO_GALLERY_ENABLED
reset; keep_env
run takedowns on --yes; no 'takedowns on khi kho ảnh tắt'; says 'cần kho ảnh'; says 'designs on'; says 'preview on'; says 'Chưa đổi gì'; same_env 'takedowns on khi kho ảnh tắt'
run logos on --yes; no 'logos on khi mọi phần tắt'; says 'kho ảnh, vật thể trong ảnh, AI sidecar'; same_env 'logos on khi mọi phần tắt'
[[ ! -e $FAKE/running-env ]] || fail 'API đã được tạo lại khi bị từ chối'
run status; ok status; says 'Thiết kế đã bị gỡ      : tắt'; says 'Thư viện logo          : tắt, 0 logo trong database'
run check; ok 'check khi hai phần tắt'; says 'takedowns on'; says 'logos on'
run takedowns; no 'takedowns không nói on hay off'; run takedowns maybe --yes; no 'takedowns maybe'; run logos maybe --yes; no 'logos maybe'; same_env 'lời gọi sai'

# một phần tắt là đủ để từ chối
run pictures on --yes; ok 'pictures on'; cp "$REPO/.env" "$TMP/env-pictures"
for off in "$ASSETS=false" "$OBJECTS=false" "$SIDECAR="; do
  sed -i "s|^${off%%=*}=.*|$off|" "$REPO/.env"; keep_env
  run logos on --yes; no "logos on khi ${off%%=*} tắt"; says 'pictures on trước'; same_env "logos on khi ${off%%=*} tắt"
  cp "$TMP/env-pictures" "$REPO/.env"
done
keep_env; echo none > "$FAKE/sidecar"
run logos on --yes; no 'logos on khi sidecar không chạy'; says 'AI sidecar chưa sẵn sàng'; same_env 'logos on khi sidecar không chạy'
run takedowns on --yes; ok 'takedowns on không cần sidecar'; env_has "$TAKEDOWNS=true"; one_line 'takedowns on'; runs_env 'takedowns on'
cmp -s "$TMP/env-before" "$(ls -t "$HOME"/.lg-trademark/env-* | head -1)" || fail 'takedowns on: không có bản chép .env'
echo healthy > "$FAKE/sidecar"; keep_env
run takedowns on --yes; ok 'takedowns on lần hai'; says 'không sửa gì'; same_env 'takedowns on lần hai'
run logos on; no 'logos on không --yes'; same_env 'logos on không --yes'
touch "$FAKE/db-down"; run logos on --yes; no 'logos on khi không đọc được database'; says 'Không đọc được thư viện logo'; same_env 'logos on khi không đọc được database'; rm "$FAKE/db-down"

# thư viện trống thì báo nhưng vẫn bật; có logo thì không báo
run logos on --yes; ok 'logos on khi thư viện trống'; says 'CẢNH BÁO: thư viện logo đang trống'; env_has "$LOGOS=true"; one_line 'logos on'; runs_env 'logos on'
run check; ok 'check khi thư viện trống'; says 'WARN  Thư viện logo bật nhưng đang trống'; says 'PASS  Phần thiết kế đã bị gỡ bật'
echo 12 > "$FAKE/logos"
run check; ok 'check khi có logo'; says 'PASS  Thư viện logo bật: 12 logo'
run status; ok status; says 'Thiết kế đã bị gỡ      : bật'; says 'Thư viện logo          : bật, 12 logo trong database'
run logos off --yes; ok 'logos off'; env_has "$LOGOS=false"; run logos on --yes; ok 'logos on khi có logo'; says_not 'đang trống'; says '12 logo'

# /health không đạt thì .env cũ trở lại
for one in takedowns logos; do
  key=$TAKEDOWNS; [[ $one == takedowns ]] || key=$LOGOS
  run $one off --yes; ok "$one off"; env_has "$key=false"; keep_env; echo "$key=true" > "$FAKE/bad-setting"
  run $one on --yes; no "$one on khi API không lên"; says 'đã đặt lại .env cũ'; same_env "$one on khi API không lên"; runs_env "$one on khi API không lên"
  rm "$FAKE/bad-setting"; run $one on --yes; ok "$one on"; env_has "$key=true"
done

# pictures off chỉ tắt những gì cần sidecar: thiết kế đã bị gỡ, kiểm thiết kế và kho ảnh ở lại
run pictures off --yes; ok 'pictures off khi hai phần đang bật'; says "$LOGOS"; says_not "$TAKEDOWNS"
env_has "$TAKEDOWNS=true"; env_has "$LOGOS=false"; env_has "$ASSETS=true"; env_has "$DESIGNS=true"; runs_env 'pictures off'; [[ $(cat "$FAKE/health") == 200 ]] || fail 'API không lên sau pictures off'
keep_env; run pictures off --yes; ok 'pictures off lần hai'; says 'không sửa gì'; same_env 'pictures off lần hai'
run pictures on --yes; ok 'pictures on lại'; env_has "$TAKEDOWNS=true"; env_has "$LOGOS=false"

# .env sửa tay: check nói phần nào không chạy được
sed -i -e "s|^$ASSETS=.*|$ASSETS=false|" -e "s|^$LOGOS=.*|$LOGOS=true|" "$REPO/.env"
run check; no 'check khi kho ảnh tắt'; says 'FAIL  Phần thiết kế đã bị gỡ bật nhưng kho ảnh tắt'; says 'FAIL  Thư viện logo bật nhưng'; says 'FAIL  Kiểm thiết kế bật nhưng kho ảnh tắt'
run designs on --yes; ok 'designs on sửa .env sai'; one_env="$ASSETS=true"; env_has "$one_env"; run check; ok 'check sau designs on'

# ---- designs ----
PREVIEW=LISTING_GUARD_WORKSPACE_LISTING_PREVIEW_ENABLED
reset; echo 'MemTotal:        4000000 kB' > "$FAKE/meminfo"; echo 4 > "$FAKE/words"; keep_env; cp "$REPO/.env" "$TMP/env-ready"
run check; ok 'check khi kiểm thiết kế tắt'; says 'WARN  Kiểm thiết kế tắt (trademark-setup.sh designs on)'
# một phần tắt là đủ để từ chối, và script nói tên dòng thiếu
for off in LISTING_GUARD_CONSOLE_ENABLED=false LISTING_GUARD_WORKSPACE_ENABLED=false LISTING_GUARD_WORKSPACE_AUDIT_ENABLED=false LISTING_GUARD_WORKSPACE_PROJECTS_ENABLED=false \
  LISTING_GUARD_APP_NAV_ENABLED=false LISTING_GUARD_CONSOLE_MODE=secret-mode; do
  sed -i "s|^${off%%=*}=.*|$off|" "$REPO/.env"; keep_env
  run designs on --yes; no "designs on khi $off"; says "${off%%=*}"; says 'Chưa đổi gì'; same_env "designs on khi $off"; cp "$TMP/env-ready" "$REPO/.env"
done
[[ ! -e $FAKE/running-env ]] || fail 'API đã được tạo lại khi bị từ chối'
keep_env; : > "$FAKE/calls"
run designs; no 'designs không nói on hay off'; run designs maybe --yes; no 'designs maybe'; run designs on; no 'designs on không --yes'; same_env 'designs on không --yes'
echo "$DESIGNS=true" > "$FAKE/bad-setting"
run designs on --yes; no 'designs on khi API không lên'; says 'đã đặt lại .env cũ'; same_env 'designs on khi API không lên'; runs_env 'designs on khi API không lên'; rm "$FAKE/bad-setting"
# máy 4 GB, không sidecar: bật được, và chỉ thêm ba dòng
run designs on --yes; ok 'designs on trên máy 4 GB'; env_has "$DESIGNS=true"; env_has "$ASSETS=true"; env_has LISTING_GUARD_WORKSPACE_ASSETS_DIRECTORY=/data/assets; runs_env 'designs on'
[[ $(diff "$TMP/env-before" "$REPO/.env" | grep -c '^[<>]') == 3 ]] || fail 'designs on sửa nhiều hơn ba dòng'
says 'Đây là tất cả chữ trên ảnh'; ! grep -q ai-sidecar "$FAKE/calls" || fail 'designs on đã động tới sidecar'
keep_env; run designs on --yes; ok 'designs on lần hai'; says 'không sửa gì'; same_env 'designs on lần hai'
run status; ok status; says 'Kiểm thiết kế          : bật'; says 'AI sidecar             : tắt'
run check; ok 'check khi không có sidecar'; says 'WARN  Kiểm thiết kế bật, không có AI sidecar'; says 'gõ hết chữ trên ảnh'
run takedowns on --yes; ok 'takedowns on sau designs on'; env_has "$TAKEDOWNS=true"
# kho ảnh ở lại khi còn phần khác dùng, và tắt cùng phần dùng nó sau cùng
keep_env; run designs off --yes; ok 'designs off khi có takedowns'; says 'Kho ảnh vẫn bật'; says 'thiết kế đã bị gỡ'; env_has "$DESIGNS=false"; env_has "$ASSETS=true"; one_line 'designs off khi có takedowns'
[[ $(cat "$FAKE/health") == 200 ]] || fail 'API không lên sau designs off'
run takedowns off --yes; ok 'takedowns off'; run designs off --yes; ok 'designs off khi không còn ai dùng kho'; env_has "$ASSETS=false"; runs_env 'designs off'
keep_env; run designs off --yes; ok 'designs off lần hai'; says 'không sửa gì'; same_env 'designs off lần hai'
# thư mục người vận hành đã chọn thì giữ
sed -i 's|^LISTING_GUARD_WORKSPACE_ASSETS_DIRECTORY=.*|LISTING_GUARD_WORKSPACE_ASSETS_DIRECTORY=/data/chosen|' "$REPO/.env"
run designs on --yes; ok 'designs on lại'; env_has LISTING_GUARD_WORKSPACE_ASSETS_DIRECTORY=/data/chosen
# có sidecar rồi thì designs off chỉ tắt kiểm thiết kế
echo 'MemTotal:       16000000 kB' > "$FAKE/meminfo"
run pictures on --yes; ok 'pictures on sau designs on'; run designs off --yes; ok 'designs off khi có pictures'; says 'vật thể trong ảnh, AI sidecar'; env_has "$ASSETS=true"; env_has "$OBJECTS=true"
[[ $(cat "$FAKE/sidecar") == healthy ]] || fail 'designs off đã dừng sidecar'
run designs on --yes; ok 'designs on khi có sidecar'; says_not 'Không có AI sidecar'
echo none > "$FAKE/sidecar"; run check; no 'sidecar chết'; says 'WARN  Kiểm thiết kế bật, AI sidecar chưa sẵn sàng'
sed -i 's|^LISTING_GUARD_WORKSPACE_AUDIT_ENABLED=.*|LISTING_GUARD_WORKSPACE_AUDIT_ENABLED=false|' "$REPO/.env"
run check; no 'check khi thiếu kiểm tra nền'; says 'FAIL  Kiểm thiết kế bật nhưng không chạy được'; says LISTING_GUARD_WORKSPACE_AUDIT_ENABLED=true

# ---- preview ----
reset; sed -i -e '/^LISTING_GUARD_APP_NAV_ENABLED=/d' -e '/^LISTING_GUARD_CONSOLE_MODE=/d' "$REPO/.env"; keep_env
run status; ok status; says 'Xem trước listing      : tắt'
run check --yes; says 'preview on'
run preview on --yes; no 'preview on khi trang listing chưa bật'; says LISTING_GUARD_WORKSPACE_LISTING_PAGE_ENABLED; says LISTING_GUARD_WORKSPACE_FAMILIES_ENABLED
says LISTING_GUARD_APP_NAV_ENABLED; says LISTING_GUARD_CONSOLE_MODE=workspace; says 'Chưa đổi gì'; same_env 'preview on khi trang listing chưa bật'
[[ ! -e $FAKE/running-env ]] || fail 'API đã được tạo lại khi bị từ chối'
printf '%s\n' LISTING_GUARD_WORKSPACE_LISTING_PAGE_ENABLED=true LISTING_GUARD_WORKSPACE_FAMILIES_ENABLED=true LISTING_GUARD_APP_NAV_ENABLED=true LISTING_GUARD_CONSOLE_MODE=Workspace >> "$REPO/.env"
cp "$REPO/.env" "$TMP/env-page"
# một phần tắt là đủ để từ chối
for off in LISTING_GUARD_CONSOLE_ENABLED=false LISTING_GUARD_WORKSPACE_ENABLED=false LISTING_GUARD_WORKSPACE_PROJECTS_ENABLED=false LISTING_GUARD_CONSOLE_MODE=classic; do
  sed -i "s|^${off%%=*}=.*|$off|" "$REPO/.env"; keep_env
  run preview on --yes; no "preview on khi $off"; says "${off%%=*}"; same_env "preview on khi $off"; cp "$TMP/env-page" "$REPO/.env"
done

# máy 4 GB, không sidecar: bật được, và chỉ thêm ba dòng
echo 'MemTotal:        4000000 kB' > "$FAKE/meminfo"; keep_env; : > "$FAKE/calls"
run preview; no 'preview không nói on hay off'; run preview maybe --yes; no 'preview maybe'; run preview on; no 'preview on không --yes'; same_env 'preview on không --yes'
echo "$PREVIEW=true" > "$FAKE/bad-setting"
run preview on --yes; no 'preview on khi API không lên'; says 'đã đặt lại .env cũ'; same_env 'preview on khi API không lên'; runs_env 'preview on khi API không lên'; rm "$FAKE/bad-setting"
run preview on --yes; ok 'preview on trên máy 4 GB'; env_has "$PREVIEW=true"; env_has "$ASSETS=true"; env_has LISTING_GUARD_WORKSPACE_ASSETS_DIRECTORY=/data/assets; runs_env 'preview on'
[[ $(diff "$TMP/env-before" "$REPO/.env" | grep -c '^[<>]') == 3 ]] || fail 'preview on sửa nhiều hơn ba dòng'
! grep -q ai-sidecar "$FAKE/calls" || fail 'preview on đã động tới sidecar'
keep_env; run preview on --yes; ok 'preview on lần hai'; says 'không sửa gì'; same_env 'preview on lần hai'
run status; ok status; says 'Xem trước listing      : bật'; says 'Kho ảnh                : bật'; says 'AI sidecar             : tắt'
echo 4 > "$FAKE/words"; run check; ok 'check khi chỉ có preview'; says 'PASS  Tab "Xem trước" bật'; says 'không có sidecar'
run preview off --yes; ok 'preview off'; env_has "$PREVIEW=false"; env_has "$ASSETS=false"; runs_env 'preview off'
keep_env; run preview off --yes; ok 'preview off lần hai'; says 'không sửa gì'; same_env 'preview off lần hai'

# thư mục người vận hành đã chọn thì giữ
sed -i 's|^LISTING_GUARD_WORKSPACE_ASSETS_DIRECTORY=.*|LISTING_GUARD_WORKSPACE_ASSETS_DIRECTORY=/data/chosen|' "$REPO/.env"
run preview on --yes; ok 'preview on lại'; env_has LISTING_GUARD_WORKSPACE_ASSETS_DIRECTORY=/data/chosen

# các phần dùng chung kho ảnh: phần nào tắt trước cũng để kho lại cho phần kia, phần tắt sau thì tắt kho
echo 'MemTotal:       16000000 kB' > "$FAKE/meminfo"
run pictures on --yes; ok 'pictures on khi có preview'; run takedowns on --yes; ok 'takedowns on khi có preview'
run pictures off --yes; ok 'pictures off khi có preview'; says_not "$ASSETS"; env_has "$ASSETS=true"; env_has "$PREVIEW=true"; env_has "$TAKEDOWNS=true"; env_has "$DESIGNS=true"; env_has "$SIDECAR="
runs_env 'pictures off khi có preview'; [[ $(cat "$FAKE/sidecar") == none ]] || fail 'pictures off khi có preview: sidecar chưa dừng'
run check; ok 'check sau pictures off khi có preview'
run takedowns off --yes; ok 'takedowns off'; run designs off --yes; ok 'designs off khi có preview'; says 'Kho ảnh vẫn bật'; says 'tab "Xem trước"'; env_has "$ASSETS=true"
run pictures on --yes; ok 'pictures on lại khi có preview'; keep_env
run preview off --yes; ok 'preview off khi có pictures'; says 'Kho ảnh vẫn bật'; says 'kiểm thiết kế, vật thể trong ảnh, AI sidecar'; env_has "$PREVIEW=false"; env_has "$ASSETS=true"; one_line 'preview off khi có pictures'
run pictures off --yes; ok 'pictures off sau preview off'; env_has "$ASSETS=true"; run designs off --yes; ok 'designs off sau cùng'; env_has "$ASSETS=false"
run takedowns on --yes; no 'takedowns on khi kho ảnh đã tắt'
run preview on --yes; ok 'preview on'; run takedowns on --yes; ok 'takedowns on chỉ cần kho ảnh'; run preview off --yes; ok 'preview off khi có takedowns'
says 'thiết kế đã bị gỡ'; env_has "$ASSETS=true"; [[ $(cat "$FAKE/health") == 200 ]] || fail 'API không lên sau preview off'

# .env sửa tay: check nói vì sao tab không hiện
sed -i -e "s|^$PREVIEW=.*|$PREVIEW=true|" -e "s|^$TAKEDOWNS=.*|$TAKEDOWNS=false|" -e "s|^$ASSETS=.*|$ASSETS=false|" "$REPO/.env"
run check; ok 'check khi preview bật mà kho ảnh tắt'; says 'WARN  Tab "Xem trước" bật nhưng kho ảnh tắt'
sed -i 's|^LISTING_GUARD_WORKSPACE_FAMILIES_ENABLED=.*|LISTING_GUARD_WORKSPACE_FAMILIES_ENABLED=false|' "$REPO/.env"
run check; no 'check khi preview bật mà thiếu families'; says 'FAIL  Tab "Xem trước" bật nhưng không hiện'; says LISTING_GUARD_WORKSPACE_FAMILIES_ENABLED

# ---- hỏi và trả lời ----
if command -v script >/dev/null; then
  reset; echo 4 > "$FAKE/words"; keep_env
  printf 'n\n' | script -qec "bash '$SCRIPT' noise on" /dev/null > "$TMP/out" 2>&1 || true
  says 'Đã dừng theo ý bạn'; same_env 'trả lời không'
  printf 'y\n' | script -qec "bash '$SCRIPT' noise on" /dev/null > "$TMP/out" 2>&1 || true
  env_has LISTING_GUARD_TRADEMARK_NOISE_REDUCTION_ENABLED=true
  cat "$TMP/out" >> "$ALL"
fi

# ---- catalog latest (ADR-140): dataset bịa trên một máy chủ file ở 127.0.0.1, không có gì ra mạng ----
REV=$(printf 'a%.0s' {1..40})
DS=datasets/illeatmyhat/uspto-trademarks
SITE=$TMP/site
FILES=$SITE/$DS/resolve/$REV
mkdir -p "$FILES/data/case_file" "$FILES/data/intl_class" "$FILES/lookups" "$FILES/profile" "$SITE/api/$DS/revision" "$SITE/api/$DS/tree"
printf 'case-file %s\n' {1..400} > "$FILES/data/case_file/data_0.parquet"
printf 'case-file-two %s\n' {1..100} > "$FILES/data/case_file/data_1.parquet"
printf 'class %s\n' {1..200} > "$FILES/data/intl_class/data_0.parquet"
printf '"code","label"\n"1","made up"\n' > "$FILES/lookups/status_codes.csv"
printf '{"made":"up"}\n' > "$FILES/lookups/_sources.json"
printf '{"data_current_through":"2026-11-30"}\n' > "$FILES/profile/build_lineage.json"
echo 'a card that is not downloaded' > "$FILES/README.md"
card() { printf '{"sha":"%s","cardData":{"license":"other","license_name":"%s"}}\n' "$REV" "$1" > "$SITE/api/$DS/revision/main"; }
card us-government-work
python3 -I - "$FILES" "$SITE/api/$DS/tree/$REV" <<'PY'
import hashlib, json, os, sys
root, out = sys.argv[1], sys.argv[2]
entries = [{"type": "directory", "path": "data", "size": 0, "oid": "0" * 40}]
for folder, _, names in os.walk(root):
    for name in sorted(names):
        path = os.path.join(folder, name)
        with open(path, "rb") as source:
            data = source.read()
        entry = {"type": "file", "path": os.path.relpath(path, root).replace(os.sep, "/"), "size": len(data),
                 "oid": hashlib.sha1(b"blob %d\0" % len(data) + data).hexdigest()}
        if name.endswith(".parquet"):
            entry["lfs"] = {"oid": hashlib.sha256(data).hexdigest(), "size": len(data)}
        entries.append(entry)
with open(out, "w", encoding="utf-8") as target:
    json.dump(entries, target)
PY
# như trang dataset: file tải tiếp được theo Range; "no-range" tắt Range, "paged" nói danh sách file còn trang sau
cat > "$TMP/serve.py" <<'PY'
import http.server, os, sys

root, log, port_file = sys.argv[1], sys.argv[2], sys.argv[3]


class Files(http.server.BaseHTTPRequestHandler):
    def do_GET(self):
        path = os.path.join(root, *self.path.split("?")[0].strip("/").split("/"))
        wanted = self.headers.get("Range", "")
        with open(log, "a", encoding="utf-8") as out:
            out.write(self.path + " " + wanted + "\n")
        if not os.path.isfile(path):
            self.send_error(404)
            return
        with open(path, "rb") as source:
            data = source.read()
        start = 0
        if wanted.startswith("bytes=") and not os.path.exists(os.path.join(root, "no-range")):
            start = int(wanted[6:].split("-")[0])
            self.send_response(206)
            self.send_header("Content-Range", f"bytes {start}-{len(data) - 1}/{len(data)}")
        else:
            self.send_response(200)
        if "/tree/" in self.path and os.path.exists(os.path.join(root, "paged")):
            self.send_header("Link", '<next-page>; rel="next"')
        self.send_header("Content-Length", str(len(data) - start))
        self.end_headers()
        self.wfile.write(data[start:])

    def log_message(self, *args):
        pass


server = http.server.ThreadingHTTPServer(("127.0.0.1", 0), Files)
with open(port_file, "w", encoding="utf-8") as out:
    out.write(str(server.server_address[1]))
server.serve_forever()
PY
"$PYTHON" -I "$TMP/serve.py" "$SITE" "$TMP/server.log" "$TMP/port" &
SERVER=$!
for _ in {1..200}; do [[ -s $TMP/port ]] && break; sleep 0.1; done
[[ -s $TMP/port ]] || { echo 'FAIL: máy chủ file không chạy'; exit 1; }
export LG_DATASET_URL=http://127.0.0.1:$(cat "$TMP/port") LG_CATALOG_DISK=1000000

RAW=catalogs/raw/hf-2026-11-${REV:0:8}
NEW=hf-uspto-2026-11-${REV:0:8}-0a1b
latest() { : > "$TMP/server.log"; : > "$FAKE/calls"; : > "$FAKE/run-env"; run catalog latest "$@"; }
fetched() { grep -c "resolve/$REV/data/" "$TMP/server.log" || true; }   # số lần xin file lớn
nothing_fetched() { [[ $(fetched) == 0 ]] || fail "$1: đã tải file lớn"; }

reset; keep_env
latest --discover; ok 'latest --discover'; says "revision $REV"; says 'watermark'; says 'Manifest dự kiến'
nothing_fetched 'discovery'; same_env 'discovery'
! grep -qE '^(run|exec|up|restart) ' "$FAKE/calls" || fail 'discovery đã gọi database hoặc job'
TREE=$SITE/api/$DS/tree/$REV
cp "$TREE" "$TMP/dataset-tree-good"
python3 -I -c 'import json,sys; f=sys.argv[1]; rows=json.load(open(f)); rows.append(next(r for r in rows if r["path"].endswith(".parquet"))); json.dump(rows, open(f, "w"))' "$TREE"
latest --discover; no 'discovery từ chối file trùng'; nothing_fetched 'file trùng'
mv "$TMP/dataset-tree-good" "$TREE"


# không mới hơn bản đang dùng thì dừng ở đó
reset; keep_env; echo 2026-11-30 > "$FAKE/served-date"
latest --yes; ok 'latest khi không có gì mới'; says 'Không có gì mới'; same_env 'không có gì mới'; nothing_fetched 'không có gì mới'
# không tải gì khi chưa được đồng ý, khi giấy phép đổi hay khi máy không đủ chỗ
echo 2026-10-31 > "$FAKE/served-date"
latest; no 'latest không có ai để hỏi'; says '--yes'; says 'tháng 2026-11'; nothing_fetched 'chưa đồng ý'
latest --pin; no 'latest --pin'; says 'không nhận thêm tuỳ chọn'
card something-else; latest --yes; no 'giấy phép đổi'; says 'ghi giấy phép khác'; nothing_fetched 'giấy phép đổi'; card us-government-work
touch "$SITE/paged"; latest --yes; no 'danh sách file hai trang'; says 'dài hơn một trang'; nothing_fetched 'hai trang'; rm "$SITE/paged"
printf 'MemTotal: 16000000 kB\nMemAvailable: 900000 kB\n' > "$FAKE/meminfo"; latest --yes; no 'thiếu RAM'; says 'RAM trống'; nothing_fetched 'thiếu RAM'
printf 'MemTotal: 16000000 kB\nMemAvailable: 12000000 kB\n' > "$FAKE/meminfo"
export LG_CATALOG_DISK=999999999999999; latest --yes; export LG_CATALOG_DISK=1000000; no 'thiếu đĩa'; says 'Thiếu đĩa'; nothing_fetched 'thiếu đĩa'
touch "$FAKE/old-api"; latest --yes; no 'API cũ'; says 'chưa có bước xem trước'; nothing_fetched 'API cũ'; rm "$FAKE/old-api"
same_env 'latest bị từ chối'

# dừng giữa chừng thì tải tiếp; file sai mã băm (cùng kích thước) bị xoá và không được chuyển đổi
mkdir -p "$REPO/$RAW/data/case_file"
head -c 100 "$FILES/data/case_file/data_0.parquet" > "$REPO/$RAW/data/case_file/data_0.parquet.part"
cp "$FILES/data/case_file/data_1.parquet" "$TMP/data_1"
sed -i 's/^case-file-two 1$/case-file-two 9/' "$FILES/data/case_file/data_1.parquet"
latest --yes; no 'file sai mã băm'; says 'mã băm'; same_env 'file sai mã băm'
grep -q "data/case_file/data_0.parquet bytes=100-" "$TMP/server.log" || fail 'không tải tiếp từ phần đã có'
[[ ! -e $REPO/$RAW/data/case_file/data_1.parquet && ! -e $REPO/$RAW/data/case_file/data_1.parquet.part ]] || fail 'file sai mã băm được giữ'
! grep -q hf-convert "$FAKE/calls" || fail 'đã chuyển đổi khi tải chưa xong'
cp "$TMP/data_1" "$FILES/data/case_file/data_1.parquet"
# máy chủ không tải tiếp được thì tải lại file đó; xem trước hỏng thì chưa dùng bản mới
touch "$SITE/no-range" "$FAKE/preview-bad"
head -c 50 "$FILES/data/case_file/data_1.parquet" > "$REPO/$RAW/data/case_file/data_1.parquet.part"
latest --yes; no 'xem trước hỏng'; says 'chưa dùng bản mới'; says_not 'secret-in-log'; same_env 'xem trước hỏng'
rm "$SITE/no-range" "$FAKE/preview-bad"
for f in data/case_file/data_0.parquet data/case_file/data_1.parquet data/intl_class/data_0.parquet lookups/status_codes.csv lookups/_sources.json profile/build_lineage.json; do
  cmp -s "$FILES/$f" "$REPO/$RAW/$f" || fail "file tải về khác file trên máy chủ: $f"
done
[[ ! -e $REPO/$RAW/README.md ]] || fail 'đã tải cả file không cần'

# chạy lại: dùng lại ứng viên đã nhập, không đổi catalog đang phục vụ
latest --yes; ok 'catalog latest'; says 'Đã chuyển đổi rồi'; says 'đã có sẵn'; says 'Đổi mức: 1'; says_not 'secret-in-log'; says_not 'với --pin'
nothing_fetched 'chạy lại'; same_env 'candidate đã nhập'; says "Đã chuẩn bị ứng viên $NEW"; says 'Catalog đang dùng không đổi'
! grep -qE '^(up|restart|stop) ' "$FAKE/calls" || fail 'catalog latest đã khởi động lại dịch vụ'
grep -qx 'SPRING_PROFILES_ACTIVE=prod,catalog-preview' "$FAKE/run-env" || fail 'xem trước không chạy với profile của API'
echo 2026-11-30 > "$FAKE/served-date"; keep_env
latest --yes; ok 'latest sau khi đã dùng'; says 'Không có gì mới'; same_env 'latest sau khi đã dùng'
# kiểm tra nền tắt: bỏ xem trước nhưng vẫn chỉ chuẩn bị ứng viên
echo 2026-10-31 > "$FAKE/served-date"
sed -i 's/^LISTING_GUARD_WORKSPACE_AUDIT_ENABLED=.*/LISTING_GUARD_WORKSPACE_AUDIT_ENABLED=false/' "$REPO/.env"
keep_env
latest --yes; ok 'latest khi kiểm tra nền tắt'; says 'Không xem trước được'; same_env 'candidate không có preview'
! grep -q SPRING_PROFILES_ACTIVE "$FAKE/run-env" || fail 'đã chạy xem trước khi kiểm tra nền tắt'

# check nói khi dữ liệu cũ hơn 45 ngày, và nói lệnh
echo 4 > "$FAKE/words"; echo 2020-01-01 > "$FAKE/served-date"; run check
says 'WARN  Dữ liệu nhãn hiệu tới ngày 2020-01-01'; says 'trademark-setup.sh catalog latest'
date -u +%F > "$FAKE/served-date"; run check; says_not 'Dữ liệu nhãn hiệu tới ngày'

# ---- không có giá trị nào của .env trong mọi thứ đã in ----
if grep -nE 'secret-|18080|with=equals' "$ALL"; then fail 'đã in một giá trị của .env hoặc nhật ký của job'; fi
echo 'trademark-setup-test: PASS'
