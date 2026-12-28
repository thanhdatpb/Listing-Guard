# Theo dõi và phục hồi đồng bộ catalog

`uspto-sync` dùng lịch hiện có và chỉ chuẩn bị ứng viên. Xem bản đang phục vụ trong **Quản trị → Dữ liệu trademark** hoặc theo [runbook đọc runtime](../runtime-verification/operator-read-only.md). Bản được kích hoạt trong PostgreSQL và bản tiến trình scanner đang dùng cần được đối chiếu riêng, đặc biệt khi có pin hoặc cache.

## Discovery và cổng độ phủ

| Nguồn | Cách xem trước | Bằng chứng còn cần |
| --- | --- | --- |
| USPTO backfile | `./deploy/oracle/uspto-sync.sh --backfile --dry-run` với quyền ODP đã được cấp | Bản phát hành, watermark và danh sách đầy đủ các phần từ nguồn chính thức. |
| USPTO daily | `./deploy/oracle/uspto-sync.sh --dry-run` với quyền ODP đã được cấp | Đối chiếu từng ngày trong kỳ, kể cả ngày được xác nhận không phát hành. Khoảng ngày trống trong listing là tín hiệu cần kiểm tra. |
| Hugging Face monthly | `bash scripts/vps/trademark-setup.sh catalog latest --discover` | Revision, watermark và inventory có hash do dataset công bố. Độ phủ USPTO, tính đầy đủ và khả năng ghép với ODP cần chứng minh độc lập. Lệnh chỉ tải metadata. |

`UsptoSyncJob.downloadBackfile` và `downloadDaily` gộp các lần thấy cùng tên nếu metadata khớp, từ chối metadata xung đột, và giữ tệp đã ghi nhận. Cùng tên với bytes đã lưu nhưng stream nguồn báo hash SHA-256 hoặc kích thước khác cần operator xem xét một revision mới. `UsptoSourceCoverage.verify` đối chiếu watermark, expected inventory và checksum với bytes đã kiểm tra. Xem định dạng manifest và quy trình duyệt nguồn trong [cổng độ phủ nguồn](source-coverage-gate.md). ODP và TSDR thật vẫn chưa được xác minh trong PR này.

## Vòng đời và phục hồi

| Mốc | Bằng chứng và hành vi khi chạy lại |
| --- | --- |
| DOWNLOADED | Các file đã xác thực được ghi vào journal riêng từng tệp. DOWNLOADED đánh dấu hoàn thành bước thu nhận của lượt đó. Các phần còn thiếu cần đối chiếu trước khi chuyển VALIDATED. |
| VALIDATED | Đã kiểm tra nội dung lưu trữ và inventory đã duyệt. Journal ghi source identity, revision, watermark, hash manifest, input digest và số lượt có cùng digest. |
| CONVERTED | JSONL đã được chuyển xong, báo cáo đạt COMPLETE và không có status code chưa ánh xạ làm mất record. Lượt tiếp theo kiểm tra SHA-256 trong journal trước khi dùng lại JSONL. Nếu file mất hoặc sai hash, dựng lại. |
| IMPORTED | `TrademarkCatalogImporter` commit theo transaction và giữ định danh immutable. Nếu dừng giữa commit và cập nhật journal, replay xác nhận cùng bản đã import. |
| ACTIVATED | Admin dùng luồng hiện có với bằng chứng và ghi chú phê duyệt nguồn theo runbook. Phê duyệt nguồn là bước của operator. CLI vẫn áp dụng kiểm tra catalog phía server. Sync và `--force-activate` không chuyển catalog phục vụ. |
| SERVING_VERIFIED | Operator xác nhận version trong scanner đang chạy. Journal của sync xác nhận đến IMPORTED. |

Migration `V121__uspto_sync_checkpoints.sql` mở rộng `uspto_sync_run` của V32 và giữ lịch sử. Lượt đã biết digest được liên kết bằng cùng digest. Các lượt ở giai đoạn discovery chưa có manifest có ID riêng. Khi bắt đầu lần tiếp theo và đã giữ khóa catalog, `UsptoSyncStore.failInterruptedRuns` đổi RUNNING cũ thành FAILED với lý do INTERRUPTED và giữ checkpoint cuối. PostgreSQL giải phóng khóa phiên khi phiên mất. Có thể quay lại image cũ tương thích với V121 và giữ nguyên migration, journal và catalog. Image cũ không ghi checkpoint mới. Chỉ chạy một thế hệ sync trong thời gian rollback để giữ hợp đồng điều phối.

Sau khi môi trường đã được migrate đến V121, operator có thể kiểm tra. Tắt Flyway trong hai lệnh xem để chúng không tự chạy migration.

```bash
docker compose -f docker-compose.prod.yml --profile prod --profile admin run --rm -e SPRING_FLYWAY_ENABLED=false admin catalog sync-status
docker compose -f docker-compose.prod.yml --profile prod --profile admin run --rm -e SPRING_FLYWAY_ENABLED=false admin catalog list
du -sh -- catalogs/raw/uspto-sync
df -h -- catalogs/raw/uspto-sync
```

`sync-status` hiển thị checkpoint mới nhất, thời gian chạy, watermark đã duyệt, bộ đếm retry, tuổi tệp pending cũ nhất, lỗi, candidate, activation và loại job giữ slot. Pending đếm file đã phát hiện trong journal. File nguồn chưa được discovery cần đối chiếu với manifest. `oldest_pending_file_seconds` là thời gian chờ thu nhận file, không phải lag của workspace audit. Khi không có đủ bằng chứng, giá trị là UNKNOWN hoặc NONE_OR_UNKNOWN. `du` nên chạy ngoài giờ cao điểm nếu staging lớn. Dùng báo cáo runtime và queue đang có để đối chiếu serving, re-audit và tài nguyên PostgreSQL.

Khi lỗi tạm thời, chạy lại đúng lệnh theo [runbook tuần](weekly-update-runbook.md). Mỗi lần thử tải đã được ghi trước khi gửi request và giới hạn theo file qua nhiều lượt. Nếu kết nối kết thúc sau khi file đã đổi tên nhưng trước khi journal xác nhận STORED, job có thể tải lại file đó trong ngân sách còn lại. HTTP 401/403 cần kiểm tra quyền, HTTP 429 giãn theo backoff đã giới hạn và lượt lịch kế tiếp. Khi hết ngân sách retry, operator đối chiếu lại file và nguồn rồi nhập file đã kiểm tra bằng luồng ngoại tuyến. ODP tải lại từng file lỗi từ byte đầu. Sync chỉ dọn `.part` của tệp pending sắp tải hoặc đầu ra digest đang dựng. Không dọn hàng loạt file STORED, JSONL đã kiểm tra hoặc catalog có tham chiếu. Làm theo [runbook phục hồi](failed-import-recovery.md) nếu nghi ngờ sai hash hoặc thiếu file. Việc lặp download không làm phát sinh activation.

## Điều phối tài nguyên

`TrademarkCatalogLock` dùng một advisory slot PostgreSQL theo DB. USPTO sync, import CLI, USPTO conversion CLI, policy ingest có embedding, activation/rollback, word counts và catalog preview cùng tham gia. Worker OCR và workspace re-audit kiểm tra slot trước khi claim. Hai worker dùng lần poll hiện có để đợi. Compose VPS bật `LISTING_GUARD_TRADEMARK_HEAVY_SLOT_BACKGROUND_ENABLED` mặc định. Cài đặt ngoài Compose cần bật thuộc tính tương ứng nếu muốn điều phối worker. Lượt sync gặp slot bận ghi BLOCKED và đợi lịch kế tiếp. CLI thủ công trả lỗi để operator lên lịch lại. Mỗi lần claim dùng thêm một kết nối pool. Khi audit/OCR liên tục có việc, slot không đảm bảo công bằng. Theo dõi queue lag trước pilot.

| Cài đặt sync trên Compose | Giá trị mặc định | Giới hạn |
| --- | --- | --- |
| `USPTO_SYNC_MIN_FREE_DISK` | 5 GB | Ngưỡng trống trên filesystem staging, cộng kích thước dự kiến của tệp tải. |
| `USPTO_SYNC_STAGING_RESERVE` | 512 MB | Dư địa trước conversion/import, với kiểm tra đĩa định kỳ khi ghi JSONL. Không phải dự trù peak WAL hoặc quota được Docker giữ sẵn. |
| `USPTO_SYNC_MIN_AVAILABLE_MEMORY` | 0 B | Khi đặt giá trị dương, job kiểm tra free memory do JVM báo. Cần đối chiếu với cgroup và MemAvailable thực tế. |
| `USPTO_SYNC_JOB_TIMEOUT` | 2 giờ | Deadline kiểm tra giữa các bước, trong luồng download/conversion và transaction import. Socket, retry và DB xử lý theo timeout riêng. Thao tác I/O đang chặn có thể vượt deadline trước điểm kiểm tra kế tiếp. |

Wrapper `deploy/oracle/uspto-sync.sh` vẫn kiểm tra đĩa mount catalog và Docker/DB riêng. Chuyển đổi Hugging Face bằng DuckDB chạy ngoài DB, dùng kiểm tra RAM/đĩa và khóa host sẵn có của `trademark-setup.sh`. Operator lên lịch riêng với batch sync/audit/OCR. Backup, TSDR, API tương tác, nhập fixture demo, gọi AI/embedding theo request và tiến trình OCR trực tiếp ngoài worker không dùng slot. Giữ cấu hình memory limit hiện tại. RAM đỉnh, dung lượng staging, WAL, queue lag, luật overlap theo ngân sách host và thời gian backup/restore đều **RUNTIME UNVERIFIED**. Tổng trần cấu hình được báo cáo khoảng 9,4 GiB.

## Handoff PR 05

Sự kiện thay đổi cần tham chiếu previous generation đang phục vụ, candidate generation bất biến của `trademark_catalog_version`, source identity, source revision, watermark và manifest SHA-256. PR 05 cần xác định fingerprint của cặp generation theo nội dung, rồi xác định các serial thay đổi và cặp trạng thái trước/sau, gồm serial mới, biến mất và thay đổi mark/class có ảnh hưởng đến scanner. Giữ dữ liệu theo serial trong artifact đã kiểm tra để đối chiếu, vì bảng scanner gộp theo mark chuẩn hóa. Input digest và tổng số record chỉ hỗ trợ đối chiếu danh tính. Chốt change event ID ổn định theo cặp generation và version của thuật toán diff. Replay ghi cùng ID để loại sự kiện trùng. Đợt activation/rollback là sự kiện thao tác riêng. Endpoint re-audit phải dùng generation thực sự được phục vụ khi cần. PR này chưa tạo sự kiện, chưa dùng changed serials để thu hẹp audit và chưa đổi strict policy.

Đọc [runbook preview thay đổi catalog](catalog-change-preview.md) để chạy comparison PR 05 và kiểm tra checkpoint.
