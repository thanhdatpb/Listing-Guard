# Frontend theo vai trò

[ADR-083](adr/ADR-083-react-frontend-for-role-based-app.md) áp dụng cho bản 3 ở `/app`.
[ADR-094](adr/ADR-094-react-only-ui.md): `/app` là giao diện duy nhất. Console Thymeleaf đã bị xóa; `/console` và `/console/**` trả 301 về `/app`
(bảng ở `LegacyRedirects`). Còn lại phía server: đăng nhập magic link và các trang lỗi.

| Vị trí | Nội dung |
| --- | --- |
| `web/src/App.tsx` | Khung chung, menu, project, trạng thái và vùng thông báo |
| `web/src/screens/` | Component theo màn, tải lười theo route |
| `web/src/preview/`, `web/preview.html` | Trang sản phẩm Amazon và Etsy của "Xem trước", chạy trong khung riêng (ADR-121) |
| `web/src/api/` | Client JSON cùng origin và kiểu sinh từ Spring |
| `web/src/styles/` | CSS, token sáng/tối (theo `prefers-color-scheme` của máy, không có nút chọn) và Tailwind theme |
| `web/e2e/` | Playwright với fixture tổng hợp |

## Chạy trên máy phát triển

Chạy API Spring ở cổng 8080 với hồ sơ `dev`, PostgreSQL 16 + pgvector, Console workspace,
projects và app nav đã bật (`LISTING_GUARD_APP_NAV_ENABLED=true`). Không còn cờ riêng cho từng màn; `LISTING_GUARD_APP_WEB_ENABLED` mặc định `true` và chỉ để tắt khẩn cấp. Trên máy dev HTTP, dùng `LISTING_GUARD_CONSOLE_COOKIE_SECURE=false`.
Giữ cùng tên host (ví dụ `localhost`) khi mở Vite và link đăng nhập trong log dev.

```sh
cd web
npm ci
npm run dev
```

Mở địa chỉ Vite ở đường `/app/`, đăng nhập tại `/login` trên cùng địa chỉ đó. Vite chuyển
`/app-api`, `/login`, `/logout`, `/console` và `/brand` về Spring. Cookie phiên dùng chung.
Spring giữ CSRF trong session và trả bản token đã che qua `/app-api/nav` hoặc `/app-api/me`.
Client gửi bản token đó bằng `X-XSRF-TOKEN` cho POST, PUT, PATCH và DELETE. Dùng repository theo phiên
để dùng chung vòng đời đăng nhập/đăng xuất, không cần thêm cookie đọc được bằng JavaScript.

`./mvnw -B verify` mặc định dùng Node 24 LTS do frontend-maven-plugin cài. Code Cloud có thể
dùng `./mvnw -B -Pweb-system-node verify` với Node từ 22.12 (đáp ứng Vite 7). Cả hai chạy
`npm ci`, kiểm kiểu, lint, Vitest, Vite build, đo ngân sách, kiểm token và kiểm kiểu API sinh tự động.
Java có thể dùng `-Dskip.web=true` khi chỉ sửa backend. CI chạy đầy đủ. Build mặc định đặt Node
ở `web/target/node`, npm cache ở `web/target/npm-cache`; có thể đặt hai thư mục ngoài repo, ví dụ trên Windows:

```powershell
.\mvnw.cmd -B "-Dweb.node.directory=D:/lg-build/node" "-Dweb.npm.cache=D:/lg-build/npm-cache" verify
```

Trong Cloud, giữ bước setup `cd web && npm ci` sau khi có lockfile để tải phụ thuộc trước phiên thao tác.
Docker build đóng gói tài nguyên frontend trong JAR của module `web`. Ảnh chạy dùng JRE.

## Thêm một màn

1. Tạo service và view model record trong Java. Kiểm quyền và tính toàn bộ trạng thái trước khi trả dữ liệu.
2. Trả view model tại `/app-api` và kiểm hợp đồng JSON. Nhóm springdoc nội bộ chỉ bật khi xuất hợp đồng.
3. Chạy `./mvnw -B -pl api -am -Dskip.web=true -Dapp.openapi.update=true -Dtest=AppWebIntegrationTest#internalContractMatchesCommittedSchema -Dsurefire.failIfNoSpecifiedTests=false test`,
   rồi `cd web && npm run gen:api`. Commit cả JSON và TypeScript.
4. Đặt màn dưới `web/src/screens/<màn>/index.tsx`. Đăng ký route tải lười trong React và kiểm quyền ở Spring theo ADR-094.
   Dùng Query để lấy view model trong một lần và dùng khóa chữ từ `/app-api/messages?ns=app`.
5. Kiểm Java, Vitest, bàn phím, axe và kích thước. Mọi nghiệp vụ ở Java. TypeScript hiển thị dữ liệu
   và gửi thao tác. Ngân sách gzip là 120 KB JS và 25 KB CSS cho khung + Listing, 60 KB thêm
   cho mỗi route khác, 200 KB tổng cho sửa listing. JSON < 150 KB và ≤ 15 câu SQL mỗi request.

## Mẫu dùng chung

Màn mới dùng các phần của `web/src/ui/`, không viết lại.

| Việc | Dùng |
| --- | --- |
| Bảng có phân trang, chọn nhiều và thanh thao tác | `IndexTable`. Ở 390 px mỗi hàng thành một thẻ; cột phụ ghi tên bằng `data-label` |
| Thông báo sau một việc | `Toast` |
| Hỏi trước việc không hoàn tác được | `ConfirmDialog` (nêu số lượng trong tiêu đề) |
| Đang tải, trống, lỗi | `Skeleton`, `EmptyState`, `ErrorState` |
| Thanh thao tác chính | Đặt `data-actionbar` và `tabIndex={-1}`; nút bỏ qua của khung nhảy tới đó, không có thì tới nút `data-primary` |
| Nút chính | Một `data-primary` trên mỗi màn |

Tìm nhanh của khung (Ctrl/Cmd+K) đề xuất các trang trong menu của người dùng và listing từ `GET /app-api/search`.

## Màn Listing

[ADR-085](adr/ADR-085-listing-index-screen.md): `/app/listings`, `GET /app-api/listings` (cùng `/export`, `/send`, `/assign`). Khung + Listing đo 106,5 KB JS và
5,5 KB CSS gzip. Để giữ trong 120 KB, `ActionButton`, `Tabs` và ô chọn của `IndexTable` là phần tử gốc (`<button>`, `role="tab"`, `<input type="checkbox">`);
React Aria chỉ vào Dialog, Menu, DropZone và VariantGrid. Màn mới không nhập `react-aria-components` trên đường mở đầu của khung hoặc của Listing.

### Trang một listing hoặc một bộ

Bước 7a của kế hoạch "chỉ còn /app": `/app/listings/{id}` (`ListingScreen`, `GET /app-api/listings/{id}` và `/findings/{rowId}`) là trang **đọc** của
Sửa listing. Mọi liên kết từ danh sách, Duyệt, Trademark và Xuất file đã trỏ vào đây. Id của một biến thể đổi địa chỉ sang bộ của nó, kèm `?row=<id>`.
Một bộ (`SET`) là lưới hàng × cột; một listing đứng một mình (Etsy, không biến thể) là danh sách trường (`SINGLE`) với mọi trường của mẫu. Cả hai lấy
từ cùng `FamilyPageViews` của Console, nên quy tắc cột, cổng "đã mở" và mã kiểm giữ nguyên. Chữ rủi ro theo ADR-094: "Cần sửa ngay", "Nên xem", "Ổn" chỉ khi
mọi hàng đã kiểm đủ; chưa kiểm hoặc kiểm một phần không bao giờ là "Ổn". Phát hiện của một hàng đọc khi mở hàng đó; nếu chữ đã đổi sau lần kiểm, trả `stale`
chứ không trả danh sách rỗng. Bước 7b thêm **sửa và lưu** (`POST /app-api/listings/{id}/save`, `/check`, `/marketplace`; `ListingEditScreen`): ô sửa trực tiếp trong lưới hoặc danh sách trường,
bộ đếm theo code point (tiêu đề, bullet, mô tả) hoặc byte UTF-8 (search terms) với giới hạn từ ruleset, Ctrl/Cmd+S lưu, rời ô thì kiểm bản nháp (không ghi gì,
tối đa `check-per-minute` lần mỗi phút; quá thì trả `LIMITED` kèm số giây chờ), ô dài mở rộng ở khung bên. Lưu gửi `version` của hàng mà trang dựng; nếu
người khác lưu trước thì trả `CONFLICT` với từng ô (lúc mở, của bạn, của họ), không ghi gì, và người dùng chọn lấy bản mới hoặc giữ phần mình sửa trên bản mới.
Một bộ lưu trong một giao dịch (`FamilyService.save`), một listing đứng một mình qua `ListingEditor.save`; thông tin trên sàn (mã sản phẩm, cửa hàng, trạng thái)
lưu riêng cho listing đứng một mình. Bước 7c thêm **công cụ của trang** (`POST /app-api/listings/{id}/status`, `/owner`, `/columns`, `/operation`; `ListingToolsScreen`):
"Sẵn sàng xuất" và "Về bản nháp" gọi đúng `FamilyService.markReady/markDraft` (cả bộ trong một giao dịch) hoặc `ListingStatusService` (listing đứng một mình), nên cổng kiểm,
review của dự án và lý do mở chặn của quản trị giữ nguyên; cổng giữ lại thì trả `BLOCKED` và không ghi gì (lý do và hàng bị giữ đã nằm trong `gate` của trang).
Người phụ trách là một người cho cả bộ (`FamilyService.changeOwner`) hoặc một listing (`version` của trang). Cột của lưới là lựa chọn riêng của từng người cho mẫu đó
(`choices`; cột chuẩn luôn hiện). Thao tác trên cột (cùng một giá trị, chép một ô cho cả bộ, điền theo mẫu chữ) chỉ **xem trước** ở server (`FamilyOps`, trên chữ người dùng đang
gõ); bấm "Đưa vào lưới" đặt các giá trị vào lưới như chữ đã gõ, chưa lưu, và lưu hoặc kiểm như mọi chữ khác. Bước 7d thêm **các biến thể của một bộ** (`ListingVariationsScreen`): `GET` và `POST /app-api/listings/{id}/customize` (xem các dòng Tùy biến, sao chép một dòng cho cả bộ
hoặc cho các biến thể đã chọn; không có `apply` thì chỉ trả `CONFIRM` kèm số dòng sẽ ghi và số dòng bị thay), `GET /children?sample=`, `POST /children/plan` và `POST /children`
(ba bước thêm biến thể: biến thể mẫu, cột và giá trị, xem trước từng biến thể với SKU theo mẫu của dự án, tiêu đề theo mẫu và kết quả kiểm chữ; bước ghi dựng lại kế hoạch dưới
khóa của tài khoản và chỉ ghi đúng số biến thể người dùng đã thấy) và `POST /stop` (ngừng hoặc bỏ ngừng các biến thể đã chọn, không xóa gì). Trang của bộ có thêm `can.customize`,
`can.add`, `can.stop`, `head.pending` (số dòng chưa xuất), `rows[].added` và `rows[].stopped`; Tùy biến và Thêm biến thể là hai route lazy riêng
(`/app/listings/{id}/customize`, `/app/listings/{id}/add-children`, mỗi route khoảng 2 KB gzip), nên shell và Listing không nặng thêm đáng kể. Quyền, khóa, review và
việc đưa cả bộ về bản nháp khi thêm biến thể là của `FamilyVariations` và `FamilyCustomize`, giữ nguyên như Console. Bước 7e thêm **lịch sử và ảnh**.
`ListingHistoryScreen`: `GET /app-api/listings/{id}/history?from&to&save` trả các bản của listing đứng riêng (loại thay đổi, trạng thái, người, lúc, bản hiện tại; hai bản được
so sánh từng cột theo mẫu, một bản không còn giữ thì `unknown` chứ không lỗi) hoặc các lần lưu của một bộ (mở một lần lưu để đọc nó đã ghi gì vào từng con), và
`POST /restore` đặt một bản về thành bản mới, không ghi đè; trang đã đổi sau khi mở thì trả `CONFLICT` và không ghi gì, người chỉ xem được thì 403, bộ không có restore (404).
`ListingImagesScreen`: `GET /images`, `GET /images/{asset}/file` (do ứng dụng phát, `no-store`, `nosniff`, kiểu lấy từ nội dung), `POST /images` (multipart, tên tệp không bao giờ được đọc
hay giữ) và `POST /images/{asset}/delete`; chỉ có khi `listing-guard.workspace.assets.enabled` bật, trang báo bằng `can.images`. Hai route lazy riêng
(`/app/listings/{id}/history`, `/app/listings/{id}/images`), nên shell và Listing không nặng thêm. Bước 7f thêm **tạo listing và nhân bản** (`ListingCreateScreen`): `GET /app-api/listings/new?account=` (chọn tài khoản, rồi các cột của mẫu mới nhất của tài khoản đó; `problem` khi tài khoản tắt hoặc chưa có mẫu), `POST /new` (tạo bản nháp, người tạo là người phụ trách; SKU trùng hoặc trống là `REJECTED` kèm lời, không ghi gì), `POST /clone/preview` (xem trước không ghi: SKU mới của từng listing, vấn đề, cột không có cột tương ứng, thông báo) và `POST /clone` (ghi đúng yêu cầu vừa xem). Luật SKU (mẫu của dự án, quy tắc trên SKU cũ, gõ tay), ghép cột, quyền và khóa tài khoản là của `ListingEditor`, `FamilyNew` và `ListingCloner`, giữ nguyên như Console. Hai route lazy `/app/listings/new` và `/app/listings/clone?ids=…&family=1`; nút "Tạo listing" của danh sách trỏ vào route này, nút "Nhân bản" nằm trên trang listing (bộ thì kèm biến thể). Bước 7g thêm **thanh hàng loạt của danh sách và xóa**: thanh chọn có nút "Nhân bản" (`bulk.copy`, cùng quyền với "Tạo listing") mở `/app/listings/clone?family=1&ids=…`, và trang của một listing đứng riêng có `POST /app-api/listings/{id}/delete` (`can.delete`: chỉ người được giao listing cho người khác; phiên bản cũ là `CONFLICT` và listing còn nguyên; bộ không xóa ở đây, 404). Không chuyển nút "Sẵn sàng xuất" hàng loạt: Console cũng không hiện nó ở danh sách theo bộ, và trạng thái của một bộ hay một listing đã đổi trên trang của nó (7c); danh sách đã có "Gửi duyệt" và "Giao việc". Bước 7h thêm **sửa hàng loạt** (ADR-073 §6, `BulkFixScreen` + `AppApiBulkFixController`, `/app-api/bulk-fix`): bước 1 `GET /bulk-fix?project&kind&key&scope&account` (nhóm, ví dụ dấu hiệu của Trademark) hoặc `POST /bulk-fix/selection` (các bộ chọn ở danh sách, thanh chọn có nút "Sửa hàng loạt" khi `bulk.fix`); bước 2 `POST /bulk-fix/preview` (`STARTED`/`BUSY`/`REJECTED`), `GET /bulk-fix/preview/{token}?page` (`RUNNING` có tiến độ, `FAILED`, `GONE`, `DONE` với từng ô trước/sau, kiểm tra bản mới, tác động và nút áp dụng), `/cancel`, `/select` (bỏ hoặc đưa lại từng dòng, từng bộ); bước 3 `POST /preview/{token}/apply`, `GET /runs`, `GET /runs/{id}` (xuất file của những bộ được đi, theo từng tài khoản) và `POST /runs/{id}/undo`. Luật và dựng view còn ở `ConsoleBulkFixController` (các hàm công khai) cho đến bước 8, lúc đó chuyển khỏi gói console. Ba route lazy dưới `/app/listings/bulk-fix`. Bước 7h-2 thêm **xem tác động**: `GET /bulk-fix/impact` (nhóm đụng đến gì, nối từ Trademark và sang sửa hàng loạt), nút thứ hai "Xem tác động" của form mức rule và form thêm dấu hiệu trong Cài đặt (`rules/impact`, `watchlist/impact`, qua `SettingsImpact`, chỉ khi hàng đợi bật), và liên kết từ phiên bản trong lịch sử sang lần chạy đã ghi nó (`versions[].run`). Bằng chứng của từng phát hiện đã có ở trang listing và trang duyệt, không thêm trang riêng. Bước 7i-1 dựng **tab Listing của Kiểm nhanh** (`web/src/screens/check/listing.tsx`) trên `/app-api/check/listings` có sẵn: dán hoặc chọn bảng, bảng mẫu, kiểm, danh sách dòng với từng phát hiện (giải thích, báo sai), xem trước rồi áp dụng một sửa, sửa mọi chỗ chắc chắn và tải các dòng ổn hoặc bị giữ; chữ "Ổn" chỉ cho dòng đã kiểm đủ. Bước 7i-2 thêm **tab Lịch sử** của Kiểm nhanh (`CheckHistoryScreen`, `GET /app-api/check/history?period&status&marketplace&checker&sku&page` và `/{pack}/{id}`): cùng bộ lọc, 25 dòng một trang và kết quả đã lưu của Console (không có nội dung listing), cho admin, chủ, seller và lead; route `/app/check/history`, kết quả mở bằng `?open=pack/id`. Bước 7i-3 thêm **tab Rà định kỳ** (`ReauditScreen`, `GET /app-api/check/reaudit` cho form, nhãn đã dùng, các lần rà gần đây và nhắc catalog đổi; `POST /app-api/check/reaudit/run` nhận multipart): cùng đường đọc file (bộ đọc đầu vào nhận ra tiêu đề), cùng `ReauditService`, rủi ro mới tách khỏi đã biết, thay đổi so với lần trước và dòng chưa được đánh giá; file không lưu; một file không dùng được trả `problem` và không kiểm, không tính quota, không lưu. Route `/app/check/reaudit`. Bước 7i-4 thêm **giải thích kết quả** (mục thu gọn ở tab Listing, kèm lời từ chối trách nhiệm của bộ luật nhãn hiệu qua `context.disclaimer`/`disclaimerNote`; viết lại đã nằm trong tab này như một loại sửa) và **chọn cột cụm từ** của tab Từ khóa (`POST /app-api/check/keywords/columns` cho các cột và cột đoán sẵn; `phraseColumn`/`volumeColumn` đi kèm lần chạy, cột ngoài bảng là `mapping`). Bước 7i-5 thêm **ghép cột** cho tab Listing: bảng mà tiêu đề không gọi tên trường nào vẫn bị từ chối `columns`, và tab mở bước ghép (`POST /app-api/check/listings/mapping`: các cột kèm vài ô mẫu, đích của từng cột theo cách đoán hoặc theo lần ghép đã nhớ của tài khoản, dấu cắt của các trường danh sách, và lý do khi cách ghép không chạy được); `scan` và `fix-all-certain` nhận thêm `mapping` (`col.<i>`, `sep.<đích>`). Luật ghép nằm ở `QuickCheckMapping`, cửa duy nhất của app vào `ColumnMapping`, `BulkTargets` và `BulkTable` của Console. Chưa có: nhớ cách ghép sau khi kiểm, chọn phạm vi "chỉ nội dung". Trang listing dùng phím j/k để mở listing liền trước hoặc sau trong danh sách vừa xem.

### Xem trước listing

[ADR-121](adr/ADR-121-listing-preview.md): tab "Xem trước" (`/app/listings/{id}/preview`, `GET /app-api/listings/{id}/preview?row=`, `ListingPreviewScreen`) vẽ listing đã lưu như
trang sản phẩm của Amazon hoặc Etsy và đánh dấu chỗ cần sửa. Chỉ đọc. Mặc định tắt. Bật bằng `LISTING_GUARD_WORKSPACE_LISTING_PREVIEW_ENABLED=true`; cần
`LISTING_GUARD_WORKSPACE_LISTING_PAGE_ENABLED` và `LISTING_GUARD_WORKSPACE_FAMILIES_ENABLED`. Khi tắt: không có tab, API và khung trả 404.

- **Mã gốc.** `web/src/preview/` là mã của Product Preview Studio tại `b1cec74`, chuyển sang TypeScript. Dòng đầu mỗi file ghi đường dẫn gốc. Commit đầu chỉ chuyển mã nên so được
  từng file với Studio; mọi khác biệt nhìn thấy được nằm trong bảng của ADR-121. Từ nay mã này sống ở đây: sửa trực tiếp, không chuyển lại từ Studio.
- **Bộ biến thể.** Không có `?row=` thì bộ mở ở con đầu tiên; `?row=` thắng, kể cả listing cha. Con chưa có mockup riêng được vẽ bằng mockup của cha, kèm một dòng nói rõ và vấn đề của
  những ảnh đó lấy từ lần kiểm của cha. Tab "Ảnh" có cùng ô chọn (`RowChooser` trong `head.tsx`), và dòng đang chọn đi theo giữa Nội dung, Ảnh và Xem trước.
- **Khung riêng.** `web/preview.html` là entry thứ hai của Vite, có CSS riêng (`web/src/preview/preview.css`). Tailwind của app không đọc `web/src/preview/`, nên hai bên không dùng chung class.
  Spring phát khung tại `/app/preview-frame`, chỉ cho người đã đăng nhập; Vite cũng phát ở địa chỉ đó. Chỉ địa chỉ này có `frame-ancestors 'self'` và `X-Frame-Options: SAMEORIGIN`.
- **Dữ liệu.** Tab (`web/src/screens/listing/preview.tsx`) đọc view model rồi gửi vào khung bằng `postMessage` (`web/src/preview/protocol.ts`). Hai bên kiểm `origin` và `source`.
  Khung không gọi API, chỉ tải ảnh của listing và font.
- **Không có giá trị mẫu.** Thiếu thì ghi "Chưa có" (`Missing`) hoặc bỏ dòng đó. `pages.test.tsx` đỏ khi một câu mẫu của Studio quay lại.
- **Chữ.** Chữ của Listing Guard trong khung đi cùng view model (`labels`). Chữ tiếng Anh của trang sàn là cảnh nền, nằm trong component.
- **Kiểm.** `size.mjs` có dòng cho khung: tối đa 60.000 B gzip ngoài các file của khung app. `npm run build` rồi `npm run e2e:v3 -- preview` mở cả hai sàn ở 1280 và 390 px dưới đúng CSP
  của `AppWebPolicy`; đặt `LG_PREVIEW_SHOTS=<thư mục>` để ghi thêm ảnh.

### Copilot của một listing

[ADR-149](adr/ADR-149-read-only-listing-copilot.md): khối "Copilot" dưới kết quả kiểm của một dòng ở trang listing (`web/src/screens/listing/copilot.tsx`,
`GET`/`POST /app-api/listings/{id}/copilot/{rowId}`, `CopilotScreen`). Câu hỏi có sẵn; trả lời kèm tham chiếu, chỗ còn thiếu và việc có thể làm; chỉ đọc. Mặc
định tắt. Bật bằng `LISTING_GUARD_WORKSPACE_COPILOT_ENABLED=true`; cần app frame, trang listing và families. Khi tắt: không có khối, hai route trả 404. Mã của
khối chỉ tải khi bật, và không hỏi máy chủ trước khi người dùng mở.

Một câu trả lời (AI-CP02) đi theo thứ tự: nhãn của lần rà, đã phát hiện gì (mỗi finding một thẻ: mức, chỗ, chữ trong listing, kiểu khớp, nguồn `F`), việc có
thể làm, rồi danh sách bằng chứng. Danh sách gập lại khi đã có thẻ finding; bấm một nguồn thì mở ra và đưa focus tới dòng đó. Phần model chọn có tiêu đề riêng,
gợi ý viết lại ghi là do AI viết và hiện trước/sau, lý do đổi và phát hiện còn lại. `severity` (`severe`, `caution`) dùng cùng màu chip như bảng finding.

### Việc còn lại, theo nguyên nhân

[ADR-125](adr/ADR-125-what-is-left-by-cause.md): `CausesPanel` (`web/src/screens/listing/causes.tsx`, `GET /app-api/listings/{id}/causes`, `ListingCausesScreen`) đứng cạnh nội dung ở tab
Nội dung và tab Ảnh. Mỗi thẻ là một nguyên nhân trên mọi dòng và mọi ảnh của bộ. Java gom nhóm (`ListingCauses`), xếp thứ tự, viết câu và chọn việc nên làm; React chỉ vẽ.

- `actions[0]` là việc chính. Mã `REPLACE` và `FILL` gọi `POST /operation` với `op: replace|fill` và `cause`, xem trước rồi đưa vào lưới như chữ đã gõ; `KEEP` gửi `POST /causes/keep`;
  `ASK` gọi bước `return` của thiết kế ([ADR-124](adr/ADR-124-handing-a-design-to-a-seller.md)); `GOTO`, `PICTURE`, `DESIGN` chỉ dẫn đường. Không mã nào tự lưu chữ.
- `Beside` là những gì trang Nội dung cho panel mượn: tới ô, lọc dòng, chữ đang gõ, đưa thay đổi vào lưới. Tab Ảnh không truyền `beside`, nên việc trong chữ dẫn về tab Nội dung.
- `cause.rows` và `place.row` là số thứ tự trong `data.rows` (id của các dòng), để câu trả lời nhỏ khi bộ có nhiều dòng.
- Trong test của trang listing phải trả lời cả `/causes` (404 là đủ khi ca đó không nói về panel).

### Danh sách theo nguyên nhân

`?view=cause` của `/app/listings` vẽ `causes` của cùng câu trả lời bằng `web/src/screens/listings/causes.tsx`, một chunk chỉ tải khi có người chọn. Bộ lọc, tab và địa chỉ là của danh sách;
nhóm và tổng phụ không áp dụng. Mỗi dòng dẫn tới Sửa hàng loạt của nguyên nhân đó. Ở danh sách thường, nút của dòng có mã `SEND` hỏi rồi gửi duyệt ngay; mọi mã khác mở `action.href`.

### Chữ chưa lưu trên tab Nội dung

`web/src/drafts.ts` giữ chữ đã gõ mà chưa lưu, trong bộ nhớ của trang, phía trên các route: đổi tab của cùng listing thì còn, tải lại trang thì mất, và không bao giờ ghi vào
`localStorage` hay `sessionStorage`. `useLeaving` (`web/src/leave.tsx`, dùng trong `App.tsx`) giữ màn đang mở cho tới khi người dùng trả lời câu hỏi rời listing, vì `BrowserRouter` không có
`useBlocker`. Màn nào cho gõ vào listing thì ghi qua `typeText` và gửi bằng `editBody`; đừng giữ một bản riêng trong state. Trong test, gọi `discard()` sau mỗi ca.

## Màn Kiểm thiết kế, và ảnh có đánh số

[ADR-111](adr/ADR-111-design-check-before-listing.md), [ADR-123](adr/ADR-123-pictures-with-numbered-marks.md), [ADR-124](adr/ADR-124-handing-a-design-to-a-seller.md): `/app/design-check`
(danh sách) và `/app/design-check/{id}` (kết quả), mỗi màn một route lazy. Java xếp thứ tự, đếm và viết câu (`DesignTasks`, `DesignHandoffScreen`); React chỉ vẽ.

- `web/src/ui/MarkedPicture.tsx` vẽ ảnh với các khung đánh số (`PictureMark`: số, mức, nhãn, bốn cạnh tính bằng pixel của ảnh). Khung đặt theo phần trăm nên đúng ở mọi cỡ. Bấm số thì tới
  phần tử mà `target(number)` trỏ vào; phần tử đó cần `id` và `tabIndex={-1}`. Tab "Ảnh" của listing dùng cùng phần này.
- Ảnh trong danh sách lấy từ `GET /app-api/design-checks/{id}/small` (cạnh dài tối đa 320 px, `no-store`), tải khi cuộn tới. Lỗi thì ô ảnh để trống.
- Bộ lọc nằm trong địa chỉ (`?level=FIX|ANSWER|CHECKING|OK|GIVEN`, với seller là `RECEIVED|USED`); `WATCH` và `UNFINISHED` cũ vẫn mở đúng chỗ (`list.ts`).
- `handoff.tsx` vẽ phần "Giao cho seller" của trang kết quả từ `handoff` trong câu trả lời: các bản, việc còn lại (`left`), lý do giữ lại, xác nhận chữ, giao, lấy lại, gửi trả, nhật ký.
  Nút nào hiện là do Java quyết (`canGive`, `canTakeBack`, `canReturn`…). Mỗi nút gửi một `POST` tới `/versions`, `/reasons`, `/confirm`, `/give`, `/take-back`, `/return` rồi đọc lại trang.
- `given.tsx` là hàng "Thiết kế mới được giao" trên màn Listing: chunk lazy riêng, chỉ tải cho người có thể được giao (`nav.screens.DESIGNS_GIVEN`), và không vẽ gì khi chưa có thiết kế nào.
  `attach.tsx` (tìm listing theo SKU rồi gắn) dùng chung cho hàng này và trang kết quả. "Tạo listing" mở `/app/listings/new?design={id}`.

## Màn Trademark và Kiểm nhanh

[ADR-086](adr/ADR-086-trademark-by-mark-and-quick-check.md): `/app/trademark` (`GET /app-api/trademark`, cùng `/export`, `/report`, `/email`) và `/app/check`
(tab Từ khóa ở `/app/check/keywords`: `GET` và `POST /app-api/check/keywords`, `/{id}/sheet`, `/{id}/report`). Tính năng kiểm cụm từ dùng `LISTING_GUARD_PHRASE_SCREENING_ENABLED`. Mỗi màn là một route lazy (khoảng 6 KB gzip).
`ApiError` mang `code` của lỗi RFC 7807 để màn nói đúng chuyện gì xảy ra và làm gì tiếp.

Tab **Listing** của `/app/check` dùng hợp đồng server của [ADR-087](adr/ADR-087-quick-check-listing.md), không cần workspace. Chi tiết
request/response và lỗi ổn định ở [API Kiểm nhanh listing](app-api/check-listings.md):

| API | Hợp đồng |
| --- | --- |
| `GET /app-api/check/listings` | Sàn, loại hàng, trần dòng, trạng thái khả dụng của gợi ý ADR-037, phút mỗi finding và công thức ước tính. |
| `GET /app-api/check/listings/sample` | Tám dòng dữ liệu tổng hợp. |
| `POST /app-api/check/listings/scan` | `{ "marketplace": "ETSY", "productType": "mug", "data": "Title\\tTags\\n..." }`; trả mức dòng, finding, cách sửa, số dòng có kết quả cache và ước tính. |
| `POST /app-api/check/listings/preview-fix`, `/apply-fix` | `{ "id": "...", "row": 1, "fixCode": "A3-..." }`; xem trước không ghi, hoặc trả thay đổi sau khi kiểm lại. |
| `POST /app-api/check/listings/fix-all-certain` | Áp dụng các sửa A3 chắc chắn cho phần dán, không áp dụng gợi ý LLM. |
| `POST /app-api/check/listings/export?format=csv|tsv&part=clean|held` | Xuất dòng sạch/cảnh báo hoặc dòng bị giữ; giữ thứ tự cột gốc, vô hiệu hóa công thức. |
| `POST /app-api/check/listings/{id}/report` | `{ "position": 0, "reason": "..." }`; phản hồi báo nhầm ADR-034. |

Các endpoint cần phiên đăng nhập + CSRF cho POST và quyền seller/lead/admin trong client. Kết quả tồn tại trong memory tối đa 59 phút, gắn với account/client/browser session. Mức `READY`, `WARNING`, `BLOCKED`, `UNREADABLE` không phải quyết định của LLM. Hai GET view-model có ngân sách tối đa 15 câu SQL/request. Scan trần 200 dòng có JSON dưới 150 KB; các POST kiểm tra dùng chung dịch vụ kiểm hàng loạt, không có trần 15 câu: đo được 5.015 câu/dòng với cache nóng và 14.015 với 200 nội dung duy nhất. Giảm SQL bằng batch persistence là bước tiếp theo của ADR-087.

Sửa token gốc trong `docs/design/tokens.json`, cập nhật CSS thương hiệu theo hướng dẫn Design System
và chạy `cd web && npm run gen:tokens` để sinh CSS cùng khối `@theme`.

## Nhập file và Xuất file

`app/files/ImportScreen` và `ExportScreen` trả view model cho `/app-api/import` và `/app-api/export`; quy tắc vẫn nằm trong service của workspace
(ADR-059). Nhập file giữ file trong `workspace_import_stage` cho đúng người gửi, mỗi bước gửi lại toàn bộ lựa chọn; từ chối là 422 với `code` và
`detail` đã dịch. Xuất file đánh dấu listing đã xuất nên hỏi xác nhận và gửi lại số listing đã xem (`export.changed` thì xem lại).

Trong Xuất file còn có:

| Địa chỉ | Việc | API |
| --- | --- | --- |
| `/app/export` | tải file gốc của từng phiên bản template (người quản lý tài khoản) | `GET /app-api/export/templates/{id}/file` |
| `/app/export/changes` | các bộ đổi sau lần xuất cuối, mở từng bộ để xem cột nào đổi | `GET /app-api/export/changes`, `/changes/{member}` |
| `/app/export/sets?member=…` | xuất theo bộ; màn Listing và "Thay đổi chưa xuất" dẫn tới đây | `POST /app-api/export/sets/preview`, `/file`, `/paste` |
| `/app/export/posted` | đánh dấu đã đăng (Etsy) hoặc đang bán (Amazon đã xuất) | `GET`/`POST /app-api/export/posted` |

`changes` và `sets` cần biến thể bật (`@VariationsEnabled`), nếu không thì 404 và tab bị ẩn. Danh sách dòng trong bản xem trước có trần (300 dòng của
bộ, 100 dòng bị giữ) để JSON dưới 150 KB; file xuất vẫn đủ mọi dòng. "Cập nhật từ sàn" của ADR-084 là đồng bộ ngược của ADR-082 §5, chưa xây (chưa có
adapter đọc báo cáo của sàn), không phải màn "Thay đổi chưa xuất".

## Duyệt

`app/review/ReviewScreen` trả view model cho `/app-api/review`; quy tắc và mọi thao tác ghi vẫn là `ReviewService` (ADR-072).

| Địa chỉ | Việc | API |
| --- | --- | --- |
| `/app/review` | hàng đợi, lọc, duyệt nhiều bộ sạch | `GET /app-api/review`, `POST /app-api/review/approve` |
| `/app/review/{id}` | khác biệt của một bộ, góp ý, duyệt, yêu cầu sửa, câu góp ý mẫu | `GET`/`POST /app-api/review/{id}…` |
| `/app/notifications` | thông báo và lựa chọn email; người bán mở từ menu cá nhân (cờ `NOTIFICATIONS` trong `nav.screens`) | `/app-api/review/notices…` |

Bàn phím trên trang một bộ: `j`/`k` dòng sau và trước, `c` góp ý ô đang focus, `a` duyệt, `r` yêu cầu sửa, `/` lọc SKU, `?` danh sách phím,
`Escape` rời ô nhập. Phím không chạy khi đang gõ hoặc đang mở hộp thoại. Bộ lớn được trả thành nhiều phần (`next`, `from`) để JSON dưới 150 KB;
trang đọc hết các phần rồi mới cho duyệt, và gửi lại hash của đúng các dòng đã hiện (đổi giữa chừng là 409 `review.stale`).

## Đăng nhập

`/login`, `/login/verify` và `/console/start` vẫn do controller Java xử lý (magic link, giới hạn gửi, địa chỉ quay lại không đổi). Khi `/app` bật,
`SignInPages` trả `index.html` của `/app` kèm view model trong thẻ `meta name="lg-sign-in"` (chữ đã dịch, CSRF token); `main.tsx` thấy thẻ này thì
chỉ tải `screens/sign-in`, không gọi `/app-api`. Form gửi thẳng (không fetch). Kiểu TypeScript `SignInView` viết tay theo `SignInView.java`: sửa một
bên phải sửa bên kia. Bản build JAR đóng gói bundle dùng cho trang đăng nhập.

## Kiểm trình duyệt

Chạy `npm ci`, `npm run verify`, `npx playwright install --with-deps chromium` và `npm run e2e:v3` trong `web/`.
Job **Web V3 (mocked Chromium)** tự chạy trên CI với dữ liệu tổng hợp. Log Spring và PostgreSQL chỉ dùng khi đo cục bộ.

Dùng `scripts/ui-journeys/serve.sh` và `scripts/ui-journeys/seed.sh` với DB tổng hợp riêng. Từ `web/` chạy `npm run e2e` với
`LG_WEB_E2E_LOG` trỏ tới log dev. Đặt `LG_WEB_E2E_URL` nếu đổi cổng 8099 và `LG_CHROMIUM_PATH`
nếu dùng Chromium của hệ thống. `web/e2e/baseline.spec.ts` đo các route liệt kê trong spec cho ba vai trò (thời gian p50/p95, số câu SQL mỗi request, axe, tràn ngang ở 1440 và 390 px, sáng và tối);
`scripts/ui-journeys/react-baseline.sh <thư mục ra>` dựng DB, server và chạy nó trên Linux. Xem [mốc chất lượng Web V3](ui-baseline/2026-12-18-web-v3-quality-gate.md).

## Bật trên VPS demo

Trong `.env`, đặt `LISTING_GUARD_APP_NAV_ENABLED=true`. Giữ Console mode `workspace`, workspace và projects đang bật.
ADR-094 dùng `LISTING_GUARD_APP_WEB_ENABLED` làm công tắc chung của giao diện. Menu và dữ liệu của từng màn theo quyền và cấu hình tính năng.

Trong Cloudflare Access chỉ giữ app `/console/*`. Không đưa `/app`, `/app/*` hay `/app-api/*` vào Access: trang đăng nhập ở `/` tải script và style từ
`/app/assets/*`, nên Access ở đó làm `/` trắng. App tự đưa yêu cầu chưa đăng nhập dưới `/app/**` về `/`, và `/app-api` trả 401 khi không có phiên.
Giữ cơ chế đăng nhập VPS ở `CLOUDFLARE_ACCESS`.

Sau khi tạo lại container API, dùng `curl -fsS http://127.0.0.1:8080/health` trên VPS
(đổi cổng theo `API_PORT`). Mở `/app` qua Cloudflare bằng phiên demo, kiểm menu theo vai,
đổi project, rồi mở `/console` để thấy 301 về `/app`. Trong Network, kiểm `/app` trả 200, `/app-api/nav` trả
JSON 200 và asset có hash trả `Cache-Control: public, max-age=31536000, immutable`.

Màn Trademark và Kiểm nhanh (ADR-086/087) luôn mở; chúng cần `LISTING_GUARD_WORKSPACE_ALERTS_MODE=project` và `LISTING_GUARD_PHRASE_SCREENING_ENABLED=true` để có dữ liệu. Các địa chỉ
mới (`/app/trademark`, `/app/check`, `/app/check/keywords`, `/app-api/trademark*`, `/app-api/check/*`) nằm ngoài Access như mọi đường dẫn `/app` và `/app-api`, nên không cần thêm đường dẫn nào vào Access. Gọi thử API bằng phiên đã đăng nhập và cookie jar của trình duyệt:

```bash
BASE=http://127.0.0.1:18080
COOKIE_JAR=/tmp/lg-console-cookies.txt
CSRF=$(curl -fsS -b "$COOKIE_JAR" "$BASE/app-api/nav" | jq -r '.data.csrfToken')
curl -fsS -b "$COOKIE_JAR" -H "X-XSRF-TOKEN: $CSRF" -H 'Content-Type: application/json' \
  -d '{"marketplace":"ETSY","productType":"mug","data":"Title\tTags\nPlain linen cup\tlinen,cup"}' \
  "$BASE/app-api/check/listings/scan"
```


## Tổng quan

`/app/overview` is the board of ADR-074 for whoever leads a project (an OWNER leads every one), read by `GET /app-api/overview`. The numbers,
the sentences and who may read them are the same as the Console's page: both call `BoardReadings`. The project comes from the picker of the
header, the period from `?days=` (7, 30 or 90). "In hoặc lưu PDF" prints the same page, which replaces the Console's separate report for a
manager: printed, it adds the table of one row per project and drops the header and the controls. The charts are small SVG drawings with their
numbers in a table under each. A number that opens a filtered list of listings or the work queue still leads to the Console until step 7
builds those filters.

### Báo cáo

`/app/overview/report` is the report of the company, for whoever the pilot rule lets open the Console's "Report" and "Statistics" pages (every account
while the pilot is off, an ADMIN with it on). It is two requests so that no one request carries the whole report: `GET /app-api/overview/report?from&to&marketplace`
is the API's own health summary (`HealthReportService`, the numbers of `GET /api/v1/reports/summary`: the figures, the packs, the weeks with a chart, the
rules and marks, the verdicts, the re-audits and the versions), and `GET /app-api/overview/report/verdicts` is the statistics of the verdicts per rule and per
reviewer (`FeedbackStatsService`) with the use of the rewrite and the phrase screening of each week when those features are on. Both answer with finished
parts (`figures`, `tables`, `charts`) written by `ReportScreen` in the language of the viewer; a period or a marketplace that cannot be used is an `error`
of a normal answer. `GET /app-api/overview/report.csv` is the CSV of the verdicts. The health summary is fifteen statements by itself, so the request
costs seventeen with the sign-in: two over the budget of a screen, because the summary is the API's and stays as it is; the test pins that figure.
The owner's menu entry "Báo cáo" opens this page.

### Quản trị

[ADR-126](adr/ADR-126-administration-menu.md): the entry of an OWNER and an ADMIN. `AdminMenu` (Java) is the one list of its pages under their headings; the entry of the row, the search and the
menu beside the pages are made from it, and it shows only what `ScreenAccess` opens. A new page of administration is a `ScreenId`, a line in `AdminMenu.PLACES` and an address in `SCREENS` of `App.tsx`.

`screens/settings` draws its three pages like every page of the settings: `/app/admin` (`GET /app-api/settings/admin`: `AdminOverview` for what waits, `AdminChecks` for what is checked),
`/app/admin/people` (`GET /app-api/settings/people?show=none|locked&page=&person=` and `POST …/people/add`: `AdminPeople`) and `/app/admin/trademark-data` (`GET /app-api/settings/trademark-data`:
`SettingsCatalogOperations`).

- A new check of the app needs its state in `AdminChecks.Running`, its row in `AdminChecks.of` and the sentences `admin.check.<code>.on|off|failing` in both bundles; `AdminChecksTest` reads them all.
- The words `admin.*` are written by Java only, so they are not in `/app-api/messages?ns=app`.
- `SettingsTab.group` is the heading of a page in the menu beside the pages, `SettingsChoice.hint` the line under a select while that option is chosen. `Table` takes `cards` (a row is a card on a
  phone) and `under` (a caption that only repeats the heading above it is kept for the screen reader).
- The shell opens a page only when an entry of the menu holds its address: with a link, or in `under` of the entry (`AppWebNav.under`) for a page that is reached from inside another one.

### Cài đặt · Dự án

`/app/projects`, `/app/projects/members` and `/app/projects/brands` are the projects, the people of a project and its brands, read by `GET /app-api/settings/projects`,
`/projects/{id}`, `/members` and `/brands` and changed by `POST /app-api/settings/{page}/{action}` with `{values}` (CSRF header as everywhere). `SettingsScreen` builds
the whole page as a `SettingsPage` of blocks, tables and forms in the language of the viewer, from the same services as the Console (`ProjectService`, `ManagedScope`);
a form is a description (fields of type text, select, checkbox or hidden, a button, a question to ask first for what cannot be taken back) and the React side
(`screens/settings`) only draws it and sends the values. Who may do what stays in Java: only an OWNER or ADMIN opens the list of projects and creates one, a lead
runs the people and the brands of their own project, anything else is 403 or 404. The refusal of a rule is a normal answer with an `error`. Nice classes, SKU patterns
and the rule profile are three more pages of the same screen, built by `SettingsRules` and read by `GET /app-api/settings/nice-classes`, `/sku-patterns` and `/rules`:
`/app/projects/nice-classes` (only with noise reduction on) is one field; `/app/projects/sku-patterns` (only with the variations on) saves a pattern only when it has no
problem, and its second button asks for the preview, which is the same page with `parent`, `child` and `brand` in the address (the form of the server has an `alt`
action for that, so the fields are not typed twice); `/app/projects/rules` lists every rule with its level, a click on a rule opens its form of change (`?rule=`), and
the allowlist, the copy from another project and the history follow. A change is always for the project named in the form, never one the picker would fall back to.
The chips that put a token into a field and the impact preview of a level (a htmx call of the Console's work queue) are not ported: the table of tokens is on the page,
and the impact preview comes back with the work queue in step 7.

The seller accounts and the requirements of a template are the last two pages of this screen, built by `SettingsAccounts`: `/app/projects/accounts` (`GET
/app-api/settings/accounts`) lists every account of the viewer's projects with its figures and its templates, and shows the form that adds one and the form that
changes one only to those who manage the project (an OWNER, an ADMIN or its lead; a seller or reviewer reads). An Amazon account needs one brand of its project,
as in the Console; the free-text brand follows the brand row. `/app/projects/requirements?template=ID` (`GET /app-api/settings/requirements`, only with
`listing-guard.workspace.template-requirements.enabled`) is the coverage of what was read from the file, the marks waiting for confirmation, the table of columns
filtered by level and paged by 50 (`level`, `page`), the form of one column (`column`, for those who manage the account) and the history; its forms are
`requirements/filter|refresh|mark|clear|confirm`. The original file of a template is `GET /app-api/settings/templates/{id}/file`: bytes as stored, `no-store`,
`attachment`, only for those who manage its account (403 for a seller who reads the account, 404 for one who may not see it). A block may now carry `links`
(the upload of a template, the download, the pager), drawn under its forms. Everything of these two pages is ported.

The background audit and the trademark watchlist are the next two pages, built by `SettingsAudit` and `SettingsWatchlist`; the menu "Quản trị" and the tabs of
"Cài đặt" lead to `/app/projects/audit` and `/app/projects/watchlist`. `GET /app-api/settings/audit?project=` shows the listings by state, the progress by seller
account, the history of runs, the person's own switch for the alert e-mail and, for those who manage an account, the button that audits it again; a page that shows a
run that works carries `refresh: 3` and the screen reads it again every three seconds until none does. `GET /app-api/settings/watchlist?project=&edit=&q=&class=&status=&page=`
is the client's list (`project=client`, the default) or the list of a project: every account reads it, the client's list is changed by an ADMIN or an OWNER and a
project's by its lead, an OWNER or an ADMIN; every change carries the revision its form was built from, so a stale form is refused with a sentence and nothing is lost.
The table is paged by 100 so a list of 500 marks stays under 150 KB; `GET /app-api/settings/watchlist/export.csv` is the export. The import has two steps over the
same form model: `watchlist/preview` returns, in `Done.blocks`, a block that says what each row would do (and, when none is refused, a form `watchlist/import` that
sends the same text back with the revision); the screen shows that block beside the page. The text comes from a text area that can also be filled from a CSV or TSV
file, read as strict UTF-8 in the browser (a file that is not says so). A field of type `textarea` or `textfile` is new in the form model, `Page.refresh` and `Done.blocks`
too. Not ported: the "seen" mark of a listing's new risks (it belongs to the listing page, step 7), the lists of listings by state that the counts open (they stay the
Console's until the list of `/app` has those filters, step 7) and the impact preview of a new mark on the work queue (step 7).

The last page of "Cài đặt" is the API keys with the plan (`SettingsKeys`), at `/app/projects/keys`; "Khóa API" of the menu "Quản trị" leads to it. `GET /app-api/settings/keys`
lists the active keys of the client by id, label, creation and last use (never by secret), each with a revoke form that asks first, the form that makes another (a label of at
most 100 characters without control characters; the form is replaced by a sentence at the limit of active keys and for the demo workspace) and, where plans are on, the plan, the
use of the month, the quota, what remains and when it resets. Who may open it is `ScreenAccess` for `API_KEYS`. A key is made through `ClientProvisioning`, so it is the key the
admin job makes, with the same audit lines and limit. The secret is in the answer of `keys/create` and nowhere else: the answer carries it in a field of the new type `secret`
(read-only, with a button that copies it), is `no-store`, and the screen forgets it with the next action; reading the page again lists the key by its id. A key of another client
is a 404. The plan and use were a card of the Console's home; they are here and not on the overview because only the people who hold keys read them.


Step 7j, review panel of the sender: the page of a listing shows the review of its set to the person who sent it (`GET /app-api/review/{id}/panel`, from the Console's `ReviewConsole.panel`): who sent it and when, the comments of the reviewers with the answer and close buttons (the same `/app-api/review/{id}/comments` endpoints as the review page), "Rút lại" while the set waits (`POST /app-api/review/{id}/withdraw`) and "Gửi lại" after changes were asked for (`POST /app-api/review/{id}/resend`). Outsiders get 404; the panel shows nothing when the project asks for no review.

Step 7j, keys and links: on the review page of a set the key `n` opens the next set that waits (`nextSet`). The page of a listing shows "Tôi đã xem các rủi ro mới" under the findings of a row whose check says new risks (`findings.newRisk`; `POST /app-api/listings/{id}/findings/{rowId}/acknowledge`, only for a row the person may change: 403 otherwise, 404 outside the set; with nothing new the answer is `REJECTED`), the same `AuditStore.acknowledge` as the Console. The numbers of the board on Tổng quan open the list of listings (`BoardAddress`, tested row by row): a status is a tab, a check `BLOCKED` or `NEW_RISK` is the cause `BLOCKED` or `ERROR`, an account and a person keep their filter, and a tier of the queue is the attention tab narrowed to its cause. On the page of a listing the keys `j` and `k` open the next and the previous listing of the page of the list the person came from (kept in the session storage, so a list not seen gives no neighbour); they do nothing while somebody types, over a dialog, or over unsaved text.
