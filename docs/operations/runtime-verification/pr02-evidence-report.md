# PR 02A — Bằng chứng runtime, nguồn USPTO và điều kiện vận hành

Audit chỉ đọc trên nhánh `docs/pr02-runtime-source-verification`. Base thực tế là `20f6f56a98ba2802765895a00ea97187d75962cf`, đồng thời là merge commit của PR #371. `git merge-base --is-ancestor` trả về 0 sau khi fetch `origin/main`. CI của PR #371 đạt. CI baseline trên chính merge commit đã hoàn tất với kết quả SUCCESS. [PR #371](https://github.com/thanhdatpb/Listing-Guard/pull/371) [CI sau merge](https://github.com/thanhdatpb/Listing-Guard/actions/runs/52092510270)

## Phạm vi bàn giao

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
