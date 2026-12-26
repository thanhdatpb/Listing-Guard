# Chạy đánh giá catalog nhãn hiệu thật

> **Trạng thái hiện tại: NOT RUN.** Workspace này không có thông tin kết nối hoặc quyền được ủy quyền tới
> PostgreSQL chứa catalog USPTO thật. Bài test PostgreSQL chỉ dùng các hàng dữ liệu tự tạo; không được tính là
> bằng chứng với catalog thật. Không bật scorer nào dựa trên bài test đó.

Runbook này chạy evaluator có sẵn `RealCatalogEval`, không thay thế catalog thật bằng fixture. Nó chạy scanner
production hiện tại, `Step5Scorer` và các policy thử nghiệm H1/H2/H3 trên cùng ba bộ golden cùng danh sách
must-catch. Kết quả là báo cáo aggregate; không chứa listing, nhãn hiệu, serial, chủ sở hữu hay hàng catalog.
Không đưa báo cáo hoặc dữ liệu pilot vào Git.

## 1. Đóng gói trên máy phát triển

Trên Windows PowerShell, tại thư mục gốc checkout:

```powershell
.\mvnw.cmd -B -pl trademark-scanner -Peval-real package -DskipTests
$bundle = Join-Path $env:TEMP "eval-real.tgz"
tar.exe -C trademark-scanner\target -czf $bundle eval-real
scp $bundle <ssh-user>@<vps>:/tmp/eval-real.tgz
```

Gói `trademark-scanner\target\eval-real\` gồm công cụ, bộ golden và dependency jars; không gồm catalog USPTO
được tải về. Kiểm tra lệnh Maven thành công và gói tồn tại trước khi chuyển. Dùng kênh chuyển file đã được công ty
cho phép.

## 2. Cấp tài khoản PostgreSQL chỉ đọc (một lần)

Trên VPS có Compose stack và database catalog:

```bash
docker compose exec postgres sh -c 'psql -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB"'
```

Trong `psql`, tạo role không có quyền ghi. Lệnh `\password` hỏi mật khẩu mà không đưa mật khẩu vào câu SQL:

```sql
CREATE ROLE lg_eval LOGIN;
\password lg_eval
GRANT CONNECT ON DATABASE listingguard TO lg_eval;
GRANT USAGE ON SCHEMA public TO lg_eval;
GRANT SELECT ON TABLE trademark_catalog_version, trademark_entry TO lg_eval;
ALTER ROLE lg_eval SET default_transaction_read_only = on;
```

Thay `listingguard` bằng giá trị `POSTGRES_DB` nếu khác. Không cấp quyền ghi hoặc quyền mặc định trên các bảng
khác. `RealCatalogEval` kiểm tra quyền ghi trên `trademark_entry`, mở transaction read-only, và chỉ truy vấn
`trademark_catalog_version`/`trademark_entry`. Không có lệnh `INSERT`, `UPDATE`, `DELETE`, migration hay DDL
trong evaluator.

## 3. Chọn và ghi nhận phiên bản catalog tường minh

In các phiên bản có sẵn; không chọn phiên bản `demo`:

```bash
docker compose exec -T postgres sh -c \
  'psql -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB" -c "SELECT id, version FROM trademark_catalog_version ORDER BY id DESC"'
```

Chọn một giá trị `version` cụ thể theo quy trình vận hành, ghi lại cho báo cáo và dùng chính xác giá trị đó trong
`LG_EVAL_CATALOG_VERSION`. Evaluator **không còn tự chọn phiên bản mới nhất**. Nếu phiên bản không tồn tại hoặc
không có hàng, lượt chạy dừng và không tạo báo cáo.

## 4. Chạy trong container tách biệt, có giới hạn

Các lệnh sau chạy trên VPS bằng Bash. Tạo thư mục riêng tư và giải nén bundle; giữ báo cáo ngoài checkout:

```bash
set -eu
umask 077
WORK=$(mktemp -d /tmp/lg-eval.XXXXXX)
mkdir -m 700 "$WORK/eval-real" "$WORK/output"
tar -C "$WORK" -xzf /tmp/eval-real.tgz

POSTGRES_CID=$(docker compose ps -q postgres)
API_CID=$(docker compose ps -q api)
test -n "$POSTGRES_CID" && test -n "$API_CID"
API_IMAGE=$(docker inspect "$API_CID" --format '{{.Config.Image}}')
NETWORK=$(docker inspect "$POSTGRES_CID" \
  --format '{{range $name, $network := .NetworkSettings.Networks}}{{println $name}}{{end}}' | head -n 1)
DB_NAME=$(docker compose exec -T postgres sh -c 'printf "%s" "$POSTGRES_DB"')

export LG_EVAL_DB_URL="jdbc:postgresql://postgres:5432/$DB_NAME"
export LG_EVAL_DB_USER=lg_eval
export LG_EVAL_CATALOG_VERSION='<exact-version-selected-above>'
export LG_EVAL_MAX_ENTRIES=4000000
read -r -s -p 'Password for lg_eval: ' LG_EVAL_DB_PASSWORD
printf '\n'
export LG_EVAL_DB_PASSWORD
```

Chạy JVM riêng với filesystem read-only, giới hạn heap 4 GiB, tối đa 2 CPU và giới hạn 6 GiB cho container:

```bash
docker run --rm --init \
  --read-only --network "$NETWORK" \
  --memory=6g --memory-swap=6g --cpus=2 \
  --tmpfs /tmp:rw,noexec,nosuid,size=64m \
  --user "$(id -u):$(id -g)" \
  -v "$WORK/eval-real:/opt/eval-real:ro" \
  -v "$WORK/output:/output:rw" \
  -e LG_EVAL_DB_URL -e LG_EVAL_DB_USER -e LG_EVAL_DB_PASSWORD \
  -e LG_EVAL_CATALOG_VERSION -e LG_EVAL_MAX_ENTRIES \
  --entrypoint java "$API_IMAGE" \
  -Xms512m -Xmx4g -XX:ActiveProcessorCount=2 \
  -Dmatching.hybrid.mode=off \
  -cp '/opt/eval-real/*' \
  com.thanhdatpb.listingguard.trademark.evalreal.RealCatalogEval \
  /output/real-catalog-aggregate.md
```

Giới hạn mặc định là 4.000.000 hàng; evaluator đếm trước và dừng trước khi xây index nếu vượt giới hạn. Từng câu
truy vấn có `statement_timeout` 15 phút; transaction dùng `REPEATABLE READ` để fingerprint và kết quả ứng với
cùng snapshot. Nếu catalog vượt giới hạn, **không tăng giới hạn theo phỏng đoán**: đo bộ nhớ khả dụng và dùng
máy/container đánh giá riêng có giới hạn phù hợp, rồi mới đặt một ngưỡng tường minh cao hơn. Dung lượng heap,
thời gian chạy trên catalog thật và tải đọc trên PostgreSQL chưa được đo trong workspace này.

## 5. Kiểm tra, chuyển và xóa báo cáo

`$WORK/output/real-catalog-aggregate.md` có:

- tên phiên bản, số hàng và SHA-256 nội dung catalog đã đọc;
- fingerprint SHA-256 của mỗi bộ dữ liệu synthetic, ruleset và snapshot thực thể;
- ma trận 3 nhãn (cột dự đoán bổ sung `UNKNOWN`), mẫu số và metric từng scorer;
- số lượng theo loại sản phẩm và `case_type`, cùng số old-correct/new-wrong và must-catch;
- quyết định song song của `Step5`, `H1`, `H2`, `H3`; cờ release-eligible luôn là false.

Fingerprint catalog được tính trên các cột sử dụng trong đánh giá, theo thứ tự hàng ổn định. Báo cáo không in
giá trị các cột đó. Kiểm tra báo cáo tại chỗ, chuyển báo cáo aggregate qua kênh nội bộ được duyệt và không chép vào
repository:

```bash
test -s "$WORK/output/real-catalog-aggregate.md"
less "$WORK/output/real-catalog-aggregate.md"
```

Sau khi chuyển xong:

```bash
unset LG_EVAL_DB_PASSWORD
rm -rf -- "$WORK"
rm -f -- /tmp/eval-real.tgz
```

Chỉ xóa đúng thư mục `$WORK` do lệnh `mktemp` vừa tạo. Không lưu lại input catalog, query dump hoặc log chứa
listing/catalog row. Báo cáo là bằng chứng thực tế chỉ khi chứa fingerprint catalog hợp lệ, phiên bản được chọn
tường minh, và operator xác nhận kết nối đúng database được ủy quyền.

## 6. Các giới hạn cần ghi cùng kết quả

- Catalog production hiện lưu mark, status, Nice classes, drawing/register và metadata nguồn; evaluator không có
  goods text hoặc owner evidence. `Step5Scorer` vì vậy không được hưởng goods-text relatedness hay known-enforcer
  signal. `EXPIRED`/`CANCELLED` được ánh xạ thành DEAD.
- `H3` chỉ dùng finding HIGH của scanner cũ cùng loại thực thể trong snapshot đóng gói hoặc sports rule cũ; mark
  catalog không phân loại không đủ điều kiện H3.
- Đây là ba golden synthetic được chạy với catalog thật, không phải mẫu ngẫu nhiên listing thật. Không suy diễn
  prevalence hoặc dùng một accuracy gộp để thay release gate.
- Bài test `RealCatalogEvalTest` chạy PostgreSQL với bốn mark bịa đặt để kiểm thử quy trình; kết quả đó không phải
  “golden benchmark against a real catalog”.

## 7. Đo ruleset đang phục vụ (ADR-130)

`ServedRulesetEval` chạy **ruleset đang phục vụ** (không phải `Step5Scorer`) trên ba bộ golden, must-catch và hai
bộ held-out, mỗi hàng được kiểm như server kiểm một listing đã lưu: trường của listing với Nice Class của sản phẩm
nói trong title, chữ in trên sản phẩm như chữ đọc trên ảnh. Kết quả chỉ có tổng: mức theo nhãn, số phát hiện mỗi
listing, p50 và p95 thời gian, số dạng từ gửi sang khớp mờ. Không in nhãn hiệu, serial hay chủ sở hữu; bộ held-out
chỉ có tổng.

Trên máy phát triển có Docker, một lệnh làm tất cả (PostgreSQL tạm có giới hạn bộ nhớ, import bằng job
`trademark-import`, xóa container khi xong):

```bash
scripts/measure-trademark.sh --catalog=catalogs/raw/hf-uspto-2026-10.jsonl --report=target/measure/report.md
```

Trên VPS, dùng lại gói ở mục 1 (đã gồm `ServedRulesetEval`) và role `lg_eval` của mục 2, thêm quyền đọc danh sách
từ của giảm nhiễu và số đếm từ của catalog (ADR-134, V118):

```sql
GRANT SELECT ON TABLE common_english_words, trademark_catalog_word_count, trademark_catalog_word TO lg_eval;
```

Số đếm từ có khi catalog được nhập hay kích hoạt từ bản ứng dụng này; bản catalog nhập trước đó thì chạy
`trademark-setup.sh words` (hoặc job `admin catalog word-counts` rồi khởi động lại api). Thiếu số đếm thì lượt đo vẫn chạy, nhưng không từ nào là "thường" vì catalog.

Chạy lệnh `docker run` ở mục 4 với class
`com.thanhdatpb.listingguard.trademark.evalreal.ServedRulesetEval`, thêm `-e LG_EVAL_TIMED` (số listing đo từng cái,
mặc định 100) và nếu cần `-e LG_EVAL_THROUGHPUT=1000`. Muốn đo ruleset khác, thêm
`-e LG_EVAL_RULESET=rulesets/<file>.yaml`. Máy chủ nhớ kết quả tìm gần giống (ADR-131); `-e LG_EVAL_CACHE=false` đo không có
bộ nhớ đó.

## 8. Đo các listing đã lưu trên máy chủ (ADR-137)

`scripts/vps/measure-listings.sh` đếm các listing đang lưu trên máy chủ theo kết quả của lượt kiểm đã lưu. Nó không kiểm lại listing nào, không cần
catalog hay gói evaluator, chỉ cần postgres đang chạy. Sau khi cập nhật ứng dụng (`lg-update.sh main`):

```bash
cd ~/listing-guard
scripts/vps/measure-listings.sh
```

Nó in cho tất cả, rồi riêng Etsy và Amazon:

- số listing, số đã kiểm đủ theo ba mức, số chưa kiểm xong và chưa kiểm lần nào;
- hai phần của lượt kiểm: "Kiểm nhãn hiệu" và "Trường thiếu và quy tắc sàn";
- (riêng từng sàn) số listing theo từng quy tắc đang giữ chúng ở "Cần sửa ngay" hay "Nên xem";
- (riêng từng sàn) kiểm nhãn hiệu giữ listing ở đâu: chỉ title/tags, chỉ mô tả/gạch đầu dòng, chỉ chữ in, chỉ chỗ khác, hay hơn một chỗ (ADR-144).

Cuối cùng là số listing đã kiểm đủ theo ruleset và catalog của lượt kiểm ("kiểm ngay khi lưu": lượt kiểm lúc bấm Lưu không ghi ruleset). Định nghĩa
giống khối "Chất lượng kiểm": listing đã xóa hoặc ngừng bán không được đếm; listing đã đổi sau lượt kiểm, hay lượt kiểm nhãn hiệu chưa chạy hết, là
"chưa kiểm xong".

Kết quả không có title, SKU, nhãn hiệu, tên shop hay tên khách. Script chạy một transaction: tạo tạm vai trò `lg_measure_tmp` (không đăng nhập được)
chỉ có quyền đọc các cột cần đếm, chuyển sang vai trò đó và chế độ chỉ đọc, rồi ROLLBACK. Database không đổi và bản dump không có vai trò mới. Cả lượt
đo dừng sau tối đa 5 phút (mỗi câu truy vấn 4 phút).

Muốn so sánh trước và sau khi đổi ruleset, giữ lại kết quả: `scripts/vps/measure-listings.sh > ~/measure-$(date +%F).txt`. Ruleset mới chỉ hiện trong
số sau khi listing được kiểm lại; lượt kiểm nền (ADR-061) tự kiểm lại khi ruleset đổi.
