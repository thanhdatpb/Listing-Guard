# Đề xuất chính sách strict cho Task 02

1. **P0, chứng cứ catalog.** Thêm attestation bất biến theo version gồm loại nguồn, checksum manifest, ngày/chuỗi file, phạm vi class/status POD US và số entry. Dùng dữ liệu đã xác minh để phân biệt môi trường thật và demo. Kiểm normalization, những tệp cần thiết và count > 0. Mỗi lần phục vụ có generation riêng. Chủ quy trình xác định ngưỡng tuổi và độ phủ có nguồn, lịch sử và người phê duyệt.
2. **P0, chữ ký quét và gate chung.** Thêm chữ ký versioned cho generation, normalization, ruleset, watchlist client/project, profile, template và từng loại input xuất. Dùng một snapshot phục vụ cho text listing và các phần bổ sung trong mỗi audit. Bằng chứng COMPLETE đòi hỏi quét hết các phần bắt buộc, có catalog đã xác nhận và chữ ký hiện hành. Gate strict giữ lại kết quả thiếu/bị lỗi/stale, catalog unavailable, NO_PLAN, WATCHLIST_ONLY, reason cũ, ảnh bắt buộc chưa đọc và audit tắt. Audit lịch sử chưa có chữ ký đi qua re-audit.
3. **P0, bao phủ đầu ra.** Dùng gate chung ở ready, gửi duyệt, duyệt, duyệt lô và xuất cuối với mọi medium/family/re-export. Gắn Amazon Custom và mapping vào input và approval. Tách template sạch khỏi file đính kèm nhập, giữ sheet lookup theo danh sách cho phép và chỉ ghi payload đã xét. Giữ file gỡ hàng dưới quy trình giảm tiếp xúc riêng. Các report, quick check và bản sao quản trị có quyền và nhãn theo mục đích.
4. **P0, khóa và revalidation.** Dùng ID preview lưu snapshot server-side theo tenant/actor/account, tập ID/hash, Custom hash, scope/template và generation. Final export giữ khóa account rồi đọc token, phiên bản hàng và generation, từ chối khi snapshot đổi kể cả cùng count. Phối hợp generation và gate trong transaction để tránh race với activation, với thứ tự khóa nhất quán. Nếu được phép xuất một phần, token ghi đúng tập đã hiển thị và phải tuân quy tắc family.
5. **P1, override và sự cố.** Tách ngoại lệ trên finding trong audit COMPLETE khỏi thiếu bằng chứng. Gắn override với quyền, hash, generation, lý do, hạn và audit log. Khi mất catalog, hiện lý do giữ lại, báo người vận hành, cho worker retry với backoff. Kiểm chứng ghi cảnh báo project và việc gửi email độc lập.
6. **P1/P2, rollout và scorer.** Chạy shadow eligibility cho tenant pilot, quan sát các quyết định lệch và canary với dữ liệu tổng hợp. Giữ characterization song song với policy mới trong giai đoạn chuyển đổi. Scorer có đánh giá và rollout riêng theo ADR-092.

## Tiêu chí nghiệm thu

- Đổi catalog/watchlist/ruleset giữa preview hoặc review và final → bằng chứng cũ hết hiệu lực ngay. Re-audit dùng đúng generation mới.
- Catalog trống, lỗi DB, thiếu quyền, thiếu plan, source attestation thiếu hoặc ảnh bắt buộc chưa đọc → gate strict giữ cả approval và file publish.
- Lô có phần hợp lệ, family có child lỗi, Custom đổi, listing EXPORTED/LIVE và preview có tập thay đổi cùng count → mỗi hàng xuất khớp snapshot đã duyệt.
- Giả lập save/activation/export đồng thời và worker restart. Retry không nhân đôi dấu xuất/cảnh báo. Quyết định và thông tin truy vết giữ đúng tenant.
- Số đo chất lượng catalog có nguồn, phạm vi và người phụ trách. Triển khai không đòi đổi scorer để vượt các gate mới.

Đối chiếu [ma trận hiện tại](03-export-eligibility-matrix.md), [rủi ro](04-risk-register.md) và [runbook](05-vps-verification-runbook.md).
