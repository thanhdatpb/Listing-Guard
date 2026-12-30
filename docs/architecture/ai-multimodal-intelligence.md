# AI-MM01: bằng chứng đa phương thức của một lần kiểm thiết kế

AI-MM01 thêm vào [Kiểm thiết kế](../design-check.md) một hợp đồng bằng chứng có kiểu, chỉ đọc, cho một ảnh đã kiểm, cùng một lời giải thích tùy chọn dựa trên
bằng chứng đó. Mặc định tắt. Nó không đổi mức "Cần sửa ngay", "Nên xem", "Ổn" và không chặn thêm gì. Số đo ở [đánh giá](../quality/ai/multimodal-evaluation.md).

[AI-MM02](../quality/ai/ocr-reliability-v2.md) dùng luồng xác nhận chữ hiện có khi OCR trả rỗng hoặc có dòng đọc không chắc.

## Phần đã có, được dùng lại

| Thành phần | Vai trò |
| --- | --- |
| [main.py](../../ai-sidecar/app/main.py) | Sidecar đọc chữ, nhúng và nhìn ảnh (đối tượng, logo), chỉ trong mạng Compose, có giới hạn byte và pixel |
| [SidecarOcrReader.java](../../image-checker/src/main/java/com/thanhdatpb/listingguard/image/ocr/SidecarOcrReader.java), [ImageText.java](../../image-checker/src/main/java/com/thanhdatpb/listingguard/image/ocr/ImageText.java) | Cổng đọc chữ và dạng lưu kết quả đọc: dòng, cờ đọc không chắc, chữ mất dấu cách |
| [DesignChecks.java](../../api/src/main/java/com/thanhdatpb/listingguard/api/workspace/designcheck/DesignChecks.java) | Lần kiểm, phiên bản thiết kế, quyền xem, tính mức |
| [ListingAuditor.java](../../api/src/main/java/com/thanhdatpb/listingguard/api/workspace/audit/ListingAuditor.java) | Chữ gõ và chữ đọc đi qua cùng đường trademark như `design_text` và `image_ocr` |
| [PictureLooks.java](../../api/src/main/java/com/thanhdatpb/listingguard/api/workspace/look/PictureLooks.java), [LogoGallery.java](../../api/src/main/java/com/thanhdatpb/listingguard/api/workspace/look/LogoGallery.java) | Tín hiệu đối tượng, nhân vật (ADR-112, ADR-117) và logo (ADR-118) |
| [ContextIntelligence.java](../../api/src/main/java/com/thanhdatpb/listingguard/api/listingreview/ContextIntelligence.java) | Lời giải thích có tham chiếu bằng chứng ([PR 08](ai-context-intelligence.md)), mặc định `DISABLED` |
| [DesignMeasureRunner.java](../../api/src/main/java/com/thanhdatpb/listingguard/api/workspace/designcheck/DesignMeasureRunner.java) | Đo trên thiết kế thật ngay trên server, chỉ in tổng |

## Khoảng trống đã tìm thấy

1. Bằng chứng của một ảnh chỉ có trong view của màn hình ([DesignCheckView.java](../../api/src/main/java/com/thanhdatpb/listingguard/api/app/designcheck/DesignCheckView.java)),
   không nói từng phần đến từ đâu (engine, model, phiên bản danh sách) và không liệt kê phần chưa phân tích.
2. Lần kiểm không giữ catalog và ruleset đã so, nên lần kiểm không có finding thì không biết đã cũ hay chưa. [V127](../../api/src/main/resources/db/migration/V127__workspace_design_check_fingerprint.sql) thêm hai cột.
3. Kết quả nhìn ảnh không đưa ra digest ảnh đã nhìn, nên bên đọc không phát hiện được kết quả của ảnh khác.
4. Finding của design check không có lời giải thích qua `ContextIntelligence`.
5. Chữ sáng trên nền trong suốt bị trải lên nền trắng nên đọc ra rỗng (xem [An toàn](#an-toàn-chữ-sáng-trên-nền-trong-suốt)).
6. Chữ xoay 90° có thể bị đọc sai. AI-MM02 thử đọc lại theo hướng xoay khi bật cờ thử nghiệm và lần đọc đầu có dấu hiệu phù hợp.

## Hợp đồng `design-evidence-1`

`GET /app-api/design-checks/{id}/evidence` trả bằng chứng và không gọi model. `POST` cùng đường dẫn (cần CSRF) trả bằng chứng kèm lời giải thích. Kiểu ở
[DesignEvidenceView.java](../../api/src/main/java/com/thanhdatpb/listingguard/api/app/designcheck/DesignEvidenceView.java), phần ghép ở
[DesignEvidenceScreen.java](../../api/src/main/java/com/thanhdatpb/listingguard/api/app/designcheck/DesignEvidenceScreen.java). Cả hai đường dẫn chỉ có khi bật
`LISTING_GUARD_WORKSPACE_DESIGN_CHECK_EVIDENCE_ENABLED=true`; tắt thì trả 404.

| Trường | Nội dung | `kind` |
| --- | --- | --- |
| `checkId`, `designId`, `revision`, `newest`, `current`, `asset` | Định danh, phiên bản; digest SHA-256, loại, kích thước ảnh | |
| `typedText` | Chữ người dùng gõ | |
| `reading` | Trạng thái OCR (`NOT_READ`, `DONE`, `EMPTY`, `INCOMPLETE` hoặc `FAILED`), định danh engine/model, các dòng đã gộp trùng (cờ `unsure`, số lần, vùng pixel) và `humanReview` của phiên bản này | `OCR_OBSERVATION` |
| `findings` | Finding trademark đã lưu: vị trí, pack, rule, mức, nguồn, mark, serial | `TRADEMARK_FINDING` |
| `comparison` | Phiên bản catalog, ruleset, thời điểm kiểm | |
| `visual` | `DONE`, `NOT_LOOKED`, `FAILED`, `STALE` hoặc `NOT_ENABLED`; model; phiên bản danh sách; tín hiệu đối tượng và logo | `VISUAL_SIMILARITY` |
| `hypotheses` | Lời giải thích, chỉ khi hỏi bằng `POST` | `MODEL_HYPOTHESIS` |
| `state`, `gaps`, `caveat` | Phân tích được bao nhiêu, vì sao chưa đủ, và câu nhắc rằng quan sát không chứng minh có hay không có vi phạm | |

`state` (`COMPLETE`, `PARTIAL`, `UNAVAILABLE`) chỉ nói mức độ phân tích; hợp đồng không chứa mức rủi ro. Mã trong `gaps`, mỗi mã có câu tiếng Việt và tiếng Anh:
`SUPERSEDED`, `CHECK_OUTDATED`, `CHANGED_DURING_ANALYSIS`, `TEXT_NOT_READ`, `TEXT_READ_FAILED`, `TEXT_READ_CUT`, `NO_TEXT_FOUND`, `TEXT_UNSURE`,
`TEXT_DIFFERS`, `TRADEMARK_CHECK_INCOMPLETE`, `VISUAL_NOT_CHECKED`, `LOGOS_NOT_COMPARED`.

`EMPTY` ghi nhận máy đã đọc mà không trả dòng nào. `humanReview` có ba giá trị `UNCONFIRMED`, `CONFIRMED` và `CONFIRMED_NO_TEXT`.
Xác nhận của người có quyền áp dụng cho ảnh của lần kiểm đó. Trạng thái phân tích của máy vẫn phản ánh những phần còn thiếu. Kết quả cũ,
xung đột giữa chữ đã gõ và chữ đã đọc, và dòng OCR không chắc đều làm bằng chứng thiếu ít nhất một phần khi còn dữ liệu để hiển thị.

Điểm số tương tự không được đưa ra, vì ngưỡng chưa được xác nhận trên dữ liệu thật.

## Điều phối

1. Quyền: người đó mở được màn hình Kiểm thiết kế, rồi `DesignChecks.find` lọc theo tenant, project, người gửi và người được giao. Không thấy thì 404.
2. Phiên bản: mỗi lần kiểm giữ một ảnh cố định. `current` chỉ đúng khi là bản mới nhất và catalog, ruleset đã so trùng với bản đang phục vụ.
3. OCR dùng kết quả đọc đã lưu. Gộp dòng trùng theo chữ và số, bỏ qua dấu cách, dấu câu, hoa thường. Job đối chiếu SHA-256 của byte trước khi đọc chữ hoặc nhìn ảnh.
4. Trademark: dùng finding đã lưu, không quét lại, không đổi mức.
5. Hình: chỉ lấy khi digest của ảnh đã nhìn trùng ảnh hiện tại, nếu không là `STALE`.
6. Giải thích (chỉ `POST`, chỉ khi `current`): [DesignExplanation.java](../../api/src/main/java/com/thanhdatpb/listingguard/api/listingreview/DesignExplanation.java)
   đưa tối đa 5 finding (một cho mỗi mark, bỏ mức `info`) qua `ContextIntelligence`, với cùng cổng, ngân sách, kiểm tra đầu ra và fallback như review listing.
7. Sau khi model trả lời, tài khoản, phiên đăng nhập, quyền project và lần kiểm được đọc lại. Mất quyền hoặc đổi SHA-256 của cùng lần kiểm
   thì trả 404. Đổi phiên bản, kết quả kiểm hoặc fingerprint trong khi model chạy thì bỏ lời giải thích và ghi `CHANGED_DURING_ANALYSIS`.

Model chỉ nhận dữ kiện suy ra (bề mặt, kiểu khớp, cờ tên nổi tiếng và cách dùng thông thường, mức liên quan nhóm Nice, phần còn thiếu). Nó không nhận ảnh, chữ đọc,
chữ gõ, mark, serial, id lần kiểm hay id tenant.

| Tình huống | Kết quả |
| --- | --- |
| Sidecar tắt hoặc không đọc được | `reading.status` là `NOT_READ` hoặc `FAILED` kèm gap; finding từ chữ gõ vẫn còn |
| OCR đọc một phần | `INCOMPLETE`, `TEXT_READ_CUT` |
| Không bật nhìn ảnh hoặc chưa nhìn | `visual` là `NOT_ENABLED` hoặc `NOT_LOOKED`, `VISUAL_NOT_CHECKED` |
| Tenant không nằm trong danh sách LLM | `DISABLED` |
| Provider lỗi | `UNAVAILABLE`, mỗi finding được đánh dấu cần người xem |
| Quá 8 giây cho cả bước | `UNAVAILABLE`, không có dòng giải thích |
| Đầu ra sai định dạng hoặc tham chiếu bằng chứng không tồn tại | `INVALID_OUTPUT`, mỗi finding cần người xem |
| Ảnh hoặc lần kiểm đổi khi đang giải thích | Bỏ lời giải thích |

Audit listing, design check và cổng xuất không gọi đoạn mã nào ở trên, nên chạy như cũ khi mọi phần AI tắt hoặc lỗi.

## Tài nguyên

- Không thêm model, không tải thêm, không thêm job hay hàng đợi.
- `GET` evidence không gọi OCR, nhìn ảnh hay model (chỉ có thể hỏi trạng thái sidecar, kết quả được giữ tạm). Test giữ không quá 15 câu SQL.
- Giới hạn có sẵn được giữ nguyên: sidecar (10 MB, 25 MP, mỗi engine một ảnh một lúc), job đọc ảnh, `ContextIntelligence` (8 giây, 2 lượt đồng thời, quota theo
  tenant mỗi ngày, trần byte đầu vào).
- Chữ đọc được lưu theo lần kiểm, nên mở evidence không gọi OCR.
- Lượt đọc thứ hai trên nền tối chỉ chạy cho ảnh có pixel sáng đục trên nền trong suốt. `/health` của sidecar báo `ocr.darkCopy: true` khi bật.
- Cờ thử nghiệm `AI_SIDECAR_OCR_ROTATION_RETRY=true` cho phép tối đa hai lần đọc thêm khi mọi vùng ban đầu đều cao và thiếu tin cậy.
  Ảnh cần đọc trên nền tối đi theo ngân sách của lượt nền tối. Kết quả xoay phải phủ các vùng ban đầu bằng chữ ngang đủ tin cậy.
  Tọa độ được đổi về ảnh đã chỉnh EXIF trước khi trả.

## An toàn: chữ sáng trên nền trong suốt

Với nền trắng mặc định, file in có chữ trắng trên nền trong suốt có thể cho kết quả `EMPTY`. AI-MM01 tính lần đọc đó là đủ.
AI-MM02 yêu cầu xác nhận chữ với `EMPTY`, cả khi đã gõ chữ hoặc đã xem hình xong. Mức `Ổn` cần lần đọc dùng được và phần kiểm nhãn hiệu đầy đủ.
Thiết kế thiếu lần đọc dùng được ở mức `Nên xem` trừ khi đã có finding `Cần sửa ngay`. Người có quyền có thể xác nhận chữ in hoặc xác nhận
ảnh không có chữ bằng mục xác nhận hiện có. Sau đó, các điều kiện khác của bàn giao vẫn được kiểm tra.

`AI_SIDECAR_OCR_DARK_COPY=true` đọc thêm một bản trên nền tối và lấy lại chữ trắng trên bộ đo. Cờ mặc định tắt.

## Quay lui

- Đặt `LISTING_GUARD_WORKSPACE_DESIGN_CHECK_EVIDENCE_ENABLED=false` (mặc định) rồi tạo lại API.
- Đặt `AI_SIDECAR_OCR_DARK_COPY=false` (mặc định) rồi tạo lại sidecar.
- Đặt `AI_SIDECAR_OCR_ROTATION_RETRY=false` (mặc định) rồi tạo lại sidecar. Dùng mục Đọc lại với các bản đủ điều kiện nếu cần thử lại theo cấu hình cũ.
- [V127](../../api/src/main/resources/db/migration/V127__workspace_design_check_fingerprint.sql) chỉ thêm hai cột cho phép null. Lần kiểm làm trước V127 có giá trị
  null nên evidence coi là cũ (`CHECK_OUTDATED`) cho đến khi kiểm lại. Quay image về trước V127 thì theo [hướng dẫn VPS](../deploy-vps.md), nơi script cảnh báo và
  hỏi có restore hay không.

## Quyết định

| Phạm vi | Quyết định | Điều kiện |
| --- | --- | --- |
| Đánh giá offline và môi trường thử với dữ liệu tổng hợp | GO | |
| API evidence trên production | NO-GO cho đến khi maintainer duyệt | Cờ mặc định tắt, chỉ đọc |
| Lời giải thích LLM cho thiết kế với dữ liệu thật | NO-GO | Cần phê duyệt dữ liệu theo tenant như [PR 08](ai-context-intelligence.md) |
| `AI_SIDECAR_OCR_DARK_COPY` trên production | CONDITIONAL GO | Đo trên server đích trước, quay lại bằng cờ |
| Dùng tín hiệu hình hoặc logo làm kết luận vi phạm | NO-GO | Chỉ là tương tự |
