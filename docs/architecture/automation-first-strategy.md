# Chiến lược Trademark Intelligence ưu tiên tự động hóa

Phạm vi là audit mã nguồn và thiết kế tại `f90f6b9a8daf300cca904e8caa61a6159713cf2e` trên `origin/main`. Tài liệu này đề xuất hướng phát triển. Tình trạng triển khai và bằng chứng được ghi trong [ma trận năng lực](current-capability-matrix.md).

## Ranh giới sản phẩm

| Company Hub | Listing Guard |
| --- | --- |
| Sở hữu danh tính nhân viên, phòng ban, vòng đời project và membership. | Sở hữu catalog, scanner, ruleset, audit, bằng chứng và tính đầy đủ của kiểm tra. |
| Điều phối công việc, sửa listing, phê duyệt nghiệp vụ và luồng phản hồi. | Tự động nhập dữ liệu, kiểm tra lại, lưu findings, phát tín hiệu cảnh báo và đánh giá điều kiện xuất ở các luồng Listing Guard. |
| Hiển thị kết quả trong giao diện chung và gọi API từ backend. | Cung cấp API, Java SDK và công cụ MCP có quyền giới hạn. Duy trì React Console cho luồng hiện có, vận hành và khắc phục lỗi. |

Đóng băng đầu tư UX riêng và Chrome Extension. Giữ mã frontend, đường đăng nhập, khả năng vận hành và các kiểm tra hồi quy hiện hành. Khi Hub tiếp nhận một luồng, duy trì tương thích theo [ADR-022](../adr/ADR-022-api-contract-and-compatibility.md). Không mở thêm một giao diện nghiệp vụ để phục vụ roadmap này.

## Mô hình triển khai đề xuất

- Giữ Spring Boot modular monolith và PostgreSQL hiện có. Phân ranh module bằng hợp đồng nội bộ gồm catalog lifecycle, kiểm tra quyết định, audit, cảnh báo, AI và tích hợp Hub. Tận dụng các module Maven hiện có. Chạy import nặng trong job một lần trên Compose, dùng chung adapter và importer với pipeline hiện tại.
- Dùng PostgreSQL cho trạng thái job, lease, checkpoint và outbox khi triển khai. Giữ `AuditStore.claim` và `AuditWorker` cho audit listing. Giữ `UsptoSyncJob.run` và khóa catalog cho công việc nhập. Lịch host có thể đánh thức cùng worker, với một lịch sở hữu mỗi loại job. Cần kiểm thử replay trước khi đổi lịch. [AuditStore.java](../../api/src/main/java/com/thanhdatpb/listingguard/api/workspace/audit/AuditStore.java) [AuditWorker.java](../../api/src/main/java/com/thanhdatpb/listingguard/api/workspace/audit/AuditWorker.java) [UsptoSyncJob.java](../../api/src/main/java/com/thanhdatpb/listingguard/api/trademark/sync/UsptoSyncJob.java) [TrademarkCatalogLock.java](../../api/src/main/java/com/thanhdatpb/listingguard/api/trademark/TrademarkCatalogLock.java)
- Tách yêu cầu đồng bộ nhẹ khỏi xử lý dài. Backend Hub nhận ID tra cứu hoặc kết quả nhỏ có trạng thái đầy đủ. Re-audit, tải dữ liệu và phân tích AI chạy với giới hạn riêng. Không thêm Kafka, Kubernetes, Redis hay vector database riêng.
- Giữ `StrictTrademarkVerification.read` và `ListingStatusService` làm nguồn quyết định eligibility. Đọc kết quả phân tích AI, review nghiệp vụ, mức rủi ro và trạng thái xác minh như các trường độc lập. Xuất thông qua cổng hiện hành theo ADR-106. [StrictTrademarkVerification.java](../../api/src/main/java/com/thanhdatpb/listingguard/api/workspace/StrictTrademarkVerification.java) [ListingStatusService.java](../../api/src/main/java/com/thanhdatpb/listingguard/api/workspace/ListingStatusService.java) [ADR-106](../adr/ADR-106-complete-trademark-verification-for-publication.md)
- Áp dụng phạm vi tenant/project/account cho dữ liệu listing, cache, trạng thái job, sự kiện và thống kê. Giữ catalog USPTO công khai dùng chung về mặt dữ liệu và lịch kích hoạt theo cấu hình hiện có. Công cụ MCP dùng API, không truy cập PostgreSQL. [WorkspaceAccess.java](../../api/src/main/java/com/thanhdatpb/listingguard/api/workspace/WorkspaceAccess.java) [ToolCatalog.java](../../mcp-server/src/main/java/com/thanhdatpb/listingguard/mcp/ToolCatalog.java)

Luồng mục tiêu là nguồn USPTO → xác minh bản phát hành → dựng catalog ứng viên → kiểm tra sức chứa và tính đầy đủ → kích hoạt có kiểm soát → xác minh scanner đang phục vụ → lập kế hoạch kiểm tra lại → audit listing qua scanner hiện có → findings và cảnh báo có định danh → Hub. Mỗi audit có thông tin phiên bản và nguồn bằng chứng. Giải thích AI là một bước tùy chọn sau audit.

## Roadmap triển khai theo phụ thuộc — PROPOSED

| PR và phạm vi | Phụ thuộc và điểm mở rộng hiện có | Thay đổi dự kiến và kiểm thử nghiệm thu | Rollback và GO/NO-GO |
| --- | --- | --- | --- |
| **01 — Architecture documentation.** Chốt bảy tài liệu. | Audit mã nguồn hiện tại. Module và đường dẫn tham chiếu trong [ma trận năng lực](current-capability-matrix.md). | Chốt mô hình catalog, tài nguyên, shadow, AI và công cụ nhân viên. Test link, thuật ngữ, tham chiếu, diff giới hạn Markdown. | Revert commit docs. GO cho review khi quality gate đạt. Chờ review trước triển khai. |
| **02 — Runtime and source verification.** Thu bằng chứng đọc, bench cô lập. | 01, quyền ODP/TSDR và runtime được phê duyệt. `UsptoOdpCheckRunner`, `CatalogHealth`, Compose. | Xác minh watermark/phạm vi, catalog scanner, quota thực, connector và ngưỡng RSS/I/O/disk. Chạy source probe được phép, A/B fixture, benchmark và thử restore cô lập. Trả báo cáo đã khử nhạy cảm. | Dừng probe, thu hồi quyền tạm và xoá artifact thử theo retention. GO khi quyền và lịch thử đã chốt. NO-GO cho đường dữ liệu thật nếu provenance/coverage còn thiếu. |
| **03 — Catalog completeness gate.** Phòng ứng viên thiếu. | 01 để viết fixture. 02 để xác nhận source semantics trước khi cấu hình/bật thật. `UsptoSyncJob`, `CatalogActivations`, runtime. | Manifest, ledger và kiểm tra ứng viên. Test full nền, daily-only, missing/corrected file, HF không tương thích, status change, pin và canary sai version. | Quay về last-known-good, khóa auto-activation. GO merge khi fixture và cổng review đạt. GO runtime khi 02 đủ nguồn và ngưỡng. |
| **04 — Auto-sync checkpoint and recovery.** Bền vững qua restart. | 03 schema và state machine. Sync store, khóa catalog, cron và backup hiện có. | Checkpoint bền, admission, idempotency, reconcile mất ACK, retry có giới hạn. Test kill/restart giữa stage, writer cạnh tranh, corpus lớn và thiếu đĩa. | Tắt lịch mới, giữ manifest và chạy đường staging theo runbook. GO khi replay hội tụ và không nhân đôi activation. Bật production cần phép thử tài nguyên của 02. |
| **05 — Catalog change detection.** Chỉ ghi diff giữa hai generation. | 03 manifest. `trademark-scanner`, `DeltaOverlay`, version lookup. 04 là điều kiện để tiêu thụ diff tự động khi triển khai. | Diff theo serial trước/sau và chỉ báo phạm vi bị đổi. Test status/class/tombstone, fuzzy signals, out-of-order, snapshot không tương thích và replay. | Tắt phát diff, tiếp tục full audit. GO trên fixture sau 03. NO-GO nếu không có fallback full khi diff không chắc chắn. |
| **06 — Incremental re-audit shadow mode.** Thử lọc ứng viên. | 02 + 04 + 05 trước khi chạy shadow trên runtime. `AuditStore`, `AuditTriggers`, scanner, alerts. | Chạy full đối chứng, kiểm thử recall, alert, tenant, restart và dữ liệu xuất strict. Shadow không sửa eligibility và không gửi cảnh báo vận hành. | Tắt shadow, giữ full audit. GO thử shadow khi nguồn và tài nguyên đã xác minh. NO-GO bật incremental vận hành nếu chưa đạt [cổng chất lượng](incremental-monitoring-design.md#cổng-chất-lượng-shadow--proposed). |
| **07 — AI evaluation foundation.** Chuẩn hóa eval offline. | 01. `rag-analyzer`, `ListingEvalRunner`, eval fixtures. Không cần truy cập nguồn sản xuất để bắt đầu. | Gói fixture versioned, rubric, regression, token baseline và dữ liệu kiểm thử EN/VI. Test citation, nhiễu, thiếu model và zero gate impact. | Chạy bộ eval cũ, giữ artifact so sánh. GO ngay với dữ liệu tổng hợp. NO-GO dùng dữ liệu thật nếu chưa có phê duyệt và cấu hình lưu trữ. |
| **08 — AI Context Intelligence.** Giải thích dựa trên bằng chứng. | 07 và contract bằng chứng của 03 cho đường catalog mới. Judge/provider/Policy RAG. Có thể thử bằng fixture trước khi runtime được duyệt. | Resolver scope, structured explanation, citations, abstain và quota. Test provider lỗi, dữ liệu nhạy cảm, prompt injection, identity và equality của risk/gate. | Tắt analyzer và trả findings xác định, giữ audit. GO offline sau 07. NO-GO live nếu provider, retention hoặc đánh giá chưa đạt. |
| **09 — Company Hub and Employee Tools.** Read-only trước, sau đó job/event, Excel và báo cáo. | 01 cho schema/fixture. Cần Hub duyệt identity/mapping. 04 cho delivery tự động. 08 chỉ cần nếu bật Copilot context. REST/MCP/SDK, batch và báo cáo. | Contract capability, scope tenant/project, idempotency/outbox, adapter spreadsheet và quyền tải. Test SDK compatibility, replay, revoke, batch lẫn tenant, formula injection và tool authorization. | Tắt kết nối và thu hồi credential. Giữ REST/Console hiện tại. GO bắt đầu contract. NO-GO tích hợp thật nếu thiếu mapping/quyền/event replay. Chưa giao luồng publish. |
| **10 — Pilot and production hardening.** Pilot có giới hạn và runbook vận hành. | 02–06 và 09 cho các luồng core. 07–08 là cổng bổ sung nếu bật AI. Chủ nghiệp vụ và vận hành duyệt phạm vi. | Diễn tập rollback, backup/restore, restart, membership, strict export, alert dedupe, queue SLA và tracing trên môi trường cho phép. | Tắt cờ theo chức năng, về full audit, pin lại last-known-good và xác minh scanner. NO-GO nếu còn mục runtime thiết yếu UNKNOWN hoặc test critical thất bại. |

Mốc 02 dùng probe và báo cáo vận hành. Mốc 03–05 làm việc tuần tự theo hợp đồng manifest và schema. Có thể chuẩn bị PR 05 sau khi hợp đồng 03 ổn định, với PR 04 sở hữu sync store và PR 05 sở hữu module diff riêng. Tách PR 07 ở eval/fixtures và PR 09 ở contract/SDK khỏi phần catalog để làm song song với PR 02/03. PR 08 chỉ làm song song với PR 06 nếu giữ thay đổi ở adapter AI và dùng bằng chứng qua hợp đồng đọc đã chốt. Nếu phát sinh cùng migration, registry hay `AuditStore`, giao một PR sở hữu thay đổi và xếp các PR còn lại theo phụ thuộc.

```mermaid
flowchart LR
    P01["01 Docs"] --> P02["02 Runtime và nguồn"]
    P01 --> P03["03 Completeness"]
    P02 -. "điều kiện bật thật" .-> P03
    P03 --> P04["04 Checkpoint"]
    P03 --> P05["05 Change detection"]
    P02 --> P06["06 Shadow"]
    P04 --> P06
    P05 --> P06
    P01 --> P07["07 AI eval"]
    P07 --> P08["08 AI context"]
    P03 -. "contract bằng chứng" .-> P08
    P01 --> P09["09 Hub và công cụ"]
    P04 -. "delivery tự động" .-> P09
    P06 --> P10["10 Pilot"]
    P09 --> P10
    P08 -. "khi bật AI" .-> P10
```

## Giả định và điều kiện mở

- Một VPS 8 GB RAM và SSD 160 GB là mục tiêu cho tải vận hành nhỏ ban đầu. Số listing, kích cỡ index, quota ODP/TSDR, độ trễ chấp nhận được và cửa sổ bảo trì cần xác nhận trước khi bật tự động. [Ngân sách VPS](vps-resource-budget.md)
- Chủ Hub cần chốt giao thức danh tính, mapping project, SLA thu hồi quyền, nơi lưu nội dung và cơ chế nhận quyết định phát hành. Trước đó có thể thiết kế và dùng fixture. [Hợp đồng Hub](hub-integration-contract.md)
- Chủ nguồn và vận hành cần xác nhận quyền, năng lực khôi phục và độ đầy đủ của tệp ODP/TSDR thật. Không có xác minh runtime trong audit repo này. [Thiết kế sync](trademark-auto-sync-design.md)
- Chủ dữ liệu và nghiệp vụ cần chốt dữ liệu được gửi cho nhà cung cấp AI và bộ nhãn chất lượng. [Lộ trình AI](ai-intelligence-roadmap.md)

Bộ thiết kế đạt yêu cầu khi mỗi năng lực có chứng cứ mã nguồn và trạng thái rõ, mọi đường phục vụ dựa vào snapshot có độ phủ, strict fail closed, ranh giới tenant được mô tả cho mọi đích, từng PR có thể kiểm thử và quay lui riêng. GO cho thiết kế và công việc bằng fixture. Chưa có bằng chứng để bật cập nhật ODP tự động, triển khai Hub có quyền xuất hoặc bật AI trên dữ liệu nhân viên.

## Quyết định triển khai

| Hạng mục | Trạng thái hiện tại và điều kiện chuyển |
| --- | --- |
| Thiết kế, fixture và hợp đồng chỉ đọc | GO cho review thiết kế và chuẩn bị fixtures, AI eval offline, schema Hub và thẩm định probe. Thực thi PR sau review. |
| Runtime/source audit | GO khi có quyền rõ cho từng đầu dò và môi trường thử. Phải có báo cáo đã khử nhạy cảm, đủ nguồn, thời điểm, version và cách tái lập. |
| Tự động sync và activate | NO-GO đến khi PR 02–04 chứng minh coverage, checkpoint, phục hồi và xác nhận serving. Đọc [hợp đồng completeness](trademark-auto-sync-design.md). |
| Incremental re-audit và cảnh báo | NO-GO ngoài shadow khi chưa đạt bộ đối chứng và chưa thử rollback về full audit. Đọc [cổng chất lượng](incremental-monitoring-design.md). |
| AI và Hub vận hành với dữ liệu thật | NO-GO khi chưa có phạm vi quyền, budget/retention và bằng chứng kiểm thử. Duy trì ba mức rủi ro và cổng strict hiện hành. Đọc [lộ trình AI](ai-intelligence-roadmap.md) và [hợp đồng Hub](hub-integration-contract.md). |
| Pilot/production | NO-GO khi coverage, tải VPS, restore readiness, alert dedupe hoặc strict gate còn thiếu số đo hoặc kết quả diễn tập. |
