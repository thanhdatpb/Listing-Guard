# ADR-086 · Màn Trademark (`/app/trademark`) và Kiểm nhanh, tab Từ khóa (`/app/check/keywords`)

**Trạng thái** Chấp nhận · 07/12/2026 · không có migration

Hai màn của bản 3 ([ADR-084](ADR-084-role-based-ui-v3.md)) trên khung và `Tabs` của [ADR-085](ADR-085-listing-index-screen.md). Theo phương án C của
[ADR-083](ADR-083-react-frontend-for-role-based-app.md): Java quyết định nhóm nào, thứ tự, nút nào hiện và ai được làm gì; React chỉ vẽ view model.
Không đổi `/api/v1`, SDK, MCP, ruleset, `analysisVersion`, `ProjectAccess`, `WorkspaceAccess` hay lõi kiểm.

## Trademark

`TrademarkView.Data` (package `api.app.trademark`) từ `GET /app-api/trademark?project=&tab=`. Nguồn là các cảnh báo của
[ADR-077](ADR-077-project-trademark-alerts.md) (`workspace_alert`), gom theo nhãn:

- Bốn tab: **Cần sửa ngay** (mức cao hoặc lỗi, khẩn `FIX_NOW`) · **Nên xem** · **Đã xử lý** (đóng trong 30 ngày) · **Báo nhầm** (có yêu cầu báo nhầm).
  Cảnh báo đang chờ lead duyệt báo nhầm hiện ở cả tab của nó và tab Báo nhầm, để người báo không thấy nó biến mất.
- Mỗi nhóm là một nhãn trong một project. Tiêu đề do Java viết: `<NHÃN> · vừa được cấp / có trong dữ liệu trademark / trong watchlist, ảnh hưởng n dòng của m
  listing <trạng thái nặng nhất>`. "Vừa được cấp" là ngày cấp trong 30 ngày gần nhất. Dòng phụ có nhóm Nice, ngày cấp, số đơn và đường dẫn USPTO.
- Thứ tự: nhóm có listing **đang bán** lên trước, rồi mức nặng, số dòng, tên. Trong nhóm, listing đang bán, đã xuất, sẵn sàng xuất, chờ duyệt, nháp.
- Nút chính "Xem trước và sửa n dòng" dẫn tới luồng gộp của [ADR-073](ADR-073-risk-ordered-work-queue-impact-preview-and-verified-bulk-fixes.md)
  (xem trước tác động, áp dụng, hoàn tác) trên Console; quyền do `QueueService.mayFix`. Mỗi màn chỉ có một nút chính nên chỉ nhóm đầu tiên có nút chính.
- Quyền: **SELLER** thấy dòng của listing mình phụ trách; **LEAD** (và OWNER, như lead mọi project) thấy cả project, có cột người phụ trách và nút giao lại
  (`POST /app-api/listings/assign` có sẵn). Vai khác nhận 403. "Báo nhầm" chỉ nhận cảnh báo mà người đó nhìn thấy; lead trả lời ở luồng ADR-077 như cũ.
- Bảng tính: `GET /app-api/trademark/export?format=tsv|csv[&mark=]`. Ô có thể chạy thành công thức được vô hiệu như `BulkExport`.
- Công tắc e-mail 08:00 là `AuditStore.setEmailEnabled` của chính người đó.
- Chưa có catalog (và không có catalog thử): "Chưa có dữ liệu trademark" và, chỉ với quản trị viên, nút tới trang tình trạng dữ liệu. Không bao giờ ghi "an toàn".
- Giới hạn trả về: 20 nhãn, 10 dòng mỗi nhãn (phần còn lại có ở CSV), để JSON dưới 150 KB và dưới 15 câu SQL.

## Kiểm nhanh

`/app/check` có hai tab. **Listing** (`/app/check`) là chỗ của QC-1a, hợp đồng backend được quyết định trong [ADR-087](ADR-087-quick-check-listing.md). **Từ khóa** (`/app/check/keywords`)
là bản React của kiểm cụm từ ([ADR-055](ADR-055-phrase-screening-for-keywords-and-print-text.md), [ADR-056](ADR-056-phrase-screening-console.md)). `/app/keywords` chuyển hướng về tab này.

- `GET /app-api/check/keywords` trả bối cảnh (trần cụm từ, loại sản phẩm, sàn). `POST` nhận `{data, marketplace, productType}` (một cụm từ mỗi dòng hoặc file CSV
  Cerebro/Magnet, tối đa 1 MiB) và gọi đúng `PhraseScreeningService.screenConsole`. Kết quả giữ 59 phút trong `PhraseConsoleResults` như Console, theo phiên.
- Ba nhóm: **Không dùng** (BLOCK) · **Cần xem** (REVIEW) · **Dùng được** (CLEAR). Cụm từ chỉ được kiểm một phần (hết ngân sách, bỏ qua mờ, thiếu dữ liệu) vào
  Cần xem, không bao giờ vào Dùng được. Lý do: nguyên từ, cụm, viết khác đi, nhóm Nice, từ trong watchlist; kèm liên kết USPTO.
- `GET /app-api/check/keywords/{id}/sheet?format=tsv|csv&group=` (TSV: cụm từ, nhóm, lý do; CSV thêm lượt tìm), `POST .../{id}/report` với `{position, reason}`
  ghi phản hồi ADR-034 như nút của Console (chỉ thêm tham số `note`). Trần 2.000 cụm từ; vượt thì 400 `too-many-phrases`. Lỗi trả mã ổn định
  (`phrase-daily-limit`, `expired`, ...) và màn có câu "chuyện gì xảy ra, làm gì tiếp" cho từng mã.

## Công tắc

`listing-guard.app.trademark.enabled` và `listing-guard.app.quick-check.enabled`, **mặc định tắt**, kèm `app.web.enabled` và `app.nav.enabled`. Màn Trademark còn cần
`listing-guard.workspace.alerts.mode=project`. Tắt thì `/app/trademark` về `/console/workspace?check=NEW_RISK`, `/app/check*` về `/console/phrase-screening`, menu giữ
tên và trang cũ, các địa chỉ `/app-api/trademark*` và `/app-api/check/*` trả 404. Có test cho trạng thái tắt (`QuickCheckFlagsOffIntegrationTest`).

## Ngân sách

Mỗi màn là một route lazy, JS gzip dưới 6 KB (giới hạn 60 KB), khung + Listing không đổi. Một lần gọi `/app-api` cho dữ liệu đầu. Hợp đồng JSON mẫu ở
`api/src/test/resources/app-api/trademark/` và `.../check/`. Số liệu đo nằm trong mô tả PR.
