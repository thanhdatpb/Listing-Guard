# Pilot nội bộ với ví dụ đã được review độc lập

Quy trình này đánh giá scanner trên ví dụ công ty đã được người review phân loại độc lập. Nó **tách biệt** với
golden synthetic và với golden chạy trên catalog USPTO thật. Không gộp ba nguồn thành một điểm accuracy.

## Quy tắc dữ liệu và blind review

1. Chỉ dùng ví dụ có phê duyệt nội bộ. Tạo `case_id` ngẫu nhiên, không suy ra từ ASIN, seller, khách hàng, claim,
   nhãn hiệu hoặc tên người.
2. Reviewer ghi `expected_level`, `review_rationale_category` và `case_source_category` trước khi biết prediction.
   Có thể ghi thêm `second_reviewer_level`; reviewer thứ hai đánh giá độc lập trước khi xem prediction.
3. Nếu có bất đồng, ghi nhận bằng mức của reviewer thứ hai và phân xử `expected_level` độc lập trước khi mở
   prediction. Không dùng scanner để chọn nhãn chuẩn.
4. Chạy `prepare`; chỉ chuyển `scanner-input.jsonl` cho người chạy scanner. Giữ `frozen-labels.jsonl` và
   `freeze-manifest.json` riêng, không đưa cho scorer.
5. Sau khi hoàn tất đánh giá scanner, chỉ tạo file prediction có `case_id` và một mức dự đoán. Chạy `evaluate`
   để xuất aggregate-only report. Không gửi chi tiết finding, mark, listing hoặc lý do dạng văn bản tự do.
6. Giữ pilot ngoài dataset huấn luyện/tuning, ruleset, golden và known-gap list. Không thêm ví dụ pilot vào
   repository hay dùng chúng để đổi ngưỡng rồi báo cáo lại trên cùng tập như bằng chứng độc lập.

Script từ chối đường dẫn bên trong repository, từ chối ghi đè file có sẵn và từ chối trường không biết (đặc biệt
ghi chú tự do). `product_type`, rationale và source chỉ xuất hiện trong báo cáo theo allowlist cố định; category
slug hợp lệ nhưng chưa được duyệt được chuẩn hóa thành `other`, tránh đưa ID hoặc tên nội bộ vào nhóm báo cáo.
Dữ liệu listing, labels, predictions và freeze manifest đều phải nằm trong
thư mục riêng tư ngoài checkout, có quyền truy cập theo chính sách lưu trữ nội bộ. Manifest ghi thời điểm freeze;
evaluator từ chối prediction file có modification time trước thời điểm này. Tạo predictions và report trong môi
trường có đồng hồ đáng tin cậy, sau khi labels đã đóng băng.

## Input JSONL ngoài repository

Mỗi dòng là một object JSON UTF-8. Các trường listing cần scanner:

| Trường | Bắt buộc | Ý nghĩa |
|---|---|---|
| `case_id` | Có | ID ẩn danh duy nhất, tối đa 64 ký tự chữ/số/`_`/`-`. |
| `product_type` | Có | Category slug ổn định, ví dụ `tshirt`, `mug`, `phone_case`. |
| `title` | Có | Tiêu đề listing. |
| `bullets` | Có | Mảng bullet; có thể là mảng rỗng. |
| `description` | Có | Mô tả; chuỗi rỗng nếu không có. |
| `brand` | Có | Brand field; chuỗi rỗng nếu không có. |
| `search_terms` | Có | Search terms; chuỗi rỗng nếu không có. |
| `design_text` | Có | OCR/design text; chuỗi rỗng nếu không áp dụng. Khi tạo scan input, trường này được ánh xạ thành `image_text`. |
| `expected_level` | Có | `Cần sửa ngay`, `Nên xem` hoặc `Ổn`, do review độc lập xác lập. |
| `review_rationale_category` | Có | Category slug đã duyệt, không ghi giải thích tự do. |
| `case_source_category` | Có | Category slug nguồn, không ghi tên khách hàng/claim. |
| `second_reviewer_level` | Không | Mức độc lập của reviewer thứ hai; dùng tính reviewer disagreement. |

Không thêm owner/serial, thông tin khách hàng, nội dung claim nguyên văn, liên kết nội bộ, email, tên người hoặc
ghi chú nhạy cảm. Ví dụ synthetic duy nhất nằm ở
[internal-pilot.example.jsonl](examples/internal-pilot.example.jsonl); không chứa dữ liệu doanh nghiệp.

## Lệnh trên Windows PowerShell

Tạo thư mục riêng ngoài checkout. Đoạn dưới chỉ sao chép ví dụ synthetic; thay `$source` bằng file nội bộ đã được
phê duyệt nếu thực hiện pilot thật:

```powershell
$pilot = Join-Path $env:USERPROFILE "listing-guard-private-pilot"
New-Item -ItemType Directory -Force $pilot | Out-Null
$source = Join-Path $pilot "reviewed-input.jsonl"
Copy-Item docs\matching\examples\internal-pilot.example.jsonl $source

$scanInput = Join-Path $pilot "scanner-input.jsonl"
$labels = Join-Path $pilot "frozen-labels.jsonl"
$manifest = Join-Path $pilot "freeze-manifest.json"
python scripts\matching-pilot-eval.py prepare `
  --input $source --scan-input $scanInput --labels $labels --manifest $manifest
```

Sau `prepare`, chạy từng scorer qua môi trường scanner nội bộ được phê duyệt, chỉ cung cấp `$scanInput`. Prediction
đầu ra là JSONL chỉ gồm:

```json
{"case_id":"anon-demo-001","predicted_level":"Cần sửa ngay"}
```

Sau khi scorer đã hoàn thành và labels vẫn được giữ kín, đánh giá một file prediction riêng cho mỗi variant:

```powershell
$predictions = Join-Path $pilot "step5-predictions.jsonl"
$report = Join-Path $pilot "step5-aggregate.json"
python scripts\matching-pilot-eval.py evaluate `
  --scan-input $scanInput --labels $labels --manifest $manifest `
  --predictions $predictions --output $report
```

Để so sánh scanner production và mỗi candidate, lặp lại lệnh `evaluate` với file predictions/output khác. Tool kiểm
tra hash scan input và labels với manifest đã đóng băng, đồng thời xác nhận predictions được tạo sau freeze; thay
đổi labels sau `prepare` làm lượt đánh giá thất bại.
Đầu ra không chứa `case_id`, listing text, rationale/source label theo từng case, finding hay catalog row. Nhóm có
dưới 5 case bị ẩn khỏi phân rã theo category.

## Metrics và cách diễn giải

- Ma trận nhầm lẫn 3 mức: hàng là nhãn reviewer (`Cần sửa ngay`, `Nên xem`, `Ổn`); cột là dự đoán ba mức cộng
  `UNKNOWN`.
- `Fix now recall`: dự đoán Fix now / số nhãn Fix now.
- `Fix now precision`: nhãn Fix now trong số mọi prediction Fix now.
- `OK false-positive rate`: nhãn OK nhưng dự đoán Fix now hoặc Review / số nhãn OK.
- Đếm Fix now dự đoán thành OK riêng với Fix now dự đoán thành Review; UNKNOWN được báo riêng.
- Reviewer disagreement: số case có nhãn reviewer 2 khác `expected_level` / số case có reviewer 2.
- Phân rã theo product type, case source và rationale category; category nhỏ hơn 5 được ẩn.
- Wilson 95% được xuất cho tỷ lệ khi mẫu số ít nhất 5. CI chỉ mô tả bất định của tỷ lệ trên cohort quan sát; không
  biến cohort purposive/risk-heavy thành ước lượng prevalence production.

Báo cáo pilot phải giữ đúng nhãn `INTERNAL_PILOT_AGGREGATE`, n, denominator và loại cohort. Không suy diễn độ chính
xác pháp lý, không khẳng định đại diện thị trường, và không thay đổi release gates ADR-095.
