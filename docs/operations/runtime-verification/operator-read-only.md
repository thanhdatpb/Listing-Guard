# PR 02A — Thu thập aggregate chỉ đọc trên VPS

Chạy trong phiên operator đã được cấp quyền. Các lệnh dưới đây là mẫu cho checkout và Compose project **đang phục vụ**, theo [runbook hiện có](../trademark-readiness/05-vps-verification-runbook.md). Nếu deploy dùng tên project, env file hoặc thư mục khác, dùng các tham số thực của deployment. Bash và các công cụ CLI bên dưới cần có sẵn. Ghi giờ UTC, scope và nguồn mỗi phép đo. Không đọc nguyên `.env`, toàn bộ `docker inspect`, `docker compose config`, `/actuator/env`, log thô, URL có chữ ký hoặc payload nội bộ vào báo cáo. Giữ shell tracing tắt. Runbook này dùng để thu bằng chứng cho PR 02B. Nếu thiếu quyền với một nhóm, dừng nhóm đó và ghi BLOCKED, kèm nguồn bằng chứng cần có.

## A. Host, Compose, image và lịch sử

```bash
set +x
date -u +%FT%TZ
git rev-parse HEAD
# Lịch sử deploy của lg-update.sh: thời điểm, chế độ, ref, commit, tag, kết quả. Chạy bằng đúng user đã deploy.
tail -n 5 "${LG_STATE_DIR:-$HOME/.lg-update}/history"
dkr() { timeout 12s docker "$@"; }
dc=(timeout 12s docker compose -f docker-compose.prod.yml --env-file .env --profile prod --profile ai --profile mcp)
nproc
free -b
vmstat 1 3
df -B1 --output=size,used,avail,pcent / .
ids=$("${dc[@]}" ps -q)
while IFS= read -r cid; do
  [[ -n $cid ]] || continue
  dkr inspect --format '{{index .Config.Labels "com.docker.compose.service"}} tag={{.Config.Image}} image_id={{.Image}} state={{.State.Status}} started={{.State.StartedAt}} restarts={{.RestartCount}} oom_killed={{.State.OOMKilled}} memory_limit={{.HostConfig.Memory}} memory_swap_limit={{.HostConfig.MemorySwap}} cpu_quota={{.HostConfig.CpuQuota}} cpu_period={{.HostConfig.CpuPeriod}} published_ports={{json .NetworkSettings.Ports}}' "$cid"
  image_id=$(dkr inspect --format '{{.Image}}' "$cid")
  dkr image inspect --format 'repo_digests={{json .RepoDigests}} revision={{with .Config.Labels}}{{index . "org.opencontainers.image.revision"}}{{end}}' "$image_id"
  dkr stats --no-stream --format 'cpu={{.CPUPerc}} memory={{.MemUsage}} pids={{.PIDs}} block_io={{.BlockIO}}' "$cid"
  timeout 8s docker events --since 168h --until "$(date -u +%FT%TZ)" \
    --filter "container=$cid" --filter event=oom --filter event=restart --format '{{.Time}} {{.Action}}'
done <<< "$ids"
```

Dùng timestamp StartedAt và UTC snapshot để tính uptime. Dòng đầu của vmstat phản ánh trung bình từ lúc khởi động. Các dòng sau là mẫu ngắn. Checkout SHA chỉ là bằng chứng phụ. Nếu image không có nhãn revision, operator kiểm tra bản ghi thành công trong state dir của `lg-update.sh` và đối chiếu tag/digest hoặc manifest phát hành. Chỉ gửi commitment SHA đã xác minh, trạng thái đối chiếu, tag/digest được phép và số port publish. Che địa chỉ/bí danh nội bộ. Dashboard hoặc journal Docker/kernel có thể lưu lịch sử của container bị thay thế. Chỉ trích số OOM/restart đã lọc, khoảng thời gian và phạm vi lưu giữ. Không có event trong lịch sử hữu hạn không chứng minh chưa từng OOM. [Luồng deploy và history](../../../scripts/vps/lg-update.sh)

Với volume có quyền: lấy tên các volume của service từ `docker inspect --format '{{range .Mounts}}{{if eq .Type "volume"}}{{println .Name}}{{end}}{{end}}' "$cid"`. Chạy `docker volume inspect --format '{{.Mountpoint}}' <tên-volume>` trong phiên operator. Dùng `df -B1 --output=size,avail,pcent <mountpoint>` cho từng filesystem. Nếu monitoring chưa có số byte volume và được phép quét nhẹ, chạy `timeout 20s du -sx -B1 -- <mountpoint>` lần lượt, ngoài giờ cao I/O. Không gửi tên volume hoặc đường dẫn. Timeout giữ UNKNOWN.

### JVM: binary version, cgroup và RSS

```bash
api_id=$("${dc[@]}" ps -q api)
# Dùng một instance mỗi lần. env -u tránh JVM in từ biến options khi chạy -version.
dkr exec "$api_id" env -u JAVA_TOOL_OPTIONS -u JDK_JAVA_OPTIONS -u _JAVA_OPTIONS java -version
dkr top "$api_id" -eo pid,comm
# Chọn đúng PID host của java từ kết quả docker top.
read -r -p 'Host JVM PID: ' lg_jvm_pid
if [[ $lg_jvm_pid =~ ^[0-9]+$ ]] && dkr top "$api_id" -eo pid,comm | awk -v p="$lg_jvm_pid" '$1 == p && $2 == "java" {found=1} END {exit !found}'; then
  awk '/^(VmRSS|VmHWM|VmSwap|Threads):/ {print}' "/proc/$lg_jvm_pid/status"
  python3 - "$lg_jvm_pid" <<'PY'
import re, sys
from pathlib import Path
root = Path("/proc") / sys.argv[1]
rule = re.compile(r"(?:-Xm[sx][0-9]+[kKmMgG]?|-XX:(?:MaxRAMPercentage|InitialRAMPercentage|MinRAMPercentage|MaxDirectMemorySize|ActiveProcessorCount)=[0-9]+(?:\.[0-9]+)?[kKmMgG]?)")
env = {k: v for item in root.joinpath("environ").read_bytes().split(b"\0") if b"=" in item for k, v in [item.split(b"=", 1)]}
for key in (b"JAVA_TOOL_OPTIONS", b"JDK_JAVA_OPTIONS", b"_JAVA_OPTIONS"):
    for arg in env.get(key, b"").decode(errors="replace").split():
        if rule.fullmatch(arg):
            print(key.decode(), arg)
for arg in root.joinpath("cmdline").read_bytes().decode(errors="replace").split("\0"):
    if rule.fullmatch(arg):
        print("cmdline", arg)
PY
fi
unset lg_jvm_pid
```

Các JVM flags này là bản quan sát input. Heap effective/max/used và high-water theo thời gian cần metric/JMX sẵn có, đã có quyền. Không bật agent/JMX, không attach hoặc heap dump trong lượt này. `VmHWM` chỉ là RSS đỉnh của tiến trình còn sống. Không dùng đỉnh đó cho import/backup nếu các job chạy ở tiến trình khác. Cho binding ứng dụng, dùng endpoint và chế độ allowlist ở [runbook trademark readiness](../trademark-readiness/05-vps-verification-runbook.md), đối chiếu nguồn ghi đè có thật, rồi báo boolean/enum hữu hạn của audit, strict policy, OCR/sidecar, LLM, RAG, MCP/Access, TSDR và activation. Không chia sẻ biến URL, provider key hay config thô. Mục chưa có bề mặt đọc ghi UNKNOWN.

### Cờ runtime quan sát được

Lệnh này chỉ lấy một tập cờ boolean của container đang chạy và concurrency nếu là số hợp lệ. Đối chiếu với phase production của hệ thống cấu hình trước khi kết luận binding hiệu lực.

```bash
dkr exec "$api_id" sh -c '
for key in LISTING_GUARD_WORKSPACE_ENABLED LISTING_GUARD_WORKSPACE_AUDIT_ENABLED LISTING_GUARD_WORKSPACE_AUDIT_AUTO_START LISTING_GUARD_WORKSPACE_BLOCK_ON_ERROR LISTING_GUARD_WORKSPACE_PROJECTS_ENABLED LISTING_GUARD_WORKSPACE_DESIGN_CHECK_ENABLED LISTING_GUARD_LLM_ENABLED LISTING_GUARD_LLM_JUDGE_ENABLED LISTING_GUARD_LLM_REWRITE_ENABLED LISTING_GUARD_TRADEMARK_ACTIVATION_FOLLOW; do
  value=$(printenv "$key") || value=UNKNOWN
  case "$value" in true|false) ;; *) value=UNKNOWN ;; esac
  printf "%s=%s\n" "$key" "$value"
done
value=$(printenv LISTING_GUARD_WORKSPACE_AUDIT_CONCURRENCY) || value=UNKNOWN
case "$value" in ""|*[!0-9]*) value=UNKNOWN ;; esac
printf "LISTING_GUARD_WORKSPACE_AUDIT_CONCURRENCY=%s\n" "$value"
value=$(printenv LISTING_GUARD_TRADEMARK_CATALOG_VERSION) || value=
case "$value" in "") value=EMPTY ;; *[!A-Za-z0-9._-]*) value=UNKNOWN ;; esac
printf "LISTING_GUARD_TRADEMARK_CATALOG_VERSION=%s\n" "$value"
'
sidecar_id=$("${dc[@]}" ps -q ai-sidecar)
if [[ -n $sidecar_id ]]; then
  dkr exec -i "$sidecar_id" python - <<'PY_SIDE'
import json
from urllib.request import urlopen
with urlopen("http://127.0.0.1:8000/health", timeout=5) as resp:
    result = json.load(resp)
print(json.dumps({engine: {key: result.get(engine, {}).get(key)
    for key in ("ready", "off") if isinstance(result.get(engine, {}).get(key), bool)}
    for engine in ("ocr", "embed", "look")}))
PY_SIDE
fi
```

Với dịch vụ ngoài Compose như reverse proxy hoặc Cloudflare tunnel, operator thu tình trạng service và số restart theo hệ thống giám sát đã có. Không xuất cấu hình tunnel hoặc token. Phiên bản API, sidecar và tuyến proxy được đối chiếu riêng.

## B. PostgreSQL và bằng chứng strict

Dùng service libpq và role SELECT **đã cấp**. `PGSERVICE` do operator cung cấp từ trình quản lý kết nối. Chạy từng nhóm riêng nếu quyền hoặc version khác nhau. `lg_client` là UUID tenant đã được phép, chỉ dùng nội bộ trong kết nối. Không đưa UUID ra báo cáo. Các ví dụ dùng timeout và giao dịch read-only. Nếu thiếu schema, timeout hoặc quyền, ghi BLOCKED/UNKNOWN tương ứng và không tăng timeout trên production khi chưa có cửa sổ.

Compose production không publish port PostgreSQL, nên `psql` trên host thường không tới được DB. Không mở port cho việc này. Thay vào đó, chạy `psql` bên trong container postgres bằng **role chỉ đọc operator đã cấp**: ở mỗi khối `psql` của mục B và C, thay `PGCONNECT_TIMEOUT=5 timeout <n>s psql` bằng `timeout <n>s docker compose -f docker-compose.prod.yml --env-file .env --profile prod exec -T postgres psql -U <role-chỉ-đọc> -d <database>`, giữ nguyên các `-v` và heredoc, bỏ hai dòng `PGSERVICE`. Với cấu hình mặc định của image, kết nối từ trong container không hỏi mật khẩu, nên quyền chỉ được giới hạn bởi role đặt ở `-U`: luôn ghi rõ `-U` và không dùng tài khoản của ứng dụng.

Chưa có role SELECT thì không tạo role trong lượt này (đó là thay đổi database): ghi các nhóm SQL là BLOCKED. Chế độ `--compose` của [công cụ trademark readiness](../trademark-readiness/05-vps-verification-runbook.md) không thay được role chỉ đọc: nó nối bằng `POSTGRES_USER`, tài khoản chủ của ứng dụng, và chỉ được bảo vệ bởi giao dịch `READ ONLY`. Chỉ dùng chế độ đó khi operator cho phép rõ việc dùng tài khoản này.

```bash
read -r -p 'Existing libpq read-only service name: ' PGSERVICE
export PGSERVICE
read -r -p 'Authorized tenant UUID: ' lg_client
read -r -p 'Observed scanner catalog version (empty if unverified): ' lg_current_catalog
PGCONNECT_TIMEOUT=5 timeout 45s psql -X -v ON_ERROR_STOP=1 -v client_id="$lg_client" -v current_catalog="$lg_current_catalog" <<'SQL'
BEGIN READ ONLY;
SET LOCAL statement_timeout = '5s';
SET LOCAL lock_timeout = '1s';

SELECT now() AS captured_at, current_setting('server_version') AS pg_version,
       current_setting('shared_buffers') AS shared_buffers,
       current_setting('work_mem') AS work_mem,
       current_setting('maintenance_work_mem') AS maintenance_work_mem,
       current_setting('max_connections') AS max_connections,
       current_setting('max_wal_size') AS max_wal_size,
       pg_database_size(current_database()) AS db_bytes;
SELECT extversion AS pgvector_version FROM pg_extension WHERE extname = 'vector';
SELECT rel AS relation, pg_total_relation_size(to_regclass('public.' || rel)) AS total_bytes,
       pg_indexes_size(to_regclass('public.' || rel)) AS index_bytes
FROM (VALUES ('trademark_entry'), ('trademark_catalog_version'), ('workspace_audit_run'),
             ('workspace_listing_audit'), ('workspace_export_log')) x(rel);
SELECT wal_bytes, stats_reset FROM pg_stat_wal;

SELECT status, count(*) AS jobs, min(created_at) AS oldest_created_at,
       sum(attempts) AS attempts, sum(done) AS listings_done
FROM public.workspace_audit_run
WHERE client_id = :'client_id'::uuid
  AND (status IN ('QUEUED','RUNNING') OR created_at >= now() - interval '7 days')
GROUP BY status ORDER BY status;

-- Strict đặt theo từng project, mặc định LEGACY. Lượt xuất trước thời điểm đổi setting không thể chấm theo strict.
SELECT count(*) AS projects_with_strict, min(updated_at) AS earliest_strict_change, max(updated_at) AS latest_strict_change
FROM public.workspace_project_setting
WHERE client_id = :'client_id'::uuid AND setting_key = 'trademark.verification'
  AND setting_value = 'REQUIRE_COMPLETE_CATALOG';

WITH strict_accounts AS (
  SELECT a.id, a.client_id
  FROM public.workspace_account a
  JOIN public.workspace_project_setting s ON s.project_id = a.project_id AND s.client_id = a.client_id
  WHERE a.client_id = :'client_id'::uuid AND s.setting_key = 'trademark.verification'
    AND s.setting_value = 'REQUIRE_COMPLETE_CATALOG'
)
SELECT CASE WHEN u.listing_id IS NULL THEN 'UNCHECKED_NO_AUDIT'
            ELSE coalesce(u.trademark_reason, 'NO_REASON') END AS reason,
       coalesce(u.state, 'NONE') AS audit_state, count(*) AS listings,
       count(*) FILTER (WHERE u.trademark_verification_key IS NOT NULL) AS with_stored_key,
       count(*) FILTER (WHERE u.catalog_version IS NOT NULL) AS with_catalog_version,
       CASE WHEN NULLIF(:'current_catalog', '') IS NOT NULL THEN
         count(*) FILTER (WHERE u.catalog_version <> :'current_catalog') END AS stored_catalog_mismatch,
       count(*) FILTER (WHERE u.trademark_verification_key IS NULL
                           OR u.rules_analysis IS NULL OR u.trademark_analysis IS NULL) AS missing_stored_evidence,
       count(*) FILTER (WHERE ov.content_hash IS NOT NULL) AS with_latest_override,
       count(*) FILTER (WHERE ov.content_hash = l.content_hash) AS latest_override_matches_content
FROM strict_accounts a
JOIN public.workspace_listing l ON l.account_id = a.id AND l.client_id = a.client_id
LEFT JOIN public.workspace_listing_audit u ON u.listing_id = l.id AND u.client_id = l.client_id
LEFT JOIN LATERAL (
  SELECT o.content_hash
  FROM public.workspace_status_override o
  WHERE o.client_id = l.client_id AND o.listing_id = l.id
  ORDER BY o.id DESC LIMIT 1
) ov ON true
WHERE l.deleted_at IS NULL
GROUP BY 1, 2 ORDER BY 1, 2;

SELECT format, coalesce(export_scope, 'NONE') AS export_scope, count(*) AS exports, sum(listing_count) AS listings,
       sum(blocked_count) AS blocked, sum(opened_count) AS opened,
       sum(untrademarked_count) AS untrademarked, sum(uncatalogued_count) AS uncatalogued,
       count(*) FILTER (WHERE untrademarked_count > 0 OR uncatalogued_count > 0) AS exports_with_unverified_counts
FROM public.workspace_export_log
WHERE client_id = :'client_id'::uuid AND exported_at >= now() - interval '30 days'
GROUP BY 1, 2 ORDER BY 1, 2;
ROLLBACK;
SQL
unset lg_client lg_current_catalog
```

`export_scope` bằng `REMOVE` là tệp gỡ bài (takedown). `WHOLE`, `CHANGED`, `FINDINGS` là xuất theo bộ và có thể chứa cả dòng xóa, log không tách được dòng đó. `NONE` là lượt xuất không ghi scope. Định dạng `ETSY_POSTED` là người bán đánh dấu đã đăng.

Đếm reason, stored key và override là thống kê, không gọi lại `Verdict.mayGo`. NULL ở stored_catalog_mismatch nghĩa là chưa có catalog HTTP để đối chiếu. Chỉ dùng tham số catalog khi phép quan sát đúng scope của các account đang đếm. Override trùng content không mặc nhiên có quyền vượt strict. Ruleset cũ cần context/fingerprint hiệu lực từ đúng deployed SHA và evidence đã lưu hoặc test cô lập. Không so `rules_analysis` hoặc verification key với tên ruleset. Nếu chưa có đủ hai phía, đánh dấu RUNTIME UNVERIFIED. Correlate một mẫu được phép với audit revision, catalog/ruleset hiệu lực và policy lúc tạo export bằng bằng chứng đã lưu hoặc test trong môi trường cô lập cùng SHA. Trả số đếm theo nhóm và cửa sổ. Đối chiếu các cửa sổ theo timezone và che nhóm quá nhỏ theo quy định nội bộ. Lấy hai lần `wal_bytes` và `stats_reset` để tính chênh lệch trong một cửa sổ có sự kiện đã biết. Cumulative WAL không phải kích cỡ thư mục `pg_wal`. Đếm throughput theo lượt kết thúc và khoảng thời gian, không suy ra từ một snapshot.

## C. Catalog, provenance và source coverage

1. Cùng phiên operator, lấy data-versions và capabilities theo [runbook hiện có](../trademark-readiness/05-vps-verification-runbook.md). `GET /api/v1/data-versions` không cần key. `GET /api/v1/capabilities` cần API key đã có, và việc xác thực ghi `api_key.last_used_at` (mặc định tối đa một lần mỗi phút cho mỗi key): đây là lần ghi database duy nhất của runbook, ghi nó vào báo cáo. Ưu tiên role libpq trực tiếp và `--app-state`, `--app-version`, `--app-ruleset-version` từ HTTP thật. Đo lại khi có activation mới. Chỉ chạy `--deep` trong cửa sổ có quyền và ít I/O.

   Chế độ phục vụ lấy từ cờ ở mục A. Có pin và `ACTIVATION_FOLLOW=false` là `PINNED`: phiên bản phục vụ là pin, activation mới nhất không nói lên điều đó. Pin `EMPTY` và follow `true` là `FOLLOW_ACTIVATION`: scanner có thể còn giữ bản trước activation mới nhất, nên đối chiếu với data-versions. Có cả hai là cấu hình xung đột (FAILED). Không có cả hai là chưa chọn catalog. Khi host không chạy được công cụ bằng role libpq, chạy đúng SQL của công cụ bằng role chỉ đọc:

   ```bash
   read -r -p 'Read-only role: ' lg_role
   read -r -p 'Database name: ' lg_db
   read -r -p 'Serving mode (PINNED|FOLLOW_ACTIVATION): ' lg_mode
   read -r -p 'Catalog pin (empty for FOLLOW_ACTIVATION): ' lg_pin
   timeout 40s docker compose -f docker-compose.prod.yml --env-file .env --profile prod exec -T postgres \
     psql -X -qAtw -v ON_ERROR_STOP=1 -v mode="$lg_mode" -v version="$lg_pin" -v deep=off -U "$lg_role" -d "$lg_db" \
     < scripts/vps/trademark-readiness.sql
   unset lg_role lg_db lg_mode lg_pin
   ```

   Kết quả là một dòng JSON metadata, không kèm trạng thái đánh giá của công cụ. Xem lại `latest_activation_reason` trước khi gửi vì đó là chữ tự do. Khi chạy bằng công cụ, mã trả về 2 nghĩa là thiếu phép đo sâu hoặc phép đo runtime, không phải lỗi catalog.

2. Dùng metadata sau để kiểm tra danh mục đã nhập, lịch activation/sync và số bản ghi theo phiên bản scanner. Không đưa URL/provenance nguyên văn, serial, danh sách owner hoặc SQL lỗi full text ra báo cáo. Operator phân loại official/HF/demo từ manifest thực, đưa loại nguồn đã xác minh và ngày bao phủ vào aggregate.

```bash
read -r -p 'Observed API catalog version: ' lg_served
PGCONNECT_TIMEOUT=5 timeout 35s psql -X -v ON_ERROR_STOP=1 -v served="$lg_served" <<'SQL'
BEGIN ISOLATION LEVEL REPEATABLE READ READ ONLY;
SET LOCAL statement_timeout = '5s';
SET LOCAL lock_timeout = '1s';
SELECT version, source_date, imported_at, records_loaded, eligible_records
FROM public.trademark_catalog_version ORDER BY imported_at DESC LIMIT 20;
SELECT v.version, h.activated_at, h.reason
FROM public.trademark_catalog_activation h
LEFT JOIN public.trademark_catalog_version v ON v.id = h.catalog_version_id
ORDER BY h.id DESC LIMIT 10;
SELECT status, count(*) AS runs, max(finished_at) AS last_finished
FROM public.uspto_sync_run WHERE started_at >= now() - interval '30 days'
GROUP BY status ORDER BY status;
SELECT kind, status, count(*) AS files, min(data_date) AS first_date, max(data_date) AS last_date
FROM public.uspto_sync_file GROUP BY kind, status ORDER BY kind, status;
SELECT count(*) AS source_parts, min(s.source_date) AS earliest, max(s.source_date) AS latest
FROM public.trademark_catalog_source s
JOIN public.trademark_catalog_version v ON v.id=s.catalog_version_id WHERE v.version=:'served';
ROLLBACK;
SQL
```

Đếm register và Nice classes là scan bổ sung riêng khi có quyền dùng chế độ sâu. `NULL` register không có nghĩa là PRINCIPAL. Mỗi hàng có thể góp vào nhiều class. Không cộng tổng class để suy ra số record. Các phép đếm status/eligible/marks thiếu/duplicate dùng chẩn đoán hiện có.

```bash
PGCONNECT_TIMEOUT=5 timeout 40s psql -X -v ON_ERROR_STOP=1 -v served="$lg_served" <<'SQL'
BEGIN ISOLATION LEVEL REPEATABLE READ READ ONLY;
SET LOCAL statement_timeout = '30s';
SET LOCAL lock_timeout = '1s';
SELECT e.status, coalesce(e.register, 'MISSING') AS register, count(*) AS records
FROM public.trademark_entry e JOIN public.trademark_catalog_version v ON v.id=e.catalog_version_id
WHERE v.version=:'served' GROUP BY 1, 2 ORDER BY 1, 2;
SELECT c.nice_class, count(*) AS records
FROM public.trademark_entry e JOIN public.trademark_catalog_version v ON v.id=e.catalog_version_id
CROSS JOIN LATERAL (SELECT DISTINCT unnest(e.nice_classes) AS nice_class) c
WHERE v.version=:'served' GROUP BY 1 ORDER BY 1;
ROLLBACK;
SQL
unset lg_served
```

### ODP/TSDR có quyền

HTTP 401 vô danh ở PR 02A là từ chối thiếu xác thực, không phải kết luận về availability. Operator ODP kiểm tra metadata sản phẩm `TRTYRAP` và `TRTDXFAP` qua [ODP APIs](https://data.uspto.gov/apis) theo [hướng dẫn key của repo](../../trademark-odp-key.md). Dùng thao tác xem metadata có xác thực hoặc client bảo mật được phép. Khai báo thời đoạn có nền và phần giao daily, duyệt hết các trang, ghi UTC local và ngày nguồn riêng. Chỉ trả số phần backfile của official release, expected manifest theo cửa sổ, lịch daily đã quan sát, file/part còn thiếu, điểm bắt đầu/kết thúc và watermark có căn cứ, backfill khả dụng, revision, giới hạn đã quan sát và source/schema ID. Trả kết luận đối chiếu phạm vi và cutoff HF/ODP riêng, kể cả UNKNOWN. Loại bỏ URL, tên account, chữ ký, serial và link file tải. Nếu product endpoint rỗng hoặc lỗi, ghi HTTP status và mã lỗi an toàn, không suy diễn rằng ngày đó không có release.

`uspto-odp-check` hiện có bước tải mẫu và ghi tệp vào staging. Chỉ dùng nó trong môi trường cô lập được cấp quyền, ở một lượt riêng sau phê duyệt. Audit này chỉ thu metadata. Không dùng `uspto-sync`, offsite job, TSDR status job hoặc lệnh activation như một phép kiểm đọc. TSDR chỉ xác minh bằng docs, trạng thái route/worker đã có và aggregate job do operator cung cấp. Không truy vấn hồ sơ trademark nội bộ để thử.

## D. AI, quyền và backup

- Sidecar health `GET /health` chỉ qua endpoint nội bộ được phép. Tóm tắt state theo engine và có hay không có host port publish. Policy RAG dùng metadata PG/extension và số thành phần đã index từ dashboard có quyền. Không gửi prompt, ảnh hoặc listing. MCP/Cloudflare Access chỉ xác nhận listener, tuyến public đã cấu hình, hành vi từ chối và phạm vi auth phù hợp với quy trình ở [runbook Claude](../../claude-connector.md). Thử kết quả khác tenant, revoke và strict enforcement bằng tài khoản/fixture đã cấp trong môi trường cô lập. Không đổi quyền production để thử.
- Operator xem lịch cron/timer đã cài trong phiên riêng. Chỉ gửi loại job, lịch/timezone, giờ chạy cuối và trạng thái. Có thể lấy tổng số dump, giờ cập nhật và bytes của bản mới nhất bằng lệnh dưới. `timeout 15s pg_restore --list -- <dump-đã-được-phép>` chỉ kiểm TOC khi có quyền, chuyển stdout vào `/dev/null`. Không chạy restore ở VPS.
- Với restic **đã cấu hình cho quyền chỉ đọc**, có thể xem metadata bằng `timeout 30s restic --no-lock --no-cache snapshots --tag listing-guard-pilot --json` nếu backend cho phép. Chỉ trả số snapshot/bản mới nhất qua bộ lọc, giữ hostname, path, snapshot ID và credential trong phiên. Với backend khác, dùng giao diện list chỉ đọc đã cấp và ghi bytes/tuổi nếu có. Thu bằng chứng restore drill gồm SHA/phiên bản DB, checksum đã xác minh, kết quả kiểm tra dữ liệu, thời điểm, RPO/RTO và xác minh last-known-good. Chưa diễn tập thì đánh dấu RUNTIME UNVERIFIED.

```bash
find ./backups -maxdepth 1 -type f -name 'listing-guard-*.dump' -printf '%T@ %s\n' |
  awk 'BEGIN {count=0} {count++; if ($1 > newest) {newest=$1; bytes=$2}}
       END {print "dump_count=" count; if (count) print "latest_epoch=" newest, "latest_bytes=" bytes}'
```

## E. Gói báo cáo trả về

Gửi kết quả làm sạch với UTC, bản deployed SHA/digest, loại nguồn, range/window, scope đã ẩn danh và trạng thái `VERIFIED`, `FAILED`, `UNKNOWN`, `BLOCKED` hoặc `RUNTIME UNVERIFIED` cho từng mục. Tách rõ đơn vị, snapshot, historical peak và coverage của telemetry. Chỉ đánh dấu đã xác minh khi có kết quả đọc thực. Giữ kết quả thiếu quyền hoặc mẫu ngoài cửa sổ tách khỏi giá trị 0.

| Nhóm trả về | Aggregate tối thiểu |
| --- | --- |
| Runtime identity | Deployed SHA có đối chiếu, image tag/digest được phép, version service, uptime và cờ không nhạy cảm đã xác nhận. |
| Catalog/source | Pin hoặc activation, version scanner và thời điểm API, provenance đã phân loại, count/status/register/Nice class, import/activation, watermark, sync, expected/missing/backfill và tương thích HF. |
| Strict export | Số project strict, phân bố reason và evidence, stale catalog/ruleset khi có căn cứ, override aggregate, export count theo format/cửa sổ và trạng thái đối chiếu policy lịch sử. |
| Tài nguyên | CPU, RAM, RSS, swap, đĩa/volume, DB/index, WAL, queue lag và OOM/restart, tách snapshot và peak. |
| AI và phục hồi | Health AI sidecar, MCP/Access, Policy RAG/pgvector, TSDR ở phạm vi có quyền, tuổi/kích thước backup, trạng thái offsite và bằng chứng restore drill. |
