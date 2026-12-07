# ADR-091 · Giấy phép độc quyền và mô hình triển khai theo khách

**Trạng thái** Đề xuất · 07/12/2026 · không migration · không đổi `/api/v1`, ruleset hay `analysisVersion`

## Bối cảnh

Listing Guard được phát hành theo MIT từ đầu, với repo public, image công khai trên `ghcr.io` và SDK trên GitHub Packages.
Sản phẩm đã có một khách đầu tiên (HappyC) chạy bản chính thức, và tác giả muốn bán hoặc cho thuê cùng sản phẩm cho các seller
POD khác. Với MIT, bất kỳ ai cũng được sao chép, sửa, host lại và bán lại mà không cần thoả thuận. Quyết định này đổi giấy phép và
cách phân phối để sản phẩm là tài sản của tác giả và được dùng theo thoả thuận từng khách.

## Quyết định

### 1. Giấy phép độc quyền

- `LICENSE` thay MIT bằng giấy phép độc quyền: "Copyright (c) 2026 Thanh Dat Tran. All rights reserved." Không cấp quyền sao chép,
  sửa, phân phối, sublicense hay host cho bên thứ ba nếu không có văn bản cho phép của tác giả. Việc sử dụng theo thoả thuận
  riêng bằng văn bản (ví dụ cho một công ty) do thoả thuận đó quy định.
- **Phạm vi:** áp dụng cho mọi commit và bản phát hành từ commit đưa ADR này vào. **Các bản phát hành trước đó (đến v0.10.0 và các
  tag cũ) theo MIT vẫn giữ MIT cho đúng các bản đó**; giấy phép mới không thu hồi quyền đã cấp cho chúng. Ai đã nhận bản MIT cũ
  được dùng bản đó theo MIT, nhưng không có quyền với mã mới.
- POM gốc và `client/pom.xml` ghi `<licenses>` độc quyền; `web/package.json` ghi `"license": "UNLICENSED"` và `"private": true`;
  hai Dockerfile có nhãn `org.opencontainers.image.licenses=LicenseRef-Proprietary`; workflow gắn cùng nhãn khi build image.
  `mcp-server/`, `skills/` và các module khác không có khai báo giấy phép riêng và theo `LICENSE`.
- `CONTRIBUTING.md` thành quy ước đóng góp nội bộ: người đóng góp chuyển giao quyền với phần đóng góp cho chủ sở hữu, không nhận
  đóng góp công khai.
- `THIRD-PARTY-NOTICES.md` liệt kê giấy phép thư viện (Maven, npm, Python), mô hình, phông và dữ liệu, kèm các mục cần chú ý
  khi phân phối. Không phát hiện GPL-only hay AGPL-only; có giấy phép copyleft nhẹ (LGPL, MPL, EPL) được ghi rõ. Phải chạy lại
  khi đổi dependency.
- **Các ADR cũ không sửa** (là lịch sử). ADR-019 nói image công khai trên GHCR; mục "Image registry" của nó bị thay bởi ADR này: không
  còn đẩy image công khai. Các ADR nhắc "MIT" chủ yếu nói giấy phép của thư viện hay dữ liệu bên thứ ba; chúng vẫn đúng.

### 2. Mô hình triển khai: một bản cài riêng cho mỗi khách

- Mỗi khách có **một bản cài riêng** (single-tenant): một VPS (hoặc máy của khách), một PostgreSQL, một client chính, dữ liệu của
  khách nằm trên máy của khách. HappyC là khách đầu tiên ([deploy-happyc.md](../deploy-happyc.md)).
- Image **build ngay trên máy của khách** (`scripts/vps/lg-update.sh`), repo private, VPS fetch bằng deploy key chỉ đọc. Không cần
  registry; nếu package `ghcr.io` private thì script không đọc được manifest nên tự build.
- Mọi thứ riêng của khách nằm ở **cấu hình** (`.env`), **dữ liệu** (client, tên hiển thị V81, tài khoản, project, brand) và **tài liệu
  triển khai riêng**; không ở code. LIC-1 đã rà: code không hard-code tên công ty, domain hay email thật; các chỗ còn nhắc một khách
  nằm ở tài liệu, ảnh thiết kế và dữ liệu thử, ghi trong báo cáo của PR.
- Ranh giới giữa các khách giữ được nhờ mô hình hiện có: mọi truy vấn, cache, hạn ngạch và audit đã theo `client` (CLAUDE.md).
  Đó cũng là nền cho hướng sau.

### 3. Hướng multi-tenant sau này (chưa làm)

Nhiều khách trên một bản cài khả thi về mô hình dữ liệu (đã có `client`), nhưng **chưa đủ** để bán như dịch vụ dùng chung. Còn thiếu,
và mỗi việc cần ADR riêng trước khi làm:

- cô lập vận hành (một khách tải nặng không làm chậm khách khác; hạn ngạch và gói đã có nhưng tắt mặc định);
- đăng nhập nhiều tổ chức trên một hostname (Cloudflare Access hiện theo danh sách email của một bản cài);
- backup, xuất và xoá dữ liệu theo từng khách (đã có `workspace export` và `purge`; chưa có sao lưu theo client);
- hợp đồng, điều khoản dữ liệu và trách nhiệm khi host dữ liệu của khách khác.

Cho đến lúc đó, mỗi khách mới là một bản cài mới theo cùng gói tài liệu.

### 4. Ảnh hưởng tới CI, CodeQL và phát hành

Repo chuyển sang private nên phút GitHub Actions bị tính và GitHub Code Security không có. Các thay đổi, không bỏ bước kiểm nào:

- **`ci.yml`:** `push` chỉ trên `main` (nhánh có PR chỉ chạy bằng `pull_request`, hết chạy trùng); `workflow_dispatch` cho nhánh chưa
  có PR; `concurrency` huỷ lần chạy cũ của cùng nhánh hay PR, không bao giờ huỷ `main`; `paths-ignore` cho `docs/images`, `docs/adr`,
  `docs/releases`, `docs/implementation`, `docs/ui-baseline`, `*.md` ở gốc và `LICENSE`. **Không ignore toàn bộ `docs/**`** vì test
  đọc `docs/api/*` (OpenAPI, schema, error codes), `docs/input-schema.md`, `docs/samples/*`, `docs/workspace.md`, `docs/design/*` và vài tài
  liệu khác; ignore chúng sẽ để một thay đổi làm hỏng test lọt qua. Hệ quả: một PR chỉ sửa các đường dẫn bị bỏ qua không có check
  `build`; nếu ruleset của `main` yêu cầu check đó, PR sẽ chờ mãi, cần xử lý ruleset.
- **`codeql.yml`:** chỉ chạy khi repo public (`github.event.repository.private == false`) hoặc bằng tay (`workflow_dispatch`, khi đã
  có GitHub Code Security). Workflow hiện dùng `upload: never` vì repo cá nhân private không có GHAS: chạy mỗi PR tốn khoảng 30 phút
  cho một file SARIF không ai đọc. Job bị bỏ qua nên không tốn phút.
- **`release-client.yml`:** tag `vX.Y.Z` chỉ build SDK (jar, sources, Javadoc) và giữ làm artifact 30 ngày; không đẩy lên GitHub
  Packages. Đẩy vẫn làm được bằng tay (`workflow_dispatch`, `publish`), chỉ khi repo private.
- **`release-image.yml`:** tag chỉ chạy `verify`, build image `linux/amd64` và quét Trivy; không đẩy lên GHCR, không build arm64 (QEMU
  chậm). Đẩy vẫn làm được bằng tay (`push`), chỉ khi repo private; sau lần đẩy đầu cần đặt package private trong GitHub. Báo cáo Trivy
  gửi lên GitHub Security chỉ khi repo public; repo private giữ file SARIF làm artifact. Job `publish-contract` (đính hợp đồng API vào
  GitHub Release) giữ nguyên.
- Phát hành cho khách là **một tag cộng một lần `lg-update.sh tag` trên máy khách**, không phải tải image công khai.

## Hệ quả

- Bản MIT cũ vẫn còn trong lịch sử git và ở bất kỳ ai đã clone khi repo public; ADR này không và không thể thu hồi chúng.
- Mọi dependency mới cần kiểm giấy phép ([CONTRIBUTING.md](../../CONTRIBUTING.md)); thêm copyleft cần đồng ý bằng văn bản của chủ sở hữu.
- Repo [Listing-Guard-extension](https://github.com/thanhdatpb/Listing-Guard-extension) (tiện ích Chrome) là repo riêng, vẫn MIT; giữ hay đổi
  là quyết định của chủ sở hữu, không nằm trong thay đổi này.
- Ảnh thiết kế trong `docs/design/screens/` và vài tài liệu còn tên khách (ghi trong báo cáo LIC-1); sửa dần, không chặn quyết định.

## Việc còn lại phải làm ngoài code (theo thứ tự)

1. Chuyển repo sang private.
2. Đặt các package `ghcr.io` đã đăng là private (hoặc xoá các bản cũ nếu không cần).
3. Tạo deploy key chỉ đọc cho VPS ([deploy-happyc.md mục 2](../deploy-happyc.md#2-repo-private-deploy-key-chỉ-đọc-và-build-ngay-trên-vps)).
4. Thoả thuận cấp quyền sử dụng với HappyC (văn bản riêng, do tác giả và HappyC ký; ADR này không soạn thoả thuận đó).
5. Quyết định về repo Listing-Guard-extension (vẫn MIT).
6. Sau khi repo private: kiểm ruleset của `main` (check bắt buộc phải tồn tại và không bị `paths-ignore` bỏ qua) và xem lại số phút Actions
   sau một tuần.

## Không làm

Không soạn thoả thuận với HappyC; không đổi giấy phép của thư viện hay dữ liệu bên thứ ba; không viết lại lịch sử git để xoá bản MIT;
không đổi hành vi của API, ruleset, `analysisVersion` hay schema.
