# ADR-104: the text on listing pictures, in the listing check and the export gate

Status: proposed, 2026-12-20.

## Context

ADR-082 section 2 read the text on a listing picture for the Console's Workbench: a person pressed a button, the text was kept with the
picture, and the findings were shown there only. They entered no stored audit and no gate. The Workbench left with the Console, and
nothing read or checked that text any more. A mark printed on a design is as much a risk as one typed in a title.

## Decision

Everything stays off by default. Pictures need `listing-guard.workspace.assets.enabled`, reading also needs
`listing-guard.ai.sidecar.base-url` (the internal AI sidecar; no picture leaves the deployment).

### Reading

What changes against ADR-082 section 2: a background job reads as well as a button.

- The job reads pictures that have no status, oldest first, one at a time per process. An upload never waits for it.
- "Đọc lại" reads one picture again (`POST /app-api/listings/{id}/images/{assetId}/read`): the rights of adding a picture, the CSRF
  token, 5 per minute per person, one reading at a time per process (503 with `Retry-After` when busy, 429 when asked too often).
- The text is put together in one class of `image-checker` (`ImageText`): lines top to bottom, then left to right; a line of low
  confidence (under 0.6) is kept and marked; at most 10,000 characters, beyond which the picture is `INCOMPLETE`. Statuses are `DONE`,
  `EMPTY`, `INCOMPLETE`, `FAILED`. A sidecar that is ready and fails three times on one picture makes it `FAILED`.

### Checking

What changes against ADR-082 section 2: the findings are part of the stored audit, so the listing table, its filters, the bulk actions,
the work queue and the reports count them.

- Each picture's text goes through the path of the test of unsaved text: catalog, client and project watchlists, allowlist; no model, no
  quota; **no noise reduction** (since [ADR-114](ADR-114-long-marks-and-printed-text.md), with that flag on, one ordinary word is "Nên xem", never lower). A finding has the field `image_ocr` and names its picture.
- A stylised font can lose the spaces of a mark (`JUSTDOIT`). Marks of up to four words that the text writes without spaces are looked
  up exactly and scanned together with the text. The scanner and its matching rules are unchanged.
- An unread, `FAILED` or `INCOMPLETE` picture is a warning ("Chưa đọc hết chữ trên ảnh", or that reading is not turned on). It is never
  shown as fine. `EMPTY` adds nothing to the audit; the picture tab says that no text was found and that logos and drawings are not
  recognised.

### The readings hash and the gate

- `workspace_listing.readings_hash` is the SHA-256 of the live pictures in order: id, content hash, status, text. Adding, removing or
  reading a picture writes it in the same transaction and asks for an audit.
- `workspace_listing_audit.readings_hash` is the hash an audit read (V101). When the two differ, the listing counts as **unchecked**,
  like one whose text changed. The drift job finds an audit whose request was lost.
- A picture finding at "Cần sửa ngay" blocks `DRAFT` to `READY_TO_EXPORT` exactly as a text finding does, with the same ADMIN override
  and reason. An unread or failed picture does not block.

## Limits and consequences

- Only printed text is read. Logos, drawings and characters without text are not recognised. A reading can be wrong.
- The space-free matching covers exact marks of two to four words and watched phrases, in words and lines of 5 to 24 letters. It does
  not join a mark broken over two lines, nor match a near spelling without its spaces.
- With pictures on and no sidecar, every listing with a picture is at least "Nên xem". This follows from never calling an unread picture
  fine.
- V101 marks listings that already have pictures; the drift job audits them again, and they count as unchecked until then.
- With pictures off, no picture finding is made: it could be neither seen nor put right.
- The rate limit and the one-at-a-time rule are per process.
