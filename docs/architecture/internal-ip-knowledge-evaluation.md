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

## AI-KB02 · Ba chế độ trên v2

Bộ [knowledge/v2](../../eval/listing/knowledge/v2/) thêm tài liệu nhiễu, tài liệu đúng nhưng diễn đạt lại (không chứa
từ khóa của topic) và tài liệu không đủ tư cách được viết gần giống hệt câu hỏi (pending, hết hạn, chưa hiệu lực, đã
thu hồi, khác tenant, marketplace, project, product hoặc brand). v1 giữ nguyên, vẫn 8/8.

```bash
./mvnw -B -pl api -am test -Dskip.web=true \
  -Dtest=KnowledgeRetrievalModesIntegrationTest,KnowledgeRankingTest \
  -Dsurefire.failIfNoSpecifiedTests=false
# đo model thật: bật một AI sidecar cục bộ rồi thêm -Dlg.knowledge.sidecar=http://127.0.0.1:18000
```

Báo cáo nằm ở `api/target/eval-listing/knowledge-v2/retrieval.json`. CI dùng vector `hashing` chỉ để kiểm hạ tầng, nên
báo cáo ở đó ghi chất lượng semantic **UNVERIFIED**. Số dưới đây đo ngày 2026-12-30 trên máy phát triển (Windows,
PostgreSQL 16 trong Testcontainers, sidecar chỉ nạp engine `embed`) với model pin ở trên, 10 truy vấn, 61 chunk.

| Phép đo | LEXICAL | SEMANTIC | HYBRID |
| --- | --- | --- | --- |
| Recall@3 | 10/16 | 16/16 | 16/16 |
| Precision@3 (trần của bộ này là 16/23) | 10/23 | 16/23 | 16/23 |
| MRR | 1,0 | 1,0 | 1,0 |
| Độ phủ nguồn liên quan | 9/14 | 14/14 | 14/14 |
| Truy vấn đúng trạng thái, gồm `CONFLICT` và `ABSTAINED` | 10/10 | 10/10 | 10/10 |
| Tài liệu không đủ tư cách được trả | 0 | 0 | 0 |
| Citation hợp lệ | 23/23 | 23/23 | 23/23 |
| p50 / p95 một lượt đọc, 50 mẫu | 2,3 / 3,2 ms | 18,6 / 21,4 ms | 16,2 / 18,5 ms |

61 vector chiếm 105.896 byte theo `pg_column_size`; bảng chỉ chứa 61 vector đó cùng khóa chính chiếm 180.224 byte.
Container sidecar dùng khoảng 450 MiB sau khi đo.

Giới hạn: fixture được viết cùng lúc với cách xếp hạng nên có thiên lệch; ít truy vấn; không phải holdout kín; không
có tri thức thật; đo cục bộ, chưa đo VPS hay tải đồng thời. Trên bộ này `HYBRID` không hơn `SEMANTIC`. Kết quả chưa đủ
để đổi mặc định.

[Mô hình và giới hạn AI-KB01](internal-ip-knowledge-base.md)
