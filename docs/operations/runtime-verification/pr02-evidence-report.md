# PR 02A và 02B — Bằng chứng runtime, nguồn USPTO và điều kiện vận hành

## PR 02B — kết quả ngày 2026-12-27

- CI của `main` sau PR #372: **PASS** ([run 52111123240](https://github.com/thanhdatpb/Listing-Guard/actions/runs/52111123240), hoàn tất 13:17:10 UTC).
- Runtime production: **BLOCKED**. **Không mục runtime nào VERIFIED.**
- Chưa xác nhận lỗi P0 nào.
- Strict 28/28 và MCP Access 9/9 là **bằng chứng test trên fixture**, không phải bằng chứng vận hành.
- `restore-test.sh` PASS **không** có nghĩa là restore production đã được xác minh.

Lượt này chạy trên máy phát triển, không có đường vào VPS. Mục VERIFIED dưới đây là bằng chứng từ fixture, CI hoặc metadata công khai, cột Scope ghi rõ. Không deploy, restart, sửa database, đổi cấu hình, export, import hay activate.

Áp dụng cho mọi dòng: commit được đọc và kiểm là `25137321b750773938036e02a9cbcfb190d86846` (`main`, sau #371 và #372). Đây **không** phải SHA đã deploy. Image digest: không có, vì chưa đọc được image nào của VPS. Các phép kiểm độc lập chỉ dùng quyền repo, GitHub và URL công khai.

### Quyền truy cập

| Đường | Trạng thái | Quan sát, UTC | Cần operator cấp |
| --- | --- | --- | --- |
| SSH/VPS | BLOCKED | Máy chạy audit không có SSH config và không được cho host nào. 13:01 | Phiên SSH được cấp quyền, hoặc operator tự chạy runbook |
| Role DB chỉ đọc | BLOCKED | Không có `psql` và libpq service. 13:01 | Role SELECT và cách nối |
| API tenant | BLOCKED | Không được cho base URL hay phiên đăng nhập | Operator tự gọi bằng phiên được cấp quyền |
| ODP | BLOCKED | Không có biến môi trường cho key. 13:01. Gọi vô danh trả 401 (02A) | Chủ tài khoản đọc metadata và trả aggregate |
| TSDR | BLOCKED | Không có biến môi trường cho key. 13:01 | Như trên |

Chỉ kiểm file cấu hình SSH, libpq và tên biến môi trường. Không tìm credential ở nơi khác, không dò kết nối.

### Operator cần làm

Chạy [runbook](operator-read-only.md) theo thứ tự:

1. Mục A trên host đang phục vụ: history của `lg-update.sh`, image, uptime, restart/OOM, RAM, đĩa, cờ và pin catalog.
2. Mục C bước 1: data-versions (không cần key), capabilities, và SQL readiness bằng role chỉ đọc.
3. Mục B, rồi mục C bước 2: aggregate database, bằng `exec -T postgres psql -U <role-chỉ-đọc>`.
4. Mục D: backup, restic, lịch chạy.

`trademark-readiness.sh --compose` nối bằng tài khoản chủ của ứng dụng, nên không nằm trong đường chỉ đọc này. Không gửi key, password hay private key vào chat. Chỉ gửi aggregate đã làm sạch theo mục E.

### Hạng mục runtime

| Hạng mục | Trạng thái | Quyền còn thiếu |
| --- | --- | --- |
| Deployed SHA, image digest, version, uptime, cấu hình hiệu lực | BLOCKED | SSH |
| Catalog: active, serving, provenance, coverage, watermark, lịch sử, số dòng, register, sync | BLOCKED | Role DB và API tenant |
| ODP có xác thực: backfile, daily, manifest, file thiếu, watermark | BLOCKED | Key ODP |
| Strict policy hiệu lực và export aggregate | BLOCKED | Role DB |
| CPU, RAM, RSS, swap, đĩa, DB, WAL, queue lag, OOM/restart | BLOCKED | SSH |
| AI sidecar, Policy RAG, pgvector | RUNTIME UNVERIFIED | SSH và role DB |
| MCP, Cloudflare Access, Claude Connector | RUNTIME UNVERIFIED | SSH và tài khoản thử. Chưa có lần đăng nhập thật nào được kiểm |
| TSDR | BLOCKED | Key TSDR |
| Backup offsite, bằng chứng restore | RUNTIME UNVERIFIED | SSH và quyền đọc restic |

Không có mục FAILED.

### Kiểm độc lập không cần VPS

| Kết luận | Trạng thái | Scope | Bằng chứng, UTC |
| --- | --- | --- | --- |
| CI của `main` đạt cả năm job | VERIFIED | GitHub Actions trên commit này, không phải runtime | run `52111123240`, hoàn tất 13:17:10, đọc lại 15:49 |
| Ba khối SQL của runbook, và SQL readiness ở hai chế độ `PINNED` và `FOLLOW_ACTIVATION`, chạy được trên schema đầy đủ (114 migration) bằng role chỉ có SELECT. Role đó bị từ chối khi `UPDATE` | VERIFIED | Fixture: PostgreSQL 16.16, pgvector 0.8.7, bảng rỗng. Không đo tải | `psql` trong container tạm, 15:54 |
| Công cụ readiness đánh giá đúng pin và follow-activation trên dữ liệu tổng hợp | VERIFIED | Fixture của repo | `trademark-readiness-test.sh` trong job `build` của run trên |
| Strict chặn publication trong các tình huống có test | VERIFIED | Fixture, bằng chứng test | `StrictTrademarkPublicationIntegrationTest` và `StrictTrademarkBusinessGateOffIntegrationTest`: 28 test, 0 lỗi, 0 bỏ qua. 12:59–13:01 |
| Kiểm Access của MCP server từ chối và nhận đúng theo test | VERIFIED | Fixture, key và certs tạo trong test. Không phải Cloudflare thật | `McpAccessTest`: 9 test, 0 lỗi. 12:59–13:01 |
| `restore.sh` và `restore-drill.sh` phục hồi được dump có GRANT cho role mà máy mới không có | VERIFIED | Fixture, chỉ tình huống này. Không phải restore production | `scripts/vps/restore-test.sh`: PASS. 13:01 |
| Lineage ở revision đã ghim liệt kê 94 phần annual và 334 file daily liên tục | VERIFIED | Chỉ là nội dung bên thứ ba công bố | Mục dưới, 12:58, đọc lại 15:50 |
| Độ đủ của nền so với release chính thức USPTO | BLOCKED | Thiếu key ODP | Chưa có |

### Nền Hugging Face và daily ODP

| Thuộc tính | Giá trị |
| --- | --- |
| Nguồn | Dataset [`illeatmyhat/uspto-trademarks`](https://huggingface.co/datasets/illeatmyhat/uspto-trademarks) của bên thứ ba, công khai |
| Snapshot | revision `8ebca96fccb92622b2892676620a444ede336f57`, sửa lần cuối 2026-12-02 |
| File đã đọc | [`profile/build_lineage.json` tại revision này](https://huggingface.co/datasets/illeatmyhat/uspto-trademarks/blob/8ebca96fccb92622b2892676620a444ede336f57/profile/build_lineage.json), và dataset card |
| Ngày kiểm | 2026-12-27, 12:58 và 15:50 UTC |

**Bên thứ ba công bố:**

- Build `build-20261202-070932`, `annual_cutoff` 2025-12-31, `data_current_through` **2026-11-30** (watermark của nền theo người công bố).
- 428 input: **94 phần annual** (`apc18840407-20251231-01.zip` tới `-94.zip`) và **334 file daily** (`apcYYMMDD.zip`) phủ mọi ngày lịch từ 2026-01-01 tới 2026-11-30.
- Card ghi annual baseline cộng daily replay, bản mới nhất thắng (latest-wins).

**Chưa được USPTO xác nhận.** Báo cáo này không tuyên bố nền đầy đủ: chưa đối chiếu được release annual chính thức có đúng 94 phần không, có file daily phát lại hay thu hồi không, việc parse có đúng không. Cần metadata có xác thực của ODP cho `TRTYRAP` và `TRTDXFAP`.

Theo quy ước tên trong lineage, file daily kế tiếp sẽ là `apc261201.zip` (chưa xác nhận trên ODP). Tính tới 2026-12-27, watermark công bố cách hiện tại 27 ngày.

Ghép với daily: **chưa có đường code nào**. `sync.hf-base` chỉ lưu file daily, không áp vào nền (mục 3). Daily cũng phải xử lý mark rời bộ lọc class/status. Hiện cách duy nhất làm mới nền này là `hf-convert` lại một build mới. Không tải, không import, không activate trong lượt này. Ví dụ trong `catalogs/manifest.yaml` còn ghi build tới 2026-10-31. Version production đang phục vụ chưa biết.

### Strict export

- `LEGACY` là mặc định. `REQUIRE_COMPLETE_CATALOG` bật theo từng project (`trademark.verification`). Chưa project nào bật thì production không áp strict. Trạng thái production: RUNTIME UNVERIFIED.
- Chưa xác nhận bypass nào, không có finding P0.
- **Phân loại: thiếu regression test, không phải bypass.** `WorkspaceExports.markPosted` ("đã đăng" trên Etsy) gọi `lockStrictExportRows` và `Verdict.mayGo()` trước khi đổi trạng thái. Test hiện có của đường này (`WorkspaceExportIntegrationTest`, và `AppImportExportIntegrationTest` qua `/app-api/export/posted`) không bật strict, còn test strict không gọi đường này.
- **PR kiểm thử đề xuất**, độc lập, chỉ thêm test: project bật strict; audit thiếu hoặc cũ thì `BLOCKED`, kể cả khi có override; audit đầy đủ thì `POSTED`; kiểm cả service và `/app-api/export/posted`. Nếu một test cho thấy publication lọt qua, ghi P0 và sửa ở PR riêng.
- Publication và takedown phân loại riêng: `export_scope = 'REMOVE'` là tệp gỡ bài. Dòng xóa nằm trong xuất theo bộ (`WHOLE`, `CHANGED`, `FINDINGS`) thì log không tách được. Log không lưu policy theo từng dòng, chỉ đối chiếu được theo thời điểm đổi setting.

### Ngân sách tài nguyên

Không có số đo nào: mức dùng thực, heap đang dùng, RSS, swap và OOM của production đều **UNKNOWN**. Số dưới đây là **trần cấu hình mặc định** trong [`docker-compose.prod.yml`](../../../docker-compose.prod.yml), `.env` của máy có thể đổi.

| Dịch vụ thường trực | `mem_limit` mặc định | Nằm bên trong trần, không cộng thêm |
| --- | ---: | --- |
| postgres | 4.096 MiB | `shared_buffers` 2 GB; `work_mem` 16 MB cho mỗi thao tác sort hoặc hash; `max_connections` 50 |
| api | 2.048 MiB | Heap tối đa 75% (1.536 MiB). Metaspace, thread và direct buffer nằm ở phần còn lại |
| ai-sidecar (profile `ai`) | 3.072 MiB | Tiến trình Python và model, không có heap JVM |
| mcp (profile `mcp`) | 384 MiB | Heap tối đa 60% (khoảng 230 MiB) |
| **Tổng trần** | **9.600 MiB (9,375 GiB)** | |

Cách đọc: trần container là giới hạn cgroup của cả container. Heap là phần JVM dành cho object, nằm trong trần đó. RSS là bộ nhớ thường trú của một tiến trình; không cộng RSS của các backend PostgreSQL vì `shared_buffers` sẽ bị đếm lặp. Mức dùng thực phải đo (`docker stats`, cgroup, mục A của runbook).

Chưa nằm trong tổng: hệ điều hành, Docker, tunnel, và các job chạy theo lệnh. Trần mặc định của job: 1 GiB cho `admin`, `trademark-import`, `design-measure`, `logo-gallery`, `batch-check`, `health-report`, `backtest`, `policy-diff` và `tsdr-status`; 3 GiB cho `uspto-convert`, `uspto-sync` và `hf-convert`; `uspto-odp-check` **không đặt `mem_limit`**.

[Đề xuất ngân sách](../../architecture/vps-resource-budget.md) ghi một VPS 8 GB thập phân có thể chỉ có khoảng 7.629 MiB. Nếu đúng, tổng trần cao hơn 1.971 MiB. Đó là cấu hình overcommit, chưa phải sự cố đã quan sát. [deploy-vps](../../deploy-vps.md) khuyên PostgreSQL 3g; đề xuất ngân sách dùng 2.048 MiB cho PostgreSQL và 1.920 MiB cho API.

**Follow-up kiểm soát tài nguyên (PR riêng, sau khi có số đo):** operator trả `MemTotal`, `mem_limit` hiệu lực, `docker stats` và lịch sử OOM; chốt trần từng dịch vụ theo ngân sách; đặt `mem_limit` cho `uspto-odp-check`; mỗi lúc chỉ một job nặng trên host. Không đổi cấu hình trong PR này.

### GO/NO-GO

| Hạng mục | Quyết định |
| --- | --- |
| PR tài liệu 02B | GO theo review ngày 2026-12-27, khi CI của PR đạt |
| Operator chạy runbook đã sửa bằng role chỉ đọc đã cấp | GO |
| Kết luận strict đang bảo vệ publication ở production | NO-GO |
| Kết luận catalog production sẵn sàng | NO-GO |
| Activation tự động ghép HF và ODP | NO-GO |
| AI, MCP, Claude với dữ liệu thật | NO-GO |
| Kết luận backup phục hồi được | NO-GO |
| Production readiness | NO-GO |

### Bước kế tiếp

1. Operator chạy runbook mục A tới D và trả aggregate.
2. Chủ tài khoản ODP đọc metadata hai product: đối chiếu 94 phần annual và daily 2026 với manifest chính thức, liệt kê daily từ 2026-12-01.
3. PR kiểm thử riêng cho `markPosted` khi project bật strict.
4. PR kiểm soát tài nguyên sau khi có số đo.
5. Khi biết version đang phục vụ: nếu cũ hơn build HF 2026-12-02 thì lên kế hoạch convert lại ở môi trường cô lập. Activation vẫn cần review riêng.

### Sửa runbook trong lượt này

- Compose production không publish port PostgreSQL. Dùng `exec -T postgres psql` với role chỉ đọc đã cấp, không mở port, không tạo role.
- Ghi rõ `trademark-readiness.sh --compose` dùng tài khoản chủ của ứng dụng, nên không thay được role chỉ đọc.
- Thêm cách chạy SQL readiness bằng role chỉ đọc cho cả `PINNED` và `FOLLOW_ACTIVATION`; mục A in thêm pin catalog.
- Ghi rõ lần ghi database duy nhất: xác thực API key cập nhật `api_key.last_used_at`.
- Thêm `export_scope` vào aggregate export để tách tệp gỡ bài, thời điểm đổi setting strict, và lệnh đọc history deploy.

### Quality gate của PR tài liệu 02B

| Phép kiểm | Kết quả, UTC ngày 2026-12-27 |
| --- | --- |
| `git diff --check` và trình kiểm liên kết Markdown của repo | Đạt: 280 tệp Markdown, 3 tệp SVG, không có liên kết hỏng. 15:57 |
| `bash -n` cho 8 khối Bash của runbook | 0 lỗi cú pháp. 15:54 |
| SQL trên PostgreSQL 16 cô lập bằng role chỉ có SELECT | 3 khối của runbook và SQL readiness (2 chế độ, thường và deep) đạt. 15:54 |
| Tham chiếu nguồn | Tên class, phương thức, giá trị scope và trần RAM đối chiếu với mã tại `25137321` |
| Rà secret trên các dòng thêm mới | Không thấy key, password, token, email, địa chỉ IP hay đường dẫn máy cá nhân. 15:57 |
| `./mvnw -B verify` trên commit gốc, clone sạch, Windows | BUILD SUCCESS, 0 failure, 0 error, 34 skipped. Xong 16:26. Không test nào đọc hai tài liệu này |
| `trademark-readiness-test.sh` trên Windows | Không chạy được: shim `psql` của test là script Bash. CI Linux đã chạy test này |

## Phạm vi bàn giao của PR 02A

Phần từ đây trở xuống là bằng chứng của PR 02A tại base `20f6f56a`, giữ nguyên.

Audit chỉ đọc trên nhánh `docs/pr02-runtime-source-verification`. Base thực tế là `20f6f56a98ba2802765895a00ea97187d75962cf`, đồng thời là merge commit của PR #371. `git merge-base --is-ancestor` trả về 0 sau khi fetch `origin/main`. CI của PR #371 đạt. CI baseline trên chính merge commit đã hoàn tất với kết quả SUCCESS. [PR #371](https://github.com/thanhdatpb/Listing-Guard/pull/371) [CI sau merge](https://github.com/thanhdatpb/Listing-Guard/actions/runs/52092510270)

**PR 02A** bàn giao báo cáo bằng chứng và runbook thu thập chỉ đọc, gồm kiểm tra nguồn công khai, rà soát mã và thử truy vấn trên fixture. **PR 02B** xác minh dữ liệu thực tế và vẫn **BLOCKED**. Không có mục nào được xếp **RUNTIME VERIFIED** trong PR này. Quyết định **GO** chỉ áp dụng cho review và sử dụng runbook đúng phạm vi. Production readiness vẫn **NO-GO**.

## Cách đọc kết quả

| Trạng thái | Ý nghĩa |
| --- | --- |
| SOURCE VERIFIED | Đối chiếu mã tại base, tài liệu nguồn chính thức hoặc phép đọc endpoint công khai. Ghi cụ thể loại bằng chứng. |
| FIXTURE VERIFIED | Lệnh hoặc hành vi được kiểm thử trên dữ liệu tổng hợp cô lập, không dùng để suy ra production. |
| RUNTIME VERIFIED | Đã đối chiếu aggregate thực, có thời điểm, phạm vi, SHA/image và bằng chứng đã làm sạch. Chưa có trong 02A. |
| FAILED | Quan sát được phép kiểm không đạt trong phạm vi đó. |
| UNKNOWN | Chưa có bằng chứng để kết luận giá trị hoặc điều kiện. |
| BLOCKED | Không thể chạy phép kiểm vì thiếu quyền, đường truy cập hoặc bằng chứng cần thiết. |
| RUNTIME UNVERIFIED | Đọc được implementation hoặc quy trình. Hành vi của VPS thật hoặc hệ thống tích hợp chưa được xác nhận. |

Phiên Cloud được cấp quyền repo và phép đọc URL công khai. Không có máy VPS, tài khoản SSH, role DB chỉ đọc, phiên vận hành API tenant hoặc key ODP/TSDR được cấp cho audit này. Không dùng credential từ tệp khác hoặc thử dò kết nối. Giá trị runtime, kể cả vấn đề thiếu dữ liệu, không được suy ra từ Compose, fixture hay tài liệu. [Lệnh operator chỉ đọc](operator-read-only.md)

## 1. Runtime inventory

| Hạng mục | Trạng thái và bằng chứng còn thiếu |
| --- | --- |
| Deployed SHA, tag, digest, service | **BLOCKED**. Cần tag theo container, local image ID, RepoDigest nếu có, OCI revision hoặc bản ghi deploy khớp image. HEAD của checkout không đủ để chứng minh phiên bản chạy. |
| Binding hiệu lực và JVM/PostgreSQL | **BLOCKED**. Cần version DB, giới hạn cgroup và JVM thực chạy, mục cấu hình cho phép, kết quả capabilities/data-versions và setting hiệu lực theo tenant. |
| CPU, RAM, RSS, swap, SSD, volume, DB/index/WAL | **BLOCKED**. 8 GB/160 GB là thông số mục tiêu được cung cấp. Không có số đo hiện tại, số đỉnh hay thời gian dự phòng. |
| Queue, lịch và container restart/OOM | **BLOCKED**. Cần queue depth/lag, reason/status/attempt, lịch chạy thực, restart count và nguồn lịch sử OOM. Trạng thái container hiện tại chỉ mô tả incarnation đó. |

## 2. Catalog evidence

- **SOURCE VERIFIED — schema và công cụ.** V15/V18 lưu version, ngày nguồn, timestamp nhập và provenance của file. V31 là lịch activation, V32 lưu sync run/file, V86 thêm trường register và V105 thêm eligible count nullable. Công cụ `trademark-readiness.sh` đối chiếu activation/pin với runtime quan sát và có chế độ sâu để đếm theo status, thiếu normalized/class và source IDs lặp. **FIXTURE VERIFIED** cho `trademark-readiness-test.sh` trên PostgreSQL cô lập. [V15](../../../api/src/main/resources/db/migration/V15__trademark_catalog.sql) [V18](../../../api/src/main/resources/db/migration/V18__trademark_catalog_source.sql) [V31](../../../api/src/main/resources/db/migration/V31__trademark_catalog_activation.sql) [V32](../../../api/src/main/resources/db/migration/V32__uspto_sync_state.sql) [V86](../../../api/src/main/resources/db/migration/V86__enriched_uspto_bundle.sql) [V105](../../../api/src/main/resources/db/migration/V105__catalog_operations.sql) [SQL chẩn đoán](../../../scripts/vps/trademark-readiness.sql)
- **BLOCKED — DB và scanner thật.** Chưa có version đã nhập, latest activation, effective serving version/generation, source date, watermark liên tục, ngày nhập/kích hoạt, tổng/eligible, REGISTERED/PENDING, register/Nice class, normalized marks thiếu, source IDs lặp hoặc run thất bại. Đối chiếu `/api/v1/capabilities` và `/api/v1/data-versions` trên tenant thường với DB, lặp lại nếu có đổi head. Gắn kết quả với SHA và image. Lịch activation cho biết quyết định kích hoạt, còn HTTP cho biết snapshot runtime. SQL và HTTP cần ghi giờ riêng. [Runbook hiện có](../trademark-readiness/05-vps-verification-runbook.md)
- **UNKNOWN — completeness.** Phân loại provenance thành bản từ release chính thức USPTO, bản Hugging Face được dựng lại từ dữ liệu USPTO và demo hư cấu. Bản thiếu trường hoặc manifest chưa đối chiếu giữ UNKNOWN. Một ngày nguồn, tổng record, checksum nội bộ hay một activation thành công chưa chứng minh file đủ hoặc scanner đang phục vụ đúng scope. Đếm lỗi sync được ghi trong bảng, còn import/activation từ chối trước khi ghi event cần bằng chứng job/log đã làm sạch. [Hợp đồng completeness](../../architecture/trademark-auto-sync-design.md) [Khôi phục import](../trademark-catalog/failed-import-recovery.md)

## 3. Nguồn USPTO

Kiểm tra HTTP công khai ngày 2026-12-27 UTC. Không gửi key hoặc gọi API có dữ liệu tenant.

| Phép kiểm | Kết quả |
| --- | --- |
| ODP công khai | **SOURCE VERIFIED — HTTP vô danh.** Trang ODP API và trang dataset daily trả HTTP 200, nội dung thu được là shell ứng dụng. Endpoint metadata lần lượt cho `TRTDXFAP` (daily) và `TRTYRAP` (annual) trả HTTP 401 khi không gửi key. 401 chỉ cho biết yêu cầu không có thông tin xác thực bị từ chối. Nó không chứng minh dịch vụ nguồn không khả dụng, product trống hay key công ty có lỗi. GET chỉ yêu cầu metadata. [ODP APIs](https://data.uspto.gov/apis) [Trang daily](https://data.uspto.gov/bulkdata/datasets/trtdxfap) |
| ODP auth và giới hạn | **SOURCE VERIFIED — quy ước repo.** `UsptoSyncProperties.Download` dùng `X-API-KEY`, mặc định 3 giây giữa yêu cầu, 5 lần thử và tối đa 15 lượt tải/file theo bộ đếm job. Runbook ghi quy trình tài khoản xác minh, key và các giới hạn ODP đã đọc trước đây. **BLOCKED** cho xác thực key công ty và xác minh quota/quy định hết hạn hoặc tải lại hiện hành bằng quyền được cấp. 401 vô danh không nói gì về chất lượng key công ty. [Hướng dẫn ODP](../../trademark-odp-key.md) |
| Annual và daily | **BLOCKED** cho ngày phát hành, timezone, phần backfile hiện có, cửa sổ lịch sử/backfill, ngày bị thiếu và ngày lịch không có release. Repo nhận ngày từ parser và metadata, có nhánh cảnh báo gap. Một danh mục trả về rỗng hoặc file mới nhất có ngày tương lai/chưa đủ trang đều cần đối soát. Daily là tập thay đổi. Không được dùng làm full replacement. [ADR-079](../../adr/ADR-079-catalog-base-plus-change-lots-and-reverse-matching.md) |
| TSDR | **SOURCE VERIFIED — tài liệu USPTO.** FAQ công khai trả 200, nêu yêu cầu API key, 60 yêu cầu/key/phút; PDF/ZIP có giới hạn riêng 4/key/phút. Đây là lookup trạng thái/tài liệu, không chứng minh độ phủ của daily ODP. **RUNTIME UNVERIFIED** cho credential, header thực, quota, overlay và worker triển khai. [FAQ TSDR](https://tsdr.uspto.gov/faqview) [Kiểm tra trạng thái chính thức](https://www.uspto.gov/trademarks/apply/check-status-view-documents) |
| Nối nền Hugging Face với daily ODP | **UNKNOWN**. Chưa chứng minh cut-off đến transaction, thứ tự, scope class/register/status, semantics update/xóa, không có gap hoặc replay trùng ở vùng giao. `sync.hf-base` có đường tải/lưu, không nhập daily lên nền. Kết quả là **NO-GO automatic activation**. [Hợp đồng completeness](../../architecture/trademark-auto-sync-design.md) |

### Bằng chứng nguồn cần cho PR 02B

| Nhóm | Điều kiện hoàn thành |
| --- | --- |
| ODP access và quota | Đọc metadata có xác thực được cấp quyền cho cả hai product. Ghi UTC, scope, HTTP status và giới hạn quan sát. Không gửi credential. |
| Official backfile coverage | Định danh release chính thức, tổng số phần và các phần bắt buộc, cut-off được nhà phát hành xác nhận. Chỉ kiểm metadata/manifest. Không tải toàn bộ backfile. |
| Daily release, expected manifest và missing files | Đủ các trang metadata trên một thời đoạn cụ thể. Ghi expected release/part, timezone, thời điểm phát và revision. Đối chiếu file thiếu, ngoài retention và ngày có bằng chứng không phát hành riêng biệt. |
| Source watermark và backfill | Chứng minh vị trí/transaction đã phủ liên tục, vùng dữ liệu phục hồi được và giới hạn truy cập. Ngày import, ngày file mới nhất hoặc tổng dòng không cấp watermark. |
| Tương thích HF base | So provenance, phạm vi serial/class/register/status, cut-off và vùng giao HF/ODP. Giải quyết gap, replay và semantics status/xóa trước khi đề xuất activation. |
| TSDR verification | Xác nhận credentialed route được cấp quyền và aggregate worker/overlay, hoặc nêu rõ tích hợp chưa bật. Không gửi hồ sơ mark thật hoặc key. |

## 4. Strict export

**SOURCE VERIFIED — mã nguồn tại base.** Strict áp dụng theo setting project `trademark.verification`. `Batch.block` chạy riêng với business gate, và `Verdict.mayGo` không để override vượt block bắt buộc. Export xác minh lại trước khi trả nội dung. Các đường safe takedown/removal có xử lý riêng nên cần phân biệt với publication. [StrictTrademarkVerification](../../../api/src/main/java/com/thanhdatpb/listingguard/api/workspace/StrictTrademarkVerification.java) [ListingStatusService](../../../api/src/main/java/com/thanhdatpb/listingguard/api/workspace/ListingStatusService.java) [WorkspaceExports](../../../api/src/main/java/com/thanhdatpb/listingguard/api/workspace/WorkspaceExports.java)

| Điều kiện | Block dự kiến từ mã khi strict áp dụng |
| --- | --- |
| `NOT_CONFIGURED`, `WATCHLIST_ONLY`, `UNAVAILABLE` | Lần lượt catalog unavailable, watchlist-only hoặc service unavailable. Worker hoặc context thiếu và pending có thể là nguyên nhân ưu tiên trước. |
| `NO_PLAN`, `INCOMPLETE`, thiếu reason hoặc dấu vết phân tích | Unverified nếu context tồn tại và không rơi vào block ưu tiên trước. |
| `UNCHECKED` | Thiếu audit cho strict là `TRADEMARK_UNCHECKED`. `UNCHECKED` chung đến từ business gate hoặc nhãn hiển thị. Đây không phải một `TrademarkReason`. |
| Catalog hoặc ruleset cũ | Sai catalog trả catalog changed nếu qua các điều kiện trước. Đổi ruleset/context làm key cũ không còn hợp lệ. Profile/template thay đổi có thể trả content changed trước. |
| Content, OCR hoặc design input thay đổi | Đối chiếu input/content, profile/template và picture readings làm audit cũ không current. Scan thiết kế/ảnh không đầy đủ cũng có thể cho evidence không đạt. |
| Admin override | Có hiệu lực với business block phù hợp và đúng content. Không vượt block strict bắt buộc. |

**RUNTIME UNVERIFIED** trên deployed version. SQL chỉ đọc đếm trạng thái audit và `untrademarked_count`/`uncatalogued_count` trên `workspace_export_log`. Log là tổng hợp theo export và không tái tạo policy lịch sử từng dòng. Số đếm dương cần đối chiếu phiên bản, policy khi xuất, treatment của removal và loại export. Số 0 không chứng minh đủ coverage. Không thực hiện export, sửa listing hay đổi audit state để thử. [V60](../../../api/src/main/resources/db/migration/V60__workspace_export.sql) [V61](../../../api/src/main/resources/db/migration/V61__workspace_console_mode.sql) [Ma trận test strict](../trademark-readiness/strict-export-test-matrix.md)

### Theo dõi strict export

**SOURCE VERIFIED — phạm vi đã rà soát.** `StrictTrademarkVerification.Batch.block` tạo block bắt buộc, `ListingStatusService.Verdict.mayGo` xét override, và `WorkspaceExports.export` đánh giá lại các dòng strict sẽ phát hành. `WorkspaceExports.safeTakedown` yêu cầu BULK, dòng thuộc tập removal và thao tác delete được nhận diện. Dòng removal chỉ đi qua mapping xóa theo template. Không phát hiện đường vượt gate mức P0 trong các nhánh công bố đã kiểm tra. Kết luận này không xác nhận mọi path trên VPS.

PR 02B đối chiếu export aggregate với policy tại thời điểm xuất, phân loại publication và takedown riêng. Nếu thấy publication thành công với audit bắt buộc thiếu, cũ hoặc bị override, ghi P0 kèm SHA, class/method, điều kiện tái hiện bằng fixture đã khử nhạy cảm và bằng chứng phân loại runtime. Đề xuất PR sửa riêng với regression test gồm publication phải bị từ chối và safe takedown hợp lệ vẫn xuất được. Các test hiện có bao phủ business gate tắt, catalog đổi giữa preview/export, override và delete-only. [StrictTrademarkPublicationIntegrationTest](../../../api/src/test/java/com/thanhdatpb/listingguard/api/workspace/audit/StrictTrademarkPublicationIntegrationTest.java) [StrictTrademarkBusinessGateOffIntegrationTest](../../../api/src/test/java/com/thanhdatpb/listingguard/api/workspace/audit/StrictTrademarkBusinessGateOffIntegrationTest.java)

## 5. Resource measurements

**BLOCKED** cho heap thực, JVM RSS total, PostgreSQL memory, audit/OCR concurrency dưới tải, peak import, staged files, tăng WAL, kích thước backup và free disk tối thiểu. Không đặt con số sản xuất từ cấu hình template. Khi có quyền, dùng snapshot và telemetry lịch sử đã ghi trong cửa sổ bình thường. Dùng mẫu import đã xảy ra có log tương ứng hoặc đo trên máy tương đương được duyệt. Admission cần dự phòng đồng thời cho candidate, bản phục vụ/rollback, WAL/temporary spill, staging và recovery point. Một suất job nặng theo host là nguyên tắc đề xuất, chưa phải cấu hình triển khai. [Ngân sách VPS đã duyệt](../../architecture/vps-resource-budget.md)

## 6. AI readiness và 7. Lỗ hổng bằng chứng bảo mật

| Hạng mục | Kết quả |
| --- | --- |
| Sidecar và LLM adapters | **RUNTIME UNVERIFIED** cho container, OCR/embedding state, provider quyền/retention, quota và các engine nạp thực tế. Sidecar theo Compose là HTTP nội bộ. Cần xác nhận port không bị publish và health theo engine qua tuyến được phép. [Compose](../../../docker-compose.prod.yml) [Sidecar health implementation](../../../ai-sidecar/app/main.py) |
| Policy RAG / pgvector | **RUNTIME UNVERIFIED** cho extension, corpus theo phạm vi và embedding sizing. Có thể đo extension và size chỉ đọc. Không gọi endpoint phân tích dùng provider để xác nhận khả năng đọc DB. [Truy xuất pgvector](../../../api/src/main/java/com/thanhdatpb/listingguard/api/policy/PgVectorPolicyRetriever.java) |
| MCP, Claude, Cloudflare Access | **RUNTIME UNVERIFIED** cho tuyến riêng, token kiểm thử, issuer/audience/identity, ràng tenant, quyền caller và rate limits của VPS. Thử denial chỉ bằng kế hoạch kiểm thử được phê duyệt và fixture tenant trên môi trường cô lập. Chưa có bằng chứng truy cập ngoài quyền hoặc cổng public bị mở. [Connector runbook](../../claude-connector.md) [MCP AccessFilter](../../../mcp-server/src/main/java/com/thanhdatpb/listingguard/mcp/AccessFilter.java) |
| Authentication, tenant isolation và TSDR | **RUNTIME UNVERIFIED** cho credential scope, data partition, quy tắc revoke, outbound và TSDR worker. Không thu token, không đưa dữ liệu nội bộ sang model. Dùng key/actor fixture riêng cho kiểm thử A/B và tiêu chí phân quyền. [API key filter](../../../api/src/main/java/com/thanhdatpb/listingguard/api/security/ApiKeyFilter.java) [TSDR worker](../../../api/src/main/java/com/thanhdatpb/listingguard/api/trademark/tsdr/TsdrRecheckWorker.java) |

## 8. Backup readiness

**BLOCKED** cho lịch thực chạy, độ mới/kích thước, bản sao offsite và khả năng lấy lại. Repo có đường backup/restore, kiểm thử restore cô lập và rollback catalog. **RUNTIME UNVERIFIED** cho restore drill của artifact vụ việc thật, RPO/RTO, bản tốt đã giữ và việc scanner phục vụ lại đúng phiên bản. Một dump có thể mở TOC hoặc snapshot offsite xuất hiện không thay phép thử restore cô lập. [Backup](../../../deploy/oracle/backup.sh) [Offsite](../../../scripts/vps/offsite-backup.sh) [Restore fixture](../../../scripts/vps/restore-test.sh) [Rollback catalog](../trademark-catalog/catalog-rollback.md)

## 9. GO/NO-GO, blockers và bước kế tiếp

| Hạng mục | Quyết định |
| --- | --- |
| Review báo cáo và thu bằng chứng chỉ đọc | **GO** với operator, role và phạm vi đã được phê duyệt. |
| Catalog activation tự động hoặc ghép HF + ODP | **NO-GO**. Thiếu quyền nguồn, release ledger và watermark tương thích. |
| Xác nhận strict vận hành, re-audit hoặc thay ngân sách VPS | **NO-GO**. Thiếu SHA deployed, scope policy, bằng chứng scanner, export aggregate và số đo đỉnh. Giữ strict như hiện tại. |
| Bật luồng AI/MCP/Hub với dữ liệu thật | **NO-GO** khi chưa có bằng chứng quyền, isolation, provider và ngân sách. |
| Production readiness / diễn tập rollback | **NO-GO** cho kết luận sẵn sàng khi thiếu offsite, restore drill, last-known-good và serving proof. Thu bằng chứng và diễn tập chỉ trong môi trường cô lập được duyệt. |

1. Operator chạy [lệnh chỉ đọc](operator-read-only.md), trả aggregate đã làm sạch kèm UTC, phạm vi và provenance của phép đo.
2. Chủ tài khoản nguồn cung cấp metadata có xác thực của ODP theo một cửa sổ bao phủ nền và vùng giao. Chốt continuity, backfill, checksum và semantics bằng manifest, chưa kích hoạt.
3. So export aggregate với SHA/policy lịch sử. Chạy strict, isolation và restore với fixture ở môi trường đã được phê duyệt nếu cần bằng chứng hành vi.
4. Tách snapshot và peak, chốt ngưỡng admission với vận hành bằng số đo. Đối chiếu tất cả blocker trước khi chuyển PR 03 sang chạy dữ liệu thật.

## Điều kiện hoàn thành PR 02B

Cần bộ kết quả chỉ đọc có UTC, cửa sổ, tenant scope đã ẩn danh và SHA/image, bao gồm toàn bộ năm nhóm trong [runbook operator](operator-read-only.md). Mỗi nhóm cần ghi rõ tình trạng phép đo, nguồn và giới hạn. Đối chiếu DB activation với phiên bản scanner, bằng chứng ODP với manifest, strict với policy lịch sử và bằng chứng restore với artifact thật. Một mục không có quyền giữ BLOCKED. Nếu gặp lệch hoặc nghi vấn P0, ghi FAILED tại đúng phạm vi trước khi quyết định production readiness.

## Kiểm tra tài liệu và fixture

- `trademark-readiness-test.sh` và `pilot-readiness-test.sh` đạt trên môi trường kiểm thử Cloud.
- Bảy khối Bash trong runbook qua `bash -n`. Ba nhóm SQL chạy trong PostgreSQL 16 cô lập. Fixture áp dụng các migration catalog nền có liên quan và bảng workspace tổng hợp tối giản. Kết quả xác nhận cú pháp/đường đọc, không đo tải hoặc bằng chứng production.
- `git diff --check` và trình kiểm tra liên kết repo đạt. Đối chiếu 24 đường dẫn nguồn và 8 tham chiếu phương thức. Không phát hiện mẫu credential trong hai tài liệu. Chỉ thay đổi tài liệu.
