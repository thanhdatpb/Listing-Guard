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
3. PostgreSQL xếp mỗi tài liệu một chunk bằng `ts_rank` (chia theo độ dài đoạn) trên nội dung với từ khóa cố định
   theo topic (AI-KB03: từ tiếng Anh khớp theo tiền tố, cụm tiếng Việt khớp các âm tiết liền nhau). Topic được
   gắn khi duyệt fixture. Điểm lexical phân thứ tự và có thể bằng 0. Với historical disposition có outcome, ưu tiên
   section quyết định review. Thứ tự giữa các tài liệu dùng authority, độ cụ thể project/product/brand, lexical score và ID.
   Trả tối đa 3 nguồn; các tài liệu có cùng nội dung đoạn và cùng disposition chiếm một chỗ. Khi thấy cả `ACCEPTED_IN_CASE` và `REJECTED_IN_CASE` trong phạm vi ứng viên, trả hai nguồn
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

## AI-KB02 · Xếp hạng semantic và hybrid

`listing-guard.policies.knowledge.retrieval` (`LISTING_GUARD_POLICIES_KNOWLEDGE_RETRIEVAL`) chọn `LEXICAL` (mặc định),
`SEMANTIC` hoặc `HYBRID`. Điều kiện đủ tư cách, giới hạn 40 ứng viên, phát hiện `CONFLICT`, abstain, tối đa 3 nguồn và
kiểm citation giống nhau ở cả ba. Chế độ chỉ đổi thứ tự của phần đã đủ tư cách: authority, rồi project, product, brand
vẫn đứng trước điểm, sau đó đến ID; case có outcome vẫn được trích section quyết định review.

- `SEMANTIC`: độ tương đồng cosine giữa vector của chunk và vector của một câu hỏi do server viết sẵn cho topic, thêm
  token product khi hợp lệ. Không văn bản listing nào được embed.
- `HYBRID`: reciprocal rank fusion (k = 60; Cormack, Clarke và Büttcher, 2009) của thứ hạng `ts_rank` và thứ hạng tương
  đồng, tính theo tài liệu: mỗi tài liệu lấy điểm từ khóa cao nhất và độ tương đồng cao nhất trong các chunk được xét,
  còn chunk được trích là chunk có hạng kết hợp cao nhất. Bằng điểm thì chia cùng một hạng, nên tài liệu không khớp từ
  khóa nào không bị xếp theo ID.

Vector do AI sidecar cục bộ sinh (`all-MiniLM-L6-v2` pin theo revision, 384 chiều, ADR-081) và nằm ở bảng
`knowledge_chunk_vector` (V129), tách khỏi vector 768 chiều của corpus policy. Mỗi dòng gắn `model_id` và checksum của
chunk, nên vector của model khác hoặc của nội dung cũ không được đọc. Chunk dài hơn 8.000 ký tự chỉ được embed phần
đầu (model chỉ đọc 256 word piece đầu). Không có chỉ mục gần đúng: một lượt đọc chỉ so các chunk của tối đa 40 tài
liệu. Không có sidecar hoặc còn một chunk ứng viên chưa có vector hiện hành thì lượt đọc đó xếp `LEXICAL`. Câu hỏi
không được trả lời trong 1 giây thì lượt đọc đó, và các lượt trong 5 giây tiếp theo, xếp `LEXICAL`.

Vector được tạo ngay sau khi nạp fixture (khi chế độ khác `LEXICAL` và có sidecar), hoặc bằng lệnh của operator. Lệnh
tạo tối đa 2.000 chunk còn thiếu của một tenant đang hoạt động mỗi lượt; chạy lại đến khi báo 0. Sidecar chỉ có trong
mạng nội bộ của Compose, nên chạy job `ingest` trong mạng đó (sau khi đã build image `api`):

```bash
docker compose --profile ai up -d --wait ai-sidecar
docker compose --profile ai run --rm -e LISTING_GUARD_AI_SIDECAR_BASE_URL=http://ai-sidecar:8000 ingest \
  --listing-guard.knowledge.fixture-tenant="$FIXTURE_TENANT_UUID" \
  --listing-guard.knowledge.fixture-marketplace=ETSY \
  --knowledge-index
```

`docker-compose.prod.yml` không có job `ingest`: kho này mới chỉ nạp fixture trên database kiểm thử.

Rollback: đặt lại `LEXICAL` rồi khởi động lại API; bảng vector có thể để nguyên, không cần migration ngược. Chỉ mới
đo trên fixture tổng hợp ([đánh giá](internal-ip-knowledge-evaluation.md)), nên môi trường phục vụ giữ `LEXICAL`.

## AI-KB03 · Từ khóa, bản trùng, vector

- Từ khóa topic là chuỗi `to_tsquery('simple')` do server viết trong mã, không lấy từ người dùng hay tài liệu. Trước đó
  chỉ có từ tiếng Anh đúng dạng gốc, nên ghi chú tiếng Việt và biến thể từ xếp sau tài liệu nhiễu.
- Đoạn trùng nội dung (cùng checksum chunk và cùng disposition) chỉ chiếm một trong ba chỗ. Bản được trích là bản xếp
  đầu; các bản còn lại nằm trong `Reading.sameText` và Copilot nêu kèm, nên không mất nguồn. Hai kết luận trái nhau
  khác disposition nên không bị gộp, và cách phát hiện `CONFLICT` không đổi.
- Vector được tạo theo lô 64 chunk: lượt chạy dừng giữa chừng giữ các lô đã ghi, lượt sau làm tiếp. `--knowledge-index`
  in số vector đã ghi và số còn thiếu. Chunk đổi nội dung hoặc đổi model được tính là thiếu.
- API giữ trong bộ nhớ tối đa 128 vector câu hỏi. Câu hỏi do server viết từ topic và token product, không có tenant hay
  nội dung listing, nên mỗi câu chỉ gọi sidecar một lần cho mỗi tiến trình.
- Copilot (AI-CP02) đọc qua cùng `PolicyKnowledgeStore` với project của listing, tối đa hai topic cho một câu trả lời,
  và ghi khóa tài liệu, revision, domain và outcome của từng nguồn.
- Không có migration mới. Model tiếng Anh đã pin yếu với ghi chú tiếng Việt ([đánh giá](internal-ip-knowledge-evaluation.md)),
  nên mặc định vẫn là `LEXICAL`.

## Điều kiện dữ liệu sản xuất

Trước pilot phải có chủ dữ liệu và người duyệt IP, quyền lưu trữ và mục đích sử dụng cho từng nguồn, kiểm tra URL
và hiệu lực ở nguồn chính thức, phân quyền API theo tenant/project, scope riêng cho review và lịch audit duyệt,
phê duyệt hoặc thu hồi. Cần quy định thời hạn giữ revision, thu hồi và xóa bản sao/backup, quyền đọc nguồn gốc,
lịch soát lại hồ sơ và xử lý yêu cầu xóa. Dùng nguồn đã làm sạch quyền riêng tư, loại thông tin khách hàng và nhân viên,
credential, secret, token và listing chưa được phê duyệt. Nội dung case đang điều tra cần kiểm duyệt riêng.

Fixture không chứng minh chất lượng pháp lý, chất lượng tìm theo nghĩa trên tri thức thật, hiểu xung đột trong văn bản
hoặc tải VPS.
Knowledge reading của API thử nghiệm chạy khi Context Intelligence có phần giải thích cho finding. Takedown và remediation có
fixtures, schema và truy xuất, chưa có điểm tích hợp reviewer riêng. Đánh giá production cần holdout kín do IP
reviewer giữ và benchmark trên corpus được cấp phép.

| Quyết định | Điều kiện |
| --- | --- |
| GO cho maintainer review | Bộ test offline, hợp đồng API, migration và CI đạt. |
| GO cho fixture trong database biệt lập | Cấp quyền job cho operator, dùng catalog giả lập và mock provider. |
| NO-GO cho corpus thật và production pilot | Cần quyền dữ liệu, duyệt IP, luồng truy cập nguồn có phân quyền, holdout kín, benchmark tải và chi phí trên VPS. |
| NO-GO cho thay đổi strict gate hoặc phát hành | Nằm ngoài phạm vi advisory. |
