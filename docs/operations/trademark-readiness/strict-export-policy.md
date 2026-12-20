# Chính sách xác minh nhãn hiệu trước khi xuất

`trademark.verification` có hai giá trị `LEGACY` và `REQUIRE_COMPLETE_CATALOG`. Project chưa đặt giá trị dùng LEGACY. Chính sách áp dụng theo tài khoản bán hàng thực tế của listing. Quyền quản lý project hiện có điều khiển việc chỉnh chính sách.

| Điều kiện | LEGACY | REQUIRE_COMPLETE_CATALOG |
| --- | --- | --- |
| Audit hiện hành, catalog hợp lệ, kiểm đủ và không có lỗi bắt buộc | Qua | Qua |
| Kết quả đủ, có phát hiện cần sửa ngay | Theo gate và quyền mở chặn hiện có | Theo cùng gate và quyền mở chặn, sau khi thỏa xác minh |
| Không có catalog, không có gói kiểm, chỉ có watchlist | Theo quy tắc cũ và phát hiện hiện có | Chặn |
| Chưa có audit, audit đang chờ/chạy, lỗi, chưa hoàn tất hoặc thiếu lý do lịch sử | Theo quy tắc cũ | Chặn |
| Catalog, watchlist, profile, nội dung, mapping hoặc ảnh đã đổi | Theo quy tắc cũ | Chặn khi bằng chứng đã cũ |
| Bật override trước khi chuyển chính sách | Có thể mở chặn theo quy tắc cũ | Chỉ có thể mở chặn lỗi nghiệp vụ khi đã xác minh đủ |

Chặn bắt buộc áp dụng kể cả khi cờ chặn lỗi nghiệp vụ tắt. Bảng trạng thái xác minh độc lập với các mức Cần sửa ngay, Nên xem và Ổn. Ảnh chưa đọc hết trong phạm vi kiểm tra ảnh cần hoàn tất OCR. Nội dung Amazon Custom được so theo dữ liệu xuất hiện hành, quét cùng catalog và watchlist. Bộ kiểm tra lưu dấu xác minh, không chép nội dung listing vào nhật ký vận hành.

Cùng một verdict áp dụng cho sẵn sàng, gửi và duyệt, duyệt lô, preview và xuất file cuối, clipboard, Amazon Custom, xuất theo bộ và xuất lại. Xuất xử lý riêng các dòng đủ điều kiện. Dòng đang bị chặn vẫn có thể sửa, xem kết quả hoặc yêu cầu kiểm lại. Các báo cáo chỉ đọc và xử lý gỡ listing giữ luồng riêng.

Catalog kỹ thuật hợp lệ cần snapshot đang phục vụ, có metadata nguồn và có entry live dùng được. Bằng chứng này xác nhận catalog có thể dùng để quét. Người vận hành vẫn phải xác minh provenance, độ đầy đủ và phạm vi dữ liệu trước pilot. Workbooks Excel giữ cấu trúc template nên dùng template nguồn sạch đã kiểm tra, gồm các sheet phụ. Project strict ẩn và chặn tải workbook nhập nguyên gốc qua hai màn hình template vì file gốc có thể còn listing chưa kiểm. Bản sao lưu dành cho quản trị nằm ngoài luồng phát hành workspace.

[ADR](../../adr/ADR-106-complete-trademark-verification-for-publication.md) · [Rollout](strict-export-rollout.md)

Approval hiện hành vẫn gắn với hash listing. Payload Custom thay đổi phải kiểm lại trước khi xuất, kể cả khi approval của listing gốc vẫn còn. Chính sách xác minh không thay đổi quy cách duyệt của từng tài khoản.

Trong project strict, thao tác rút về bản nháp thu hồi approval hiện hành của các dòng liên quan. Gửi và duyệt lại trước khi xuất. Lịch sử duyệt vẫn hiển thị quyết định cũ.
