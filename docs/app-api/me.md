# `GET /app-api/me`

API nội bộ của console ([ADR-080](../adr/ADR-080-role-based-console-and-app-api-ready-frontend.md) §1.2). **Không phải API công khai:** không API key, không nằm trong OpenAPI, SDK hay MCP, không cam
kết tương thích với bên ngoài. Chỉ có khi khung app bật (`listing-guard.app.nav.enabled`, xem [design pack](../design/README.md#khung-app-menu-theo-vai-trò-và-app-api-adr-080)).

## Gọi

- Phiên đăng nhập của console (cookie `LISTINGGUARDSESSION`). Header `X-API-Key` không mở được gì ở đây.
- Ngôn ngữ theo `?lang=en|vi` hoặc cookie `lg_lang`; `Accept-Language` không được đọc.
- Tham số tuỳ chọn `project=<uuid>|all`: các địa chỉ của trang làm việc trong menu giữ project đó. Giá trị khác bị bỏ.

## Trả lời

`200`, `Cache-Control: no-store`:

```json
{
  "data": {
    "viewer": {
      "accountId": "00000000-0000-4000-8000-00000000e002",
      "email": "contract-seller@example.test",
      "clientRole": { "code": "MEMBER", "label": "Member" },
      "projects": [ { "id": "00000000-0000-4000-8000-00000000a000", "name": "Alpha", "code": "ALPHA", "enabled": true,
                      "role": { "code": "SELLER", "label": "Seller" } } ]
    },
    "nav": {
      "home": "/console",
      "groups": [ {
        "item": { "code": "MY_WORK", "label": "My work" },
        "href": "/console/workspace/queue",
        "badges": [ { "code": "OPEN_WORK", "count": null, "countPath": "/console/workspace/queue/badge" } ],
        "tabs": [ { "item": { "code": "MY_WORK", "label": "My work" }, "href": "/console/workspace/queue", "section": null } ]
      } ]
    },
    "features": { "workQueue": true, "listingReview": true, "dashboards": true, "demoCatalog": false },
    "csrf": { "headerName": "X-CSRF-TOKEN", "token": "..." },
    "locale": "en",
    "timeZone": "Asia/Ho_Chi_Minh"
  },
  "meta": { "requestId": "...", "locale": "en", "timeZone": "Asia/Ho_Chi_Minh", "zoneLabel": "UTC+7", "generatedAt": "2026-12-02T16:30:00+07:00" }
}
```

| Trường | Ý nghĩa |
| --- | --- |
| `viewer.projects[].role` | `null` với ADMIN không thuộc project đó. OWNER là `LEAD` ở mọi project. |
| `nav.groups[].item.code` | `MY_WORK`, `LISTINGS`, `ALERTS`, `EXPORT`, `REVIEW`, `PROJECT_STATUS`, `RISK_OVERVIEW`, `COMPANY_ALERTS`, `SETTINGS`, `ADMIN`. Mục không có trang nào mở được thì không có trong danh sách. |
| `nav.groups[].tabs[].item.code` | tên `ScreenId`; `section` là nhóm con trong `ADMIN` (`SETTINGS`, `MONITOR`, `TOOLS`, `FIGURES`, `SYSTEM`, `LABS`), nếu không là `null`. |
| `nav.groups[].badges[]` | `OPEN_WORK`, `WAITING_REVIEW` có `countPath` (trả số dạng text); `UNREAD_NOTICES` có sẵn `count`. Câu chữ quanh con số là của frontend. |
| `csrf` | header và token mà một `POST` sau này phải gửi lại. |

Mẫu đầy đủ của từng vai trò: `api/src/test/resources/app-api/me/` (`AppApiContractTest`; lấy lại bằng `-Dapp-api.update=true` và đưa phần khác biệt vào PR).

## Lỗi

RFC 7807 (`application/problem+json`, `type` `urn:listing-guard:problem:<code>`).

| Trạng thái | `code` | Khi nào |
| --- | --- | --- |
| 401 | `unauthorized` | chưa đăng nhập hoặc phiên hết (không chuyển hướng `/login`) |
| 403 | `csrf` | request đổi dữ liệu thiếu hoặc sai token (đã đăng nhập) |
| 403 | `forbidden` | tài khoản của phiên không còn thuộc client |
| 404 | `not-found` | đường dẫn không có, hoặc khung app đang tắt |
