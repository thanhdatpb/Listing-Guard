# So sánh snapshot và nhật ký thay đổi trademark

PR 05 ghi **preview** giữa hai phiên bản được chỉ định. `catalog compare` dùng khóa catalog và slot job nặng của PR 04. Lệnh tạo và tiếp tục một comparison trong PostgreSQL. Nó không activate catalog và không thêm lịch re-audit. Audit theo thay đổi context vẫn do `AuditTriggers.checkDrift` xử lý. [UsptoSyncJob](../../../api/src/main/java/com/thanhdatpb/listingguard/api/trademark/sync/UsptoSyncJob.java) [CatalogChanges](../../../api/src/main/java/com/thanhdatpb/listingguard/api/trademark/CatalogChanges.java) [AuditTriggers](../../../api/src/main/java/com/thanhdatpb/listingguard/api/workspace/audit/AuditTriggers.java)

## Danh tính và bằng chứng

| Lớp | Danh tính và giới hạn |
| --- | --- |
| XML nguồn | Converter chọn giao dịch mới nhất cho serial USPTO tám chữ số. Nó loại status không được giữ, mark rỗng, drawing hoặc class ngoài bộ lọc. JSONL hiện có mark, status, Nice class và serial. |
| Hugging Face | Converter cũng dùng serial và lọc dữ liệu dựng lại. Nguồn, lineage và coverage có hợp đồng riêng. HF dùng [hợp đồng riêng](hf-snapshot-comparison.md) cho cặp cùng nguồn. Ghép cặp với XML bị chặn. |
| Import | `CatalogImport` tạo `uspto:<serial>` và chuẩn hóa mark. `TrademarkCatalogImporter` gộp theo mark chuẩn hóa để phục vụ scanner, chọn status ưu tiên và hợp nhất class. `source_ids` của entry đã gộp không giữ status hay class riêng từng serial. ID entry là ID nội bộ của từng version. |
| Preview | V122 giữ projection lọc theo serial từ staging trước khi gộp. Namespace `USPTO_XML` gắn với evidence đã duyệt. Phiên bản thiếu projection đã duyệt sẽ trả BLOCKED. V126 thêm evidence HF vào cùng projection V122. |

Registration number, goods/services và owner không xuất hiện trong JSONL XML đang nhập, nên chưa có tín hiệu so sánh cho chúng. Bảng lưu `register` như loại sổ khi record cung cấp trường này. Nó không dùng trường đó làm registration number. Metadata khác thay đổi thì preview ghi tên trường. Trên đường XML hiện tại, converter thường không xuất drawing hoặc register. Việc không thấy serial trong projection có thể do rời snapshot hoặc không còn qua bộ lọc. PR 05 chỉ ghi `REMOVED_FROM_SNAPSHOT`. Không suy ra tình trạng pháp lý, tác nhân loại bỏ, hay chuyển trạng thái REGISTERED → DEAD từ việc vắng mặt. PENDING → REGISTERED được ghi khi cả hai trạng thái xuất hiện trong projection. [XML converter](../../../trademark-scanner/src/main/java/com/thanhdatpb/listingguard/trademark/catalog/uspto/UsptoCatalogConverter.java) [HF converter](../../../hf-convert/src/main/java/com/thanhdatpb/listingguard/hfconvert/HfCatalogConverter.java) [CatalogImport](../../../trademark-scanner/src/main/java/com/thanhdatpb/listingguard/trademark/catalog/load/CatalogImport.java) [Importer](../../../api/src/main/java/com/thanhdatpb/listingguard/api/trademark/TrademarkCatalogImporter.java)

## Điều kiện và trạng thái so sánh

- Cả hai generation cần snapshot đã capture đầy đủ. Serial sai hoặc trùng làm projection không đủ điều kiện. Việc nhóm mark của scanner vẫn theo logic nhập hiện có.
- Namespace, normalization, pack và scope xử lý phải khớp. Scope bao gồm nguồn và product, map status, toàn bộ bộ lọc, identity normalization, fingerprint ruleset và tùy chọn parser.
- Candidate phải giữ nguyên backfile và chuỗi ngày đã duyệt đến hết watermark trước, gồm ngày đã xác nhận không có file. Hash prefix tính từ tên file và checksum theo thứ tự ngày. Comparison bị chặn khi đảo watermark, thay base, sửa lịch sử nguồn hoặc thiếu evidence. Revision và SHA-256 manifest được lưu riêng. Chúng không tự xác thực nguồn USPTO.
- Candidate đã import và snapshot đã capture mới là bằng chứng chuẩn bị. `COMPLETE` nghĩa là đã commit hết kết quả comparison. Nó chưa xác nhận activation hay serving. CLI ghi activation PostgreSQL quan sát lúc hoàn tất và đối chiếu cả tên version lẫn generation ID với head hiện tại. `DB_ROLLBACK_MISMATCH` chỉ ra head hiện tại là một thao tác rollback khác generation đích. CLI báo `serving_verification=NOT_OBSERVED`. Kiểm tra scanner thực tế trong chẩn đoán catalog của API. Khi DB activation khác scanner đang phục vụ, tiếp tục giữ preview và xử lý mismatch theo runbook. Trường consumption luôn là `PREVIEW_ONLY` trong PR 05.
- Lệnh dừng dưới trạng thái `CHECKPOINTED` khi hết ngân sách lô hoặc thời gian. Lỗi trả `FAILED` và giữ cursor đã commit. Nếu worker dừng giữa giao dịch, lô và cursor cùng rollback. Cặp đã `COMPLETE` có thể replay và trả lại kết quả cũ. Nếu retention xóa một generation khi comparison còn dở, lượt kế tiếp sẽ BLOCKED. Nếu một bản lưu thay thế có cùng version nhưng generation/evidence khác sau khi đã commit lô, lượt sau sẽ BLOCKED với `GENERATION_REPLACED`. Catalog mới có version khác dùng comparison riêng.

[Coverage validator](../../../api/src/main/java/com/thanhdatpb/listingguard/api/trademark/sync/UsptoSourceCoverage.java) [Cổng đầy đủ nguồn](source-coverage-gate.md) [Runbook kiểm tra lại](re-audit-verification.md) [Activation log](../../../api/src/main/java/com/thanhdatpb/listingguard/api/trademark/CatalogActivations.java) [Runtime serving](../../../api/src/main/java/com/thanhdatpb/listingguard/api/trademark/TrademarkCatalogRuntime.java)

## Sử dụng CLI

Operator dùng profile admin với V122, và chọn chính xác hai tên version từ `catalog list`. Không dùng CLI này để thử một nguồn hay activate catalog thật khi chưa duyệt.

```bash
docker compose -f docker-compose.prod.yml --profile prod --profile admin run --rm admin catalog compare "$PREVIOUS_VERSION" "$CANDIDATE_VERSION" --max-batches=100
docker compose -f docker-compose.prod.yml --profile prod --profile admin run --rm -e SPRING_FLYWAY_ENABLED=false admin catalog compare-status "$PREVIOUS_VERSION" "$CANDIDATE_VERSION"
```

Status có version, provenance và watermark, trạng thái, lý do, cursor, số lượt, thời gian từ lúc tạo, thời gian làm việc, đếm mới/đổi/vắng mặt, chuyển trạng thái và số event trùng được chặn. Lệnh chạy lặp với cùng cặp để tiếp tục. Các lệnh từ chối khi slot nặng hoặc khóa catalog đang bận. Status chỉ in tổng hợp và evidence generation, không in marks, payload nguồn hay nội dung listing.

## PostgreSQL và phục hồi

`trademark_catalog_snapshot` giữ proof của catalog và `trademark_catalog_snapshot_record` lưu một tuple nhỏ mỗi serial đủ điều kiện. Capture tham gia giao dịch import và bị rollback nếu import lỗi. Không suy diễn dữ liệu trước V122 từ `source_ids`. Ngừng dùng comparator khi rollback ứng dụng, giữ migration và lịch sử. Importer cũ bỏ qua các bảng mới.

`trademark_catalog_comparison` có khóa duy nhất theo cặp version có hướng và schema version. `trademark_catalog_change_preview` có khóa theo comparison và serial. Event ID SHA-256 lấy từ schema, hai version và serial. Mỗi event giữ loại thay đổi, tên các trường, hai fingerprint, evidence trước/sau nếu có và timestamp. Source, watermark, activation DB và completeness được nối qua comparison. Dữ liệu không chứa raw XML, goods/services, owner hay listing.

Mỗi lô lấy tối đa 1.000 khóa theo thứ tự serial từ hai index `(catalog_id, serial)`, hợp khóa rồi lấy evidence qua point lookup trong cùng SQL. Hai truy vấn ghi làm event và checkpoint bền trong cùng giao dịch ngắn, cùng cập nhật tổng hợp chuyển trạng thái. CLI chạy tối đa 100 lô mỗi lần theo mặc định, configurable tới 1.000, với ngân sách 10 phút và timeout giao dịch lô 30 giây. Scanner tiếp tục đọc bảng phục vụ hiện có. Khóa catalog ngăn sync/activation/retention quản lý đè lên cặp đang đọc.

Migration tạo bốn bảng trống cùng các index do khóa sinh ra. Nó không quét lịch sử import. Tốn thêm một dòng projection mỗi serial giữ lại, cộng index, WAL và một dòng preview mỗi serial đổi. Projection được thu hồi theo retention catalog. Lịch sử event độc lập với retention và cần ngân sách đĩa do operator quản lý. Đo peak WAL, kích thước, RSS, disk headroom và độ trễ scanner trên môi trường được phép trước khi dùng dữ liệu thật. Limit bộ nhớ production giữ nguyên. [Migration V122](../../../api/src/main/resources/db/migration/V122__catalog_change_preview.sql) [Khóa PR 04](auto-sync-recovery.md)

## Kết quả fixture trên Cloud

Lượt PostgreSQL 16.16 trong Testcontainers so 5.001 serial và ghi 5.001 event thay đổi. Tổng thời gian query diff theo lô là 1.072 ms. Lượt resume sau checkpoint mất 1.038 ms tính theo đồng hồ thực. Tổng kích thước tuple event đo bằng `pg_column_size` là 3.040.608 byte, chưa tính index, WAL, projection hoặc dung lượng tạm. Fixture xác minh thứ tự cursor, event duy nhất, rollback giao dịch khi checkpoint lỗi và tiếp tục sau restart mô phỏng. Bộ kiểm thử không đo peak RAM, temp spill hoặc hiệu năng catalog một triệu serial. Các số trên chỉ đại diện workload tổng hợp trong Cloud.

## Handoff PR 06

PR 06 dùng ID sự kiện ổn định, cặp generation, danh tính nguồn/serial, normalized mark, class và status cũ/mới. Metadata thay đổi dùng để mở rộng phạm vi đối chứng, không tự gán mức rủi ro. Alias không có trong projection, cần giải quyết từ cấu hình và evidence của scanner. Consumer cần chứng minh completion, coverage và generation mà các API thực sự đang phục vụ trước khi cấp quyền tiêu thụ. Khi rollback, giữ lịch sử preview, xác nhận generation sau rollback và tính lại kế hoạch theo head hiện tại.

Dùng cả hai mark cho exact và phrase, token và dạng joined/split. Misspelling và phonetic cần đối chứng riêng với fuzzy index và sound-alike. Famous brands có lớp word/alias riêng. Design printed text cần nguồn design/OCR được phép. Product/class dùng cả class cũ và mới cùng context thực tế. Nếu phép tìm ngược chưa chứng minh độ phủ, dùng full audit làm đối chứng hoặc fallback. Kiểm tra tenant/account theo listing thật trước khi enqueue. PR 06 cần chạy shadow với full audit, mục tiêu candidate recall ≥99,5%, không bỏ sót critical HIGH trên fixture, không lặp alert, không lọt tenant khác và không bypass strict gate. Đây là mục tiêu nghiệm thu. [Thiết kế shadow](../../architecture/incremental-monitoring-design.md)

| Quyết định | Trạng thái |
| --- | --- |
| Preview tổng hợp và replay trên fixture | GO khi các fixture và CI qua |
| Suy luận pháp lý từ removal hoặc so sánh HF với XML | NO-GO |
| Tiêu thụ tự động, chạy incremental production hoặc activate catalog | NO-GO cho đến khi có xác minh runtime, bằng chứng nguồn và shadow PR 06 |
