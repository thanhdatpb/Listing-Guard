# Add-on Google Sheets — kiểm listing ngay trong Sheet của bạn

Add-on Listing Guard kiểm các listing trong Google Sheet bạn đang dùng, rồi ghi kết quả vào ngay cạnh dữ liệu của
bạn. Bạn không phải copy bảng sang chỗ khác, và add-on **không sửa** những gì bạn đã viết: không đổi giá trị, định
dạng hay công thức của ô của bạn.

> Chưa có trên Google Workspace Marketplace (cần xác minh OAuth). Bạn cài bằng tay theo hướng dẫn dưới đây.

## Cài đặt

### Cách 1: dán file vào Apps Script (không cần cài gì thêm)

1. Mở Google Sheet cần kiểm.
2. Vào **Tiện ích → Apps Script**. Một dự án Apps Script mới mở ra, gắn với Sheet này.
3. Tạo các file sau trong dự án, dán đúng nội dung từng file trong thư mục `integrations/google-sheets/` của repo
   Listing Guard:
   - `appsscript.json` — dán đè lên file manifest có sẵn.
   - `Code.gs` — file code chính.
   - `pure.gs` — logic thuần (đoán cột, chia lô, câu lỗi).
   - `Sidebar.html` — tạo file HTML mới với tên này, dán nội dung vào.
4. Tải lại Sheet. Menu **Listing Guard** xuất hiện trên thanh menu.

### Cách 2: dùng clasp (cho người quen dòng lệnh)

```bash
cd integrations/google-sheets
clasp push
```

Cần đăng nhập `clasp login` trước, và dự án Apps Script phải trỏ đúng Sheet của bạn.

### Nhập key và thử kết nối

1. Mở **Listing Guard → Cài đặt**.
2. Nhập **địa chỉ API** (xem mục "Bật trên VPS demo" trong mô tả PR, hoặc hỏi người vận hành) và **API key** của bạn.
   Key chỉ lưu trong tài khoản Google của riêng bạn, không ghi vào Sheet, không gửi cho ai khác.
3. Chọn **sàn** (Etsy hoặc Amazon) và **phạm vi**:
   - **Nội dung** (mặc định): chỉ kiểm các trường mà bảng của bạn có cột. Bảng không có cột giá, số lượng hay danh
     mục thì không bị báo thiếu các trường đó.
   - **Đầy đủ**: kiểm mọi trường bắt buộc, như khi kiểm một listing đơn lẻ.
4. Bấm **Thử kết nối**. Add-on gọi `/api/v1/capabilities` để chắc chắn địa chỉ và key đúng. Nếu báo lỗi, xem bảng
   lỗi ở cuối trang này.

## Thử với Sheet mẫu

File mẫu tổng hợp nằm ở `docs/samples/sheet-content-sample.tsv` trong repo (8 dòng, dữ liệu giả, không phải listing
thật). Để thử:

1. Mở file `.tsv` bằng Google Sheets (**Tệp → Nhập**, chọn "Tách bằng tab"), hoặc copy 4 cột `SKU`, `Title`,
   `Description`, `Tags` vào một Sheet mới.
2. Cài add-on theo hướng dẫn trên, nhập key.
3. Bấm **Listing Guard → Kiểm cả trang tính**.
4. Kết quả mẫu bạn sẽ thấy: 3 dòng bị lỗi (tiêu đề quá dài, tag quá dài, thiếu mô tả), 2 dòng cần xem lại (tag trùng,
   tiêu đề có chữ "Free Shipping"), 3 dòng ổn.

## Cách dùng hằng ngày

### Kiểm các dòng đang chọn

Chọn các dòng cần kiểm (bôi đen trên Sheet), rồi **Listing Guard → Kiểm các dòng đang chọn**. Chỉ các dòng đó được
gửi đi kiểm.

### Kiểm cả trang tính

**Listing Guard → Kiểm cả trang tính** kiểm mọi dòng có dữ liệu. Add-on gửi theo lô 200 dòng. Nếu Sheet có nhiều hơn
200 dòng, add-on hỏi trước khi kiểm tiếp — bạn có thể dừng lại, kết quả đã kiểm vẫn giữ nguyên.

### Đọc kết quả

Add-on thêm 3 cột ở cuối bảng:

| Cột | Nội dung |
| --- | --- |
| **LG · Kết quả** | Mức của dòng: **Lỗi** (đỏ), **Nên xem** (vàng), **Ổn** (xanh lá) hoặc **Không đọc được** (xám). Luôn có chữ, không chỉ màu. |
| **LG · Chi tiết** | Câu ngắn bằng tiếng Việt: phát hiện chính của dòng, hoặc "Không có phát hiện." |
| **LG · Kiểm lúc** | Thời điểm kiểm theo giờ UTC, kèm ngày dữ liệu trademark được đối chiếu (ví dụ: `07/12/2026 09:15 UTC (dữ liệu nhãn hiệu 2026-11-11)`). |

Ô bị báo (ví dụ ô tiêu đề quá dài) được gắn **ghi chú** ghi rõ cột và đoạn chữ bị báo. Bạn bấm vào ô có dấu ghi chú để
đọc. Ngoài 3 cột kết quả và các ghi chú đó, add-on không chạm vào Sheet của bạn.

Chạy lại sau khi bạn sửa listing: add-on kiểm lại và ghi đè kết quả cũ, không thêm cột mới.

### Sửa đoán cột sai

Add-on tự đoán mỗi cột là gì từ tên cột (ví dụ cột `Title` là tiêu đề, `Tags` là tag). Nếu đoán sai:

1. Mở **Listing Guard → Cài đặt**, xuống phần ánh xạ cột.
2. Chọn lại cột đúng cho từng trường.
3. Add-on nhớ lựa chọn của bạn **theo tên cột**, nên lần sau mở Sheet khác có cùng tên cột thì vẫn đúng.

### Xoá kết quả

**Listing Guard → Xoá kết quả Listing Guard** chỉ xoá đúng phần add-on đã thêm: 3 cột kết quả, màu ô kết quả và các
ghi chú trên ô bị báo. Dữ liệu và định dạng của bạn không bị đụng tới. Xoá xong, bạn kiểm lại từ đầu bình thường.

## Giới hạn cần biết

- **Tối đa 200 dòng mỗi lô.** Bảng lớn hơn được chia lô; mỗi lần bấm menu Apps Script chỉ chạy tối đa 6 phút. Bảng
  rất lớn thì add-on kiểm từng phần và chạy tiếp được — bạn không mất kết quả đã kiểm, chỉ cần bấm kiểm tiếp khi nó
  hỏi.
- **Key theo client, quota theo client.** Key bạn nhập thuộc về một client (ví dụ cửa hàng). Ai có key là dùng quota
  của client đó: mỗi dòng kiểm mới tốn 1 lượt trong quota tháng của client; dòng kiểm lại từ cache và dòng không đọc
  được không tốn lượt. Đừng chia sẻ key ra ngoài cửa hàng của bạn. Key theo từng người (mỗi người một quota riêng)
  đang được đề xuất, chưa làm — xem ADR-089.
- **Kết quả chỉ là cảnh báo tham khảo**, không phải kết luận pháp lý về việc một nội dung có vi phạm nhãn hiệu hay
  không. Đọc kỹ phần miễn trừ (disclaimer) trong cột chi tiết khi có phát hiện về nhãn hiệu.
- **Cần mạng và cần API đang chạy.** Add-on gọi API qua mạng; nếu API tắt hoặc Console tắt trên server thì kiểm sẽ
  báo lỗi (xem bảng dưới).
- **Chỉ kiểm chữ, không kiểm ảnh.** Ảnh trong listing không được gửi đi hay kiểm.

## Lỗi thường gặp

| Bạn thấy | Nghĩa là gì | Làm gì |
| --- | --- | --- |
| `Key chưa đúng hoặc đã hết hạn. Kiểm tra lại API key trong Cài đặt.` | API trả 401: key sai, thiếu, hoặc key không thuộc client nào. | Nhập lại key trong Cài đặt, rồi bấm Thử kết nối. |
| `Hết quota tháng của cửa hàng (đã dùng 20/20, dùng lại được từ 01/01/2027).` | API trả 429 hết quota. | Đợi tới ngày ghi trong thông báo, hoặc hỏi người vận hành nâng quota. Các dòng đã kiểm vẫn còn kết quả. |
| `Gửi quá nhanh, thử lại sau 2 giây.` | API trả 429 giới hạn tốc độ. | Đợi vài giây rồi kiểm lại; add-on tự thử lại một lần. |
| `Không kết nối được tới API. Kiểm tra địa chỉ API và mạng của bạn.` | Lỗi mạng, hoặc địa chỉ API sai. | Kiểm tra địa chỉ API trong Cài đặt và mạng của bạn, rồi bấm Thử kết nối. |
| `Bảng quá lớn / yêu cầu quá nặng.` | API trả 413: bảng vượt giới hạn 256 KB. | Chia bảng thành nhiều Sheet nhỏ hơn, hoặc bỏ bớt cột không cần kiểm. |
| `Console chưa bật trên server, nên chưa kiểm được bảng.` | API trả 404: server chưa bật Console. | Báo người vận hành bật Console trên server (`LISTING_GUARD_CONSOLE_ENABLED=true`). |
| `Hết 6 phút, đã kiểm được N dòng. Bấm kiểm tiếp để kiểm phần còn lại.` | Apps Script hết thời gian cho phép. | Bấm kiểm tiếp; add-on chạy tiếp từ chỗ đã dừng, không kiểm lại từ đầu. |

## Vận hành (cho người quản trị)

- Key tạo cho client nào thì quota trừ vào client đó. Tạo key riêng cho từng cửa hàng, đừng dùng chung một key cho
  nhiều cửa hàng.
- API `/api/v1` không nằm sau Cloudflare Access (chỉ `/console/*` mới cần Access); add-on chỉ gửi `X-API-Key`.
- Địa chỉ API và key của mỗi người bán lưu trong `UserProperties` của người đó, không nằm trong Sheet nên không lộ
  khi chia sẻ Sheet.
