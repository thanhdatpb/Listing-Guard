# Bộ UAT: nhập, kiểm, duyệt, xuất, Processing Report, gỡ khỏi Amazon, file quảng cáo

Kịch bản để thử tay trên máy của bạn. **Chỉ dùng file giả trong repo.** Không đưa listing, report, template hay SKU thật vào bộ này.
Chưa có kịch bản nào được xác minh với file thật của Amazon: "đạt" ở đây nghĩa là Listing Guard làm đúng với file giả, không phải Amazon nhận file.

## 0. Chuẩn bị

1. Làm theo [docs/demo.md](../demo.md): sao chép `deploy/env.demo-local.example` thành `.env.demo`, chạy `scripts/demo-local.ps1`.
2. Kịch bản 8 cần thêm dòng `LISTING_GUARD_ADS_SP_ENABLED=true` (và `LISTING_GUARD_PHRASE_SCREENING_ENABLED=true`) vào `.env.demo` (chỉ trên máy thử), rồi chạy
   `docker compose --env-file .env.demo up -d --build api`.
3. Đăng nhập bằng tài khoản quản trị demo. Trong project dùng để thử, gán cho mình vai trò Lead; mời thêm một người (email giả) làm Reviewer.
4. Trong **Cài đặt**, tạo hai tài khoản bán Amazon thuộc project đó: **UAT Amazon A** và **UAT Amazon B**, định dạng xuất Excel.
5. Nếu sửa file giả: `python docs/uat/fixtures/generate.py` (cần `openpyxl`).

| File | Dùng ở | Nội dung |
| --- | --- | --- |
| `docs/uat/fixtures/listing-import.xlsx` | 1–5, 7 | Template có `Delete` trong danh sách của cột `update_delete`; SKU `DEMO-1`, `DEMO-2`, `DEMO-3`, `DEMO-P`, `DEMO-P-S`, `DEMO-P-L` |
| `docs/uat/fixtures/listing-import-no-delete.xlsx` | 7 | Template không có `Delete`; SKU `NODEL-1` |
| `docs/uat/fixtures/ads-sp-template.xlsx` | 8 | Template Sponsored Products giả |
| `docs/uat/fixtures/ads-sp-suggested-bids.csv` | 8 | Bid gợi ý giả |
| `docs/uat/fixtures/ads-sb-template.xlsx` | 11 | Template Sponsored Brands giả |
| `docs/uat/fixtures/ads-sd-template.xlsx` | 11 | Template Sponsored Display giả |
| `api/src/test/resources/feed-reports/*.txt` | 5–6 | Processing Report giả |

Mức rủi ro trên màn hình chỉ có: **Cần sửa ngay**, **Nên xem**, **Ổn**, và **Chưa kiểm**.

Mỗi kịch bản ghi kết quả: Đạt / Không đạt, người thử, ngày, ghi chú. Không chụp màn hình có email thật.

## 1. Nhập file

**Bước:** Listing → **Nhập file** → chọn tài khoản **UAT Amazon A**, loại file hàng loạt Amazon, chọn `listing-import.xlsx` → sheet `Template`,
dòng tên field 3, dòng dữ liệu đầu 4, cột SKU `item_sku` → ở bước **Cột** kiểm `update_delete` gán là thao tác → **Ghi vào kho**.

**Mong đợi:** bước xem trước ghi 6 dòng mới, không lỗi; chưa bấm **Ghi vào kho** thì chưa có listing nào. Sau khi ghi, bộ `DEMO-P` có hai listing con.

Lặp lại với `listing-import-no-delete.xlsx` vào tài khoản **UAT Amazon B** (cho kịch bản 7).

## 2. Kiểm

**Bước:** chờ lượt rà nền (hoặc chọn các listing → **Kiểm lại**), mở tab **Tất cả**.

**Mong đợi:** `DEMO-1` là **Ổn**; `DEMO-2` (title dài) là **Nên xem**; `DEMO-3` (thiếu product type) là **Cần sửa ngay**. Dòng chưa rà xong là
**Chưa kiểm**, không được hiện **Ổn**.

## 3. Duyệt

Project mặc định bắt buộc duyệt trước khi xuất.

**Bước:** chọn `DEMO-1`, `DEMO-2`, `DEMO-3` → **Gửi duyệt** → đăng nhập bằng người Reviewer → mở **Duyệt** → duyệt `DEMO-1`, `DEMO-2`.

**Mong đợi:** có hộp xác nhận trước khi gửi. `DEMO-3` bị cổng chặn kèm lý do. Người gửi không tự duyệt được bộ của mình.
Sau khi duyệt, `DEMO-1` và `DEMO-2` nằm ở tab **Sẵn sàng xuất**.

## 4. Xuất file

**Bước:** chọn các listing đã duyệt → **Xuất file** → **Xem sẽ xuất gì** → **Xuất**.

**Mong đợi:** số listing trong hộp xác nhận bằng số đã chọn được phép xuất; listing bị giữ lại có lý do. File tải về mở được, giữ ba dòng đầu của
template và chỉ có các dòng đã chọn. Nhật ký xuất thêm một dòng.

## 5. Tải Processing Report

**Bước:** Xuất file → **Tải Processing Report** → tài khoản **UAT Amazon A** → chọn `row-per-message.txt` → **Tải báo cáo lên**.

**Mong đợi:** `DEMO-1` khớp, có một lỗi và một cảnh báo; `OUTSIDE-1` nằm ở **SKU không thuộc hệ thống**. Trạng thái listing không đổi.
Ở danh sách, `DEMO-1` có nhãn **Amazon báo lỗi**. Sửa title `DEMO-1` rồi mở lại: kết quả được đánh dấu **đã sửa sau report**. **Các lần tải trước**
mở lại được lần tải này.

## 6. Thông báo mức file và mức lạ

| Chọn file | Mong đợi |
| --- | --- |
| `blank-sku.txt` | Dòng không có SKU nằm ở **Lỗi chung của file**; `DEMO-1` vẫn khớp. |
| `unknown-severity.txt` | Mức `SEVERE-DEMO` giữ nguyên chữ, tính là cảnh báo và **Mức chưa rõ**. |
| `preamble.txt` | Bỏ qua phần tóm tắt ở đầu file, đọc đúng dòng tiêu đề. |
| `windows-1252.txt` | Chọn mã hóa Windows-1252 thì chữ `Café` đúng dấu. |
| `unknown.txt` | Bị từ chối, nêu tên các cột đã đọc được; không lưu gì. |
| `empty.txt` | Bị từ chối; không lưu gì. |

Các file này ở `api/src/test/resources/feed-reports/`.

## 7. Gỡ khỏi Amazon

**Bước:** ở danh sách, lọc **UAT Amazon A**, chọn bộ `DEMO-P` → **Gỡ khỏi Amazon**.

| Thử | Mong đợi |
| --- | --- |
| Hộp xác nhận | Ghi **3 SKU** và tên tài khoản **UAT Amazon A**. Bấm **Huỷ**: không tải file, nhật ký và lịch sử không đổi. |
| **Tạo file gỡ** | Tải file `uat-amazon-a-remove-…`. Sheet `Template` chỉ có `DEMO-P`, `DEMO-P-L`, `DEMO-P-S`, mỗi dòng có SKU và `Delete`; các cột khác trống. |
| Sau khi tạo | Trạng thái listing không đổi. Lịch sử mỗi listing thêm một mục xuất. Nhật ký xuất ghi **Gỡ khỏi Amazon**, chỉ có số lượng. |
| `NODEL-1` ở **UAT Amazon B** | Bị từ chối: template không có giá trị xóa, hệ thống không tự đoán. Không tải file. |
| Chọn listing của cả A và B | Bị từ chối, yêu cầu chọn một tài khoản. |
| Đăng nhập người không có quyền xuất tài khoản A | Bị từ chối. |

## 8. Quảng cáo Sponsored Products (bật `LISTING_GUARD_ADS_SP_ENABLED=true`)

Cần thêm `LISTING_GUARD_PHRASE_SCREENING_ENABLED=true` trong `.env.demo` để từ khóa được kiểm (không có thì từ khóa ghi **Cần sửa
ngay** vì chưa kiểm được). Hướng dẫn từng bước: [docs/ads.md](../ads.md#hướng-dẫn-cho-người-mới). Mở menu **Quảng cáo**,
chọn **UAT Amazon A**. Không file nào được gửi tới Amazon.

| Bước | Mong đợi |
| --- | --- |
| Lead: tab **Mẫu & chỉ mục**, chọn `ads-sp-template.xlsx`, trang tính `Sponsored Products`, dòng tiêu đề 1 | Bảng cột hiện cách đọc; không hỏi thêm giá trị. **Lưu mẫu** báo đã lưu. |
| Tải `ads-sp-suggested-bids.csv` ở **Bid gợi ý** | Báo đã lưu 2 từ khóa và ngày tải. |
| **Tạo đợt mới**: một chiến dịch `UAT campaign` (ngân sách 2, ngày bắt đầu sau hôm nay, MANUAL, `Synthetic Fixed`, Tạm dừng), một nhóm `UAT group` (bid 0.11) | Dòng được thêm; chưa bấm kiểm thì **Xuất file** bị mờ. |
| Dán ba dòng `uat synthetic mug⇥Exact`, `uat synthetic cup⇥Exact`, `uat synthetic jug⇥Exact` (⇥ là phím tab) vào nhóm đó | Thêm ba từ khóa. |
| Mức **Gợi ý**, **Điền bid theo gợi ý** | Bid `0.46`, `0.25`, `0.11`; báo đã điền 2, còn 1 chưa có gợi ý. |
| **Lưu và kiểm** | Không có **Cần sửa ngay**. **Nên xem** có tên chưa theo mẫu và một "chưa có bid gợi ý". |
| Mở "Chọn SKU từ listing", tìm `DEMO-1` | Listing chưa LIVE: không có nút Thêm, ghi "SKU này chưa LIVE trên sàn" (hoặc chưa kiểm). |
| **Xuất file** | Tải `ads-sp.xlsx`; đợt ghi **Đã xuất**, mọi ô bị khóa. |
| **Tạo đợt mới từ đợt này** | Bản nháp mới cùng các dòng, sửa được. |
| Đăng nhập Reviewer, mở đợt đã xuất | Xem được; không có nút tạo, lưu, xuất. |
| Đăng nhập Seller (mời thêm một email giả) | Không thấy đợt của người khác; tạo được đợt của mình; không đổi được mẫu và quy tắc. |
| Lead giao đợt đã xuất cho Seller đó | Seller thấy đợt. |

Tắt cờ sau khi thử.

## 9. Trạng thái file, gợi ý, chỉ ghi ô đã đổi (ADR-101)

| Bước | Mong đợi |
| --- | --- |
| **Xuất file → Trạng thái file** sau kịch bản 4 | File vừa xuất ghi **Đã xuất, chờ kết quả Amazon**; file gỡ của kịch bản 7 có loại **File gỡ listing**. |
| Tải `row-per-message.txt`, ở **Báo cáo này thuộc lần xuất** chọn file của kịch bản 4 | File đó đổi thành **Có lỗi (1)**; bấm vào mở đúng report. |
| Lead: từ dòng lỗi bấm **Thêm gợi ý cho mã lỗi này**, lưu một gợi ý thử | Mở lại report: gợi ý đứng cạnh message gốc. Seller không thấy mục **Gợi ý xử lý lỗi** trong Cài đặt. |
| Sửa title một listing đã xuất, duyệt lại, xuất theo bộ, phạm vi mới hoặc đã đổi, đánh dấu **Chỉ ghi ô đã đổi** | Dòng chỉ có SKU, cột thao tác `PartialUpdate`, cột bắt buộc và title; các cột khác trống. |

Xoá gợi ý thử sau khi thử.

## 10. Nhập sheet theo dõi listing

Dữ liệu giả ở [`fixtures/listing-tracking.csv`](fixtures/listing-tracking.csv). Cần hai tài khoản bán tên **Synthetic shop** và **Second shop** trong cùng project.

| Bước | Mong đợi |
| --- | --- |
| Lead: **Nhập file → Nhập sheet theo dõi**, tải file | Dòng tiêu đề đoán đúng; `Mã SKU`, `Người phụ trách`, `Trạng thái`, `Link design` được gợi ý; `Cột lạ` để bỏ qua. |
| Ở bước giá trị: `Đã đăng` = Đang bán, `Đang bán` (trạng thái trên sàn) = Đang đăng, `đang làm??` = Bỏ qua | Xem trước: 3 mới; 4 không ghi (SKU trùng 2 dòng, thiếu SKU, không có tài khoản); tên `Nobody Known` không tìm thấy. |
| **Ghi vào kho** | 3 listing mới. `TR-1` ở Đang bán, trang listing có khối **Theo dõi** với link design, ghi chú, ngày đăng 2026-01-15. |
| Tải lại đúng file đó | Cột và giá trị được nhớ; 0 mới, 0 cập nhật, 3 không đổi. |
| Sửa ghi chú và tiêu đề trong file, nhập lại không đánh dấu **Cập nhật nội dung** | Ghi chú đổi, tiêu đề giữ nguyên. |

Sau khi thử, xoá ba listing giả.

## 11. Sponsored Brands và Sponsored Display (ADR-102)

Thêm `LISTING_GUARD_ADS_SB_ENABLED=true` và `LISTING_GUARD_ADS_SD_ENABLED=true` vào `.env.demo` (chỉ trên máy thử). Hai mẫu là dữ
liệu giả, không phải bố cục thật của Amazon; không file nào được gửi đi. Hướng dẫn: [docs/ads.md](../ads.md#sponsored-brands).

| Bước | Mong đợi |
| --- | --- |
| Lead: **Loại quảng cáo** = Sponsored Brands, tab **Mẫu & chỉ mục**, chọn `ads-sb-template.xlsx`, trang tính `Sponsored Brands` | Không hỏi thêm giá trị; **Lưu mẫu** báo đã lưu. |
| Tạo đợt mới khi chưa đặt giới hạn | Có cảnh báo chưa đặt giới hạn; **Lưu và kiểm** ghi **Cần sửa ngay**, **Xuất file** bị mờ. |
| Tab **Quy tắc**: thêm thị trường `US`, USD, ngân sách 1–500, bid 0.1–50 | Lưu được; giới hạn Sponsored Products không đổi. |
| Một chiến dịch (ngân sách 5, `Synthetic Daily`, `Synthetic Format`, brand entity `BRAND-1`, trang đích `https://example.test/store`, headline `Invented headline`), một nhóm, một từ khóa `uat synthetic mug` Exact bid 0.5, một mục tiêu `category="0000"` bid 0.6 | **Lưu và kiểm** không có **Cần sửa ngay**; **Xuất file** tải `ads-sb.xlsx`. |
| Đổi sang Sponsored Display, tải `ads-sd-template.xlsx`, đặt giới hạn như trên | Không thấy đợt Sponsored Brands trong danh sách. |
| Một chiến dịch (`T00`, `cpx`, ngân sách 5), một nhóm (`Synthetic Goal`, bid 0.5), mục tiêu thứ nhất là biểu thức, mục tiêu thứ hai là audience `AUD-1` | Không có phần từ khóa; xuất được `ads-sd.xlsx`, dòng audience ghi `Audience Targeting`. |
| Điền cả biểu thức và audience cho một mục tiêu | **Cần sửa ngay**. |

Tắt cờ sau khi thử.
