# AI-OPS01 · Vận hành ngân sách và định tuyến LLM

**GO** để chạy thử offline bằng PostgreSQL cô lập và provider giả lập. **NO-GO** để bật trên production. Mẫu tải nhỏ kiểm tra tính đúng của quota và giới hạn đồng thời. Cần đo độ trễ đầu cuối, mức dùng bộ nhớ và I/O khi chạy cùng catalog, API, PostgreSQL và hàng đợi trên VPS 8 GB RAM / SSD 160 GB.

## Phạm vi

- Context listing và thiết kế tiếp tục cần tenant nằm trong allowlist. Mỗi lượt gọi provider dùng chung hạn mức context của tenant. Hai luồng có quota theo mục đích riêng nếu cấu hình.
- `LISTING_GUARD_LLM_RUNTIME_ENABLED=true` mở rộng kiểm soát tới các luồng đã bật riêng, gồm rewrite, trademark context judge và policy analyzer. Rule engine, scanner, bằng chứng thiết kế, xác minh trích dẫn và cổng strict publication dùng cùng quy tắc hiện có.
- Policy analyzer giữ adapter và model riêng để mô tả nguồn kết quả đúng với model thực sự trả lời. Quota provider vẫn dùng tên `policy-analyzer` và `listing-guard.analyzer.daily-attempt-limit`.
- PostgreSQL giữ reservation và counter trước khi gửi, trong giao dịch riêng ngắn. Scope gồm cụm, tenant, mục đích, context của tenant nếu có, provider theo ngày UTC và provider trong cửa sổ 60 giây. Mỗi lượt failover cần một reservation. Các instance cùng DB phải dùng chung cấu hình và provider ID ổn định. Nếu nhiều ID cùng gọi một tài khoản quota phía nhà cung cấp, cấu hình chúng theo đúng giới hạn chung của tài khoản.
- Timeout, hủy và sự cố giữa lúc gửi và lúc ghi kết quả đều giữ quota. `RESERVED` nghĩa là chưa biết đã gửi hay đã tiêu thụ bao nhiêu. `UNSENT` nghĩa là runtime hết thời gian trước khi chuyển lượt gọi cho worker. Cột token rỗng nghĩa là chưa xác nhận số liệu. Mỗi reservation ghi `estimated_input_tokens` (bytes UTF-8 chia 4) và `max_output_tokens` (trần xin provider) kể cả khi chưa cấu hình giá; đó là ước tính, không phải số đã dùng. Giá ước tính lấy hai số này với mức giá cấu hình. Chi phí báo cáo chỉ được ghi riêng khi operator xác nhận trường cost của adapter dùng USD. Đây là ngân sách **số lượt**, nên không thay thế giới hạn tiền cứng tại nhà cung cấp.
- Có tối đa hai lượt provider mỗi lần gọi mặc định. Các ứng viên được lọc theo mục đích, quyền gửi từng loại dữ liệu, trần output đã cấu hình, quota và cooldown. Runtime dùng thời hạn tổng của `LlmRequest` (tối đa 40 giây) và giới hạn mỗi lượt 30 giây mặc định, bằng trần cấu hình, nên mặc định không cắt ngắn thời hạn riêng của rewrite và judge (20 giây) hay policy analyzer (30 giây). Khi giới hạn mỗi lượt không nhỏ hơn thời hạn của request, một lượt timeout dùng hết thời hạn và không còn failover; failover vẫn xảy ra với 429 và lỗi upstream. Hạ `LISTING_GUARD_LLM_RUNTIME_ATTEMPT_TIMEOUT` khi muốn chuyển provider sớm hơn. Lỗi 429 đưa provider vào cooldown 60 giây. Lỗi kết nối, lỗi upstream và timeout có cooldown cấu hình. Từ chối, output sai hoặc bị cắt kết thúc lượt gọi. Adapter giới hạn phản hồi HTTP ở 512 KiB và runtime giới hạn đầu vào UTF-8 ở 256 KiB.
- Mỗi tiến trình mặc định có tối đa bốn lượt gọi LLM được nhận. Queue bằng 0. Khi worker chưa thoát sau khi bị hủy, nó vẫn giữ chỗ. PostgreSQL giới hạn thời gian chờ lock trong giao dịch quota. Cổng quota dùng chung qua DB, còn trần worker áp dụng cho từng tiến trình. Tính tổng trần theo số replica trước khi cấp tải.
- Cache câu trả lời chung tắt tại API vì khóa cũ chỉ có model và prompt. Context, thiết kế, rewrite và judge gọi với cache tắt. Kiểm tra quyền truy cập thiết kế, ảnh và phiên bản vẫn chạy quanh lượt giải thích. Kho tri thức tiếp tục đọc theo tenant và phạm vi đang có hiệu lực. Policy analyzer khi dùng runtime lưu lịch sử kết quả của tenant và bỏ tra cứu cache cho request mới. Chế độ policy cũ dùng cache hiện có sau kiểm tra quyền pack, với khóa gồm tenant, nội dung chuẩn hóa và fingerprint corpus, prompt và model.

## Ví dụ cấu hình

Đoạn dưới là phần cấu hình bổ sung cho cấu hình ứng dụng của một môi trường thử. Giữ cờ tính năng, danh sách tenant được cấp quyền và chấp thuận loại dữ liệu của từng provider theo [hướng dẫn LLM](../../llm.md). Trong Compose production, các biến mẫu nằm trong [env.prod.example](../../../deploy/env.prod.example). Khi thử offline, chỉ dùng provider giả hoặc HTTP loopback.

```yaml
listing-guard:
  llm:
    context:
      requests-per-tenant-day: 20
    runtime:
      enabled: true
      concurrency: 4
      max-attempts: 2
      attempt-timeout: 30s
      failure-cooldown: 30s
      requests-per-day: 600
      requests-per-tenant-day: 60
      tenant-limits:
        "00000000-0000-0000-0000-000000000001": 15
      purpose-limits:
        "[listing-context]": 100
        "[design-context]": 100
        "[policy-analysis]": 50
      routes:
        "[listing-context]": [groq, cloudflare]
        "[design-context]": [groq]
        "[policy-analysis]": [policy-analyzer]
      output-limits:
        groq: 1000
        cloudflare: 768
        policy-analyzer: 1500
      # Giá minh họa cho fixture. Chỉ cấu hình giá của model đang chạy trên mỗi ID.
      prices:
        groq:
          input-usd-per-million: 1.00
          output-usd-per-million: 2.00
          reports-usd: false
```

Khi thêm route, chỉ các ID trong danh sách được xét, theo thứ tự đã ghi. Khi thiếu route, runtime dùng thứ tự cấu hình provider hiện tại. Giá và trần output gắn với ID của provider, nên kiểm tra lại giá, ngưỡng và điều khoản khi đổi model. Hạn mức tenant hoặc purpose bằng 0 chặn scope tương ứng. Mỗi provider vẫn dùng `requests-per-minute` và `requests-per-day` sẵn có.

## Ngân sách token và tài khoản (ADR-146)

- `listing-guard.llm.runtime.tokens-per-day` và `tokens-per-tenant-day` (biến `LISTING_GUARD_LLM_RUNTIME_TOKENS_PER_DAY`, `..._TOKENS_PER_TENANT_DAY`), `tenant-token-limits`, `purpose-token-limits`, và `tokens-per-day` của từng provider đếm **token giữ chỗ** theo ngày UTC: ước tính đầu vào (bytes UTF-8 chia 4) cộng trần output. Để trống là không giới hạn; 0 là chặn.
- Khi provider báo usage, số giữ chỗ được thay bằng số đã báo (kể cả reasoning token nằm ngoài output). Lượt không có usage (lỗi, timeout) giữ nguyên số giữ chỗ.
- Các route cùng tài khoản (`account-group`, mặc định là host) dùng chung hạn mức nhỏ nhất: bộ đếm ngày là hàng `account:<tên>` trong `llm_usage`, cooldown là hàng `account:<tên>` trong `llm_provider_runtime`, cửa sổ phút đếm lượt của mọi route trong tài khoản. Analyzer không nằm trong tài khoản nào.
- Hạn mức token chỉ áp dụng cho lượt runtime quản lý (context luôn, các luồng khác khi `LISTING_GUARD_LLM_RUNTIME_ENABLED=true`).
- Từ chối 401/402/403 tạm dừng route và cả tài khoản 10 phút; 429 chờ theo `Retry-After`.
- Dòng audit thêm: `llm_route ... outcome=BLOCKED` (route không được gọi, lúc khởi động), `llm_output purpose=... outcome=SCHEMA_REJECTED` (câu trả lời không đúng schema) và `llm_output purpose=policy-analysis outcome=... proposed= kept=` (số trích dẫn được giữ sau kiểm chứng). Không dòng nào có nội dung.

## Theo dõi và xử lý sự cố

1. Xác nhận migration V128 và V130 đã áp dụng. Theo dõi log namespace `com.thanhdatpb.listingguard.audit.llm`. Các sự kiện `llm_runtime` ghi mục đích, kết quả, số worker hoạt động, sức chứa và queue. `QUOTA_REJECTED` đếm theo ứng viên bị từ chối. `BUSY` đếm lượt bị chặn khi không còn chỗ. `cache=BYPASS` cho biết cache hit rate của runtime bằng 0. Mỗi lượt đã gửi ghi thêm một dòng `llm` (mục đích, provider, model, loại dữ liệu, kết quả, token) như ADR-036 yêu cầu, không có nội dung.
2. Chạy [truy vấn số liệu](../../../scripts/llm-runtime-metrics.sql) bằng kết nối chỉ đọc. Truy vấn cũng đếm 429, 401/402/403, 5xx, reasoning token và cho biết route nào đang cooldown. Đọc p50/p95 theo lượt provider đã kết thúc, số timeout, failover, token và chi phí. `RESERVED` còn lại sau thời hạn có thể do tiến trình chết hoặc lỗi ghi kết quả. `SETTLEMENT_UNAVAILABLE` báo lỗi ghi và reservation vẫn tồn tại. Đối chiếu số liệu chi phí với đối soát của provider. Đừng hoàn quota tự động khi chưa xác nhận.
3. Nếu PostgreSQL hoặc pool bão hòa, dùng log `BUSY` và `BUDGET_UNAVAILABLE` cùng với độ trễ DB để quyết định hạ tải. Nếu provider đã cooldown hoặc hay timeout, kiểm tra cấu hình quota và lỗi upstream trước khi đổi route. Dùng giới hạn cho một nhóm thử nhỏ và xác nhận tài nguyên theo số replica.
4. Công việc dọn dẹp giữ khoảng 30 ngày đã qua và ngày hiện tại. Nó xóa tối đa 500 hàng mỗi bảng sau mỗi 5 phút. Theo dõi số hàng và kích thước bảng ở mức quota thực tế. Không xuất ID tenant, dữ liệu ảnh, prompt, listing hay API key trong dashboard vận hành.

## Giới hạn đã biết

- Khi runtime tắt, context đếm cửa sổ 60 giây và cooldown trong PostgreSQL còn các luồng khác đếm trong bộ nhớ tiến trình. Hai nhóm không thấy nhau, nên tổng số lượt trong một phút có thể vượt `requests-per-minute` của provider. Bật runtime để dùng một cửa sổ chung. Quota ngày của provider vẫn chung trong cả hai chế độ.
- Lượt kiểm tra chạy ngay khi lưu listing nằm trong một transaction riêng và giữ connection của transaction đó trong lúc chờ judge (hành vi có từ ADR-036/061). Reservation dùng thêm một connection ngắn. Với runtime bật, tối đa `concurrency` lượt chờ provider cùng lúc; lượt khác bị từ chối ngay với `BUSY`.
- Một reservation tốn khoảng chục câu SQL và lần ghi kết quả thêm vài câu. Đường này chỉ chạy khi có gọi model.
- Hạn mức tính theo số lượt, không theo tiền. `estimated_usd` không phải hóa đơn của provider.

## Quay lui

- Dừng context bằng cách để trống `LISTING_GUARD_LLM_CONTEXT_TENANTS` trên mọi instance. Đặt cờ runtime về `false` để đưa các luồng LLM khác về admission trước đây. Nếu cần dừng toàn bộ outbound, tắt luôn các cờ LLM và policy analyzer riêng. Thực hiện chuyển trạng thái đồng nhất cho tất cả instance và tránh trộn các instance đang nhận lưu lượng theo hai chế độ.
- Giữ V128 và các counter khi quay lui ứng dụng. Không xóa quota hoặc đổi tên provider giữa ngày. Sau khi bật lại, reservation vẫn được tính theo ngày UTC ban đầu. Nếu vẫn cần kiểm soát ngoài context, giữ các tính năng LLM khác tắt trong lúc dùng bản ứng dụng cũ.

## Tái lập phép đo

Backend JDK 21, Docker, PostgreSQL 16 qua Testcontainers và provider giả tại chỗ. Chạy từ thư mục gốc:

```bash
./mvnw -B -pl api -am -Dskip.web=true -Dtest=LlmRuntimePostgresIntegrationTest -Dsurefire.failIfNoSpecifiedTests=false test
```

Bài đo ghi `api/target/ai-ops01/postgres-budget.csv`. [Kết quả tham chiếu](../../../eval/ai-runtime/postgres-budget-observed.csv) chạy trên Windows, Java 21 và Docker Desktop với PostgreSQL 16.16. Hai client runtime độc lập và tám luồng cạnh tranh 96 request cùng tenant. Hạn mức là năm, trong đó cả listing và design đều tính vào cùng quota. p50 và p95 gồm thời gian trả lời thành công và thời gian từ chối. Test cũng dựng lại client sau khi hết quota và kiểm tra một tenant khác vẫn gọi được. Kết quả phụ thuộc máy chạy và không đại diện cho VPS.
