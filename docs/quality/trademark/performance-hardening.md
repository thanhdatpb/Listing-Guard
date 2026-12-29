# Chi phí exact trên input dài

## Môi trường và phương pháp

Codex Cloud, Java 21.0.13.1.1, PostgreSQL 16.16 trong Docker, 4 CPU và cgroup 16 GiB. Các bài thử lân cận chạy trong worktree tách thư mục build. Đây là fixture, không dùng để dự đoán SLA VPS 8 GB/160 GB. Snapshot scanner có 4.004 mark tổng hợp. Lượt ghép cặp dùng cùng snapshot PostgreSQL, 5 warm-up và 20 mẫu cho mỗi phương án, đổi thứ tự qua từng cặp. Giá trị SQL gồm thời gian JDBC/deserialize. CPU và bộ nhớ nền thay đổi theo tác vụ chạy cùng lúc.

Trên baseline scanner, input 261.554 byte tạo 16.089 exact key ở 11b và 21.450 key ở 12n. Fuzzy giữ 9 key, mỗi scan dùng một truy vấn exact và hai lệnh fuzzy. So sánh 11b → 12n trên Cloud cho p95 642,23 → 1.012,96 ms. Số lịch sử 322 → 449 ms được đo ở môi trường khác. [Báo cáo TM-OPT01B](long-phrase-matching.md)

Probe trên PostgreSQL cô lập quan sát generic plan với 21.450 khóa và năm generation tổng hợp. Truy vấn `ANY` mất khoảng 627 ms trong lần đo probe, indexed join từ tập khóa mất khoảng 187 ms. Probe chỉ dùng để xác định hướng đo ghép cặp. Bài thử A/B đo scanner đầy đủ, exact/fuzzy SQL, allocation trên thread và đo độc lập canonicalization, tokenization, sinh khóa và dedup. Allocation tính cả JDBC, không đại diện bộ nhớ toàn JVM. Chưa tách riêng chi phí dựng span và gộp finding.

## Kết quả ghép cặp PostgreSQL

| Input gần giới hạn, 12n | Truy vấn ANY | Truy vấn theo khóa |
| --- | ---: | ---: |
| Scan p50 / p95 | 3.192,91 / 6.097,12 ms | 1.492,67 / 3.362,05 ms |
| Exact SQL p50 / p95 | 2.311,75 / 4.534,04 ms | 768,16 / 1.574,15 ms |
| Fuzzy SQL p50 / p95 | 52,03 / 298,10 ms | 39,54 / 540,47 ms |
| Exact / fuzzy key | 21.450 / 9 | 21.450 / 9 |
| Exact / fuzzy SQL | 1 / 2 | 1 / 2 |
| Allocation p50 | 88.865.400 byte | 88.865.400 byte |

Scan p95 giảm 44,9% trong lượt ghép cặp. Fuzzy có tail dao động dù query và key giữ nguyên. Nhánh truy vấn dùng khóa chỉ áp dụng từ 1.024 normalized form. Nhánh cũ vẫn dùng cho mẫu Etsy và mẫu dài lặp cụm vì hai mẫu chỉ sinh 23 và 20 khóa riêng. Kết quả SQL giữ thứ tự binary và cùng projection. Test so toàn bộ finding, risk, exact/fuzzy keys và số fuzzy query với baseline. Dạng join lấy distinct từ mảng và giữ predicate index theo generation, với một lượt truy vấn và không giới hạn kết quả. Ngưỡng dispatch là lựa chọn kỹ thuật của phép thử. Điểm giao tối ưu trên dữ liệu lớn còn cần đo. Có thể quay về SQL cũ bằng cách revert riêng commit lookup. [Kết quả và phase samples](../../../eval/trademark/quality/v2/performance.json)

## Incremental và tài nguyên

| Workload | Đã chạy | Diễn giải |
| --- | --- | --- |
| Quality 47 listing mỗi cặp nguồn | PostgreSQL XML/HF thử ở 11b/12n | Các nhóm fixture dùng chung nội dung. Kết quả lấy từ full A/B và candidate có cùng roster. |
| Tier 1 · XML sparse 1.000 listing | 12n chọn 100/1.000 và giữ 100/100 HIGH | 90% giảm lượt B tiềm năng. Full reference A/B vẫn chạy. Hai lượt invocation được dùng để tới trạng thái hoàn tất. |
| Tier 2 · 10.000 | UNMEASURED | Runner hiện giới hạn 5.000 listing mỗi scope. Chưa chạy nhiều scope với quota độc lập. |
| Tier 3 · 50.000 | UNMEASURED | Cần harness theo nhiều scope độc lập và ngân sách riêng. |
| WAL, DB/index/projection size, temp và RSS PostgreSQL | UNMEASURED trong cohort v2 | Không có lấy mẫu tách tiến trình đáng tin cậy trong lượt này. |

Lượt Tier 1 đầu tiên của v2 ghi wall khoảng 110,15 giây, tương đương 9,1 listing/s cho toàn bộ shadow, và terminal replay khoảng 30,6 ms. Các counter theo nhóm trong `CatalogShadow` ghi 2 query tìm event/candidate, 1.000 query picture và 42 query evidence. Tổng SQL của tiến trình chưa được đo. JVM test exact có tại thời điểm quan sát sau phép đo `VmHWM=2022824 kB`. Mẫu snapshot gồm Spring, test harness và scanner. Chưa đo peak bộ nhớ qua toàn bộ workload. [Kết quả và telemetry](../../../eval/trademark/quality/v2/observed.json) · [Mẫu benchmark](../../../api/src/test/java/com/thanhdatpb/listingguard/api/trademark/LongPhrasePostgresIntegrationTest.java)

## Nhiễu đo và kiểm thử frontend local

Lượt Maven targeted có Web dừng trước API. Git xác nhận cây `web/` giống hệt base. Kết quả ban đầu là 350/365 test pass. Có 11 lỗi timeout 5.000 ms và bốn lỗi Testing Library khi phần tử chưa xuất hiện. Giữ nguyên timeout, fixture, assertions và workflow.

- ` src/preview/pages.test.tsx > pictures > shows seven pictures when there is no video, and six with the video when there is one` · `Error: Test timed out in 5000ms.`
- ` src/screens/ads/ads.test.tsx > a new batch is saved and checked, and cannot be exported while something must be fixed now` · `Error: Test timed out in 5000ms.`
- ` src/screens/bulk-fix/bulk-fix.test.tsx > opens from a group, asks what to do and starts the preview` · `Error: Test timed out in 5000ms.`
- ` src/screens/listing/causes.test.tsx > draws one card for each cause, the first ones at once, with where it comes from and a link to the register` · `TestingLibraryElementError: Unable to find role="complementary" and name `/left|Nothing/``
- ` src/screens/listing/causes.test.tsx > replaces a mark in every place only in the grid, after it has shown what would change` · `Error: Test timed out in 5000ms.`
- ` src/screens/listing/causes.test.tsx > works out a change over the text that is typed, and again when that text changes` · `TestingLibraryElementError: Unable to find role="complementary" and name `/left|Nothing/``
- ` src/screens/listing/causes.test.tsx > fills a missing column like the other rows, and brings the column into the grid` · `Error: Test timed out in 5000ms.`
- ` src/screens/listing/causes.test.tsx > says that the list is not true any more, and reads it again` · `TestingLibraryElementError: Unable to find role="complementary" and name `/left|Nothing/``
- ` src/screens/listing/preview.test.tsx > sends the listing to the frame when the frame says it is there, and to nobody else` · `Error: Test timed out in 5000ms.`
- ` src/screens/listing/variations.test.tsx > reads the Customize rows of a set and asks before it copies one of them` · `Error: Test timed out in 5000ms.`
- ` src/screens/listing/versions.test.tsx > lists the versions of a listing, marks the current one and compares two of them` · `Error: Test timed out in 5000ms.`
- ` src/screens/listings/index.test.tsx > shows the Amazon error badge and sends the report filter` · `Error: Test timed out in 5000ms.`
- ` src/screens/listings/index.test.tsx > asks for the designs given to a seller only when there can be any, and does not wait for them` · `TestingLibraryElementError: Unable to find role="link" and name "app.designcheck.create: Spring mug"`
- ` src/screens/listings/index.test.tsx > draws what the server decided: the strip, the tabs with counts, the first issue and the others` · `Error: Test timed out in 5000ms.`
- ` src/screens/settings/settings.test.tsx > draws the page of the server and sends a form with the token, then shows the notice` · `Error: Test timed out in 5000ms.`

Lượt đối chứng `npm test -- --maxWorkers=1` trên đúng cây Web của base đạt 358/365. Các lỗi dưới đây tái lập trên baseline local. Lượt này chạy song song với các bộ Java trong các worktree tách biệt, nên chưa xác định được nguyên nhân cụ thể của các lỗi chờ DOM.

- ` src/screens/listing/causes.test.tsx > draws one card for each cause, the first ones at once, with where it comes from and a link to the register` · `TestingLibraryElementError: Unable to find role="complementary" and name `/left|Nothing/``
- ` src/screens/listing/causes.test.tsx > replaces a mark in every place only in the grid, after it has shown what would change` · `Error: Test timed out in 5000ms.`
- ` src/screens/listing/causes.test.tsx > works out a change over the text that is typed, and again when that text changes` · `TestingLibraryElementError: Unable to find role="complementary" and name `/left|Nothing/``
- ` src/screens/listing/causes.test.tsx > goes to the place in the text, and to the findings of the row for what has no cell` · `Error: Test timed out in 5000ms.`
- ` src/screens/listing/causes.test.tsx > leaves a warning as it is only with a reason, and not over a text that is not saved` · `Error: Test timed out in 5000ms.`
- ` src/screens/listings/index.test.tsx > asks for the designs given to a seller only when there can be any, and does not wait for them` · `TestingLibraryElementError: Unable to find role="link" and name "app.designcheck.create: Spring mug"`
- ` src/screens/listings/index.test.tsx > draws what the server decided: the strip, the tabs with counts, the first issue and the others` · `Error: Test timed out in 5000ms.`
