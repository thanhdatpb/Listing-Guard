# Đánh giá AI-MM01: đọc chữ, tín hiệu logo và hình, bằng chứng thiết kế

Mọi ảnh, chữ và logo ở đây đều tự tạo, không có thiết kế, listing hay mark thật. **Chưa đo gì trên VPS.** Thiết kế của phần này ở
[tài liệu kiến trúc](../../architecture/ai-multimodal-intelligence.md).

Số đo lặp lại, bộ ca v2 và cờ thử nghiệm đọc lại chữ xoay nằm trong [báo cáo AI-MM02](ocr-reliability-v2.md).

## Bộ dữ liệu

| Bộ | Nội dung | Chạy bằng |
| --- | --- | --- |
| `design-cases-1` | 57 ảnh 1500×1500: 14 kiểu, mỗi kiểu 4 ảnh, thêm 1 ảnh trống | [measure_design_cases.py](../../../eval/ocr/measure_design_cases.py), lệnh ở [README](../../../eval/ocr/README.md) |
| `design-evidence-cases-1` | 14 tình huống về gap và trạng thái, 3 tình huống gộp dòng | [cases.json](../../../eval/multimodal/v1/cases.json), giữ làm lịch sử; `DesignEvidenceScreenTest` hiện đọc bộ v2 |

## Đo trên máy phát triển

Máy Windows 11, Docker, image sidecar build local, mã `ai-sidecar/app` của nhánh được mount; container giới hạn 3 GiB, `AI_SIDECAR_THREADS=2`, không giới hạn CPU.
"Trước" là cờ `AI_SIDECAR_OCR_DARK_COPY` tắt (hành vi hiện tại), "sau" là cờ bật. Mỗi cấu hình chạy trong container vừa khởi động lại, xen kẽ trước và sau, hai lượt.
Số từ đọc được giống hệt nhau ở hai lượt.

| Kiểu | Trước (đọc được / đã vẽ) | Sau |
| --- | --- | --- |
| Chữ thường, chữ nhỏ, tương phản thấp, xoay 15°, chữ trắng trên nền tối, chữ tối trên nền trong suốt, font trang trí | 14/14 mỗi kiểu | 14/14 mỗi kiểu |
| Nhiều vùng chữ | 50/50 | 50/50 |
| Chữ uốn cong | 14/14, 1 từ thừa | 14/14, 1 từ thừa |
| Chữ trắng trên nền trong suốt | **0/14**, cả 4 ảnh không có dòng nào | 14/14 |
| Chữ trắng và đỏ trên nền trong suốt | 10/14 | 14/14 |
| Chữ tối và trắng trên nền trong suốt | 4/14 | 14/14 |
| Xoay 90° | 0/14, 11 từ thừa | 0/14, 11 từ thừa |
| Ảnh mờ | 0/14, 6 từ thừa | 0/14, 6 từ thừa |
| Ảnh trống | 0 từ | 0 từ |
| **Tổng** | **176/232**, 4 ảnh không có dòng | **204/232**, 0 ảnh |

| | Trước, lượt 1 / 2 | Sau, lượt 1 / 2 |
| --- | --- | --- |
| p50 mỗi ảnh | 0,63 / 0,48 s | 0,67 / 0,59 s |
| p95 mỗi ảnh | 1,29 / 1,32 s | 1,60 / 1,41 s |
| Thông lượng, từng ảnh một | 1,52 / 1,68 ảnh/s | 1,23 / 1,49 ảnh/s |
| Đỉnh bộ nhớ container (gồm file cache) | 1,07 / 1,07 GiB | 1,08 / 1,10 GiB |
| Lỗi | 0/57 | 0/57 |

12 trong 57 ảnh có pixel sáng trên nền trong suốt nên được đọc hai lần, đó là phần chậm thêm. Dao động giữa hai lượt cùng cấu hình khá lớn, nên chỉ lấy số này làm
cỡ, không làm ngưỡng.

## Tín hiệu logo (mã không đổi, đo một lần)

[measure_logos.py](../../../ai-sidecar/measure_logos.py), `google/siglip2-base-patch16-256@3f9f96cb`, gallery 20 logo bịa, tìm 5 logo, báo từ điểm 0,85.

| Bề rộng logo so với ảnh | Lưới | Đúng đứng đầu | Được báo | Lần báo thêm logo khác |
| --- | --- | --- | --- | --- |
| 5% | chuẩn / mịn | 3/5 / 5/5 | 0/5 / 5/5 | 0 / 1 |
| 10% | chuẩn / mịn | 5/5 / 5/5 | 5/5 / 5/5 | 0 / 1 |
| 20% | chuẩn / mịn | 5/5 / 5/5 | 5/5 / 5/5 | 0 / 2 |
| 40% | chuẩn / mịn | 5/5 / 5/5 | 5/5 / 5/5 | 1 / 2 |
| Ảnh không có logo | chuẩn / mịn | | 0/5 / 1/5 ảnh có báo | |

Thời gian mỗi ảnh, trung vị: 4,1 s với lưới chuẩn (14 phần), 15,9 s với lưới mịn (55 phần). Logo "tương tự" có thể được báo dù không có trong ảnh, nên tín hiệu này
không phải bằng chứng.

## Đối tượng

5 ảnh không chứa đối tượng nào trong danh sách (chữ, hình khối, sọc, mặt cười, chữ lồng): không đối tượng nào đạt 0,10. Mỗi ảnh mất khoảng 3,3 đến 3,7 s; đỉnh bộ
nhớ container khi nạp thêm engine nhìn ảnh là 2,61 GiB. Đây không phải phép đo recall của đối tượng hay nhân vật.

## Hành vi được test (không phải phép đo model)

| Tình huống | Test |
| --- | --- |
| Chữ gõ khác chữ đọc, chưa đọc, đọc lỗi, đọc một phần, ảnh không có chữ, bản cũ, catalog đổi, kết quả nhìn của ảnh khác | `DesignEvidenceScreenTest`, `DesignEvidenceIntegrationTest` |
| Khác tenant, khác designer, seller chưa được giao, reviewer, membership bị thu hồi, id lạ, thiếu CSRF, cờ tắt | `DesignEvidenceIntegrationTest`, `DesignCheckIntegrationTest` |
| Provider timeout, đầu ra sai, tenant không trong danh sách, không lộ mark và id cho model | `DesignExplanationTest` |
| Ảnh sáng trên nền trong suốt, health của sidecar | `ai-sidecar/tests/test_api.py` |

## Giới hạn còn lại

- Chỉ có ảnh tổng hợp. Chưa đo trên thiết kế thật; `scripts/vps/measure-designs.sh` làm việc đó trên server.
- Chữ xoay 90° và ảnh mờ không đọc được.
- Độ tin cậy dạng số của OCR không được lưu, chỉ có cờ "không chắc".
- Chưa đo recall của đối tượng, nhân vật; ngưỡng 0,10 chưa được xác nhận.
- Chưa đo trên VPS 8 GB; số đo bộ nhớ ở đây không phải chứng nhận cho VPS.
