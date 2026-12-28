# AI-KB01 · Kho tri thức IP nội bộ

AI-KB01 mở rộng corpus Policy RAG để reviewer nhận hướng dẫn và tham chiếu theo từng finding trong
`POST /api/v1/listing-reviews`. Scanner và audit chạy trước. Context Intelligence giải thích finding bằng các mã
allowlist, sau đó kho tri thức thêm gợi ý đọc nguồn. Kết quả chính thức giữ ba mức **Cần sửa ngay**, **Nên xem**,
**Ổn**. Tham chiếu trong advisory không cấp quyền duyệt, mở strict gate, phát hành hay tự tạo whitelist.

[Context Intelligence](ai-context-intelligence.md) · [Policy RAG](../adr/ADR-011-policy-grounded-analyzer.md) ·
[Đánh giá AI-KB01](internal-ip-knowledge-evaluation.md)

## Mô hình và thẩm quyền

V123 mở rộng `policy_document` và dùng lại `policy_chunk`. ID, reference, title, marketplace, version, checksum
và thời điểm ingest nằm tại các cột đã có. Bản ghi bổ sung có client, project tùy chọn, khóa tài liệu, domain,
authority, trạng thái duyệt, reviewer reference, ngày hiệu lực, ngày hết hạn, ngày thu hồi, topic, product, khóa brand tùy chọn và
disposition. Ngày hết hạn và thu hồi là mốc loại trừ theo UTC. FK ghép project/client ngăn liên kết sang tenant khác.

Domain bao gồm policy marketplace, nguồn tham khảo IP, SOP, takedown, quyết định review, feedback báo nhầm,
hướng dẫn brand, hướng dẫn sản phẩm/danh mục, tài liệu đào tạo seller và ví dụ remediation. Case được chia thành
finding gốc, bằng chứng khi duyệt, quyết định, lý do, catalog/ruleset, xử lý và thời điểm review. Dữ liệu audit,
feedback và takedown đang vận hành không được nhập ngầm vào corpus. Một case cũ mô tả quyết định tại thời điểm
đó, với điều kiện và phiên bản của chính case. Hướng dẫn riêng cho brand dùng khóa băm của tên chuẩn hóa;
review chỉ tạo khóa từ exact match đã đối chiếu catalog và source ID.

| Authority | Cách dùng |
| --- | --- |
| `OFFICIAL_SOURCE` | Policy marketplace chính thức đi qua kiểm tra provenance của `AnalyzerPolicyRetrieval`. Tài liệu tham khảo IP phải được xác minh trước khi mở pilot. |
| `APPROVED_INTERNAL_SOP` | Hướng dẫn quy trình nội bộ có kiểm duyệt. |
| `REVIEWED_HISTORICAL_CASE` | Bối cảnh quá khứ. Disposition chỉ mô tả outcome của case. |
| `EMPLOYEE_FEEDBACK`, `UNVERIFIED_NOTE` | Loại khỏi advisory. Muốn dùng làm case cần lập hồ sơ mới qua quy trình duyệt riêng. |
| `SYNTHETIC_FIXTURE` | Dữ liệu kiểm thử. Ngay cả fixture thuộc domain policy hoặc SOP vẫn giữ authority synthetic. |

Corpus hiện chỉ nhận `SYNTHETIC_FIXTURE` qua đường import mới. Các enum còn lại định nghĩa hợp đồng cho nguồn
sau khi được duyệt. Search chính thức lọc thành viên corpus cũ trước retrieval, cả search debug lẫn analyzer và benchmark.

## Nạp và thu hồi fixture

Chạy job `ingest` hiện có trên database kiểm thử có tenant đã tạo. Giữ mặc định tắt trong môi trường phục vụ.
Chỉ operator có quyền chạy job và ghi vào database mới gọi được thao tác. Scope đến từ cấu hình của operator.
JSON chỉ chứa metadata tài liệu. Job dùng chung heavy-job slot `POLICY_INGEST`.

```bash
java -jar api/target/listing-guard-api.jar --spring.profiles.active=ingest \
  --listing-guard.embedding.provider=none \
  --listing-guard.knowledge.fixture-tenant="$FIXTURE_TENANT_UUID" \
  --listing-guard.knowledge.fixture-marketplace=ETSY \
  --knowledge-fixture=eval/listing/knowledge/v1/regression/ocr-finding.json
```

Cùng scope, dùng `--knowledge-retire=ocr-finding:1` để thu hồi revision 1. Với project thử nghiệm, operator
truyền thêm `--listing-guard.knowledge.fixture-project=<uuid>` của project đang hoạt động cùng tenant.
Mỗi lần chạy xử lý một file JSON cục bộ tối đa 24.000 byte và 32 chunk. JSON không chấp nhận field lạ, key trùng
hoặc enum số. Nội dung chuẩn hóa Unicode NFC và khoảng trắng. Các trường mã dùng token giới hạn, loại ký tự
điều khiển và định dạng ẩn trong nội dung. `PolicyChunker` dùng cấu hình chung, mặc định 1.500/200 ký tự.
Tùy chọn `hashing` lưu vector 768 chiều bằng provider offline với kiểm tra số lượng, kích thước và giá trị hữu hạn.
`none` lưu chunk lexical. Job fixture từ chối provider nối mạng.

Checksum của document được tính trên JSON tài liệu đã chuẩn hóa, gồm nội dung và metadata. Mỗi chunk giữ
checksum của chính đoạn văn bản đã lưu. Replay một revision chuẩn hóa trùng trả `UNCHANGED` và giữ nguyên chunk ID. Thay đổi nội dung, metadata duyệt hoặc
embedding pipeline của một revision đã nạp cần revision mới để giữ provenance. Revision `PENDING` chưa thay thế bản
đang phục vụ. Revision đã duyệt mới thay thế tại ngày hiệu lực và giữ lịch sử trong DB. Cùng tenant, hai lượt ghi
được tuần tự hóa tại hàng tenant, kiểm lại replay trong transaction. Lỗi embedding xảy ra trước khi ghi.
Lỗi ghi chunk rollback cả revision lẫn lịch thu hồi bản trước. Thu hồi bản mới không khôi phục bản cũ.

## Truy xuất và citation

1. `ReviewContextEvidence` dùng catalog, Nice, TSDR và goods evidence của PR 08 để tạo fact. Authenticated client
   được lấy từ API key. Chat review không cấp scope project, nên chỉ đọc tài liệu toàn tenant. Đường đọc có project
   đã được xác thực chỉ thấy project đó và tài liệu toàn tenant.
2. `PolicyKnowledgeStore` lấy tối đa 41 ứng viên theo tenant, marketplace, project, topic, product, brand, approval,
   authority và hiệu lực. Giới hạn phục vụ là 40. Vượt giới hạn trả `ABSTAINED` để tránh bỏ sót xung đột.
3. PostgreSQL xếp mỗi tài liệu một chunk bằng `ts_rank` trên nội dung với từ khóa cố định theo topic. Topic được
   gắn khi duyệt fixture. Điểm lexical phân thứ tự và có thể bằng 0. Với historical disposition có outcome, ưu tiên
   section quyết định review. Thứ tự giữa các tài liệu dùng authority, độ cụ thể project/product/brand, lexical score và ID.
   Trả tối đa 3 nguồn. Khi thấy cả `ACCEPTED_IN_CASE` và `REJECTED_IN_CASE` trong phạm vi ứng viên, trả hai nguồn
   đối lập cùng trạng thái `CONFLICT` và yêu cầu người duyệt. Hệ thống dùng nhãn outcome có kiểm duyệt để phát hiện
   xung đột, chưa suy luận mâu thuẫn trong văn bản.
4. Citation kiểm ID, version, nguồn, checksum chunk và đoạn trích có thật trong chính snapshot đã lọc. Response
   chỉ chứa document/chunk ID, version, domain, authority, disposition và hash. Reviewer được cấp quyền có thể
   đối chiếu source/chunk tại DB kiểm thử. API không xuất nội dung nguồn, title, reviewer ID hoặc excerpt vào
   advisory. Hướng dẫn là câu VI/EN do server dựng theo topic và trạng thái; verdict LLM không cấp citation.
5. Thời gian mỗi truy vấn tối đa 600 ms phía DB, trong deadline advisory của PR 08. Dùng chung hai slot advisory
   và ngân sách request của `LlmClient`. Không dùng cache knowledge nên expiry/retire áp dụng ở lần đọc tiếp theo.
   Khi thiếu nguồn, citation sai provenance hoặc candidate overflow, kho tri thức abstain. Lỗi truy xuất báo
   unavailable. Phần deterministic đã chạy trước và kết quả riêng của policy reading vẫn được giữ.

Giữ pgvector cho corpus policy cũ, tái dùng cột vector khi kiểm thử embedding. Các chủ đề fixture có nhãn hữu hạn
và đánh giá lexical scoped đã có thể chạy offline, nên không thêm vector ranking/hybrid cho đường knowledge.
Việc gắn topic thủ công và giới hạn ứng viên giúp tránh chi phí bổ sung trên ngân sách VPS 8 GB RAM / 160 GB SSD.

## Điều kiện dữ liệu sản xuất

Trước pilot phải có chủ dữ liệu và người duyệt IP, quyền lưu trữ và mục đích sử dụng cho từng nguồn, kiểm tra URL
và hiệu lực ở nguồn chính thức, phân quyền API theo tenant/project, scope riêng cho review và lịch audit duyệt,
phê duyệt hoặc thu hồi. Cần quy định thời hạn giữ revision, thu hồi và xóa bản sao/backup, quyền đọc nguồn gốc,
lịch soát lại hồ sơ và xử lý yêu cầu xóa. Dùng nguồn đã làm sạch quyền riêng tư, loại thông tin khách hàng và nhân viên,
credential, secret, token và listing chưa được phê duyệt. Nội dung case đang điều tra cần kiểm duyệt riêng.

Fixture không chứng minh chất lượng pháp lý, semantic search, hiểu xung đột trong văn bản hoặc tải VPS.
Knowledge reading của API thử nghiệm chạy khi Context Intelligence có phần giải thích cho finding. Takedown và remediation có
fixtures, schema và truy xuất, chưa có điểm tích hợp reviewer riêng. Đánh giá production cần holdout kín do IP
reviewer giữ và benchmark trên corpus được cấp phép.

| Quyết định | Điều kiện |
| --- | --- |
| GO cho maintainer review | Bộ test offline, hợp đồng API, migration và CI đạt. |
| GO cho fixture trong database biệt lập | Cấp quyền job cho operator, dùng catalog giả lập và mock provider. |
| NO-GO cho corpus thật và production pilot | Cần quyền dữ liệu, duyệt IP, luồng truy cập nguồn có phân quyền, holdout kín, benchmark tải và chi phí trên VPS. |
| NO-GO cho thay đổi strict gate hoặc phát hành | Nằm ngoài phạm vi advisory. |
