# Cập nhật catalog hằng tuần

Thực hiện tại thư mục repo trên VPS với người vận hành được cấp quyền. Kiểm tra ảnh API và job đang cùng version, dung lượng đĩa và đợt nguồn được phê duyệt. Đặt các tệp daily đã xác minh trong `catalogs/raw/uspto-inbox/daily/`. Dùng [hướng dẫn nguồn ngoại tuyến](../../deploy-oracle.md#8-keep-a-uspto-trademark-catalog-up-to-date-uspto-sync) cho lần nạp backfile đầu tiên. Chuẩn bị manifest đã đối chiếu theo [cổng độ phủ nguồn](source-coverage-gate.md). Ghi nhận bản đang phục vụ ở **Quản trị → Dữ liệu trademark** trước khi bắt đầu.

```bash
./deploy/oracle/uspto-sync.sh --input-dir=uspto-inbox/daily --dry-run
./deploy/oracle/uspto-sync.sh --input-dir=uspto-inbox/daily --no-activate
docker compose -f docker-compose.prod.yml --profile prod --profile admin run --rm admin catalog list
ls -t logs/uspto-sync/ | head -3
```

Đối chiếu danh sách tệp đã biết với lịch xuất bản upstream, checksum, kết quả chuyển đổi `COMPLETE`, lỗi record/status và số dòng đã nạp. Tập tệp đã giao và manifest do operator cung cấp không đủ để xác minh với USPTO. Đối chiếu bằng chứng nguồn độc lập trước khi đề nghị kích hoạt. Job sync giữ catalog đang phục vụ trong suốt quá trình.

Với chế độ follow đã được phê duyệt, thay `VERSION` bằng tên bản đầy đủ từ `catalog list` sau khi rà xong.

```bash
docker compose -f docker-compose.prod.yml --profile prod --profile admin run --rm admin catalog activate "$VERSION"
```

Với chế độ ghim, một đợt nhập giữ nguyên pin. Việc chuyển bản là thao tác cấu hình được duyệt riêng. Xác nhận runtime trên từng instance, so dữ liệu đọc được trong [runbook VPS](../trademark-readiness/05-vps-verification-runbook.md), sau đó theo [quy trình kiểm chứng audit](re-audit-verification.md).

Xem [trạng thái checkpoint và điều phối](auto-sync-recovery.md) để đọc tiến độ đồng bộ và biết khi nào nên chạy lại.
