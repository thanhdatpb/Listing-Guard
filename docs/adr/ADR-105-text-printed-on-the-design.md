# ADR-105: the text printed on the product, typed by the seller

Status: proposed, 2026-12-20.

## Context

A seller had nowhere to type the text printed on a product. The listing check saw the title, the bullets and the keywords, while a
takedown often comes from the printed text. ADR-104 reads the text on pictures, but it needs pictures and the AI sidecar, and a
reading can be wrong.

## Decision

### Data

- `workspace_listing.design_text` and `workspace_listing_history.design_text` (V102). At most 2,000 characters, `NULL` for none. Line
  breaks are kept: one printed line of text per line.
- It is not a column of the template. `data` and `fields` do not hold it, so no export file (Amazon or Etsy) can carry it.
- `content_hash` includes it **only when it is not blank**. A listing without it has the hash it had before, so no approval, export
  mark or audit goes stale with this change. The same holds for the audit's input hash.
- History entries keep it and a restore puts it back. A clone, a child added to a set, and a flat-file import over an existing
  listing keep it.

### Check

- The trademark check reads it as the field `design_text`, by the path of the test of unsaved text: catalog, client and project
  watchlists, allowlist; nothing stored for the call, no quota, no model. There is **no noise reduction** (ADR-082): printed text is
  the most brand-like use of a word. Since [ADR-114](ADR-114-long-marks-and-printed-text.md), with that flag on, one ordinary word that equals a
  catalog mark is "Nên xem" instead of "Cần sửa ngay", never lower.
- The scanner reads the text as it reads a title. Its matching rules, its ruleset and the default scanner are unchanged; what the
  ruleset does for a title (for example the weight of a mark at its start, and its calibration of common words) applies here too.
- Only the trademark check reads it. The listing rules, the image checks and the variation checks do not.
- A change makes the stored audit old through the hash, and the listing is checked again. A "Cần sửa ngay" finding blocks `DRAFT` to
  `READY_TO_EXPORT` like a finding in any text, with the same ADMIN override and reason. The gate needs no rule of its own.

### Screens, import and API

- `/app`: the listing page shows "Chữ in trên thiết kế" after the title, for a listing that stands alone and as a column of a set,
  and a finding leads to it.
- A page sends the typed text among the changed columns of a row under the reserved key `@design`, so save, the test of unsaved text
  and the save of a set need no second path. A save that does not send the key keeps the stored text; a blank value removes it.
- The tracking-sheet import has the target `design_text`. It is content, like the title: a new listing gets it, an existing one only
  with "update content", and an empty cell empties nothing. Kept column mappings are unchanged.
- `/app-api` rows carry `designText`. `/api/v1` and the MCP tools are unchanged.

## Limits and consequences

- The check is as good as what is typed. It does not compare the text with the design file or with the text read from pictures.
- Logos and drawings are not covered.
- The review page of ADR-072 approves a content hash that includes the text, but its list of changes does not show the text.
- The page that creates a listing has no field for it; it is typed on the listing page after creation.
