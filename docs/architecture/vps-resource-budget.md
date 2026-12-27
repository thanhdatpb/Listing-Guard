# Ngân sách VPS 8 GB RAM và SSD 160 GB

## Hiện trạng từ cấu hình

`docker-compose.prod.yml` đặt mặc định PostgreSQL 4g, API 2g và tỉ lệ heap Java theo cgroup. Profile tùy chọn AI sidecar 3g, MCP 384m. `uspto-sync`, `uspto-convert`, `hf-convert` có mặc định 3g mỗi job, TSDR và nhóm job admin 1g. Giới hạn cgroup không phải số đo RSS. Tổng trần mặc định của PostgreSQL + API + AI là 9g trước OS, MCP, backup hoặc import. `UsptoSyncJob` kiểm tra disk theo cấu hình và `deploy/oracle/uspto-sync.sh` có khóa host và kiểm tra dung lượng. [docker-compose.prod.yml](../../docker-compose.prod.yml) [UsptoSyncJob.java](../../api/src/main/java/com/thanhdatpb/listingguard/api/trademark/sync/UsptoSyncJob.java) [uspto-sync.sh](../../deploy/oracle/uspto-sync.sh)

ADR-133 ghi phép đo OCR nhẹ và đường Tesseract theo cấu hình. Phải đo lại cùng catalog, queue và traffic trên VPS mục tiêu. OCR local, embedding ảnh và model ngôn ngữ có chi phí khác nhau. [ADR-133](../adr/ADR-133-reading-the-text-of-designs-on-an-8-gb-server.md)

## Kịch bản ngân sách RAM đề xuất

**PROPOSED, RUNTIME UNVERIFIED.** Đơn vị MiB. Số bên dưới là trần thí nghiệm. Lấy `MemTotal` thực tế làm giới hạn. VPS quảng cáo 8 GB thập phân có thể chỉ tương đương khoảng 7.629 MiB trước overhead máy ảo.

| Thành phần | API + import có kiểm soát | API + OCR nhẹ |
| --- | ---: | ---: |
| OS, Docker, tunnel và phần đệm cho tiến trình khác | 1.024 | 1.024 |
| PostgreSQL, gồm cache và các truy vấn đồng thời | 2.048 | 2.048 |
| API, heap + native + threads | 1.920 | 1.920 |
| MCP tùy chọn | 384 | 384 |
| Một worker chuyển đổi/sync hoặc restore | 2.048 | 0 |
| AI sidecar OCR nhẹ nếu cần | 0 | 1.024 |
| Tổng dự kiến | 7.424 | 6.400 |

Nếu worker hoặc API không đạt ở trần thí nghiệm, dời convert/HF build sang môi trường được phê duyệt rồi dùng đường import/restore đã có. Có thể mở cửa sổ bảo trì theo phương án đã đo khi cần cập nhật trên cùng VPS. Profile model ảnh nặng cần số liệu riêng. LLM từ xa có quota, timeout và chế độ suy giảm riêng. Tắt tùy chọn ít ưu tiên trước khi làm suy giảm PostgreSQL và API.

Điều phối mỗi lần một tác vụ nặng, gồm import/convert, backup cục bộ, build sidecar nặng và tạo index lớn. Khóa catalog chỉ bảo vệ tính nhất quán catalog. Lịch host hoặc admission chung cần bảo vệ RAM/I/O khỏi tác vụ khác. Giới hạn số kết nối và query song song, đo `shared_buffers`, tổng tiêu thụ `work_mem` theo node/query đồng thời, pool API, memory settings của DuckDB, heap/non-heap của Java và cache hệ điều hành. Đặt timeouts truy vấn và theo dõi pg spill/temp để giới hạn burst. Đừng dùng swap làm ngân sách ổn định.

## Dung lượng và điều kiện admission

160 GB thập phân xấp xỉ 149 GiB trước filesystem và phần hệ thống. Đo riêng filesystem chứa volume và filesystem chứa dữ liệu nhập. Cần chỗ cho bản đang phục vụ + phiên bản rollback giữ lại, index cũ và ứng viên, WAL phát sinh, staging archive/JSONL, temp PostgreSQL/DuckDB, ảnh/logs, tệp restore tạm và phần OS/container. Nếu đã trừ một thành phần trong số free bytes thì chỉ cộng mức tăng còn lại. Đặt mức dự phòng từ peak thực đo khi chạy candidate/rollback/backup, không dựa vào kích thước file nén hay record count.

- Trước khi load hoặc activate, chụp `df`, kích cỡ quan hệ/index, WAL, kích thước image/volume và dự báo peak đã đo. Yêu cầu đủ cho hoàn tất và quay lui. Thiếu dung lượng chặn job và giữ phiên bản đang phục vụ.
- Giữ bản last-known-good và recovery point ngoài VPS. Xóa stage lỗi hoặc bản cũ qua quy trình retention có thể kiểm toán. Dữ liệu còn dùng bởi active/pinned/rollback hoặc audit retention phải được giữ theo chính sách. Đo khôi phục thực tế, với kịch bản ổ gần đầy và backup lỗi. [Runbook rollback](../operations/trademark-catalog/catalog-rollback.md)
- Ngưỡng cảnh báo freshness lấy từ lịch nguồn đã quan sát và SLA người vận hành chốt. Ghi tuổi của ngày nguồn, ngày nhập, lần sync thành công và version thật phục vụ thành số liệu riêng. Không dùng freshness alert tự động làm thay đổi risk hoặc authentication. [CatalogHealth.java](../../api/src/main/java/com/thanhdatpb/listingguard/api/trademark/CatalogHealth.java)

## Checklist đo trước pilot

Trên máy tương đương, đo idle, traffic API/MCP điển hình, queue dồn, OCR nhẹ, sync/import, refresh catalog và rollback. Ghi p95/p99 cùng error rate, DB CPU và I/O, memory.current/peak, OOM/restart, khóa DB và độ trễ chờ, WAL peak và tuổi audit backlog. Đo thời gian đổi version và thời gian quay lui có bằng chứng. Thử mất worker, bị giới hạn bộ nhớ/đĩa và replay lần sync. So hai profile có và không có job. Qua các ngưỡng tải/SLA do vận hành chốt, đồng thời bảo toàn cổng strict khi thiếu catalog và khi worker chậm. Nếu chưa có số đo, không coi bảng ngân sách là chứng nhận VPS sẵn sàng.

## Điều phối tài nguyên — PROPOSED

Dùng cron host và scheduler ứng dụng hiện có để đánh thức chủ lịch duy nhất. Dùng PostgreSQL giữ admission theo host, hàng đợi theo loại job, trạng thái, lease có heartbeat và số lần thử. `AuditStore.claim` bảo vệ claim audit và `TrademarkCatalogLock` bảo vệ ghi catalog. Đề xuất thêm một suất nặng theo host qua admission PostgreSQL. Claim suất và job cùng giao dịch khi có thể. Sau restart, kiểm tra lease, fencing token, tiến trình và checkpoint trước khi nhận lại suất. Không giữ transaction hoặc kết nối trong lúc tải mạng hoặc chờ model. [AuditStore.java](../../api/src/main/java/com/thanhdatpb/listingguard/api/workspace/audit/AuditStore.java) [TrademarkCatalogLock.java](../../api/src/main/java/com/thanhdatpb/listingguard/api/trademark/TrademarkCatalogLock.java) [crontab.example](../../deploy/oracle/crontab.example)

| Loại job | Concurrency, timeout và backpressure | Retry và phục hồi |
| --- | --- | --- |
| Interactive API | Ưu tiên connection pool riêng phần dung lượng, giới hạn theo tenant và toàn host, deadline request/DB. Khi đầy trả 429/503 kèm `Retry-After` nếu thích hợp. | Client chỉ thử lại yêu cầu idempotent với backoff. Job dài trả ID nếu contract hỗ trợ. |
| Catalog download | Bắt đầu một stream theo nguồn, giới hạn byte, thời gian connect/read và thời gian cả lượt. Dừng khi disk thiếu hoặc quota nguồn cạn. | Dùng retry có giới hạn và tôn trọng quota/Retry-After. Sau restart xác minh lại tệp hoàn chỉnh, thu hồi tệp tải dở theo chính sách. |
| Catalog conversion | Chiếm suất nặng duy nhất, đặt cgroup/heap/temp quota và deadline stage. | Chỉ retry lỗi tạm thời. Phục hồi theo manifest và stage, cô lập lỗi parser hoặc schema. |
| Catalog import | Chiếm cùng suất nặng, đặt DB connection/statement/lock timeout và đo WAL. Kiểm tra cả chỗ quay lui. | Tiếp tục hoặc dựng lại ứng viên staging theo định danh bất biến. Reconcile commit chưa ACK. |
| Catalog activation | Một writer catalog, lock timeout ngắn. Nếu đổi index/nạp snapshot nặng cần suất nặng, có deadline canary riêng. | Đọc head và runtime trước khi phát lại. Nếu đã activate mà canary lỗi, suspend rollout, đối soát hoặc rollback. |
| Listing re-audit | Bắt đầu một worker mỗi host, dùng batch có giới hạn và ưu tiên theo tenant/project để tránh starvation. Giảm hoặc tạm dừng audit nền khi API bão hòa. | Lấy lại lease đã hết và tránh commit worker cũ bằng fencing. Giữ cursor/batch và giới hạn retry. |
| OCR | Một slot nhẹ thử nghiệm, giới hạn bytes/pixels/thời gian. OCR nặng dùng suất nặng sau khi đo. | Trả trạng thái OCR thiếu khi quá hạn. Deferred retry khi còn quota và revision vẫn khớp. |
| Embedding | Một worker ưu tiên thấp, giới hạn batch/token, input, concurrency và request timeout. Tạm dừng khi chạy job nặng. | Backoff hữu hạn, lưu version và checkpoint corpus. Deduplicate theo content digest và model version. |
| Backup | Dùng suất nặng cùng conversion/import. Đặt lịch lệch sync, giới hạn thời gian và I/O theo benchmark. | Xác minh artifact, checksum và đích ngoài VPS. Tiếp tục ở lịch sau hoặc phục hồi từ bản có restore drill đạt. |

Các con số concurrency trong bảng là **PROPOSED**. Chốt deadline, số lần thử theo loại lỗi, giới hạn queue, ngưỡng CPU/RSS/disk và ngân sách DB bằng PR 02. Đề xuất backoff có jitter, giới hạn tổng thời gian retry và chuyển job hết lượt sang trạng thái cần xử lý. Lỗi quyền, schema, coverage, checksum, head không khớp và hết dung lượng cần phân loại riêng. Chỉ tiếp tục khi điều kiện gây lỗi đã được xử lý. Không thêm Redis, Kafka, Kubernetes hoặc service mới để điều phối.

## Quan sát và phục hồi

Tên dưới đây là hợp đồng tín hiệu **PROPOSED**. Dùng health hiện có khi phù hợp, ghi log có run ID và mã lỗi. Dùng số liệu tổng hợp và nhãn cardinality thấp. Version cụ thể, tenant ID hoặc event ID chỉ xuất hiện trong chẩn đoán có quyền khi cần. Giá trị không đo được ghi UNKNOWN. SLO và ngưỡng cảnh báo chốt sau baseline.

| Tín hiệu | Định nghĩa và cách xử lý khi xấu |
| --- | --- |
| Source freshness và missing source files | Tuổi watermark đã phủ, số release/part thiếu hoặc chưa xác minh. Nếu nguồn lỗi, thiếu tệp hoặc lệch digest, giữ catalog tốt, đối soát ledger và phát lại bước lỗi. |
| Serving version, last successful sync và activation failures | Tách head DB, pin dự kiến và version/generation scanner báo. Thời điểm sync thành công lấy từ `SERVING_VERIFIED` cho catalog update. Lượt tải hợp lệ ghi thời gian tải riêng. Đếm lỗi activation và lỗi canary theo mã. Head khác version phục vụ thì giữ rollout, kiểm tra runtime và rollback khi cần. |
| Queue lag, retry count và audit throughput | Tuổi job đủ điều kiện lâu nhất, số lượt thử theo loại lỗi, listing hoàn tất/phút theo outcome. Lease hết áp dụng recovery. Nếu backlog hoặc I/O tăng, ưu tiên API, giới hạn batch và OCR/embedding. |
| Alert deduplication | Đếm cảnh báo định gửi, đã gửi và bị khử trùng, theo delivery channel. Với replay, đối soát alert/outbox ID trước khi gửi lại. |
| AI token consumption | Input/output token và request theo route/provider/model, hiệu lực quota và abstention. Khi vượt ngân sách, trả kết quả xác định có trạng thái AI phù hợp. |
| Disk headroom và memory pressure | Chỗ trống còn lại sau peak ước tính, memory.current/events, OOM, swap và I/O. Dừng thu nhận job nặng, giải phóng stage đã hết retention, kiểm tra lại bản rollback trước khi tiếp tục. |
| Backup and restore readiness | Tuổi recovery point đã kiểm checksum, trạng thái bản sao ngoài VPS và lần restore drill thành công. Ghi RPO/RTO đã đo. Khi backup lỗi hoặc chưa thử restore, dừng rollout và diễn tập trên môi trường cô lập được phép. |

Phục hồi theo thứ tự giữ bản đang phục vụ → dừng admit job liên quan → xem catalog runtime/head, lease, run ID và số liệu → sửa nguyên nhân → resume từ checkpoint đã commit → xác minh serving và full audit nếu cần. Nếu chưa phục hồi được, giữ strict fail closed. Dùng runbook sẵn có cho bước vận hành được cấp quyền. [Khắc phục import](../operations/trademark-catalog/failed-import-recovery.md) [Rollback catalog](../operations/trademark-catalog/catalog-rollback.md) [Kiểm tra re-audit](../operations/trademark-catalog/re-audit-verification.md) [backup.sh](../../deploy/oracle/backup.sh) [restore.sh](../../deploy/oracle/restore.sh)
