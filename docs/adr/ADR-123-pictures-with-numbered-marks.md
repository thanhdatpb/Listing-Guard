# ADR-123: designs in pictures, with numbered marks

Status: proposed, 2026-12-23.

## Context

- The list of "Kiểm thiết kế" ([ADR-111](ADR-111-design-check-before-listing.md), [ADR-120](ADR-120-several-designs-at-once.md)) was a table of names and
  levels without a picture. The result page was a stack of cards by source; a person had to find the place on the picture themselves.
- The AI sidecar returns a box for every line of text and every object it reports. The boxes of the objects were already kept
  (`workspace_picture_look.objects`). Those of the text lines were thrown away.

## Decision

### 1. The boxes of the text lines are kept

Migration V114 adds the nullable column `ocr_boxes` to `workspace_listing_asset` and `workspace_design_check`:
`[[left, top, right, bottom], ...]` in pixels of the picture as a person sees it (a photo turned by its EXIF data is upright), one box for each line of
`ocr_text`, in its order.

- A finding of the printed text knows where its mark stands in that text, so its place is the box of each line it touches, and of any other line with the same
  words. At most twelve boxes are drawn for one mark.
- A picture read before this version has no boxes. Its result stays as it was, without marks on the text, and the page says so. "Đọc lại" is offered for it,
  which is new for a picture that was read in full. Nothing is read again by itself.
- Attaching a design to a listing copies the boxes with the reading.
- The identity of a reading does not change, so no listing is audited again because of this.
- An object has the box where the model was most sure of it. A logo of the gallery ([ADR-118](ADR-118-gallery-of-logos.md)) has no box: it is told from a part
  of the picture that is not kept. It is listed with a number on the page of a design and has no frame.

### 2. A small copy for the list

`GET /app-api/design-checks/{id}/small` answers the picture with a longer side of at most 320 pixels, under the same access rule as the full picture: another
client, another project and another designer get a 404. It is `no-store` and `nosniff`, PNG for a see-through picture and JPEG for any other. It is made the first
time someone asks, at most two at a time, and kept beside the picture in the asset store, so a purge deletes both. A request that waits longer than ten seconds
gets a 503, and the list shows an empty square. No new setting.

### 3. The list

Each design is a row with its small picture, name, level, one sentence that says why, and one next step. It is a list, not a board. The sentence and the step come
from the server, which counts the same things for the list and for the page of the design.

| Filter | What is in it | Next step |
| --- | --- | --- |
| Cần sửa (`FIX`) | The level is "Cần sửa ngay" | Xem chỗ cần sửa |
| Cần trả lời (`ANSWER`) | "Nên xem": a question is open, or something is only to be looked at, or a part of the check could not run | Trả lời n câu, Xem n chỗ or Tự xem ảnh |
| Đang kiểm (`CHECKING`) | The machine is still reading, looking or comparing, and nothing is to fix so far | Mở |
| Ổn (`OK`) | Every part ran in full and nothing was found | Tự xem ảnh |
| Tất cả (`ALL`) | Everything | |

Addresses with the old filters keep working: `?level=WATCH` opens "Cần trả lời" and `?level=UNFINISHED` opens "Đang kiểm". The form for up to twenty pictures stays
on top; pictures can now be dropped anywhere on it.

### 4. The page of a design

The picture stands on the left (above, on a phone) with numbered frames. On the right the heading says what is to do, "Sửa 1 chỗ, trả lời 1 câu hỏi, xem 2 chỗ",
and each thing has a card with the same number. A number on the picture leads to its card.

- One card is one mark, one object, or one design that was taken down. A card has the mark or object, its level, where it was read (on the picture, in the typed
  text), and one line for each source that names it: the reason, the source, and the date. The date of a catalog finding is that of the register data; any other
  source shows the day of the check. A serial number has its link to the USPTO, and an object has its question with the answers.
- "Cần sửa ngay" comes first, then the open questions, then the rest of "Nên xem".
- What has no problem is folded in one line ("Không thấy vấn đề: 3 dòng chữ trên ảnh"). It holds the text that was read, the typed text, findings that are only
  noted, and objects answered with no. Lines are only counted as without a problem when every part of the check ran in full.
- Always visible: the machine can miss logos and characters, look at the picture yourself.

### 5. The pictures of a listing

The tab "Ảnh" draws the same frames, and the findings and objects below a picture have the same numbers. A person who may edit the listing is told when a picture
was read before the boxes were kept.

## Measurements

Synthetic designs only.

- 200 designs with marks, an object with a question and a design taken down, with names of 120 letters: 7 SQL statements and 129,690 bytes of JSON (limits 15 and
  150,000). One design: at most 8 statements. Sending one: 13. The pictures of a listing: 15, as before.
- JavaScript, gzip: the page of a design 17,356 B and the pictures of a listing 12,902 B, each of 60,000. Shell and Listing: 117,442 B of 120,000, unchanged.
- axe finds nothing serious at 1440 and 390 pixels, light and dark, Vietnamese and English. No sideways scroll.

## Consequences

- The internal app API changes for the design check: `items[].step`, `why` and `next`, `tasks`, `marks`, `notes` and `clear` replace `groups` and the old fields of
  the row; `marks` is new on the pictures of a listing. `/api/v1` is unchanged.
- The first visit to a long list makes the small copies of what is on the screen, two at a time.
- V114 only adds columns. An older version of the application ignores them.

## Open questions

1. **Old readings.** They stay without frames until a person presses "Đọc lại". Recommendation: leave it so. Reading everything again costs the sidecar about as
   much as the first reading did, and the results do not change.
2. **"Cần trả lời" also holds designs that are only to be looked at.** The five filters of the task have no other place for them. Recommendation: keep it, and
   watch whether people ask for a filter of their own.
3. **A frame is as exact as the box of a whole line.** The sidecar returns no box for a word, so a mark inside a long line frames the line. Recommendation: enough
   for a design, where lines are short.
4. **The place of an object** is one part of a grid, not its outline. Recommendation: keep it, the frame says "around here".
5. **A frame for logos** needs the part of the picture to be kept with its image vector. Recommendation: only when the gallery is in use.
