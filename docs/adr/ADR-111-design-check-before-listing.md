# ADR-111: checking a design before any listing exists

Status: proposed, 2026-12-22.

## Context

A product designer makes a design picture long before a seller writes a listing for it. The checks of the text printed on a
product ([ADR-105](ADR-105-text-printed-on-the-design.md)) and of the text read on a picture
([ADR-104](ADR-104-text-on-listing-pictures.md)) only run on a listing. A design with a mark in it was therefore found only after
the seller had built the listing, sometimes after the mockups were made. The designer had no way in: a project role that sees
listings sees far more than a designer needs, and the reviewers of [ADR-109](ADR-109-project-scoped-trademark-investigation.md)
investigate listings, not designs.

## Decision

### Data (V108)

- A new table `workspace_design_check`: the client, the project, the uploader (`ON DELETE SET NULL`), a name (at most 120
  characters), the marketplace the design is meant for, the picture as a listing picture keeps it (storage, object key, SHA-256,
  type, size, width and height), the reading of its text (status, engine, text, as in `workspace_listing_asset`), the typed text
  (at most 2,000 characters, as `design_text`), the findings (JSONB), the level, whether the check was complete, and the times of
  the check and of the upload.
- The picture is stored through the same `AssetStore` as a listing picture, under the key `client/project/check`.
- A `CHECK` makes the central rule of this ADR a rule of the database: `level = 'OK'` needs `complete`.
- The CHECK of `workspace_project_member.role` gains `DESIGNER`. Additive only: no column or row of another table changes.
- `workspace purge` counts and deletes the new table with the tenant, and counts its pictures when it decides whether the asset
  store must be opened. `workspace export` does not include design checks yet (open question 5).

### The role

- A project role `DESIGNER`. In `ProjectPermissions` it is `NO` for every operation of the matrix of
  [ADR-066](ADR-066-projects-brands-and-project-roles.md): a designer sees no listing, account, brand, review or setting.
- A new pure function, `ProjectPermissions.designChecks(role, member)`: `OWNER` and `ADMIN` `YES` (every check of the tenant),
  `LEAD` `YES` (every check of the project), `DESIGNER` `OWN` (only the checks they sent), everyone else `NO`. A
  `TRADEMARK_REVIEWER` is `NO`, whatever their membership.
- `ProjectAccess` reads the designer memberships at each request, with the others, and never counts them as a visible project:
  a person who is only a designer has no project in the picker, the search or any other screen.
- A person who only designs is held to this screen twice, as in ADR-109: `DesignerAccess` refuses every other route of
  `/app-api` and `/app` with 403, whatever the flag (the old `/console` only redirects to `/app`), and `ScreenAccess` closes every
  other screen. The queries of the checks filter by tenant and project, and by uploader for `OWN`, in SQL.
- No other permission changes. The role is offered in the members page only while the flag is on (or when a member already has it).

### The flow

1. Upload a PNG or JPEG under the limits of a listing picture (`UploadedImage`: 10 MB, 25 megapixels; the server reads the bytes,
   never the name of the file), with a name, the marketplace and, if the designer wishes, the printed text.
2. The design is checked at once with what it has: the typed text, and the picture as not read yet.
3. The existing reading job (`ImageTextReader`, ADR-104) reads the picture. It now also reads from `ReadingQueue` beans: the design
   checks are one, and the oldest unread picture of the listings and of every queue goes first. When the reading is kept, the
   design is checked again.
4. Both texts go through `ListingAuditor.checkDesign`, which calls the same private methods as the audit of a listing: the typed
   text as `design_text` (scanned as a title, ADR-105) and the picture text as `image_ocr` (ADR-104), with the same trademark
   scanner, rules, catalog, watchlists and allowlist the project's listings get. There is no second matcher, and the
   scanner, its rules and its default are unchanged.
5. A check is complete when both texts were scanned in full, the picture was read in full and a catalog is served. Its level:
   `FIX` ("Cần sửa ngay") for any finding of weight 3, `WATCH` ("Nên xem") for weight 2 **or whenever the check is not complete**,
   `OK` ("Ổn") otherwise. A picture not read yet, a failed reading and a reading that was cut are therefore never "Ổn"; they carry
   the finding "Chưa đọc hết chữ trên ảnh" (`image_text_unread` or `image_text_incomplete`).
6. Every page of the screen says "Chưa kiểm logo, sản phẩm và nhân vật trong hình. Hãy tự xem ảnh."
7. "Kiểm lại" checks a design again with what is served now; "Đọc lại" puts a picture whose reading failed, was cut or was empty
   back in front of the job.

### Attaching to a listing

A lead or an owner (who sees the check **and** may edit the listing) finds a listing of the design's project by its exact SKU and
attaches the design. The picture is copied as a `DESIGN` picture of the listing (`ListingAssets.attachDesign`) with its reading,
so it is not read twice; the same picture attached twice is one picture. The listing is then audited by itself, as after any new
picture: none of the design check's findings or its level is copied.

### The screen and the flag

- `/app/design-check` (list and form) and `/app/design-check/{id}` (the result), menu entry "Kiểm thiết kế" for an owner, an
  admin, a lead and a designer.
- `/app-api/design-checks` (list, upload), `/{id}` (result), `/{id}/file` (the picture: `no-store`, `nosniff`, a sandbox CSP),
  `/{id}/check`, `/{id}/read`, `/{id}/listings?sku=` and `/{id}/attach`. Every POST needs the CSRF token of the session.
- `listing-guard.workspace.design-check.enabled` (`LISTING_GUARD_WORKSPACE_DESIGN_CHECK_ENABLED`), default `false`. Off: no menu
  entry, and every path of the API and of the page answers 404. On, it needs the workspace with projects, the background audit and
  the asset store (`listing-guard.workspace.assets.enabled`); reading text needs the AI sidecar as in ADR-104. Without it every check stays
  "Nên xem" and the page says why.
- Logs carry ids only: no name, typed text, read text or file name of a design.

## Limits and consequences

- Only text is checked. Logos, products and characters drawn in the picture are not, and the screen says so on every page.
- A design check is not a listing check: a listing that gets the design is audited on its own, and the "Ổn" of a design does not
  make a listing ready.
- A check is kept until the tenant is purged; there is no delete yet.

## Open questions for the maintainer

1. May a seller of the project (who may edit the listing) attach a design they cannot see? Today no: attaching needs both rights.
2. Should a designer be able to delete their own check, and a lead any check of the project?
3. Should the server refuse to give the `DESIGNER` role while the flag is off? Today only the members page hides the choice.
4. Should a design check count against a quota of the plan?
5. Should `workspace export` include design checks and their pictures?
