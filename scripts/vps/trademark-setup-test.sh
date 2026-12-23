#!/usr/bin/env bash
# trademark-setup-test.sh — test của scripts/vps/trademark-setup.sh, không cần Docker, mạng hay database: `docker` và `curl` là bản giả
# trong thư mục tạm, và mọi dữ liệu là dữ liệu bịa.
#
#   bash scripts/vps/trademark-setup-test.sh
set -euo pipefail

ROOT=$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)
SCRIPT=$ROOT/scripts/vps/trademark-setup.sh
TMP=$(mktemp -d "${TMPDIR:-/tmp}/trademark-setup-test.XXXXXX")
trap 'rm -rf -- "${TMP:?}"' EXIT
mkdir -p "$TMP/bin"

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
    sql=$(cat)
    [[ ! -f $FAKE/db-down ]] || exit 1
    case $sql in
      *common_english_words*) cat "$FAKE/words" ;;
      *logo_gallery*) cat "$FAKE/logos" ;;
      *"ORDER BY id DESC LIMIT 10"*) while read -r v; do echo "$v|3|2026-10-01|2026-12-22"; done < "$FAKE/catalogs" ;;
      *"SELECT version FROM"*) want=$(sed -E "s/.*version = '([^']*)'.*/\1/" <<< "$sql"); grep -xF "$want" "$FAKE/catalogs" || true ;;
      *"' nhãn, ngày nguồn '"*) echo '3 nhãn, ngày nguồn 2026-10-01' ;;
      *records_loaded*) echo '3|2026-10-01' ;;
    esac ;;
  config) exit 0 ;;
  up)
    if [[ $* == *ai-sidecar* ]]; then [[ ! -f $FAKE/sidecar-bad ]] || exit 1; echo healthy > "$FAKE/sidecar"; exit 0; fi
    cp "$LG_REPO/.env" "$FAKE/running-env"
    if [[ -s $FAKE/bad-setting ]] && grep -qxF "$(cat "$FAKE/bad-setting")" "$FAKE/running-env"; then echo 503 > "$FAKE/health"
    # như API thật: không khởi động khi phần thiết kế đã bị gỡ bật mà kho ảnh tắt
    elif grep -qx 'LISTING_GUARD_WORKSPACE_TAKEDOWNS_ENABLED=true' "$FAKE/running-env" && ! grep -qx 'LISTING_GUARD_WORKSPACE_ASSETS_ENABLED=true' "$FAKE/running-env"; then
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
        --rm|-T) shift ;;
        *) break ;;
      esac
    done
    if [[ $1 == admin ]]; then
      [[ -s $words/${4##*/} ]] || exit 1
      wc -l < "$words/${4##*/}" | tr -d ' ' > "$FAKE/words"
      echo "Stored the common word list x"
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
LISTING_GUARD_TSDR_API_KEY=secret-key
EOF
  echo 0 > "$FAKE/words"; echo 0 > "$FAKE/logos"; echo old-9z > "$FAKE/catalogs"; echo 200 > "$FAKE/health"; echo none > "$FAKE/sidecar"
  echo 'MemTotal:       16000000 kB' > "$FAKE/meminfo"; : > "$FAKE/calls"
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
run catalog "$TMP/none.jsonl" --yes; no 'không có file'

# ---- pictures ----
reset; keep_env
echo 'MemTotal:        8000000 kB' > "$FAKE/meminfo"
run pictures on --yes; no '8 GB RAM'; says '12 GB'; same_env '8 GB RAM'; ! grep -q ai-sidecar "$FAKE/calls" || fail 'đã động tới sidecar'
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
echo 4 > "$FAKE/words"; run check; ok check; says 'KẾT QUẢ: đạt'
echo secret-smoke-key > "$HOME/.lg-smoke-key"; run check; ok 'check có key'; says 'catalog READY'
echo none > "$FAKE/sidecar"; run check; no 'sidecar chết'; says 'AI sidecar chưa sẵn sàng'
echo healthy > "$FAKE/sidecar"; echo other > "$FAKE/catalogs"; run check; no 'catalog không có trong database'
touch "$FAKE/db-down"; run check; no 'database không đọc được'; rm "$FAKE/db-down"
run pictures off --yes; ok 'pictures off'; env_has LISTING_GUARD_WORKSPACE_ASSETS_ENABLED=false; [[ $(cat "$FAKE/sidecar") == none ]] || fail 'sidecar chưa dừng'

# ---- takedowns và logos ----
ASSETS=LISTING_GUARD_WORKSPACE_ASSETS_ENABLED OBJECTS=LISTING_GUARD_WORKSPACE_DESIGN_OBJECTS_ENABLED SIDECAR=LISTING_GUARD_AI_SIDECAR_BASE_URL
TAKEDOWNS=LISTING_GUARD_WORKSPACE_TAKEDOWNS_ENABLED LOGOS=LISTING_GUARD_WORKSPACE_LOGO_GALLERY_ENABLED
reset; keep_env
run takedowns on --yes; no 'takedowns on khi kho ảnh tắt'; says 'cần kho ảnh'; says 'Chưa đổi gì'; same_env 'takedowns on khi kho ảnh tắt'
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

# pictures off tắt cả hai trong cùng một lần, nếu không API không lên
run pictures off --yes; ok 'pictures off khi hai phần đang bật'; says "$TAKEDOWNS"; says "$LOGOS"
env_has "$TAKEDOWNS=false"; env_has "$LOGOS=false"; env_has "$ASSETS=false"; runs_env 'pictures off'; [[ $(cat "$FAKE/health") == 200 ]] || fail 'API không lên sau pictures off'
keep_env; run pictures off --yes; ok 'pictures off lần hai'; says 'không sửa gì'; same_env 'pictures off lần hai'
run pictures on --yes; ok 'pictures on lại'; env_has "$TAKEDOWNS=false"; env_has "$LOGOS=false"

# .env sửa tay: check nói phần nào không chạy được
sed -i -e "s|^$ASSETS=.*|$ASSETS=false|" -e "s|^$TAKEDOWNS=.*|$TAKEDOWNS=true|" -e "s|^$LOGOS=.*|$LOGOS=true|" "$REPO/.env"
run check; no 'check khi kho ảnh tắt'; says 'FAIL  Phần thiết kế đã bị gỡ bật nhưng kho ảnh tắt'; says 'FAIL  Thư viện logo bật nhưng'
run pictures off --yes; ok 'pictures off sửa .env sai'; run check; ok 'check sau pictures off'

# ---- preview ----
PREVIEW=LISTING_GUARD_WORKSPACE_LISTING_PREVIEW_ENABLED
reset; keep_env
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

# hai phần dùng chung kho ảnh: phần nào tắt trước cũng để kho lại cho phần kia, phần tắt sau thì tắt kho
echo 'MemTotal:       16000000 kB' > "$FAKE/meminfo"
run pictures on --yes; ok 'pictures on khi có preview'; run takedowns on --yes; ok 'takedowns on khi có preview'
run pictures off --yes; ok 'pictures off khi có preview'; says 'preview off'; says_not "$ASSETS"; env_has "$ASSETS=true"; env_has "$PREVIEW=true"; env_has "$TAKEDOWNS=false"; env_has "$SIDECAR="
runs_env 'pictures off khi có preview'; [[ $(cat "$FAKE/sidecar") == none ]] || fail 'pictures off khi có preview: sidecar chưa dừng'
run check; ok 'check sau pictures off khi có preview'
run pictures on --yes; ok 'pictures on lại khi có preview'; keep_env
run preview off --yes; ok 'preview off khi có pictures'; says 'Kho ảnh vẫn bật'; says 'kiểm thiết kế, vật thể trong ảnh, AI sidecar'; env_has "$PREVIEW=false"; env_has "$ASSETS=true"; one_line 'preview off khi có pictures'
run pictures off --yes; ok 'pictures off sau preview off'; env_has "$ASSETS=false"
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

# ---- không có giá trị nào của .env trong mọi thứ đã in ----
if grep -nE 'secret-|18080|with=equals' "$ALL"; then fail 'đã in một giá trị của .env hoặc nhật ký của job'; fi
echo 'trademark-setup-test: PASS'
