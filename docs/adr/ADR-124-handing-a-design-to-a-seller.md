# ADR-124: handing a checked design to a seller

Status: proposed, 2026-12-24.

## Context

- A designer checks a design in "Kiểm thiết kế" ([ADR-111](ADR-111-design-check-before-listing.md), [ADR-123](ADR-123-pictures-with-numbered-marks.md)) and
  then sends the file to a seller outside the app. The seller does not see what was checked, and a corrected file is a new check that nothing connects with the
  first one.
- Decided by the maintainer: a designer gives a checked design straight to a seller, without a lead in between, and only when nothing is left to fix or answer.

## Decision

### 1. Versions

"Gửi bản sửa" sends the next picture of the same design with its typed text. It is a check of its own with a number ("Bản 1", "Bản 2"), and keeps the name, the
project, the marketplace and the designer. The list shows the newest version. Older ones are only read: nobody checks, reads, gives or changes them.

### 2. When a design may be given

"Giao cho seller" shows what is still to do until all of this is true for the newest version:

| What is found | What it takes |
| --- | --- |
| "Cần sửa ngay" | A new version without it |
| An open question about an object or character | The answer |
| Any other "Nên xem": a mark, an answered object, a likeness with a design that was taken down | A written reason, at most 500 characters |
| A part of the check that did not run: the picture was not looked at or not compared, or the trademark check did not run in full | A written reason |
| The machine is still at work | Waiting |
| The text on the picture was not read in full | A person confirms it, see below |

The server asks all of it again when the design is given, while it holds the design, so that nobody answers, checks or writes anything about it in between. A reason
lowers no level. A later reason for the same thing counts instead of the earlier one, and both stay in the log. A reason for a likeness belongs to that one design that was
taken down; a likeness with another one wants its own. A new version needs its own reasons; the words of the version before are offered.

**When no machine reads the picture.** A person types all the text of the picture and confirms "Đây là tất cả chữ trên ảnh"; the text is checked. This is offered
when the server does not read pictures, when the reading failed or was cut, and when a picture has waited for more than ten minutes. The design stays "Nên xem",
and the designer, the lead and the seller see "Người xác nhận, máy chưa đọc" with the name and the time. A picture that was read in full has nothing to confirm.
After ten minutes the design is not "Đang kiểm" any more either, so the list says what to do ([ADR-128](ADR-128-the-design-check-on-a-server-that-reads-no-pictures.md)).

### 3. Who does what

| | Designer | Lead, owner, admin | The seller it is with | Any other seller |
| --- | --- | --- | --- | --- |
| Sees the design | Their own | Every design of the project | While it is with them | Never (404) |
| Sends a new version, writes reasons, confirms the text | Yes | Yes | No | No |
| Gives it to a seller of the project | Yes | Yes | No | No |
| Takes it back while no listing of the project uses it | Yes | Yes | No | No |
| Makes a listing of it, attaches it by SKU | No | By SKU only, as before | Yes, listings they may edit | No |
| Gives it back with a note | No | No | Yes | No |

One version is with one seller at a time. While a seller has it, nobody else changes it. A seller who leaves the project sees it no more. A design a seller gave back
is under "Cần sửa" with the note; that version is not given again, so the next step is a new version. A seller sees no version they were not given, no reason of an
older version and no history. A seller who used a version of which a newer one is being made is told so.

### 4. For the seller

- The menu has "Thiết kế được giao" with the number of new ones. The list has the filters "Mới được giao", "Đã dùng" and "Tất cả".
- "Listing" has a row "Thiết kế mới được giao" with the latest three. "Tạo listing" opens the form of a new listing with the accounts of the design's project; the
  design is attached when the listing is made. "Gắn vào listing có sẵn" finds a listing by its SKU. Both keep the picture through `ListingAssets.attachDesign`.
- A design that became "Cần sửa ngay" after it was given (a late reading, or a new entry of a design that was taken down) can only be given back.
- In a project that was switched off nothing is given, used or given back. Its designs stay in the list, for reading; the row and the menu leave them out.

### 5. The log and the notices

Migration V115 adds seven columns to `workspace_design_check` (the version and where it stands with a seller) and the table `workspace_design_step`. A new version,
a reason, a confirmation, giving, using, giving back and taking back are each one row that is never changed. Every step locks the design and the version first, and so does
an answer about an object of its picture, so two people never do two things to it at once.

The numbers in the menu are the notice in the app: for a seller the designs given and not used, for a designer their own that came back. Where the e-mails of the
review are on, one e-mail tells a person the two counts with a link, for whoever did not turn the e-mails off. It has no name of a design, no note and no person, waits
for the batch delay of the review, and is not sent any more after a day.

No new flag: all of it belongs to `LISTING_GUARD_WORKSPACE_DESIGN_CHECK_ENABLED`, which is off by default. "Tạo listing" also needs the families and the page of a
listing.

### 6. A repair on the way

When the trademark scan of a design failed with an error, the check counted as complete and the design could be "Ổn". It is now not complete and "Nên xem", and the
page says that the trademark check did not run in full.

## Measurements

Synthetic designs only.

| | SQL statements | Answer |
| --- | --- | --- |
| List of a seller with 200 designs, each with reasons | 8 | 122 KB |
| List of a lead with 200 designs that came back, each with a note of 500 characters | 8 | 146 KB |
| Row on "Listing" | 9 | small |
| Menu with the numbers | 5 | small |
| Page of a design with two versions | 11 | small |
| A new version, a reason, a confirmation, giving, taking back, giving back | at most 13 each | small |
| Attaching by SKU | 24 (31 with a text to copy, ADR-128) | small |
| Form of a new listing made of a design | 10 | small |
| Making a listing: without a design, with one | 38, 58 | small |

Attaching and making a listing take more than 15 because they write a listing and check it or queue its check, as before this change (38 for a listing without a design);
the limit of 15 is for pages. `DesignCheckBatchIntegrationTest` fails when one of these grows.

JavaScript, gzip: page of a design 20 KB, the row on "Listing" 8 KB and only for people who can be given a design, shell with "Listing" 118 KB of 120 KB. The screens
have no serious axe finding and no sideways scroll at 1440 and 390 px, light and dark, in both languages.

## Consequences

- The internal app API of the design check gains `handoff`, `keep`, `version` and the paths `versions`, `reasons`, `confirm`, `give`, `take-back`, `return` and
  `given`; `GET` and `POST /app-api/listings/new` take `design`. `/api/v1` is unchanged.
- A designer sees the names and e-mail addresses of the sellers of the project. [ADR-119](ADR-119-designs-that-were-taken-down.md) had said that a designer sees no other
  person; picking a seller needs it.
- A seller may now open "Kiểm thiết kế", with only the designs that were given to them. A project role that may not do so still gets a 403.
- V115 only adds columns and one table. An older version of the application ignores them, and shows every version of a design as a design of its own.

## Open questions

1. **A design that was given back is not given again unchanged.** Even when the seller was wrong, the designer sends the same picture as a new version.
   Recommendation: keep it; the log then shows that somebody looked again.
2. **The parts that did not run may be explained away.** A design without a served trademark catalog can go to a seller with one sentence. Recommendation: accept it, since
   the task says that a person decides, and look at the reasons after a month.
3. **Ten minutes** until a person may confirm the text while the reading is on. Recommendation: measure on the server how long a picture waits, then adjust. Since ADR-128 a design
   is also "Đang kiểm" for no longer than that.
4. **Several sellers for one design.** One seller at a time; a second one needs a design of their own. Recommendation: wait until somebody asks.
5. **The text a person typed is not copied into "Chữ in trên thiết kế" of the listing.** The reading of the picture is. Answered by
   [ADR-128](ADR-128-the-design-check-on-a-server-that-reads-no-pictures.md): a confirmed text is copied into an empty field.
6. **The designer is not told which listing uses the design**, only that one does. Recommendation: keep it, a designer has no access to listings.
