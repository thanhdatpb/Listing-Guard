# AI-MM02 · Độ tin cậy của OCR và bằng chứng thiết kế

Đối chiếu với `90b3a7d77f693ed032fb4949975816e412b2ff7b` (PR #388, V127). Bộ đánh giá v1 giữ nguyên.

## Tái lập và sửa lỗi

Trên đúng mã gốc, test mới tải lên PNG chữ trắng trên nền trong suốt rồi cho job OCR nhận kết quả rỗng. Bản ghi nhận được
`ocr_status=EMPTY`, `complete=true`, `level=OK`. Phép đo thật v1 xác nhận nguyên nhân phía OCR. Khi ghép ảnh lên nền trắng,
chữ trắng biến mất. Phía Java lại tính `EMPTY` là đã đọc đủ, nên phần xem hình thành công hoặc việc tắt xem hình đều có thể để sót chữ.

- Một lần OCR có thể trả `EMPTY` sau khi xử lý thành công. Thiết kế ở mức **Nên xem** khi việc đọc còn thiếu, trừ khi đã có
  finding **Cần sửa ngay**. Quy tắc này áp dụng cho dữ liệu đã lưu và cho cả ảnh đã nhập chữ. Dòng độ tin cậy dưới 0,60
  vẫn vào bộ kiểm nhãn hiệu và cần người kiểm lại chữ.
- Người có quyền dùng thao tác xác nhận hiện có, nhập chữ in hoặc xác nhận ảnh không có chữ. Xác nhận áp dụng cho đúng phiên bản.
  Bàn giao diễn ra qua thao tác riêng của người dùng sau khi các điều kiện hiện có đạt. API bằng chứng trả `reading.humanReview`
  cùng với trạng thái OCR và lý do còn thiếu. Trạng thái phân tích của máy vẫn là thiếu một phần.
- Cổng OCR giữ các dòng hợp lệ khi bỏ một dòng sai cấu trúc. Kết quả đó được ghi là `INCOMPLETE`. Job OCR và job nhìn ảnh chỉ dùng byte
  khớp SHA-256. Đường tải ảnh gốc và đính kèm thiết kế cũng kiểm tra digest để giữ kết quả OCR đúng ảnh.
- Lời giải thích gắn với digest ảnh, phiên bản và fingerprint của lần kiểm đã đọc. Sau khi model trả về, API đọc lại phiên đăng nhập,
  quyền project, kết quả kiểm và catalog/ruleset. API bỏ lời giải thích khi bối cảnh đổi và từ chối trả bằng chứng qua POST khi mất quyền
  hoặc SHA-256 đổi ngay trên cùng ID.
- Cơ sở dữ liệu dùng các cột hiện có. OpenAPI và kiểu TypeScript thêm `reading.humanReview`. Các nhãn rủi ro vẫn là **Cần sửa ngay**,
  **Nên xem** và **Ổn**. Cổng publication Amazon/Etsy vẫn đánh giá theo quy tắc strict của listing.

## Đo trên máy phát triển

Windows 11, Docker Desktop Linux/amd64, Intel Core i5-11400 (6 nhân, 12 luồng). Docker nhìn thấy 12 CPU và 9,71 GiB RAM.
Mỗi lượt dùng container mới, trần 3 GiB, mạng tắt, hai luồng OCR, `OMP_NUM_THREADS=2`, `OPENBLAS_NUM_THREADS=2`.
Các lượt báo cáo chạy với CPU không đặt quota riêng. Lượt thử giới hạn 2 CPU bị chậm kéo dài và dừng trước khi hết bộ ca.
Image local `lg-p1-sidecar:latest` (`sha256:c9decf6e5f5b8b04039e4b2c11cc83f334f9d6d169568be5e092147675902b24`)
có Python 3.12, PaddleOCR 3.3.3, PaddlePaddle 3.2.2 và các trọng số ghim sẵn. Chỉ nạp OCR. Chạy tuần tự một ảnh, dùng cùng font
đã đối chiếu checksum. Đây là máy dùng chung với kiểm thử Java nên thời gian có dao động.

### Đối chiếu v1 qua HTTP

| Cấu hình, hai lượt | Từ đọc được | Từ thừa | p50 (s) | p95 (s) | Ảnh/s | Đỉnh container (GiB) |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| Mặc định | 176/232 | 18 | 0,41 / 0,39 | 0,97 / 0,57 | 2,15 / 2,48 | 0,91 / 0,96 |
| Nền tối | 204/232 | 18 | 0,49 / 0,55 | 1,13 / 1,10 | 1,76 / 1,52 | 0,97 / 0,97 |

Cả hai lần lặp cho cùng chất lượng. Nền tối lấy lại chữ trắng 0/14 → 14/14, trắng và đỏ 10/14 → 14/14, tối và trắng
4/14 → 14/14. Chữ xoay 90° và chữ mờ đều ở 0/14. Mỗi lượt có 57 ảnh và 0 lỗi HTTP. Đường nền tối đọc thêm
12 bản ảnh, tương ứng 24 lượt chạy model ở hai kích thước dò.

### Bộ v2 và cách chạy

[Bộ ca OCR](../../../eval/multimodal/v2/ocr-cases.json) mở rộng v1 lên 75 ảnh và 288 từ. Nó thêm xoay 270°, chữ nhỏ trong
ảnh raster, chữ tương phản rất thấp và hình khối có hoặc không có nền trong suốt. [Bộ ca bằng chứng](../../../eval/multimodal/v2/cases.json)
chốt hành vi API mới. Cách lấy font và chạy v1 có trong [README OCR](../../../eval/ocr/README.md).

```bash
# Chạy ở gốc repo. Dùng image có đúng model đã ghim và thư mục font đã kiểm tra checksum.
docker run --rm --network none --memory 3g --entrypoint python \
  -e OMP_NUM_THREADS=2 -e OPENBLAS_NUM_THREADS=2 -e AI_SIDECAR_THREADS=2 -e PYTHONPATH=/srv \
  -v "$PWD/ai-sidecar/app:/srv/app:ro" -v "$PWD/eval:/eval:ro" -v "$FONTS:/tmp/fonts:ro" \
  lg-p1-sidecar:latest /eval/multimodal/v2/measure.py --fonts /tmp/fonts
```

Lặp lệnh với `--dark-copy`, rồi `--dark-copy --rotation-retry`. Chạy mỗi cấu hình hai lần. Trình đo v2 gọi cùng hàm
đọc ảnh của sidecar trong tiến trình riêng, làm nóng bằng một ảnh và đếm từng lượt chạy model ở mỗi kích thước. Độ trễ
gồm giải mã PNG và các lượt OCR. Đồng hồ bắt đầu sau bước vẽ, ghi PNG và nạp model. Đỉnh cgroup gồm file cache và
bộ nhớ tạo fixture. Chỉ số `incomplete` đếm câu trả lời vượt trần dòng. Số lượt có dòng dưới 0,60 được báo riêng.

| Cấu hình, hai lượt | Từ đọc được | Từ thừa | Ảnh rỗng / không chắc | Lượt model | p50 (s) | p95 (s) | Ảnh/s | Đỉnh container (GiB) |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| Mặc định | 223/288 | 25 | 6 / 7 | 146 | 0,553 / 0,538 | 0,778 / 0,797 | 1,771 / 1,786 | 0,872 / 0,931 |
| Nền tối | 251/288 | 25 | 1 / 7 | 172 | 1,039 / 0,610 | 2,547 / 1,949 | 0,829 / 1,264 | 0,906 / 0,973 |
| Nền tối và thử lại xoay | 265/288 | 14 | 1 / 3 | 180 | 0,663 / 0,565 | 1,260 / 1,077 | 1,321 / 1,537 | 0,902 / 0,926 |

Mỗi lượt có 0 ảnh lỗi và 0 ảnh bị cắt dòng. Thử xoay phục hồi cả bốn ảnh xoay 90° bằng 8 lượt model bổ sung so với nền tối.
Dao động độ trễ giữa các lượt có tải Java chạy nền khiến số đo chưa đủ để kết luận về chênh lệch nhỏ giữa hai cấu hình có cờ.

| Kiểu | Mặc định | Nền tối | Nền tối và thử lại xoay |
| --- | ---: | ---: | ---: |
| Chữ thường, nhỏ, tương phản thấp, xoay 15°, chữ trắng nền tối, chữ tối nền trong, font trang trí, xoay 270°, raster nhỏ | 14/14 mỗi kiểu | 14/14 mỗi kiểu | 14/14 mỗi kiểu |
| Nhiều vùng | 50/50 | 50/50 | 50/50 |
| Chữ uốn cong | 14/14, thừa 1 | 14/14, thừa 1 | 14/14, thừa 1 |
| Chữ trắng nền trong | 0/14 | 14/14 | 14/14 |
| Chữ trắng và đỏ nền trong | 10/14 | 14/14 | 14/14 |
| Chữ tối và trắng nền trong | 4/14 | 14/14 | 14/14 |
| Xoay 90° | 0/14, thừa 11 | 0/14, thừa 11 | 14/14 |
| Chữ mờ | 0/14, thừa 6 | 0/14, thừa 6 | 0/14, thừa 6 |
| Chữ rất nhạt | 12/14, thừa 1 | 12/14, thừa 1 | 12/14, thừa 1 |
| Chữ gần trùng nền | 7/14, thừa 5 | 7/14, thừa 5 | 7/14, thừa 5 |
| Ảnh trống, hình khối nền trong suốt | 0 từ thừa | 0 từ thừa | 0 từ thừa |
| Hình khối nền trắng | 1 từ thừa | 1 từ thừa | 1 từ thừa |

Các phép thử `--probe 90` và `--probe 270` kiểm tra hai hướng. Quan sát gốc ở 270° đã đọc đủ 14/14. Đổi góc đúng
cho bộ 90° lấy lại 14/14. Ở góc sai, OCR trả 11 từ thừa và mỗi ảnh có dòng không chắc. Upsampling 2× ở ảnh
raster nhỏ vẫn là 14/14 như đường gốc. Tăng tương phản lấy lại 2 từ trên bộ chữ rất nhạt và 7 từ trên bộ chữ gần
trùng nền, đạt 14/14 ở cả hai bộ. Trên ảnh mờ nó chỉ được 1/14 kèm 10 từ thừa, trong khi đường gốc thừa 6.
Hai phép biến đổi này chỉ có trong trình đo. Cần xác nhận điều kiện chạy chọn lọc trước khi thêm lượt tăng tương phản vào sidecar.

Cờ xoay mặc định tắt. Nó chỉ thử với bản đọc có vùng dọc và mọi dòng dưới 0,60. Tối đa hai hướng xoay, mỗi
hướng giữ ngân sách dò hiện có. Chỉ giữ bản đọc ngang có độ tin cậy ít nhất 0,85 và che phủ từng vùng dọc ban đầu.
Các vùng được đổi về hệ tọa độ ảnh đã chỉnh EXIF rồi gộp trùng theo độ chồng hộp. Khi lượt nền tối cần chạy, nó
được ưu tiên trong ngân sách và không xếp chồng với lượt xoay.

## Kiểm thử hồi quy

- Sidecar với lockfile đã ghim trên Python 3.12. 82 đạt, 1 bỏ qua.
- Java 21 trên Windows và PostgreSQL qua Testcontainers. 185 bài có mục tiêu đạt, gồm thiết kế và bàn giao,
  lỗi sidecar và vùng sai cấu trúc, quyền tenant/project, quyền bị thu hồi trong khi giải thích, ảnh bị thay, catalog/ruleset,
  PR07/PR08, AI-KB01, TM-QA02, cổng strict Amazon/Etsy và OpenAPI.
- 5 bài kiểm thử batch đạt sau khi fixture dùng `DONE` kèm chữ OCR để đại diện cho một lượt đọc đủ.
  Các kiểm tra luồng bàn giao và ngân sách truy vấn vẫn được giữ.
- Test chữ trắng mới tái lập lỗi trên SHA gốc. Cùng lần đối chiếu tái lập kiểm tra checksum TM-QA02 bị lỗi với checkout
  CRLF. Sau khi dùng nội dung LF giống CI, cả hai bài TM-QA02 đạt với fixture và kết quả kỳ vọng ban đầu.

## Phạm vi phát hành và quay lui

**GO cho kiểm thử offline và môi trường thử có dữ liệu tổng hợp. NO-GO cho bật tùy chọn OCR hoặc LLM trên production.**
Ảnh mờ vẫn là giới hạn. Chữ xoay thiếu vùng phát hiện và tổ hợp nhiều hướng chữ nằm ngoài điều kiện thử lại.
Ảnh hình khối trong bộ v2 vẫn có thể sinh từ thừa. Kết quả tổng hợp chưa cho biết recall trên thiết kế thật.
Chưa đo trên VPS 8 GB RAM / SSD 160 GB cùng API, PostgreSQL, catalog và tải hàng đợi.

Để quay lui cấu hình OCR, đặt `AI_SIDECAR_OCR_ROTATION_RETRY=false` và `AI_SIDECAR_OCR_DARK_COPY=false`
rồi tạo lại sidecar. Các lần kiểm giữ kết quả đã lưu. Yêu cầu Đọc lại ở phiên bản đủ điều kiện khi cần cập nhật bằng chứng.
Có thể tắt API bằng chứng bằng `LISTING_GUARD_WORKSPACE_DESIGN_CHECK_EVIDENCE_ENABLED=false`. Nếu phải quay về
API trước AI-MM02, bật xác nhận chữ `LISTING_GUARD_WORKSPACE_DESIGN_CHECK_CONFIRM_READ_TEXT=true` trước khi mở
lại luồng bàn giao, vì bản cũ có thể coi `EMPTY` là đã đọc đủ.

AI-OPS01 cần một bộ thiết kế thật đã được cấp quyền và gán nhãn độc lập, đo trên VPS đích với tải API/DB điển hình,
quota và hàng đợi thực tế. Ghi p95/p99, lượt đọc, đọc lỗi/thiếu, RSS, OOM/restart, backlog và dung lượng đĩa dự phòng
cho quay lui. Chốt ngưỡng pilot và diễn tập tắt cờ, phục hồi trước khi xin duyệt. Giữ xác nhận thủ công và kiểm lại
cổng publication strict trong pilot. [Ngân sách VPS](../../architecture/vps-resource-budget.md)
