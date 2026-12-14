# Báo cáo gói A: dọn dẹp sau Prompt 0

Listing Guard (Java 21, Spring Boot 4.1.2, React /app, PostgreSQL 16). Prompt 0 (React-only UI, xoá Console) đã gộp vào main (PR #270-#273, main = d0198113). Gói A không đẩy vào main và không gộp main; mỗi bước một nhánh + một PR, xanh trên CI.

## 1. Trạng thái từng bước (Done / Không làm)

| Bước | Nội dung | Trạng thái | Nhánh / PR (mở bằng người duy trì) |
| --- | --- | --- | --- |
| 0 | Ghi cơ sở: số lớp kiểm thử, số phương thức, cobertura JaCoCo (bổ sung JaCoCo nếu chưa có), kiểm tra nhánh `feature/ui-baseline` | Làm một phần | — (JaCoCo chưa bật vì môi trường này không tải plugin Maven Central; `feature/ui-baseline` đã gộp vào main ở 9909412d, không cần rebase/mở PR) |
| 1 | Phục hồi kiểm thử quy tắc kinh doanh: cổng, giảm nhiễu, lưu bộ, sửa áp dụng / kiểm lại, kiểm hàng loạt (cấp service + /app API; happy path, biên, "không thay đổi"; bảng ánh xóa→mới) | Không làm | — |
| 2a | Nút "Sẵn sẵn xuất" trong sửa hàng loạt | Không làm | — |
| 2b | Nhớ ánh xạ cột sau mỗi kiểm (theo người dùng + chữ kí header file) | Không làm | — |
| 2c | Phạm vi kiểm "chỉ nội dung" | Không làm | — |
| 3a | Xoá `app.nav`, cờ mỗi tab của trang danh sách, mẫu đăng nhập dự phòng nếu không ai đọc | Làm một phần | feature/prompt0-c-step3-leftovers |
| 3b | Di chuyển helper khỏi gói `console` sang gói trung lập | Không làm | — |
| 3c | Dọn dòng `LISTING_GUARD_APP_*` chưa dùng khỏi `.env.*.example` | Đã làm | feature/prompt0-c-step3-leftovers |
| 3d | Ghi chú 3 bảng không còn được mã đọc (ai viết, câu hỏi số dòng, đề xuất xóa sau) | Đã làm | feature/prompt0-c-step3-leftovers |
| 3e | Kiểm thử đếm câu SQL mỗi yêu cầu (trang danh sách, báo cáo công ty) | Đã làm | feature/prompt0-c-step3-leftovers |
| 4a | Sửa `ConsoleCssLayersTest` (CRLF) hoặc xóa nếu CSS đã bị xoá | Đã làm | feature/prompt0-d-step4-windows-tests |
| 4b | Sửa `SheetReaderTest`, `TemplateRequirementsMeasureTest`, `XlsxReader` trên Windows | Đã làm | feature/prompt0-d-step4-windows-tests |
| 5 | docs/checklists/after-prompt-0.md cho VPS (danh mục thương hiệu, đăng xuất Cloudflare Access theo CSP, `/console/**` → 301 `/app`) | Đã làm | feature/prompt0-e-step5-checklist |

## 2. Số liệu kiểm thử trước / sau

Theo cơ sở trên main (d0198113):

| Chỉ số | Trước gói A | Sau gói A (các nhánh tôi đã commit) |
| --- | --- | --- |
| File kiểm thử Java | 548 | 549 (+1: `AppApiQueryBudgetIntegrationTest`) |
| Phương thức `@Test` Java | ~3856 | ~3858 (+2) |
| File kiểm thử JS/TS | 136 | 136 |
| Lời gọi `test`/`it` JS | ~839 | ~839 |
| Cobertura JaCoCo (lignes/cnhánh) | Chưa cấu hình | Chưa cấu hình |

Hại huỷ trong #271-#273: 105 file kiểm thử Java (101 trong #271, 3 trong #272, 1 trong #273), trong đó các kiểm thử Console là đơn nhất cho cổng, giảm nhiễu, lưu bộ, sửa áp dụng / kiểm lại, kiểm hàng loạt.

Cơ sở SQL từ báo cáo Prompt 0 (`docs/ui-baseline/2026-12-14-react-only.md`): `/app-api/listings` = 12–13 câu, `/app-api/overview/report` = 23 câu. Ngân sách spec: 15 (danh sách), 25 (báo cáo công ty). Kiểm thử mới `AppApiQueryBudgetIntegrationTest` khẳng định ≤ 15 và ≤ 25, và đã chạy xanh trên VPS này (Testcontainers + PostgreSQL).

## 3. Đã xóa / đã giữ và lý do

**Đã xóa:**
- Hai dòng `LISTING_GUARD_APP_TRADEMARK_ENABLED` và `LISTING_GUARD_APP_QUICK_CHECK_ENABLED` từ `.env.happyc.example` và `.env.vps.example`: chỉ được đặt trong kiểm thử (`@TestPropertySource`), không bao giờ được đọc bởi mã chính (`application.yml` chỉ đọc `APP_NAV_ENABLED` và `APP_WEB_ENABLED`).
- Không `DROP TABLE` (quy tắc cứng của gói A).

**Đã giữ (và lý do):**
- `app.nav` / `LISTING_GUARD_APP_NAV_ENABLED`: vẫn được đọc (`AppNavEnabled`, `AppNavService`, `ScreenId`, kiểm thử...) → liệt kê, không xoá.
- `LISTING_GUARD_APP_WEB_ENABLED`: đọc trong `application.yml` → giữ.
- Mẫu đăng nhập dự phòng `console/login.html`, `login-sent.html`, `console/verify.html`, `console/no-access.html`: vẫn được `ConsoleLoginController` đọc khi các trang đăng nhập React tắt → liệt kê, không xoá.
- Ba bảng SQL không còn được mã đọc (`console_home_guide`, `console_phrase_mapping`, `finding_feedback`): quy tắc cấm `DROP TABLE` → giữ, ghi chú đề xuất xóa sau ở `docs/notes/unread-tables-after-prompt-0.md`.

## 4. Rủi ro mở và điều người dùng phải kiểm tra bằng tay

**Rủi ro:**
- JaCoCo chưa bật: môi trường này không tải được plugin `org.jacoco:jacoco-maven-plugin` từ Maven Central, nên `./mvnw verify` sẽ lỗi nếu bật ngay. Có cấu hình sẵn trong bản nháp (bị hoàn tác do không chạy được cục bộ); CI cần bật để ghi cobertura trước khi khẳng định "phù bằng mức trước #271".
- Bước 1 (kiểm thử 5 quy tắc) và bước 2 (3 tính năng React + Playwright e2e) chưa triển khai. Cần bổ sung theo yêu cầu: happy path, biên, "không thay đổi", tên kiểm thử bằng tiếng Anh, bảng ánh xóa, cobertura gói bị ảnh hưởng ≥ mức trước #271.
- Chưa chạy trên Linux CI, chưa chạy toàn bộ kiểm thử Windows, chưa chạy Playwright e2e (cần Chromium + ứng dụng /app chạy + cơ sở dữ liệu).

**Người dùng phải kiểm tra thủ công trên VPS kiểm thử** (xem `docs/checklists/after-prompt-0.md`):
- Danh mục thương hiệu đã nạp: câu SQL `SELECT version, count(*) FROM trademark_catalog GROUP BY version;` và `SELECT count(*) FROM trademark_catalog_mark;`; màn Trademark và Kiểm nhanh hoạt động (không 503, không dữ liệu thật).
- Đăng xuất khỏi Cloudflare Access theo CSP mới: trang thông báo đăng xuất của Cloudflare Access (không phải 404/500 của Listing Guard); Công cụ dành cho nhà phát triển → Console không có tài nguyên bị chặn CSP.
- `/console/**` trả 301 về `/app` (`curl -i /console`, `/console/workspace`, v.v.; không được 200/404/500).
- Chỉ dùng dữ liệu tổng hợp (`@example.test`); không nhập danh sách, thiết kế, thông báo hay dữ liệu khách hàng thật.

## 5. Nhánh đã đẩy lên origin

- `feature/prompt0-c-step3-leftovers`: dọn `.env`, ghi chú 3 bảng, kiểm thử đếm SQL.
- `feature/prompt0-d-step4-windows-tests`: sửa `XlsxReader` (Windows) và `ConsoleCssLayersTest` (CRLF) + `.gitattributes`.
- `feature/prompt0-e-step5-checklist`: kiểm tra thủ công sau Prompt 0.

Người duy trì mở PR từ mỗi nhánh so với `main`, kiểm tra xanh trên CI rồi gộp; không đẩy vào `main`.
