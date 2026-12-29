# So sánh snapshot Hugging Face đã duyệt

TM-HF01 cho phép operator nhập một ứng viên HF có bằng chứng, so sánh projection theo serial bằng journal V122 và dùng cặp đã hoàn tất cho shadow cô lập. Nguồn là bản dựng lại bên thứ ba `illeatmyhat/uspto-trademarks`. Cần kiểm chứng độ phủ USPTO, độ mới hằng ngày và trạng thái pháp lý bằng quy trình riêng. [ADR-030](../../adr/ADR-030-hugging-face-uspto-parquet-source.md) [Luồng HF hiện có](../../trademark-catalog.md)

## Các trường có thể quan sát

| Dữ kiện | Mức | Bằng chứng |
| --- | --- | --- |
| Dataset và revision | AVAILABLE cho đường đã duyệt | Dataset cố định, commit HF đủ 40 hex chữ thường trong review và URL `/tree/<revision>` trong manifest nhập. Converter local đọc thư mục, nên tên thư mục và URL gốc trong report không chứng minh revision. |
| Artifact và metadata build | AVAILABLE | `HfDataset.Local` hash Parquet; `HfConversionReport` ghi bảng, đường dẫn, kích thước, SHA-256, build ID và report output digest. Đọc `case_file` và `intl_class`; có thể có bảng bổ sung theo cấu hình. |
| Watermark, phạm vi | PARTIAL | `profile/build_lineage.json` khai `data_current_through` và `annual_cutoff`. Review đối chiếu danh mục tệp dự kiến, phạm vi, bộ lọc và quy trình dựng. Không có bằng chứng về continuity ODP hoặc toàn bộ class. |
| Serial, nội dung mark, status, Nice | AVAILABLE trên projection lọc | `HfCatalogConverter` chọn lineage mới nhất, chặn serial lỗi và xung đột trong dòng thắng, ghép class cùng lineage. `jsonl-2` có serial, mark, status đã ánh xạ và Nice; V122 lưu normalized mark trước khi gộp. |
| Register, drawing code | PARTIAL | Có thể có trong JSONL của converter và V122. Trường thiếu vẫn thiếu. Register là loại sổ. |
| Filing/registration dates | PARTIAL | Converter dùng ngày đăng ký và ngày nộp cho `min_year`; projection so sánh chưa có các ngày này. |
| Registration number | MISSING trong projection, UNVERIFIED ở upstream | Số đơn tám chữ số là khóa; không thay bằng registration number. |
| Owner, goods/services | PARTIAL ở workflow converter/bundle, MISSING trong projection so sánh | Một số tín hiệu tổng hợp distinctiveness được giữ nếu có. Không copy owner, nội dung goods/services hoặc hồ sơ thô vào journal. |
| Checksum, nguồn và giấy phép | AVAILABLE ở mức artifact; UNVERIFIED ở phạm vi chính thức | Catalog manifest giữ digest, URL, license và ngày nguồn. Operator thẩm định giấy phép và đối chiếu nguồn độc lập. |

[Converter](../../../hf-convert/src/main/java/com/thanhdatpb/listingguard/hfconvert/HfCatalogConverter.java) [Report](../../../hf-convert/src/main/java/com/thanhdatpb/listingguard/hfconvert/HfConversionReport.java) [Đọc Parquet](../../../hf-convert/src/main/java/com/thanhdatpb/listingguard/hfconvert/HfDataset.java) [Validator](../../../api/src/main/java/com/thanhdatpb/listingguard/api/trademark/HfSnapshotReview.java)

## Chuẩn bị và nhập ứng viên

Thực hiện trên DB cô lập trước. Áp V126 qua Flyway của bản dựng. Dùng quy trình tải/kiểm checksum hiện có để lấy đúng revision khi được phê duyệt. Có thể dùng `trademark-setup.sh catalog latest --discover` để xem metadata bằng workflow hiện có; metadata discovery còn thiếu đối chiếu byte và scope. Tạo JSONL local theo [hướng dẫn converter](../../trademark-catalog.md#hugging-face-source-hf-convert), giữ tệp `<output>.report.json` cạnh JSONL trong `catalogs/raw`. Converter phải báo `COMPLETE`, không có record error, có watermark và SHA-256 của các Parquet đã đọc. Đường converter đọc từ xa không có hash tệp để đối chiếu.

Tạo mục manifest chuẩn `jsonl-2`, một source key `uspto`, với URL chính xác `https://huggingface.co/datasets/illeatmyhat/uspto-trademarks/tree/<commit>`, ngày nguồn bằng watermark và SHA-256 của JSONL. Chọn class/status của mục nhập sao cho giữ toàn bộ dòng converter đã xuất; thu hẹp scope tại bước conversion sẽ được ghi trong filter hash. Xác nhận số lượng chỉ là kiểm tra đối chiếu bổ sung. Operator phải xác minh revision, file Parquet, lineage và dữ liệu thực tế thuộc cùng release.

Đặt JSON review trong `catalogs/raw`, dùng các trường sau:

| Trường | Giá trị |
| --- | --- |
| `format` | `listing-guard/hf-snapshot-review/v1` |
| `dataset` | `illeatmyhat/uspto-trademarks` |
| `revision` | SHA commit HF đã kiểm, đủ 40 hex |
| `watermark` | Ngày `data_current_through`, ISO `YYYY-MM-DD` |
| `coverageScopeSha256` | SHA-256 hồ sơ **đã review độc lập** về scope chung. Hồ sơ nêu phạm vi tệp và các bảng, quy trình chọn lineage, bản converter và normalization, bộ lọc, cách xác minh ngày dữ liệu và điều kiện tương đương giữa các revision. Khi đổi scope, cập nhật hồ sơ và digest. |
| `inventorySha256` | SHA-256 của danh mục dự kiến đã xác minh, gồm mỗi Parquet một dòng `<table> <data/table/file.parquet> <bytes> <sha256>`. Sắp theo thứ tự byte C, nối bằng LF, không có LF cuối. |
| `reportSha256` | SHA-256 byte tệp report converter local đã đối chiếu với inventory và output. |

Tính `inventorySha256` từ danh mục độc lập, rồi đối chiếu với report. Sao chép số băm trực tiếp từ dữ liệu chưa review không bổ sung bằng chứng. Không dùng file count để thay danh mục. Import xác minh report, digest, ký hiệu revision, watermark và các giá trị scope có cấu trúc. Quyền ghi tệp review thuộc operator được cấp quyền; tệp đó không có xác thực chữ ký hay kiểm tra USPTO trực tiếp.

```bash
docker compose -f docker-compose.prod.yml --profile prod --profile tools run --rm \
  trademark-import --catalog="$LABEL" --hf-review="$REVIEW_FILE"
```

Lệnh giữ khóa catalog cùng slot import; import lỗi rollback cả version và projection. Phiên bản đã nhập mà thiếu evidence giữ lịch sử cũ. Tạo **nhãn mới** để nhập lại từ cùng artifact đã duyệt. `catalog latest` và import không có cờ vẫn chỉ chuẩn bị ứng viên theo quy trình cũ. Luồng này không tự thay pin hay thêm activation.

## So sánh và phục hồi

| Cặp | Điều kiện và kết quả |
| --- | --- |
| HF A → HF B | Cùng dataset, schema projection, coverage đã duyệt, annual cutoff, SHA bộ lọc converter, ruleset converter, thông số năm/đặc trưng và scope manifest nhập. Normalization và pack của importer phải khớp. Watermark B ≥ A. |
| XML A → XML B | Giữ kiểm tra coverage prefix, watermark và normalization của PR 05. |
| HF ↔ XML | `SOURCE_NAMESPACE_MISMATCH`. Không áp daily XML lên nền HF qua comparator. |
| Legacy → HF | `SNAPSHOT_EVIDENCE_UNAVAILABLE` nếu legacy thiếu projection. |
| Cùng revision | Khác nội dung, inventory hoặc watermark thì `HF_REVISION_CONTENT_MISMATCH`. Cùng dữ liệu phát lại không sinh event mới. |
| Revision mới, cùng projection | Có thể `COMPLETE` với zero event. |
| HF B → HF A sau rollback sang watermark cũ | Comparator báo `COVERAGE_MISMATCH`. Rollback activation là thao tác riêng. Giữ lịch sử A → B và xác minh lại head. |

```bash
docker compose -f docker-compose.prod.yml --profile prod --profile admin run --rm \
  admin catalog compare "$PREVIOUS_VERSION" "$CANDIDATE_VERSION" --max-batches=100
docker compose -f docker-compose.prod.yml --profile prod --profile admin run --rm \
  -e SPRING_FLYWAY_ENABLED=false admin catalog compare-status "$PREVIOUS_VERSION" "$CANDIDATE_VERSION"
```

`catalog compare` dùng slot DIFF và khóa catalog, tối đa 1.000 serial mỗi transaction. Event và cursor commit cùng nhau. Chạy lại đúng cặp để tiếp tục từ cursor sau lỗi hoặc restart. Nếu evidence của generation đã thay/biến mất sau checkpoint, trạng thái `BLOCKED` kèm `GENERATION_REPLACED` cho biết checkpoint stale. Dùng generation mới với nhãn bất biến; không sửa journal. Cặp hoàn tất giữ lịch sử khi catalog bị dọn; shadow xác nhận lại hai projection hiện hành trước khi dùng.

Stable ID dùng schema, namespace HF, generation trước/sau và serial. Mỗi serial có một event, với các loại NEW, mark/status/class/metadata thay đổi hoặc `REMOVED_FROM_SNAPSHOT`. Hai serial có cùng normalized mark vẫn là hai record. Duplicate serial, serial thiếu hoặc sai định dạng làm đường import đã duyệt thất bại. Một serial biến mất có thể do nguồn, bộ lọc, correction hoặc thay đổi trạng thái không còn nằm trong projection. Chỉ ghi vắng mặt.

DOWNLOADED dựa trên tệp local khớp inventory. VALIDATED dựa trên review và checksum. IMPORTED xác nhận DB commit. COMPARED xác nhận journal đầy đủ. ACTIVATED lấy từ log DB; SERVING_VERIFIED cần quan sát scanner thật. Kết quả comparator luôn `PREVIEW_ONLY` và `serving_verification=NOT_OBSERVED`. Shadow HF dùng cùng runner, tenant/account, checkpoint và full A/B của [runbook shadow](shadow-reaudit.md). Chỉ preview cô lập; không dùng kết quả đó làm bằng chứng strict, cảnh báo thật hay lần full re-audit chính thức.

[Migration V126](../../../api/src/main/resources/db/migration/V126__hf_catalog_snapshot_evidence.sql) [Comparator](../../../api/src/main/java/com/thanhdatpb/listingguard/api/trademark/CatalogChanges.java) [Benchmark](../../quality/trademark/hf-incremental-quality.md)
