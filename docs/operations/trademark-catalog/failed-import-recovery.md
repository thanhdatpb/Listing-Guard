# Xử lý khi import hoặc sync lỗi

1. Ghi mốc UTC, ID run, mã trạng thái và phiên bản đang phục vụ. Đối chiếu **Lần đồng bộ lỗi hoặc bị giữ gần nhất** với lịch sử activation. Lượt import có transaction riêng, lỗi trước commit sẽ rollback metadata và entries.
2. Kiểm tra log của lượt gần nhất tại VPS. Kiểm tra trạng thái file, đủ ngày xuất bản, checksum, dung lượng đĩa và tương thích ruleset. Metadata tồn tại sau trạng thái IMPORTED có thể là ứng viên đang chờ xác nhận.
3. Nếu run bị giữ vì mã USPTO chưa ánh xạ, xác minh mã và bổ sung vào bản status map mới theo ADR-009. Báo cáo chuyển đổi được giữ, catalog ứng viên chưa được nạp. Khắc phục nguyên nhân, rồi chạy lại đường nhập cũ với `--no-activate`. File đã xác minh trong store được tái sử dụng. Lượt sync bị ngắt khi RUNNING được đánh dấu FAILED khi lần chạy sau giữ khóa. Xác minh bằng báo cáo tổng hợp trước khi kích hoạt.
4. Nếu màn hình báo runtime lệch activation, so bản được phục vụ ở từng instance. Nếu hàng cuối sai, dùng [quay lui được hỗ trợ](catalog-rollback.md). Nếu worker audit dừng, khôi phục dịch vụ rồi kiểm tra lại job và các dòng còn thiếu audit.

```bash
ls -t logs/uspto-sync/ | head -3
./deploy/oracle/uspto-sync.sh --input-dir=uspto-inbox/daily --no-activate
docker compose -f docker-compose.prod.yml --profile prod --profile admin run --rm admin catalog list
scripts/vps/trademark-readiness.sh --compose --json
```

Khi chia sẻ bằng chứng, gửi báo cáo tổng hợp đã kiểm tra theo [runbook VPS](../trademark-readiness/05-vps-verification-runbook.md). Chỉ giữ mã trạng thái và dữ liệu tổng hợp trong ticket.

Xem [vòng đời checkpoint](auto-sync-recovery.md) để xác định lượt trước dừng ở download, conversion hay import.
