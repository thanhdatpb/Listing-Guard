# ADR-128: the design check on a server that reads no pictures

Status: proposed, 2026-12-24.

## Context

- The design check ([ADR-111](ADR-111-design-check-before-listing.md)) needs the picture store, the projects and the background audit. The AI sidecar is optional: without it the designer types the
  text of the picture and confirms it ([ADR-124](ADR-124-handing-a-design-to-a-seller.md)).
- On a server only `trademark-setup.sh pictures on` ([ADR-116](ADR-116-server-setup-of-the-trademark-check.md)) turned it on, and that refuses under 12 GB of RAM because of the sidecar. A small
  server could not use a part it is able to run. `pictures off` turned the design check, the designs that were taken down and, without the preview, the picture store off with it.
- With the reading on in the settings and no sidecar that answers, a design stood at "Đang kiểm" with no end. A person could confirm its text after ten minutes, but nothing on the list told them.
- The text a designer had typed and confirmed stayed in the design check. The seller typed it again into "Chữ in trên thiết kế" of the listing, or did not, and the printed text was then not checked
  with the listing.

## Decision

### 1. `designs on|off`

- **`designs on`** turns the design check and the picture store on. It starts no sidecar and has no rule about RAM. It refuses while the workspace, the projects, the background audit or the menu of the
  app is missing, and names the lines of `.env`, never a value. When there is no sidecar it says what staff must do by hand.
- **`pictures off`** stops only what needs the sidecar: the text of pictures in columns, the drawn objects, the logos and the sidecar itself. The design check, the designs that were taken down and the
  store stay as they are.
- **The store belongs to all of them.** `designs off` and `preview off` leave it on while the preview, the design check, the objects or the designs that were taken down use it, and say which.
- **`takedowns on`** names `designs on` and `preview on` as the ways to get the store. Neither needs the sidecar.
- **`check`** has a line for the design check: FAIL when it is on and cannot run, WARN without a sidecar or with one that is not healthy, with the sentence on what to do by hand, PASS otherwise.
- **`pictures on`** still turns the design check on as well. On a machine that is too small it now names `designs on`.

### 2. Nothing waits for ever

A design that was sent, checked again or asked to be read again more than ten minutes ago is not "Đang kiểm" any more. What did not run by then counts as missing:

| | In the first ten minutes | Later |
| --- | --- | --- |
| Step in the list | "Đang kiểm" | "Cần trả lời", next "Xác nhận chữ trên ảnh" |
| Level | "Nên xem" | "Nên xem" |
| Note on the page | The machine is reading | It has waited for more than ten minutes: type the text, confirm it, look at the picture |
| Giving it to a seller | Waits for the machine | Wants the text confirmed and a reason for each part that did not run |

- Without a sidecar in the settings nothing is waited for, not even for a minute, also for a design that was sent while there was one. The notice after sending says at once that the text is to be typed.
- A late answer still counts. The page keeps asking while a machine is configured, and a mark that is found late stops the design as before.
- "Kiểm lại", "Đọc lại" and confirming a text start the ten minutes again.
- The state is worked out from `checked_at` when the page is read. No job sets it, so nothing can hang.

### 3. The confirmed text goes into the listing

When a design is attached to a listing, or a listing is made of it, the text goes into "Chữ in trên thiết kế" when **all** of this is true:

- a person typed it and confirmed "Đây là tất cả chữ trên ảnh"; a text typed beside a picture that a machine read in full is not copied, nobody was asked whether it is all;
- the field of the listing is empty.

A text that is there is never changed; when it differs, the person is told to compare it with the picture. The copy is an edit like any other: rights, history, a new check, and a listing that was
"Sẵn sàng xuất" is a draft again, which the notice says. It is one transaction with the picture.

Under the text the listing and the page of a reviewer say "{who} đã gõ chữ này và xác nhận đây là tất cả chữ trên ảnh" with the time. That is read from the log of the design (`workspace_design_step`) by
the file of the picture, the text and the project, so it goes away when either the text or the picture is another one. It is **not** the confirmation of the design by a reviewer
([ADR-107](ADR-107-design-review-and-human-confirmation.md)), which a project may ask for in addition.

### 4. The monthly catalog

The guide reads the revision from the public address of the dataset, prints it, and loads `build_lineage.json` first. When the month in it is not the month asked for, it stops before the large files.
`hf-convert` that ends INCOMPLETE leaves no manifest that can be imported, and `catalog` imports nothing then; a test of the script holds that.

## Consequences

- A company with a server of 4 or 8 GB can use the design check, the preview and the designs that were taken down. The machine finds nothing on the picture itself there: a mark that is drawn and not typed is
  found by a person or not at all.
- With a sidecar that is slow, a design in a long queue can stand at "Cần trả lời" for a while before it is read. What a person confirms then is not lost, and what is read later counts.
- Attaching a design whose text is copied asks the database 31 times; without a typed text it is 24, as before. The listing is checked once for both, the text and the picture. The page of a
  listing's design asks one statement more when the listing has a text.
- No migration, no new flag. The internal app API gains `textConfirmed` on the design of a listing. `/api/v1` is unchanged.

## Open questions

1. **Ten minutes.** Proposal: keep it until the server has shown how long a picture waits, then make it a setting if it is wrong.
2. **A confirmed text that is empty** ("there is no text on the picture") does not set "Thiết kế không có chữ" on the listing. Proposal: leave that to the reviewer of ADR-107, whose statement it is.
3. **A person who may attach a design but not edit the text.** Today both are the same right. Proposal: keep them together.
4. **`pictures on` turns the design check on**, also for whoever turned it off on purpose. Proposal: keep it, reading pictures is mostly for it; `designs off` turns it off again.
5. **Text of listing pictures that were never read.** A listing picture without a reading stays "Nên xem" as before (ADR-104). Proposal: no change here.
