# Error codes

Every error the API itself answers is `application/problem+json` with a stable `code`, a
`status`, a `type` URN (`urn:listing-guard:problem:<code>`) and a `requestId` (ADR-005,
ADR-007, ADR-022). Branch on `code`, never on the status or the title: two different
failures can share a status, and the title is only a human-readable reason phrase.
Quote the `requestId` when reporting an issue; it appears in the server logs.

A code is stable: its status, `type` and meaning never change (ADR-022). A new meaning
is a new code. Nothing in this table is a new code: it lists the codes the code in
`api/src/main/java` already produces, and `ErrorCodesTest` fails when a code in the
source is missing from this table or a row here no longer exists in the source.

Some problems carry extra members: `known` (the declared values to use), `errors[]`
(field problems), `currentRevision`, `plan`/`pack`, `quota`/`used`/`resetAt`,
`maxImages`/`submitted`, `maxDays`/`requestedDays`. See the notes after each table.

## `/api/v1` problem codes

| HTTP | Code | Meaning | What the caller should do | Tiếng Việt |
| --- | --- | --- | --- | --- |
| 400 | `invalid-request` | The request body, query or multipart part is not valid; `errors[]` names the fields when known. | Fix the request and send it again. | Yêu cầu không hợp lệ; sửa rồi gửi lại. |
| 400 | `invalid-feedback` | A verdict whose pack, verdict or note cannot be stored. | Fix the pack, verdict or note and send it again. | Phản hồi không lưu được; sửa rồi gửi lại. |
| 400 | `invalid-report-period` | The report period is missing, malformed or reversed. | Send a valid `from`/`to` period. | Khoảng báo cáo sai; sửa `from`/`to`. |
| 400 | `report-period-too-long` | The report period is longer than the deployment allows (`maxDays`, `requestedDays`). | Shorten the period and send it again. | Khoảng báo cáo quá dài; rút ngắn lại. |
| 400 | `review-invalid-page` | The review pagination parameters are invalid. | Fix the page parameters and send them again. | Tham số phân trang sai; sửa rồi gửi lại. |
| 400 | `review-invalid-reason` | The review decision needs a reason of the right kind, and the one given is not. | Give a valid reason for the decision. | Lý do quyết định sai; nhập lý do hợp lệ. |
| 400 | `too-many-images` | More images than the deployment allows in one request (`maxImages`, `submitted`). | Send fewer images per request. | Quá nhiều ảnh; gửi ít ảnh hơn. |
| 400 | `unknown-marketplace` | The `marketplace` is not one the API knows. | Send `ETSY` or `AMAZON`. | Sàn không rõ; dùng `ETSY` hoặc `AMAZON`. |
| 400 | `unknown-image-profile` | The image profile is not declared by the ruleset (`known` lists the declared ones). | Use a declared profile; never guess one. | Profile ảnh không có; dùng profile đã khai báo. |
| 400 | `unknown-print-profile` | The print profile is not declared by the ruleset (`known` lists the declared ones). | Use a declared profile; never guess one. | Profile in không có; dùng profile đã khai báo. |
| 400 | `unknown-product-type` | The `product_type` is not declared by the trademark ruleset (`known` lists the declared keys). | Use a declared product type; never guess one. | Loại sản phẩm không có; dùng loại đã khai báo. |
| 400 | `caller-not-allowed` | The request sent `X-Listing-Guard-Caller` with a key that may not name its caller. | Remove the header, or ask the operator to run `key names-caller <keyId> on`. | Khóa này không được nêu người gọi. |
| 400 | `invalid-caller` | `X-Listing-Guard-Caller` is not one e-mail address. | Send one address, or no header. | Địa chỉ người gọi không hợp lệ. |
| 401 | `unauthorized` | The `X-API-Key` header is missing or not a valid key; on `/app-api` it means not signed in to the console. | Fix the key (or sign in first); do not retry with the same key. | Chưa xác thực; kiểm tra key hoặc đăng nhập. |
| 403 | `csrf` | The CSRF token of an `/app-api` mutating request is missing or does not match the session. | Reload the page and send the fresh token. | Thiếu token CSRF; tải lại trang rồi gửi lại. |
| 403 | `forbidden` | This account may not do that, or has no access to the console. | Use an account that has access; do not retry. | Không có quyền; dùng tài khoản có quyền. |
| 403 | `plan-not-allowed` | The client's plan does not include the pack of the endpoint (`plan`, `pack`). | Upgrade the plan, or use an endpoint whose pack the plan includes. | Gói không có pack này; nâng cấp gói. |
| 403 | `review-read-forbidden` | This account may not read this review case. | Use an account that may read it; do not retry. | Không được đọc review này; dùng tài khoản có quyền. |
| 403 | `review-write-forbidden` | This account may not write to this review case. | Use an account that may write to it; do not retry. | Không được ghi review này; dùng tài khoản có quyền. |
| 404 | `check-not-found` | No check of the calling client at that address (unknown, another client's, or expired). | Check the id and the client; do not probe other clients. | Không tìm thấy lần kiểm; kiểm tra id. |
| 404 | `finding-not-found` | No finding of the calling client at that address (unknown, another client's, or expired). | Check the address; do not probe other clients. | Không tìm thấy finding; kiểm tra địa chỉ. |
| 404 | `image-check-not-found` | No image check of the calling client at that address (unknown, another client's, or expired). | Check the id and the client. | Không tìm thấy lần kiểm ảnh; kiểm tra id. |
| 404 | `personalization-screening-not-found` | No personalization screening of the calling client at that address (unknown, another client's, or expired). | Check the id and the client. | Không tìm thấy lần sàng lọc; kiểm tra id. |
| 404 | `phrase-screening-disabled` | Phrase screening is switched off in this deployment. | Ask the operator to enable it; the request itself is fine. | Chức năng đang tắt; nhờ vận hành bật lên. |
| 404 | `policy-check-not-found` | No retained policy check at that address. | Check the id; a check expires and is then gone. | Không tìm thấy lần kiểm policy; kiểm tra id. |
| 404 | `policy-checks-disabled` | Policy checks are unavailable in this deployment. | Ask the operator to enable them. | Chức năng đang tắt; nhờ vận hành bật lên. |
| 404 | `review-case-not-found` | No review case at that address. | Check the id. | Không tìm thấy review case; kiểm tra id. |
| 404 | `review-cases-disabled` | Review cases are disabled in this deployment. | Ask the operator to enable them. | Chức năng đang tắt; nhờ vận hành bật lên. |
| 404 | `ruleset-not-found` | No text ruleset is active for that marketplace. | Ask the operator to activate a ruleset. | Chưa có ruleset; nhờ vận hành kích hoạt. |
| 404 | `trademark-check-not-found` | No trademark check of the calling client at that address (unknown, another client's, or expired). | Check the id and the client. | Không tìm thấy lần kiểm trademark; kiểm tra id. |
| 404 | `variation-check-not-found` | No variation check of the calling client at that address (unknown, another client's, or expired). | Check the id and the client. | Không tìm thấy lần kiểm variation; kiểm tra id. |
| 404 | `verified-case-not-found` | No verified case at that address. | Check the id. | Không tìm thấy verified case; kiểm tra id. |
| 404 | `verified-cases-disabled` | Verified cases are unavailable in this deployment. | Ask the operator to enable them. | Chức năng đang tắt; nhờ vận hành bật lên. |
| 404 | `not-found` | No endpoint matches the address, or no resource at that address (also the answer of a switched-off `/app-api` screen). | Check the address and whether the feature is on. | Không tìm thấy; kiểm tra địa chỉ. |
| 405 | `method-not-allowed` | The method is not allowed on that address (Spring's own problem, same shape). | Use an allowed method for that address. | Phương thức không cho phép; đổi phương thức. |
| 406 | `not-acceptable` | The `Accept` header asks for a media type the endpoint does not serve. | Ask for `application/json` (or `application/problem+json` for errors). | Định dạng trả về không hỗ trợ; xin JSON. |
| 409 | `review-request-conflict` | The request id is already in use for another review decision. | Send a new request id. | Id yêu cầu đã dùng; dùng id mới. |
| 409 | `review-revision-conflict` | The review case revision has changed since it was read. | Read the case again and retry with the current revision. | Revision đã đổi; đọc lại rồi thử lại. |
| 409 | `review-invalid-transition` | The requested review transition is not allowed from the current status. | Check the transitions the current status allows. | Không chuyển trạng thái được; kiểm tra trạng thái hiện tại. |
| 409 | `review-evidence-unavailable` | The review case evidence is no longer available. | Re-run the check and start a new review. | Bằng chứng không còn; chạy lại lần kiểm. |
| 409 | `verified-case-open` | Only a completed review can be verified. | Complete the review first. | Review chưa xong; hoàn tất review trước. |
| 409 | `verified-case-provenance` | The retained finding does not match this review. | Check that the finding and the review belong together. | Finding không khớp review; kiểm tra lại cặp này. |
| 412 | `watchlist-revision-mismatch` | The watchlist changed since the revision of `If-Match` (`currentRevision`). | Read the watchlist again and retry with the current revision. | Watchlist đã đổi; đọc lại rồi thử lại. |
| 413 | `payload-too-large` | The body or the multipart upload is over the deployment's limit. | Send a smaller request. | Yêu cầu quá lớn; gửi nhỏ lại. |
| 415 | `unsupported-media-type` | The `Content-Type` is not one the endpoint accepts. | Send `application/json` (or `multipart/form-data` where the endpoint says so). | Kiểu nội dung không hỗ trợ; dùng JSON. |
| 422 | `marketplace-not-yet-supported` | The marketplace is planned but not supported yet. | Use `ETSY` or `AMAZON` for now. | Sàn chưa hỗ trợ; dùng `ETSY` hoặc `AMAZON`. |
| 422 | `policy-marketplace-unsupported` | Policy checks support Etsy only. | Send an Etsy listing. | Policy chỉ hỗ trợ Etsy; gửi listing Etsy. |
| 422 | `unprocessable-request` | A 422 the framework itself answers (no more specific code applies). | Fix the request as the `detail` says. | Yêu cầu không xử lý được; sửa theo `detail`. |
| 429 | `rate-limited` | The per-client rate limit is hit; `Retry-After` says how long to wait. | Wait until `Retry-After`, then retry with backoff. | Bị giới hạn tốc độ; chờ `Retry-After` rồi thử lại. |
| 429 | `quota-exceeded` | The monthly quota is used up (`plan`, `quota`, `used`, `resetAt`). There is deliberately no `Retry-After`. | Wait for the reset, or upgrade the plan; do not retry in a loop. | Hết hạn ngạch tháng; chờ reset hoặc nâng cấp gói. |
| 429 | `phrase-daily-limit` | The daily phrase-screening budget is used up; it resets at the start of the next day (UTC). | Try again tomorrow, or ask the operator to raise the daily limit. | Hết ngân sách cụm từ trong ngày; thử lại ngày mai. |
| 429 | `policy-budget-exhausted` | The daily policy-analysis budget is exhausted. | Try again tomorrow. | Hết ngân sách policy trong ngày; thử lại ngày mai. |
| 500 | `internal-error` | Something unexpected went wrong; the detail carries no internals. | Quote the `requestId` when reporting it; retry once at most. | Lỗi không ngờ; báo kèm `requestId`. |
| 500 | `error` | Fallback code for a problem whose status has no more specific code. | Treat it as an internal error and quote the `requestId`. | Lỗi chung; báo kèm `requestId`. |
| 503 | `service-unavailable` | The API key could not be checked right now, or a 503 with no more specific code. | Try again shortly. | Dịch vụ tạm không sẵn; thử lại sau. |
| 503 | `trademark-not-configured` | No trademark catalog is served (not configured, or refused). | Ask the operator to load and activate a catalog; `/checks` is not affected. | Chưa có catalog trademark; nhờ vận hành nạp catalog. |
| 503 | `image-checks-not-configured` | Image checks are switched off in this deployment. | Ask the operator to enable them. | Chức năng đang tắt; nhờ vận hành bật lên. |
| 503 | `embedding-not-configured` | No embedding provider is selected (the default); only what needs embeddings is affected. | Ask the operator to configure a provider; rule checks still work. | Chưa cấu hình embedding; nhờ vận hành cấu hình. |
| 503 | `embedding-unavailable` | The embedding backend (API or Ollama) is down or misconfigured. | Check the backend configuration and try again later. | Backend embedding lỗi; kiểm tra cấu hình. |
| 503 | `corpus-model-mismatch` | The stored corpus was embedded by another model; searching would rank across two models. | Ask the operator to re-ingest the corpus with the current model. | Corpus dùng model khác; nhờ vận hành nạp lại. |
| 503 | `phrase-screening-budget` | Phrase screening exceeded its processing budget. | Try a smaller batch. | Vượt ngân sách xử lý; gửi lô nhỏ hơn. |
| 503 | `analyzer-busy` | Policy analysis is busy. | Try again later. | Bộ phân tích đang bận; thử lại sau. |
| 503 | `policy-cache-race` | Two identical policy checks raced in the cache. | Retry the policy check once. | Xung đột cache; thử lại một lần. |

Notes:

- `401 unauthorized` from the API means the `X-API-Key` is wrong or missing. A `401` or `403`
  (or a redirect) **without** a problem body was refused before the API, by Cloudflare
  Access: fix the service token and tell the operator ([integration guide](../integration-guide.md#who-refused-the-request-access-or-the-api)).
- `429 rate-limited` is the retryable 429; `429 quota-exceeded` is not, and neither is
  `403 plan-not-allowed`. The retry table is in the [integration guide](../integration-guide.md#timeouts-and-retries-through-access).
- A `404` that names a stored result (`check-not-found`, `trademark-check-not-found`,
  `finding-not-found`, ...) deliberately does not say whether the id is unknown, another
  client's, or expired: do not probe for the difference.

## `/app-api` stable codes

`/app-api` is the console's own JSON (cookie session, never an API key; ADR-080, ADR-083).
Its errors use the same problem shape, but the codes are the short stable codes the
screens have a sentence for ("chuyện gì xảy ra, làm gì tiếp", ADR-086, ADR-087). Codes
that also exist in the `/api/v1` table keep the same meaning there; the short forms
below are the ones `/app-api` answers with.

| HTTP | Code | Meaning | What the caller should do | Tiếng Việt |
| --- | --- | --- | --- | --- |
| 400 | `bad-request` | The request shape is wrong (for example the export format is not `tsv` or `csv`). | Fix the format or the fields and send it again. | Yêu cầu sai định dạng; sửa rồi gửi lại. |
| 400 | `columns` | The pasted table does not have the columns the check needs. | Fix the columns and paste again. | Thiếu cột; sửa cột rồi dán lại. |
| 400 | `mapping` | The columns chosen for a table cannot be used (a column outside the table, one column given to two targets, or nothing mapped). | Choose the columns again. | Cách chọn cột không dùng được; chọn lại cột. |
| 400 | `empty` | There is nothing to check. | Paste or type something first. | Chưa có gì để kiểm; nhập dữ liệu trước. |
| 400 | `format` | The pasted data is not in a format the check reads. | Paste the data in a supported format. | Định dạng dữ liệu không đọc được; dán đúng định dạng. |
| 400 | `marketplace` | The marketplace value is not recognised. | Send `ETSY` or `AMAZON`. | Sàn không rõ; dùng `ETSY` hoặc `AMAZON`. |
| 400 | `part` | The export part is not recognised. | Use a part the export offers. | Phần xuất không rõ; dùng phần có sẵn. |
| 400 | `product-type` | The product type is not recognised. | Use a declared product type. | Loại sản phẩm không rõ; dùng loại đã khai báo. |
| 400 | `reason` | A report needs a reason, and none was given. | Give a reason and send it again. | Thiếu lý do báo cáo; nhập lý do. |
| 400 | `too-many-phrases` | More than 2,000 phrases in one request. | Send at most 2,000 phrases. | Quá 2.000 cụm từ; gửi ít hơn. |
| 400 | `type` | The check type is not recognised. | Use a declared check type. | Loại kiểm không rõ; dùng loại đã khai báo. |
| 400 | `invalid-table` | The pasted table could not be read (too large a table answers `size` instead). | Fix the table and paste again. | Bảng không đọc được; sửa bảng rồi dán lại. |
| 400 | `no-request` | There is no report request waiting for this alert. | Nothing to answer; reload the page. | Không có yêu cầu chờ; tải lại trang. |
| 400 | `unknown-namespace` | The namespace must be `app`. | Use the `app` namespace. | Namespace phải là `app`. |
| 403 | `forbidden` | This account has no access to the console, or may not do that. | Use an account that has access; do not retry. | Không có quyền; dùng tài khoản có quyền. |
| 403 | `plan` | The client's plan does not include the pack (the `/app-api` form of `plan-not-allowed`). | Upgrade the plan, or use a pack the plan includes. | Gói không có pack này; nâng cấp gói. |
| 404 | `finding` | The finding is not in the stored result. | Run the check again. | Không thấy finding; chạy lại lần kiểm. |
| 404 | `fix` | The fix is not in the stored result. | Preview the fix again. | Không thấy cách sửa; xem trước lại. |
| 404 | `not-found` | The screen or address does not exist here (also the answer of a switched-off screen). | Check the address and whether the feature is on. | Không tìm thấy; kiểm tra địa chỉ. |
| 404 | `phrase-screening-disabled` | Phrase screening is switched off in this deployment. | Ask the operator to enable it. | Chức năng đang tắt; nhờ vận hành bật lên. |
| 404 | `row` | The row is not in the stored result. | Run the check again. | Không thấy dòng; chạy lại lần kiểm. |
| 409 | `closed` | The alert is already closed. | Nothing to do. | Cảnh báo đã đóng; không cần làm gì. |
| 409 | `waiting` | The alert is already waiting for a lead's decision. | Wait for the lead; do not send it again. | Cảnh báo đang chờ duyệt; chờ lead quyết. |
| 410 | `expired` | The stored result expired (59 minutes for a quick check). | Run the check again. | Kết quả đã hết hạn; chạy lại lần kiểm. |
| 413 | `size` | The input is over the size limit. | Send less in one request. | Dữ liệu quá lớn; gửi ít lại. |
| 404 | `ai-disabled` | Listing rewrite is switched off. | Keep the original and use deterministic findings. | AI chưa được kích hoạt. |
| 422 | `ai-insufficient` | This listing row has insufficient evidence or has no verified suggestion. | Keep the original and review the findings. | Không đủ bằng chứng. |
| 429 | `ai-limit` | The rewrite rate or inference budget is exhausted. | Wait for the limit to reset. | Đã đạt giới hạn sử dụng. |
| 503 | `ai-unavailable` | Rewrite service, provider, or verification is temporarily unavailable. | Keep using the deterministic findings. | Tạm thời không khả dụng. |
| 422 | `fix-not-safe` | The fix cannot be applied safely. | Keep the original text. | Không sửa an toàn được; giữ nguyên văn. |
| 429 | `quota` | The monthly quota is used up (the `/app-api` form of `quota-exceeded`). | Wait for the reset, or upgrade the plan. | Hết hạn ngạch tháng; chờ reset hoặc nâng cấp gói. |
| 429 | `phrase-daily-limit` | The daily phrase-screening budget is used up. | Try again tomorrow. | Hết ngân sách cụm từ trong ngày; thử lại ngày mai. |
| 503 | `trademark-not-configured` | No trademark catalog is served. | Ask the operator to load and activate a catalog. | Chưa có catalog trademark; nhờ vận hành nạp catalog. |
| 503 | `phrase-screening-budget` | Phrase screening exceeded its processing budget. | Try a smaller batch. | Vượt ngân sách xử lý; gửi lô nhỏ hơn. |
| 422 | `ads-file-rejected` | The ads file cannot be read as a workbook within the limits. | Send a valid `.xlsx` inside the size limits. | File quảng cáo không đọc được; gửi file `.xlsx` hợp lệ. |
| 422 | `feed-report-unreadable` | The Processing Report cannot be read: unknown layout, encoding or file (`detail` names the headers read). | Send the report as Amazon gives it, and choose its encoding. | Không đọc được Processing Report; gửi đúng file và chọn đúng mã hóa. |
| 422 | `ads-` | Every refusal of the ads screen is `ads-` and a suffix. 403: `project-disabled`, `ads-export`, `manage-required`. 404: `not-found`. 409: `batch-changed`. 422: `amazon-account-required`, `assignee`, `batch`, `row`, `row-length`, `number`, `export-blocked`, `not-exported`, `template-required`, `xlsx-required`, `header-row`, `valid-values`, `ambiguous-column-<field>`, `ambiguous-column-entity`, `dialect`, `field-product`, `missing-column-<field>`, `unsupported-value`, `update-id`, `result-errors-required`, `policy`, `marketplace-unconfigured`, `naming-pattern`, `naming-token`, `naming-value`, `naming-date`, `bid-columns`, `bid-empty`, `bid-row`, `bid-duplicate`, `bid-number`, `index-empty`, `index-id`, `index-identity`, `index-ambiguous`, `index-parent-id`, `index-product`, `sku-not-found`, `sku-other-account`, `sku-parent`, `sku-not-live`, `sku-unchecked`, `sku-not-clean`. | Read `detail` (it names the row or SKU), fix that and send again. | Màn quảng cáo từ chối; đọc `detail`, sửa rồi gửi lại. |

Notes:

- `401 unauthorized` on `/app-api` means not signed in to the console (the session,
  not an API key). `403 csrf` means the CSRF token is missing or stale; both are in the
  `/api/v1` table above because the same problem shape and codes are used there.
- The short codes are the contract of the screens: a screen shows one sentence per code.
  Do not rename one to match the `/api/v1` form (`quota` stays `quota` on `/app-api`,
  `plan` stays `plan`); a client branches on the code it was given.
