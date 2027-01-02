# PR 08 · AI Context Intelligence

`POST /api/v1/listing-reviews` nhận thêm `explain_context: true`. Khi có yêu cầu, trường `advisory` cho biết kết quả
giải thích hoặc lý do không có phản hồi AI. Đây là phần bổ sung vào hợp đồng review hiện có.
[ADR-145](../adr/ADR-145-review-a-listing-from-a-chat.md)

## Phạm vi dữ liệu và quyền

Review chạy scanner và ghi audit trước khi xử lý advisory. Mỗi lời giải thích trỏ về `feedback` của finding trong cùng
response. Phân tích giới hạn ở tối đa năm nguyên nhân được review trả về. Cổng strict, override, phê duyệt và các
trường risk/completeness của review vẫn lấy kết quả từ các luồng hiện có.

Operator cấp quyền theo UUID client. Listing review là API cấp client, nên PR này chỉ sử dụng catalog mà client
được phép dùng và bằng chứng từ request hiện tại. Các quyết định đã xác minh của tenant, corpus nội bộ và dữ liệu
workspace nằm ngoài phạm vi. API không cấp quyền theo project cho capability này.

Prompt `listing-context-1` nhận marketplace, bề mặt đã scan, kiểu match, dấu hiệu từ thông dụng hoặc tên quen thuộc,
mức liên quan theo nhóm Nice, tín hiệu từ hàng hóa/dịch vụ và mã bằng chứng thiếu. Nội dung title, mô tả, tags, chữ in, OCR, tên tài khoản, ID tenant,
serial, status và nội dung chính sách luôn ở ngoài prompt. Khi cần đối chiếu catalog, resolver chỉ tra các mark có
trong finding và kiểm tra cả source ID lẫn phiên bản scanner. TSDR do job đọc có thể báo xung đột, ví dụ catalog lưu
record còn hiệu lực nhưng TSDR gần đây báo DEAD. Model không tạo hoặc trả status. Resolver đối chiếu từ chỉ loại sản phẩm với một mẫu có giới hạn
trong hàng hóa/dịch vụ của chính serial và catalog đó. Prompt chỉ nhận tín hiệu có từ trùng. Việc không tìm thấy
trong mẫu được ghi nhận là thiếu bằng chứng.

Mỗi row model trả về phải khớp một finding và evidence handle cùng vị trí. Validator chặn trùng, thiếu row, sai kiểu,
JSON thừa, field ngoài schema và cách giải thích hoặc hành động không được bằng chứng cho phép. Server tạo câu Việt
hoặc Anh từ mã đã kiểm tra. Khi xung đột, lựa chọn duy nhất là ghi nhận chưa chắc chắn và chuyển người duyệt. Câu về
Nice khác nhóm vẫn yêu cầu xem hàng hóa hoặc dịch vụ liên quan. Nếu giải thích không thành công, caller vẫn nhận được
kết quả review và audit đã ghi.

Khi bật đọc chính sách, hệ thống dùng `AnalyzerPolicyRetrieval` và cấu hình pgvector/embedding hiện có với các truy vấn
policy cố định. Các link được lấy từ snapshot đã qua kiểm tra provenance, chỉ dùng để reviewer đọc thêm. Mỗi link đi
kèm phiên bản, chunk ID và hash nguồn. Ngữ cảnh cung cấp cho model không chứa nội dung truy xuất. Gap POLICY vẫn hiện
diện khi chưa có điều khoản được xác minh là áp dụng cho finding.
[ADR-011](../adr/ADR-011-policy-grounded-analyzer.md)

## Routing và ngân sách

| Điều kiện | Hành vi |
| --- | --- |
| Thiếu `explain_context` | Trả review theo hợp đồng cũ |
| Thiếu quyền client hoặc provider không được phép nhận dữ liệu listing | DISABLED |
| Không có finding phù hợp hoặc một match rõ ràng | NO_FINDINGS, hoặc NOT_NEEDED kèm giải thích do server viết |
| Catalog thiếu, chưa hoàn tất, cũ hoặc khác snapshot | ABSTAINED |
| Nhiều finding, từ thông dụng, match ngữ cảnh, Nice chưa rõ, tên nổi tiếng hoặc chữ in | Xem xét gọi model sau khi qua budget |
| Provider lỗi, hết quota, JSON hoặc evidence sai | Trả trạng thái fallback và giữ kết quả review |

Cấu hình mặc định `LISTING_GUARD_LLM_CONTEXT_TENANTS` trống. Cụm API giới hạn hai advisory đồng thời mỗi tiến trình,
8 giây cho toàn bộ bước advisory, và 3 giây cho mỗi provider (đổi bằng `LISTING_GUARD_LLM_CONTEXT_TIMEOUT`, từ 500 ms đến 7 giây,
[ADR-148](../adr/ADR-148-ai-usage-routing-and-staging-evaluation.md)). Thứ tự failover và quota của provider dùng `LlmClient`.
Mỗi lần gọi model giới hạn tối đa 512 output token và 8.192 byte prompt mặc định, bao gồm hướng dẫn và schema.
Quota client mặc định 20 lượt mỗi ngày UTC, đặt bằng
[`LISTING_GUARD_LLM_CONTEXT_REQUESTS_PER_TENANT_DAY`](../quality/ai/runtime-ops01.md). PostgreSQL giữ quota theo ngày UTC
cho cả giải thích listing và thiết kế, kể cả khi API khởi động lại. Mỗi lượt gọi provider, gồm cả failover, dùng một đơn vị.
`LISTING_GUARD_LLM_CONTEXT_MAX_CATALOG_AGE_DAYS` mặc định 45 ngày.

Copilot của một listing ([ADR-149](../adr/ADR-149-read-only-listing-copilot.md), mặc định tắt) đi cùng cửa này qua `ListingExplanation` cho các finding nhãn
hiệu đã lưu: cùng danh sách tenant, quota và purpose `listing-context`; model không nhận chữ của listing. Khi đọc tri thức được bật, Copilot đọc thêm hướng dẫn đã duyệt cho tối đa hai topic suy ra từ các finding đã giải thích
(AI-CP02), theo tenant và project của listing; phần này không gọi model.

Request không dùng cache câu trả lời. Usage của phản hồi nhận được gồm model, token input/output, độ trễ
và USD ước tính nếu khớp model được cấu hình qua `LISTING_GUARD_LLM_CONTEXT_PRICED_MODEL`,
`LISTING_GUARD_LLM_CONTEXT_INPUT_USD_PER_MILLION` và `LISTING_GUARD_LLM_CONTEXT_OUTPUT_USD_PER_MILLION`.
Số token của request thất bại hoặc bị hủy phụ thuộc dữ liệu provider trả về. Cờ policy reading mặc định tắt và
phải được duyệt cùng embedding provider trước khi bật.

AI-KB01 bổ sung trường tùy chọn `advisory.knowledgeReading` cho tenant thử nghiệm. Hướng dẫn và citation được
server dựng sau bước Context Intelligence, dựa vào knowledge đã lọc scope. [Kho tri thức IP nội bộ](internal-ip-knowledge-base.md)

## AI-CTX02 · Kế hoạch cho người duyệt

Mỗi dòng trong `advisory.explanations` có thêm `actionPlan`, trả lời bằng tiếng Việt hoặc tiếng Anh theo
`Accept-Language`:

| Câu hỏi | Trường |
| --- | --- |
| Đã nhận ra gì | `identified`, kèm `field`, `match`, `mark`, `serialNumber` |
| Vì sao đáng chú ý | `why` |
| Bằng chứng nào | `evidence`, cùng thứ tự với `evidenceReferences` |
| Còn chưa chắc gì | `uncertainty`, cùng thứ tự với `missingEvidence` |
| Xem phần nào | `review` |
| Cần thêm bằng chứng nào | `evidenceNeeded` |
| Người bán có thể đổi gì | `sellerOption` |

Server viết toàn bộ các câu từ bằng chứng của chính request. Model không viết và không chọn câu nào trong kế hoạch,
nên kế hoạch giữ nguyên khi model lỗi, hết quota hoặc không được gọi (NOT_NEEDED, ABSTAINED). `field`, `mark` và
`serialNumber` không đi vào prompt. `serialNumber` chỉ có khi catalog đang phục vụ xác nhận đúng record và nhãn đó chỉ
gồm một record; nhãn gộp nhiều record dùng chung danh sách nhóm Nice. Khi tất cả record của nhãn có kết quả USPTO
đã lưu ở trạng thái hết hiệu lực và còn trong cửa sổ kiểm tra, `evidenceReferences` có thêm `TSDR_STATUS_DEAD` và
`evidence` ghi tuổi của lần kiểm tra cũ nhất. Với tên nổi tiếng và mục watchlist, `identified` nói listing được liên hệ với tên
đó thay vì nói là trùng, vì finding có thể đến từ chữ viết sai, biệt danh hoặc alias. Kế hoạch không nêu mức rủi ro, độ tin cậy hay kết luận
pháp lý. DISABLED và BUSY vẫn không trả giải thích.

Giới hạn: kế hoạch chưa gắn finding với vùng ảnh cụ thể. Các dòng OCR và vùng của chúng nằm ở evidence của design check.

Rollback: bỏ trường `actionPlan`. Đây là phần thêm vào hợp đồng, không có migration hay cấu hình mới.

## Đánh giá và giới hạn

Bộ v1 và expected results của PR 07 được giữ nguyên. Test gate xuất thêm `production-context.json` dưới
`api/target/eval-listing/intelligence/` cho production parser và router với provider giả lập. Mode B dùng kết quả
scanner thật trên catalog tổng hợp. Mode C đưa thêm citation qua PolicyAnalyzer và fixture retrieval. Suite không
dùng API key hoặc gọi paid LLM. Xem cách chạy và baseline replay. [Đánh giá PR 07](ai-evaluation-foundation.md)

Kết quả lần chạy targeted trên Windows với Java 21 và mock provider:

| Mode | Ca | Kết quả | Provider attempts | Token vào / ra | USD giả lập |
| --- | ---: | --- | ---: | ---: | ---: |
| A · scanner | 32 | 31 COMPLETE | 0 | 0 / 0 | 0 |
| B · scanner + Context Intelligence | 32 | 28/28 HIGH giữ nguyên, 13 AVAILABLE, 19 trạng thái khác | 27 | 1.152 / 384 | 0,001920 |
| C · Context Intelligence + fixture PolicyAnalyzer | 11 | 4 AVAILABLE, 2 link qua xác minh citation | 9 | 384 / 128 | 0,000640 |

Mode B từ chối 11 phản hồi sai và ghi nhận 2 lỗi provider, 2 lần abstain, 2 lần không có finding, 1 lần hết budget và
1 lần disabled. Provider fixture dùng 48 input và 16 output token cho mỗi phản hồi, giá kiểm tra kế toán là 1 và
2 USD/triệu token. Thời gian đo cho bước advisory Mode B có p50 1,17 ms, p95 2,52 ms. Mode C chỉ có 11 mẫu, đo
riêng context sau khi xử lý citation trong fixture. Các số này mô tả bộ test chạy local.

| Ranh giới | Kiểm thử offline |
| --- | --- |
| Giữ nguyên risk, finding HIGH và audit | So sánh scanner snapshot trước/sau và HTTP review có/không yêu cầu advisory. Hai suite strict publication dùng Postgres thật qua Testcontainers. |
| JSON lỗi, schema sai, citation hoặc status bịa | Từ chối toàn bộ phản hồi. Chỉ hiện câu fallback và tham chiếu do server cung cấp. |
| Injection và tenant khác | Provider fixture kiểm tra các canary không xuất hiện trong prompt. Tenant ngoài allowlist không chạy resolver. Dữ liệu retrieval chỉ xuất hiện dưới dạng link snapshot. |
| Catalog lệch phiên bản, TSDR xung đột, OCR thiếu | Resolver từ chối ghép khác snapshot, đánh dấu gap và giới hạn kết luận khi có xung đột. |
| Provider lỗi, timeout, retry và budget | Fixture kiểm tra failover hữu hạn, quota client, cắt trước provider khi prompt vượt ngân sách và giữ audit khi không có advisory. |
| Tương thích client | OpenAPI sinh lại từ controller. Contract trước đó vẫn chạy qua SDK và MCP, cùng endpoint và tool hiện có. |

Review hiện nhận chữ in do seller cung cấp. Advisory phân biệt chữ in với OCR và logo chưa xác minh. Phân tích hình
ảnh, đọc toàn bộ nội dung goods/services và xác minh tình trạng đăng ký từng serial cần bằng chứng riêng. Judge cũ của ADR-036 vẫn là cấu hình độc lập. Khi operator bật judge đó, kết quả review tiếp tục theo semantics
hiện hành của scanner service. Câu trả lời
theo mẫu cho các dấu hiệu scanner không đo được khả năng hiểu ngữ cảnh ngôn ngữ của model. Test fixture cũng không
đo tải hỗn hợp trên VPS, giá thật, hoặc khả năng của project/role chưa có trong API review.

| Quyết định | Trạng thái |
| --- | --- |
| CI offline với dữ liệu tổng hợp | GO khi quality gates pass |
| Runtime VPS 8 GB RAM và SSD 160 GB | NO-GO đến khi đo latency, peak RAM, queue và quota trong tải thực |
| Live pilot | NO-GO đến khi duyệt dữ liệu, retention, tenant/project authorization và ngân sách, có blind holdout và IP reviewer, đo chất lượng model thật và xác minh runtime |

[Ngân sách VPS](vps-resource-budget.md) · [Lộ trình AI](ai-intelligence-roadmap.md)
