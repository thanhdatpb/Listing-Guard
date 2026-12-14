# Bảng SQL không còn được mã đọc (sau Prompt 0)

Tóm tắt 3 bảng còn lại trong cơ sở dữ liệu sau khi xoá Console (Prompt 0, PR #270-#273): ai tạo, câu hỏi số dòng, đề xuất xóa sau. Tất cả 3 bảng không còn được đọc bởi mã Java (tìm trong Java, SQL bản地说, Flyway và view — không chỉ tên Java).

| Bảng | Tạo bởi (commit) | Migration | Mục đích (lý do tạo) | Câu hỏi số dòng | Ghi chú |
| --- | --- | --- | --- | --- | --- |
| `console_home_guide` | Trần Thành Đạt, 2026-11-27, `27e957d5 feat: add role-based home and manager report` | `V56__console_home_guide.sql` | Một dòng = tài khoản này đã bỏ qua hướng dẫn bắt đầu nhanh của trang chủ Console. `account_id` khóa chính tham chiếu `account(id)`. | `SELECT count(*) FROM console_home_guide;` | Không mã đọc sau Prompt 0. |
| `console_phrase_mapping` | Trần Thành Đạt, 2026-11-26, `6e89c697 feat: add phrase screening console` | `V54__console_phrase_screening.sql` | Ánh xạ cột của mỗi người dùng + mỗi chữ kí header file (ADR-056): `account_id`, `phrase_header`, `volume_header`. Chỉ một bản kiểm thử còn xóa bảng này (`ConsolePhraseScreeningIntegrationTest`), mã sản xuất không đọc. | `SELECT count(*) FROM console_phrase_mapping;` | Cùng ý tưởng với tính năng "giữ ánh xạ cột" của /app (Step 2b), nhưng bảng này thuộc Console cũ. |
| `finding_feedback` | Tran Thanh Dat, 2026-10-27, `f302061e feat(db): add Flyway V1 schema with pgvector extension` | `V1__init_schema.sql` | Phản hồi của người dùng về kết quả tìm kiếm thương hiệu (`finding_id`, `decision`, `user_id`). ADR-034: không gì ghi hay đọc bảng này; V37 ghi nhận bảng của V1 không dùng và để nguyên. | `SELECT count(*) FROM finding_feedback;` | Không dùng từ V1. |

## Cách xác minh (chạy trên cơ sở dữ liệu kiểm thử, không phải dữ liệu thật)

```sql
SELECT count(*) FROM console_home_guide;
SELECT count(*) FROM console_phrase_mapping;
SELECT count(*) FROM finding_feedback;
```

Tìm toàn bộ chỗ đọc (không chỉ Java):

```bash
grep -R "console_home_guide\|console_phrase_mapping\|finding_feedback" --exclude-dir=target --exclude-dir=node_modules .
```

## Đề xuất

- Khong `DROP TABLE` trong gói Package A (quy tắc cứng).
- Ghi số dòng hiện tại vào bảng này trước khi entscheiden xóa sau.
- Nếu số dòng bằng 0 và mã vẫn không đọc sau hai bản release, mở PR riêng để `DROP TABLE` (Flyway migration xóa, ADR ghi lại), kèm kiểm thử rằng migration vẫn áp dụng trên cơ sở dữ liệu mới.
