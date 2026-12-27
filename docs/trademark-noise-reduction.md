# Giảm nhiễu cảnh báo trademark (ADR-082 §1, ADR-088, ADR-114, ADR-115, ADR-122, ADR-129, ADR-130, ADR-131, ADR-134, ADR-135, ADR-138, ADR-139)

### Lưu kết quả và kiểm tra trang Trademark

Từ [ADR-143](adr/ADR-143-lighter-checks.md), ứng dụng lưu tối đa mười ví dụ thông tin từ catalog cùng số còn lại theo quy tắc.
Các nhãn cần để giải thích cảnh báo vẫn được giữ. Kết quả đầy đủ của API có khóa riêng.
Sau bảy ngày chỉ dọn sớm lần kiểm listing đã có kết quả đầy đủ mới hơn và không còn tham chiếu cần giữ.

Trên VPS đã cập nhật, chạy `bash scripts/vps/trademark-setup.sh check` để xem cài đặt còn thiếu.
Để hiện trang, cần `LISTING_GUARD_APP_TRADEMARK_ENABLED=true`, `LISTING_GUARD_WORKSPACE_ALERTS_MODE=project`
và các thành phần workspace, console, audit, projects. Khi tắt, chỉ chủ tài khoản thấy mục này cùng lời giải thích.
Ngày dữ liệu theo catalog đang phục vụ. Nếu chưa có listing đang bán và không có cảnh báo cần sửa ngay,
liên kết bản nháp chỉ tính những listing người xem có quyền xem.

## Bản 2026-12m đang phục vụ khi bật giảm nhiễu

[ADR-144](adr/ADR-144-names-in-prose.md) đọc theo chỗ đứng của chữ: cụm từ đời thường trong câu không phải tên tác phẩm, chữ như "season" chỉ tính khi đứng gần tên,
không ghép tên qua dấu câu, và tên hãng áo phôi, hãng vận chuyển, cách thanh toán, mạng xã hội hay điện thoại mà ốp dùng được thì chỉ để ghi nhận hoặc "Nên xem".
Quay lại bằng `LISTING_GUARD_TRADEMARK_NOISE_REDUCTION_RULESET=classpath:rulesets/trademark-risk-2026-12l.yaml` rồi tạo lại api.

## Bản 2026-12l

[ADR-141](adr/ADR-141-joined-names.md) nhận tên viết liền, tách từ và lỗi chính tả.
[ADR-142](adr/ADR-142-titles-and-lines.md) xét ngữ cảnh và hai nhóm Nice cho tên phim dùng từ thường.
Quay lại bằng `LISTING_GUARD_TRADEMARK_NOISE_REDUCTION_RULESET=classpath:rulesets/trademark-risk-2026-12k.yaml` rồi tạo lại api.


Mặc định **tắt**. Bật thì lượt quét dùng ruleset `trademark-risk-2026-12m` (12b, rồi 12c của ADR-088, 12e của ADR-114, 12f của ADR-115, 12g của ADR-122, 12h của ADR-129, 12i của ADR-130 và ADR-131, 12j của ADR-134 và ADR-135, 12k của ADR-138 và ADR-139, 12l của ADR-141 và ADR-142, 12m của ADR-144; mỗi bản chép bản trước và thêm luật): một phát hiện catalog trùng **chính xác một từ tiếng Anh thông thường**, của nhãn đăng ký
**ngoài Nice Class của listing**, xuống mức INFO trong kho listing. Đây là heuristic nội bộ, chưa được kiểm chứng (`source: unverified`), không phải kết luận pháp lý.

## Khi nào hạ xuống INFO

Đủ **cả năm** (thiếu điều kiện hay dữ liệu nào thì giữ mức):

1. khớp chính xác một từ (không phải cụm, không phải khớp mờ);
2. từ có trong danh sách và không có trong `protected_words` của ruleset;
3. biết Nice Class của listing, nhãn có Nice Class, không class nào chung;
4. từ không đứng ở `brand`, `shop_name`, và không xuất hiện trong brand hay tên shop của listing;
5. nhãn không nằm trong watchlist.

## Từ chung trùng loại hàng xuống Nên xem (ADR-088, pack 12c)

Biến thể noise `trademark-risk-2026-12c` (bản sao của 12b, thêm `product_type_word_note`) hạ một phát hiện catalog HIGH trùng
chính xác **một từ** xuống MEDIUM ("Nên xem"), kèm câu giải thích, khi từ có trong danh sách từ chung **và** Nice Class của nhãn
chung ít nhất một class với Nice Class của listing, từ không đứng ở `brand` hay `shop_name`. Không hạ khi từ nằm trong watchlist,
khớp nguyên nhãn nhiều từ, hay nhãn đúng class mà từ không phải từ chung. Đây là luật còn treo từ ADR-082, nay đã có; danh sách từ
chung vẫn là danh sách có phiên bản của ADR-082, không cần thêm mục `product_type_words` trong ruleset.

**Watchlist là chặn cứng:** khi cờ bật, phát hiện watchlist luôn `HIGH`. File cài đặt watchlist (`listing-guard.trademark.watchlist.settings`) có `minimum_risk`
thấp hơn `HIGH` thì api **từ chối khởi động**; allowlist và hồ sơ rule của project không bỏ qua hay hạ mục watchlist.

Ngoài ra, nhãn ngoài Nice Class của listing hạ một bậc (ADR-009), kể cả cụm nhiều từ và khớp mờ; không áp ở `brand`, `shop_name`, không áp cho khớp watchlist. Phát hiện
vì thế xuống LOW cũng được giữ ở mức INFO. INFO: thấy trong panel, không tô, không chặn cổng, không mở cảnh báo. Cảnh báo đang mở mà phát hiện thành INFO được hệ thống
đóng (`noise_reduction`), không gửi e-mail, không tính là đã xử lý trên bảng số liệu; nếu phát hiện trở lại HIGH/MEDIUM thì cảnh báo mở lại.

## Chữ in trên sản phẩm và nhãn dài (ADR-114, pack 12e)

- **Một từ tiếng Anh thông thường in trên thiết kế** (`design_text`, `image_ocr`, kiểm thiết kế) trùng nhãn trong catalog: từ "Cần sửa ngay" xuống "Nên xem", kèm câu
  giải thích. Không bao giờ thấp hơn, không ẩn. Danh sách là `common-words-sco-s60-v1` có sẵn trong mã (có từ 3–4 chữ như `love`, `mom`, `beer`), không phải danh sách
  nạp vào bảng ở dưới. Không áp cho cụm từ hai từ trở lên, `protected_words`, `famous-marks.v1.txt` và watchlist. Ở title, mô tả và các trường khác, mức không đổi.
- **Nhãn 4 đến 8 từ** nay được khớp chính xác; khớp mờ vẫn dừng ở 3 từ. Cùng một chỗ, cùng mức thì phát hiện của nhãn dài được giữ.
- **Quay về 12c:** `LISTING_GUARD_TRADEMARK_NOISE_REDUCTION_RULESET=classpath:rulesets/trademark-risk-2026-12c.yaml` rồi khởi động lại api. Danh sách từ dùng chung, không
  phải nạp lại. Mỗi lần đổi, kho được rà lại một lượt.
- Số đo trước và sau: [báo cáo 2026-12-22](eval/long-marks-and-printed-text-2026-12-22.md).

## Tên nổi tiếng (ADR-115, pack 12f)

- Luật `famous_name` tìm tên trong bốn danh sách có sẵn trong mã: nhân vật, đội thể thao Mỹ, cụm từ sự kiện, và 4.599 nhãn Wikidata. Chạy cả khi **chưa phục vụ catalog**,
  ở các trường của listing, `design_text`, `image_ocr` và kiểm thiết kế.
- **Cần sửa ngay:** nhân vật đặc trưng, tên đầy đủ của đội, cụm sự kiện mà danh sách đề nghị như vậy, và tên cần ngữ cảnh (ví dụ Belle, Giants) khi cùng listing hay cùng
  ảnh có tên tác phẩm, chủ sở hữu hoặc môn thể thao. Không có ngữ cảnh thì tên loại này không được báo.
- **Nên xem:** thương hiệu, tác phẩm, nhân vật của Wikidata và tên người thật.
- Câu của phát hiện nói đây là tên trong danh sách, không phải kết quả tra cứu đăng ký; không có số serial. Allowlist của project áp dụng. Cùng một chỗ với catalog thì chỉ
  giữ một phát hiện, mức cao hơn.
- **Quay về 12e** (không có tên nổi tiếng): `LISTING_GUARD_TRADEMARK_NOISE_REDUCTION_RULESET=classpath:rulesets/trademark-risk-2026-12e.yaml`.
- Số đo: [báo cáo 2026-12-22](eval/famous-names-2026-12-22.md).

## Khẩu hiệu, tên sản phẩm, biệt danh (ADR-122, pack 12g)

- Cùng luật `famous_name`, thêm danh sách thứ năm gồm 166 mục: khẩu hiệu quảng cáo, tên sản phẩm của thương hiệu lớn, biệt danh và tên cổ động viên của câu lạc bộ và đội
  Mỹ, câu nói nổi tiếng trong phim và game. Mọi mục đều là `unverified`: soạn từ hiểu biết chung, chưa đối chiếu với sổ đăng ký nào.
- **Cần sửa ngay:** cụm đủ đặc trưng (ví dụ "Just Do It", "Iron Throne").
- **Nên xem:** cụm cũng dùng trong tiếng Anh thường ngày (ví dụ "Who Dat", "Life Is Good"). Lên "Cần sửa ngay" khi listing hay thiết kế có tên chủ sở hữu hoặc môn thể thao;
  từ đó có thể ở title hoặc ở ảnh khác, còn cụm ở trên ảnh.
- Chỉ khớp nguyên cụm, đúng từng từ. Allowlist của project áp dụng.
- **Quay về 12f** (không có danh sách này): `LISTING_GUARD_TRADEMARK_NOISE_REDUCTION_RULESET=classpath:rulesets/trademark-risk-2026-12f.yaml`.
- Số đo: [báo cáo 2026-12-23](eval/slogans-and-nicknames-2026-12-23.md).

## Từ cho biết tên đó của ai, ở bất kỳ đâu trong listing (ADR-129, pack 12h)

- Tên nhân vật hay tên đội mà cũng là từ thường (Belle, Giants) lên **Cần sửa ngay** khi tên tác phẩm, chủ sở hữu, giải đấu, môn thể thao hoặc tên đầy đủ của đội đứng ở **bất kỳ chỗ nào**
  của cùng listing hay cùng thiết kế: title, bullet, mô tả, tag, "Chữ in trên thiết kế"; tên nằm trên thiết kế thì chữ đọc được trên ảnh cũng tính. Chính cái tên đó, viết lại lần nữa, không tính.
- Tên thành phố chỉ tính cho biệt danh không phải từ thường: "Steelers" với "Pittsburgh" thì có, "Wild" với "Minnesota" thì không.
- "Barça" (tiếng Tây Ban Nha `barca` là con thuyền) và "War Eagle" đứng một mình chỉ còn **Nên xem**, không chặn xuất. Có câu lạc bộ, trường hoặc môn thể thao đi kèm thì là **Cần sửa ngay**.
- "Peter Parker" là **Cần sửa ngay**. "Onesie" vẫn là **Nên xem**, câu hướng dẫn nay nói viết "baby bodysuit" nếu chỉ muốn nói loại sản phẩm.
- **Cần theo dõi:** biệt danh đội là từ rất thường (Wild, Heat, Liberty, Sun) lên "Cần sửa ngay" khi listing có tên môn thể thao của đội, ví dụ áo "Stay wild" có tag "hockey mom". Ghi lý do không
  mở được cổng xuất; dùng allowlist của project, và bấm "Báo nhầm" để có số liệu.
- **Quay về 12g:** `LISTING_GUARD_TRADEMARK_NOISE_REDUCTION_RULESET=classpath:rulesets/trademark-risk-2026-12g.yaml` rồi khởi động lại api. Mỗi lần đổi, kho được rà lại một lượt.
- Số đo: [báo cáo 2026-12-24](eval/name-cues-2026-12-24.md).

## Từ thường trong catalog thật (ADR-130, pack 12i)

Với catalog USPTO thật (hơn một triệu nhãn) gần như listing nào cũng "Cần sửa ngay", vì THE, TO, WASH, 20... đều là nhãn một từ còn hiệu lực. Pack 12i hạ theo **từ**:

| Nhãn trong catalog | Title, tag, brand, tên shop, chữ in | Bullet, mô tả, search terms |
| --- | --- | --- |
| một từ thường | chỉ ghi nhận; "Nên xem" khi là toàn bộ chữ in | chỉ ghi nhận |
| một từ vừa là tiếng Anh thường vừa là thương hiệu nổi tiếng (shell, delta) | Nên xem | Nên xem |
| cụm toàn từ thường, ít nhất hai từ mang nghĩa, cùng Nice Class | Nên xem; bốn từ trở lên: Cần sửa ngay | chỉ ghi nhận |
| cụm toàn từ thường, trường hợp khác; khớp gần giống nhãn toàn từ thường | chỉ ghi nhận | chỉ ghi nhận |

Từ thường là: từ tiếng Anh (SCOWL), từ viết hoa thường gặp (thứ, tháng, lễ, dân tộc), từ ngữ pháp, từ viết tắt, đơn vị, từ tả hàng POD (cả `eco`, `usa`), tên tiểu bang Mỹ, tên người phổ biến, mọi từ một hai chữ cái và mọi con số. **Không bao giờ** là từ thường: `protected_words`, `famous-marks`, watchlist; brand hay tên shop mà cả trường là nhãn thì giữ mức như trước. Mỗi listing giữ mười ví dụ "Chỉ ghi nhận" và một dòng nói còn bao nhiêu.

## Tìm gần giống nhanh hơn, và thương hiệu viết sai (ADR-131, pack 12i)

- Chỉ cụm có ít nhất một từ **bốn chữ trở lên không phải từ thường** mới được tìm gần giống. Cụm nằm trong brand hay tên shop của chính listing thì không. Kết quả tìm được giữ trong bộ nhớ (tối đa 100.000 cụm, không ghi log).
- Thương hiệu nổi tiếng viết sai (N I K E, Nik3, Vanz, Nkie, Pumma, Samsumg; danh sách `misspelled-brands.v1`, 57 tên, `unverified`) là **Cần sửa ngay**, bất kể loại hàng; câu cảnh báo nói viết gần giống tên nào. Từ thường không bao giờ bị coi là viết sai ("Channel" không phải Chanel). Allowlist của project áp dụng.
- Đo với catalog thật: 20/301 listing sạch "Cần sửa ngay" (trước 301), 312/339 listing rủi ro còn được báo; p95 mỗi listing 0,38 giây (trước 6,9) ([ADR-131](adr/ADR-131-faster-similar-search-and-misspelled-brands.md)).
- Brand của chính người bán mà là nhãn còn hiệu lực vẫn "Cần sửa ngay" ở trường brand: thêm vào allowlist của project.
- **Quay về 12h:** `LISTING_GUARD_TRADEMARK_NOISE_REDUCTION_RULESET=classpath:rulesets/trademark-risk-2026-12h.yaml` rồi khởi động lại api. Mỗi lần đổi, kho được rà lại một lượt.
- Sau khi bật hay đổi bản, xem khối **Chất lượng kiểm** ở "Quản trị → Tổng quan" hoặc `trademark-setup.sh check`: tỉ lệ từng mức và nguyên nhân giữ lại nhiều listing nhất ([ADR-132](adr/ADR-132-the-server-shows-how-well-the-check-does.md)). Kiểm nhãn hiệu được đếm riêng với trường thiếu và quy tắc sàn, và lead trả lời "Báo nhầm" được ngay trên trang nguyên nhân; `scripts/vps/measure-listings.sh` đếm các listing đã lưu theo mức và nguyên nhân mà không in nội dung ([ADR-137](adr/ADR-137-clearer-import-and-quality-screens.md)).

## Loại hàng của listing và từ mà catalog cho là từ thường (ADR-134, từ pack 12j)

12j không được phục vụ riêng vì không qua ngưỡng đo ([ADR-134](adr/ADR-134-the-classes-of-a-product-and-words-the-catalog-shows.md)); các điểm dưới đây được phục vụ trong 12k. Quay về 12i để bỏ chúng.

Với 12j và 12k:

- **Nice Class của listing** lấy theo thứ tự: product type của template (thêm nhiều loại hàng POD của Amazon); với Etsy, category của listing; nhóm mặc định của project; tên sản phẩm trong title khi title chỉ nêu **một** loại hàng.
  Bảng category Etsy và danh sách tên sản phẩm soạn từ trí nhớ, chưa đối chiếu (`unverified`). Panel của listing ghi "Nhóm Nice của listing này: …, theo …".
- **Chữ in trên thiết kế** của listing được kiểm với đúng các nhóm đó. Trang kiểm thiết kế có ô chọn **Sản phẩm** (chọn được nhiều), giữ cùng thiết kế khi giao cho người bán. Không chọn thì như trước.
- **Từ đứng trong từ 40 nhãn nhiều từ khác nhau trở lên** của catalog đang phục vụ (pickleball, nana, irish, camo...) được coi là từ thường, trừ brand và tên shop của listing, watchlist, `protected_words`, `famous-marks` và các danh sách tên nổi tiếng.
  Số đếm được tính một lần cho mỗi bản catalog, lúc nhập hoặc kích hoạt; bản nhập trước đó: `docker compose run --rm admin catalog word-counts` rồi khởi động lại api (trên VPS `scripts/vps/trademark-setup.sh words` làm cả hai). Chưa đếm thì api ghi cảnh báo và kiểm như trước.
- **"One Piece"** chỉ là nhân vật khi có ngữ cảnh (anime, manga, Luffy, Straw Hat, pirate). Không có thì "Nên xem" khi viết đúng "One Piece" hay "ONE PIECE" ở title, tags hoặc chữ in; "arrives in one piece" và "one piece swimsuit" không báo gì.

## Tên trường đại học Mỹ, quân chủng, tổ chức và người nổi tiếng (ADR-135, từ pack 12j)

Pack 12j (và 12k) còn đọc ba danh sách mới và bản 3 của danh sách câu nổi tiếng ([ADR-135](adr/ADR-135-names-of-colleges-services-organisations-and-people.md)). Mọi mục đều ghi nguồn và `unverified`; phần lấy từ Wikidata (CC0)
được dựng bằng `scripts/build-us-names.py`, phần còn lại viết tay.

| Thấy gì | Mức |
| --- | --- |
| Tên đội hay tên trường đại học; trường hoặc biệt danh đứng cạnh nhau, hoặc câu cổ vũ (MICHIGAN FOOTBALL kèm GO BLUE) | Cần sửa ngay |
| Biệt danh là từ thường đứng cạnh môn thể thao hay tên bang; tên viết tắt đứng một mình; biệt danh nhiều trường dùng chung | Nên xem |
| Army, Navy, Air Force, Marine Corps, Space Force, Coast Guard, National Guard và cụm gia đình (army dad, navy mom) | Nên xem, kèm câu nói quân chủng cấp phép tên của họ |
| Girl/Boy Scouts, Red Cross, hội sinh viên chữ Hy Lạp; "cookie dealer" đứng cạnh từ về Scouting | Cần sửa ngay |
| Họ tên đầy đủ của người nổi tiếng ở title, tags hay chữ in (ở ô khác: Nên xem) | Cần sửa ngay |
| Tên một từ (Drake, Prince) đứng cạnh từ về nghề của họ | Nên xem |

"Army green", "navy blue", "air dry", "Red Cross stitch" không báo gì. "Let It Go" chỉ báo khi có từ về phim hoặc ca sĩ. Trang "Chất lượng kiểm" xếp nguyên nhân ở ô thương hiệu lên đầu, để lead cho phép
thương hiệu của chính shop trong dự án.

## Tên nổi tiếng đứng trước từ thường (ADR-138, pack 12k)

Bản `trademark-risk-2026-12k` là 12j cộng các điểm dưới đây ([ADR-138](adr/ADR-138-a-famous-name-is-never-lost-among-ordinary-words.md)) và mục "Ít phát hiện hơn" bên dưới.

- Tên nổi tiếng ở **title, tags hoặc chữ in** là "Cần sửa ngay", kể cả khi toàn từ thường (STAR WARS), khi nhãn khác nhóm (ELSA trên áo, NFL trên cốc) hay catalog không có nhãn. Ở ô khác: "Nên xem".
- Tên **một từ** chỉ là tên nổi tiếng khi không phải từ thường (đứng trong ít hơn 10 nhãn nhiều từ của catalog, hoặc nằm trong danh sách ngoại lệ có ghi lý do). Từ thường cũng là tên (Target, Apple, Shell, Coach,
  Frozen, Wicked, Prince, Mario, Stitch) là "Nên xem" ở title, và "Cần sửa ngay" khi có từ cùng lĩnh vực (Elsa với Frozen; Luigi, Nintendo với Mario).
- Tên cũng là con vật, đồ vật hay địa điểm (Puma, Jaguar, Subway, Black Panther) đứng cạnh từ của nghĩa đó (mountain lion, jungle, train) là "Nên xem", kèm câu nói vì sao.
- "Case for iPhone", "compatible with Samsung" là "Nên xem": đó là thứ hàng vừa với máy nào.
- Câu của phát hiện nói đây là tên nổi tiếng, loại tên (phim, thương hiệu, đội...), và cách làm: bỏ, hoặc chỉ giữ khi shop có giấy phép. Câu chỉ nhắc nhãn của catalog khi catalog có đúng cụm đó.
- Danh sách mới: `famous-entities.v3` (8.040 tên Wikidata, CC0), `famous-people.v2`, `fame.v1.json` (ngoại lệ, từ thường, cụm cần ngữ cảnh, từ chỉ nghĩa khác). Mọi mục là `unverified`.
- **Quay về:** `LISTING_GUARD_TRADEMARK_NOISE_REDUCTION_RULESET=classpath:rulesets/trademark-risk-2026-12j.yaml` (hoặc `...-12i.yaml`) rồi khởi động lại api. Mỗi lần đổi, kho được rà lại một lượt.

## Ít phát hiện hơn trên listing bình thường (ADR-139, pack 12k)

Ba nhóm từ sau được đọc theo nghĩa của chúng, nên phát hiện trùng chúng chỉ để ghi nhận (INFO), trừ khi đứng ở brand hay tên shop ([ADR-139](adr/ADR-139-fewer-findings-from-goods-words-plain-senses-and-historic-names.md)):

- **Từ chỉ loại hàng** (`plain-uses.v1`): "shell", "hard shell", "soft shell" cạnh case, cover, protective, jacket hay chữ tả vỏ máy (TPU, slim, protection...), "snap" cạnh case hay button, "bumper", "sherpa", "canvas".
- **Nghĩa thường của từ cũng là thương hiệu:** apple picking, apple pie, target practice, sea shell, soccer coach, boss lady, river delta, polo shirt.
- **Tên người đã mất trước 1930 và địa danh** (`historic-names.v1`, từ Wikidata, `unverified`): khi có đủ tên (William Shakespeare, Vincent van Gogh, Mount Everest), phát hiện trên một từ của tên là INFO.
  Tên mà bên quản lý di sản vẫn thực thi quyền (Albert Einstein, Frida Kahlo, Bob Ross) là "Nên xem".

Khớp gần giống (fuzzy) không được hạ theo các danh sách này.

## Nice Class của listing

Với 12i:

1. Product type của template có trong bảng `noise_reduction.template_product_types` của ruleset (hiện chỉ có Amazon, 20 giá trị, **chưa kiểm** với template thật).
2. Không thì **Nhóm Nice mặc định** của project (`/console/projects/{id}/nice-classes`; OWNER và LEAD sửa; mỗi lần đổi ghi một dòng log; đổi thì các tài khoản của project được rà lại một lượt).
3. Không có cả hai: không xác định.

12j và 12k thêm category của Etsy (sau bước 1) và tên sản phẩm trong title (sau bước 2), xem mục trên.

Mọi đường kiểm tra dùng cùng một cách này: listing đã lưu, `POST /api/v1/trademark-checks`, trang dán, rà lại, batch và kiểm tra bản viết lại. Đường không thuộc project nào thì không có bước "Nhóm Nice mặc định".

## Danh sách từ

SCOWL 2020.12.07 (giấy phép kiểu MIT; **người duy trì cần đọc file `.COPYRIGHT` trước khi nạp**), `english-words` và `american-words` mức 10 và 20, chỉ chữ a–z, **từ 5 chữ trở lên**:
**9.665 từ**, SHA-256 `8068221a1b81addff49b33597e7a88d7b948c43a5e5a11a2079ea7191be01a6a`. File phát hành SHA-256
`5587667caa20c4891390c2d42dbb4d5c4c3f41bee77af1457ece3ba23fb859cc`.

Mức 10 + 20 với từ từ 3 chữ cho 10.867 từ, vượt khoảng 5.000–10.000 của ADR; ngưỡng 5 chữ giữ trong khoảng và nghiêng về phía **ít hạ hơn**. Hệ quả: nhiều từ quen
dùng trên POD không có trong danh sách (ví dụ `sunset`, `meadow`, `lantern`, mọi từ 3–4 chữ như `love`, `mom`); riêng chữ in trên sản phẩm dùng danh sách khác (ở trên). Đổi cách chọn là một phiên bản ruleset mới.

`protected_words` là **bản nháp đầu** (17 từ vừa là từ thường vừa là thương hiệu lớn); người duy trì soát lại theo danh sách phát hiện bị hạ khi đo trên catalog thật.

## Bật và tắt

Trên VPS dùng Docker Compose: `scripts/vps/trademark-setup.sh words` rồi `noise on` làm các bước dưới đây
([deploy-vps.md mục 9](deploy-vps.md#9-catalog-trademark)). Làm tay:

```bash
# 1. trên máy có mạng: tải bản phát hành, dựng danh sách (không tải gì khi chạy script)
curl -LO https://downloads.sourceforge.net/project/wordlist/SCOWL/2020.12.07/scowl-2020.12.07.tar.gz
python3 -I scripts/build-common-words.py scowl-2020.12.07.tar.gz catalogs/raw/common-words
# 2. nạp khi cờ đang tắt
docker compose run --rm -v "$PWD/catalogs/raw/common-words:/words:ro" admin catalog common-words /words/scowl-2020.12.07-s20-min5.txt
# 3. đặt LISTING_GUARD_TRADEMARK_NOISE_REDUCTION_ENABLED=true trong .env, khởi động lại api
```

Bật mà bảng `common_english_words` (V73) thiếu đúng danh sách thì api **từ chối khởi động**. Tắt: bỏ biến, khởi động lại; kho được rà lại một lượt và mức trở lại như
trước. Chỉ dịch vụ `api` nhận cờ; `batch-check` và `health-report` vẫn chạy ruleset đang cấu hình.

## Số đo FP-1 ngày 2026-12-07 (dữ liệu tổng hợp, nhãn hư cấu)

Chạy `Fp1MeasureTest` với danh sách 10 từ tự đặt; báo cáo ở `trademark-scanner/target/fp1-measure.md`. So `2026-12b` (watchlist
như main biết: chưa có ngữ cảnh an toàn) với `2026-12c`. Mức của ca là phát hiện nặng nhất.

| Tập | Ca | Trước: HIGH / MEDIUM / INFO / không | Sau: HIGH / MEDIUM / INFO / không | Đổi mức |
| --- | --- | --- | --- | --- |
| Rủi ro thật | 13 | 10 / 2 / 0 / 1 | 10 / 2 / 0 / 1 | 0 |
| Vô hại | 15 | 10 / 0 / 3 / 2 | 3 / 5 / 3 / 4 | 7 |

- **Recall nhóm rủi ro thật không giảm:** 12/13 trước và sau. Ca không bắt được ở cả hai là cách chữ (`Z O R V E X`).
- **Vô hại còn ở HIGH: 10 → 3.** Năm ca do luật từ chung trùng loại hàng (§ "Từ chung trùng loại hàng"), hai ca do ngữ cảnh an
  toàn của watchlist (ADR-088 §3). Ba ca còn HIGH đều là cố ý: chốt chặn watchlist, chốt chặn trường brand, khớp ngoài cụm ngữ
  cảnh an toàn.

## Số đo ngày 2026-12-03 (dữ liệu hư cấu và demo)

Chạy `NoiseReductionMeasureTest` với danh sách thật (`-Dlg.common.words=<file>`; báo cáo ở `trademark-scanner/target/noise-measure.md`). So `2026-11b` (kho hôm nay:
không nêu product type) với `2026-12b`. Mức của listing là phát hiện nặng nhất.

| Tập | Listing | Trước: HIGH / MEDIUM / INFO / không | Sau: HIGH / MEDIUM / INFO / không | Đổi mức |
| --- | --- | --- | --- | --- |
| Bộ nhãn, dùng như thương hiệu | 10 | 10 / 0 / 0 / 0 | 8 / 2 / 0 / 0 | 2 |
| Bộ nhãn, hạ theo thiết kế | 2 | 1 / 1 / 0 / 0 | 0 / 0 / 2 / 0 | 2 |
| Bộ nhãn, dùng như từ thường | 7 | 7 / 0 / 0 / 0 | 1 / 0 / 6 / 0 | 6 |
| Demo (150 listing, catalog DEMO), không có Nice Class | 150 | 20 / 10 / 0 / 120 | 20 / 10 / 0 / 120 | 0 |
| Demo, product type **giả định** theo tên sản phẩm (Amazon) | 150 | 20 / 10 / 0 / 120 | 15 / 15 / 0 / 120 | 5 |
| Demo, thêm mặc định project 25 | 150 | 20 / 10 / 0 / 120 | 15 / 15 / 0 / 120 | 5 |

- **Không ca dùng như thương hiệu nào xuống INFO.** Hai ca xuống MEDIUM (nhãn tự đặt và cụm nhiều từ ở title, ngoài Nice Class) là hạ một bậc của ADR-009.
  Ca không xác định được Nice Class, nhãn cùng Nice Class, trường brand, shop_name và watchlist giữ HIGH.
- **Hai ca xuống INFO theo thiết kế, cần người duy trì biết:** (a) từ thông dụng dùng như thương hiệu ở title mà **brand không được khai** (rủi ro ADR-082 §1.4);
  (b) khớp **mờ** của một nhãn ngoài Nice Class (MEDIUM hạ một bậc rồi giữ ở INFO).
- Demo: catalog DEMO là từ tự đặt nên **phần do từ thông dụng bằng 0**; 5 listing đổi mức đều do hạ một bậc. Số này không nói gì về tỉ lệ báo nhầm.

## Việc phải làm trước khi bật cho seller

Đo trên catalog thật ở máy người duy trì (không commit nhãn hay file), xem tay ít nhất 100 phát hiện bị hạ, soát `protected_words`, kiểm bảng product type với template
thật. **Chưa làm.** Số cảnh báo giảm không chứng minh báo nhầm giảm.

## Chưa có

Panel chưa hiện Nice Class và nguồn cho listing không có phát hiện nào bị hạ (nguồn chỉ nằm trong câu giải thích của phát hiện bị hạ). Lịch sử đổi nhóm mặc định chỉ là
log ứng dụng. Bảng product type chưa có Etsy.
