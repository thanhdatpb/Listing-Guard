# TM-QA01 · Kiểm kê và chất lượng dữ liệu

Các bộ public synthetic được đọc từ test resources hoặc manifest. Nhãn quy định tác vụ sàng lọc và có thể còn thiếu ngữ cảnh. Giữ nguyên toàn bộ nhãn và lịch sử. [Manifest có SHA-256](../../../eval/trademark/quality/v1/manifest.json)

| Bộ | n | Nhãn / mục đích | Tái lập và giới hạn |
| --- | ---: | --- | --- |
| `amazon-us-pod-400.v4.jsonl`, `amazon-us-pod-300-precision.v4.jsonl`, `amazon-us-pod-hard-150.v1.1.jsonl` | 850 | 339 HIGH, 210 REVIEW, 301 OK. Golden mở, risk listing và phân nhóm. | `GoldenHarnessTest`. Register 102 mark, recipe chỉ đọc trường listing. 155 dòng có cờ cần kiểm hoặc lookup. |
| `must-catch.jsonl`, `known-gaps.jsonl` | 191 / 3 | Must-catch là HIGH. Known gaps là ID chấp nhận theo quy trình cũ tại base. | 191 dòng là bản sao input trong golden. Báo riêng, không cộng thành cỡ mẫu mới. |
| `heldout-2026-12.v1.jsonl`, `heldout-2027-01.v2.jsonl` | 160 / 240 | 160 HIGH, 40 REVIEW, 200 OK cộng hai bộ đóng băng công khai. | Nhãn và generator trong repo. Đo theo đúng các split; không dùng như blind holdout. |
| `unseen-pod-120.v1.jsonl`, `fame-pod-120.v1.jsonl`, `adr144-clean.v1.jsonl` | 120 / 120 / 200 | Marketplace, fame, clean controls cho ruleset giảm nhiễu. | Kiểm manifest và overlap trong task này. Không gộp vào phép đo default `2026-11b`. |
| `famous-names-200.v1.jsonl`, `adr141-*.txt` | 200 + các biến thể | Probe name, joined, hashtag, printed lines. | `ServedRulesetEval`, phụ thuộc ruleset, lexicon và data catalog. |
| `fuzzy-tests.v1.jsonl`, `fuzzy-tests.v1.1.jsonl` | 240 / 360 | `should_flag` cho retrieval token và span. Phiên bản mở rộng có ghi thay đổi nhãn. | `FuzzyGoldenDataTest`, không dùng outcome truy vấn token như nhãn listing. |
| `step6-context-tests.v1.2.jsonl` | 300 | Ca context và lookup theo rubric Step 6. | Bộ nghiên cứu context riêng, không dùng làm nhãn hợp đồng production. |
| `amazon-us-pod-*.muse-v3.jsonl` dưới `eval/synthetic` | 400 / 300 | Baseline chẩn đoán khác register và nhãn của golden. | `SyntheticTrademarkEvalTest`. Giữ tách khỏi golden và các snapshot holdout. |
| PR 07/08 `eval/listing/intelligence/v1` | 32 + 11 replay | Scanner, advisory, RAG và abstention theo hợp đồng. | `AiIntelligenceEvalGateTest`, mock provider. Không nhập lại vào metric listing. |
| AI-KB01 `eval/listing/knowledge/v1` | 10 file case | Development, regression và holdout công khai cho truy hồi/scope. | `PolicyKnowledgeIntegrationTest`, không phải ground truth trademark. |
| Real catalog và pilot độc lập | N/A | Nhãn độc lập, catalog có quyền đọc. | NOT RUN. Xem operator runbook và hướng dẫn pilot. |
| `shadow-cases.json` | 41 | Cohort Etsy với catalog A/B dựng, nhóm scenario, không có nhãn legal risk. | Full A/B và replay thật trên PostgreSQL thử nghiệm. Performance tier riêng. |

[Golden baseline](../../matching/baseline.md) [Quyết định scorer](../../matching/scorer-release-decision.md) [Đánh giá catalog thật](../../matching/real-catalog-operator-runbook.md) [Reviewer pilot](../../matching/internal-pilot-evaluation.md) [Đánh giá AI](../../architecture/ai-evaluation-foundation.md)

## Kiểm kê thực nghiệm

Trong chín file listing được pin có 1.881 dòng, 1.690 input khác nhau theo cả so khớp nguyên trường và mô hình chuẩn hóa NFKC/casefold. 191 nhóm trùng đến từ golden và lớp must-catch. Không thấy nhãn trái nhau trên cùng toàn bộ input chuẩn hóa. Có 379 họ mark được ghi tên. Phép sàng title tương tự ≥0,92 trong cùng họ mark và khác file tìm thấy sáu cặp gần. Không có cặp trái nhãn trong nhóm cặp này. JSON ghi source file, case ID và nhãn từng cặp. Phép sàng title không chứng minh hai listing tương đương và không phát hiện được mọi họ dùng cách viết khác hoặc thiếu mark annotation.

`find_conflicts.v1.2.py` của repository kiểm các xung đột theo matched mark, product và vị trí. Nó giữ những phân biệt theo ngữ cảnh đã review cùng fingerprint. Đây là phép kiểm khác exact duplicate. Khi có xung đột chưa phân xử, giữ cả hai dòng, ghi ID/tập/nhãn trong report và yêu cầu hai reviewer xem ngữ cảnh trước khi mở prediction. Chưa có bằng chứng về dữ liệu từng dùng huấn luyện model. Có dấu vết reuse giữa golden và must-catch theo thiết kế. Các frozen set vẫn công khai và không chứng minh holdout kín.

Một nhãn listing không xác định chính xác số finding, serial, trạng thái, Nice class hay đúng field. Register tham chiếu không chứa các thuộc tính pháp lý đó. Cờ thiếu ngữ cảnh và possible adjudication vẫn giữ trong phép đo chính và có phân rã riêng. Không xác nhận nhãn gián tiếp chỉ vì simulator trả mức trùng nhãn. [Script kiểm xung đột](../../../trademark-scanner/src/test/resources/matching/find_conflicts.v1.2.py) [Bộ audit](../../../scripts/trademark-quality.py)
