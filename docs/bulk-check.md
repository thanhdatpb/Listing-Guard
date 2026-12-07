# Kiểm tra hàng loạt trong console

Trang **Kiểm tra hàng loạt** (`/console/bulk`) dành cho người bán viết title, bullet, tag và mô tả trong Google Sheet, mỗi dòng một
listing. Bạn chép nhiều dòng từ Sheet dán vào trang (hoặc tải một file CSV/TSV), chọn mỗi cột là gì, rồi nhận kết quả theo từng dòng
để đọc trên trang, chép ngược vào Sheet hoặc tải về CSV.

Listing Guard chỉ **kiểm tra và gợi ý**. Trang không sửa listing, không đăng lên Etsy hay Amazon và không ghi gì vào Sheet của
bạn: bạn tự dán cột kết quả vào Sheet. Trang cần đăng nhập console (xem [deployment.md](deployment.md#bulk-check-page-adr-029)
cho người vận hành). Quyết định thiết kế nằm trong [ADR-029](adr/ADR-029-console-bulk-check.md).

Trang có hai ngôn ngữ như phần còn lại của console: dùng liên kết ngôn ngữ ở góc trang (hoặc ngôn ngữ mặc định của máy chủ, xem
[ADR-028](adr/ADR-028-console-localization.md)). Hướng dẫn này gọi các nút và trạng thái bằng tiếng Việt: *Đạt*, *Cảnh báo*, *Lỗi* là
OK, Warning, Error trên trang tiếng Anh.

Phần đọc bảng dán, nhận biết dòng tiêu đề, đoán/ánh xạ cột và chuẩn bị dòng chuẩn hóa được dùng chung bởi `RowCheckService` với tab
Listing của `/app/check` ([ADR-087](adr/ADR-087-quick-check-listing.md)). Phần chạy kiểm cũng dùng chung `BulkCheckService`, nên luật,
cache nội dung, trademark, biến thể, plan và quota vẫn có cùng ngữ nghĩa. Trang Console giữ nguyên HTML và hành vi; riêng Listing không
đọc workbook và không lưu bảng dán vào workspace.

> **Ảnh chụp.** Các ô `[Ảnh chụp: ...]` bên dưới là chỗ để ảnh. Chưa chụp được ở lần viết này; khi chụp, đặt file vào
> `docs/images/bulk-check/` với đúng tên ghi trong từng ô và thay ô bằng một ảnh Markdown trỏ tới `images/bulk-check/` cùng tên
> file đó. Dùng listing giả (ví dụ mục `Zibblefrax` của catalog DEMO), không dùng dữ liệu thật của khách. Ảnh của bảng kết quả và của
> chi tiết một dòng đã có ở mục 4 (listing giả, catalog DEMO, giao diện sáng và tối).

## 1. Dán từ Sheet

1. Trong Google Sheet, chọn vùng ô cần kiểm tra (nên kèm dòng tiêu đề) rồi sao chép.
2. Mở **Kiểm tra hàng loạt**, chọn **sàn** (Etsy hoặc Amazon) và tab **Dán từ Sheet**, dán vào ô lớn.
3. Chọn *Dòng đầu là tiêu đề?* — **Tự nhận biết** đoán từ tên các ô của dòng đầu; chọn **Có** hoặc **Không** nếu đoán sai.
4. Bấm **Tiếp tục: chọn cột**.

`[Ảnh chụp: bulk-01-paste.png — tab "Dán từ Sheet" với vài dòng đã dán]`

Ô có xuống dòng hoặc dấu tab bên trong (Sheet đặt chúng trong dấu nháy kép) vẫn được đọc đúng thành **một** ô. Một dòng trống giữa
bảng được giữ nguyên chỗ (xem mục 4). Nếu một dấu nháy kép mở ra mà không đóng, trang báo dòng đó và không kiểm tra gì.

Mỗi lần tối đa **200 dòng dữ liệu** và **1 MB** (người vận hành đổi được). Bảng lớn hơn bị từ chối cả bảng, không bị cắt, vì một bảng
bị cắt sẽ lệch dòng so với Sheet. Hãy chia thành nhiều lần dán.

## 2. Chọn mỗi cột là gì

Trang cho thấy các cột đã được nhận dưới dạng nhãn (ví dụ `A → SKU`, `B → Title`, `C → Tags`) và nút chính **Kiểm tra N dòng** (N là
số dòng sẽ được kiểm tra, không tính dòng trống). Liên kết **Sửa ánh xạ** mở bảng các cột, mỗi cột có vài ô mẫu và một danh sách chọn;
bảng tự mở khi chưa cột nào được nhận hoặc khi có lỗi cần sửa.

`[Ảnh chụp: bulk-02-mapping.png — bước chọn cột với các cột đã được đoán sẵn]`

- **Đoán sẵn.** Trang so tên cột (bỏ dấu, bỏ hoa thường) với một danh sách tên tiếng Anh và tiếng Việt: `title`, `tiêu đề`, `tags`,
  `tag 1`, `bullet 1` đến `bullet 5`, `mô tả`, `brand`, `thương hiệu`, `sku`, `giá`, `số lượng`... Cột nào không khớp tên nào thì để
  **Bỏ qua**; trang không tự bịa nghĩa cho cột lạ, và nội dung cột bỏ qua không được kiểm tra, không được gửi đi đâu.
- **Sửa nếu sai.** Bạn đổi danh sách chọn của bất kỳ cột nào. Mỗi mục chỉ nhận một cột (tiêu đề, mô tả, giá...), trừ các mục có nhiều
  giá trị. Gán một mục cho hai cột, hoặc không chọn cột nào cho listing, thì trang báo lý do và quay lại bước này.
- **Nhiều giá trị.** *Tag* (Etsy), *chất liệu* và *bullet* (Amazon): gán **nhiều cột** (Tag 1, Tag 2, Tag 3) thì mỗi cột là một giá
  trị; gán **một cột** chứa cả danh sách thì chọn dấu tách bên dưới (xuống dòng, dấu phẩy, dấu chấm phẩy hoặc `|`).
- **SKU** không phải trường của listing; nó chỉ dùng để gọi tên dòng trong kết quả.
- **Nhớ lần sau.** Tick ô *Nhớ cách chọn cột này* thì tài khoản của bạn nhớ cách chọn theo **tên tiêu đề cột** (kể cả khi lần sau các
  cột đổi thứ tự) và áp dụng trước khi đoán. Chỉ lưu tên cột và mục đã chọn, **không lưu nội dung ô nào**. Bỏ tick thì không lưu.

Giá phải là số thập phân thường (`19.99`, dấu chấm, không ký hiệu tiền tệ, không dấu phân cách hàng nghìn) và số lượng phải là số
nguyên, như ở trang *Check listing* và `batch-check`. Dòng nào không đọc được sẽ ghi **Không đọc được** kèm lý do, không bị kiểm tra
và không tốn quota; các dòng khác vẫn chạy. Ô trống nghĩa là trường đó vắng, và quy tắc sẽ báo là thiếu.

### Phạm vi kiểm tra: nội dung hay đầy đủ

Sheet viết title, tag và mô tả thường không có cột `category`, `who_made`, `when_made`, `price` hay `quantity`: những trường đó điền
trên sàn khi tạo listing. Kiểm đầy đủ báo "Thiếu trường bắt buộc" ở **mọi** dòng của bảng như vậy và che mất lỗi thật (title quá dài, tag
quá dài, nhãn hiệu). Vì thế bước chọn cột có thêm mục **Phạm vi kiểm tra** ([ADR-052](adr/ADR-052-content-scope-for-sheet-checks.md)):

![Bước chọn cột với mục Phạm vi kiểm tra](images/pilot-seller-scope.png)

| Phạm vi | Làm gì |
| --- | --- |
| **Kiểm nội dung (chỉ các cột có trong bảng)** | Trường bắt buộc mà bảng **không có cột** không bị báo thiếu. Mọi quy tắc khác (độ dài, tag, ký tự, từ cấm, nhãn hiệu, watchlist, biến thể) chạy như thường. Cột **có** trong bảng mà ô trống vẫn là lỗi. |
| **Kiểm đầy đủ để đăng** | Như trước đây: mọi trường bắt buộc đều được kiểm; trường nào bảng không có cột sẽ báo thiếu. Dùng khi chuẩn bị đăng. |

- **Mặc định.** Kiểm nội dung khi máy chủ chạy profile pilot (`listing-guard.console.pilot=true`), kiểm đầy đủ ở mọi trường hợp khác. Người
  vận hành đặt lại bằng `LISTING_GUARD_CONSOLE_BULK_DEFAULT_SCOPE` (`content` hoặc `full`; xem [deployment.md](deployment.md)). Tick *Nhớ
  cách chọn cột này* thì tài khoản nhớ cả phạm vi cùng cách chọn cột, và lựa chọn đó thắng mặc định.
- **File nhận ra** (xuất từ Etsy, flat file Amazon) luôn được kiểm đầy đủ: cột của định dạng đó là cột của chính nó, không có cột nào để
  thiếu. Trang **Check listing** và API `/api/v1/checks` không có phạm vi và luôn kiểm đầy đủ.
- **Kết quả kiểm nội dung khác ở bốn điểm.** (1) Một ghi chú cho cả bảng, không phải mỗi dòng một phát hiện: "Bảng không có cột: price,
  quantity, who_made, when_made, category — chưa kiểm các trường này." (2) Dòng sạch ghi **Đạt (nội dung)**, không phải *Đạt*: nó không
  có nghĩa là listing sẵn sàng đăng, và phần tóm tắt của dòng ghi "[chưa kiểm: …]". (3) Khối dán vào Sheet và file CSV có thêm cột thứ ba,
  **Phạm vi**. (4) Kết quả được lưu với độ sẵn sàng *Chỉ kiểm nội dung* (không điểm, không "sẵn sàng") và không bao giờ được dùng lại cho
  kiểm đầy đủ, hay ngược lại; kiểm cùng bảng ở phạm vi kia tốn thêm một đơn vị quota cho quy tắc listing.
- **Báo cáo pilot** đếm hai phạm vi riêng và chỉ hiện bảng kiểm nội dung khi kỳ báo cáo có lượt kiểm như vậy.

Ví dụ đo thật: [`docs/samples/sheet-content-sample.tsv`](samples/sheet-content-sample.tsv) có tám listing tự đặt với bốn cột `SKU`, `Title`,
`Description`, `Tags`. Kiểm đầy đủ: **8/8 dòng Lỗi** (thiếu `price`, `quantity`, `who_made`, `when_made`, `category`). Kiểm nội dung: **3
dòng Lỗi** (title 159 ký tự, tag 26 ký tự, mô tả trống), 2 dòng Cảnh báo (tag trùng, "Free Shipping" trong title) và 3 dòng Đạt (nội
dung). Test `SheetContentSampleIntegrationTest` chạy đúng tệp này và giữ các số trên.

## 3. Tải file

Tab **Tải file** nhận `.csv`, `.tsv` hoặc `.txt` mã hóa UTF-8, dòng đầu là tiêu đề (trong Google Sheets: *Tệp, Tải xuống, Giá trị
phân tách bằng dấu phẩy*).

`[Ảnh chụp: bulk-03-file.png — tab "Tải file"]`

- File **xuất từ Etsy**, **flat file của Amazon** hoặc **file sản phẩm Shopify** (định dạng thử nghiệm, xem [adapters.md](adapters.md))
  được nhận ra từ dòng tiêu đề và kiểm tra ngay, bằng chính các cột của định dạng đó; bạn không phải chọn cột. Trang nói rõ file được
  nhận là định dạng nào. Nếu định dạng thuộc sàn khác với sàn bạn chọn, trang dừng và nói như vậy.
- File **khác** đi qua bước chọn cột như khi dán; dấu phân cách (tab, phẩy hoặc chấm phẩy) được tìm từ dòng đầu.
- Flat file Amazon có dòng cha/con, nhưng định dạng đó chưa đọc thuộc tính biến thể nên **không kiểm tra biến thể**; trang nói rõ
  điều này. Muốn kiểm tra biến thể, dán bảng có cột *SKU cha* và các cột thuộc tính (mục 5).

## 4. Đọc kết quả

![Kết quả kiểm tra hàng loạt, giao diện sáng](images/console/bulk-result-light.png)
![Kết quả kiểm tra hàng loạt, giao diện tối](images/console/bulk-result-dark.png)

Đầu thẻ kết quả có các nhãn tóm tắt: số dòng, **Lỗi**, **Trademark** (số dòng có phát hiện nhãn hiệu; tính riêng nên một dòng có thể vừa
Lỗi vừa Trademark), **Cảnh báo**, **Đạt** và **Chưa kiểm tra hoặc bỏ qua**.

Bảng có một dòng cho mỗi dòng bạn đã dán, **đúng thứ tự**: số dòng gốc (dòng của văn bản nơi hàng đó bắt đầu, dòng tiêu đề là dòng 1),
SKU nếu có, trạng thái, số phát hiện và phát hiện chính. Dấu thoi đỏ đứng trước phát hiện chính khi đó là lỗi hoặc rủi ro nhãn hiệu cao.

| Trạng thái | Nghĩa |
| --- | --- |
| **Đạt** | Không quy tắc listing nào tìm thấy lỗi hay cảnh báo. Không phải lời xác nhận của sàn, và không nói gì về nhãn hiệu nếu dòng ghi "Chưa kiểm tra nhãn hiệu". |
| **Đạt (nội dung)** | Như *Đạt*, nhưng chỉ cho các cột có trong bảng (kiểm nội dung): các trường bắt buộc bảng không có cột **chưa được kiểm**, nên không có nghĩa là sẵn sàng đăng. |
| **Cảnh báo** | Có cảnh báo của quy tắc hoặc của nhóm biến thể, rủi ro nhãn hiệu mức trung bình hoặc cao, hoặc một phần kiểm tra chưa đầy đủ (kết quả chưa đầy đủ không bao giờ được đọc là sạch). |
| **Lỗi** | Một quy tắc tìm thấy lỗi (ERROR). |
| **Không đọc được** | Dữ liệu dòng sai (ví dụ giá `19,99`); không kiểm tra, không tốn quota. |
| **Chưa kiểm tra** | Không kiểm tra được dòng này: hết quota tháng, gói không gồm chức năng, hoặc kiểm tra gặp lỗi. Lý do ghi ở dòng. |
| **Dòng trống** | Dòng toàn ô trống, bỏ qua nhưng giữ chỗ. |

Phát hiện chính là cái đầu tiên trong thứ tự: lỗi quy tắc, rủi ro nhãn hiệu cao, cảnh báo quy tắc, cảnh báo biến thể, rủi ro nhãn hiệu
trung bình, thông tin, rủi ro nhãn hiệu thấp. **Lọc** theo trạng thái bằng các nút phía trên bảng (cần JavaScript; không có thì mọi dòng
đều hiện). Bấm **Chi tiết** ở cuối dòng để mở chi tiết ngay dưới dòng đó (không cần JavaScript; bấm **Đóng chi tiết** hoặc nút Quay lại của trình
duyệt để đóng; mỗi lúc mở một chi tiết).

![Chi tiết một dòng, giao diện sáng](images/console/bulk-detail-light.png)
![Chi tiết một dòng, giao diện tối](images/console/bulk-detail-dark.png)

Chi tiết có hai cột. Bên trái là **nội dung listing đã kiểm tra**: title với chữ bị phát hiện được tô (nền vàng nhạt cho nhãn hiệu, nền
đỏ nhạt cho lỗi), tag dạng chip (chip bị gắn cờ có hình thoi hoặc tam giác, và chữ cho người đọc màn hình), phần đầu mô tả, điểm sẵn
sàng đăng dạng thanh tiến độ, và kết quả nhãn hiệu kèm lời tuyên bố của catalog nhãn hiệu. Bên phải là **một thẻ cho mỗi phát hiện**:
mức và rule id, thông điệp, quy tắc kiểm tra điều gì, bằng chứng, gợi ý và (nếu có) gợi ý sửa đã được kiểm chứng, nguồn của ngưỡng và
mức xác minh, rồi ba nút phản hồi *Đúng*, *Báo nhầm*, *Không hữu ích*. Gợi ý sửa chỉ để đọc; trang không áp dụng nó. Nội dung listing
chỉ có trong trang vừa nhận được; nó không được lưu.

### Chép kết quả ngược vào Sheet

Bấm **Sao chép cột kết quả**. Khối được chép có hai cột, *Trạng thái* và *Tóm tắt*, mỗi dòng của bảng một dòng, **cùng thứ tự với
bảng đã dán**. Bảng có dòng tiêu đề thì khối bắt đầu bằng một dòng tiêu đề cho hai cột; dòng trống của bảng là dòng trống của khối,
nên kết quả không bao giờ lệch hàng. Trong Sheet, dán vào **ô đầu tiên của hai cột trống** ngay cạnh bảng gốc, cùng hàng với dòng đầu
bạn đã chép (dòng tiêu đề nếu có). Khi kiểm nội dung, khối có **ba cột** (thêm *Phạm vi*, ghi "Kiểm nội dung") nên dán vào ba cột trống;
file CSV cũng có cột đó. Kiểm đầy đủ giữ hai cột như trước.

`[Ảnh chụp: bulk-05-copy-back.png — Sheet với hai cột kết quả đã dán cạnh bảng gốc]`

Nếu trình duyệt không cho sao chép bằng nút, mở mục *Cột kết quả để dán vào Sheet*, chọn nội dung trong ô và sao chép tay. Nút **Tải
CSV kết quả** tải một file CSV UTF-8 (có BOM, nên Excel đọc đúng tiếng Việt) với số dòng, SKU, trạng thái, số phát hiện và tóm tắt.
Ô nào bắt đầu bằng `=`, `+`, `-` hoặc `@` được thêm dấu nháy đơn ở đầu để Sheet không chạy nó như công thức.

## 5. Biến thể (tùy chọn)

Nếu bảng có cột **SKU cha** (và, với Amazon, cột **Variation theme** ở dòng cha), các dòng có cùng SKU cha là một nhóm biến thể và được
kiểm tra như `POST /api/v1/variation-checks`. Đánh dấu các cột như *Màu*, *Size* là **Thuộc tính biến thể**; tên thuộc tính là tên
cột. Với Etsy, listing là cha của chính nó và các tên thuộc tính là các loại biến thể. Với Amazon, dòng cha là dòng có SKU bằng SKU
cha (nếu bảng có). Phát hiện của nhóm hiện ở dòng mà nó nêu; mỗi nhóm tốn thêm một đơn vị quota khi quota bật.

## 6. Quota, gói và những gì được lưu

- Trang gọi đúng các dịch vụ mà API và `batch-check` gọi: `/checks`, `/trademark-checks` và, khi có nhóm biến thể,
  `/variation-checks`. Khi gói/quota được bật ([ADR-013](adr/ADR-013-client-plans-and-monthly-quota.md)), mỗi kết quả **mới** tốn một đơn
  vị, một listing đã kiểm tra trước đó thì miễn phí; bước chọn cột cho biết tối đa bao nhiêu đơn vị. Cần gói có `listing-rules`; gói
  không có `trademark-risk` hoặc `variation-checks` thì phần đó ghi "chưa kiểm tra" còn các phần khác vẫn chạy.
- Hết quota **trước khi chạy**: trang báo và không kiểm tra dòng nào. Hết **giữa chừng**: các dòng đã có kết quả lưu vẫn được trả lời,
  các dòng còn lại ghi *Chưa kiểm tra*; chạy lại sau khi quota đặt lại, phần đã lưu không tốn thêm.
- Chưa nạp catalog nhãn hiệu trên máy chủ: quy tắc listing vẫn chạy và trang ghi "chưa kiểm tra nhãn hiệu" ở mọi dòng.
- **Không lưu nội dung bạn dán hay file bạn tải lên.** Văn bản chỉ nằm trong yêu cầu và quay lại trình duyệt của bạn giữa hai bước; bảng
  kết quả chỉ được dựng cho phản hồi và không được giữ. Phần được lưu là kết quả kiểm tra như mọi lần kiểm tra khác (mã băm đầu vào và
  bằng chứng ngắn, hết hạn theo thời hạn lưu hiện có) và cách chọn cột bạn nhớ (tên cột và mục, không có nội dung).

## Gỡ rối

| Hiện tượng | Cách xử lý |
| --- | --- |
| "vượt giới hạn 200 dòng" | Chia bảng thành các lần dán nhỏ hơn, hoặc nhờ người vận hành tăng `LISTING_GUARD_CONSOLE_BULK_MAX_ROWS`. |
| "không phải UTF-8" | Lưu lại file thành CSV UTF-8 rồi tải lại. |
| Kết quả bị lệch hàng so với Sheet | Dán vào đúng ô đầu tiên, cùng hàng với dòng đầu bạn đã chép. Khối kết quả có đúng một dòng cho mỗi dòng bảng (cộng một dòng tiêu đề nếu bảng có). |
| Một cột bị bỏ qua dù tên đúng | Tên chưa có trong danh sách đoán; chọn tay một lần và tick *Nhớ cách chọn cột này*. |
| "Không đọc được" ở cột giá | Dùng dấu chấm thập phân, bỏ ký hiệu tiền tệ và dấu phân cách hàng nghìn. |
