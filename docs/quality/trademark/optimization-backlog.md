# TM-QA01 · Backlog theo bằng chứng

Phạm vi phát hiện là fixture và source ở thời điểm benchmark. Không quan sát bypass publication hay sự cố production. Bản sửa cần PR riêng, test trên cùng fixture và đối chứng holdout độc lập.

| ID / ưu tiên | Bằng chứng, phạm vi, tác động | Hướng xử lý, nghiệm thu và rủi ro |
| --- | --- | --- |
| **TMQA-P0-01** · Chưa chứng minh độ phủ HIGH trên dữ liệu đại diện | Golden mặc định bỏ 119/339 HIGH xuống Ổn; public frozen bỏ 107/160. Một phần do register 102 mark và thiếu bề mặt chữ in. Không có căn cứ coi toàn bộ là lỗi thuật toán. | Tạo holdout kín được hai reviewer phân xử trước khi mở prediction; dùng catalog version đã xác minh và test lại các ca không đủ dữ liệu theo trường. Dependency PR 02B và quyền catalog read-only. Complexity M/L. Nghiệm thu tách catalog thiếu, OCR/incomplete, matching miss, label conflict; tuyệt đối không hạ ngưỡng để bù độ phủ nguồn. |
| **TMQA-P1-01** · Candidate fuzzy bỏ sót | `catalog-deltas/substitution`: full B có finding `catalog_fuzzy` MEDIUM trên title nhưng candidate không chọn. `Lunex` và `Luvex` không chung trigram nội bộ. Pg_trgm dùng cả biên từ, OSA chấp nhận đúng một thay thế trên năm ký tự. Không có bypass vì luồng shadow giữ strict. | Đối chứng một phép đảo tìm fuzzy bảo thủ theo điều kiện pg_trgm + OSA, hoặc chọn full fallback khi không chứng minh được độ phủ. Fixture ID `substitution` và đối chứng `substitution-control`. Nghiệm thu tìm lại mọi delta đã biết, giữ zero missed HIGH và đo lại fanout. Dependency fingerprint/catalog scope từ PR 05. Complexity M; nguy cơ chọn quá rộng hoặc mất recall ở Unicode, tách từ và dấu câu. |
| **TMQA-P1-02** · Candidate mở rộng trên từ thông dụng và trigram cắt nối | `common-word-fanout` cho thấy chọn gần hết roster. Tier 1 chọn cả 1.000 listing, dù full B chỉ ghi delta ở 100. `Ivory` trong input có trigram `vor` cũng có trong `Talvorn`. | Thống kê fanout theo trường/trigram trong shadow và đo query plan trước khi thử tối ưu. Chia cohort thưa và dày, giữ fallback khi fanout cao. Nghiệm thu báo precision + recall đồng thời, không bắt buộc giảm 70% trên cohort dày. Dependency benchmark performance có phép đo SQL. Complexity M; bất kỳ bộ lọc quá mạnh nào cũng có thể bỏ mark thật. |
| **TMQA-P1-03** · Review FP từ thông dụng và use-context | Golden có 116 case Ổn bị gắn cờ; exact có mặt ở 103, fuzzy có mặt ở 48. `generic_word_trap` dễ bị đếm như precision chung dù cùng họ mark. | Reviewer xác nhận ordinary use vs brand use, product/class và ảnh trên tập kín. Thử điều chỉnh theo từng rule ở PR nghiên cứu sau, với `FP` giảm và must-catch HIGH giữ nguyên. Dependency corpus độc lập, ruleset identity và catalog đã xác minh. Complexity M; thay đổi common-word dễ hạ HIGH sai. |
| **TMQA-P1-04** · Oracle hiện tại không bao phủ metadata-only | B thay Nice/status có durable preview event. Nếu key finding giữ nguyên, full A/B của PR 06 báo affected=false theo `CatalogShadow.findings`. | Quy định riêng delta evidence và delta risk. Dùng `changed-class`, `status`, removal cùng một fixture metadata-only; giữ đúng phân biệt status hợp lệ và vắng khỏi projection. Dependency hợp đồng evidence từ scanner/workspace. Complexity M; nếu đưa generation vào identity trực tiếp, mọi finding sẽ bị báo changed. |
| **TMQA-P2-01** · Đo chi phí và tính độc lập | Shadow chưa tách duration từng bước hay số query, RSS PostgreSQL, WAL và temp. Một case có nhiều finding và nhiều case dùng chung thay đổi. | Thêm telemetry aggregate opt-in có phạm vi thử nghiệm, theo dõi 1k/10k/50k trên môi trường mô phỏng. Nghiệm thu tái lập được theo catalog size, warm/cold cache, RSS và query count, giữ dữ liệu nội bộ ở môi trường được duyệt. Dependency thiết kế resource admission và corpus. Complexity M. |

[Phép tái lập](benchmark-design.md) [Ma trận rule](matching-rule-coverage.md) [Chất lượng scanner](scanner-quality-report.md)

## Cập nhật TM-QA02

| ID | Trạng thái hiện tại và tiêu chí tiếp theo |
| --- | --- |
| TMQA-P0-01 | **BLOCKED** · 12n cải thiện một case vàng và 118/339 HIGH vẫn xuống Ổn. Phân loại miss trên holdout đã phân xử, catalog nguồn đã xác minh và evidence OCR đủ trước quyết định phát hành. |
| TMQA-P1-01 và TMQA-P1-04 | **VERIFIED_ON_FIXTURE** · Đối chứng hiện tại giữ cú pháp fuzzy bảo thủ và delta evidence/metadata độc lập. Mở rộng kiểm tra ở biên chuẩn hóa, nhiều serial, fanout và status trên fixture được làm đa dạng. Không đổi ngưỡng để cải thiện số đo. |
| TMQA-P1-02 và TMQA-P1-03 | **OPEN** · Workload thưa đạt giảm lượt B lớn nhưng cohort dày thu hẹp ít. FP golden không đổi. Tách ghi nhận miss recall và chi phí fanout trước thử nghiệm heuristic mới. |
| TMQA-P2-01 | **PARTIAL** · Có phase telemetry shadow và phép đo exact SQL theo cặp. Peak RSS từng tiến trình, heap, WAL, temporary storage và tải Tier 2/3 còn thiếu. Đo lại trong môi trường cô lập được giới hạn gần VPS trước khi đề xuất ngân sách. |

[Báo cáo v2](combined-quality-v2.md) · [Holdout và điều kiện phát hành](release-readiness.md)
