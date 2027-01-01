# AI-DATA01 · Chất lượng dữ liệu nhãn hiệu và recall

Điều tra kết luận NO-GO của [AI-RISK02](missed-risk-shadow.md). Không đổi mức rủi ro, ruleset, fingerprint hay cách chấm mặc định. Mọi số dưới đây đo trên bộ
public tổng hợp, không phải độ chính xác production và không phải đối chứng mù.

## Tái lập

```bash
./mvnw -B -pl trademark-scanner -am test -Dtm.risk02=true -Dtest=MissedRiskShadowResearchTest -Dsurefire.failIfNoSpecifiedTests=false
```

Ra `trademark-scanner/target/missed-risk-shadow.json` (mỗi nhóm nguyên nhân có số dòng theo `caseType` và độ tin nhãn) và `missed-high-adjudication.csv` cho người
duyệt. Bản chạy ngày 2027-01-01 khớp báo cáo gốc: ruleset 12n với register 102 mark tìm thấy 184/339 HIGH và bỏ sót 155, trong đó 124 mark không có trong
register; 12m tìm thấy 270/339 và 46 trong 69 dòng còn sót là do register không có mark.

## Tách nguyên nhân gốc (12n, golden, register 102 mark)

| Nguyên nhân | Dòng | Ghi chú | Việc giúp được |
| --- | ---: | --- | --- |
| Catalog không có bản ghi | 124 | Tên người và di sản người nổi tiếng 47, đội và trường thể thao 34, câu hát 16, nhân vật và loạt tác phẩm 12, nhãn nổi tiếng và từ nhiều chủ 15 | Độ phủ từ nguồn đã xác minh (TMQA-P0-01, catalog của PR 02B). Lấy mark từ nhãn chỉ là cận trên trong mẫu |
| Đã báo đúng mark nhưng thấp hơn "Cần sửa ngay" | 21 | Toàn cách viết sai (18 lookalike, 3 evasion): ngữ cảnh và độ mơ hồ | Người duyệt; không hạ ngưỡng |
| Chuẩn hóa: viết tách, số thay chữ | 5 | `N I K E`, `Nik3` | Tín hiệu nghiên cứu của AI-RISK02, vẫn NO-GO |
| Gần giống khi đọc | 4 | | Như trên |
| Mark chỉ nằm trong chữ in | 1 | Đường quét chữ in đã có | Không đổi |
| Sinh candidate: viết đúng mark mà không báo | 0 (15 khi thêm mark từ nhãn) | 15 câu hát dài hơn `max_exact_tokens: 4` | Ruleset mới phải qua đánh giá và GO riêng |

Các yếu tố chồng lên nhóm trên, không phải nhóm riêng:

- **Bằng chứng**: register tham chiếu chỉ có tên brand: không serial, tình trạng, nhóm Nice hay chủ sở hữu. Mọi mark trong đó đều thiếu bằng chứng đăng ký.
- **Giới hạn dữ liệu tổng hợp**: trong 124 dòng thiếu mark, 61 nhãn độ tin vừa và 11 thấp; bộ sinh nói chỉ mức cao mới đáng xem là ý kiến. Register không có người
  thật và câu hát do cách dựng, chưa nói gì về catalog thật.
- **Nhãn và phân xử**: trong 184 "đã tìm thấy" có 16 dòng HIGH chỉ nhờ mark `Shell` khớp "shell" của ốp điện thoại (false positive do từ thông dụng). 19 dòng HIGH
  có cờ cần kiểm.

## Chẩn đoán độ phủ catalog

- **Trên bộ nhãn**: nhóm `NOT_IN_REGISTER` trong JSON, chia theo `caseType`.
- **Trên catalog đang phục vụ** (không cần code mới): gửi danh sách tên cần kiểm vào [kiểm tra keyword](../../phrase-screening.md) (`POST /api/v1/phrase-screenings` hoặc
  màn Kiểm từ khóa). Tên không có finding `CATALOG` nào, khi `catalogStatus` là `SERVED` và `completeness` là `COMPLETE`, là tên catalog chưa báo được. Finding có
  thì kèm `sourceIds` (`uspto:<serial>`). Chỉ gửi tên nhãn, không gửi nội dung listing hay thông tin người mua.

## Nguồn, độ mới và bằng chứng thiếu

- Trang dữ liệu nhãn hiệu trong mục quản trị hiện ngày nguồn, tuổi nguồn, thời điểm nhập, số bản ghi, số đủ điều kiện và bằng chứng nhập (`CatalogHealth`). Ngày
  nguồn cũ hoặc thiếu metadata là lý do để không tin kết quả "không thấy".
- Serial, tình trạng và nhóm Nice chỉ có khi catalog có; kiểm trạng thái hiện tại qua [TSDR](../../adr/ADR-113-uspto-status-of-the-marks-findings-name.md). Tín hiệu độ phân
  biệt của catalog là metadata chưa xác minh ([ADR-046](../../adr/ADR-046-catalog-distinctiveness-signals.md)).

## Toàn vẹn bộ dữ liệu

`GoldenHarnessTest` kiểm số dòng và ID; `scripts/trademark-quality.py` kiểm SHA-256, trùng lặp và xung đột. `GoldenSetsIntegrityTest` (chạy trong build thường) thêm:
must-catch chép đúng dòng golden, và mỗi nhãn "Cần sửa ngay" ghi một mark mà listing thật sự viết.

## Phân xử nhãn

1. Chạy lệnh tái lập và mở `missed-high-adjudication.csv` (chỉ bộ mở; held-out không bao giờ được xuất).
2. Hai người duyệt điền `reviewer_verdict` độc lập: `LABEL_CORRECT`, `LABEL_WRONG`, `NEEDS_CONTEXT` hoặc `CATALOG_GAP`, kèm `reviewer_note`; không xem phần điền của
   nhau. Bất đồng thì người thứ ba quyết, ghi lại cả ba.
3. Không sửa bộ đã đóng băng. Nhãn sai được ghi thành bản mới có tên và SHA-256 riêng, giữ bản cũ để so sánh.

## Dựng held-out độc lập

1. Nguồn: listing được phép dùng (dữ liệu tổng hợp do người khác viết hoặc pilot đã duyệt). Không dùng bộ đã dùng để viết rule, danh sách tên hay tín hiệu.
2. Người dựng không xem ruleset hay kết quả quét. Người gắn nhãn không phải người viết rule và không thấy kết quả của hệ thống.
3. Quy định cỡ mẫu, tỉ lệ nhóm và thước đo **trước** khi mở kết quả.
4. Đóng băng: file, SHA-256, ngày, người gắn nhãn, ghi vào manifest. Chạy đo đúng một lần cho mỗi ứng viên ruleset; đã nhìn từng dòng thì coi là bộ mở.
5. Không chỉnh thuật toán theo held-out. Kết quả chỉ để GO hoặc NO-GO một ứng viên đã đóng băng.

## Quyết định

Không nâng thuật toán nào lên mặc định. Bất kỳ ứng viên mới phải: tách riêng, tắt mặc định, đo trên held-out theo quy trình trên, và được duyệt GO riêng.
