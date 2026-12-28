# Kiểm tra độ phủ nguồn trước khi dựng catalog USPTO

`uspto-sync` chỉ dựng catalog XML thay thế khi có backfile đủ và inventory nguồn đã được đối chiếu độc lập. Tệp daily chứa thay đổi. `require-backfile=false` cho phép thu thập daily, nhưng job vẫn trả BLOCKED nếu không có backfile để dựng catalog. `--no-activate` là tùy chọn tương thích với chế độ chỉ chuẩn bị ứng viên. `--force-activate` không thể quảng bá ứng viên. Dữ liệu thiếu độ phủ vẫn bị chặn trước khi dựng.

## Manifest của nguồn chính thức

Sau khi đối chiếu metadata USPTO có xác thực, đặt `source-coverage.json` vào thư mục sync được cấu hình, mặc định `catalogs/raw/uspto-sync/`. Giữ quyền ghi cho operator được cấp quyền. Đây là xác nhận của operator dựa trên manifest và lịch phát hành độc lập. Công cụ kiểm tra tệp và scope nội bộ. Nó không xác thực hồ sơ chính thức, danh tính người duyệt hoặc tính chính xác của nguồn. Một manifest tự khai, kể cả khi khớp toàn bộ byte, chỉ tạo được ứng viên.

Ví dụ cấu trúc tổng hợp. Hash trong ví dụ là placeholder, cần thay bằng SHA-256 của đúng artifact đã đối chiếu. Không tạo manifest bằng cách liệt kê những gì tình cờ đã tải về.

```json
{
  "baseKind": "USPTO_BACKFILE",
  "evidence": "OFFICIAL-METADATA-REVIEW-001",
  "sourceRevision": "USPTO-RELEASE-EXAMPLE-01",
  "baseThrough": "2026-01-01",
  "coveredThrough": "2026-01-03",
  "backfile": [
    {"name": "apc18840407-20260101-01.zip", "sha256": "<sha256-backfile-part-01>"}
  ],
  "days": [
    {"date": "2026-01-02", "files": [
      {"name": "apc260102.zip", "sha256": "<sha256-daily-2026-01-02>"}
    ]},
    {"date": "2026-01-03", "files": []}
  ]
}
```

- `evidence` là mã tham chiếu nội bộ có thể kiểm tra, không chứa key hay URL có chữ ký. `sourceRevision` là định danh revision được ghi trong hồ sơ đối chiếu. Ghi đủ release/phần cuối, cutoff, lịch daily và các revision trong hồ sơ mà mã này trỏ tới. Tên nguồn, số lượng file và checksum riêng lẻ không chứng minh completeness.
- `baseThrough` phải trùng cutoff của bộ backfile job chọn. `days` ghi mỗi ngày từ sau cutoff đến hết `coveredThrough`, theo thứ tự. `files: []` chỉ dùng khi có bằng chứng không có release ngày đó. Một kết quả rỗng, timeout 401/403 hoặc file ngoài retention chưa đủ để đánh dấu không phát hành.
- Tên và hash từng artifact phải đúng với toàn bộ input được chọn. Job đối chiếu metadata đã lưu, sau đó kiểm lại bytes trên đĩa. Thiếu phần cuối của backfile, thiếu ngày, hash sai, file vượt watermark hoặc known daily bị bỏ qua đều chặn build. Tệp manifest tối đa 256 KiB.
- Manifest được lưu cạnh candidate. Digest của manifest tham gia định danh lượt build để một catalog cũ không tự động được tái sử dụng như thể đã qua cổng mới. Tình trạng DB `ACTIVATED` vẫn cần kiểm tra scanner riêng mới được xem là `SERVING_VERIFIED`. [Runbook operator](../runtime-verification/operator-read-only.md)

Importer giải quyết giao dịch theo ngày transaction, ngày/tên file và vị trí record khi trùng serial. Thứ tự ngày trong manifest kiểm tra coverage. Nó không thay quy tắc xử lý transaction của converter, và không chứng minh semantics của XML chính thức.

## Ma trận chuyển trạng thái

| Đường | Kiểm tra và tác động |
| --- | --- |
| XML sync / force | Java đối chiếu manifest, SHA-256 và cutoff trước conversion/import. Candidate hợp lệ dừng ở IMPORTED. Force không viết activation. Tái chạy cùng manifest có thể dùng lại ứng viên và trả NO_CHANGE khi đầu activation đã là bản đó. |
| HF refresh | `catalog latest --yes` chỉ nhập ứng viên và chạy preview cô lập nếu được cấu hình. `sync.hf-base` chỉ thu daily. Catalog đang dùng giữ nguyên. |
| Manual import | Kiểm tra format, nguồn, hash và transaction DB theo importer hiện có. Import không viết activation hoặc pin. Metadata import chỉ đủ để đánh giá tính toàn vẹn DB, không chứng minh nguồn chính thức đầy đủ. |
| Admin activation | Lệnh hiện có, dưới khóa catalog, kiểm tra normalization, nguồn và tính toàn vẹn/usable entries trước khi ghi log. Operator chịu trách nhiệm đối chiếu bằng chứng chính thức và duyệt catalog riêng. Lệnh này không chứng thực revision USPTO. |
| Pinned / startup | Pin cố định version được chỉ định. Với catalog thật, startup/reload kiểm tra DB có import evidence và usable entries, rồi kiểm tra normalization. Legacy đủ metadata vẫn chạy và không cần manifest hồi tố. |
| Follow / restart | Đọc activation log, so ID/tên bản và tính toàn vẹn DB rồi nạp. Candidate bị từ chối trước khi ghi activation để lại bản tốt cho cả restart. Nếu log bị can thiệp trực tiếp và trỏ bản lỗi, startup fail closed. Một runtime đang chạy có thể giữ snapshot tốt, nhưng strict không cấp generation khi lệch head. |
| Explicit rollback | Giữ đường admin hiện có, khóa và kiểm tra bản rollback. Version ứng viên vừa import không tự xuất hiện trong lịch sử rollback. |
| Serving verification | Đối chiếu DB với catalog/generation mà API scanner phục vụ. IMPORTED và ACTIVATED không phải SERVING_VERIFIED. |

Thiếu evidence, giữ catalog đang phục vụ và thu thập thông tin còn thiếu qua PR 02B. Một bản import được giữ để review không thay đổi pin hay activation. Sau khi rollout theo quy trình đã duyệt, xác minh version scanner và giữ bản quay lui. PR này giữ nguyên mặc định strict `LEGACY` và chế độ `REQUIRE_COMPLETE_CATALOG` theo project.

## Hugging Face và giới hạn xác minh

Lượt PR 02B báo cáo snapshot dựng lại có watermark 2026-11-30, 94 annual parts và 334 daily files. Đây là bằng chứng bên thứ ba chưa đối chiếu với USPTO. Các số này không phải đầu vào chứng minh độ phủ. XML sync từ chối manifest dùng loại nền dựng lại. Chế độ `sync.hf-base` chỉ thu daily để staging. Khi đã biết ngày nguồn của nền, `daily-from` phải khớp ngày tiếp theo. Ranh giới tải không chứng minh hai nguồn có thể ghép.

`trademark-setup.sh catalog latest` chuẩn bị ứng viên Hugging Face và giữ catalog đang dùng, kể cả với `--yes`. Lệnh có thể import và chạy preview theo cấu hình, nên không dùng như đầu dò chỉ đọc. Review và thay đổi catalog cần quyết định vận hành riêng. Runtime, ODP và TSDR còn BLOCKED. Không có production pipeline áp daily ODP vào nền Hugging Face.

## Ma trận kiểm thử và giới hạn

- Fixture XML có backfile đầy đủ, trạng thái transaction và byte khớp tạo ứng viên. Integration xác minh approve thủ công, lệch DB/scanner trước refresh, serving sau refresh và rollback.
- Fixture HF kiểm tra converter thật trên dữ liệu dựng lại và lệnh shell giữ pin. Đây không phải chứng cứ coverage HF/USPTO.
- Kiểm thử chặn daily-only, thiếu phần cuối năm, tệp ngày đã biết hoặc được manifest khai báo nhưng thiếu, watermark sai, source revision thiếu, HF + ODP không tương thích, hash sai, manifest có tệp lặp và force. Replay cùng manifest giữ version ổn định. Catalog good được kiểm tra lại qua scanner khi một candidate bị chặn.
- Kiểm thử catalog baseline bao phủ import thất bại giữ DB, activation thất bại giữ log, restart sau candidate bị từ chối, pin legacy và rollback. Strict dùng bộ integration hiện có cho evidence thiếu/cũ, đổi nội dung, mandatory block, quyền tenant và override. Luồng Etsy markPosted nằm ngoài thay đổi này.
- Khóa admin/sync và strict revalidation đã có test riêng. Chưa có phép thử ba luồng activation, audit và export đồng thời dưới lịch production. PR 04 phải kiểm tra admission/lease và recovery, PR 05/06 phải kiểm tra drift và re-audit dưới cùng version/generation. Không ghi PASS cho tổ hợp concurrency chưa chạy.

## Dependency PR 04

Tổng trần RAM khoảng 9,4 GiB trên VPS 8 GB là số cấu hình được báo cáo, chưa phải peak runtime. PR 04 cần điều phối trên PostgreSQL để mỗi host chỉ admit một job nặng khi ngân sách yêu cầu. Bổ sung kiểm tra dung lượng staging và dự phòng rollback, checkpoint và replay idempotent, retry có giới hạn, trạng thái job quan sát được, cleanup giữ artifact đang dùng và crash recovery. Catalog import, OCR và re-audit không được overlap khi tổng nhu cầu vượt ngân sách đã đo. PR 03 chỉ đặt cổng dữ liệu. Các cơ chế này chưa được triển khai trong PR 03. [Ngân sách VPS](../../architecture/vps-resource-budget.md)
