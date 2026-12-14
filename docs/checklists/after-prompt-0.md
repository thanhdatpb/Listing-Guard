# Checklist sau Prompt 0 — chạy trên VPS kiểm thử

Tài liệu này liệt kê các bước người dùng tự chạy trên VPS test sau khi Prompt 0 (React-only UI, xoá Console) đã được gộp vào main. Không tự động hóa, không chạy thay người dùng.

## 1. Danh mục thương hiệu đã được nạp

Trademark check trả `503 trademark-not-configured` cho đến khi danh mục được nạp. Xác nhận trên cơ sở dữ liệu của VPS:

```sql
-- bản chính xác của danh mục hiện đang sử dụng
SELECT version, count(*) FROM trademark_catalog GROUP BY version;

-- tổng số mã hiệu trong danh mục đang kích hoạt
SELECT count(*) FROM trademark_catalog_mark;
```

- `TRADEMARK_CATALOG_VERSION` trong `.env` phải bằng `version` của bản vừa nạp.
- Nếu chưa nạp: chạy `scripts/catalog-import` (hoặc job import của khách) rồi đặt lại `TRADEMARK_CATALOG_VERSION` và khởi động lại API.

### Màn Trademark và Kiểm nhanh

- Đăng nhập bằng tài khoản có quyền xem project.
- Mở `/app/trademark`: màn hình hiển thị danh sách nhãn hiệu, không lỗi 503, không tài liệu thật (fixture tổng hợp chỉ).
- Mở `/app/check` (Quick Check): kiểm một listing tổng hợp, kết quả hiển thị, không lỗi.
- Mỗi màn: mở cả hai chủ đề sáng và tối, cả hai chiều rộng 1440 và 390 px, không cuộn ngang.

## 2. Đăng xuất khỏi Cloudflare Access theo CSP mới

Sau Prompt 0, `/app` áp dụng Content-Security-Policy từ CLAUDE.md (không cho phép script nội tuyến, axe được nạp qua init script).

- Truy cập `/app`, sau đó đăng xuất theo hướng dẫn Cloudflare Access (đăng xuất trong Zero Trust hoặc truy cập URL đăng xuất của Access).
- Trang mong đợi sau khi đăng xuất: trang thông báo của Cloudflare Access ("Bạn đã đăng xuất" / các nút đăng nhập), **không phải** trang 404/500 của Listing Guard.
- Mở Công cụ cho nhà phát triển → Console: không có tài nguyên bị chặn do CSP (không có thông báo `Refused to load ...` hoặc `Content-Security-Policy`).
- Đường dẫn `/console/*` không còn được dùng làm màn hình; truy cập `/console/...` phải chuyển hướng.

## 3. `/console/**` trả 301 về `/app`

ADR-094: mọi đường dẫn cũ của Console chuyển hướng vĩnh viễn sang `/app`.

```bash
curl -i http://127.0.0.1:$API_PORT/console
curl -i http://127.0.0.1:$API_PORT/console/workspace
curl -i http://127.0.0.1:$API_PORT/console/workspace/listings/abc
```

Mọi đáp ứng phải là `301` với `Location` trỏ vào `/app` (tương đương). Không được trả `200`, `404` hoặc `500` cho bất kỳ đường dẫn `/console/**`.

```bash
# ví dụ mong đợi
HTTP/1.1 301
Location: /app
```

## 4. Dữ liệu

Chỉ dùng dữ liệu tổng hợp (synthetic). Không nhập danh sách, thiết kế, thông báo hay dữ liệu khách hàng thật vào VPS kiểm thử.
