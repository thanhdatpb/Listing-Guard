# ADR-065 — Console UI foundation and performance budget

- Trạng thái: Proposed
- Liên quan: ADR-020, ADR-027, ADR-028, ADR-034, ADR-040–042, ADR-046, ADR-059, ADR-060, ADR-061, ADR-062, ADR-063, ADR-064.
- Phạm vi: thư viện component Thymeleaf cho console, CSS theo lớp, ES module nhỏ cho trang, trang style guide, cache và nén cho asset console, chỉ mục trigram cho tìm listing, ngân sách hiệu năng và
  cách đo. Không đổi `/api/v1`, SDK, MCP, ruleset, `analysisVersion`, OpenAPI, quyền, dữ liệu lưu hay cách tính kết quả.
- Số ADR và migration: 038 để dành, 064 và V61 là W-console-mode (đã merge); **065 và V62** là số trống tiếp theo trên `origin/main`. Đã kiểm `git ls-remote --heads origin` và cây `docs/adr`,
  `api/src/main/resources/db/migration` của mọi nhánh còn mở: không nhánh nào thêm `ADR-065`… hay `V62`….

## Bối cảnh

Console sắp có thêm nhiều trang (project, vai trò, luồng duyệt, bảng điều hành) và sẽ là nơi seller làm việc cả ngày thay cho Google Sheet. Hôm nay: mọi style nằm trong một `app.css` 47 KB; mỗi trang tự viết
markup cho bộ lọc, bảng, phân trang, trạng thái trống; asset của trang (`editor.js`, `role-home.css`…) không có cache dài hạn; ô tìm kiếm của danh sách kho dùng `ILIKE '%…%'` không có chỉ mục; chưa có ngân sách
hay phép đo tải trang. Giữ kiến trúc render phía server + htmx: không SPA, không framework JS, không công cụ build.

## Quyết định

### 1. Thư viện component: fragment Thymeleaf trong `templates/console/components/`

| File | Fragment |
| --- | --- |
| `page.html` | `pageHeader` (tiêu đề, mô tả, dòng phụ, breadcrumb, hành động), `breadcrumb`, `statusChip`, `emptyState`, `kpiCard`, `tabs`, `stepper`, `scopeSwitcher` |
| `data.html` | `filterBar`, `dataTable` (+ `selectAllHeader`, `rowSelect`, `sortHeader`), `selectionBar`, `pager`, `skeleton` |
| `overlay.html` | `dialogBox`, `drawerPanel`, `toastRegion`, `toast` |
| `review.html` | `diffViewer` (theo cột), `commentThread` |
| `chart.html` | `lineChart`, `columnChart` (từ `ChartModel`), bảng số liệu thay thế `chartData` |

Quy ước (giữ bằng test, `docs/design/README.md` có cách thêm component):

- **Tham số rõ, không đọc model.** Mỗi fragment có một comment đầu nói nó nhận gì; tham số không áp dụng truyền `null`. Phần nội dung thay đổi (nút của đầu trang, ô lọc, hàng của bảng) là **ô (slot)** truyền
  bằng fragment expression `~{::tên}`; các ô của một trang nằm trong một khối `<th:block th:remove="all">` ở cuối file (khối đó không ra HTML).
- **Chữ là key.** Component không viết câu: chữ của chính nó là key `cmp.*`, câu mà script điền là `js.*` (có `{n}`), chữ của style guide là `sg.*`; VI và EN (ADR-028). `ConsoleTextInTemplatesTest`
  và `ConsoleMessageBundlesTest` quét thêm `components/` và `static/console/js/`.
- **Trạng thái là chữ + hình** (ADR-040): `statusChip`, `stepper`, `diffViewer`, biểu đồ (nét liền/đứt/chấm, kiểu cột) không chỉ dùng màu. Chữ của người dùng (bình luận, nội dung listing) luôn `th:text`.
- **Chạy không cần script, htmx và module chỉ cải thiện.** `filterBar` là form GET; có `target` thì htmx đổi khối kết quả bằng `hx-select` (server vẫn trả cả trang, không có nhánh `HX-Request` riêng) và đẩy địa chỉ
  bằng `hx-push-url`, nên liên kết và nút Back giữ bộ lọc. Phân trang và sắp xếp là liên kết. Nút hàng loạt là nút submit của form.
- Hai bẫy của Thymeleaf đã gặp khi làm, ghi vào tài liệu và có test: (a) tên fragment trùng tên thẻ HTML (`table`, `dialog`, `data`, `head`, `body`) bị bộ chọn khớp cả thẻ — đặt tên khác (`dataTable`…);
  (b) `th:if` cùng `th:replace` trên một thẻ: `th:replace` chạy trước và bỏ `th:if` — bọc bằng `<th:block th:if>`. Một chuỗi trong biểu thức có hai dấu `__` bị hiểu là tiền xử lý: dùng `th:classappend`.
- **Chọn "tất cả theo bộ lọc"**: `selectionBar` có nút này (`filterAllowed=true`), bật một input ẩn `selection=filter` để endpoint nhận. **Danh sách kho không bật nó**, vì `clone`, `export`, `status` chưa nhận
  "theo bộ lọc" (chúng nhận id đã chọn; xuất giới hạn 2.000): thêm là đổi hành vi của ba endpoint, để một ADR sau. Style guide bật nó để chứng minh khung.
- **`scopeSwitcher`** chỉ là khung cho bộ chọn project của P-1: một form GET đưa phạm vi lên địa chỉ; chưa có dữ liệu project nên chưa trang nào dùng.
- **Sắp xếp**: `sortHeader` (`aria-sort`, hình mũi tên) có trong thư viện và style guide; danh sách kho **chưa** dùng vì thứ tự của nó (gia đình cha–con theo tài khoản) là một phần của truy vấn.

**Trang đã chuyển** (các trang khác giữ nguyên):

| Trang | Dùng | Ghi chú |
| --- | --- | --- |
| Danh sách kho `/console/workspace` | `pageHeader`, `filterBar` (htmx + `hx-push-url`), `emptyState` ×2, `selectionBar`, `dataTable`, `selectAllHeader`, `rowSelect`, `pager`, `statusChip` | Mọi id test cần giữ nguyên (`workspace-table`, `workspace-select-form`, `bulk-*`…). Có ô chọn cả trang và đếm dòng đã chọn; phím `/` tới ô tìm. |
| Trang chủ classic `/console` | `pageHeader` (trong đó `actions` là ô), `kpiCard` ×4 | **Từng byte của phần đầu không đổi**: file golden của ADR-064 (`ConsoleClassic*GoldenTest`) vẫn đúng với `pageHeader` mới; whitespace của fragment nằm trong thứ golden so. |
| Quản lý tài khoản bán `/console/workspace/accounts` | `pageHeader`, `emptyState`, `dataTable`, `statusChip` | |

### 2. CSS theo lớp

`static/console/app.css` (47 KB) được tách thành `static/console/css/`: `layers.css` (khai báo thứ tự `@layer tokens, base, layout, components, utilities` một lần, và các sắc phái sinh từ token), `base.css`,
`layout.css` (khung trang, sidebar, đầu trang, lưới, đăng nhập), `components.css` (phần còn lại của app.css), `library.css` (CSS của thư viện, mới) và `utilities.css` (một việc mỗi class, và phần ghi đè khi in).
CSS riêng của một trang: `css/pages/workspace-listing.css` (chữ tô đỏ của rà nền và nhóm của trình sửa; chỉ ba trang dùng) nạp thêm sau lớp chung, ở lớp `components`.

- **Một file vẫn là `/brand/app.css`.** `ConsoleStyleBundle` ghép các file một lần lúc khởi động, `BrandStyleController` phát với cache một năm `immutable`. Nhờ vậy `layout.html` vẫn chỉ nạp một sheet chung (một
  request, và HTML của trang classic **không đổi byte**: goldens của ADR-064 còn đúng); `BrandAssets.version()` băm các file của lớp. Không build tool, không `@import` (nó nối tiếp các request).
- **Không đổi giao diện** là thứ được đo, không chỉ tin. `scripts/compare-console-styles.py` đăng nhập, mở 17 trang chính ở sáng và tối, chụp ảnh và lấy **style tính toán của từng phần tử**
  (mọi thuộc tính) trước và sau. Kết quả trên bản gộp lớp: ở console classic và ở chế độ workspace, **không phần tử nào đổi style tính toán** (`ConsoleCssLayersTest` giữ hình dạng; ảnh khác nhau vài pixel
  là nhiễu của Chromium: hai lần chụp cùng một build cũng khác 10–26 pixel). Lần đo đầu **bắt được hai chỗ đổi thật** mà phân tích tĩnh bỏ sót, đã sửa: `.lg-section` (đặt làm tiện ích thì thắng
  `.lg-section-title` trên cùng phần tử: lề 0 thành 16 px) và `.lg-plain` / `.lg-inline` (thắng `.lg-state-counts`). Nguyên tắc rút ra, ghi trong `layers.css`: **lớp thấp hơn luôn thua lớp cao hơn
  bất kể độ đặc hiệu**, nên một rule ghi đè component trên cùng phần tử (`.app-nav__link .app-nav__count` trên `.lg-chip`, `.lg-auth__card` trên `.lg-card`) phải ở lớp `components`, sau component đó.
- Sheet của trang không lớp (`editor.css`, `bulk.css`, `role-home.css`) vẫn thắng mọi lớp: chúng chỉ đặt tên class của riêng trang. `ConsoleAppCssTest`, `ConsolePageCssTest`, `ConsoleContrastTest` quét
  cả bộ file lớp (không mã hex, mọi biến là token, không viền một phía của thẻ, không gradient, không emoji).
- Hover, focus và bản in không nằm trong ảnh chụp. Bản in: các rule ghi đè khi in nằm ở `utilities` (lớp cuối) để vẫn thắng component; `@page pilot` ở ngoài lớp (nó không thuộc cascade). Chưa so bản in
  của báo cáo quản lý sau khi tách (xem "Chưa làm").

### 3. JavaScript: ES module nhỏ trong `static/console/js/`

`clipboard.js` (thay `copy.js`: cùng thuộc tính `data-copy-from`, `data-copied`, `data-failed`), `unsaved-changes.js` (`form[data-unsaved-guard]` hỏi trước khi rời trang; ô `data-unsaved-ignore` không
tính), `selection.js` (chọn cả trang, trạng thái nửa chọn, đếm, "tất cả theo bộ lọc"), `shortcuts.js` (`data-shortcut="/"`, `?`, `n`…; không bắn khi đang gõ), `dialog.js` (mở/đóng `<dialog>`, trả focus, đóng toast),
`auto-submit.js` (`data-autosubmit`). Mỗi trang nạp riêng cái nó cần bằng `<script type="module" src="/console/js/x.js?v=…">`. Không câu chữ trong script (câu là `js.*` qua `data-i18n-*`).

**Gom phần trùng:** chỉ `copy.js` → `clipboard.js` (cả bốn trang dùng nó đều chưa đóng băng). `keys.js`, `bulk.js`, `phrase-screening.js`, `rewrite.js` còn mã chép clipboard riêng nhưng hành vi khác nhau (ẩn nút
đến khi có clipboard, gửi sau khi chép, trả lời qua `role=status` khác) và có test riêng: gom chúng là một PR sau, không chung với thay đổi này (xem "Chưa làm").

### 4. Trang style guide `/console/_components`

Hiện từng component với dữ liệu mẫu (bịa), theo ngôn ngữ và giao diện của người xem. **Có hai tầng cổng**: cờ `listing-guard.console.style-guide.enabled` (mặc định `false`; tắt thì đường dẫn là **404 cho mọi người,
kể cả ADMIN**), và khi bật thì chỉ tài khoản `ADMIN` (MEMBER 403, chưa đăng nhập về trang đăng nhập). Console chưa có khái niệm "quản trị hệ thống": người vận hành đặt cờ là người quyết định trang có tồn tại,
vai trò ADMIN quyết định ai trong console được mở. Trang không đọc dữ liệu của client, không ghi gì, `Cache-Control: no-store`. Playwright chụp 4 ảnh (EN/VI × sáng/tối) và điều khiển các phần
(`ConsoleStyleGuideBrowserIntegrationTest`, bật bằng `LG_RUN_WORKSPACE_BROWSER=1`).

### 5. Cache và nén

- **Cache.** `ConsoleAssetCache` (interceptor cho `/console/*.js`, `/console/*.css`, `/console/js/**`, `/console/css/**`, `/console/vendor/**`): request có `?v=` bằng `BrandAssets.version()` →
  `Cache-Control: public, max-age=31536000, immutable`; không có `v` hoặc khác phiên bản → `no-cache` (giữ nhưng hỏi lại, trả 304 khi không đổi). An toàn vì `BrandAssets.version()` băm **mọi file** của
  `static/brand/`, `static/console/` và bản gộp CSS, cùng phiên bản htmx. Mọi trang mới ghi `?v=${assetVersion}`; trang classic đóng băng (`editor.html` và đoạn htmx dùng chung) giữ địa chỉ cũ nên chỉ hỏi lại.
  Đã thêm `?v=` vào `edit-mode`, `rewrite`, `pod-readiness`, `api-keys`, `policy-changes`, `phrase-screening`, `bulk` và `workspace-edit`; fragment `layout :: htmxCached` là bản htmx có `?v=`.
  HTML của trang không bao giờ lưu (`no-store`), như trước.
- **Nén.** `server.compression` bật cho `text/html`, `text/css`, `text/javascript`, `application/javascript`, `image/svg+xml`, `text/plain`, từ 1 KB. Từ [ADR-083](ADR-083-react-frontend-for-role-based-app.md), máy chủ nén thêm JSON và problem JSON. CSV tiếp tục đi theo đường tải file.
  Cloudflare cũng nén ở cạnh biên và (với Tunnel) lấy bản đã nén của origin như đang có; cài đặt này cho trình duyệt đi đường khác và cho đoạn từ tunnel tới server. BREACH: Spring Security che token CSRF
  mỗi lần (XOR), và Cloudflare đã nén cùng các trang đó, nên bật ở origin không thêm rủi ro. Tắt bằng `LISTING_GUARD_COMPRESSION_ENABLED=false`.

### 6. Tìm kiếm và phân trang

- **V62** (`V62__workspace_listing_search_trigram.sql`, additive): `CREATE EXTENSION IF NOT EXISTS pg_trgm` (đã có từ V15) và hai chỉ mục GIN `gin_trgm_ops` trên `sku` và `title` của `workspace_listing`,
  `WHERE deleted_at IS NULL`. Câu truy vấn **không đổi**: `sku ILIKE ? ESCAPE '\' OR title ILIKE ? ESCAPE '\'` tự dùng chỉ mục (BitmapOr). Build chỉ mục là transaction thường (khoá ghi vài giây ở vài trăm nghìn
  listing; kho tắt mặc định và ghi theo đợt), không `CONCURRENTLY` (sẽ cần hai migration như V26/V27). Từ khoá dưới ba chữ không có trigram: PostgreSQL quét bảng như trước, vẫn trong ngân sách ở 100.000 listing.
- **EXPLAIN** (`WorkspaceSearchIndexIntegrationTest`): trên 100.000 listing, `COUNT` và trang của danh sách khi tìm một từ hiếm dùng `Bitmap Index Scan` trên hai chỉ mục và không có `Seq Scan on workspace_listing`;
  số đo ở mục "Số đo".
- **Keyset hay offset: giữ `OFFSET`.** Ngân sách danh sách là p95 < 500 ms ở 100.000 listing; trang cuối (offset 99.950, tệ nhất) đo được 336–413 ms p95 ở trang HTTP, và 229 (trang) + 44 (`COUNT`) ms ở SQL: dưới ngân sách.
  Keyset cần một khoá sắp xếp ổn định mà thứ tự hiện tại (`marketplace, lower(account), account, COALESCE(parent_sku, sku), is_child, sku`) không có trong một chỉ mục, và liên kết "trang N" sẽ mất. Quyết định
  **xem lại khi** trang cuối vượt 500 ms p95 trên bộ đo (ước tính tuyến tính theo số listing: khoảng nửa triệu listing trên máy đo này), hoặc khi kho cho phép sắp xếp theo cột; khi đó keyset theo
  `(account_order, family, is_child, sku)` với chỉ mục `(account_id, COALESCE(parent_sku, sku), (parent_sku IS NOT NULL), sku)`.

### 7. Ngân sách và cách đo

| Chỉ tiêu | Ngân sách |
| --- | --- |
| Danh sách kho, 100.000 listing, p95 phía server | < 500 ms |
| Trang một listing, p95 | < 400 ms |
| Trang chủ / bảng điều hành, p95 | < 800 ms |
| HTML của một trang | < 150 KB |
| JavaScript của một trang | < 30 KB (**tính theo byte truyền đi, đã nén**: htmx một mình 50 KB chưa nén, 17 KB nén) |
| Câu SQL của một request | ≤ 15 và không N+1 |

- **Dữ liệu**: `scripts/seed-perf-data.sh` (psql, chỉ chạy trên `127.0.0.1` và trên database tên `lg_test_*`/`lg_perf_*`, chỉ ghi client `perfsynth`): 100.000 listing, 30 tài khoản bán, 80% có trạng thái rà nền,
  10 tài khoản console, 20.000 lượt kiểm trong 8 tuần. **Phép đo**: `scripts/measure-console-pages.sh` đăng nhập bằng link của profile `dev` (đúng cách các script trình duyệt đăng nhập), đo bằng `curl`
  (`time_starttransfer`, `size_download`, gzip bật) 20 lần sau 3 lần làm nóng, in p50 và p95, cộng cỡ HTML, cỡ nén và JS truyền đi, và `--strict` thoát 1 khi vượt ngân sách.
- **Bộ đếm câu SQL trong test, không thêm thư viện**: `api/src/test/.../perf/QueryCounter` bọc `DataSource` bằng JDK proxy (`CountingDataSourceConfig`), đếm mọi `execute*` của luồng đang đếm. Ba lớp test
  (`ConsoleClassicQueryBudgetTest`, `ConsoleWorkspaceModeQueryBudgetTest`, `ConsoleCachedHomeQueryBudgetTest`) đếm trang chủ, danh sách (5.000 dòng, có lọc, so với danh sách 12 dòng để bắt N+1) và trang
  một listing (cha có con); in ra từng câu khi vượt.
- **Số đo thật nằm ở `docs/deploy-readiness.md`** (mục "Console: hiệu năng"), cùng lệnh để chạy lại.

**Ngoại lệ đã biết: trang chủ gửi 25 câu SQL ở mặc định (28 ở chế độ workspace có rà nền)**, vượt 15. Lý do: báo cáo sức khỏe 8 tuần (`HealthReportService.summary`) là 14 câu thống kê gộp, và trang chủ cần
chúng. Hai việc đã làm, một việc để lại:
(a) `ConsoleAccountRoles.account` nhớ kết quả trong phạm vi **một request** (role vẫn đọc ở mỗi request, ADR-031): trang một listing ở chế độ workspace từ 16 xuống 14 (listing cha) và 15 (listing con) câu, sát ngưỡng 15; (b) cờ `listing-guard.console.home-cache-ttl`
(mặc định `0s` = như cũ từng byte): nếu đặt (gợi ý `30s`) thì dữ liệu trang chủ của một client dùng chung giữa các lần mở trong thời gian đó và trang chủ gửi ≤ 15 câu (test đã giữ); số liệu cũ tới ngần ấy giây;
(c) **không** viết lại các câu của báo cáo (gộp các câu theo tuần) vì chúng cũng phục vụ `/api/v1/reports/summary`; test giữ trang chủ ở đúng số câu hôm nay (25/28) để không tăng thêm.

### 8. Cờ và cách ly

- Mặc định giữ hành vi cũ từng byte: HTML của trang chủ và trang kiểm classic (goldens của ADR-064), `/brand/app.css` có cùng đường dẫn và `?v=`, JSON và CSV không bị nén, `home-cache-ttl=0s`, style guide tắt.
  Thay đổi nhìn thấy được: danh sách kho và trang tài khoản bán dùng component (cùng chức năng, cùng id; thanh thao tác hàng loạt có viền và đếm số dòng đã chọn), tìm nhanh hơn, asset có `?v=`.
- Không dependency mới. Không text listing đi ra ngoài hay vào log: bộ đếm câu SQL lưu **chữ của câu** (có `?`), không giá trị.
- `ChartModel`, `StyleGuideSamples` không đọc dữ liệu của client; `QueryCounter` và seed chỉ nằm ở test và `scripts/`.

## Số đo

Máy đo: một container cloud, PostgreSQL 16 và server Spring Boot cùng máy, dữ liệu tổng hợp 100.000 listing / 30 tài khoản bán, `curl` 20 lần mỗi trang sau 3 lần làm nóng. **Chỉ localhost.** Bảng đầy đủ,
cách chạy lại và các chỗ chưa đo nằm ở [docs/deploy-readiness.md](../deploy-readiness.md#console-hiệu-năng-adr-065). Tóm tắt (p95, ms; trước = `main`, sau = nhánh này, gzip bật):

| Trang | Trước | Sau | Ngân sách |
| --- | --- | --- | --- |
| Trang chủ | 65 | 62–88 | < 800 |
| Danh sách, trang 1 | 91 | 125–155 | < 500 |
| Danh sách, tìm một cụm | **227** | **63–95** | < 500 |
| Danh sách, trang cuối | 349 | 336–413 | < 500 |
| Một listing | 26 | 31–43 | < 400 |

Danh sách chậm hơn khoảng 30 ms ở byte đầu vì nén gzip (Tomcat nén trước khi gửi); wire từ 84 KB xuống 8 KB. HTML lớn nhất đo được là trang tài khoản bán, 129 KB với 30 tài khoản (gần ngưỡng 150 KB);
JavaScript lớn nhất là trang danh sách, 19 KB truyền đi.

## Hậu quả

- Một trang mới viết bằng component chỉ còn là ghép các ô; bộ lọc, bảng, chọn dòng, phân trang, hộp thoại giống nhau ở mọi trang và đã có test. Thêm component mới là thêm fragment, CSS vào `library.css`, mẫu
  vào style guide và một trường hợp vào `ConsoleComponentTemplateTest`.
- `/brand/app.css` được dựng khi khởi động từ file: sửa CSS cần build lại jar (như trước, vì file nằm trong jar).
- Thêm hoặc sửa bất kỳ file nào trong `static/console/` hay `static/brand/` đổi `?v=` của mọi asset (một băm chung): người dùng tải lại một lần sau mỗi bản triển khai.
- Danh sách kho cần htmx (đã có, 17 KB nén) và hai module (`selection.js`, `shortcuts.js`, khoảng 2 KB nén): trang vẫn dùng được khi script lỗi.

## Chưa làm / chưa xác minh / câu hỏi mở

- **Chưa xác minh với seller thật.** Danh sách kho mới chỉ được thử bằng dữ liệu tổng hợp và Playwright; chưa thử với người dùng.
- **Trang chủ vượt ngân sách SQL ở mặc định** (xem §7): cần quyết định bật `home-cache-ttl` ở môi trường pilot, hoặc một ADR/PR riêng gộp các câu của báo cáo.
- **Chọn "tất cả theo bộ lọc" chưa nối vào endpoint nào**; sắp xếp chưa nối vào danh sách kho (§1).
- **Chưa gom** `keys.js`, `bulk.js`, `phrase-screening.js`, `rewrite.js` vào `clipboard.js` (§3).
- **Chưa so bản in** của báo cáo quản lý và trạng thái hover/focus sau khi tách CSS; ảnh chụp và so style tính toán chỉ ở trạng thái nghỉ, sáng và tối.
- Các trang khác (lịch sử, watchlist, thống kê, kiểm hàng loạt…) chưa chuyển sang component: chuyển dần, mỗi trang một PR, kèm `compare-console-styles.py`.
- `layout.html` còn đường `?v=` riêng của `htmx` ở trang classic đóng băng; sẽ hết khi goldens được lấy lại có chủ đích.
- Số đo chỉ trên một máy (PostgreSQL và server cùng máy, bộ nhớ đệm nóng). **Chưa đo trên Oracle A1 qua Cloudflare Tunnel**; xem lệnh ở `docs/deploy-readiness.md`.
- Chưa có chỉ mục cho `ILIKE` ở các bảng khác (watchlist, lịch sử kiểm): không nằm trong danh sách yêu cầu và chưa đo.
