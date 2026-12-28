# Quay lui catalog nhãn hiệu

Ghi nhận chế độ phục vụ và kiểm tra bản tốt trước đó còn được lưu. Với chế độ follow, lệnh quay lui thêm hàng ROLLBACK vào nhật ký. Chọn một trong hai lệnh dưới đây. `VERSION` là tên chính xác đã kiểm tra bằng `catalog list`.

```bash
docker compose -f docker-compose.prod.yml --profile prod --profile admin run --rm admin catalog list
docker compose -f docker-compose.prod.yml --profile prod --profile admin run --rm admin catalog rollback
docker compose -f docker-compose.prod.yml --profile prod --profile admin run --rm admin catalog rollback --to="$VERSION"
```

Đợi refresh và xác nhận bản phục vụ trên từng instance. Sync tiếp tục chuẩn bị ứng viên sau rollback và giữ nguyên activation. Chỉ dùng `admin catalog activate` sau khi người vận hành đối chiếu riêng bằng chứng nguồn và ứng viên.

Với chế độ ghim, giữ `TRADEMARK_FOLLOW_ACTIVATION=false`, đặt `TRADEMARK_CATALOG_VERSION` về tên bản tốt đã kiểm tra, rồi tạo lại service API theo cùng project Compose đang vận hành.

```bash
docker compose -f docker-compose.prod.yml --profile prod up -d --no-deps --force-recreate api
```

Quay lui chỉ đổi dữ liệu quét. Lịch sử audit đã lưu và các vòng duyệt vẫn được giữ. Project strict cần audit hiện hành trên snapshot sau quay lui. Hướng dẫn kiểm thử và xử lý khi chỉ từng có một activation nằm trong [tài liệu triển khai Oracle](../../deploy-oracle.md#8-keep-a-uspto-trademark-catalog-up-to-date-uspto-sync).
