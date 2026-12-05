# ADR-083 · Frontend React cho giao diện theo vai trò (phương án C)

**Trạng thái** Đã chấp nhận · 05/12/2026

Bản 3 làm lại gần như toàn bộ màn nghiệp vụ theo vai. Dựng chúng bằng Thymeleaf rồi chuyển sang React
sẽ làm hai lần phần trình bày. Dùng React ngay cho bản 3 cũng cho Listing Guard và Product Preview Studio
cùng nền công nghệ. FE-0 dựng khung và trang chờ. Đăng nhập, quản trị, Thử nghiệm và classic tiếp tục
dùng Thymeleaf.

## Ranh giới

- Bỏ điều kiện 1 của [ADR-080 §5](ADR-080-role-based-console-and-app-api-ready-frontend.md) cho các màn bản 3.
  Giữ điều kiện 2–5. Java quyết định quyền, nghiệp vụ, trạng thái và tạo view model. React hiển thị hợp đồng
  JSON nội bộ, cùng origin và cùng phiên Console. Mỗi màn lấy dữ liệu đầu tiên bằng một lần gọi.
- Màn ở `/app`, API ở `/app-api`. Giữ công tắc chung và công tắc riêng. Các đường quay lại Console là
  đường hiện có. Tab và vai phục vụ Preview Studio chỉ xuất hiện khi tính năng tương ứng được triển khai.
- Jackson 2 giữ theo [ADR-020](ADR-020-spring-boot-4.md). Trước khi lên Boot 4.2, chuyển Jackson 3 trong PR
  riêng: so sánh JSON `/app-api` đã chuẩn hóa, sinh lại kiểu và chạy các test hợp đồng cùng test API công khai.
- Hỗ trợ hai bản gần nhất của Chrome, Edge, Firefox, Safari. Tất cả tài nguyên đi từ máy chủ ứng dụng.

## Thư viện và ngân sách

React 19, React DOM 19, React Router 7 (tải lười theo route), TanStack Query, React Aria Components
(import từng component), TanStack Table (chỉ màn sửa listing), Tailwind CSS 4 (biên dịch) và Lucide React
(import từng icon). Công cụ dev gồm Vite, TypeScript strict, Vitest, Testing Library, vitest-axe,
ESLint, openapi-typescript và Playwright. Gói hỗ trợ build/lint/test đi cùng công cụ tương ứng.

Đo gzip trên file build cuối cùng theo chunk. Giới hạn JS khung + Listing 120 KB, CSS 25 KB,
mỗi route khác thêm 60 KB, màn sửa listing tổng 200 KB. Mỗi view model < 150 KB JSON và
≤ 15 câu SQL mỗi request. Ghi LCP của màn trong PR.


Các số dưới đây là byte của tarball npm đã nén, đo đúng phiên bản trong lockfile. Đây là kích thước
phân phối, còn ngân sách trình duyệt tính trên bundle sau tree shaking. Công cụ và phụ thuộc chuyển
tiếp của chúng chỉ dùng lúc build hoặc test, ví dụ Lightning CSS và axe-core (MPL-2.0).

| Phạm vi | Gói | Giấy phép | Byte nén |
| --- | --- | --- | ---: |
| Ứng dụng | `@tanstack/react-query@5.108.4` | MIT | 190,643 |
| Ứng dụng | `@tanstack/react-table@9.3.1` | MIT | 29,513 |
| Ứng dụng | `lucide-react@1.87.0` | ISC | 3,557,217 |
| Ứng dụng | `react@19.3.1` | MIT | 26,394 |
| Ứng dụng | `react-aria-components@1.23.0` | Apache-2.0 | 1,198,543 |
| Ứng dụng | `react-dom@19.3.1` | MIT | 1,410,652 |
| Ứng dụng | `react-router@7.18.7` | MIT | 1,096,705 |
| Ứng dụng | `tailwindcss@4.3.5` | MIT | 189,952 |
| Dev | `@eslint/js@9.39.5` | MIT | 4,234 |
| Dev | `@playwright/test@1.65.2` | Apache-2.0 | 8,742 |
| Dev | `@tailwindcss/vite@4.3.5` | MIT | 5,027 |
| Dev | `@testing-library/dom@10.4.2` | MIT | 441,199 |
| Dev | `@testing-library/react@16.3.3` | MIT | 50,636 |
| Dev | `@types/node@22.20.7` | MIT | 447,282 |
| Dev | `@types/react@19.3.3` | MIT | 77,922 |
| Dev | `@types/react-dom@19.3.0` | MIT | 8,185 |
| Dev | `eslint@9.39.5` | MIT | 639,690 |
| Dev | `jsdom@26.1.0` | MIT | 359,773 |
| Dev | `openapi-typescript@7.13.0` | MIT | 180,441 |
| Dev | `typescript@5.9.3` | Apache-2.0 | 4,377,468 |
| Dev | `typescript-eslint@8.74.0` | MIT | 9,386 |
| Dev | `vite@7.3.8` | MIT | 544,759 |
| Dev | `vitest@4.1.12` | MIT | 475,403 |
| Dev | `vitest-axe@0.1.0` | MIT | 16,513 |
