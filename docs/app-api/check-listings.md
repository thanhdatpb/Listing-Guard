# Kiểm nhanh listing · ADR-087

API nội bộ của tab Listing tại `/app/check`, không phải API công khai. Các đường này không nằm trong `/api/v1`, SDK hay MCP. Cờ `listing-guard.app.quick-check.enabled` mặc định tắt; khi tắt, các đường trả `404 not-found`.

## Truy cập và lưu dữ liệu

- Cần phiên đăng nhập Console và quyền `SELLER`, `LEAD` hoặc `ADMIN` trong client hiện tại. POST cần CSRF qua `X-XSRF-TOKEN`, lấy từ `/app-api/nav` hoặc `/app-api/me`.
- Scan nhận văn bản TSV/CSV có tiêu đề, dùng cách nhận biết và đoán cột của `/console/bulk`. Tối đa `BULK_MAX_ROWS` dòng (mặc định 200), không vượt giới hạn byte bulk.
- Kết quả được giữ trong memory tối đa 59 phút, gắn với client, account và browser session. Scan mới thay kết quả trước trong session; không có endpoint hoàn tác. Gửi nội dung ban đầu vào scan lần nữa để khôi phục.
- Nội dung dán không được ghi vào DB hoặc log. Báo nhầm lưu finding reference, lý do và metadata theo ADR-034, không lưu listing.

## View model

`GET /app-api/check/listings` trả JSON có `data.marketplaces`, `data.productTypes`, mặc định sàn/loại hàng, `maxRows`, `rewriteEnabled`, `minutesPerFinding` và công thức ước tính. Hai GET view-model (`/` và `/sample`) có ngân sách tối đa 15 câu SQL mỗi request.

`GET /app-api/check/listings/sample` trả tám dòng tổng hợp:

```json
{
  "data": {
    "marketplace": "ETSY",
    "productType": "mug",
    "delimiter": "TSV",
    "rows": 8,
    "data": "SKU\\tTitle\\tTags\\n..."
  },
  "meta": { "requestId": "...", "locale": "vi", "generatedAt": "..." }
}
```

## Check actions

`POST /app-api/check/listings/scan`:

```json
{
  "marketplace": "ETSY",
  "productType": "mug",
  "data": "Title\\tTags\\nHandmade ceramic mug\\tceramic,mug"
}
```

Trả `data.id`, mức từng dòng (`READY`, `WARNING`, `BLOCKED`, `UNREADABLE`), findings theo trường/span, bằng chứng, đường giải thích ADR-053, sửa có sẵn, `cachedRows`, đếm mức và ước tính `findings * minutesPerFinding`. Finding báo nhầm qua `POST /app-api/check/listings/{id}/report` với `{ "position": 0, "reason": "..." }`.

Các sửa dùng kết quả scan:

```json
{ "id": "<scan-id>", "row": 1, "fixCode": "A3-..." }
```

- `POST /preview-fix` trả `before`, `after`, mức trước/sau và `applicable`; không ghi listing.
- `POST /apply-fix` trả bản trước/sau cùng mức đã kiểm lại.
- `POST /fix-all-certain` nhận `{ "marketplace": "ETSY", "productType": "mug", "data": "..." }`; chỉ áp dụng sửa A3 chắc chắn.
- `POST /export?format=csv|tsv&part=clean|held` nhận `{ "id": "<scan-id>" }` và trả tệp. `clean` gồm READY/WARNING; `held` gồm BLOCKED/UNREADABLE kèm lý do. Cột giữ nguyên thứ tự và mọi ô được chống công thức như `/console/bulk`.

POST check actions dùng chung luồng kiểm với `/console/bulk`, không có trần 15 câu SQL. Đo với cache nóng và 200 dòng cùng content hash: 1,003 câu (5.015/dòng); 200 nội dung duy nhất đo 2,803 câu (14.015/dòng). Kiểm JSON scan 200 dòng dưới 150 KB. Batch persistence là bước tiếp theo, không thuộc QC-1a.

## Lỗi ổn định

Lỗi dùng envelope RFC 7807 với `type` dạng `urn:listing-guard:problem:<code>`.

| HTTP | `code` | Nguyên nhân |
| --- | --- | --- |
| 400 | `empty`, `columns`, `invalid-table`, `marketplace`, `product-type`, `format`, `part`, `reason` | Dữ liệu rỗng/không hợp lệ hoặc tham số sai. |
| 403 | `forbidden`, `csrf`, `plan` | Thiếu quyền trong client, CSRF không hợp lệ hoặc gói dịch vụ không cho phép. |
| 404 | `not-found`, `row`, `fix`, `finding` | Đường tắt hoặc finding/sửa không tồn tại. |
| 410 | `expired` | Kết quả không còn trong session hoặc đã hết hạn. |
| 413 | `size` | Vượt giới hạn byte hoặc số dòng bulk. |
| 422 | `fix-not-safe` | Sửa đề xuất vẫn vi phạm luật sau khi kiểm lại. |
| 429 | `quota` | Hết quota kiểm tra. |
| 503 | `trademark-not-configured` | Kiểm trademark không khả dụng. |

Tất cả ví dụ dùng dữ liệu tổng hợp. Contract JSON của GET nằm trong `api/src/test/resources/app-api/check/listings/`.
