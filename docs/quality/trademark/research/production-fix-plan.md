# TM-OPT01A · Kế hoạch sửa và quyết định

| ID / ưu tiên | Nguyên nhân và reproduction | Thay đổi đề xuất và ảnh hưởng | Acceptance, reviewer và dependency |
| --- | --- | --- | --- |
| MATCH-01 · P0 | `TM-0150` và probe `Talven Qorvi Jexul Brena`. Mark có trong catalog và input, cửa sổ exact 3 token của 11b không tạo được key lookup. | Thử cửa sổ exact bốn token hoặc exact-long path có giới hạn trong một ruleset mới. Probe same catalog đổi từ Ổn lên HIGH khi chỉ đổi maxExactTokens. Giữ ngân sách fuzzy. Đo fanout, query cost và precision trên negative phrases/partial spans. | Tái lập dưới PostgreSQL với version đã duyệt. Giữ must-catch HIGH, không tăng HIGH → Ổn, kiểm punctuation, Unicode, context, latency và strict. Reviewer xác nhận cụm liên quan tới mark. Một PR riêng sau maintainer review. Evidence hiện tại xác nhận miss của recipe, chưa xác nhận bypass production. |
| INPUT-01 · P0 đo lường | `HARD-017/023/030/034` có `image_text` hiển thị nhưng Track A bỏ qua bề mặt này và thiếu exact key. | Dùng paired printed fixtures và ListingAuditor với evidence status cho mọi asset trong holdout. Golden provided text 28/64 HIGH ở cả hai vế, frozen printed 0/33 → 12/33. Phần còn thiếu cần mark/status, variant và reviewer. | So sánh cùng snapshot, lưu OCR provenance và completeness. Bảo vệ missing/unread asset, nhiều design, Amazon Custom và Etsy strict. Phụ thuộc holdout có evidence và catalog được phép. |
| SCORE-01 · P0 nếu đề xuất thay scorer | `TM-0034`, `TM-0144` trả Step5 finding liên quan similarity 1, điểm 0,15, xuống Ổn. Metadata hiện tại thiếu căn cứ goods và owner. B/H2/H3 mất 13 must-catch HIGH cũ. | Giữ Step5 làm đối chứng nghiên cứu. Tái chạy với goods/status/classes/fame theo nguồn quyền đọc và cô lập từng yếu tố. H1 giữ 397/397 golden HIGH cũ nhưng giữ 116 FP và có thêm regression trên frozen tháng Một. | Chứng minh retention từng HIGH finding và level trên cohort độc lập, bỏ các signal thiếu provenance, giữ strict incomplete behavior. Ngưỡng release hiện hành và must-catch ngoài known gaps phải pass. Phụ thuộc quyền catalog và protocol reviewer. |
| CONTEXT-01 · P1 | 116 FP golden. `TM-0013` là fuzzy `phone → iPhone` đơn độc. `TM-0204` là bối cảnh ordinary use. `TM-0034` là guard HIGH. | Thử tách contextual evidence cho fuzzy đơn độc và exact descriptive riêng. Đánh giá available field, whole phrase, surrounding terms và evidence sản phẩm. RiskScorer shadow giảm 8/15 xuống 3/15 trên harmless controls, trong khi bắt 12/13 dương ở cả hai vế. | Bất cứ quy tắc giảm mức nào cần hard controls cho brand, watchlist, fame, chữ in và trường hợp class khác nhưng evidence thương hiệu mạnh. Không dùng common-word whitelist, class/category mismatch đơn lẻ hoặc AI advisory làm cổng giảm risk. Reviewer xác nhận ordinary vs brand use. |
| EVAL-01 · P2 | Benchmark cũ chỉ lưu observation output, thiếu input normalized, lookup metadata và attribution trên phần lớn frozen labels. | Dùng journal nghiên cứu cho phân nhóm độ phủ. Đo theo roster và version. Chỉ thêm timing khi có breakpoint và dữ liệu đáng tin cậy. | Giữ manifest frozen và toàn bộ label lịch sử. Duy trì explicit provenance, checksum, normalization, scanner configuration và catalog identity. |

[Reproduction và metrics](scanner-research.md) · [Holdout và adjudication](holdout-protocol.md) · [Safety release contract](../../../matching/scorer-release-decision.md)

## GO / NO-GO

| Phạm vi | Quyết định | Điều kiện |
| --- | --- | --- |
| Tái lập lịch sử | **GO** | Ma trận Track A và source fingerprints khớp frozen v1. |
| Coverage-corrected evaluation | **GO nghiên cứu** | Cohort conditioned và probe có controlled evidence. Kết quả yêu cầu giữ kèm mẫu số và giới hạn. |
| Step5 và hybrid nghiên cứu | **GO làm đối chứng** | Giữ báo cáo regression và scope riêng cho các engine. |
| Step5, H1, H2, H3 để production | **NO-GO** | Must-catch ngoài gaps chưa đạt. B, H2 và H3 còn HIGH regression. H1 còn frozen regressions và FP. |
| Mở PR sửa MATCH-01 | **CHỜ MAINTAINER** | Cần xác nhận ruleset/cấu hình runtime bị ảnh hưởng và acceptance cho catalog PostgreSQL, precision và strict. |
| Live trademark evaluation | **BLOCKED** | Cần catalog runtime phiên bản rõ ràng, được cấp quyền read-only và rubric đã freeze. |
| Production rollout | **NO-GO** | Thiếu holdout kín, evidence catalog thật và kiểm chứng finding/strict cho biến thể. |
