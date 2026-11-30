# ADR-072 — Listing review workflow

- Trạng thái: Proposed
- Liên quan: ADR-061, ADR-062 §7, ADR-063/064, ADR-065, ADR-066, ADR-067, ADR-068, ADR-069, ADR-070, ADR-071.
- Phạm vi: **P-2**. Không đổi `/api/v1`, SDK, MCP, ruleset, `analysisVersion`, OpenAPI. Không gọi API của sàn, không gửi text kho ra ngoài.
- Số: 038 để dành; **072 và V69** trống trên `origin/main`; không PR mở, không nhánh chưa merge nào dùng.

## Bối cảnh

Người duyệt duyệt **nguyên bộ** và chỉ ghi góp ý; seller sửa theo góp ý; sau khi được duyệt, seller tự tải file lên sàn. Project chưa có lead: CCO (OWNER) duyệt. So với Google Sheet: góp ý nằm đúng ô và đúng phiên bản, người duyệt xem phần đã đổi, dòng sửa sau duyệt tự phải duyệt lại, câu góp ý hay dùng lưu cho cả project.

## Quyết định

### 1. Cờ và cài đặt
Bean (`@ReviewEnabled`) chỉ có khi workspace, console, projects, listing-page và families cùng bật. Cài đặt project `review.required` mặc định **true**. `false` (hay thiếu một cờ) thì giữ luồng ADR-062: bộ test của bộ sản phẩm chạy với `false`, và 11 trang so với bản dựng của `main` trên cùng database giống từng byte (bỏ CSRF, `?v=`; thứ tự `checked`/`disabled` của hộp chọn cột đổi theo lần chạy JVM như ADR-070 đã ghi, lượt so cuối giống hẳn).

Tắt `review.required` hay chuyển tài khoản sang project khác: lượt chờ kết thúc (`WITHDRAWN`), `IN_REVIEW`/`CHANGES_REQUESTED` về Nháp; project đích không yêu cầu duyệt thì `APPROVED` thành "Sẵn sàng xuất".

### 2. Một nguồn sự thật
Đơn vị duyệt là **bộ** (khoá = id listing parent) hoặc listing đứng một mình. Trạng thái là cột `status` của dòng gốc; child đi theo. V69 thêm `IN_REVIEW`, `CHANGES_REQUESTED`, `APPROVED` và nới `status` thành `VARCHAR(24)` (`CHANGES_REQUESTED` dài 17). Không có trạng thái "đã đổi". Mỗi dòng có `approved_hash`, `approved_at`, `approved_by`; dòng chưa duyệt là dòng không ngừng có `content_hash` khác `approved_hash`.

**`ReviewTransitions` là chỗ duy nhất** ghi trạng thái khi project yêu cầu duyệt: mọi thành viên trong một giao dịch, lịch sử `STATUS` kèm người làm, bộ có thêm `workspace_family_save` loại `STATUS`. Trình soạn, lưu cả bộ, thêm/ngừng child, nhân bản, nhập, xuất, "đang bán", "Về Nháp" đi qua `ReviewHooks`; đường cũ `markReady` bị từ chối.

`workspace_review` giữ mỗi lượt gửi (ai, khi nào, số dòng, kết quả, người quyết, thời điểm, số góp ý, duyệt loạt). Không phải trạng thái thứ hai: bộ `IN_REVIEW` đúng khi có một lượt `PENDING` (index duy nhất; test kiểm DB). Số liệu P-3 đọc từ đây (thời gian chờ, số lần yêu cầu sửa, số bộ và dòng duyệt theo người duyệt và project). Không có text.

### 3. Chuyển trạng thái
- **Gửi duyệt** (người sửa được dòng gốc): mỗi bộ một giao dịch; chỉ dòng chưa duyệt phải qua cổng (R-1, T-1). Bị chặn thì nêu child và lý do, không ghi gì. **Child ngừng không vào cổng và không được duyệt** (câu hỏi mở 1 của ADR-070). LEAD/OWNER mở chặn kèm lý do.
- **Duyệt** (REVIEWER, LEAD, OWNER): form gửi `id:content_hash` của đúng các dòng đã hiện. Lượt không còn chờ, tập dòng hay hash khác đi: **409**, không ghi gì. Cổng được hỏi lại. Góp ý mở được đóng. Không tự duyệt bộ mình phụ trách hoặc gửi, trừ `review.self-approve`.
- **Duyệt hàng loạt** chỉ bộ sạch (kết quả hiện hành, không lỗi, cảnh báo, rủi ro mới; cổng không chặn; không góp ý mở; không phải của mình) và đúng dấu vân tay hàng đợi đã hiện.
- **Yêu cầu sửa** cần ít nhất một góp ý của lượt. Seller sửa không đổi trạng thái; gửi lại thành `IN_REVIEW`.
- **Sửa bộ đang chờ** (nội dung, thêm/ngừng child, nhập): rút về Nháp, báo người duyệt. **Sửa bộ đã duyệt/xuất/đang bán**: giữ trạng thái, dòng thành chưa duyệt, "Gửi duyệt phần thay đổi". Child mới mang trạng thái của bộ và chưa duyệt.

### 4. Quyền
`OPEN_GATE` là LEAD/OWNER. Thêm `MANAGE_REVIEW` (LEAD, OWNER): sửa, xoá mẫu góp ý; người có `REVIEW` thêm mẫu. Trang người duyệt là 404 với người không duyệt; thao tác không được phép 403; project không được xem 404.

### 5. Xuất
Chỉ dòng `content_hash = approved_hash` được xuất, bất kể trạng thái (`not_approved` ở nhóm bị chặn, có liên kết Gửi duyệt). Dòng chưa từng xuất bị để lại khi phần còn lại của bộ đã đi được ghi `added_at`: với sàn đó là dòng mới, nên nó nằm trong "Thay đổi chưa xuất" và file "chỉ child mới hoặc đã đổi" (trước đó nó không nằm ở đâu cả). Tắt duyệt thì giữ cách tính của ADR-070. Ngoại lệ: child ngừng đi như dòng "xoá" không cần duyệt (nếu bắt thì không bao giờ gửi được). Bộ `APPROVED` có dòng được xuất chuyển cả bộ `EXPORTED`. Etsy "Đã đăng" cần dòng đã duyệt, rồi `LIVE`. `export.permission` như cũ.

### 6. Giao diện
Hàng đợi `/console/workspace/review` và trang `/review/{id}` ba vùng; lưới khác biệt so với bản lịch sử có hash bằng `approved_hash`. Dòng chưa từng duyệt so với rỗng và ghi "chưa từng duyệt"; có `approved_hash` mà lịch sử không còn bản đó thì ghi riêng "lịch sử không còn bản lúc duyệt" (khác nhẹ yêu cầu, để không nói sai). Mặc định chỉ cột có thay đổi (bỏ `parent_sku` của dòng chưa có bản duyệt). Phím `j`, `k`, `c`, `a`, `r`, `/`, `?`; `n` ở trang bộ; `a`, `r` mở hộp xác nhận. Component mới `gridCell` (nợ ADR-069, CSS chuyển vào `library.css`) và `loadingIndicator`, có ở `/console/_components` (`gridCell`, `loadingIndicator`) và `ConsoleComponentTemplateTest`. Góp ý dùng `review-fragments :: threads` (cần trả lời, "đã sửa", "đi tới ô").

Trang một listing (Etsy, Amazon không có parent) đặt khối duyệt ngay **trên form**, như trang bộ: listing bị trả về nói "Cần sửa" trước các ô. Vì vậy khối `review-slot` mà ADR-068 chừa ở cuối trang được dời lên; tắt duyệt thì trang không đổi.

Gửi duyệt hàng loạt từ danh sách và xoá câu góp ý mẫu đều hỏi trước trong hộp thoại, nêu số lượng và hệ quả; nút xác nhận ghi động từ và số. Danh sách mà mọi tài khoản đều thuộc project yêu cầu duyệt thì không còn nút "Chuyển Sẵn sàng xuất".

### 7. Thông báo, email
`workspace_notification` chỉ có id, số, thời điểm: seller (phụ trách và người gửi) khi được duyệt hay cần sửa; người duyệt khi bộ đang chờ bị rút. Số chưa đọc đi cùng câu quyền của request. Email sau cờ `listing-guard.workspace.review.email.enabled` (**mặc định false**): gộp mỗi người sau `batch-delay`; tóm tắt hằng ngày chỉ cho người tự bật. Văn bản thuần, không ô listing, không chữ góp ý.

### 8. Dữ liệu
V69: ba cột trên `workspace_listing`; bảng `workspace_review`, `workspace_review_comment`, `workspace_review_template`, `workspace_notification`, `workspace_review_pref`; khoá ngoại ghép theo client. `workspace purge` xoá năm bảng; `workspace export` ghi `review.json` (gồm chữ góp ý). Không log chữ góp ý hay ô listing.

## Hiệu năng
Số đo ở [deploy-readiness](../deploy-readiness.md#luồng-duyệt-adr-072). Số câu SQL (`ReviewPagesIntegrationTest`): hàng đợi 9; trang duyệt 15, 16 khi có góp ý (hơn ngân sách 15 một câu: đọc góp ý); trang bộ 15; hộp thoại xuất 18 (thêm câu đọc hash đã duyệt). HTML trang duyệt bộ 65 child 740 KB (nén 38 KB), vượt 150 KB vì in mọi ô của mọi dòng chờ. Sửa cùng PR: trang bộ của project có mẫu SKU từng tốn một câu SQL mỗi child.

## Chưa làm / câu hỏi mở
- **Bật lần đầu**: bộ Đã xuất/Đang bán chưa có `approved_hash` nên đều hiện "Có thay đổi chờ duyệt" và phải duyệt trước khi xuất lại. Không tự điền từ `exported_hash`. Maintainer quyết, hoặc tắt `review.required` cho project chưa sẵn sàng.
- Yêu cầu sửa không thu hồi `approved_hash` của dòng đã duyệt, kể cả khi góp ý nằm trên dòng đó.
- Đổi cài đặt đưa lượt chờ về Nháp mà không báo seller.
- Trang duyệt chưa phân trang. Chữ VI/EN chưa được người bản ngữ xem lại.

## Bổ sung cho các ADR trước
ADR-062 §7: project yêu cầu duyệt thì luồng này thay "Sẵn sàng xuất". ADR-066: `review.self-approve` nay có tác dụng; thêm ô `MANAGE_REVIEW`. ADR-069: `gridCell` đã là component. ADR-070: xem "Bổ sung" ở đó.
