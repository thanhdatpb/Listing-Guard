# ADR-074 — Portfolio and project dashboards

- Trạng thái: Proposed
- Liên quan: ADR-058, ADR-061, ADR-064 → ADR-073.
- Phạm vi: **P-3**. Không đổi `/api/v1`, SDK, MCP, ruleset, `analysisVersion`, OpenAPI. Không gọi API của sàn, không gửi text kho ra ngoài, không thêm dependency.
- Số: 038 để dành; **074 và V71** trống trên `origin/main` ngày 2026-12-01.

## Bối cảnh

CCO quản lý chung 4 project và trực tiếp 2 project chưa có lead. Cần một màn thấy: project nào tắc ở khâu duyệt, đâu có rủi ro trademark mới và xử lý mất bao lâu, xuất được bao nhiêu, cảnh báo có đáng tin không. Lead cần bảng tương tự cho project của mình. Amazon đếm theo bộ, Etsy đếm theo listing. Số đếm trên dữ liệu lớn phải nhanh.

## Quyết định

### 1. Cờ và quyền
`listing-guard.workspace.dashboards.enabled` (mặc định `false`). Bean (`@DashboardsEnabled`) chỉ có khi mọi điều kiện của hàng đợi (ADR-073) và cờ này cùng bật. Tắt: không bean, route 404, menu và trang như cũ, bảng V71 rỗng, hai cột mới của nhật ký xuất để null, `check=BLOCKED` không phải bộ lọc (`DashboardDisabledIntegrationTest`).

Bảng là của các project người đó **làm lead**; OWNER là lead của mọi project. Người khác, kể cả ADMIN chưa được thêm làm lead (ADR-066: ADMIN không vì thế mà điều hành project), và project mình không lead: **404**. Không có `project` trong địa chỉ thì mở **mọi project mình lead**; bảng không dùng và không ghi "project đang chọn" của các trang kho, để mục menu luôn mở toàn cảnh. Lead của một project thấy thẳng bảng project đó.

Cài đặt project `dashboard.show-people` (mặc định `true`, chỉ hiện ở trang cài đặt khi cờ bật): `false` ẩn bảng theo seller, cả trong báo cáo.

### 2. Bảng tổng hợp (V71)
| Bảng | Nội dung |
| --- | --- |
| `workspace_dashboard_count` | một dòng cho mỗi tài khoản bán × ngày × chỉ số × chiều × người |
| `workspace_dashboard_state` | tài khoản được đếm lúc nào, số "hiện trạng" thuộc ngày nào |
| `workspace_dashboard_group` | nhóm việc của hàng đợi theo project: mở từ lúc nào, hết lúc nào |
| `workspace_dashboard_breakdown` | số nhóm mở chạm tới mỗi tài khoản, brand, seller |
| `workspace_dashboard_risk` | mỗi lần một nhãn thành rủi ro mới của một listing, tới khi được xử lý |

`workspace_export_log` thêm `set_count` và `export_scope` (chỉ ghi khi cờ bật). Mọi bảng có `client_id` và khoá ngoại ghép; chỉ chứa id, mã, số, nhãn và thời gian. `workspace purge` xoá cả năm bảng; `workspace export` ghi `dashboard-history.json` (rủi ro và nhóm việc, là phần không dựng lại được từ dữ liệu khác).

- **Số hiện trạng** (bộ theo trạng thái, Có thay đổi, child mới chờ xuất, rủi ro mới, bị chặn, rule và nhãn đang chặn) ghi theo ngày đếm; trang đọc ngày mới nhất của mỗi tài khoản.
- **Số phát sinh** (gửi duyệt, duyệt, yêu cầu sửa, xuất, mở chặn, phản hồi, dòng được sửa hàng loạt) ghi vào ngày nó xảy ra, theo múi giờ `Asia/Ho_Chi_Minh`.

Trạng thái và người phụ trách của một bộ lấy ở dòng parent (bộ không có parent: child đầu theo SKU), như ADR-069. "Có thay đổi" và "child mới chờ xuất" dùng đúng định nghĩa của màn Thay đổi chưa xuất (ADR-070).

### 3. Cập nhật: một cách đếm, hai lúc đếm
Số của một tài khoản luôn được **đếm lại từ dữ liệu gốc** bằng cùng một bộ câu lệnh (xoá rồi ghi, một giao dịch, khoá theo tài khoản). Không có phép cộng trừ theo sự kiện, nên hai đường không thể lệch nhau và chạy lại không đổi gì.

- **Sau commit:** ghi listing, ghi kết quả rà, ghi nhật ký xuất và ghi phản hồi công bố `WorkspaceEvents.DataTouched`; tài khoản được nhớ và đếm lại mỗi `refresh-delay` (3 s), đếm lại số phát sinh của hôm nay và hôm qua.
- **Đối soát:** lúc khởi động và mỗi `reconcile-interval` (15 phút), đếm lại mọi tài khoản với `history-days` (100) ngày. Thay đổi không công bố (vd thêm góp ý, đổi thành viên, SQL tay) được đưa vào ở lượt này.

Đếm lại cả tài khoản thay vì cộng dồn được chọn vì kho có nhiều đường ghi; số sai âm thầm tệ hơn số trễ vài giây. Giá: trên 100.000 listing, đếm cả 30 tài khoản mất 4,7–7 s ở luồng nền.

`DashboardCountsIntegrationTest` đi một chuỗi thao tác (gửi, duyệt, yêu cầu sửa, xuất, sửa sau xuất, báo nhầm, sửa hàng loạt), kiểm số **chỉ từ sự kiện** với số đọc trực tiếp và với tổng của danh sách mà số đó mở, rồi kiểm đối soát hai lần không đổi dòng nào.

### 4. "Bị chặn" và liên kết từ số
**Bị chặn** là bộ có ít nhất một dòng (không tính child đã ngừng) mà theo dữ liệu đang lưu: chưa có kết quả, hoặc kết quả có lỗi, hoặc thiếu phần trademark thuộc loại giữ lại; và chưa ai mở chặn cho đúng nội dung này. Kết quả của chữ cũ được tính như đang lưu cho tới khi rà lại (cổng thật hỏi thêm hash đầu vào, SQL không tính được). `block-on-error=false` thì không gì bị chặn. Danh sách kho có thêm `check=BLOCKED` (chỉ khi cờ bật) dùng **cùng câu điều kiện**.

| Số | Mở |
| --- | --- |
| Bộ theo trạng thái | danh sách theo bộ, `status=` |
| Bị chặn, Rủi ro mới | danh sách theo bộ, `check=BLOCKED` / `NEW_RISK` |
| Chờ duyệt | hàng đợi duyệt |
| Có thay đổi, Child mới chờ xuất | Thay đổi chưa xuất (trang đếm theo bộ; "child mới" đếm theo child) |
| Nhóm việc mở theo mức | Việc cần làm, `scope=all&tier=` |
| Tài khoản, seller (bảng project) | danh sách theo bộ, `account=` / `owner=` |

Số "trong kỳ", lịch sử trademark, xu hướng, rule và nhãn đang chặn và số theo brand **không** có liên kết: không có danh sách nào lọc đúng theo chúng.

Bộ lọc `status=` của danh sách hiện bộ có **bất kỳ dòng nào** ở trạng thái đó; bảng đếm theo trạng thái của bộ (dòng gốc). Hai số bằng nhau khi child theo parent (bất biến của ADR-069/072). Dữ liệu vi phạm bất biến (đã thấy ở bộ đo giả, và ở một bộ không có parent có child khác trạng thái) thì lệch: bảng giữ số theo bộ để tổng các trạng thái bằng số bộ.

### 5. Trang đọc gì
Bảng V71, cộng ba thứ không cộng dồn được, mỗi thứ từ một bảng sự kiện nhỏ: **tuổi chờ** trung vị và lâu nhất (lượt đang chờ), **thời gian chờ duyệt** trung vị theo tài khoản, brand, seller (lượt đã quyết trong kỳ), và **thời gian xử lý** trademark (bảng rủi ro). Ngoài ra: yêu cầu template của template mới nhất mỗi tài khoản Amazon, các lần đổi mức rule có tính phản hồi (Q-1) và phản hồi cấp client khi hồ sơ rule bật. Không đọc bảng listing. Mỗi trang ≤ 15 câu SQL (`DashboardPagesIntegrationTest`).

- **Trademark** đếm theo **listing**. Một rủi ro mở khi lượt rà đánh dấu nhãn là mới (catalog hoặc watchlist đổi); đóng khi kết quả sau đó không còn nhãn (`CLEAN`), khi có người mở chặn (`OPENED`), hoặc khi listing bị xoá (`REMOVED`, không tính vào thời gian). Thời gian tính từ lúc phát hiện xuất hiện đầu tiên (`first_seen_at`, ADR-073).
- **Độ chính xác:** phản hồi trong cửa sổ của hồ sơ rule (90 ngày), cùng ngưỡng "cần xem lại" (ADR-067: > 20% trên ≥ 10 phản hồi).
- **Template:** tài khoản dưới 100% khi file chưa đọc đủ hoặc còn cột chưa có mức (từ file hay đánh tay).

### 6. Giao diện
`/console/workspace/dashboard`, đọc từ trên xuống: **tắc ở đâu** (mỗi project một thẻ, project có bộ chờ lâu nhất đứng trước; "Chưa có lead") → **trademark** → **độ chính xác cảnh báo** → **template** → **xu hướng 12 tuần** → **rule và nhãn đang chặn**. Bảng project thêm ba bảng theo brand, tài khoản, seller. Kỳ 7/30/90 ngày ở địa chỉ (`days=`); giá trị khác là 30. Có "Cập nhật lúc". htmx chỉ thay vùng bảng, giữ focus; không có script vẫn dùng được.

Trạng thái: đang tải (`loadingIndicator`); lỗi (câu và "Thử lại", cả khi request htmx không về); rỗng (project chưa có tài khoản bán); một phần ("Đang đếm lần đầu: x/y tài khoản"; bảng trademark cắt ở 12 thay đổi, bảng template ở 15 tài khoản, có nói số bị cắt).

Thư viện thêm `components/board.html` (`figureList`, `projectCard`, `figureTable`), có ở `/console/_components` và `ConsoleComponentTemplateTest`.

### 7. Báo cáo cho quản lý (mở rộng ADR-058)
`/console/workspace/dashboard/report`: một project hoặc tất cả, cùng quyền, cùng kỳ; một bảng tổng hợp theo project rồi các khối như bảng. In bằng lệnh in của trình duyệt trên A4 dọc lề 12 mm (dùng trang `pilot` đã có); menu, bộ chọn và nút không in. Trang Tổng quan quản lý của ADR-058 có liên kết sang bảng điều hành khi cờ bật.

## Hiệu năng
Số đo ở [deploy-readiness](../deploy-readiness.md#bảng-điều-hành-adr-074): trên 100.000 listing, p95 87–118 ms (ngân sách 800), HTML 106–125 KB.

## Chưa làm / câu hỏi mở
- Xu hướng chỉ có số phát sinh; **không vẽ lịch sử của số hiện trạng**. Số hiện trạng từng ngày được lưu từ khi bật nhưng chưa vẽ.
- Nhóm việc "đã xử lý" tính từ khi bật cờ, độ chính xác theo nhịp đếm; nhóm hết rồi mở lại là hai dòng.
- Rủi ro mới đã được xử lý **trước** khi bật cờ không có trong lịch sử. Rủi ro phát sinh và xử lý trọn trong một khoảng `refresh-delay` có thể không được ghi.
- Lượt xuất ghi trước khi bật cờ không có số bộ: số "bộ đã xuất" không tính chúng (số dòng và file vẫn tính). Lượt xuất chọn tay từng dòng (không theo phạm vi của ADR-070) được tính là "cả bộ".
- **Bộ nhớ sự kiện ở trong tiến trình:** khởi động lại thì lượt đối soát đầu bù lại. Nhiều instance: mỗi instance đếm thay đổi của mình và đều đối soát (khoá theo tài khoản nên không ghi trùng).
- Đối soát đếm mọi tài khoản mỗi 15 phút; với rất nhiều client cần giãn nhịp hoặc chỉ đếm tài khoản đổi.
- Chữ VI/EN chưa được người dùng đọc lại. Chưa đo với 4+ project (HTML tăng khoảng 10 KB mỗi project).
