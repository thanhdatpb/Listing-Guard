# Đo OCR và model embedding, ngày 2026-12-03

Đo trên image `ai-sidecar` ([ADR-081](adr/ADR-081-split-pane-workbench-and-hybrid-ai-sidecar.md)), máy dev amd64, container 3 GB, 2 luồng. **Mọi ảnh, chữ và cặp
listing đều tự tạo**; số đo không phải độ chính xác trên thiết kế hay listing thật. Cách chạy: [eval/ocr/README.md](../eval/ocr/README.md).

## OCR trên 30 ảnh thiết kế hư cấu

5 nhóm, mỗi nhóm 6 ảnh 1500×1500: một nhãn hư cấu của catalog DEMO và một cụm 2–4 từ. Phông: Anton, Bangers, Lobster, Pacifico, Permanent Marker. "Từ đúng":
từ đã vẽ có trong kết quả, bỏ qua hoa thường và dấu câu. Model `PP-OCRv5_mobile_det` + `en_PP-OCRv5_mobile_rec`.

| Nhóm | Từ đúng / từ vẽ (ảnh gửi 1500 px) | Nhãn tìm ra | Từ thừa | Gửi 1000 px | Gửi 640 px |
| --- | --- | --- | --- | --- | --- |
| chữ thẳng | 20 / 20 (100%) | 6 / 6 | 0 | 100% | 100% |
| chữ kiểu viết tay | 13 / 20 (65%) | 3 / 6 | 12 | 85% | 100% |
| chữ cong | 12 / 20 (60%) | 3 / 6 | 1 | 75% | 80% |
| chữ viền, loang, nhoè | **0 / 20 (0%)** | 0 / 6 | 4 | 0% | 0% |
| nền nhiều chi tiết | 11 / 20 (55%) | 0 / 6 | 4 | 95% | 95% |
| **tất cả** | **56 / 100 (56%)** | **12 / 30** | 21 | 71% (18 / 30 nhãn) | 75% (22 / 30 nhãn) |
| thời gian một ảnh: trung vị · p95 | 0,7 s · 2,7 s | | | 0,4 s · 2,2 s | 0,3 s · 1,3 s |

RAM đỉnh của container sau lượt 1500 px: 1,85 GiB; không lần nào bị OOM.

Kết luận từ số đo:

- **OCR không đủ để nói một thiết kế không có chữ.** Chữ viền bị loang không đọc được chữ nào; nhãn chỉ tìm ra 12/30 ở cỡ gốc. Panel phải giữ câu "không đọc được không có nghĩa
  là ảnh không có chữ" (ADR-082 §2).
- **Chữ lớn đọc tốt hơn khi ảnh được thu nhỏ.** Sidecar hôm nay dò dòng trên bản có cạnh dài tối đa 2048 px; cùng thiết kế gửi ở 640 px đọc được 75% thay vì 56%. **Chưa đổi
  sidecar**: bộ ảnh này không có chữ nhỏ, thứ có thể mất khi thu nhỏ. Đề xuất một PR riêng: thêm chữ nhỏ vào bộ đo, thử cạnh dò khoảng 960 px hoặc đọc hai cỡ rồi gộp.
- Từ thừa là dấu câu và mảnh chữ; chúng đi vào bộ quét trademark và có thể sinh phát hiện thừa. Chưa đo.

## `all-MiniLM-L6-v2` so với `bge-small-en-v1.5`

240 cặp hư cấu (ADR-082 đòi ≥ 200): 120 cặp cùng sản phẩm đăng lại với thay đổi nhỏ (đảo thứ tự, đổi màu, đổi từ đồng nghĩa, rút ngắn); 120 cặp khác, trong đó 60 cặp khó
(cùng loại sản phẩm và đối tượng, khác thiết kế). Đoạn văn `dedup-text-1` (title và tags).

| Model | AUC | Giống: trung bình / thấp nhất | Khác: trung bình / cao nhất | Ngưỡng 0,78: precision / recall / F1 | Ngưỡng tốt nhất trên chính bộ này: F1 |
| --- | --- | --- | --- | --- | --- |
| all-MiniLM-L6-v2 | 0,9990 | 0,924 / 0,786 | 0,609 / 0,841 | 0,88 / 1,00 / 0,93 | 0,825: 0,99 |
| bge-small-en-v1.5 (`5c38ec7c405ec4b44b94cc5a9bb96e735b38267a`) | 1,0000 | 0,953 / 0,909 | 0,747 / 0,874 | 0,67 / 1,00 / 0,80 | 0,909: 1,00 |

Trên ngưỡng 0,78, cặp khó bị nhận nhầm: MiniLM 17 / 60, bge 59 / 60.

- **Giữ `all-MiniLM-L6-v2`**: bge hơn không rõ (AUC 1,000 so với 0,999), cần một ngưỡng khác hẳn và nặng hơn. Điều kiện đổi của ADR-081 ("bge hơn rõ") không đạt.
- **Ngưỡng 78% quá rộng trên bộ này**: khoảng 0,825 tách tốt hơn. Ngưỡng chọn trên chính bộ đo nên lạc quan; giữ 78% là mặc định cấu hình cho tới khi đo trên cặp độc lập.
- Cặp tự tạo cùng khuôn câu; listing POD thật có thể khó hơn.

## Round-trip template hư cấu

`WorkspaceRoundtripSamplesTest` chạy `workspace roundtrip` trên 5 mẫu: 3 workbook Amazon `.xlsm` (cấu trúc của fixture trong repo: dòng settings, nhãn, tên trường) và
2 file Etsy `.csv` ([eval/roundtrip/](../eval/roundtrip/)). Báo cáo đầy đủ: `api/target/roundtrip-samples.md`.

| Mẫu | Ô đã so | Khác | Cùng số, ghi khác chữ | Macro |
| --- | --- | --- | --- | --- |
| amazon-shirts.xlsm (workbook và `.txt`) | 128 + 128 | 0 | 0 | giữ nguyên từng byte |
| amazon-codes.xlsm: mã số dài, số 0 đầu, chữ giống công thức, ngày, khoảng trắng, emoji | 80 + 80 | 0 | 1 + 1 | giữ nguyên từng byte |
| amazon-extra-column.xlsm | 68 + 68 | 0 | 0 | giữ nguyên từng byte |
| etsy-listings.csv: ô nhiều dòng, dấu phẩy, ngoặc kép | 40 | 0 | 1 | |
| etsy-tricky.csv: tiếng Việt, cột lạ, ô trống | 40 | 0 | 1 | |

"Cùng số, ghi khác chữ": giá ghi dạng `19.50` hay `10.00` được ghi lại thành `19.5`, `10`. **Mẫu hư cấu không chứng minh template thật đi qua được** (ADR-082).
File `.csv` ghi lại giữ nguyên chữ bắt đầu bằng `=`, `+`, `@` như file gốc: đây là công cụ so sánh trên file của chính người chạy, không phải file để mở trong bảng tính.

## Chỉ đọc chữ trong ảnh, cho máy 8 GB (2026-12-25)

Sidecar với `AI_SIDECAR_ENGINES=ocr` ([ADR-133](adr/ADR-133-reading-the-text-of-designs-on-an-8-gb-server.md)), 2 luồng, máy dev amd64 12 nhân đang chạy cả chương trình khác, ảnh tự tạo bằng
[ai-sidecar/measure.py](../ai-sidecar/measure.py), mỗi cỡ 10 lần.

| Trần RAM của container | RAM không trả lại được, đỉnh | Đỉnh của container (cả cache file) | 1500 px, 20 dòng: trung vị | 4000 px, 20 dòng: trung vị |
| --- | --- | --- | --- | --- |
| 4 GB | 1,45 GiB | 1,87 GiB | 5,9 s | 1,8 s |
| 2 GB, lần 1 | 1,51 GiB | 1,62 GiB | 2,3 s | 2,3 s |
| 2 GB, lần 2 | 1,59 GiB | 2,00 GiB (chạm trần, cache file được lấy lại) | 1,8 s | 1,8 s |
| 1,5 GB | bị OOM ở 4000 px | | 1,2 s | |

Ảnh lớn nhất sidecar nhận (25 megapixel, ở đây 5000 px) dưới trần 2 GB: 20 dòng trung vị 2,4 s; 80 dòng 1,58 GiB, trung vị 8 s, lâu nhất 20 s. Ảnh đầu tiên sau khi khởi động mất tới 9 s.

## Tìm trùng nội bộ: thời gian truy vấn và độ phủ của chỉ mục (2026-12-03)

Đo bằng `DuplicatePerformanceTest` (`LG_RUN_DUPLICATE_PERF=1`), PostgreSQL 16 cục bộ, **pgvector 0.6.0** (chưa có `hnsw.iterative_scan`, mã dùng `hnsw.ef_search = 1000`).
**Toàn bộ dữ liệu tự tạo**: 10.000 listing của client được đo cộng 20.000 listing của hai client khác (để bộ lọc client thật sự cắt kết quả của chỉ mục), vector 384 chiều
sinh theo cụm 10 (cosine khoảng 0,9 trong cụm, khoảng 0 giữa các cụm), không chạy model. Chỉ mục HNSW 59 MB cho 30.000 vector. Một lần đo, một máy: số này không phải cam kết.

| Người xem | p50 | p95 | lớn nhất |
| --- | --- | --- | --- |
| OWNER (thấy cả hai project) | 97,0 ms | 185,4 ms | 261,1 ms |
| SELLER (thấy một project) | 1,9 ms | 150,0 ms | 260,1 ms |

- Một lượt tìm của OWNER gửi **9 câu SQL**; ADR-082 §3.3 đặt trần 8, nên **chưa đạt** (test gated đang đỏ ở điều kiện này).
- Độ phủ so với quét chính xác (200 listing): **990 / 1000** láng giềng đúng (99,0%); 2 listing thiếu ít nhất một láng giềng. Với pgvector < 0,8 đây là giới hạn của `ef_search`; chưa đo trên 0,8.
- Chưa đo: 100.000 listing, nhiều người dùng đồng thời, pgvector 0.8, vector của model thật.
