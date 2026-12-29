# TM-QA01 · Kết quả scanner

Trên baseline `b924fdd3337dd7113e9b311c12ec85a658d6b35c` và recipe golden mặc định, scanner dùng `trademark-risk-2026-11b` với register tổng hợp `synthetic-reference-v1`, 102 mark. Golden release runner cũ đã chạy lại cùng SHA và cho cùng ma trận bên dưới. Kết luận NO-GO của Step5 trong runner cũ vẫn áp dụng cho thử nghiệm đó. Kết quả của TM-QA01 không đổi scorer, acceptance gate hoặc nhãn lịch sử.

| Nhãn \ Dự đoán | Cần sửa ngay | Nên xem | Ổn | Abstain |
| --- | ---: | ---: | ---: | ---: |
| Cần sửa ngay | 183 | 37 | 119 | 0 |
| Nên xem | 111 | 8 | 91 | 0 |
| Ổn | 103 | 13 | 185 | 0 |

| Metric golden (850 listing) | Kết quả |
| --- | --- |
| Nhị phân TP / FP / TN / FN | 339 / 116 / 185 / 210 |
| Precision / recall / F1 nhị phân | 339/455 (74,5%) / 339/549 (61,7%) / 67,5% |
| FPR / FNR | 116/301 (38,5%) / 210/549 (38,3%) |
| HIGH precision / recall | 183/397 (46,1%) / 183/339 (54,0%, Wilson 95% 48,7–59,2%) |
| HIGH không đến HIGH | 156/339, gồm 37 xuống Nên xem và 119 xuống Ổn |
| Incomplete | 0/850 trong cấu hình có register fixture. Không thử lỗi runtime từ kết quả này. |

Must-catch lặp lại 191 input của golden. Trên lớp riêng này, HIGH recall 136/191, 24 xuống Nên xem và 31 xuống Ổn. Không có bằng chứng regression mới so với baseline. Hai tập frozen công khai đo riêng, gộp 400 dòng có HIGH recall 30/160 (18,8%, Wilson 13,5–25,5%), HIGH → Ổn 107, FPR 46/200 và F1 40,8%. Manifest không coi những ca này là blind review. Register nhỏ có nhiều mark thiếu, recipe golden chỉ đọc trường listing. Nhãn dựa trên `image_text` đòi hỏi đo riêng đường printed/OCR. Những giới hạn này không thể quy ra lỗi threshold.

Trong 116 ca golden có nhãn Ổn nhưng bị gắn cờ, `catalog_exact` có mặt ở 103 ca và `catalog_fuzzy` ở 48 ca. Một listing có thể có cả hai. Đây là rule presence trong output sai so với nhãn, không phải attribution nguyên nhân từng rule. JSON có phân rã theo case type, dataset và annotated field; ghi ID, mức, rule, evidence field, token đã chuẩn hóa và mark nếu có cho mọi HIGH không đạt HIGH. Finding-level precision/recall chưa xác định được vì nhãn cũ chủ yếu ở mức listing. Chưa chấm abstention phù hợp vì thiếu nhãn đối chứng độc lập cho quyết định đó.

## Đọc failure và lập lại phép đo

1. Chạy hai harness theo [thiết kế](benchmark-design.md). Dùng `highFailures` trong `target/tm-qa01/tm-qa01.json` để lọc ID và tập. Đối chiếu source bằng [manifest](../../../eval/trademark/quality/v1/manifest.json).
2. Kiểm `annotatedField` và `needsReview` trước. Nếu case chỉ cung cấp chữ in, giữ nguyên nhãn và chuyển sang đánh giá đường printed riêng.
3. Với case text, đối chiếu mark và token với register 102 mark. Không có record tương ứng là giới hạn fixture; chưa đủ quy kết scanner production.
4. Có cơ sở matching hoặc evidence rõ mà sai mức thì bàn giao reproduction kèm ruleset, context, actual evidence và trạng thái complete. Nếu nhiều căn cứ mâu thuẫn, yêu cầu reviewer phân xử trước khi đề xuất chỉnh luật.

**NO-GO** cho xác nhận scanner đạt chất lượng production hoặc kích hoạt Step5/Hybrid. [Quyết định scorer trước đây](../../matching/scorer-release-decision.md) [Backlog](optimization-backlog.md)
