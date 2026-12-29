# TM-QA01 · Tài nguyên và phép đo

Phép đo chỉ dùng PostgreSQL 16.16 từ Testcontainers trong Codex Cloud, Java 21, 4 CPU theo cgroup, giới hạn RAM 16 GiB và một worker shadow. JVM và DB cùng máy. Cache được sử dụng theo ứng dụng hiện tại. Không reset cache giữa các cohort. Kết quả chỉ là một lần chạy với register rất nhỏ và không ngoại suy thành SLA VPS.

Tier 1 thêm 1.000 listing tổng hợp, 100 listing chứa mark kiểm soát. Các listing có cùng form và khác hậu tố số. Catalog A/B có 5/9 record. Dòng này dùng đo tài nguyên và fanout, được tách khỏi mẫu chất lượng. Tier 2 (10.000), 3 (50.000) và 4 (100.000) chưa chạy. Một run dùng giới hạn roster 5.000 của PR 06; đo các tier lớn cần thiết kế phân lô nhiều account/run và quan sát tải độc lập. [Giới hạn shadow](../../operations/trademark-catalog/shadow-reaudit.md)

Mỗi lần `worker.run` có số đo đồng hồ thực của gọi hàm. Roster chính dùng batch size vận hành 20 listing và thêm checkpoint một lô để đo resume. Tier 1 cho phép 50 lô một lần; chạy thêm lượt để commit trạng thái hoàn tất nếu trang cuối vừa đúng kích thước lô. Replay dùng cùng request và kiểm report không đổi. Phí import catalog và dựng listing nằm ngoài timer. Tuple bytes là `sum(pg_column_size(snapshot row))` của journal listing. Con số này không bao gồm index, WAL hay toàn bộ dung lượng DB.

Candidate discovery, full reference và candidate scan nằm chung trong một lượt production shadow nên không có duration tách riêng trong bản đo này. Query count, peak RSS, index/storage tổng, temp spill và WAL chưa đo. Đo riêng các phần đó rất quan trọng trước khi định cỡ VPS 8 GB. Không dùng heap/RSS của tiến trình Maven làm peak RSS của scanner.

[Chạy extended benchmark](benchmark-design.md) [Backlog đo tài nguyên](optimization-backlog.md)

## Kết quả Tier 1

Lượt mở rộng trên fixture đã đóng băng xử lý 1.000 listing trong 52,5 giây cho shadow và các checkpoint, tương đương 19,0 listing/giây. Journal listing chiếm 290.000 byte tuple. Replay sau COMPLETE mất khoảng 26 ms. Lượt thử trước cho 34,4 giây ở cùng quy mô và chỉ khác nhãn nhóm trong manifest, cho thấy wall-clock biến động trên runner dùng chung. 100 listing có finding mới và cả 1.000 listing được chọn, nên giảm lượt B dự kiến là 0%. Đây là một phép đo fanout bất lợi có ích. Từ `Ivory` gặp trigram `vor` trong event `Talvorn`, nên candidate có thể mở rộng dù full B không tạo finding tương ứng. Những con số này là đo cục bộ, không phải ngưỡng kiểm thử.

Scanner Track A dùng in-memory register và hoàn thành 1.441 lượt trong khoảng 84,2 giây trong một lần chạy, gồm đọc fixture và ghi evidence của vòng lặp, ngoại trừ bộ tổng hợp Python. Không dùng tốc độ này làm độ trễ PostgreSQL đầy đủ.
