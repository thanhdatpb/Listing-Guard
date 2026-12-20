# Ma trận kiểm thử chính sách xác minh

Các ca PostgreSQL dùng catalog và listing tổng hợp. Kiểm thử chính sách strict chạy cùng các kiểm thử legacy của Task 01.

| Ca | Kết quả cần giữ |
| --- | --- |
| RAN với catalog hợp lệ, không có phát hiện | Đủ xác minh, có thể xuất |
| RAN với phát hiện cần xem/cần sửa | Duy trì mức rủi ro cũ. Mở chặn nghiệp vụ chỉ có tác dụng khi đã xác minh đủ |
| NOT_CONFIGURED, NO_PLAN, WATCHLIST_ONLY, UNAVAILABLE, INCOMPLETE, NULL | Strict giữ lại mọi dòng. Kết quả LEGACY theo enum hiện hành |
| Chưa kiểm, proof cũ, override cũ còn khớp hash | Strict giữ lại |
| Catalog đổi sau preview hoặc catalog trống | Từ chối xác nhận cũ. Kiểm lại trên bản hiện hành |
| Nội dung, chữ in, ảnh, profile/template hoặc watchlist đổi | Bằng chứng cũ hết hiệu lực |
| Chuyển policy sau khi duyệt và quyền ghi cài đặt | Chặn lần xuất tới khi có xác minh mới. Seller và người ngoài project không chỉnh được policy |
| Thu hồi duyệt sau preview | Dừng xuất dù bằng chứng xác minh vẫn đủ |
| Duyệt/gửi duyệt có yêu cầu mở chặn khi thiếu xác minh | Không chuyển trạng thái |
| Dòng Amazon Custom xuất riêng | Phải kiểm phần chữ và payload Custom hiện hành |
| Family có cả dòng đủ và không đủ | File chỉ chứa tập dòng đủ điều kiện theo xác nhận cuối |
| Dòng gỡ hợp lệ | Giữ khâu xác nhận gỡ. Dòng gỡ trong family strict chỉ chứa SKU, thao tác gỡ và các cột template yêu cầu khi gỡ |
| Gate nghiệp vụ tắt, audit service tắt hoặc worker nền dừng | Yêu cầu xác minh strict vẫn giữ nguyên. Worker nền dừng sẽ giữ dòng dù lượt audit trước đã hoàn tất |

Các ca đặc tả hiện hành và các lớp hồi quy đã có giải thích các luồng sẵn sàng, duyệt lô, cập nhật ảnh, template và lịch sử. Chạy Maven verify để chạy backend, contract, frontend và các check cấu hình của repo. [Kiểm thử strict](../../../api/src/test/java/com/thanhdatpb/listingguard/api/workspace/audit/StrictTrademarkPublicationIntegrationTest.java)
