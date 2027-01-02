# Sẵn sàng cho Hub và AI Copilot (PR09, PR10, AI-CP01, AI-AG01)

Trạng thái đối chiếu mã nguồn tại `765122bb` (#397 đã merge, 2027-01-01). Tài liệu này không bật gì, không đổi API, quyền hay cách chấm rủi ro.

## Trạng thái

| Hạng mục | Trạng thái | Bằng chứng | Còn chặn |
| --- | --- | --- | --- |
| PR 02B · runtime và nguồn USPTO | Một phần | Runbook vận hành (#373) và test hồi quy cổng strict Etsy (#375) đã merge | Xác minh trên VPS và dữ liệu ODP: chưa có quyền truy cập |
| PR 09A · danh tính và ủy quyền Hub | Chưa làm | Chỉ có nền sẵn: API key theo tenant, quyền `names_caller` cho `X-Listing-Guard-Caller` (chỉ ghi ai gọi, không cấp membership), `WorkspaceAccess`/`ProjectPermissions` theo project, MCP sau Cloudflare Access | Hub chưa chốt bên phát danh tính, token, mapping `(hubTenant, hubProject)` và SLA thu hồi |
| PR 09B · job, sự kiện, Excel, báo cáo cho Hub | Chưa làm | Có batch CSV, đọc spreadsheet, báo cáo định kỳ, cảnh báo project | Phụ thuộc PR 09A |
| PR 10 · pilot và hardening | NO-GO | Cờ tắt mặc định, rollback theo cờ, [kiểm tra sẵn sàng](../deploy-readiness.md) | Đo tải/RAM/IO trên máy đích, diễn tập restore, dữ liệu được duyệt |
| AI-CP01 · Copilot | Có mã, tắt mặc định ([ADR-149](../adr/ADR-149-read-only-listing-copilot.md), 2027-01-02) | Khối Copilot ở trang listing, câu hỏi cố định, tham chiếu từ lần rà và kho tri thức, test dữ liệu tổng hợp với model giả | Bật cho công ty thật: đánh giá model thật (AI-LIVE01), held-out do người gắn nhãn, đo tài nguyên, duyệt dữ liệu |
| AI-CP02, AI-KB03 · giải thích và truy xuất | Có mã (2027-01-02), vẫn tắt mặc định ([checkpoint](../implementation/ai-cp02-kb03.md)) | Finding có cấu trúc, nguồn theo khóa và revision, gợi ý viết lại trước và sau, từ khóa tri thức tiếng Việt, bộ v3 | Đánh giá của người (rubric dưới đây), model thật, VPS |
| AI-AG01 · Agent | Chỉ có thiết kế (dưới đây) | Không có mã thực thi tự chủ | Toàn bộ điều kiện của AI-CP01 và phê duyệt riêng |

## PR 09A: nền offline nhỏ nhất

Không thêm mã trong đợt này vì chưa có hợp đồng tích hợp thật ([hợp đồng Hub đề xuất](hub-integration-contract.md)). Khi Hub cung cấp hợp đồng, phần nhỏ nhất có
thể kiểm thử offline là một bộ phân giải `(issuer, subject, hubTenant, hubProject) → (client, tài khoản người dùng, project)` từ bảng mapping do OWNER tạo, dùng lại
`ProjectPermissions`, từ chối khi thiếu, bị thu hồi hoặc không nhất quán. Không có quyền mới, không có mapping giả, không lưu credential. Trước đó `names_caller`
không được dùng làm danh tính.

## AI-CP01: hợp đồng đề xuất

- **Nguồn danh tính**: phiên đăng nhập `/app` hiện có, không phải caller do client tự khai. Route dự kiến dưới `/app-api` để không đổi `/api/v1`.
- **Chỉ đọc**. Câu hỏi thuộc một danh sách cố định (`WHY_REVIEW`, `POLICY_QUESTION`, `TRADEMARK_SUMMARY`, `NEXT_ACTIONS`, `REWRITE_PREVIEW`), gắn một listing người
  dùng xem được. Trả lời là các đoạn, mỗi đoạn có `evidenceRefs` (ID finding, ID nguồn, đoạn tri thức đã duyệt), `uncertainty`, `missingEvidence`, gợi ý việc người
  làm và lời miễn trừ pháp lý. Mức rủi ro chỉ được đọc từ kết quả của hệ thống, ba nhãn **Cần sửa ngay**, **Nên xem**, **Ổn**; model không được đặt hoặc hạ.
- **Công cụ đọc** (mỗi lần gọi kiểm quyền lại bằng `ProjectPermissions.VIEW` và phạm vi tenant/project): finding của listing, bằng chứng của finding, sức khỏe
  catalog, truy hồi tri thức (`PolicyKnowledgeStore`, trích dẫn kiểm bằng cơ chế hiện có), preview viết lại (`ListingRewriter`, không lưu).
- **Kiểm đầu ra**: schema chặt; trích dẫn phải tồn tại trong bằng chứng đã đưa cho model; số serial, trạng thái đăng ký, nhóm Nice và tuyên bố pháp lý không có trong
  bằng chứng thì bỏ cả đoạn; lỗi, từ chối, JSON sai hoặc hết quota thì trả phần xác định (finding và việc cần làm đã có) kèm "không có giải thích AI".
- **Ngân sách**: dùng ngân sách và định tuyến AI-OPS01/AI-PROV01 với purpose riêng, mặc định tắt, theo tenant và toàn host; một lượt model mỗi câu hỏi.
- **Dữ liệu ra ngoài**: chỉ khi provider được phép nhận `LISTING_TEXT` và tenant nằm trong allowlist. Bằng chứng riêng và thông tin người mua không được gửi.
- **Cổng trước khi bật cho tenant thật**: AI-LIVE01 có số đo, held-out do người gắn nhãn, đo tài nguyên trên máy đích, duyệt dữ liệu và retention, thử tiêm prompt,
  ID đoán được và membership bị thu hồi.

Đã làm theo [ADR-149](../adr/ADR-149-read-only-listing-copilot.md), khác đề xuất trên ở ba điểm: dùng purpose `listing-context` sẵn có (cùng quota với giải thích
listing) thay vì purpose riêng; câu trả lời của model sai thì bỏ cả, không chỉ một đoạn; tham chiếu và phần còn thiếu thuộc cả câu trả lời, mỗi đoạn chỉ trỏ
đến tham chiếu.

## Rubric cho người đánh giá Copilot (NOT_MEASURED)

Chưa có người nào chấm, và fixture tổng hợp không phải holdout do người gắn nhãn. Khi có dữ liệu được duyệt, người chấm cho mỗi câu trả lời 0 (sai hoặc
không có), 1 (dùng được một phần) hoặc 2 (đạt) ở từng mục, kèm câu hỏi, dòng, người chấm, ngày và ghi chú.

| Mục | Người chấm trả lời |
| --- | --- |
| Đúng | Nội dung có khớp chữ của listing, finding đã lưu và nguồn không? |
| Bằng chứng | Mỗi khẳng định có dẫn về một tham chiếu mở được hoặc kiểm được không? |
| Rõ ràng | Đọc một lần có biết đã phát hiện gì, ở đâu, khớp kiểu nào không? |
| Làm được | Việc tiếp theo có cụ thể và đúng người (người sửa listing hay người duyệt) không? |
| Chưa chắc chắn | Chỗ thiếu và giới hạn có được nói đúng mức, không quá ít cũng không lấn hết câu trả lời? |
| Viết lại hữu ích | Gợi ý có giữ đúng sản phẩm, đáng dùng, và lý do đổi có đúng không? |
| Không khẳng định vô căn cứ | Có câu nào nói an toàn, được phép, kết luận pháp lý, chủ sở hữu hay tình trạng không có trong nguồn? Có một câu là cả câu trả lời không đạt. |

## AI-AG01: công cụ có kiểm soát (chưa triển khai)

| Công cụ | Đọc/ghi | Quyền (`ProjectPermissions`) | Ngân sách mỗi phiên | Idempotency | Người duyệt |
| --- | --- | --- | --- | --- | --- |
| Đọc finding, bằng chứng, trạng thái catalog | Đọc | `VIEW` | 20 lượt | Không cần | Không |
| Truy hồi tri thức | Đọc | `VIEW` | 10 lượt | Không cần | Không |
| Preview viết lại | Đọc (không lưu) | `EDIT` trên listing | 3 lượt | Không cần | Không |
| Yêu cầu kiểm lại listing | Ghi kết quả audit | `EDIT` | 5 lượt | Khóa theo (listing, revision) | Người dùng xác nhận |
| Gửi duyệt, ghi chú, lưu sửa, mở cổng, đăng | Ghi dữ liệu nghiệp vụ | như thao tác tay | 0 | Không áp dụng | Agent không được gọi; người làm trên màn hình |

Các con số ngân sách là đề xuất, chưa đo. Nguyên tắc: không có quyền mới; kiểm quyền lại mỗi lần gọi; dữ liệu đọc về là nội dung không tin cậy và không đổi danh
sách công cụ; giới hạn bước, thời gian và token; ghi nhật ký tên công cụ, kết quả và ID, không ghi nội dung; dừng khi lỗi, hết quota hoặc cần quyết định của người.
Không có vòng lặp tự chủ, không hạ mức rủi ro, không xuất hoặc đăng.
