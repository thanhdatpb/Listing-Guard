# AI-KB01 · Đánh giá offline

Bộ [knowledge/v1](../../eval/listing/knowledge/v1/) giữ riêng development, regression và holdout công khai.
Lượt truy xuất dùng PostgreSQL/pgvector trong Testcontainers, nạp fixture development và regression qua
`PolicyIngestService`. Các tài liệu holdout nằm ngoài corpus test. Truy vấn holdout ở lần chạy này đo khả năng
abstain khi thiếu nguồn. Bộ [PR 07/08 v1](../../eval/listing/intelligence/v1/) giữ nguyên, bao gồm expected results.

```bash
./mvnw -o -B -pl api -am test -Dskip.web=true \
  -Dtest=PolicyKnowledgeIntegrationTest,ContextIntelligenceTest,AiIntelligenceEvalGateTest \
  -Dsurefire.failIfNoSpecifiedTests=false
```

Test viết `retrieval.json` và `advisory.json` dưới `api/target/eval-listing/knowledge-v1/`. Recall@3 tính
số ID nguồn kỳ vọng được trả chia tổng ID kỳ vọng. Precision@3 chia số ID đúng cho số ID được trả.
Citation correctness kiểm cả tài liệu và chunk trong snapshot đủ điều kiện, không dựa vào similarity.
Grounded claim rate ở đây chỉ áp dụng cho tham chiếu và guidance hữu hạn, không đánh giá khẳng định ngôn ngữ tự do.

Mode A chạy review thật với catalog tổng hợp. Mode B yêu cầu giải thích với mock provider và thiếu knowledge hợp lệ.
Mode C thêm nguồn đủ điều kiện và lặp một lần với hai case xung đột. So sánh snapshot scanner, phản hồi review và
audit. Dữ liệu trích dẫn và nội dung tài liệu không đi vào prompt. Bộ PR 07/08 đo scanner và Context Intelligence
trên phổ fixture rộng hơn. Các test strict publication kiểm cổng độc lập.

## Kết quả trên fixture

| Phép đo | Kết quả |
| --- | --- |
| Recall@3 và precision@3 | 8/8 nguồn kỳ vọng và 8/8 nguồn trả về, trên 8 truy vấn |
| Citation correctness và grounding của tham chiếu | 8/8 citation khớp ID, version, checksum và chunk đủ điều kiện |
| Abstention và xung đột | 2/2 truy vấn thiếu nguồn abstain. 1/1 truy vấn có xung đột trả hai outcome. Review HTTP chuyển finding xung đột sang `UNCERTAIN` và `HUMAN_REVIEW`. |
| Cách ly và lifecycle | Các fixture chặn tenant/project/marketplace sai, product/brand sai, project tắt, nguồn pending, hết hạn, chưa hiệu lực, đã thu hồi, feedback thiếu thẩm quyền và checksum sai. |
| Chống injection và citation bịa | Canary không xuất hiện trong prompt/response. Bộ kiểm tra từ chối chunk ID, revision và đoạn trích bịa, cùng chunk đã thu hồi. |
| Finding quan trọng | Hai lần đối chiếu Mode B/C với Mode A khớp toàn bộ causes và mức `NOW` của listing giả lập. Lượt xung đột cũng giữ mức `NOW`. |
| Token | Fixture báo B và C cùng 48 vào / 16 ra. User JSON của cả hai dài 410 byte. Knowledge thêm 0 input token và 0 lần gọi provider. |
| Strict publication và feedback | Chạy ba bộ hồi quy strict của baseline. Test review so số hàng feedback, verified case và watchlist trước/sau. |

Trong lượt Maven `verify` offline trên Windows, Java 21 và PostgreSQL 16, tám lượt đọc có median **1,94 ms**
và max **3,20 ms**. Bảy document dùng **2.951 byte** và 49 chunk dùng **165.536 byte** theo
`pg_column_size`. Giá trị cột vector chiếm **150.724 byte** và nằm trong số đo chunk.

Các lượt truy xuất là phép đo local, số mẫu nhỏ và đã dùng Testcontainers. Kích thước hàng chỉ gồm
`pg_column_size` từ document/chunk, chưa tính index, WAL, backup hay peak RAM. Token là số cố định do mock
trả về. Kết quả chưa đủ để suy ra chất lượng AI hoặc hiệu năng VPS trong môi trường thật.

[Mô hình và giới hạn AI-KB01](internal-ip-knowledge-base.md)
