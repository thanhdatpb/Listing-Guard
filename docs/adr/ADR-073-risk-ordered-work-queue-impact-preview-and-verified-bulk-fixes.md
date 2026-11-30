# ADR-073 — Risk-ordered work queue, impact preview and verified bulk fixes

- Trạng thái: Proposed
- Liên quan: ADR-014, ADR-031, ADR-060 → ADR-072.
- Phạm vi: **Q-1**. Không đổi `/api/v1`, SDK, MCP, ruleset, `analysisVersion`, OpenAPI. Không gọi API của sàn, không gửi text kho ra ngoài, không thêm dependency.
- Số: 038 để dành; **073 và V70** trống trên `origin/main` ngày 2026-11-30.

## Bối cảnh

Sheet là bảng bị động: seller tự lọc và tự nhớ dòng nào dính nhãn mới. "Nhiều nhãn đăng ký mới mà không thể dò hết shop." Cần: việc tự đến đúng người theo mức rủi ro; biết trước một thay đổi chạm tới đâu; sửa một lần cho nhiều bộ, được kiểm lại trước khi lưu và hoàn tác được; mỗi cảnh báo có bằng chứng; người phản hồi thấy phản hồi có tác dụng.

## Quyết định

### 1. Cờ
`listing-guard.workspace.queue.enabled` (mặc định `false`). Bean (`@QueueEnabled`) chỉ có khi workspace, console, projects, audit, listing-page, families, families.variations **và** cờ này cùng bật; luồng duyệt của ADR-072 vì thế cũng có. Hồ sơ rule và yêu cầu template là tuỳ chọn. Tắt: không bean, route 404, trang cũ không có dấu vết nào, cột V70 để null, bảng V70 rỗng (`QueueDisabledIntegrationTest`).

### 2. Nhóm theo nguyên nhân
Mỗi nhóm là một nguyên nhân trong một project.

| Loại | Nguyên nhân | Khoá |
| --- | --- | --- |
| `MARK` | mọi phát hiện trademark của một nhãn, mới lẫn đã biết (nhóm có nhãn "Rủi ro mới" khi còn dòng `is_new`) | mục watchlist, nhãn, hoặc rule |
| `ERROR`, `WARNING` | một rule của một sàn, theo mức đang lưu (mức hiệu lực của project); `INFO` không vào | `pack:sàn:rule` |
| `COMMENTS` | bộ Cần sửa và bộ còn góp ý mở | một nhóm |
| `WAITING` | bộ Chờ duyệt | một nhóm |
| `CHANGES` | bộ Đã duyệt/Đã xuất/Đang bán có dòng khác `approved_hash` | một nhóm |
| `EXPORT` | project có duyệt: dòng đã duyệt chưa xuất đúng bản đó (hoặc dòng ngừng chưa gửi lệnh xoá); không duyệt: dòng sẵn sàng/đã xuất khác `exported_hash` | một nhóm |

`required_fields` cũ bị `template_required_missing` của cùng ô thay thì không đếm hai lần (như trang listing, ADR-071 §5). Child đã ngừng không vào nhóm phát hiện. Trạng thái và người phụ trách của bộ lấy ở dòng gốc (bộ không có parent: child đầu).

**Tuổi** tính từ lúc phát sinh. Phát hiện: cột mới `workspace_listing_finding.first_seen_at`, lượt rà sau chép lại khi phát hiện vẫn là nó (chỉ ghi khi cờ bật; trống thì lấy giờ rà). Việc của luồng duyệt: giờ gửi, giờ quyết, giờ góp ý, `updated_at`, `approved_at`.

### 3. Tính trực tiếp, không bảng đệm
Số được tính bằng truy vấn tổng hợp mỗi lần mở: không có bảng đệm nên không có việc đối soát và không có số cũ. Truy vấn trả về đã cộng sẵn theo (nguyên nhân, trạng thái, người phụ trách), vài trăm dòng dù có hàng chục nghìn bộ; test đối chiếu số này với số đọc từng bộ (`theFiguresAddedUpInTheDatabaseAreThoseOfTheSetsReadOneByOne`). Ba việc để đạt ngân sách:

- Không dùng truy vấn con tương quan: PostgreSQL định giá chúng cho từng dòng, vượt ngưỡng JIT, và biên dịch mất khoảng 800 ms, lâu hơn chạy.
- Câu đọc bộ của luồng duyệt chạy song song với câu gom phát hiện, trên một trong hai thread riêng; cả hai bận thì request tự chạy tuần tự. Một request hàng đợi vì thế giữ tối đa hai kết nối.
- "Rà lần cuối" đọc qua index mới `(client_id, account_id, audited_at)`.

Danh sách bộ của một nhóm đang mở, "giao cho" và sửa hàng loạt đọc từng bộ.

### 4. Thứ tự theo rủi ro
```
điểm = điểm gốc × hệ số của bộ lộ ra nhiều nhất + điểm tuổi + điểm quy mô
```

| Điểm gốc | | Hệ số | |
| --- | --- | --- | --- |
| trademark HIGH | 100 | Đang bán, Đã xuất | 1,5 |
| Lỗi | 70 | Đã duyệt, Sẵn sàng xuất | 1,3 |
| góp ý / Cần sửa | 60 | Chờ duyệt | 1,15 |
| trademark MEDIUM | 45 | Nháp, Cần sửa | 1,0 |
| Chờ duyệt | 40 | | |
| có thay đổi sau duyệt | 35 | | |
| Cảnh báo | 25 | | |
| đã duyệt chưa xuất | 20 | | |

Tuổi: 1 điểm mỗi ngày tròn, tối đa **10**. Quy mô: 1 điểm cho mỗi 5 child bắt đầu, tối đa **9**. Hai điểm cộng tối đa 19, hai mức rủi ro gần nhau nhất cách 20, nên ở cùng trạng thái, tuổi và quy mô không đẩy một nhóm vượt mức trên (trademark HIGH > Lỗi > trademark MEDIUM > Cảnh báo). Chỉ trạng thái làm được: một Lỗi trên listing sàn đang có đứng trước trademark của bản nháp. Điểm gốc của việc duyệt nằm xen giữa, ở đó tuổi và quy mô có thể đổi chỗ. Bằng điểm: điểm gốc, số child, project, loại, khoá. Mỗi thẻ có "Vì sao ở đây" nêu từng thành phần.

### 5. Vai trò, giao việc, trang mở đầu
- Seller mặc định "của tôi" (bộ mình phụ trách); "cả project" chỉ xem. Lead/Owner xem và sửa cả project. Reviewer chỉ thấy nhóm góp ý và nhóm chờ duyệt. Người ngoài project: 404.
- **Giao cho…** cần quyền đổi người phụ trách; cả nhóm hoặc các bộ đã chọn, tối đa 200 bộ một lần; bộ đi qua `FamilyService.changeOwner`, listing đơn qua đổi người phụ trách có khoá tài khoản; lịch sử ghi `OWNER`. Danh sách người nhận là seller và lead của project.
- Ở chế độ `workspace`, seller (không phải lead) mở `/console` thì vào thẳng hàng đợi; đổi được ở cuối trang hàng đợi (`workspace_queue_pref`). Mục menu "Tổng quan" trỏ `?view=home`.
- Số cạnh mục menu là số nhóm mở **của tôi** (reviewer: góp ý và chờ duyệt), đọc sau khi trang đã hiện và giữ 60 s cho mỗi người, nên không thêm câu SQL nào vào các trang khác. Không có việc thì ẩn.
- Lưu watchlist hoặc đổi mức rule thì hệ thống hỏi bộ rà ngay "ngữ cảnh nào đổi" (việc rà nền vốn làm vài giây một lần), để hàng đợi nói được đang rà lại bao nhiêu listing và vì sao; trang tự tải lại khi xong.

### 6. Xem trước tác động
Một component `impactPreview` cho: phạm vi một nhóm, một lượt sửa, thêm mục watchlist, đổi mức rule. **Không ghi gì.**

- Lượt sửa: số bộ và child theo trạng thái; dòng sạch, dòng còn phát hiện, dòng có phát hiện mới; bộ sẽ về Nháp; bộ phải duyệt lại; dòng sẽ Cần xuất lại; bộ bị loại vì không có quyền; mẫu 20 dòng có ô trước/sau.
- **"Sạch" chỉ nói khi mọi kiểm tra đã chạy.** Kiểm lại không có phát hiện nhưng chưa đủ (vd chưa có catalog trademark) thì ghi "Không có phát hiện, chưa kiểm đủ" và đếm riêng, cả ở trang kết quả.
- Kiểm lại dùng phần đánh giá của `DraftChecker` (cùng `Env` của project), lô ≤ 66, **không** qua `DraftCheckLimiter`. Giới hạn riêng: mỗi người một lượt xem trước đang chạy; tối đa `preview-max-listings` (2.000), vượt thì đề nghị chia theo tài khoản; 2 thread, hàng chờ 8. Request chờ `preview-wait` (1,5 s) rồi hiện tiến độ.
- Lượt xem trước nằm **trong bộ nhớ** của tiến trình, giữ 30 phút. Khởi động lại hoặc chạy nhiều instance thì lượt đó mất (làm lại từ bước 1).
- Watchlist (chỉ danh sách của project, chỉ khi thêm mục): quét tối đa 2.000 listing của project chỉ với đúng mục đó; "rủi ro mới" là listing đã từng rà. Đổi mức rule: tính từ phát hiện đã lưu; rule đang Tắt không có phát hiện lưu nên trang nói rõ là chưa biết số. Cả hai **không đổi cách lưu**.

### 7. Sửa hàng loạt và hoàn tác
Đây **không phải** "tự sửa" mà CLAUDE.md để ngoài phạm vi: người dùng chọn thao tác, xem từng ô, chọn dòng và bấm áp dụng; không có gì được ghi lên sàn.

- Thao tác: thay cụm từ, xoá cụm từ (khớp nguyên từ theo chữ cái Unicode, không phân biệt hoa thường; xoá thì dọn khoảng trắng, dấu nối, ngoặc rỗng do chính nó để lại), điền cột bắt buộc đang trống (gợi ý danh sách giá trị hợp lệ của T-1), áp gợi ý sửa đã được rule engine kiểm (ADR-014).
- Mặc định chỉ sửa **ô dính phát hiện của nhóm** (`CellLocator` đọc ngược đường dẫn field qua cùng cách cột dựng thành field), hoặc các cột chọn. Không bao giờ ghi cột SKU, SKU parent, parent/child, người phụ trách, lệnh file.
- Mở từ một nhóm, hoặc từ các bộ chọn trên danh sách theo bộ.
- Áp dụng: mỗi bộ một giao dịch. Dòng có `content_hash` khác lúc xem trước bị bỏ qua (`STALE`); quyền EDIT hỏi lại theo bộ (`FORBIDDEN`); xung đột khoá lạc quan (`CONFLICT`). Bộ đi qua `FamilyService.save`, listing đơn qua `ListingEditor`; trạng thái theo ADR-072: bộ Chờ duyệt về Nháp, dòng đã duyệt bị đổi thì thành chưa duyệt. Rà nền được báo một lần cho mỗi bộ sau commit. Một lượt xem trước chỉ áp dụng được một lần.
- **Lịch sử:** bảng riêng `workspace_bulk_run` và `workspace_bulk_run_row` (ids, mã, số đếm, hash; cụm từ người dùng gõ nằm ở dòng lượt và không vào log), cộng `bulk_run_id` trên lịch sử listing và trên lượt lưu bộ; loại lượt lưu bộ thêm `BULK` và `UNDO`. Chọn bảng riêng vì một lượt gồm nhiều bộ và cả listing đơn.
- **Hoàn tác** cả lượt trong `undo-window` (24 giờ), một lần, bởi người tạo hoặc lead/owner. Chỉ khôi phục dòng có nội dung đúng như lượt đã ghi; dòng sửa tiếp (`EDITED`), mất (`GONE`), hết quyền (`FORBIDDEN`) hay lịch sử đã cắt mất bản trước (`NO_VERSION`) được liệt kê và bỏ qua. Khôi phục tạo **phiên bản mới**.
- Trang kết quả (50 dòng mỗi trang): số dòng đã sửa, sạch, chưa kiểm đủ, còn phát hiện, bỏ qua kèm lý do; "Xuất phần đã đổi" (ADR-070) theo từng tài khoản khi mọi dòng đã sửa của bộ qua cổng (và đã duyệt, nếu project yêu cầu), nếu chưa thì nói vì sao.

### 8. Drawer bằng chứng
`evidenceDrawer`, mở từ thẻ nhóm, trang bộ, trang listing và trang duyệt: rule, nguồn, mức đang áp dụng và **vì sao ở mức đó**; trademark: nhãn, serial, trạng thái, nhóm Nice, trạng thái TSDR gần nhất, phiên bản catalog, liên kết tra cứu chính thức khi có serial; **catalog không lưu chủ sở hữu và ngày nộp** nên ghi rõ thế; mục watchlist (ai thêm, khi nào, ghi chú); yêu cầu template (cột, chữ gốc, version); tỉ lệ Báo nhầm của rule trong project và phản hồi gần nhất. Bằng chứng gắn với một kết quả rà: kết quả đổi thì trang nói là cũ. Bằng chứng của một nhóm không hiện listing hay câu chữ nào; của một listing thì theo quyền xem listing đó.

### 9. Phản hồi đã được dùng
Khi mức một rule đổi, `workspace_rule_event.false_positives` ghi số phản hồi Báo nhầm của rule trong project tại lúc đó (cột thêm, cách lưu của ADR-067 không đổi; `LevelChangeListener`). Hàng đợi có khối "Thay đổi từ phản hồi": các lần đổi mức trong 30 ngày có số đó lớn hơn 0, ai đổi, lý do, bao nhiêu phản hồi; người từng báo nhầm rule đó thấy "Có tính phản hồi của bạn".

## Hiệu năng
Số đo ở [deploy-readiness](../deploy-readiness.md#hàng-đợi-và-sửa-hàng-loạt-adr-073): trên 100.000 listing và 22.000 phát hiện, hàng đợi p95 391–487 ms, 15 câu SQL (14 trên thread của request và 1 trên thread riêng; không tăng theo số bộ); xem trước 2.000 listing tối đa 7,0 s, request khác vẫn trả lời.

Lần đo đầu là 1.692 ms; ba việc ở §3 đưa xuống mức trên. Biên còn lại **hẹp** (13 ms ở trang chậm nhất), đo trên máy phát triển. Nếu dữ liệu thật nhiều phát hiện hơn nhiều, bước tiếp theo là bảng đệm có đối soát.

## Chưa làm / câu hỏi mở
- **Áp dụng chạy đồng bộ trong request**: 2.000 dòng ở 955 bộ mất 53 s trên máy đo, nút bị khoá, không có thanh tiến độ. Chạy nền có tiến độ là việc tiếp theo nếu seller làm lượt lớn thường xuyên.
- Thời gian **hoàn tác lượt lớn chưa đo**: dữ liệu đo không có lịch sử. Hoàn tác được kiểm bằng test và demo trình duyệt.
- Lượt xem trước ở bộ nhớ (§6): triển khai nhiều instance cần chỗ lưu chung.
- Số trước khi lưu chưa có cho nhập watchlist từ Sheet, cho sửa mục đã có và cho watchlist của cả client.
- Số cạnh menu phải tính hàng đợi của người đó (khoảng 0,4 s trên dữ liệu đo), tối đa một lần mỗi 60 s cho mỗi người; không chặn trang, và có thể trễ tối đa 60 s sau khi người khác sửa.
- `docker-compose.yml` và tệp mẫu môi trường chưa truyền cờ này (các cờ tiền đề cũng chưa được truyền).
- Chữ VI/EN chưa được seller đọc lại.

## Bổ sung cho các ADR trước
ADR-061: lưu hàng loạt báo rà một lần cho mỗi bộ (`ListingsChanged`, lý do `SAVE`); `first_seen_at`. ADR-065: thêm `impactPreview`, `evidenceDrawer`, `evidencePanel` vào thư viện và style guide; `dialog.js` nhớ nút mở của từng hộp thoại để trả focus đúng chỗ khi mở lồng nhau. ADR-067: cột `false_positives` trên sự kiện đổi mức. ADR-068: `DraftChecker.evaluate` dùng chung, không qua giới hạn của nút. ADR-069: loại lượt lưu bộ `BULK`, `UNDO`.
