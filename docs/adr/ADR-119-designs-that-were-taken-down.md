# ADR-119: designs that were taken down, and pictures like them

Status: proposed, 2026-12-22; the choice of pictures in decision 1 amended 2026-12-23. Extends [ADR-081](ADR-081-split-pane-workbench-and-hybrid-ai-sidecar.md) (pictures) and [ADR-111](ADR-111-design-check-before-listing.md) (design check).

## Context

Checked in the code: nothing records that a marketplace took a listing or a design down, and no picture is compared with another one. The same design can be
uploaded again by another seller of the same company a week later, and every check starts from nothing. A design that was taken down once is the best evidence the
company has.

## Decision

### 1. A lead says it, and it stays

- A lead of the project or an owner marks a listing or a design check "Đã bị gỡ": reason (trademark, copyright, likeness or name of a real person, other), the
  day, the marketplace, a note of at most 300 characters. For a listing they choose the pictures; its designs are chosen to begin with.
- A listing that keeps pictures but no design has nothing chosen, and the server refuses a report without a choice (`PICTURES`). The first version took all of
  its pictures then: a size chart among them would have blocked every listing of the company that uses the same file. A listing without any picture is still
  recorded, with nothing to compare.
- Beside each picture the form says in how many other listings of the company the same file (SHA-256) is used now, and nothing for none. Only a person who may
  record gets the number, and only the number: it also counts listings of projects they do not see. Deleted listings and removed pictures do not count.
- The request for the pictures of a listing takes 15 statements with every part of the check on, which is its limit (`DesignCheckBatchIntegrationTest`).
- `workspace_takedown` (V113) is append-only. Taking one back is a new row that names the first. `workspace_takedown_picture` keeps the SHA-256 of the pictures
  at that moment, so the comparison also works after the listing or its picture is gone.
- No notice file is stored, and the form says not to paste one.
- The right is `RECORD_TAKEDOWN` (lead, owner). It is not a "write" of the project, so it also works in a project that is switched off. A person who may see the
  listing or the check sees the history; the e-mail of the person who recorded it only who may record.

### 2. A hash of 64 bits for each picture

- `PictureHash` in `image-checker`, no new dependency: the picture is laid on its own ground colour, cut to what is drawn, made small and grey, and the signs of
  the low frequencies of a cosine transform are the bits (`ground-dct64-1`). A second hash is of the mirrored picture.
- `workspace_picture_hash` has one row for each client and SHA-256. A bounded job (`PictureHashWorker`, one picture at a time) reads the pictures that have none
  yet: those of a takedown first, then the newest, so that a new picture does not wait for the old ones. The version is stored: another way to compute it reads the pictures again, and hashes of two versions are never
  compared.
- Only when the client has a takedown that was not taken back is anything compared or said. Without one the pictures get their hashes and nothing changes.

### 3. The same picture and one that looks like it

| | Found by | Level | "Ready to export" |
| --- | --- | --- | --- |
| Same picture | the same SHA-256 | "Cần sửa ngay", "Giống thiết kế đã bị gỡ ngày {ngày}" (`taken_down_same`) | blocked, like a finding on a picture |
| Looks like it | hashes that differ in at most 8 of 64 bits, mirrored or not | "Nên xem", "Gần giống thiết kế đã bị gỡ ngày {ngày}" (`taken_down_near`) | not blocked |

- For a listing they are findings of the audit, of their own pack `taken-down-designs`; the version of an analysis changes only for a listing that has such a
  picture. On "Kiểm thiết kế" they count for the level of the check.
- They compare the whole company (one client), never two clients. The day is shown to everyone who may see the new picture; the link to the old listing or
  design only to a person who may see that one. So a designer or a seller learns that it was taken down, not where or by whom.
- The pictures of the marked listing itself are reported too: it must not be exported again unchanged.
- Recording or taking back makes the audit of the listings with such a picture invalid at once, in the same transaction, so none of them can be exported in
  between. The job then asks for their new audit, a run for each shop: a request does the same work for two listings and for two thousand. `told_at` on the row
  says that the job did so; a restart in between loses nothing. Other listings are not audited again.
- A picture that has no hash yet, or that could not be read, makes a design check "Nên xem" with the reason, while there is something to compare it with. A
  picture on which nothing is drawn has nothing to compare.

### 4. Off by default

`LISTING_GUARD_WORKSPACE_TAKEDOWNS_ENABLED` (needs the pictures, no AI sidecar) and `LISTING_GUARD_WORKSPACE_TAKEDOWNS_NEAR_DISTANCE` (8, from 0 to 20). With the
flag off no hash is made, no screen shows it and the audit is what it was. `/api/v1` does not change.

## Measurements

`PictureHashTest`, 200 drawn designs (words and shapes on a plain or a transparent ground), 2026-12-22. Share of the copies that are **missed** at a distance:

| Copy | 6 | 8 | 10 | 12 | 14 |
| --- | --- | --- | --- | --- | --- |
| made smaller to 50% | 2.0% | 0.5% | 0% | 0% | 0% |
| made smaller to 20% | 4.5% | 1.5% | 0.5% | 0.5% | 0.5% |
| JPEG, quality 0.5 | 6.5% | 2.5% | 1.0% | 0.5% | 0.5% |
| 40% and JPEG, quality 0.2 | 25.0% | 12.5% | 8.5% | 7.0% | 5.0% |
| another hue | 2.5% | 1.5% | 0.5% | 0% | 0% |
| one tint for all colours | 17.5% | 16.0% | 14.5% | 14.0% | 13.0% |
| light and dark swapped | 0% | 0% | 0% | 0% | 0% |
| cropped by 5% on two sides | 16.5% | 16.5% | 15.5% | 15.0% | 11.5% |
| cropped by 5% on every side | 14.5% | 10.0% | 7.5% | 3.5% | 1.5% |
| mirrored | 0% | 0% | 0% | 0% | 0% |
| transparent saved on white | 4.5% | 4.5% | 3.0% | 3.0% | 3.0% |
| **False matches among 19,900 pairs of different designs** | 1 | 4 | 23 | 49 | 80 |

A new picture is compared with every design that was taken down. With 200 of them, 23 false pairs in 19,900 mean that about one new picture in five looks like some
old design by accident; 4 pairs mean about one in twenty-five. The distance 10 finds 0.5 to 4 points more copies of each kind. A warning that is often wrong is soon
ignored, so the distance is 8.

These designs were drawn by a program. **How many copies of real designs are found, and how many real designs look alike by accident, is unknown.** Designs with
the same layout and other words are the most likely false match, and a design placed on a mockup is not found at all: the hash is of the whole picture.

## Open questions

1. A copy that was only saved again has other bytes, so it is "Nên xem" and does not block, even when all 64 bits are equal. Recommendation: keep it until the
   distances of real designs are known; then a distance of 0 could count as the same picture.
2. Should an administrator without the role of a lead record a takedown? Now not, because it is a statement about the project. Recommendation: keep.
3. Should other projects of the same company see the day? Now yes, without the link. Recommendation: keep; the warning is useless otherwise.
4. The distance on real designs. Recommendation: look at the first fifty "Gần giống" and lower the distance to 6 if more than one in five is wrong.
5. The wrong mark of a lead blocks exports of the same picture until somebody takes it back. Recommendation: keep, the history names who did it.
