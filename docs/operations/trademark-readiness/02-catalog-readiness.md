# Kiểm kê catalog và cấu hình

## Lược đồ và chất lượng dữ liệu

| Câu hỏi | Kết luận từ migration và mã |
| --- | --- |
| Metadata và version | V15 `trademark_catalog_version` có PK số, khóa duy nhất `version`. Import tạo tên từ label và digest đầu vào. V16 thay identity ruleset nhập bằng `pack_id`, `normalization_version`, `normalization_hash`. |
| Dòng và trạng thái | `trademark_entry.catalog_version_id` tham chiếu version. `normalized` khóa duy nhất trong version, khác `display`. Nice là `smallint[]`. `status` là REGISTERED/PENDING/EXPIRED/CANCELLED với CHECK và NOT NULL. Một entry gộp lấy trạng thái theo thứ tự enum. Đếm entry không tương đương đếm đơn/đăng ký. |
| Hàng hóa/dịch vụ | Entry mang các số Nice. Catalog quét cơ sở không chứa mô tả hàng hóa/dịch vụ, owner hay ngày trạng thái từng hồ sơ. V86 lưu riêng mô tả đã khử trùng lặp trong `tm_goods_text` và liên kết từ `tm_goods` qua bộ `bundle_id, serial_no, nice_class, text_sha256`. Độ phủ G&S của bản đang phục vụ là UNKNOWN. |
| Active/inactive | Toàn bộ entry của version được chọn theo version ID. Không có cờ active cấp entry. Converter/sync và manifest lọc trạng thái khi tạo/nạp bản. Truy vấn scanner legacy không dùng status để bỏ bản ghi hết hiệu lực nếu manifest đã cho chúng vào. Báo cáo đếm REGISTERED/PENDING có mark và class theo định nghĩa hoạt động của audit, không đồng nhất với số ứng viên thực tế của mọi ruleset. |
| Trùng lặp | UNIQUE ngăn 2 entry cùng normalized trong một version. `source_ids` là `text[]`, được dedupe trong nhóm normalized và có prefix cho nguồn nhiều tệp. Không có UNIQUE toàn version trên từng ID trong mảng. Một ID có thể lặp qua nhiều normalized entries. Các bản khác nhau có thể giữ cùng mark/serial. |
| Provenance | V18 `trademark_catalog_source` lưu từng nguồn với key, tên, URL, license, `source_date`, SHA. Metadata version cũng có tổng hợp và thời điểm `imported_at` riêng. `source_date` là ngày khai báo, chưa xác nhận chuỗi ngày hoặc thời điểm xuất bản từ USPTO. |
| Cập nhật/xóa | Trigger chặn UPDATE version/entry/source. Import thay đổi tạo version mới. Retention sync và công cụ admin có thể xóa các version/entry đủ điều kiện. Source xóa theo FK. Active log V31 append-only, FK về NULL khi version bị xóa. Rollback thêm event mới. TSDR overlay độc lập. Không sửa kho quét. |
| Bằng chứng hoàn tất | Importer từ chối khi không còn record sau lọc, ghi trong một transaction, đối chiếu count thực ghi và metadata. V32 `uspto_sync_run` có trạng thái/thời gian/kết quả. `uspto_sync_file` là kho trạng thái tệp đã biết. Không có attestation chung cho toàn bộ nguồn và phạm vi của mọi bản pin. |
| Bản trống hoặc thiếu | Manual import được validate theo manifest, không bắt buộc chứng nhận đủ tệp/mốc. Runtime/activation có thể chấp nhận bản có metadata hợp normalization dù zero rows hoặc thiếu do nguồn/ngoài importer. Một bản chuyển đổi không strict có thể được nạp theo manifest. Một lỗi giữa transaction của importer thường rollback cả ba loại dòng. |
| Demo/mẫu/thật | `TrademarkProperties.isDemo` kiểm prefix `demo-`. Activation từ chối demo. Demo workspace có bản riêng theo tenant. Label không theo prefix hoặc có nguồn tự khai không chứng minh USPTO thật. Việc có dữ liệu thật phải dựa vào provenance và đối chiếu upstream. |

Bằng chứng schema tại [V15](../../../api/src/main/resources/db/migration/V15__trademark_catalog.sql), [V16](../../../api/src/main/resources/db/migration/V16__trademark_catalog_normalization_identity.sql), [V18](../../../api/src/main/resources/db/migration/V18__trademark_catalog_source.sql), [V31](../../../api/src/main/resources/db/migration/V31__trademark_catalog_activation.sql), [V32](../../../api/src/main/resources/db/migration/V32__uspto_sync_state.sql) và [V86](../../../api/src/main/resources/db/migration/V86__enriched_uspto_bundle.sql). [Importer](../../../api/src/main/java/com/thanhdatpb/listingguard/api/trademark/TrademarkCatalogImporter.java) kiểm công thức `read = filtered + merged + loaded` theo cách tính các trường.

### Bundle làm giàu

`tm_data_bundle` giữ version riêng, chuỗi `catalog_version`, ngày tạo, ngày nạp và digest manifest. `tm_data_bundle_source` giữ revision, ngày lấy và checksum theo nguồn. `tm_serial_meta` giữ từng serial theo bundle, cùng normalized, drawing code, register và các đếm hỗ trợ. `tm_text_stats`, `tm_owner_stats`, `tm_owner`, `tm_disclaimer` và V87 `famous_entity` là các bảng bổ trợ. `tm_serial_meta` không lưu raw USPTO status code hay ngày thay đổi trạng thái. Trạng thái dùng trong catalog cơ sở vẫn nằm ở `trademark_entry.status`. `DataBundleImporter` nạp bundle riêng. `TrademarkCatalogRuntime.activeBundle` lấy bundle pin nếu có, hoặc bundle mới nhất cho catalog đang chạy. Đây là đường dữ liệu riêng của scorer shadow và Mark Intelligence. Tool chỉ kiểm kê catalog cơ sở, không truy vấn owner hoặc nội dung mô tả trong bundle. [V86](../../../api/src/main/resources/db/migration/V86__enriched_uspto_bundle.sql), [V87](../../../api/src/main/resources/db/migration/V87__famous_entity_bundle.sql), [import bundle](../../../api/src/main/java/com/thanhdatpb/listingguard/api/trademark/DataBundleImporter.java)

## Cấu hình hiệu lực

| Biến | Binding và mặc định | Mẫu pilot |
| --- | --- | --- |
| `TRADEMARK_CATALOG_VERSION` | Biến nội suy của Compose, chuyển thành `LISTING_GUARD_TRADEMARK_CATALOG_VERSION` | Placeholder phải thay bằng version đầy đủ |
| `TRADEMARK_FOLLOW_ACTIVATION` | Biến nội suy của Compose, chuyển thành `LISTING_GUARD_TRADEMARK_ACTIVATION_FOLLOW` | false |
| `LISTING_GUARD_TRADEMARK_CATALOG_VERSION` | `listing-guard.trademark.catalog-version`, mặc định rỗng. Spring trực tiếp đọc biến này | Nhận giá trị thông qua Compose |
| `LISTING_GUARD_TRADEMARK_ACTIVATION_FOLLOW` | `listing-guard.trademark.activation.follow`, mặc định false | Nhận giá trị thông qua Compose |
| `LISTING_GUARD_TRADEMARK_RULESET` | `listing-guard.trademark.ruleset`, mặc định `classpath:rulesets/trademark-risk-2026-11b.yaml` | `classpath:rulesets/trademark-risk-2026-12.yaml` |
| `LISTING_GUARD_WORKSPACE_ALERTS_MODE` | `listing-guard.workspace.alerts.mode`, mặc định `legacy`. `project` mới kích hoạt bean cảnh báo theo project | Không đặt |
| `LISTING_GUARD_WORKSPACE_BLOCK_ON_ERROR` | `listing-guard.workspace.block-on-error`, mặc định true. False bỏ tập block trong gate | Không đặt, nhận true |

[Compose production](../../../docker-compose.prod.yml), [mẫu pilot](../../../deploy/env.pilot.example), [application.yml](../../../api/src/main/resources/application.yml).

Bản mới nhất **đã nhập** và event **kích hoạt mới nhất** là hai giá trị riêng, đều theo ID giảm dần. Khi follow, runtime chọn version qua FK của event cuối. Khi pin, runtime chọn tên cấu hình và giữ snapshot tới lúc evaluate/restart. Follow chạy `TrademarkActivationRefreshSchedule` mặc định mỗi phút, chỉ re-evaluate khi ID event đổi. Từng request có thể giữ snapshot cũ đã lấy. Instance hoặc job khác có thể thấy version khác trong cửa sổ refresh. Batch-check, health-report, backtest và tsdr-status có cùng ánh xạ Compose nhưng các tiến trình một lần chọn snapshot lúc khởi động. Workspace audit chạy trong API nhưng đọc context khi chạy account và scan qua runtime, nên không nên coi một context cấp run là ràng buộc version nguyên tử cho tất cả listing.

Catalog lookup dùng version ID của snapshot. State READY có thể còn sau khi service lỗi hoặc dữ liệu bị can thiệp mà không đổi event. Check cache chỉ tái sử dụng COMPLETE. Thay fingerprint tách cache nhưng không vô hiệu hóa ngay audit workspace. Scorer shadow mặc định tắt. Compose production tại mốc kiểm tra không chuyển `LISTING_GUARD_TRADEMARK_SCORER_ENABLED` vào service API. Version ruleset vẫn ảnh hưởng matching legacy. Bật scorer shadow là một thay đổi riêng. Cần đối chiếu version/ruleset chạy thật ở từng instance đủ quyền đọc.

## Cách đọc bằng chứng

- Báo cáo mặc định lấy metadata, counters lúc nhập, phạm vi ngày khai báo, sync đã kết thúc và phép `EXISTS` theo ID. `--deep` mới đếm chính xác mỗi nhóm trong bản đã chọn và số source IDs xuất hiện nhiều lần. Các chỉ số sâu mặc định UNKNOWN.
- `VERIFIED` toàn báo cáo có nghĩa đối chiếu được số dòng với metadata của bản đã chọn và version runtime quan sát được khớp. `real_catalog_readiness` và `official_source_coverage` vẫn UNKNOWN. `USPTO_SYNC_EVIDENCE` chỉ là row sync thành công nối đúng version. Tài liệu nguồn và chuỗi input phải được đối chiếu riêng.
- Số ngày tuổi dùng lịch UTC của PostgreSQL, theo ngày nạp và ngày nguồn khai báo riêng. Không áp dụng ngưỡng tuổi hoặc tỷ lệ đầy đủ trong tool. Đối chiếu quyền, timeout và lệnh tại [runbook](05-vps-verification-runbook.md).
