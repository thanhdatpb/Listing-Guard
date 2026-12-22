# Design check ("Kiểm thiết kế")

A product designer checks a design picture before any listing exists ([ADR-111](adr/ADR-111-design-check-before-listing.md)).
The text read on the picture and the text the designer types go through the same trademark check as the printed text
(`design_text`, [ADR-105](adr/ADR-105-text-printed-on-the-design.md)) and the text on listing pictures (`image_ocr`,
[ADR-104](adr/ADR-104-text-on-listing-pictures.md)). Off by default.

## Turning it on

| Setting | Value |
| --- | --- |
| `LISTING_GUARD_WORKSPACE_DESIGN_CHECK_ENABLED` (`listing-guard.workspace.design-check.enabled`) | `true` |
| The React app and its menu (`listing-guard.app.nav.enabled`, `listing-guard.app.web.enabled`) | on |
| The listing workspace with projects (`LISTING_GUARD_WORKSPACE_ENABLED`, `LISTING_GUARD_WORKSPACE_PROJECTS_ENABLED`) | on |
| The background audit (`LISTING_GUARD_WORKSPACE_AUDIT_ENABLED`) | on: the check uses its trademark path |
| The asset store (`listing-guard.workspace.assets.enabled` and its directory) | on: the pictures are kept there |
| The AI sidecar for reading text (`listing-guard.ai.sidecar.base-url`, ADR-081/104) | optional; without it no picture is read and every check stays "Nên xem" |

The application refuses to start when the flag is on and the asset store, the workspace, the projects or the background audit are missing. Off, the
menu has no entry and every path under `/app/design-check` and `/app-api/design-checks` answers 404.

## Who sees what

| | Designer (`DESIGNER`) | Lead | Owner | Admin | Seller, reviewer, trademark reviewer |
| --- | --- | --- | --- | --- | --- |
| Send a design to the project | Yes | Yes | Yes | Yes | No |
| See checks | Only their own | Every check of the project | Every check of the tenant | Every check of the tenant | No (403) |
| Check again, read again | Their own | Yes | Yes | Yes | No |
| Attach to a listing | No (edits no listing) | Listings they may edit | Yes | No (edits no listing) | No |
| Any other screen or API | No (403) | As before | As before | As before | As before |

A lead, an owner or an admin gives the role in "Cài đặt › Thành viên" (the choice is there only while the flag is on). A person
who is only a designer has no project picker and no search; `/app` opens the design check.

## Using it

1. "Kiểm thiết kế" › "Gửi thiết kế": a PNG or JPEG (at most 10 MB and 25 megapixels), a name, the marketplace and, optionally, the
   printed text, one printed line per line.
2. The result page shows the picture, the text read from it, the typed text and what was found in the three levels: "Cần sửa
   ngay", "Nên xem" and "Ổn".
3. A picture that is not read yet, whose reading failed or was cut is never "Ổn": the page says "Chưa đọc hết chữ trên ảnh".
   "Đọc lại" asks the reading job to try again. A check without a served trademark catalog is never "Ổn" either.
4. Every page says "Chưa kiểm logo, sản phẩm và nhân vật trong hình. Hãy tự xem ảnh.": only text is checked.
5. "Kiểm lại" checks again with the catalog, watchlists and allowlist served now.
6. "Gắn vào listing": a lead or an owner finds a listing of the same project by its SKU and attaches the design. The picture and
   its reading are copied to the listing as a design picture; the listing is then checked on its own.

## Data and operations

- Table `workspace_design_check` (V108); pictures in the asset store under `client/project/check`.
- `workspace purge` deletes the checks and their pictures with the tenant. `workspace export` does not include them yet.
- Logs carry ids only, never the name of a design, its texts or the name of the uploaded file.
