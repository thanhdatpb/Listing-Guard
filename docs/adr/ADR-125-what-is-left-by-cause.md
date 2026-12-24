# ADR-125: what is left to do, by cause

Status: proposed, 2026-12-24.

## Context

- The page of a listing said what was found under the grid, field by field and row by row. A mark in the title of a parent and of its 24 children was 25 findings to
  open one after the other. The summary by rule beside the grid only hid rows.
- `POST /app-api/listings/{id}/operation` already worked out changes of cells without saving them, and the bulk fix
  ([ADR-073](ADR-073-risk-ordered-work-queue-impact-preview-and-verified-bulk-fixes.md)) already worked across listings. Nothing on the page of a listing led to either.
- The list of listings named one problem of each row and always offered the same step, "Sửa".

## Decision

### 1. One cause is one thing to do

`ListingCauses` groups what the stored checks found in all rows and pictures of a set. It reads nothing itself.

| Cause | What belongs to it |
| --- | --- |
| A mark | Everything found on the same mark, whatever found it (catalog, watchlist, a famous name) and wherever it stands: a text, the text printed on the design, a picture |
| A missing column | Every row in which the same column is empty and required |
| Another rule | Every row the rule speaks about; for a rule of the template, one cause for each column |
| A design like one that was taken down | Every picture like it |
| Something drawn on a picture | Every picture with the same kind of object, until its question is answered |

What is only noted ("INFO") is no cause. The level of a cause is the highest of its findings. "Cần sửa ngay" comes first, then the cause with more places. A result
counts only while it is of the text, the columns and the pictures as they are stored now.

### 2. The panel "Còn n việc trước khi gửi duyệt"

It stands beside the content on "Nội dung" and "Ảnh", above what was found in each field, from `GET /app-api/listings/{id}/causes`. The title says "trước khi xuất file" in a project that does not
review, and "Còn n việc cần xử lý" for a listing that is not being written any more. When something was not checked, the title says "(chưa kiểm hết)" and the panel says what:
rows, the trademark part, the text or the drawing of pictures. With nothing found it says "Máy không thấy việc nào còn lại", never that something is safe, and always
that the machine can miss logos, characters and phrases.

A card has the level, the cause, the number of places and rows, the reason, the source, the date of the data, the link to the USPTO where there is one, and the places. A
place leads to its cell, with the words selected, or to its picture. "Chỉ hiện các dòng này" narrows the grid to the rows of the cause. At most 30 causes are sent and
five are shown before "Xem thêm"; a cause names its first eight places. What is cut is said.

The panel folds to its title. It is open at first where there is room for it (1,100 px) and closed on a phone. Folded, the grid is as wide as before.

### 3. One main step for each cause

| Situation | Main step |
| --- | --- |
| "Nên xem" of the listing rules, the trademark check or a copied listing | "Giữ lại và ghi lý do": was the machine wrong or right, and why it stays |
| A mark, or another rule whose findings all stand on the same words, in more than one cell | "Thay ở mọi chỗ" |
| A missing column, and the other rows all have the same value | "Điền cho các dòng thiếu", with that value |
| A missing column that no row has, in more than one row | The same, with a value to type once |
| Rows that differ, columns that are each row's own (SKU, UPC, a picture), one place, or any other rule | "Đến chỗ cần sửa" |
| Only on the design, and the design came from "Kiểm thiết kế" ([ADR-124](ADR-124-handing-a-design-to-a-seller.md)) | "Nhờ designer gửi bản mới", with a note that names what is on it |
| Only on a picture that no designer gave | "Mở ảnh", or "Trả lời trên ảnh" for an open question |

- **A change is only put into the grid.** `operation` takes `replace` and `fill` with the id of the cause. The server works the cause out again from the stored results and answers with
  before and after of every cell; the person puts it into the grid as typed text, and saves, tests or drops it like any other text. When the results changed meanwhile it answers
  that the cause is not there any more and changes nothing.
- **A reason** goes through the verdicts that exist (ADR-034, V65): one for each finding of the cause in the rows the person may change (`POST …/causes/keep`). It lowers no
  level and does not open the gate. The card moves to "Đã xử lý" with the reason, the name and the time. It is asked for again when the words, the mark or the level it was given for
  change, not after every edit ([ADR-127](ADR-127-a-reason-belongs-to-what-it-is-about.md)).
- **A mark on the design** goes back to the designer with the note, through the step "Gửi trả" of ADR-124. The card then says that and when the designer was asked, or leads to the
  newer version.

### 4. The list of listings

- The columns are "Vì sao cần xử lý" and "Việc tiếp theo". The step belongs to the cause the row names: "Xem chỗ cần sửa", "Điền cột thiếu", "Xem góp ý", "Xem lại"; with
  nothing found "Gửi duyệt" or "Đặt sẵn sàng xuất", then "Xuất file".
- The switch "Theo listing / Theo nguyên nhân" (`?view=cause`) shows the same listings with one row for a mark, a rule or the open comments: the level, the source and the
  date of the data, the number of listings and rows, and how many are still a draft, ready or live. It is made of the units of the work queue, as the list by listing is, so the two agree.
- "Sửa hàng loạt" opens the bulk fix on that cause; whoever may not fix gets the listings that have it. A bulk fix is of a cause in a project. When the tab, the brand or a
  search narrowed the list, the row says how many listings the fix opens on.
- The address without `view` is the list as before. The tabs, the filters and saved addresses are unchanged and also narrow the list by cause.

### 5. Sending for review, a repair on the way

In a project that reviews, the page of a draft offered "Sẵn sàng xuất", which was always refused, and had no button to send it. A listing sent back before it was ever
approved had no "Gửi lại" either. Now the panel of the review on the page has "Gửi duyệt" or "Gửi lại" whenever the person may send it (not while text is typed and not saved), "Sẵn sàng xuất" is
not offered for such a draft, and "Gửi duyệt" in the list sends that row after the same question as for several.

No new flag and no migration: the panel belongs to the page of a listing, the list by cause to the work queue, both off by default.

## Measurements

Synthetic listings only.

| | SQL statements | Answer |
| --- | --- | --- |
| The panel of a set of 61 listings with three designs, the same mark in every title and on every design | 12 | 6 KB |
| The list by cause of a lead, 200 of 260 causes | 15 | 96 KB |
| The same of an owner over every project | 14 | 96 KB |

JavaScript, gzip: shell with "Listing" 118.1 KB of 120 KB, the page of a listing 24 KB of 60 KB, the list by cause 2 KB and only when somebody asks for it. The grid of a set is at least
1,030 px wide at 1440 px with the panel folded, as before, and 358 px at 390 px. No serious axe finding, no sideways scroll, in both languages, light and dark.

## Consequences

- The internal app API gains `GET /app-api/listings/{id}/causes` and `POST …/causes/keep`; `operation` takes `cause`, `replace` and `fill`; the page of a listing loses `rules`; the list
  gains `view`, `views` and `causes`. `/api/v1` is unchanged.
- The panel comes before the grid in the page, so the keyboard reaches it first.
- Changing a hidden column, or going to it, shows that column to the person from then on, as when they had chosen it under "Cột".

## Open questions

1. **Only three packs take a reason** (V65: listing rules, trademark, copied listing). A "Nên xem" of the template, of a design like one that was taken down or of a drawn object cannot be put away
   with a reason, so its card stays. Recommendation: widen the check of V65 with the next migration. **Done in [ADR-127](ADR-127-a-reason-belongs-to-what-it-is-about.md).**
2. **A reason belongs to one version of the text.** After every change it is asked for again; the browser offers the words of last time until the page is loaded again.
   Recommendation: keep it for the text, and keep the mark with the verdict later, so that the same mark is not asked twice. **Changed by ADR-127:** a reason belongs to the words it is about.
3. **A reason counts once for each finding** in the statistics of false alarms. Recommendation: accept it, the numbers are read by rule.
4. **The bulk fix covers the cause in the whole project**, also when the list was narrowed. The row says so. Recommendation: keep it until somebody asks for less.
5. **A listing that was not checked is not in the list by cause**, and the list says that. Recommendation: keep it, "Chưa kiểm" is a filter of the list by listing.
6. **The way to look is part of the address and not remembered.** Recommendation: keep it, an address then means the same to everybody.
7. **The findings by field stay under the panel for a listing that stands alone.** Recommendation: remove them after some weeks if nobody opens them.
