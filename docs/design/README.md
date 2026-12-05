# Listing Guard design pack

Nguồn thiết kế chính thức cho console và mọi bề mặt của Listing Guard (README, Chrome extension, trang giới thiệu). Xuất từ Listing Guard Design System v2 (2026-11-15) và canvas "Listing Guard Console – Giao diện".

## Nội dung

| Đường dẫn | Là gì |
|---|---|
| `brand.md` | Brand book: ý tưởng dấu thoi đỏ, tính cách, giọng văn, quy tắc màu, chữ, logo. Đọc trước. |
| `tokens.json` | Nguồn token (màu Light/Dark, chữ, khoảng cách, bo góc, bóng). |
| `tokens.css` | Token dạng CSS custom properties + `@font-face` Be Vietnam Pro tự host + class `.t-*` cho cỡ chữ. Sinh từ `tokens.json`. |
| `fonts/` | Be Vietnam Pro 400/500/600/700, các subset latin, latin-ext, vietnamese (woff2) và giấy phép OFL. |
| `logo/` | `lockup-horizontal(-reverse).svg`, `wordmark(-reverse/-stacked).svg`, `symbol(-reverse).svg`, `favicon.ico`, `icon-16…512.png`. |
| `screens/*.html` | 7 màn hình mockup (dữ liệu mẫu) mở được bằng trình duyệt. |
| `screens/png/*.png` | Ảnh chụp các màn hình ở 1280px. |

## Quy tắc khi đưa vào code

- Màu, khoảng cách, bo góc chỉ dùng qua biến CSS trong `tokens.css`, không viết mã hex trong CSS của trang.
- Tím đã bỏ. Cobalt `--brand` cho hành động; đỏ son `--accent` chỉ cho dấu thoi đánh dấu vấn đề và trong logo; chữ đỏ dùng `--danger`.
- Trạng thái luôn có nhãn chữ + icon, không chỉ dựa vào màu.
- Không gradient, không emoji, không viền màu một bên của thẻ.
- Chữ trên giao diện không lấy từ mockup: mọi câu là key trong `messages*.properties` (ADR-028).
- Font và logo tự host, không tải từ CDN.
- Logo: không đổi màu, không kéo giãn, khoảng trống tối thiểu bằng chiều cao chữ "x"; dưới 120px chiều rộng chỉ dùng `symbol`.

## Bảng thuật ngữ

Chữ trên giao diện: tiếng Việt là chính (tiếng Anh đi kèm trong `messages.properties`). Một khái niệm chỉ có một tên. Câu ngắn; nút là động từ, kèm số khi có ("Xuất 7 dòng", "Gửi duyệt 3 bộ"); thông báo lỗi nói cách sửa. Thêm khái niệm mới thì thêm vào bảng này trong cùng PR (ADR-075).

| Giao diện VI | Giao diện EN | Nghĩa | Không dùng |
| --- | --- | --- | --- |
| Bộ | Family | Một parent Amazon và 2–65 child | family, nhóm sản phẩm |
| Parent | Parent | Dòng gốc của bộ | cha, dòng mẹ |
| Child | Child | Một biến thể trong bộ | con, biến thể con |
| Kho | Listings | Trang danh sách listing của workspace | danh mục |
| Lỗi (chặn xuất) | Error (blocks export) | Phải sửa mới xuất được; chỉ yêu cầu bắt buộc của sàn và trademark rủi ro cao | ERROR, lỗi nghiêm trọng |
| Cảnh báo | Warning | Nên xem, không chặn | WARNING, cảnh cáo |
| Gợi ý | Hint | Tuỳ chọn | INFO, khuyến nghị |
| Rủi ro mới | New risk | Nhãn mới trúng một listing sau lần rà trước, chưa ai đánh dấu đã xem | cảnh báo mới |
| Nháp | Draft | Đang soạn | draft |
| Chờ duyệt | In review | Đã gửi, đang đợi người duyệt | pending, đang review |
| Cần sửa | Changes requested | Người duyệt trả về | từ chối, rejected |
| Đã duyệt | Approved | Được duyệt đúng nội dung hiện tại | approved |
| Có thay đổi | Changed | Đã sửa sau lần xuất hoặc lần duyệt | modified |
| Đã xuất | Exported | Đã có file xuất của nội dung này | exported |
| Cần xuất lại | Needs re-export | File đã xuất không còn khớp nội dung | xuất lại cần thiết |
| Báo nhầm | False positive | Người dùng báo một phát hiện không đúng | dương tính giả, false positive |
| Việc cần làm | Work queue | Việc gộp theo nguyên nhân (ADR-073) | hàng đợi việc |
| Hàng đợi duyệt | Review queue | Các bộ đang Chờ duyệt (ADR-072) | queue duyệt |

Tên giữ nguyên tiếng Anh vì seller và sàn dùng như vậy: SKU, parent, child, project, brand, template, trademark, watchlist, seller, lead. Vai trò OWNER của khách hàng viết trong câu là "chủ sở hữu".

## Thư viện component

Từ [ADR-065](../adr/ADR-065-console-ui-foundation-and-performance-budget.md), mọi trang console mới dựng từ các fragment Thymeleaf trong
`api/src/main/resources/templates/console/components/`, không viết markup riêng cho một trang. Trang xem mẫu: `/console/_components` (chỉ có khi
`listing-guard.console.style-guide.enabled=true`, và chỉ cho ADMIN), hiện từng component với dữ liệu mẫu, sáng và tối, VI và EN.

| File | Fragment (tham số) | Dùng cho |
| --- | --- | --- |
| `page.html` | `pageHeader(title, subtitle, crumb, trail, actions)`, `breadcrumb(trail)` | Đầu trang: tiêu đề, mô tả, đường dẫn, hành động |
| | `statusChip(kind, label)` | Trạng thái: chữ + hình (neutral, success, warning, error, info) |
| | `emptyState(id, headingId, title, text, actions)` | Danh sách hoặc trang chưa có dữ liệu |
| | `kpiCard(id, label, value, valueClass, note, extra)` | Một con số và nó đếm gì |
| | `tabs(id, label, tabs, current)` | Chuyển giữa các cách xem (liên kết, địa chỉ nói tab nào đang mở) |
| | `stepper(label, steps, current)` | Luồng nhiều bước |
| | `stickyAside(id, label, body)` (ADR-068) | Cột bên cạnh một form dài, dính khi cuộn ở màn hình rộng, xuống dưới form ở màn hình hẹp |
| | `scopeSwitcher(id, action, name, current, currentLabel, options)` | Bộ chọn project (ADR-066); `options` rỗng thì chỉ hiện tên phạm vi. Thuộc tính model `scopeKeep` (tuỳ chọn, một map) đặt lại các trường của trang thành input ẩn để đổi phạm vi không mất chúng. `ProjectViews.fill` đổ `projectsOn`, `projectScope*` vào model; trang dùng `workspace-fragments :: projectScope` |
| `data.html` | `filterBar(id, action, target, label, fields, filtered, resetHref)` | Form lọc GET; có `target` thì htmx đổi khối kết quả và đẩy địa chỉ (`hx-push-url`) |
| | `dataTable(id, caption, scroll, dense, head, body)`, `selectAllHeader`, `rowSelect(name, value, label)`, `sortHeader(label, href, dir, target)` | Bảng có tiêu đề dính, chọn dòng, sắp xếp |
| | `selectionBar(id, label, total, pageCount, filterAllowed, actions)` | Thanh thao tác hàng loạt: chọn cả trang, chọn "tất cả theo bộ lọc" |
| | `pager(shownId, shown, page, pages, prevHref, nextHref, target)`, `skeleton(rows, cols)` | Phân trang, khung chờ |
| `overlay.html` | `dialogBox(id, title, body, footer)`, `drawerPanel(...)` | `<dialog>` gốc: focus trap và Esc do trình duyệt; `dialog.js` mở bằng `data-dialog-open="id"` |
| | `toastRegion`, `toast(kind, text)` | Thông báo `role=status` (lỗi là `role=alert`) |
| `review.html` | `diffViewer(id, caption, rows)`, `commentThread(id, title, comments, form)` | Khác biệt theo cột, chuỗi bình luận (chữ người dùng luôn `th:text`) |
| | `findingsPanel(panel, feedback)`, `fieldFindings(id, entries, oob)` (ADR-068) | Bảng phát hiện của một listing hoặc một dòng của lưới, nhóm theo ô, mỗi mục có nguồn, mức, nút cuộn tới ô; hai phát hiện cùng chỗ được gộp; kết quả kiểm thử chưa lưu ghi rõ và không có nút phản hồi. Class `lg-fpanel*`/`lg-fentry*` (`lg-finding*` là của thẻ kết quả kiểm cũ). `fieldFindings` là dòng dưới một ô nhập, có thể đổi ngoài luồng (htmx) |
| `chart.html` | `lineChart(chart, id, title)`, `columnChart(chart, id, title)` | SVG vẽ ở server từ `ChartModel`, kèm bảng số liệu thay thế |

### Cách dùng

```html
<th:block th:replace="~{console/components/page :: pageHeader(title=#{x.title}, subtitle=#{x.intro}, crumb=null, trail=null, actions=~{::actions})}"></th:block>
<!-- ở cuối trang, một khối bỏ đi chứa các "ô" (slot) mà component nhận: -->
<th:block th:remove="all"><th:block th:fragment="actions"> <a class="lg-btn" ...></a> </th:block></th:block>
```

- Tham số không áp dụng thì truyền `null`. Chữ là key `messages*.properties` (VI và EN, ADR-028); component chỉ nhận chuỗi đã dịch hoặc dùng key `cmp.*` của chính nó.
- **Đặt tên fragment khác tên thẻ HTML** (`dataTable`, không phải `table`; `dialogBox`, không phải `dialog`): bộ chọn fragment của Thymeleaf cũng khớp thẻ cùng tên.
- **Không đặt `th:if` cùng `th:replace` trên một thẻ**: `th:replace` chạy trước và bỏ `th:if`. Bọc bằng `<th:block th:if>`.
- Trang đóng băng từng byte (trang chủ classic, ADR-064) dùng component với whitespace đã khớp file golden: sửa `pageHeader` là phải chạy `ConsoleClassic*GoldenTest`.

### Thêm một component

1. Viết fragment vào đúng file của nhóm (hoặc file mới trong `components/`), comment đầu fragment nói nó nhận gì. Không viết câu chữ trong template (`ConsoleTextInTemplatesTest` quét cả thư mục này và `static/console/js/`).
2. CSS vào `static/console/css/library.css` (lớp `components`): chỉ biến token, không mã hex, trạng thái có chữ + hình. Không viết `border-left` hay viền một phía trên thẻ.
3. Chữ vào `messages.properties` và `messages_vi.properties`: `cmp.*` cho chữ của component, `js.*` cho câu mà script điền.
4. Thêm một mục mẫu vào `style-guide.html` (và `StyleGuideSamples` nếu cần dữ liệu), thêm trường hợp vào `templates/console-test/component-cases.html` và một test trong `ConsoleComponentTemplateTest`.
5. Script nhỏ (ES module) vào `static/console/js/`, nạp bằng `<script type="module" th:src="@{/console/js/x.js(v=${assetVersion})}">`, bám vào thuộc tính `data-*`; không câu chữ trong script.
6. Chụp lại style guide: `LG_RUN_WORKSPACE_BROWSER=1 LG_WORKSPACE_SCREENSHOTS=docs/images/console ./mvnw -B -pl api -Dtest=ConsoleStyleGuideBrowserIntegrationTest test`, mở xem từng ảnh.

### CSS theo lớp

`static/console/css/` chứa `layers.css` (thứ tự lớp `tokens, base, layout, components, utilities`), `base.css`, `layout.css`, `components.css`, `library.css` và `utilities.css`.
Server ghép chúng một lần lúc khởi động và phát thành **một file** `/brand/app.css` (cache một năm theo `?v=`). CSS riêng của một trang nằm ở `static/console/css/pages/` (vẫn trong lớp
`components`) hoặc ở `static/console/<trang>.css` (không lớp, thắng mọi lớp, chỉ dùng class của riêng trang). Một rule ghi đè component trên cùng một phần tử phải ở lớp `components`, sau component đó:
lớp thấp hơn luôn thua bất kể độ đặc hiệu. `scripts/compare-console-styles.py` so style tính toán của từng phần tử trước và sau một thay đổi CSS.

## Khung app: menu theo vai trò và `/app-api` (ADR-080)

Từ [ADR-080](../adr/ADR-080-role-based-console-and-app-api-ready-frontend.md) (bước UI-1). Cờ `listing-guard.app.nav.enabled` (`LISTING_GUARD_APP_NAV_ENABLED`), **mặc định tắt**. Chỉ có hiệu lực khi
console, kho listing, projects bật và `listing-guard.console.mode=workspace`; console classic không đọc cờ (`ConsoleClassicNavFlagGoldenTest`). Cách bật cho demo: [demo.md](../demo.md#bật-menu-theo-vai-trò-adr-080).

Mã ở gói `api.app`, ngoài `console`:

| Lớp | Việc |
| --- | --- |
| `Viewer`, `ViewerResolver` | người đang xem: tài khoản, vai trò client, vai trò trong từng project, ngôn ngữ, múi giờ. Dựng ở rìa HTTP; service nhận nó như một giá trị. |
| `ScreenId`, `ScreenAccess` | một nơi trả lời "màn này mở cho người này không": `OPEN`, `FORBIDDEN`, `HIDDEN`. Không cấp quyền mới: mỗi dòng lặp đúng quy tắc của trang. Trang cũ vẫn giữ kiểm tra riêng cho tới khi được làm lại; ba test `ScreenAccess*ParityIntegrationTest` mở mọi trang bằng mọi vai trò và đối chiếu. |
| `nav.AppNav`, `nav.AppNavService` | menu theo bảng §3: vai trò quyết mục và thứ tự, `ScreenAccess` quyết trang nào đứng trong mục; mục rỗng bị bỏ. `nav.NavPlaces` đặt mỗi tên `layout :: nav(active)` vào đúng một nhóm (`AppFrameSourceTest`). |
| `api.AppApiMeController` | [`GET /app-api/me`](../app-api/me.md). |
| `Coded`, `Page` | giá trị liệt kê (`code`, `label`) và vị trí trang của view model. |

HTML dựng menu bằng fragment `console/components/nav :: appMenu(active)`: mỗi mục là một liên kết, bên dưới là các trang của nhóm (`app-nav__tabs`), chỉ nhóm đang ở mới hiện; mọi liên kết đều có trong tài liệu
nên tìm nhanh Ctrl+K vẫn thấy.

**Thêm một trang console mới:** (1) đặt tên `nav('<tên>')` và thêm vào `NavPlaces`; (2) nếu có trong menu: thêm `ScreenId`, một dòng trong `ScreenAccess`, chỗ đứng trong `AppNavService`; (3) tiêu đề trang không có
sẵn "Listing Guard" thì viết `<title th:replace="~{console/layout :: pageTitle(#{x.title})}"></title>`; (4) cập nhật mẫu `app-api/me` nếu menu đổi.

**`/app-api`:** cùng phiên đăng nhập và CSRF của console (chuỗi bảo mật của console); chưa đăng nhập là 401 dạng problem; chuỗi còn lại của ứng dụng từ chối `/app-api/**` để không bao giờ rơi vào chỗ mở. Controller
JSON không đọc `WorkspaceAccess`, `ProjectAccess`, `Environment` hay security context; script của console không quyết gì theo vai trò (hai điều do `AppFrameSourceTest` giữ).

## Ảnh màn hình hiện tại

Gallery chụp giao diện thật của client DEMO ở 1440 px, gồm ảnh sáng, tối (giả lập `prefers-color-scheme`; Console không có nút chọn giao diện) và bản in báo cáo quản lý. Script từ chối
trang Console thiếu băng DEMO, che email ở sidebar và chỉ tải tài nguyên từ origin localhost. Kết quả nằm trong
`screens/current/`. Mở `screens/current/index.html` để trình chiếu.

Trên Windows, chạy stack theo [hướng dẫn demo](../demo.md). Dùng tên email đã seed rồi chạy:

```powershell
py -m pip install playwright
py -m playwright install chromium
py scripts/capture-console-gallery.py --email demo-admin@example.test
```

Script đăng nhập bằng magic link lấy từ log API dev. Có thể truyền `--storage-state <file>` để dùng phiên ADMIN
demo đã đăng nhập và `--member-state <file>` để chụp thêm trang Việc của tôi. Giữ file phiên trên máy cục bộ. Nếu đổi
cổng, truyền `--url http://localhost:<cổng>`. Xem lại ảnh rồi commit các file ảnh và index do script tạo.

### Ảnh trước và sau khi chuyển ba trang sang component (ADR-065)

Chụp từ dữ liệu tổng hợp 100.000 listing bằng `scripts/compare-console-styles.py` (`docs/images/ui-foundation/<trang>-before|after-<sáng|tối>.png`): trang chủ và trang tài khoản bán **không đổi** (chỉ khác vài pixel nhiễu của Chromium);
danh sách kho đổi có chủ đích (ô chọn cả trang, thanh thao tác có viền và đếm số dòng đã chọn, nút "Áp dụng"). Style guide: `docs/images/console/components-<en|vi>-<light|dark>.png`.
