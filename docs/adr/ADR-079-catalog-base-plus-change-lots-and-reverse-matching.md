# ADR-079 — Catalog nền + lô thay đổi và đối chiếu ngược

- Trạng thái: **Đã duyệt có điều kiện: chờ khoá ODP của công ty.** Viết ngày 2026-12-02; người duy trì quyết các câu hỏi mở cùng ngày (mục "Đã quyết (2026-12-02)").
  **Chưa có mã, chưa có migration.** Mọi tên bảng và cột dưới đây là thiết kế, chưa phải DDL. Điều kiện: lệnh `odp-check` của TM-READY chạy xanh bằng khoá thật (mục "Điều kiện để bắt đầu").
- Liên quan:
  - ADR-009 (catalog trademark, job `uspto-sync`, `tsdr-status`), ADR-010 (khoá phân tích, tái lập), ADR-030 (nguồn Hugging Face),
    ADR-035 (rà định kỳ, luật "rủi ro mới"), ADR-061 (rà nền), ADR-063 (cổng xuất), ADR-065 (ngân sách UI), ADR-067 (hồ sơ rule theo project),
    ADR-077 (cảnh báo theo project; **ADR này cấp tín hiệu "nhãn vừa được cấp" cho ADR-077**), ADR-078 (dành cho PR1b).
  - **Chạm** ADR-035 (mục 8 "Chỗ phá vỡ ADR-035"), `AuditContexts`/`AuditTriggers`/`ListingAuditor` của ADR-061 và dấu vân tay của ADR-010.
- Phạm vi:
  - nguồn dữ liệu và "cổng nguồn", nguồn thay đổi từ USPTO theo lô, catalog phục vụ = nền + lô, chỉ mục cụm từ của listing, đối chiếu ngược, chế độ bóng, lịch đồng bộ;
  - **không** đổi `/api/v1`, SDK, MCP, ruleset (YAML và hash), thuật toán chấm của `trademark-scanner`, luật "rủi ro mới" của ADR-035 (chỉ đổi cách **tra** nhãn "đã biết");
  - migration dự kiến **V74** (chưa lấy: kiểm lại khi viết mã).
- Số:
  - **ADR-079** là số trống tiếp theo: `origin/main` (`eb9c269d`) có đến ADR-077 (file `ADR-077-project-trademark-alerts.md`); các nhánh `origin/*` không có ADR-078 trở lên (quét 2026-12-02).
  - ADR-077/V72 và ADR-078/V73 đã được giữ cho cảnh báo theo project và PR1b.
- Khảo sát nền của ADR này: `E:\lg-scratch\CAT-D-KHAO-SAT.md` (ngoài repo). Các số "đo" dưới đây lấy từ đó; số "ước lượng" có nói rõ cách tính.

## Bối cảnh

**Mục tiêu:** một nhãn **đã được cấp** (REGISTERED) mới của USPTO chạm listing đang bán phải được phát hiện **trong ngày**, mà không dựng lại cả catalog
và không rà lại mọi listing.

**Hôm nay một lần cập nhật = một version đủ ~1 triệu mục và một lần rà lại toàn bộ.**
- `uspto-sync` chuyển đổi toàn bộ backfile + mọi file ngày thành **một version mới** (dựng lại cả version; import 1.040.779 mục mất 4 phút 53 giây, `trademark_entry` 292 MB; ADR-030).
- Version đổi thì khoá ngữ cảnh rà nền đổi (`AuditContexts.key()`), `AuditTriggers.checkDrift` xếp một lượt `CATALOG` cho **mọi tài khoản**, và `ListingAuditor.audit` không bỏ qua listing nào
  (analysisVersion đổi). Số đo: ~42 listing/giây một luồng, chỉ phần tính, không có PostgreSQL (`docs/deploy-readiness.md`); ước lượng 10.000 listing ≈ 4 phút (chỉ tính) đến ≈ 8-20 phút (có DB), mỗi
  listing một đơn vị quota.
- Vì vậy tần suất thực tế là **một version mỗi ngày là tối đa**, và nhãn được cấp hôm nay chỉ vào catalog khi lượt dựng chạy xong. Chạy 4 lần/ngày theo cách này = 4 lần dựng + 4 lần rà toàn bộ.

**Thay đổi thật nhỏ so với catalog.** Đo trên dữ liệu thật của Hugging Face (build 2026-11-02, dữ liệu đến 2026-10-31; 8 class POD, chỉ nhãn có chữ):
- đơn **vừa được cấp** trong tháng 10/2026: **11.121** (2026: 8.144 đến 14.058 mỗi tháng), dồn vào **thứ Ba** (2,4k-4,8k mỗi thứ Ba); ≈ **98 %** xuất hiện trong chính file ngày của ngày cấp (độ trễ 0 ngày);
- đơn REGISTERED **hết hiệu lực** trong tháng: **5.116** (≈ 5.000 mỗi tháng);
- cộng lại ≈ 16.000 thay đổi mỗi tháng trên một version nền ≈ 850.000 mục (chỉ REGISTERED, 8 class), tức **≈ 2 % mỗi tháng**. Với 10 class (thêm 9 và 26) khoảng +44 % (ước lượng theo số đơn).

→ Rà lại 100 % listing để tìm tác động của ≈ 500 nhãn mới mỗi ngày là lãng phí. Cách đúng là đảo chiều: **với mỗi nhãn mới, tìm listing có thể chạm nó**.

**Hai điều chưa biết, và ADR này không giấu:**
1. **Repo chưa từng đọc một file ngày thật của USPTO** (ADR-009, ADR-030). TM-1 (2026-12-02) cho thấy **tải file ngày không đăng nhập bị chặn** (mục "Nguồn dữ liệu"); cần khoá ODP của công ty. Bằng chứng "file ngày chứa đơn cũ đổi trạng thái và đơn vừa cấp" hiện là: tài liệu USPTO mà ADR-009 trích, và dữ liệu HF
   (2.186.854 đơn nộp trước 2025-12-31 có dòng mới nhất từ file ngày; 393.588 đơn đăng ký trong 2026 đều từ file ngày). **Phải đọc được một file ngày thật bằng khoá trước khi viết mã đối chiếu ngược** (xem "Điều kiện để bắt đầu").
2. **Số liệu dung lượng và thời gian của chỉ mục cụm từ và truy vấn ngược chưa đo.** Số trong ADR là ước lượng và được đánh dấu.

## Quyết định (tóm tắt)

0. **Nguồn dữ liệu** đi qua một "cổng nguồn" (`DailyChangeSource`): chính là file ngày Trademark Applications XML qua API ODP (khoá của công ty), nền là Hugging Face hằng tháng, có nguồn dự phòng; mọi nguồn xuất cùng định dạng lô (mục "Nguồn dữ liệu").
1. Catalog phục vụ = **nền bất biến** (như hôm nay, nhưng dựng lại **hằng tháng**; nền chỉ gồm nhãn REGISTERED) + **các lô thay đổi có số thứ tự** do job đồng bộ ghi **mỗi ngày một lần** (cộng một lần thử lại). Phiên bản ghi trong dấu vân tay và kết quả là **`nền@N`**. Chỉ client đã bật (`catalog_delta_client` khác `OFF`) được phục vụ `nền@N`; `/api/v1` công khai giữ nguyên.
2. Lô chỉ có ba loại thay đổi của nhãn **đã cấp**: **GRANTED** (vừa được cấp), **ENDED** (hết hiệu lực), **RECLASSED** (đổi class). Nhãn **đang chờ** không tạo thay đổi khi cờ `include-pending` tắt (mặc định tắt). Phạm vi: **10 class** [9, 14, 16, 18, 20, 21, 24, 25, 26, 28].
3. Bảng **chủ đơn theo số đơn** (`source_id`), chỉ để hiển thị và gom nhóm, chỉ lưu cho đơn REGISTERED trong phạm vi; không tham gia so khớp và không vào dấu vân tay.
4. **Chỉ mục cụm từ** của listing, dạng **từ điển**: bảng cụm (mỗi cụm một hàng theo client) + bảng liên kết (cụm, listing, trường). Cụm 1-3 token trong đúng `scan_fields`, chuẩn hoá bằng **chính** `TextNormalizer`, cập nhật khi lưu hoặc nhập listing, có chỉ mục trigram trên bảng cụm.
5. **Đối chiếu ngược:** mỗi nhãn của lô tìm **ứng viên** bằng phép bằng (EXACT/PHRASE) và trigram với **cùng** `candidate_threshold` (FUZZY), rồi **chạy scanner đầy đủ** trên ứng viên. Scanner là nguồn sự thật duy nhất; chỉ mục chỉ để thu hẹp.
6. `AuditContexts` khoá theo **nền**; lô không làm đổi khoá. Listing không trúng chỉ được ghi **"đã xét đến lô N"**, không rà lại.
7. **Chế độ bóng** hằng tuần (giữ nguyên) so rà toàn bộ với kết quả của đối chiếu ngược; chỉ bật cho một client sau **2 tuần liên tiếp không lệch**, và **admin bấm** để chuyển sang bật thật.
8. Cờ tắt = quay về dựng toàn phần như hôm nay, không mất dữ liệu.

## Điều kiện để bắt đầu (không phải mã)

- **TM-1 (kết quả tầng 1, 2026-12-02: bị chặn khi không đăng nhập).** Còn phải làm khi có khoá: đọc một file ngày thật của ODP và xác nhận (i) có `transaction-date`, `status-date`, `registration-date` và `case-file-owners/.../party-name`; (ii) file của một thứ Ba chứa các đơn vừa cấp và
  **được công bố lúc nào** (quyết định giờ chạy, mục 11); (iii) tên file; (iv) mã trạng thái thật so với bản đồ 2005 (`uspto-status-map-2026-11.yaml` thiếu 22 mã của bảng 2023, ADR-030); (v) một đơn có lặp trong
  một file không; (vi) ODP giữ file ngày cũ bao lâu (để lô đầu của nền mới bù được khoảng trễ của nền Hugging Face, mục 3.1). Nếu (i) hoặc (ii) sai, các mục 2 và 3 dưới đây phải sửa trước khi code.
- **Cổng bắt đầu viết mã đối chiếu ngược:** lệnh `odp-check` của TM-READY chạy **xanh** bằng khoá thật, tức đọc được một file ngày thật. **Không viết mã đối chiếu ngược trước đó** (quyết định 1).
- **Không có khoá ODP thì ADR này không thể đạt "trong ngày" bằng nguồn chính.** Nền từ Hugging Face chỉ cập nhật hằng tháng (ADR-030); các nguồn dự phòng (mục "Nguồn dữ liệu") chưa được khảo sát sâu.

## Nguồn dữ liệu

**Chính.** File ngày **Trademark Applications XML** (sản phẩm TRTDXFAP của ODP) qua **API ODP**, bằng khoá xin từ **tài khoản USPTO.gov đã xác minh sẵn của công ty** (người nộp đơn trademark của HappyC).
**Không ai phải làm ID.me riêng cho hệ thống.** Khoá lấy từ biến môi trường hoặc kho bí mật, **không** ghi vào cấu hình, log, báo cáo lô hay ngoại lệ.

**Nền.** Hugging Face hằng tháng (ADR-030): không cần khoá, trễ khoảng 30 ngày (nền build 2026-11-02 có dữ liệu đến 2026-10-31).

**Dự phòng, chỉ khi công ty không có tài khoản đã xác minh (chưa khảo sát sâu):**
1. **Tải tay** file ngày vào một thư mục, đọc bằng `--input-dir` (đường đọc file có sẵn của bộ chuyển đổi).
2. **Feed của bên thứ ba** lấy từ file ngày USPTO, **chỉ khi** lọc được theo loại sự kiện và class **trước khi tính tiền** (nếu không, trả tiền cho cả dữ liệu ngoài phạm vi).
3. **Trademark Official Gazette (TMOG) thứ Ba.**

**Kết quả TM-1 (2026-12-02, báo cáo ngoài repo `E:\lg-scratch\TM-1-BAO-CAO.md`):**
- Từ **2026-06-18**, cổng ODP bắt đăng nhập tài khoản USPTO.gov có MFA mới vào trang dataset; API liệt kê file (`/api/v1/datasets/products/...`) trả **HTTP 401** khi không có khoá. Câu "tải không cần khoá" trong tài liệu API đã lỗi thời so với hành vi cổng.
- Vì bị chặn nên chưa biết: tên file, giờ công bố, dung lượng, DTD thật, mã trạng thái xuất hiện thật.

**Giới hạn ODP** (tài liệu công khai `api-rate-limits.md`, `getting-started.md`) mà thiết kế phải tôn trọng:

| Giới hạn | Hệ quả cho thiết kế |
|---|---|
| Link tải đã ký **hết hạn sau 5 giây** | Client bám theo chuyển hướng **ngay**, không lưu link |
| **5 file mỗi 10 giây** từ một IP | Tải tuần tự, có nhịp; lô đầu của nền mới (nhiều file) giãn theo giới hạn này |
| **20 lần tải mỗi năm cho cùng một file và cùng khoá** | Không tải lại file đã `STORED` (đã là thiết kế: `file_sha256`, mục 3.1); lượt thử lại không tải lại |
| **Một lệnh tại một thời điểm mỗi khoá** | Job tuần tự; `TrademarkCatalogLock` đã chặn chạy song song |
| Khoá **có thể bị xoá sau 90 ngày không dùng** (tài liệu còn một câu khác ghi "một năm") | Job chạy mỗi ngày nên dùng khoá thường xuyên; có kiểm tra `odp-check` |
| File XML có giới hạn tải "cao hơn nhiều" (**chưa có số**) | Chưa đo; mở (mục "Chưa quyết (còn mở)") |

**Cổng nguồn (đề xuất).** Interface **`DailyChangeSource`** với bốn bản cài:

| Bản cài | Vai trò | Trạng thái |
|---|---|---|
| `OdpApiSource` | **Chính**: liệt kê và tải file ngày qua API ODP bằng khoá | làm khi có khoá |
| `ManualDirSource` | Dự phòng 1: đọc file ngày trong thư mục (`--input-dir`) | làm cùng `OdpApiSource` (dùng chung đường đọc file) |
| `ThirdPartyFeedSource` | Dự phòng 2: feed của bên thứ ba | **chưa làm**, chưa khảo sát |
| `TmogSource` | Dự phòng 3: Official Gazette thứ Ba | **chưa làm**, chưa khảo sát |

- **Mọi nguồn xuất cùng một định dạng lô:** mỗi bản ghi có `kind` (**GRANTED / ENDED / RECLASSED**), số đơn, số đăng ký, nhãn (chữ), class, ngày (ngày cấp hoặc ngày sự kiện), chủ đơn. Mục 2.2 và 3.2 là nơi định nghĩa các mục lô; nguồn chỉ cấp **đầu vào** cho chúng.
  Với nguồn dựa trên file ngày (`OdpApiSource`, `ManualDirSource`), một bộ dựng dùng chung (mục 3.1: `UsptoXmlReader` cộng phép so trạng thái cũ và mới ở 3.2) sinh `kind`; với nguồn đã có sẵn loại sự kiện (feed, TMOG) thì map thẳng. Phần phía sau cổng (lô, lớp phủ, đối chiếu ngược) **không biết** nguồn là gì.
- **Mỗi lô ghi nguồn đã dùng** (`catalog_lot.source`, `catalog_lot_file.source`: `ODP_API`, `MANUAL_DIR`, `THIRD_PARTY`, `TMOG`), để kết quả tái lập được và để so lệch theo nguồn.
- **Chọn nguồn bằng cấu hình, đổi tay:** `listing-guard.trademark.delta.source` (mặc định `odp-api`). **Không** tự chuyển nguồn khi một nguồn lỗi: lỗi thì dừng và báo.
- **Nguồn lỗi 2 ngày liên tiếp** (không tải được hoặc không đọc được file ngày của ngày làm việc): job đặt `needsAttention` và gửi **mail cho ADMIN**.
- **Khoá ODP trả 401:** job **dừng ngay**, không thử lại, không đổi nguồn, **không in khoá** (không ở log, không ở mail) và báo `needsAttention`.
- **Mỗi tháng** (khi dựng nền Hugging Face mới) so **lô đã áp** với **nền mới**, ghi **số đơn lệch** vào báo cáo dựng nền (mục 3.3, kịch bản 12); lệch lớn thì `needsAttention`. Số lệch ghi theo nguồn của lô.

## Quyết định chi tiết

### 1. Cờ và nguyên tắc "tắt là như cũ"

| Cờ (mặc định) | Việc |
|---|---|
| `listing-guard.trademark.delta.enabled` (`false`) | Job `uspto-sync` có thêm chế độ lô; **client đã bật** (`catalog_delta_client` khác `OFF`) được phục vụ `nền@N`. `/api/v1` công khai, client `OFF` và client demo **vẫn phục vụ đúng `nền`** như hôm nay. Tắt: mọi nơi phục vụ `nền`, bỏ qua bảng lô. |
| `listing-guard.trademark.delta.source` (`odp-api`) | Chọn nguồn của cổng nguồn (`odp-api`, `manual-dir`, `third-party`, `tmog`); đổi tay, không tự chuyển (mục "Nguồn dữ liệu"). |
| `listing-guard.trademark.delta.reverse-match.enabled` (`false`) | Chỉ mục cụm từ và đối chiếu ngược. Cần cờ trên. Tắt: mỗi version nền mới rà lại như hôm nay. |
| `listing-guard.trademark.delta.include-pending` (`false`) | Lô có ghi cả đơn đang chờ (mục 3.2). Mặc định tắt (quyết định 2, 2026-12-02): nhãn đang chờ không tạo thay đổi; nền chỉ REGISTERED. Bật cờ này chỉ có nghĩa khi nền cũng được dựng có đơn chờ (mục 2.1); cờ `listing-guard.workspace.alerts.include-pending` của ADR-077 cũng cần bật thì mới có cảnh báo "Theo dõi". |
| `listing-guard.trademark.delta.shadow.enabled` (`false`) | Chế độ bóng (mục 9). |
| `listing-guard.trademark.delta.nospace-phrases` (`false`) | Dạng bỏ khoảng trắng của cụm nhiều từ (mục 4.3). Chỉ bật sau BT-1 và khi scanner có luật tương ứng. |

- Mọi bean mới mang điều kiện của cờ tương ứng (kiểu `@AuditEnabled`/`@RuleProfilesEnabled`). Cờ tắt thì: **không** bảng V74 nào được đọc hoặc ghi, `AuditContexts.Context` không có `lotSeq`,
  `key()` và `analysisVersion` là đúng công thức cũ (`AuditContextKeyTest` giữ công thức cũ viết cứng làm bằng chứng), dấu vân tay không có `lot`, job `uspto-sync` chạy như cũ.
- Mức theo client: bảng nhỏ `catalog_delta_client(client_id, mode OFF|SHADOW|ON, clean_weeks, updated_at)`. Cờ chung bật mà client `OFF` thì client đó vẫn rà toàn bộ khi nền đổi.

### 2. Mô hình dữ liệu

Tất cả chỉ **thêm** bảng (V74), không sửa bảng cũ ngoài hai cột có ghi rõ ở mục 2.6.

#### 2.1 Version nền (không đổi)

- Giữ nguyên `trademark_catalog_version` và `trademark_entry` (bất biến, ADR-002/ADR-009). Dựng lại **mỗi tháng** theo nhịp của nguồn Hugging Face (cron cấu hình). Vai trò của nền hằng tháng: **gom lô** (lô của nền cũ ngừng được phục vụ, lô mới bắt đầu lại từ `seq` 1) và **đối chiếu sai lệch** (mục 3.3). Chế độ bóng vẫn chạy **hằng tuần** (mục 9).
- **Nền chỉ REGISTERED** (đã quyết, quyết định 2; bộ lọc mới, chỉ liệt kê các mã REGISTERED): nền hôm nay có thêm ~230.000 đơn chờ. Cờ `include-pending` tắt.
- **Phạm vi class: 10 class** [9, 14, 16, 18, 20, 21, 24, 25, 26, 28] (đã quyết, quyết định 3). Dòng 8 class trong bảng dưới chỉ để so sánh.
- Dung lượng một nền chỉ REGISTERED (**ước lượng**, từ 292 MB cho 1.040.779 mục đã đo ở ADR-030 và tỷ lệ REGISTERED 0,819 đo trên `catalogs/raw/hf-uspto-2026-10.jsonl`):

  | Phạm vi class | Mục | `trademark_entry` | Import |
  |---|---:|---:|---:|
  | 8 class (14,16,18,20,21,24,25,28) | ≈ 852.000 | ≈ 240 MB | ≈ 4 phút |
  | **10 class POD (thêm 9 và 26), đã quyết** | ≈ 1.230.000 | ≈ 345 MB | ≈ 5,7 phút |

  Số đơn REGISTERED đo bằng DuckDB trên Parquet thật: 994.216 (8 class), 1.434.804 (10 class).
- `keep-versions` là 3 theo mặc định (tối thiểu 2, `UsptoSyncProperties`). Khi dựng hằng tháng, **đặt 2** để tiết kiệm: ≈ 0,7 GB cho 10 class (≈ 0,5 GB cho 8 class). **Ổ D của máy dev còn 3,2 GB (95 % đầy): không dựng version thật trên D.**
  Mọi đo dung lượng và thời gian thật chạy trên máy có chỗ (E: hoặc Oracle), không phải ổ D.

#### 2.2 Lô thay đổi (`catalog_lot`, `catalog_lot_item`)

```
catalog_lot            id, base_version_id (FK trademark_catalog_version), seq (1,2,3… theo nền), source (ODP_API|MANUAL_DIR|THIRD_PARTY|TMOG), source_files (số file), source_date (ngày dữ liệu lớn nhất),
                       items, granted, ended, reclassed, chain_sha256, created_at
                       UNIQUE (base_version_id, seq)
catalog_lot_file       lot_id, source, file_name, file_sha256    UNIQUE (base_version_id, file_sha256)   -- "chạy lại không tạo trùng"
catalog_lot_item       lot_id, source_id ('uspto:<serial>'), kind (GRANTED|ENDED|RECLASSED|STATUS_UP), normalized, display, nice_classes[], status,
                       status_code, order_key, status_date NULL, registration_date NULL         PRIMARY KEY (lot_id, source_id)
```

- **Số thứ tự `seq`** tăng theo thứ tự **áp dụng**. Mỗi lô là một giao dịch: hoặc áp trọn vẹn hoặc không.
- **`chain_sha256`** = SHA-256(`chain` của lô trước ∥ băm nội dung lô này). `catalog_file_sha256` của dấu vân tay `nền@N` phủ `chain_sha256` của lô N (mục 3.4), để hai catalog khác nhau không cùng dấu vân tay.
- **Lô bất biến.** Có trigger từ chối `UPDATE` như `trg_trademark_entry_immutable` (V15). Chỉ bị xoá cùng nền khi nền bị dọn (`prune`).
- Lô không phải là bản chụp của catalog: nó là **nhật ký các thay đổi theo số đơn**.

#### 2.3 Trạng thái theo số đơn (`catalog_lot_serial`)

```
catalog_lot_serial     base_version_id, source_id, order_key, alive, normalized, nice_classes[], status      PRIMARY KEY (base_version_id, source_id)
```

- Là **trạng thái mới nhất đã biết** của **mỗi số đơn mà lô từng chạm**. Dùng để (a) nhận ra thay đổi là no-op (chạy lại, hoặc lô chồng lên phần nền đã có), (b) áp **thứ tự giao dịch** cho file đến muộn.
- **Khoá thứ tự `order_key` là đúng khoá của bộ chuyển đổi hiện có** (`UsptoCatalogConverter`: `transaction-date`, rồi ngày trong tên file, rồi tên file, rồi vị trí; ADR-009 mục A2c). Bản ghi có khoá nhỏ hơn khoá đã lưu **không** thay đổi gì.
  Nhờ vậy **trạng thái sau N là hàm của *tập* lô ≤ N, không phụ thuộc thứ tự đến** (kịch bản test 11).
- Số đơn chưa từng được lô chạm thì trạng thái của nó là của nền, suy ra từ `trademark_entry.source_ids` qua `normalized` (có chỉ mục `uq_trademark_entry`).

#### 2.4 Lớp phủ catalog (`catalog_lot_entry`)

```
catalog_lot_entry      base_version_id, seq, normalized, alive, display, nice_classes[], status, common_word, source_ids[], approximate, status_date NULL, first_seq
                       PRIMARY KEY (base_version_id, normalized, seq)
                       GIN (normalized gin_trgm_ops) WHERE alive
```

- Mỗi lô ghi, với **mỗi mục catalog bị chạm**, **toàn bộ trạng thái mới của mục đó** tại `seq` (không phải chỉ phần chênh). Trạng thái của mục tại N = hàng có `seq` lớn nhất ≤ N cho `normalized` đó; nếu không có hàng thì mục là của nền.
- `alive=false` che mục của nền. `approximate=true` khi trạng thái là xấp xỉ bảo thủ (mục 3.3). `first_seq` = lô đầu tiên mà mark này xuất hiện (để ADR-035 trả lời "đã biết ở lô nào", mục 8).
- Quy tắc gộp **giống hệt** `TrademarkCatalogImporter` (`INSERT_ENTRIES`): trạng thái theo thứ tự `MarkStatus` (REGISTERED thắng), class là hợp, `source_ids` là tập số đơn, hiển thị là chuỗi nhỏ nhất.
- Số hàng nhỏ (vài chục nghìn mỗi năm; với nền dựng lại hằng tháng, lớp phủ của một nền chỉ gồm khoảng một tháng thay đổi), nên truy vấn lớp phủ rẻ.

#### 2.5 Chủ đơn theo số đơn (`catalog_source_owner`)

```
catalog_source_owner   source_id PK, owner_raw, owner_norm, owner_norm_version, updated_seq
```

- Vì một mục catalog gộp nhiều đơn cùng chữ, chủ đơn phải theo **số đơn**, không theo mục. Lưu **tên gốc** và **tên chuẩn hoá** (`OwnerNames`, một lớp riêng có version: chữ thường, bỏ dấu, bỏ ký hiệu, bỏ hậu tố pháp nhân như INC/LLC/LTD/CORP/CO; **không** dùng `TextNormalizer` của so khớp).
- **Chỉ để hiển thị và gom nhóm** (quyết định 6): **không** nằm trong dấu vân tay, **không** tham gia so khớp, **không** loại bỏ cảnh báo. Mục đích: hiển thị trong cảnh báo ("nhãn thuộc về …"), gom nhóm cảnh báo theo chủ đơn, và để người duyệt biết "nhãn của chính mình hay của người khác".
  Lý do không dùng để loại tự động: "bỏ sót tốn hơn báo thừa"; chủ đơn không chuẩn hoá và có tên trùng (README Hugging Face: "Owner names are not normalized").
- Nguồn: phần tử `case-file-owners` của file ngày (**cần mở rộng `UsptoXmlReader`; tên phần tử chưa kiểm trên file thật**, TM-1) và bảng `owner` của Hugging Face (33.132.907 dòng, chưa tải). Bảng **không có `base_version_id`** để không nhân đôi theo mỗi nền: upsert theo số đơn, `updated_seq` cho biết lô nào ghi.
- **Chỉ lưu chủ đơn của đơn REGISTERED trong phạm vi** (10 class; đơn chờ, đơn chết và đơn ngoài phạm vi **không** có hàng).- Dung lượng (**ước lượng**): ≈ 1,0-1,5 triệu hàng × ≈ 100 B ≈ **100-150 MB** một lần cho 10 class.

#### 2.6 Chỉ mục cụm từ của listing (mục 4), tiến độ và hai cột

```
workspace_phrase                id, client_id, index_version CHAR(16), phrase TEXT, n_tokens SMALLINT, n_chars SMALLINT      -- một hàng cho mỗi cụm của một client (từ điển)
                                UNIQUE (client_id, index_version, phrase)    GIN (phrase gin_trgm_ops)
workspace_listing_phrase        phrase_id (FK workspace_phrase, ON DELETE CASCADE), listing_id, field TEXT (tên cơ sở: title, tags, description, brand, shop_name, bullet_points, search_terms)
                                PRIMARY KEY (phrase_id, listing_id, field)    btree (listing_id)
workspace_listing_phrase_state  listing_id PK, input_hash, index_version, indexed_at
workspace_listing_audit         + catalog_lot_seq BIGINT NULL    -- listing này được xét đến lô nào (mục 7)
trademark_check (kết quả)       + catalog_lot_seq BIGINT NULL    -- để tái lập (mục 3.4)
catalog_lot_progress            base_version_id PK, applied_seq, matched_seq, updated_at
catalog_lot_match               lot_id, source_id, status (PENDING|DONE|RETRY), candidates, listings_audited, ms      -- tiến độ từng nhãn, để tiếp tục sau sự cố
```

### 3. Từ file ngày đến lô

#### 3.1 Job

`uspto-sync` thêm chế độ lô (cờ `delta.enabled`). Một lượt:
1. **Chỉ tải file ngày mới** (đã có: chỉ file `PENDING`/`FAILED` mới tải; file `STORED` không tải lại, `UsptoSyncJob.downloadDaily`). Bộ chọn "backfile + mọi file ngày sau backfile" **không** chạy trong chế độ lô.
2. Với mỗi file ngày `STORED` chưa có trong `catalog_lot_file`: trích **bản ghi mới nhất theo số đơn** *trong file đó*, so với `catalog_lot_serial` và với nền, và sinh các mục lô (3.2).
3. Ghi **một lô** (mỗi lượt chạy gộp mọi file mới thành một lô; một file hỏng chặn cả lô, như `BLOCKED` hôm nay).
4. Cập nhật `catalog_lot_progress.applied_seq`. API đọc lại mỗi `refresh-interval` (1 phút, như nhật ký kích hoạt).

- **Biên của nền:** lô đầu tiên của nền bắt đầu từ `source_date` của nền **trừ 7 ngày** (cấu hình `delta.overlap-days`). Phần chồng cho ra mục **no-op** (so với nền và `catalog_lot_serial`) và bị bỏ; nhờ đó sai lệch nhỏ về ngày "dữ liệu đến" của nền (nền Hugging Face ghi `dataCurrentThrough`) không làm mất thay đổi.
  **Nền Hugging Face trễ khoảng 30 ngày** (nền 2026-11-02 có dữ liệu đến 2026-10-31), nên lô đầu của một nền mới phải bù cả khoảng trễ đó: **hàng chục file ngày trong một lượt**, tải **tuần tự** và giãn theo giới hạn 5 file/10 giây của ODP (mục "Nguồn dữ liệu").
  Việc này chỉ làm được nếu ODP còn giữ các file ngày cũ đó (chưa biết, mục "Điều kiện để bắt đầu" (vi)); không thì lô đầu có khoảng hở và phải ghi vào báo cáo lô.
- Mỗi lượt giữ khoá catalog hiện có (`TrademarkCatalogLock`): không chạy song song với lệnh admin hoặc lượt dựng nền.
- **Chạy lại không tạo trùng:** khoá `UNIQUE (base_version_id, file_sha256)` của `catalog_lot_file` và quy tắc no-op. Chạy lại cùng file: không lô mới, không hàng mới.

#### 3.2 Loại thay đổi

Cho mỗi số đơn S trong file, theo phạm vi **chỉ REGISTERED, class POD, mark có chữ** (cùng bộ lọc với nền: `nice_classes`, `text_only`, `min_mark_chars`), so trạng thái cũ (nền hoặc `catalog_lot_serial`) với trạng thái mới:

| Cũ | Mới | Mục lô | Ghi chú |
|---|---|---|---|
| không có mặt, hoặc đơn chờ | REGISTERED, trong phạm vi | **GRANTED** | mang `registration_date`, `status_date` nếu có (TM-1) |
| REGISTERED, trong phạm vi | trạng thái "chết", hoặc ra khỏi phạm vi class | **ENDED** | |
| REGISTERED, trong phạm vi | REGISTERED, class khác nhưng còn trong phạm vi | **RECLASSED** | |
| REGISTERED | REGISTERED (mã khác, ví dụ Section 8/15 chấp nhận) | không có | đo: 15.582 trong tháng 10/2026, **không** đổi catalog |
| không có mặt, hoặc đơn chờ | đơn chờ, huỷ khi chưa cấp | không có | **trừ khi `include-pending=true`** (dưới) |

- **`include-pending=true`:** thêm mục PENDING_NEW (đơn chờ mới) và PENDING_ENDED (đơn chờ bị bỏ); đơn chờ chuyển sang REGISTERED vẫn là **GRANTED**. Mặc định tắt: ≈ 78.624 thay đổi đơn chờ trong tháng 10/2026 sẽ tạo lô lớn gấp ~5 lần và (theo ADR-077 khi bật cờ `alerts.include-pending`) sinh cảnh báo mức "Theo dõi". Với cờ tắt, đơn chờ chuyển sang REGISTERED là **GRANTED của nhãn mới** và mở cảnh báo như mọi nhãn mới.
- **Thứ tự và đến muộn:** bản ghi có `order_key` nhỏ hơn `catalog_lot_serial.order_key` bị bỏ qua (2.3).
- **Mã trạng thái chưa ánh xạ** (`status_unmapped`): giữ hành vi của bộ chuyển đổi hiện có (không tham gia thứ tự, không thay thế bản ghi cũ). Hệ quả: một đơn chuyển sang mã "chết" mà bản đồ 2005 chưa biết sẽ **không** thành ENDED (giữ sống: báo thừa, an toàn).
  Lô ghi **số đơn có mã chưa ánh xạ** vào báo cáo của lô; số này tăng đột ngột thì job báo `needsAttention`. Sửa gốc là một bản đồ trạng thái mới (ADR-030 đã liệt kê 22 mã).
- **Báo cáo của lô** không chứa nhãn hay số đơn (như `ConversionReport`): chỉ số đếm.

#### 3.3 Áp lô vào catalog phục vụ, và các xấp xỉ bảo thủ

Mục catalog gộp nhiều đơn cùng chữ nhưng **không giữ thông tin từng đơn** (ADR-009, A2b). Vì vậy:

| Thay đổi | Cách áp | Chính xác? |
|---|---|---|
| GRANTED, mark chưa có trong catalog | mục mới (`alive`) | chính xác |
| GRANTED, mark đã có (đơn khác cùng chữ đã REGISTERED; đơn chờ cùng chữ chỉ có khi `include-pending` bật) | gộp theo quy tắc `INSERT_ENTRIES`: trạng thái REGISTERED, hợp class, thêm số đơn, hiển thị nhỏ nhất | chính xác |
| ENDED, đơn cuối của mục | `alive=false` | chính xác |
| ENDED, mục còn đơn khác | bỏ số đơn khỏi `source_ids`; **giữ** trạng thái, class, hiển thị của mục; `approximate=true` | **bảo thủ**: có thể giữ trạng thái REGISTERED hoặc class thừa; sai về phía báo thừa; sửa ở nền tháng sau |
| RECLASSED | hợp class mới vào mục; **không** bỏ class cũ; `approximate=true` | bảo thủ như trên |
| Mark đổi chữ giữa các lô (hiếm: sửa hình mark) | số đơn thêm vào mục mới; mục cũ giữ số đơn đó cho đến nền sau | bảo thủ |

- **Nguyên tắc:** mọi xấp xỉ chỉ làm **nhiều** cảnh báo hơn, không bao giờ ít hơn ("bỏ sót tốn hơn báo thừa").
- **Đối chiếu nền (kiểm dữ liệu):** khi dựng nền mới **hằng tháng**, so **nền mới** với **nền cũ@N** ở mức mục; mọi lệch ngoài các mục `approximate` ghi vào báo cáo (**số đơn lệch**, theo nguồn của lô) và làm `needsAttention` (kịch bản test 12).

#### 3.4 Catalog phục vụ `nền@N`

- Lớp mới `LayeredTrademarkCatalog implements TrademarkCatalog` bọc `PostgresTrademarkCatalog` của nền và đọc `catalog_lot_entry` ≤ N. **Scanner không đổi**: nó nhận `TrademarkCatalog` (`TrademarkScanner.scan(..., lookup)`).
  - `findExact(forms)`: mục của nền (SQL như cũ) rồi ghi đè bằng hàng lớp phủ mới nhất ≤ N; `alive=false` loại mục.
  - `fuzzyCandidates(forms, τ)`: **cùng giao dịch, cùng `set_config('pg_trgm.similarity_threshold', τ, true)` và `plan_cache_mode`** cho cả hai truy vấn (nền và lớp phủ); loại ứng viên của nền bị lớp phủ che; hợp với ứng viên `alive` của lớp phủ; sắp theo `form` rồi `normalized COLLATE "C"` (cùng thứ tự hôm nay, không phụ thuộc thứ tự).
  - `version()` = `nền@N`.
- **Chọn catalog theo client** (quyết định 4): chỉ client có `catalog_delta_client` khác `OFF` nhận `LayeredTrademarkCatalog`. `/api/v1` công khai, client `OFF` và client demo nhận `PostgresTrademarkCatalog` của nền, với dấu vân tay và cache **như hôm nay**.
- **Dấu vân tay (ADR-010):** `catalog_version = nền@N` và `catalog_file_sha256` = SHA-256(`file_sha256` của nền ∥ `chain_sha256` của lô N). Khi N = 0 (chưa có lô) dấu vân tay giữ nguyên công thức hiện có.
  Kết quả lưu thêm `catalog_lot_seq = N`. **Tái lập:** nền cố định + lô ≤ N (bất biến) cho đúng catalog đã dùng.
- **Không dọn lô trước nền.** Lô theo nền: khi `prune` xoá nền thì xoá lô của nền đó; kết quả còn giữ khoá ngoại vào nền thì nền (và lô) được giữ (đúng như hôm nay).

### 4. Chỉ mục cụm từ của listing

#### 4.1 Nội dung

**Dạng từ điển (phương án chính, quyết định 7).** Hai bảng (mục 2.6):
- `workspace_phrase`: **mỗi cụm một hàng theo client** (khoá `(client_id, index_version, phrase)`), có cột `n_chars` (đếm ký tự) cho lọc độ dài lúc truy vấn, và chỉ mục GIN trigram. Một cụm xuất hiện ở nhiều listing cùng mẫu POD chỉ có **một** hàng và một mục GIN.
- `workspace_listing_phrase`: **liên kết** `(phrase_id, listing_id, field)`; `field` giữ **ranh giới trường** (không có cụm xuyên trường). Đây là phần tăng theo số listing.
- Cụm được nhân bản **theo client**, không dùng chung giữa các client (cô lập, `workspace purge` theo `client_id`; xem "Phương án đã loại").

Mọi điều kiện của mục 5.2 và 5.3 giữ nguyên: ứng viên của một nhãn là tập listing có liên kết tới một cụm thoả điều kiện bằng hoặc trigram; chỉ thay chỗ lưu cụm.

- Với mỗi listing, mọi **cụm 1 đến `max_exact_tokens` token liền nhau trong một trường** (ADR-114: 8; ruleset không khai thì bằng `max_ngram_tokens`) thuộc **đúng `matching.scan_fields`** của ruleset đang chạy (`title`, `tags[i]`, `description`, `brand`, `shop_name`, `bullet_points[i]`, `search_terms`).
- Cụm = token nối bằng **một dấu cách**, token sinh bởi **chính `TextNormalizer.tokenize`** (cùng `fold_map`, `homoglyphs`, `leet`, `delete_chars`) đã chuẩn hoá nhãn của catalog.
- **Một nguồn sự thật:** mã sinh cụm của chỉ mục **gọi lại** `ScanContext.create(...)` và `CatalogHits.grams(...)` (mở ra thành API công khai `PhraseGrams.of(canonicalInput)`), **không** viết lại. Trường lưu (ở bảng liên kết) là tên cơ sở (`tags`, không `tags[3]`).
- `index_version` = băm của (`normalization_hash` của ruleset, `max_exact_tokens`, `max_ngram_tokens`, `scan_fields`, phiên bản `PhraseGrams`). Đổi ruleset làm đổi `index_version`: client đó **tự động quay về rà toàn bộ** cho đến khi chỉ mục dựng lại (không bao giờ đối chiếu ngược bằng chỉ mục lỗi thời).
- Bảng cụm giữ **mọi** cụm (kể cả ngắn): lọc `fuzzy_min_chars`/`fuzzy_max_chars` làm **lúc truy vấn** bằng giá trị của ruleset đang chạy (mục 5.1), không "nướng" vào chỉ mục.

#### 4.2 Cập nhật

- **Khi lưu hoặc nhập listing:** cùng giao dịch với việc ghi listing, nếu `input_hash` đổi thì xoá **liên kết** cũ của listing, ghi cụm mới vào bảng cụm (`INSERT ... ON CONFLICT DO NOTHING`) và ghi liên kết mới (so băm trước để không ghi lại khi không đổi). Listing bị xoá mềm thì xoá liên kết của nó.
  Cụm **không còn liên kết nào** được dọn bằng một câu `DELETE ... WHERE NOT EXISTS` trong job nền (không nằm trong giao dịch lưu listing); cụm mồ côi chỉ tốn chỗ, không ảnh hưởng ứng viên (ứng viên đi qua liên kết).
- **Dựng ban đầu** cho listing đã có khi bật cờ: job nền, theo lô 500 listing; **chưa xong thì client ở chế độ `OFF`** (rà toàn bộ khi nền đổi).
- `workspace purge` xoá theo `client_id` (bảng cụm; liên kết xoá theo `ON DELETE CASCADE`). **Từ điển nằm theo client** (không dùng chung giữa client) để cô lập dữ liệu và việc xoá theo client đơn giản.

#### 4.3 Dạng bỏ khoảng trắng (tuỳ chọn, tắt)

- Cho cụm 2-3 token, thêm cột `phrase_joined` (bỏ dấu cách), để mark một token như `justdoit` gặp cụm `just do it`.
- **Chỉ là nguồn ứng viên.** Scanner hôm nay so khớp theo token và **không có luật bỏ khoảng trắng**; ca `justdoit` / `just do it` chỉ được FUZZY bắt khi trigram và OSA cùng đạt ngưỡng (OSA: 2 lần xoá dấu cách trên 10 ký tự = 0,80, vừa đủ). Nên chỉ mục này **không được thêm phát hiện nào mà scanner chưa có**: nó chỉ gây rà thừa.
  Bật nó chỉ có nghĩa **sau BT-1** (backtest cho thấy luật cần có) **và** khi scanner có luật catalog tương ứng (một ruleset mới). Mặc định tắt; thêm cột này là một thay đổi sau, không nằm trong V74 đầu.

#### 4.4 Dung lượng (ước lượng, chưa đo)

Tất cả là **ước lượng, chưa đo**.
- **Dạng một bảng phẳng** (phương án đã loại, mục "Phương án đã loại"): một listing ~200 token cho khoảng 450 cụm; mỗi hàng (bảng + btree + GIN trigram) ≈ 120-180 B ⇒ ≈ 50-80 KB mỗi listing; 10.000 listing ≈ 0,5-0,8 GB; 100.000 ≈ 5-8 GB.
- **Dạng từ điển (phương án chính):** mỗi liên kết (`phrase_id`, `listing_id`, `field` + khoá chính + chỉ mục `listing_id`) ≈ 60-90 B; phần GIN trigram và chữ cụm chỉ tính **một lần cho mỗi cụm khác nhau của client**.
  Với giả định listing cùng mẫu POD trùng nhiều cụm (tỷ lệ cụm khác nhau trên tổng liên kết ≈ 20-40 %, **giả định chưa kiểm**), ước **≈ 25-50 KB mỗi listing**: 10.000 listing ≈ **0,25-0,5 GB**; 100.000 ≈ 2,5-5 GB. Nếu listing của một client **ít trùng** nhau, dung lượng tiến gần dạng phẳng.
- **Đây vẫn là chi phí lớn nhất của ADR này.** Cách giảm đã loại: không đưa `description` vào GIN (**không chấp nhận** nếu làm bỏ sót; description là trường được quét).
- **Đo trước khi bật** (quyết định 7): dựng chỉ mục dạng từ điển với **10.000 listing tổng hợp trên ổ E:** (không phải ổ D), ghi dung lượng thật của bảng cụm, bảng liên kết và hai chỉ mục, cùng thời gian một truy vấn ngược. **Bật cho client lớn chờ số đo này.**

### 5. Đối chiếu ngược

#### 5.1 Thuật toán, cho mỗi mục của lô N

Với nhãn `m` (dạng chuẩn hoá `m.normalized`, `t` token) của một mục lô:

1. **EXACT/PHRASE:** ứng viên `Cand_EP(m)` = listing có **liên kết** tới cụm `phrase = m.normalized` (btree `(client_id, index_version, phrase)` của `workspace_phrase`, rồi nối `workspace_listing_phrase` theo `phrase_id`).
   Bỏ qua nếu `t > max_exact_tokens` (scanner không bao giờ so một nhãn dài hơn thế bằng phép bằng; 8 token từ ADR-114, trước đó 3).
2. **FUZZY:** ứng viên `Cand_F(m)` = listing có liên kết tới một cụm `phrase` (ở `workspace_phrase`, GIN trigram) thoả đồng thời
   - `phrase % m.normalized` **dưới `pg_trgm.similarity_threshold` = `candidate_threshold` của ruleset** (đặt cục bộ giao dịch, `plan_cache_mode = force_custom_plan`, **giống hệt** `PostgresTrademarkCatalog.fuzzyCandidates`),
   - `n_chars` (hoặc `char_length(phrase)`) `BETWEEN fuzzy_min_chars AND fuzzy_max_chars` (độ dài tính bằng ký tự: `char_length` của PostgreSQL và `codePointCount` của Java đếm cùng một đơn vị).
3. **Hợp ứng viên của cả lô** theo listing (một listing một lần dù trúng nhiều nhãn), bỏ listing có `catalog_lot_seq ≥ N` (đã quét khi catalog đã có lô N: mục 7).
4. **Chạy scanner ĐẦY ĐỦ** trên mỗi ứng viên: xếp **một lượt rà có `listingIds`** (cơ chế sẵn có `AuditStore.enqueue` + `liveListingIds(..., only)`, thêm `Reason.CATALOG_LOT`), `ListingAuditor.audit` với catalog `nền@(≥ N)`. Mọi quyết định (ngưỡng OSA `final_threshold`, giữ tốt nhất mỗi gram, `generic_words`, `product_classes`, luật ngữ cảnh, `Precedence`, allowlist, hồ sơ rule, "rủi ro mới") **chỉ do scanner và ListingAuditor quyết**.
5. Ghi `catalog_lot_match` cho từng mục; đủ mọi mục thì xét (mục 7).

#### 5.2 Lập luận: tập ứng viên không nhỏ hơn chiều xuôi

**Chiều xuôi** (scanner, `CatalogHits`): với listing `L`, `G(L)` là tập cụm 1-3 token trong `scan_fields`. `L` có phát hiện với nhãn `m` của catalog `C` khi một trong hai điều sau đúng:
- (E/P) có `g ∈ G(L)` mà `g = m.normalized`;
- (F) có `g ∈ G(L)` với `fuzzy_min ≤ |g| ≤ fuzzy_max`, `g` không bằng nhãn nào của `C`, `similarity_trgm(g, m) ≥ τc` (`candidate_threshold`) **và** `OSA(g, m) ≥ τf`, và `m` là hit tốt nhất của `g`.

**Chiều ngược** lấy `Cand(m) = Cand_EP(m) ∪ Cand_F(m)` với **cùng** `G`, **cùng** `τc`, **cùng** khoảng độ dài.

**Mệnh đề:** nếu thêm `m` vào `C` làm thay đổi tập phát hiện của `L` *theo cách có liên quan tới m* (một phát hiện mang `m`, hoặc một phát hiện bị che hay thay thế vì `m`), thì `L ∈ Cand(m)`.

**Chứng minh.**
- (Dạng từ điển không đổi lập luận: `g ∈ G(L)` nghĩa là có liên kết từ `L` tới cụm `g` ở bảng cụm của client; "hàng `(L, g)`" dưới đây là liên kết đó.)
- Phát hiện (E/P) với `m`: `g = m.normalized` với `g ∈ G(L)`, suy ra hàng `(L, g)` thoả điều kiện bằng của `Cand_EP`. (Bước 1 chỉ bỏ qua `t > 3`, mà khi đó không thể có `g ∈ G(L)` bằng `m`.)
- Phát hiện (F) với `m`: `g ∈ G(L)` đủ độ dài và `similarity_trgm(g, m) ≥ τc`. Độ giống trigram của pg_trgm là `|T(g) ∩ T(m)| / |T(g) ∪ T(m)|` với `T(·)` là tập trigram có đệm: **đối xứng**, nên `g % m ⇔ m % g` dưới cùng ngưỡng. Hàng `(L, g)` thoả cả hai điều kiện của `Cand_F`. ∎
- Các bộ lọc của chiều xuôi mà chiều ngược **không** áp (`g` không bằng nhãn nào của `C`; "tốt nhất mỗi gram"; `OSA ≥ τf`; `generic_words`...) chỉ **loại bớt** phát hiện, **không** thêm. Chiều ngược để scanner đầy đủ áp chúng, nên chiều ngược chỉ có thể có **thừa** ứng viên, không **thiếu**.

**Nhãn bị bỏ khỏi catalog (ENDED).** `m` bỏ đi làm đổi `L` theo hai cách: (i) phát hiện mang `m` biến mất; (ii) cụm `g = m.normalized` trước kia bị che khỏi FUZZY (vì có nhãn bằng nó) nay **được** so FUZZY với nhãn khác, nên có thể xuất hiện phát hiện mới ở nơi khác. Ứng viên = `{L : có liên kết tới cụm phrase = m.normalized}` ∪ `{L : đang có phát hiện lưu cho m}` (từ bảng phát hiện, để đóng cảnh báo cả khi phát hiện là FUZZY trên cụm khác chữ). Cả hai vế chỉ cần phép bằng, không cần trigram.

**Nhãn đổi trạng thái hoặc class** (STATUS_UP, RECLASSED, và GRANTED cho mark đã có): ứng viên = `Cand(m)` ∪ phát hiện đã lưu cho `m` (kết quả chỉ đổi mức và bằng chứng, nhưng cần rà lại để trạng thái hiện trong cảnh báo đúng).

#### 5.3 Mọi chỗ không đối xứng giữa hai chiều, và cách xử lý

| # | Chỗ | Chiều xuôi | Chiều ngược xử lý |
|---|---|---|---|
| 1 | **Che FUZZY bởi nhãn bằng cụm** | `CatalogHits.fuzzy` bỏ cụm đã có hit EXACT/PHRASE (`:74-75`, `:80`) | Ứng viên là **tập lớn hơn**; scanner đầy đủ quyết. Với ENDED, cụm bị che trước kia nay được xét FUZZY: đã nằm trong ứng viên (5.2) |
| 2 | **Chỉ giữ một hit tốt nhất mỗi cụm** | `:90-101` | `m` có thể không thắng hoặc đẩy hit cũ đi: cả hai nằm trong `Cand(m)`; scanner đầy đủ quyết. Không lọc ứng viên theo điểm |
| 3 | **Độ dài `fuzzy_min/max_chars`** | áp trên **cụm** của listing (`:67-70`), không trên nhãn | Lọc `char_length(phrase)` **lúc truy vấn** bằng giá trị của ruleset đang chạy. Không áp trên độ dài `m` |
| 4 | **Nhãn dài hơn `max_exact_tokens`** (8 từ ADR-114; nhãn 4–8 token có E/P như nhãn ngắn, nhánh FUZZY vẫn chỉ trên cụm ≤ `max_ngram_tokens` = 3) | không bao giờ E/P; có thể FUZZY nếu OSA đủ | Bỏ nhánh EP; nhánh FUZZY vẫn chạy (trigram trên cụm ≤ 3 token), cùng điều kiện |
| 5 | **Giới hạn số ứng viên** | **Không có** trên đường quét: `candidateBudget = 0` nghĩa là không `LIMIT` (`PostgresTrademarkCatalog:111,115,120`). `CatalogLookupLimitException` chỉ ở sàng lọc cụm từ (`PhraseScreening:24`, 25.000) | **Không cắt bớt ứng viên**. Mục "rộng" (nhiều ứng viên) được xử lý theo trang (keyset theo `listing_id`) và có thể chạy lâu; **không bỏ mục và không đẩy `matched_seq` qua mục chưa xong** (mục 7.3). Hết thời gian một truy vấn thì mục là `RETRY`, không phải `DONE` |
| 6 | **`generic_words`** | chỉ **hạ mức** (`RiskAdjustments:63-70`), không bỏ phát hiện | Không lọc ứng viên theo từ chung. Một nhãn như "love" khiến gần mọi listing là ứng viên: chi phí tối đa bằng rà toàn bộ như hôm nay (đúng, vì scanner cũng sẽ phát hiện chúng ở mức thấp); gộp cảnh báo nhóm của ADR-077 (K = 20) |
| 7 | **Luật ngữ cảnh** (`color_name_contains_mark`, `pure_color_description`, `geo_sport_combination`) | chạy **sau** hit catalog, chỉ đánh dấu hoặc đổi mức, hoặc không cần catalog | Không đổi tập ứng viên. Một nhãn mới nằm trong cụm màu biến một "mô tả màu thuần" thành phát hiện: cụm đó đã là ứng viên theo 5.2 |
| 8 | **`product_classes`** | hạ mức theo loại sản phẩm | Không lọc theo class của nhãn (class khác loại sản phẩm vẫn là ứng viên); scanner hạ mức |
| 9 | **Chuẩn hoá** | `TextNormalizer.tokenize` của ruleset đang chạy | Chỉ mục dùng **cùng** hàm và nằm theo `index_version`; lệch thì client tự về rà toàn bộ (4.1). Phát hiện lệch bằng `normalization_hash` |
| 10 | **Cụm không vượt qua ranh giới trường** | gram nằm trong **một** trường | Chỉ mục lưu cụm theo trường (cột `field` của bảng liên kết, dạng từ điển cũng vậy); không tạo cụm xuyên trường |
| 11 | **Ngưỡng và toán tử trigram** | `normalized % form` dưới GUC cục bộ | **Cùng** toán tử `%`, **cùng** `set_config(..., true)` trong giao dịch. Ngưỡng ở ruleset, không ở chỉ mục |
| 12 | **Watchlist** | nguồn riêng của client, không thuộc catalog | Ngoài phạm vi; giữ cơ chế `WATCHLIST` của ADR-035/061 |
| 13 | **Catalog DEMO của client** (`DemoWorkspaceRegistry`) | catalog riêng của từng client demo | Không áp dụng lô; client demo không vào `catalog_delta_client` |
| 14 | **Phiên bản `pg_trgm` hoặc PostgreSQL** | nằm trong dấu vân tay | Giữ như hôm nay; đổi phiên bản thì dựng chỉ mục lại và chạy chế độ bóng một tuần |

**Kiểm bằng thuộc tính** (kịch bản test 3): sinh ngẫu nhiên có hạt giống cố định 5.000 listing và 300 nhãn (có lỗi gõ, hoán vị, từ chung, nhãn dài hơn 3 token, nhãn trùng cụm); với mỗi nhãn, tập `(listing, nhãn)` của **quét đầy đủ catalog nền+lô** phải là tập con của **hợp ứng viên của đối chiếu ngược**, và sau khi chạy scanner đầy đủ trên ứng viên, tập phát hiện **bằng nhau** từng phát hiện.

### 6. Nhãn hết hiệu lực

- Mục ENDED (đơn cuối của mục) làm `alive=false` ở N. Ứng viên theo 5.2 (phép bằng + phát hiện đã lưu).
- Rà lại các listing đó với catalog `nền@N`: phát hiện mang nhãn biến mất, **đóng cảnh báo** (mục 10). Nếu mục còn đơn khác (`approximate`), mục **còn sống**: không có gì đóng (đúng, vì nhãn vẫn còn bảo hộ ở đơn khác).
- Ngoài việc đóng cảnh báo, rà lại này bắt được hiệu ứng "bỏ che" (5.3 dòng 1).

### 7. `AuditContexts`, tiến độ và hai lượt

#### 7.1 Khoá theo nền

- `AuditContexts.Context.catalogVersion` là **nền** (không có `@N`). `key()`, `analysisVersion()` và `reasonOf` dùng nền. **Một lô không làm đổi khoá, không xếp lượt `CATALOG` cho tài khoản nào.** Nền mới (hằng tháng) vẫn làm như hôm nay (rà toàn bộ, `Reason.CATALOG`). Với client `OFF` hoặc không có trong `catalog_delta_client`, `lotSeq` luôn là 0 và `key()` là công thức cũ.
- `Context` có thêm `lotSeq` (số lô đã áp dụng, `catalog_lot_progress.applied_seq`) **không** nằm trong `key()`; kết quả lưu nó vào `workspace_listing_audit.catalog_lot_seq` và dấu vân tay `nền@N` của kết quả (mục 3.4). **Kết quả vẫn tái lập theo ADR-010**: nền + lô ≤ `catalog_lot_seq`.

#### 7.2 Bỏ qua và "đã xét đến lô N"

- `ListingAuditor.audit` bỏ qua listing khi `inputHash` giống, `analysisVersion` giống **và** `catalog_lot_seq ≥ context.lotSeq`.
- Sau khi rà xong ứng viên của lô N, **một câu `UPDATE` theo tập** ghi "đã xét đến lô N" cho mọi listing còn lại **đang ở N−1** (không rà lại, không ghi kết quả mới):
  `UPDATE workspace_listing_audit SET catalog_lot_seq = N WHERE <cùng nền> AND catalog_lot_seq = N-1` (trừ ứng viên, đã được rà ở `seq ≥ N`).
  Đây là cập nhật cột không có chỉ mục, một câu cho cả client, không phải hàng chục nghìn lượt rà. Điều kiện `= N-1` đảm bảo **không bỏ lỡ lô giữa chừng**: listing ở `seq` cũ hơn (lượt rà thất bại, tài khoản bị tắt) **không** được nâng; lần rà đầy đủ tiếp theo hoặc lô sau sẽ xử lý.
- Listing **sửa nội dung** giữa hai lô được rà đầy đủ lúc lưu với catalog đang phục vụ (`seq` hiện tại), nên `catalog_lot_seq` của nó là `seq` đó.

#### 7.3 Hai lượt chống đua và tiến độ

1. **Lượt 1:** tìm ứng viên bằng chỉ mục, xếp lượt rà (5.1).
2. **Lượt 2:** tìm lại ứng viên **chỉ trong listing có `phrase_state.indexed_at > thời điểm bắt đầu lượt 1`** (đã sửa trong lúc chạy) và rà thêm.
3. **Cuối cùng** mới chạy `UPDATE` "đã xét đến N" (7.2) và đặt `catalog_lot_progress.matched_seq = N`.

- **Bất biến:** mọi listing chưa sửa kể từ khi lô N áp dụng đều được xét đến N trước khi `matched_seq` tăng; mọi listing sửa sau đó được rà đầy đủ ở catalog ≥ N (vì API đã phục vụ N: bộ xử lý ngược **chờ** `served_seq ≥ N` trên phiên bản API đang chạy trước khi bắt đầu; ADR dựa vào việc **chạy một phiên bản API**, `docs/deploy-readiness.md`).
- `matched_seq` **không bao giờ vượt qua** một mục `PENDING`/`RETRY`. Lô N+1 chỉ bắt đầu xử lý sau khi N xong (tuần tự), nên mỗi listing được xét theo đúng thứ tự lô.
- **Sự cố giữa chừng:** tiếp tục từ `catalog_lot_match` (mục `DONE` bỏ qua). Cảnh báo (ADR-077) dùng khoá duy nhất theo (listing, nhãn) nên không gửi trùng.

### 8. Chỗ phá vỡ ADR-035

Khảo sát (`CAT-D-KHAO-SAT.md` mục 1d) cho thấy `ReauditBaselines` coi "rủi ro mới" theo **chuỗi version**: cùng chuỗi thì "đã biết", khác thì tra nhãn ở version trước (`PreviousCatalogMarks.present` đọc `trademark_catalog_version WHERE version = ?`).
Nếu chỉ đổi chuỗi thành `nền@N`, sẽ vỡ theo hai hướng nguy hiểm: **tra `nền@N` không có hàng** nên *mọi* rủi ro catalog thành "mới" sau mỗi lô (bão cảnh báo); **hoặc**, nếu chỉ lưu nền, *nhãn thêm ở lô 5 bị coi là đã biết* vì cùng chuỗi nền (**bỏ sót rủi ro mới**).

**Quyết định:** giữ nguyên luật của ADR-035 ("nhãn không có trong catalog của lượt trước thì mới"), đổi cách tra:
- Lượt trước ghi **cặp (`nền`, `catalog_lot_seq`)**, không phải chuỗi gộp.
- Cùng `nền` và cùng `catalog_lot_seq`: đã biết.
- Cùng `nền`, khác `seq`: nhãn là **đã biết** khi nó có trong `nền` **hoặc** có `first_seq ≤ seq` của lượt trước trong `catalog_lot_entry` (một câu chỉ mục theo `(base_version_id, normalized)`), và chưa bị `alive=false` ở `seq` đó.
- Khác `nền`: như ADR-035 (tra trong version trước; version trước bị xoá thì mọi nhãn là mới).
- `PreviousCatalogMarks.present` nhận `(nền, seq)`; `ReauditBaselines.since(...)` nhận cặp. `AuditTriggers.reasonOf` so **nền** (7.1).
- Trang rà lại và báo cáo sức khoẻ (ADR-035) ghi thêm `seq`; thông báo "catalog đã cập nhật" chỉ hiện khi **nền** đổi hoặc khi có lô mà client chưa xét đến.

Test: kịch bản 13.

### 9. Chế độ bóng

- **Mỗi tuần** (cron, cấu hình; mặc định sau khi nền mới và lô cuối tuần đã áp), một lượt **rà toàn bộ không gửi gì** cho client ở `SHADOW` hoặc `ON`:
  1. Ghim `N = matched_seq` lúc bắt đầu.
  2. Quét **mọi** listing bằng scanner với catalog `nền@N`, ghi vào bảng bóng (`catalog_shadow_finding`: client, listing, nhãn, trường, vị trí, mức), **không** ghi vào kết quả rà thật, **không** tính quota của client, **không** tạo cảnh báo hay email.
  3. So tập phát hiện **nguồn CATALOG** (nhãn chuẩn hoá, trường, vị trí, mức) với tập phát hiện của kết quả rà thật cho cùng listing có `catalog_lot_seq ≥ N` và `indexed_at ≤` lúc bắt đầu.
  4. Ghi lệch vào `catalog_shadow_diff` (loại `THIẾU_Ở_ĐỐI_CHIẾU_NGƯỢC` hoặc `THỪA_Ở_ĐỐI_CHIẾU_NGƯỢC`, nhãn, listing, lô) và số đếm vào `catalog_shadow_run`.
  5. Listing đổi sau khi bắt đầu (đua hợp lệ) **không** được so; ghi số `bỏ_qua_do_đua`. Tuần chỉ được tính là "sạch" nếu **0 lệch và đã so ≥ 95 % listing**.
- **Điều kiện bật:** `catalog_delta_client.clean_weeks ≥ 2` **liên tiếp** (một tuần lệch đặt về 0). Khi đủ, hệ thống chỉ **đánh dấu đủ điều kiện**; **admin bấm** chuyển `SHADOW → ON` (quyết định 9). `ON` rồi mà một tuần bóng có lệch thì **tự đưa về `SHADOW`**, báo cho admin, và client quay về rà toàn bộ khi nền hoặc lô đổi.
- Chế độ bóng là một lượt rà toàn bộ mỗi tuần: **chi phí bằng một lần rà toàn bộ hôm nay, một lần mỗi tuần thay vì mỗi ngày**, và không đụng quota.

### 10. Nối với ADR-077

- **Lô GRANTED mở cảnh báo mới.** Đối chiếu ngược rà ứng viên; `ListingAuditor.markNew` thấy nhãn **không có** ở `(nền, seq-trước)` nên phát hiện là **mới** (mục 8); ADR-077 mở cảnh báo `workspace_alert` với `mark_status = REGISTERED` và **mức "Cần sửa ngay"**. **Ngày cấp** (`mark_status_date`): lấy `registration-date` từ XML nếu có; **không có thì dùng ngày của file ngày** (quyết định 10; TM-1 (i) kiểm xem XML có `registration-date` không). Nhãn đến từ lô GRANTED luôn có trạng thái đã cấp và ngày.
  Catalog chỉ có nhãn đã cấp, nên ADR-077 **không còn** trạng thái "chưa rõ" cho cảnh báo catalog.
- **Nhãn đang chờ rồi được cấp:** vì nền chỉ REGISTERED và `include-pending` tắt, đơn chờ **không có** trong catalog; khi được cấp nó là GRANTED của một **nhãn mới** và mở cảnh báo như mọi nhãn mới. **Không có** "báo lại khi nâng trạng thái đơn chờ → đã cấp" (ADR-077 mục 6 chỉ còn "mức phát hiện tăng").
- **Lô ENDED đóng cảnh báo khi rà lại.** Phát hiện biến mất nên ADR-077 mục 6 đóng cảnh báo **tự động** (FIXED) do hệ thống (quyết định 8): `resolved_by = NULL` và `resolution_note = 'mark_ended:lot=N'` (lý do hiển thị: "nhãn hết hiệu lực"). **Không** thêm trạng thái mới vào ADR-077; chỉ số "thời gian xử lý" (ADR-074) loại các đóng bởi hệ thống.
- **ADR-077 mục 2 và cờ đơn chờ:** ADR-077 đã sửa theo quyết định 2: cảnh báo catalog chỉ cho nhãn REGISTERED; mức "Theo dõi" chỉ còn khi bật `listing-guard.workspace.alerts.include-pending` (mặc định `false`). Cờ đó **chỉ có tác dụng** khi nguồn catalog có đơn chờ: nền không lọc chỉ REGISTERED (mục 2.1) **và** `delta.include-pending=true`.

### 11. Lịch đồng bộ

- **Mặc định: mỗi ngày một lượt chính, cộng một lượt thử lại nếu có file mới** (quyết định 5), cấu hình ở cron của máy chủ (`deploy/oracle/crontab.example`).
  Lượt thử lại chỉ làm việc khi có file mới chưa tải (gồm file công bố muộn hoặc lượt chính lỗi); không có thì kết thúc ngay (`NO_CHANGE`). Thay cho "4 lần mỗi ngày" của bản nháp.
- **Mốc chính là thứ Ba:** nhãn mới cấp dồn vào thứ Ba (2,4k-4,8k mỗi thứ Ba) và ≈ **98 %** nằm trong file ngày của chính ngày cấp (số đo của ADR này, mục Bối cảnh). Nên không cần chạy nhiều lần mỗi ngày; một lượt sau khi file thứ Ba được công bố là đủ cho phần lớn thay đổi.
- **Giờ chạy chốt sau khi quan sát giờ công bố bằng khoá thật** (TM-1 (ii)): nhiều ngày liên tiếp, kể cả thứ Ba. Quy tắc tạm: lượt chính **sau** giờ công bố đo được cộng đệm; lượt thử lại cách lượt chính vài giờ. Chưa có giờ cụ thể (mục "Chưa quyết (còn mở)").
- Mỗi lượt **chỉ tải file mới**; **chạy lại không tạo trùng** (3.1, `file_sha256`, no-op theo số đơn) và **không tải lại** file đã `STORED` (giới hạn 20 lần mỗi năm cho cùng file và khoá). Một lượt không có file mới thì kết thúc ngay (trạng thái `NO_CHANGE`), không ghi lô.
- Nền: job `uspto-sync` chế độ đầy đủ chạy **hằng tháng** (cron riêng, theo nhịp Hugging Face), dựng nền mới, kích hoạt như hôm nay (`min-loaded-ratio`, rollback). Khi kích hoạt nền mới: lô của nền cũ ngừng được phục vụ; lô bắt đầu lại từ `seq` 1 của nền mới, với biên 7 ngày (3.1). Cùng lượt này chạy đối chiếu nền với lô (3.3).
- **Chạy trên cùng khoá:** lượt đầy đủ và lượt lô không chạy song song (`TrademarkCatalogLock`).

### 12. Hiệu năng

- **Chi phí mỗi lô** (**ước lượng**, chưa đo): ≈ 16.000 thay đổi mỗi tháng ≈ 500 mục mỗi ngày bình thường, vài nghìn vào thứ Ba. Mỗi mục: một truy vấn bằng (btree, ≈ 0,1-1 ms) và một truy vấn trigram trên `workspace_phrase` (GIN, dạng từ điển; số hàng nhỏ hơn số liên kết; ước 5-50 ms, tăng với nhãn ngắn có ít trigram) cộng một phép nối liên kết theo `phrase_id`. Chưa đo. Một lô thứ Ba 4.000 mục ≈ **2-10 phút** (ước lượng); chạy nền, không chặn.
- **Rà lại thật:** chỉ ứng viên. Nhãn thường chỉ vài listing; nhãn chung (mục 5.3 dòng 6) có thể nhiều, chi phí **tối đa bằng rà toàn bộ hôm nay** (42 listing/giây một luồng ở số đo, tức 10.000 listing ≈ 4 phút chỉ tính, 8-20 phút có DB, ước lượng). So với hôm nay: **số lượt rà toàn bộ giảm từ 1-4 mỗi ngày xuống 1 mỗi tuần (chế độ bóng) + lượt nền hằng tháng**; quota dùng theo số ứng viên chứ không theo số listing.
- **Ngân sách UI (ADR-065):** ADR này **không thêm truy vấn** vào trang listing hay trang bộ (đã 15/15 SQL); trang mới nếu có (trạng thái lô) nằm trong trang quản trị riêng. Mọi truy vấn của lô chạy ở job nền, không ở request.
- **Bộ nhớ:** lô nhỏ, đọc theo trang; bộ xử lý ngược không giữ cả tập ứng viên trong bộ nhớ (keyset theo `listing_id`).

### 13. Dung lượng (ổ D của máy dev còn 3,2 GB)

| Thành phần | Ước lượng | Ghi chú |
|---|---:|---|
| Nền chỉ REGISTERED, 8 class | ≈ 240 MB | × `keep-versions` (đề xuất 2) |
| Nền chỉ REGISTERED, 10 class | ≈ 345 MB | |
| Lô + lớp phủ + trạng thái số đơn (1 năm) | vài chục MB | ≈ 190.000 thay đổi mỗi năm |
| Chủ đơn | ≈ 100-150 MB | một lần; chỉ đơn REGISTERED trong phạm vi |
| Chỉ mục cụm từ (dạng từ điển) | ≈ 25-50 KB mỗi listing (ước lượng, giả định 20-40 % cụm khác nhau) | 10.000 listing ≈ 0,25-0,5 GB; **chi phí lớn nhất**; đo bằng 10.000 listing tổng hợp trên E: trước khi bật (mục 4.4) |
| Chế độ bóng | tạm, ≈ cỡ một lần rà toàn bộ | xoá sau khi so |

- **Trên máy dev (D: 3,2 GB, vhdx Docker 47,6 GB nằm ở D):** không dựng nền thật, không nạp 10.000 listing. Chạy test bằng Testcontainers với dữ liệu tổng hợp nhỏ (≤ 2.000 listing, ≤ 50.000 mục nền). Đo dung lượng và thời gian thật chạy ở E: hoặc Oracle.
- Dừng và báo nếu ổ D còn dưới 2 GB (quy tắc chung của dự án).

### 14. Rollback

- Tắt `delta.enabled`: API phục vụ **nền** như hôm nay (bỏ `LayeredTrademarkCatalog`), `AuditContexts` không có `lotSeq`, job `uspto-sync` dựng toàn phần như cũ, `AuditTriggers` xếp lượt `CATALOG` khi nền đổi. **Không cần migration ngược**: bảng V74 nằm yên, chưa ai đọc. Cột `catalog_lot_seq` NULL được hiểu là 0.
- Tắt riêng `reverse-match.enabled`: nền hoặc lô mới làm client rà toàn bộ (lô vẫn được phục vụ; dùng khi chỉ mục lỗi).
- Khi tắt, **kết quả đã lưu với `nền@N` vẫn tái lập** được (lô giữ nguyên).
- Việc xoá bảng V74 để một migration sau, khi chắc chắn không quay lại.

### 15. Kịch bản test

Cổng thật: Testcontainers (PostgreSQL 16 + pgvector), dữ liệu tổng hợp, `Clock` cố định. Mỗi kịch bản **so kết quả của đối chiếu ngược với một lần quét đầy đủ catalog `nền+lô`**.

1. **Nhãn mới khớp EXACT:** nhãn 1 token được cấp; listing có token trong `tags[2]`. Ứng viên = 1; scanner cho phát hiện EXACT; ADR-035 coi là mới; cảnh báo "Cần sửa ngay".
2. **Nhãn mới khớp PHRASE:** nhãn 3 token; listing có đúng 3 token liền nhau trong `title`; một listing có 3 token nhưng bị ngắt bởi ranh giới trường **không** khớp (cụm không xuyên trường).
3. **Nhãn mới khớp FUZZY (và thuộc tính ứng viên ⊇ chiều xuôi):** (a) cụm 8 ký tự lệch một ký tự (OSA 0,875) trúng; (b) cụm có trigram ≥ τc nhưng OSA < 0,80 là ứng viên nhưng **không** thành phát hiện; (c) cụm ngắn hơn `fuzzy_min_chars` không trúng FUZZY; (d) **kiểm thuộc tính** 5.000 listing × 300 nhãn: tập phát hiện chiều xuôi (nền+lô) = tập phát hiện sau đối chiếu ngược, từng phát hiện.
4. **Nhãn mới không khớp ai:** 0 ứng viên; **0 lượt rà**; mọi listing có `catalog_lot_seq = N`; không email; `matched_seq = N`.
5. **Nhãn hết hiệu lực:** ENDED cho đơn cuối của mục: cảnh báo đóng (FIXED, hệ thống, `mark_ended:lot=N`); ENDED cho mục còn đơn khác: mục còn sống (`approximate`), **không** đóng cảnh báo. Mục bị che FUZZY nay được bỏ che: listing có cụm bằng nhãn cũ, gần với nhãn khác, **có** phát hiện FUZZY mới (kiểm qua ứng viên "bằng cụm").
6. **Chạy lại cùng lô:** chạy lại cùng file (cùng `sha256`): không lô mới, không hàng mới, không lượt rà. **Sự cố giữa chừng**: ngắt bộ xử lý sau 40 % số mục; chạy lại tiếp tục từ `catalog_lot_match`, không gửi cảnh báo trùng, `matched_seq` chỉ tăng khi xong.
7. **Listing sửa giữa hai lô:** listing sửa giữa lô N và N+1 (a) thêm cụm trúng nhãn của lô N+1: là ứng viên của N+1 (chỉ mục mới); (b) bỏ cụm trúng nhãn của lô N: cảnh báo đóng ở lần rà lúc lưu; (c) sửa **trong lúc** bộ xử lý lô đang chạy (đua): hai lượt bắt được, không bị nâng `catalog_lot_seq` sai.
8. **Generic word:** nhãn "love" (mark có trong `generic_words`) được cấp: ≈ mọi listing có token đó là ứng viên; scanner hạ mức theo `max_risk_without_context`; nhóm cảnh báo K = 20 của ADR-077 gộp thành một; số lượt rà ≤ số listing có token (không vượt rà toàn bộ).
9. **Chế độ bóng phát hiện lệch:** xoá thủ công một liên kết cụm trong chỉ mục; tuần bóng ghi **1 lệch** `THIẾU_Ở_ĐỐI_CHIẾU_NGƯỢC`, `clean_weeks` về 0, không email, không đụng quota; sau khi dựng lại chỉ mục, hai tuần sạch liên tiếp thì client **đủ điều kiện** (chưa tự bật).
10. **Nhãn REGISTERED mới không có trong nền → mở cảnh báo mới:** nhãn có đơn vừa được cấp (lô GRANTED), không có trong nền (nền chỉ REGISTERED nên đơn chờ trước đó cũng không có); listing có cụm khớp. ADR-035 coi là **mới**; ADR-077 mở cảnh báo mới, mức "Cần sửa ngay", `mark_status_date` = `registration-date` (hoặc ngày của file ngày khi XML không có). **Không** có cảnh báo "báo lại khi đơn chờ sang đã cấp".
11. **File đến muộn:** file ngày D−1 đến sau D: trạng thái cuối của số đơn **không** phụ thuộc thứ tự đến (cùng `order_key`); bản ghi cũ hơn `order_key` đã lưu không đổi gì; thử mọi hoán vị 3 file cho cùng kết quả.
12. **Đối chiếu nền:** nền mới dựng từ cùng nguồn khớp `nền cũ@N` mục-theo-mục, trừ các mục `approximate`; chủ động làm sai một mục thì báo cáo ghi lệch và `needsAttention`.
13. **`nền@N` và ADR-035:** nhãn thêm ở lô 5 là **mới** với lượt rà ở lô 4 và **đã biết** với lượt ở lô 5; nền cũ bị dọn thì mọi nhãn mới và trang nói lý do; `reasonOf` **không** xếp lượt `CATALOG` khi chỉ có lô mới.
14. **Lô hỏng:** một file ngày hỏng chặn cả lô, không áp nửa chừng (giao dịch), `needsAttention`.
15. **Cờ tắt:** `delta.enabled=false` cho đúng khoá và analysisVersion cũ (`AuditContextKeyTest` giữ nguyên), không bảng V74 nào được đọc hoặc ghi, kết quả rà giống hệt.
16. **Số câu SQL:** trang listing và trang bộ vẫn 15/15 (không thêm truy vấn).
17. **Nguồn lỗi 2 ngày liên tiếp:** nguồn (`OdpApiSource`) không tải hoặc không đọc được file ngày của hai ngày làm việc liên tiếp: job đặt `needsAttention` và gửi **mail cho ADMIN**; một ngày lỗi thì chưa báo. Không tự đổi sang nguồn khác.
18. **Khoá ODP trả 401:** `OdpApiSource` nhận 401: job **dừng ngay** (không thử lại, không đổi nguồn, không ghi lô), đặt `needsAttention`; **khoá không xuất hiện** ở log, báo cáo lô, ngoại lệ hay mail (kiểm bằng chuỗi khoá giả trong test).

## Hệ quả

- Nhãn mới được cấp chạm listing được phát hiện **trong cùng ngày file ngày được công bố**, không chờ dựng lại catalog và không rà lại mọi listing; quota dùng theo số ứng viên.
- Số lượt rà toàn bộ giảm từ 1-4 lần mỗi ngày (nếu tăng tần suất theo cách cũ) xuống một lần mỗi tuần (chế độ bóng) cộng lượt nền hằng tháng.
- Thêm một lớp phải giữ đúng: chỉ mục cụm từ **phải** sinh từ chính mã của scanner; lệch thì chế độ bóng bắt và client tự về rà toàn bộ.
- Catalog phục vụ có thêm tham số `N`: dấu vân tay, kết quả lưu và ADR-035 đều phải mang cặp (nền, `seq`).
- Mỗi lô làm **cache kết quả kiểm tra** của các client **đã bật** trượt vì dấu vân tay đổi; `/api/v1` công khai, client `OFF` và client demo giữ nguyên dấu vân tay và cache (quyết định 4).
- Chi phí cố định: bảng chỉ mục cụm từ (dạng từ điển, ≈ 25-50 KB mỗi listing, ước lượng chưa đo) và bảng chủ đơn.
- Phụ thuộc cứng vào **khoá ODP của công ty** và một file ngày thật (cổng `odp-check`); chưa có, ADR không thể đạt mục tiêu "trong ngày" bằng nguồn chính. Nguồn dự phòng chưa khảo sát sâu.

## Phương án đã loại

- **Dựng lại cả catalog mỗi lần có file mới** (hôm nay): mỗi lần import ≈ 4 phút 53 giây cộng rà lại toàn bộ; không tăng được tần suất.
- **Hợp nhất lô vào version mới bằng cách sao chép nền**: cùng chi phí dung lượng (~0,25-0,35 GB mỗi lô), và mỗi lô là một version làm đổi khoá `AuditContexts` nên rà toàn bộ.
- **Chỉ thêm vào bảng `trademark_entry` của version đang phục vụ**: phá tính bất biến của version (ADR-002/V15 chặn `UPDATE`) và làm dấu vân tay không tái lập được.
- **Dùng giới hạn số ứng viên của sàng lọc cụm từ** (25.000, `CatalogLookupLimitException`) cho đối chiếu ngược: sẽ **bỏ sót** nhãn có nhiều ứng viên; không chấp nhận (bỏ sót tốn hơn báo thừa).
- **Từ điển cụm dùng chung giữa các client:** dedupe tốt hơn nhưng phá cô lập theo client và làm `workspace purge` phức tạp. Dạng từ điển được chọn **theo client** (4.1), không dùng chung.
- **Bảng phẳng một hàng mỗi (listing, cụm, trường)** (đề xuất đầu của bản nháp): ≈ 50-80 KB mỗi listing (ước lượng), mỗi hàng mang cả chữ cụm và mục GIN. Thay bằng dạng từ điển (4.1, 4.4).
- **Bảng `(client_id, phrase)` với mảng `listing_ids uuid[]`:** dedupe cụm nhưng ghi đè cả mảng mỗi lần lưu listing (khoá hàng, bloat) và khó giữ `field`; liên kết từng hàng (dạng từ điển) rõ hơn.
- **Tự động chuyển `SHADOW → ON`** sau 2 tuần sạch: bị loại; admin bấm (quyết định 9).
- **Dựng nền hằng tuần:** nền Hugging Face chỉ có bản mới hằng tháng nên hằng tuần chỉ dựng lại cùng dữ liệu; chuyển sang hằng tháng (quyết định 11).
- **Tự động chuyển nguồn khi một nguồn lỗi:** bị loại; nguồn đổi tay bằng cấu hình (mục "Nguồn dữ liệu").
- **Dùng chủ đơn để tự loại "nhãn của chính seller"**: có thể giảm báo thừa nhưng tên chủ đơn không chuẩn hoá và có thể trùng; sai một lần là bỏ sót. Để cho người xem.

## Đã quyết (2026-12-02)

Người duy trì (anh Đạt) trả lời 11 câu hỏi của bản nháp ngày 2026-12-02. Seller đã chốt: **chỉ xét nhãn ĐÃ CẤP (REGISTERED)**.

1. **Khoá ODP và TM-1.** Không viết mã đối chiếu ngược trước khi đọc được **một file ngày thật bằng khoá** (lệnh `odp-check` của TM-READY chạy xanh). Khoá xin từ tài khoản USPTO.gov đã xác minh của công ty (mục "Nguồn dữ liệu").
2. **Nền và đơn chờ.** Nền **chỉ REGISTERED**; cờ `delta.include-pending` **tắt**; **ADR-077 mục 2 được sửa cho khớp** (cảnh báo catalog chỉ cho nhãn REGISTERED; "Theo dõi" chỉ khi bật `alerts.include-pending`).
3. **Phạm vi class:** **10 class** [9, 14, 16, 18, 20, 21, 24, 25, 26, 28].
4. **Cache và quota của `/api/v1`.** Chỉ áp lô cho client đã bật (`catalog_delta_client` khác `OFF`); **`/api/v1` công khai giữ như cũ** (phục vụ `nền`, dấu vân tay và cache không đổi).
5. **Lịch:** mỗi ngày **một lượt chính + một lượt thử lại** (nếu có file mới); **mốc chính là thứ Ba**; **giờ chạy chốt sau khi quan sát** giờ công bố bằng khoá thật (mục 11).
6. **Chủ đơn:** chỉ để **hiển thị** và gom nhóm, không loại tự động; chỉ lưu cho đơn **REGISTERED** trong phạm vi (mục 2.5).
7. **Chi phí chỉ mục cụm từ:** đo với **10.000 listing tổng hợp trên ổ E:** trước khi bật; dùng **dạng từ điển** (mục 4.1, 4.4).
8. **Nhãn hết hiệu lực:** cảnh báo thành **FIXED do hệ thống**, lý do "nhãn hết hiệu lực" (`resolved_by = NULL`, `resolution_note = 'mark_ended:lot=N'`); không thêm trạng thái vào ADR-077 (mục 10).
9. **`SHADOW → ON`:** **admin bấm**; hệ thống chỉ đánh dấu đủ điều kiện sau 2 tuần sạch (mục 9).
10. **Ngày cấp (cho ADR-077):** `registration-date` từ XML nếu có; **không có thì dùng ngày của file ngày** (mục 10).
11. **Nguồn dữ liệu:** chính là file ngày XML qua API ODP bằng khoá của công ty; nền Hugging Face hằng tháng; dự phòng (tải tay, feed bên thứ ba, TMOG) chỉ khi công ty không có tài khoản đã xác minh. Chi tiết, giới hạn ODP và "cổng nguồn" ở mục "Nguồn dữ liệu". Nền dựng lại **hằng tháng**.

## Chưa quyết (còn mở)

Không chặn thiết kế; mỗi mục có người hoặc việc chốt.

1. **Giờ chạy chính xác** của lượt chính và lượt thử lại: chốt sau khi quan sát giờ công bố file ngày (nhiều ngày, kể cả thứ Ba) bằng khoá thật.
2. **Kết quả đo chỉ mục cụm từ** (10.000 listing tổng hợp trên E:): quyết định bật cho client lớn chờ số này. Nếu dung lượng hoặc thời gian truy vấn vượt mức ADR-065 chấp nhận được, mở lại phương án.
3. **Ngưỡng `needsAttention`** cho số đơn lệch của đối chiếu hằng tháng và số đơn có mã trạng thái chưa ánh xạ: chốt khi có file ngày thật.
4. **Giới hạn tải file XML của ODP** ("cao hơn nhiều" mức 20 lần mỗi năm, chưa ghi số) và **ODP giữ file ngày cũ bao lâu**: hỏi USPTO hoặc đo bằng khoá thật (TM-1 (vi)).
5. **Nguồn dự phòng** (feed bên thứ ba, TMOG): chưa khảo sát sâu; chỉ cần khi công ty không có tài khoản đã xác minh.

## Giới hạn đã biết

- **Chưa đo**: thời gian truy vấn trigram ngược trên `workspace_phrase` và phép nối liên kết, dung lượng chỉ mục cụm từ, thời gian rà thật trên PostgreSQL ở A1 ARM64. Các số trong ADR là ước lượng.
- Số "đơn vừa cấp" và "hết hiệu lực" là **đo trên dữ liệu Hugging Face** (bản dựng lại của bên thứ ba từ file USPTO), không phải trên file ODP.
- Nền Hugging Face cập nhật hằng tháng (rebuilt monthly): với nền HF, **lô hằng ngày vẫn cần ODP** (ADR-030), mà ODP đòi đăng nhập (TM-1); nguồn dự phòng chưa khảo sát sâu.
- Mọi xấp xỉ bảo thủ của lô (mục 3.3) chỉ làm **nhiều** cảnh báo hơn; nền hằng tháng sửa chúng (một xấp xỉ có thể tồn tại đến một tháng).
- Chỉ mục cụm từ không xử lý `watchlist` (nguồn riêng của client, cơ chế hiện có).
- ADR giả định **một phiên bản API** (đã là ràng buộc triển khai).
