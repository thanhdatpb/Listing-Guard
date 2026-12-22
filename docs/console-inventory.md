# Kiểm kê Console và đích đến trong `/app`

Đi cùng [ADR-094](adr/ADR-094-react-only-ui.md). Đọc từ mã tại `b3a91b90` (main, 2026-12-11): mọi `@RequestMapping` có đường dẫn `/console`, `/login`,
mọi file trong `templates/console/` và `static/console/`. Chưa có người dùng ngoài chủ sở hữu nên không có số liệu sử dụng; quyết định dựa trên chức năng.

**Quyết định.** `CHUYỂN`: dựng lại thành chức năng của một màn React. `GỘP`: màn React khác đã làm hoặc sẽ làm cùng việc; chỉ chuyển phần còn thiếu.
`XÓA`: không có thay thế. `GIỮ`: phía server, không phải giao diện. Cột **Bước** là bước của đợt này (2–8).

Mục 4 là danh sách việc: một hành vi chỉ được coi là đã chuyển khi có test Vitest hoặc Playwright cho nó.

## 1. Chỗ yêu cầu và repository không khớp

| # | Chỗ lệch | Cách xử lý |
| --- | --- | --- |
| 1 | CLAUDE.md và `docs/agent/conventions.md` yêu cầu giữ Console bằng Thymeleaf, htmx và component của `templates/console/components/`. | Quyết định của chủ sở hữu (2026-12-11) thay các quy tắc này. Sửa CLAUDE.md và conventions ở bước 8, cùng lúc xóa Console. |
| 2 | `review-queue` và `review-case` được xếp vào "Duyệt". Trong mã, đó là **hồ sơ rà chính sách** (ADR-025, cờ `review-cases`, mặc định tắt), không phải duyệt bộ listing (ADR-072). Nguồn tạo hồ sơ trên giao diện là trang POD (bị xóa). | `XÓA` trang; API `/api/v1` của hồ sơ giữ nguyên. Màn Duyệt chỉ nhận `review-list`, `review-set`, `review-notices`. |
| 3 | Yêu cầu không nhắc: sửa hàng loạt có xem trước và hoàn tác (`workspace-bulk*`, ADR-073), rà nền (`workspace-audit`), ảnh của listing (`listing-assets`), tìm nhanh Ctrl+K. | `CHUYỂN` cả bốn. Màn Trademark và Listing đang trỏ sang sửa hàng loạt, nên xóa Console mà thiếu nó là mất chức năng. |
| 4 | ADR-084 ghi menu REVIEWER là "Duyệt"; ADR-085 và `AppWebNav` ghi "Duyệt · Listing". | Giữ mã và ADR-085 (mới hơn): người duyệt cần mở listing. |
| 5 | Ba chữ mức rủi ro "Cần sửa ngay / Nên xem / Ổn". Repository cấm gọi kết quả chưa kiểm, kiểm một phần, hoặc không có catalog là sạch (ADR-009, ADR-052, ADR-086). | Ba chữ chỉ dùng cho kết quả **đã kiểm đủ**. Chưa kiểm được giữ chữ riêng; kiểm riêng nội dung ghi "Ổn (nội dung)". |
| 6 | `phrase-metrics` được xếp vào Trademark / Kiểm nhanh. Trong mã nó là khối số liệu chỉ nằm trong `stats` và `pilot-report`. | `GỘP` vào số liệu của Tổng quan. |
| 7 | Câu miễn trừ trademark của ruleset phải còn nguyên văn ở một nơi (ADR-053). Nơi đó đang là `/console/explain`. | `CHUYỂN` thành phần "Giải thích kết quả" của Kiểm nhanh và Trademark, in nguyên văn từ server. |
| 8 | `docs/frontend.md` và PR #240: VPS đang chạy `CLOUDFLARE_ACCESS`, không phải magic link. | Giữ cả hai chế độ ở server. Màn đăng nhập React phục vụ magic link và trang "chưa có quyền" của Access. |
| 9 | Phạm vi kiểm mặc định của bulk đi theo `console.pilot` (ADR-052). Xóa trang pilot không được đổi mặc định ngầm. | Giữ cờ `console.pilot` và `bulk.default-scope` ở server; chỉ xóa trang. |
| 10 | Repository có hai file ADR số 092. | Không đổi tên ở đợt này; ADR mới là 094. |

## 2. Route

Đường dẫn bỏ tiền tố `/console`. "Service" là phần server mà màn React phải dùng lại; logic đang nằm trong lớp `*Controller`, `*Views` của gói `console` được
chuyển sang service trước khi xóa.

### 2.1 Đăng nhập và trang mở đầu

| Route | Template | Service | Quyết định | Đích | Bước |
| --- | --- | --- | --- | --- | --- |
| `GET/POST /login`, `GET/POST /login/verify` | `login`, `login-sent`, `no-access`, `verify`, `components/auth` | `MagicLinkService`, `ConsoleProperties`, `SignInFrame`, `SignInReturn`, `SignInSession` | CHUYỂN (giữ địa chỉ; POST không đổi) | Đăng nhập | 3 |
| `POST /logout` | — | Spring Security | GIỮ | menu cá nhân | — |
| `GET/POST /start` | `project-start` | `ProjectAccess`, `WorkspaceAccess` | GỘP | Đăng nhập (chọn project) | 3 |
| `GET /`, `POST /home/hide-guide` | `dashboard`, `manager-home`, `member-home`, `role-home-fragments` | `ConsoleHomeService`, `RoleHomeService`, `PlanService`, `ReauditService`, `CapabilitiesService` | GỘP số liệu và việc cần làm; XÓA thẻ hướng dẫn | `nav.home` của `/app`; Tổng quan | 6 |

### 2.2 Listing và Sửa listing

| Route | Template | Service | Quyết định | Đích | Bước |
| --- | --- | --- | --- | --- | --- |
| `GET /workspace` (gồm `?check=`) | `workspace`, `workspace-families`, `workspace-fragments` | `WorkspaceListings`, `WorkspaceFamilies`, `WorkspaceAccounts` | GỘP | Listing (đã có) | 7 |
| `GET /workspace/search` | `components/nav` | `WorkspaceListings`, `ListingLinks` | CHUYỂN | tìm nhanh của khung (đã có `Search`) | 2 |
| `GET /workspace/listings/{id}` | `workspace-detail` | `WorkspaceListings`, `WorkspaceTemplates` | GỘP | Sửa listing | 7 |
| `POST /workspace/listings/{id}`, `/check`, `/marketplace-state` | `workspace-listing` | `ListingEditor`, `ListingStatusService`, `EditorViews`, `DraftChecker` | CHUYỂN | Sửa listing · Nội dung | 7 |
| `GET/POST /workspace/listings/{id}/edit` | `workspace-edit` | `ListingEditor`, `RulesetLimitsService` | GỘP | Sửa listing · Nội dung | 7 |
| `GET /workspace/listings/{id}/history`, `POST /restore`, `/draft` | `workspace-history` | `ListingHistory`, `ListingComparison` | CHUYỂN | Sửa listing · Lịch sử | 7 |
| `GET/POST /workspace/listings/{id}/assets`, `/file`, `/delete` | `listing-assets` | `ListingAssets` | CHUYỂN | Sửa listing · Ảnh | 7 |
| `GET/POST /workspace/new` | `workspace-new`, `workspace-edit` | `ListingEditor` | CHUYỂN | Listing · "Tạo listing" | 7 |
| `POST /workspace/clone`, `/preview`, `/commit` | `workspace-clone` | `ListingCloner` | CHUYỂN | Listing · "Nhân bản" | 7 |
| `POST /workspace/status`, `/listings/{id}/owner`, `/delete` | `workspace-status` | `ListingStatusService`, `WorkspaceListings` | CHUYỂN | Listing · thanh hàng loạt | 7 |
| `GET/POST /workspace/families/{id}`, `/check`, `/ops`, `/columns`, `/status`, `/owner`, `/rows`, `/findings/{listingId}` | `workspace-family`, `workspace-families` | `FamilyService`, `FamilyOps`, `FamilyPageViews`, `ListingStatusService` | CHUYỂN | Sửa listing · lưới biến thể (`VariantGrid`) | 7 |
| `GET /workspace/families/{id}/history[/{saveId}]` | `workspace-family-history` | `ListingHistory` | CHUYỂN | Sửa listing · Lịch sử | 7 |
| `GET/POST /workspace/families/{id}/customize` | `family-customize` | `FamilyCustomize` | CHUYỂN | Sửa listing · Tùy biến | 7 |
| `GET/POST /workspace/families/{id}/add-children`, `POST /stop` | `family-add-children` | `FamilyVariations`, `SkuPatterns` | CHUYỂN | Sửa listing · "Thêm biến thể" / "Ngừng" | 7 |

### 2.3 Sửa hàng loạt (ADR-073)

| Route | Template | Service | Quyết định | Đích | Bước |
| --- | --- | --- | --- | --- | --- |
| `GET/POST /workspace/queue/bulk`, `/preview`, `/{token}`, `/progress`, `/cancel`, `/select`, `/apply` | `workspace-bulk`, `workspace-bulk-preview`, `queue-fragments` | `BulkService`, `PreviewJobs`, `QueueService`, `CellLocator` | CHUYỂN | Listing · "Sửa hàng loạt" (mở từ Trademark) | 7 |
| `GET /workspace/queue/runs[/{id}]`, `POST /undo` | `workspace-bulk-runs`, `workspace-bulk-run` | `BulkRunStore`, `BulkService` | CHUYỂN | Listing · "Lượt sửa" và hoàn tác | 7 |

### 2.4 Nhập file và Xuất file

| Route | Template | Service | Quyết định | Đích | Bước |
| --- | --- | --- | --- | --- | --- |
| `GET /workspace/import`, `POST /upload`, `/cancel` | `workspace-import` | `ImportStages`, `WorkspaceAccounts` | CHUYỂN | Nhập file | 4 |
| `GET /workspace/import/sheet` | `workspace-sheet` | `ImportStages` (`SheetReader`) | CHUYỂN | Nhập file · chọn sheet | 4 |
| `GET /workspace/import/mapping`, `POST /save-template` | `workspace-mapping` | `TemplateService`, `StandardTargets` | CHUYỂN | Nhập file · ghép cột | 4 |
| `POST /workspace/import/preview`, `/commit` | `workspace-preview` | `ListingImportService` | CHUYỂN | Nhập file · xem trước | 4 |
| `GET/POST /workspace/export` | `workspace-export`, `workspace-export-paste` | `WorkspaceExports`, `WorkspaceExportLog` | CHUYỂN | Xuất file | 4 |
| `POST /workspace/listings/{id}/posted`, `/live` | — | `WorkspaceExports` | CHUYỂN | Xuất file · đánh dấu đã đăng | 4 |
| `GET /workspace/templates/{id}/file` | — | `WorkspaceTemplates` | CHUYỂN | Xuất file, Cài đặt | 4 |
| `GET /workspace/changes`, `/diff` | `family-changes`, `family-changes-diff` | `FamilyChanges`, `FamilyDiffs` | CHUYỂN | Xuất file · "Thay đổi chưa xuất" ("Cập nhật từ sàn" của ADR-084 là đồng bộ ngược ADR-082 §5, chưa xây) | 4 |
| `GET/POST /workspace/families/export`, `/done/{token}`, `/download/{token}` | `family-export`, `family-export-done` | `FamilyExports`, `ExportDownloads` | GỘP | Xuất file (xuất theo bộ) | 4 |

### 2.5 Duyệt và hàng đợi việc

| Route | Template | Service | Quyết định | Đích | Bước |
| --- | --- | --- | --- | --- | --- |
| `GET /workspace/review`, `/badge`, `POST /approve-bulk` | `review-list` | `ReviewStore`, `ReviewTransitions`, `ReviewConsole` | CHUYỂN | Duyệt | 5 |
| `GET /workspace/review/{id}`, `POST /approve`, `/changes`, `/withdraw`, `/comments`, `/comments/{c}/resolve`, `/sentences[/{s}]` | `review-set`, `review-fragments` | `ReviewService`, `ReviewPageViews` | CHUYỂN | Duyệt · một bộ; `/withdraw` và phần góp ý của người bán nằm trên trang bộ của họ (Sửa listing) | 5; `/withdraw`: 7 |
| `POST /workspace/review/send` | — | `ReviewService` | GỘP (đã có `POST /app-api/listings/send`) | Listing | 5 |
| `GET /workspace/notifications`, `POST /read`, `/preferences` | `review-notices` | `ReviewStore` | CHUYỂN | Duyệt · Thông báo; người bán mở từ menu cá nhân | 5 |
| `GET /workspace/queue`, `/progress`, `/sets`, `/badge`, `POST /assign`, `/start-page` | `workspace-queue`, `workspace-queue-sets` | `QueueService`, `QueueViews` | GỘP: tab "Cần xử lý" (ADR-085) đã dựng từ cùng hàng đợi | Listing · Cần xử lý | 7 |
| `GET /workspace/queue/impact`, `GET /workspace/evidence`, `POST /queue/watchlist-impact`, `/rule-impact` | `workspace-queue-impact`, `workspace-evidence` | `ChangeImpact`, `EvidenceService` | CHUYỂN | Sửa listing · "Bằng chứng"; Cài đặt · xem trước tác động | 6, 7 |
| `GET /review-queue[...]`, `POST /verified`, `/revoke`, `/decisions` | `review-queue`, `review-case`, `verified-cases` | `ReviewCaseService`, `VerifiedCases` | XÓA (mục 1 dòng 2) | — | 8 |

### 2.6 Tổng quan, báo cáo

| Route | Template | Service | Quyết định | Đích | Bước |
| --- | --- | --- | --- | --- | --- |
| `GET /workspace/dashboard`, `/report` | `workspace-board`, `workspace-board-report`, `components/board`, `components/chart` | `DashboardReader`, `DashboardRefresher`, `BoardAssembler` | CHUYỂN (gồm bản in) | Tổng quan | 6 |
| `GET /report` | `report`, `report-fragments` | `HealthReportService` | CHUYỂN (ADR-018: không query riêng) | Tổng quan · Báo cáo | 6 |
| `GET /stats`, `/stats.csv` | `stats`, `phrase-metrics` | `FeedbackStatsService`, `PhraseConsoleMetrics` | GỘP | Tổng quan · Báo cáo | 6 |
| `GET /stats/pilot[.csv]` | `pilot-report` | `PilotMetrics` | XÓA trang; `PilotMetrics` GIỮ (bulk và demo ghi vào) | — | 8 |
| `GET /readiness` | `readiness` | `PilotReadiness` | XÓA. Nút "tình trạng dữ liệu" của màn Trademark đổi sang Quản trị | — | 6, 8 |

### 2.7 Cài đặt và Quản trị

| Route | Template | Service | Quyết định | Đích | Bước |
| --- | --- | --- | --- | --- | --- |
| `GET/POST /projects`, `/projects/{id}`, `/settings` | `project-list`, `project-detail` | `ProjectService`, `ProjectStore` | CHUYỂN | Cài đặt · Project | 6 |
| `GET /project-members`, `POST /add`, `/role`, `/remove`, `/transfer` | `project-members` | `ProjectService`, `ConsoleAccountRoles` | CHUYỂN | Cài đặt · Thành viên | 6 |
| `GET /project-brands`, `POST /create`, `/update`, `/assign` | `project-brands` | `ProjectService`, `WorkspaceAccounts` | CHUYỂN | Cài đặt · Brand | 6 |
| `GET/POST /projects/{id}/nice-classes` | `project-nice-classes` | `ProjectService` | CHUYỂN | Cài đặt · Nhóm Nice | 6 |
| `GET/POST /projects/{id}/sku-patterns[/preview]` | `project-sku-patterns` | `SkuPatterns` | CHUYỂN | Cài đặt · Mẫu SKU | 6 |
| `GET /rule-profile`, `POST /level`, `/allow`, `/allow/remove`, `/copy` | `rule-profile` | `RuleProfileService`, `RuleCatalog` | CHUYỂN | Cài đặt · Hồ sơ rule | 6 |
| `GET/POST /workspace/accounts[/{id}]` | `workspace-accounts` | `WorkspaceAccounts` | CHUYỂN | Cài đặt · Tài khoản bán | 6 |
| `GET /workspace/templates/{id}/requirements`, `POST /refresh`, `/mark`, `/clear`, `/confirm` | `workspace-template-requirements` | `TemplateRequirementService` | CHUYỂN | Cài đặt · Cột bắt buộc của template | 6 |
| `GET /workspace/audit`, `/progress`, `POST /accounts/{id}`, `/email`, `/listings/{id}/ack` | `workspace-audit` | `WorkspaceAudit`, `AuditStore` | CHUYỂN | Cài đặt · Rà nền | 6 |
| `GET /watchlist`, `POST /entries`, `/toggle`, `/delete`, `/import[/preview]`, `GET /export.csv` | `watchlist` | `WatchlistService` (chỉ ADMIN ghi) | CHUYỂN | Cài đặt · Watchlist | 6 |
| `GET/POST /api-keys`, `/{keyId}/revoke` | `api-keys`, `api-key-revoke` | `ClientProvisioning` | CHUYỂN | Quản trị · Khóa API | 6 |

### 2.8 Kiểm nhanh và Trademark

| Route | Template | Service | Quyết định | Đích | Bước |
| --- | --- | --- | --- | --- | --- |
| `GET /phrase-screening`, `POST /preview`, `/run`, `GET /{id}[/export]`, `POST /{id}/feedback` | `phrase-screening`, `phrase-fragments` | `PhraseScreeningService`, `PhraseConsoleResults` | GỘP (tab Từ khóa đã có; thiếu bước chọn cột file) | Kiểm nhanh · Từ khóa | 7 |
| `GET/POST /check`, `POST /check/apply` | `editor`, `findings` | `EditorCheckService`, `RulesetLimitsService` | GỘP | Kiểm nhanh · một listing | 7 |
| `GET /bulk`, `POST /prepare`, `/run` | `bulk`, `bulk-fragments` | `RowCheckService`, `BulkMappingStore` | GỘP (tab Listing đã có hợp đồng ADR-087; thiếu ghép cột đã nhớ) | Kiểm nhanh · Listing | 7 |
| `POST /rewrite/editor`, `/bulk`, `/used` | `rewrite`, `rewrite-page` | `ListingRewriter`, `RewriteRunStore` | GỘP | Kiểm nhanh · gợi ý | 7 |
| `GET /explain` | `explain` | `TrademarkRulesets` | CHUYỂN (câu miễn trừ nguyên văn) | Kiểm nhanh, Trademark · "Giải thích" | 7 |
| `GET /history[/{pack}/{id}]` | `history`, `history-result`, `history-fragments` | `CheckHistoryService` | CHUYỂN | Kiểm nhanh · Lịch sử | 7 |
| `GET /reaudit`, `POST /run` | `reaudit`, `reaudit-fragments` | `ReauditService` | CHUYỂN | Kiểm nhanh · Rà lại file | 7 |
| `GET/POST /check/edit`, `POST /check/edit/policy-checks` | `edit-mode`, `policy-explanation` | `ListingEditService`, `PolicyChecks` | XÓA | — | 8 |
| `POST /feedback` | `feedback`, `feedback-saved` | `FindingFeedbackService` | XÓA widget. Báo nhầm của Trademark và Kiểm nhanh giữ (ADR-034 qua `/app-api`); `/api/v1` giữ | — | 8 |

### 2.9 Xóa không thay thế

| Route | Template | Giữ lại ở server |
| --- | --- | --- |
| `/pod-readiness[...]` | `pod-readiness`, `pod-fragments` | `PodProfiles`, `PodProfileImporter`, `PodProfileAdminCommands` (job admin) |
| `/policy-changes[...]` | `policy-changes` | job `policy-diff` |
| `/workbench/{id}[...]`, `/workbench/feedback/false-positive[...]` | `workbench/*` | Phần `/app-api` đang dùng (trùng lặp, duyệt báo nhầm). OCR và ảnh: kiểm ở bước 7 trước khi xóa `WorkbenchScreen` |
| `/_components` | `style-guide` | `/app/_styleguide` thay thế |
| trang lỗi HTML | `error` | Trang lỗi tĩnh; trong `/app` dùng `ErrorState` |

## 3. Template, CSS, JavaScript

Mọi template của mục 2 bị xóa ở bước 8. Thư viện chung `layout`, `components/{auth,board,chart,data,impact,nav,overlay,page,review}` được thay bằng `web/src/ui/`.
`static/console/**` (CSS và script) bị xóa. `static/brand/**` GIỮ (logo, font, token); `brand/console-interactions.js` và `brand/signin.js` xóa cùng trang dùng chúng.
Chỉ template của Console dùng Thymeleaf và htmx (e-mail là văn bản thuần), nên hai phụ thuộc gỡ được ở bước 8.

## 4. Hành vi ẩn phải giữ

### Chung
- [ ] Đi tới đúng trang sau khi đăng nhập lại (`next`, chỉ nhận `/app` và `/console`), kể cả phiên hết hạn giữa chừng.
- [ ] Ctrl/Cmd+K mở tìm nhanh (kể cả đang gõ); mũi tên chọn, Enter mở, Esc đóng và trả focus; chỉ đề xuất trang có trong menu.
- [ ] Phím tắt chỉ chạy khi không ở trong ô nhập, không giữ Ctrl/Alt/Meta, không đè hộp thoại; Esc rời ô nhập; `?` mở danh sách phím; `/` vào ô lọc.
- [ ] Rời trang còn thay đổi chưa lưu thì trình duyệt hỏi lại.
- [ ] Nút gửi việc lâu chỉ bấm được một lần.
- [ ] Chọn nhiều: chọn cả trang, trạng thái nửa chọn, "chọn tất cả khớp bộ lọc", số đã chọn ghi trong hộp xác nhận.
- [ ] Chép vào bộ nhớ tạm có đường lùi khi trình duyệt chặn; ô bắt đầu như công thức được vô hiệu khi xuất.
- [ ] Đổi ngôn ngữ VI/EN và giữ lựa chọn; giờ hiển thị theo `console.time-zone`.
- [ ] Dải báo "đang dùng catalog DEMO".
- [ ] Dữ liệu của người bán không được cache (`no-store`).

### Sửa listing và lưới biến thể
- [ ] Ctrl/Cmd+S lưu; `j`/`k` sang listing sau/trước theo bộ lọc của danh sách.
- [ ] Giữ vị trí cuộn và ô đang gõ sau khi lưu.
- [ ] Bấm một phát hiện thì cuộn tới ô, focus và bôi đúng đoạn ký tự.
- [ ] Rời ô có chữ mới thì kiểm thử bản chưa lưu (không ghi gì, ADR-068).
- [ ] Đếm ký tự theo code point, search terms theo byte UTF-8; giới hạn đến từ ruleset.
- [ ] Lưu kiểm `version`; xung đột thì hiện đối chiếu, không ghi đè.
- [ ] Lưới: ô dài mở trong ngăn kéo; "áp dụng cho cả bộ" lấy ô đang focus; thao tác theo cột có xem trước; dán nhiều ô gửi server kiểm; lọc hàng theo một rule; cuộn tới biến thể đã mở trang.
- [ ] Ngừng bán biến thể: đếm số đã chọn trong hộp xác nhận.

### Nhập và xuất
- [ ] Nhận `.xlsx`, `.xlsm`, TSV, CSV; giới hạn zip-bomb và từ chối file mã hóa (`SheetReader`); không chạy macro.
- [ ] Chọn sheet; cột đoán chỉ là mặc định người dùng xác nhận; lưu template theo đúng hàng tên trường.
- [ ] Vượt giới hạn thì từ chối cả file, không cắt bớt.
- [ ] Xuất chỉ ghi các hàng qua cổng; giữ nguyên từng byte phần trên dữ liệu; tải lại file đã xuất; khối dán cho Sheet.

### Duyệt (bàn phím giữ như cũ)
- [ ] `j`/`k` hàng sau/trước; `c` viết góp ý vào ô đang focus; `a` duyệt; `r` trả lại; `/` lọc hàng; `?` danh sách phím.
- [ ] `n` góp ý chưa xử lý tiếp theo: phím của trang bộ phía người bán, chuyển cùng Sửa listing (bước 7).
- [ ] Góp ý gắn theo ô; câu hay dùng lưu và chèn được; "đi tới ô" cuộn và tô viền.
- [ ] Duyệt hàng loạt gửi kèm `rootId:roundId:fingerprint` để bộ đã đổi bị từ chối; hộp xác nhận ghi số bộ.
- [ ] Không tự duyệt bộ của mình khi `review.self-approve` tắt; bộ đang sửa dở không chọn được, ghi lý do.

### Kiểm nhanh
- [ ] Ghép cột bảng dán được nhớ theo client (không lưu giá trị ô); lựa chọn phạm vi được nhớ.
- [ ] Hàng trống giữ chỗ; hàng chưa kiểm không bao giờ hiện là đạt.
- [ ] Bản sửa chỉ hiện, người dùng bấm mới áp dụng vào phần dán.

### Cài đặt
- [ ] Watchlist lưu cả danh sách theo `revision`; chỉ ADMIN ghi; nhập có xem trước; xuất CSV.
- [ ] Hồ sơ rule: đổi mức cần lý do, có lịch sử; xem trước tác động.
- [ ] Khóa API mới chỉ hiện một lần, có nút chép; thu hồi hỏi lại.

## 5. Liên kết từ ngoài trang Console trỏ vào Console

| Nơi | Địa chỉ | Việc phải làm |
| --- | --- | --- |
| `AlertDispatcher`, `AlertService` (e-mail) | `/console/workspace?…`, `/console/workspace/listings/{id}`, `/console/workspace/audit` | Đổi sang `/app/…` khi màn đích có; e-mail cũ dựa vào chuyển hướng 301 |
| `ReviewMail` (e-mail) | `/console/workspace/notifications`, trang duyệt | như trên |
| `ListingIndexScreen`, `TrademarkScreen`, `AppWebNav`, `ScreenId`, `NavPlaces`, `WorkbenchScreen` | nhiều | Đổi từng liên kết khi màn đích có |
| `ApiSecurityConfig.bodyLimitFilter` | trần upload của `/console/bulk`, `/reaudit`, `/phrase-screening`, `/workspace/import` | Chuyển sang đường dẫn `/app-api` tương ứng cùng lúc thêm endpoint, nếu không upload quá lớn sẽ lọt |
| `ApiSecurityConfig`, `ApiKeyFilter`, `CloudflareAccessAuthenticationFilter`, `ConsoleDenialLogFilter`, `DemoConsoleAccess` | `/console/**` | Giữ khớp `/console/**` để chuyển hướng; thêm `/app`, `/app-api` nơi còn thiếu |
| `scripts/vps/smoke-check.sh` | `/console/` | Đổi kỳ vọng thành 301 (PR #240 đang sửa file này) |
| Cloudflare Access (cấu hình ngoài repo) | policy `/console/*` | Giữ Access chỉ ở `/console/*`; không thêm `/app`, `/app/*`, `/app-api/*`: trang đăng nhập ở `/` tải asset từ `/app/assets/*` ([ADR-110](adr/ADR-110-minimal-sign-in-and-public-root.md)) |

Chuyển hướng 301 của bước 8 đưa mỗi địa chỉ cũ tới **màn tương ứng** theo mục 2 (không phải tất cả về trang mở đầu), giữ `project` và id khi có. Trình duyệt nhớ
301, nên bảng ánh xạ phải đúng ngay lần đầu và có test cho từng dòng.

## 6. Lớp của gói `console` còn sống sau khi xóa trang

Đăng nhập và tài khoản (`ConsoleUser`, `ConsoleAccount*`, `ConsoleRole`, `MagicLink*`, `CloudflareAccess*`, `SignIn*`, `ConsoleProperties`, dọn dữ liệu đăng nhập),
chữ và giờ (`ConsoleMessages`, `ConsoleLocales`, `ConsoleLocaleResolver`, `ConsoleDates`), và phần mà `/app-api`, job hoặc demo đang gọi (`bulk.*`, `reaudit.*`,
phần kết quả của `phrase.*`, `editor.EditorMarketplace`, `editor.Pod*` của job admin, `PilotMetrics`, `ConsolePilot`). Đổi tên gói không thuộc đợt này.

## 7. Cờ và bảng

Xóa ở bước 7–8: `listing-guard.app.{listings,import,export,review,overview,projects,trademark,quick-check}.enabled`, `console.mode`, `console.style-guide.enabled`,
`console.role-home-enabled`, `app.nav.enabled`. Giữ các cờ bật tính năng phía server (`workspace.*`, `phrase-screening`, `review-cases`, `verified-cases`).

Không DROP bảng nào. Danh sách bảng không còn nơi đọc được lập ở bước 8, sau khi xóa mã. Ứng viên: trạng thái hướng dẫn trang chủ, lựa chọn trang bắt đầu của
hàng đợi, số liệu pilot (vẫn ghi, không còn trang đọc).
