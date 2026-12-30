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
| `LISTING_GUARD_WORKSPACE_DESIGN_CHECK_CONFIRM_READ_TEXT` (`listing-guard.workspace.design-check.confirm-read-text`) | `false`; `true` on a server that only reads text, where a person confirms what was read ([ADR-133](adr/ADR-133-reading-the-text-of-designs-on-an-8-gb-server.md)) |
| `LISTING_GUARD_WORKSPACE_DESIGN_CHECK_EVIDENCE_ENABLED` (`listing-guard.workspace.design-check.evidence.enabled`) | `false`; `true` adds [the evidence of a check](#the-evidence-of-a-check) |
| `AI_SIDECAR_OCR_DARK_COPY` (the sidecar) | `false`; `true` reads light print on a transparent ground, which is otherwise read in part or not at all ([measured](quality/ai/multimodal-evaluation.md)) |

The application refuses to start when the flag is on and the asset store, the workspace, the projects or the background audit are missing. Off, the
menu has no entry and every path under `/app/design-check` and `/app-api/design-checks` answers 404.

Giving a design to a seller ([below](#giving-a-design-to-a-seller)) needs no flag of its own. "Tạo listing" of a design also needs
`LISTING_GUARD_WORKSPACE_FAMILIES_ENABLED` and `LISTING_GUARD_WORKSPACE_LISTING_PAGE_ENABLED`; without them a design is only attached to a listing that exists.

On a server with Docker Compose ([the server guide](deploy-vps.md#9-catalog-trademark)):

| Command of `scripts/vps/trademark-setup.sh` | What it turns on | RAM |
| --- | --- | --- |
| `designs on` | The design check and the picture store. Nothing reads the pictures: the designer types the text and confirms it ([ADR-128](adr/ADR-128-the-design-check-on-a-server-that-reads-no-pictures.md)) | No rule |
| `pictures text` | The same, and the sidecar that only reads the text: a person confirms what was read, and objects and logos are not checked ([ADR-133](adr/ADR-133-reading-the-text-of-designs-on-an-8-gb-server.md)) | 8 GB |
| `pictures on` | The same, and the sidecar that reads the text and looks for objects ([ADR-116](adr/ADR-116-server-setup-of-the-trademark-check.md)) | 12 GB |

`pictures off` turns the reading off and leaves the design check on; `designs off` turns the design check off.

## Who sees what

| | Designer (`DESIGNER`) | Lead | Owner | Admin | Seller | Reviewer, trademark reviewer |
| --- | --- | --- | --- | --- | --- | --- |
| Send a design to the project, send a new version | Yes | Yes | Yes | Yes | No | No |
| See checks | Only their own | Every check of the project | Every check of the tenant | Every check of the tenant | Only those that are with them | No (403) |
| Check again, read again, write a reason, confirm the text | Their own | Yes | Yes | Yes | No | No |
| Give to a seller, take back | Their own | Yes | Yes | Yes | No | No |
| Give back to the designer | No | No | No | No | Those that are with them | No |
| Attach to a listing | No (edits no listing) | Listings they may edit | Yes | No (edits no listing) | Listings they may edit | No |
| Any other screen or API | No (403) | As before | As before | As before | As before | As before |

A lead gives the role in "Cài đặt › Thành viên project", an owner or an admin in "Quản trị › Mọi người" (the choice is there only while the flag is on). A person
who is only a designer has no project picker and no search; `/app` opens the design check.

## Using it

1. "Kiểm thiết kế" › "Gửi thiết kế": choose or drop up to twenty PNG or JPEG pictures (each at most 10 MB and 25 megapixels), each with its own name and,
   optionally, its printed text, one printed line per line; the marketplace is for all of them. They are sent one after another. A design that was refused stays in the
   form with the reason, and "Gửi lại những thiết kế chưa gửi được" sends only those. The name of a file is shown on the page and never sent
   ([ADR-120](adr/ADR-120-several-designs-at-once.md)).
2. The result page shows the picture on the left with numbered frames, and on the right what is to do ("Sửa 1 chỗ, trả lời 1 câu hỏi, xem 2 chỗ") with the same
   numbers ([ADR-123](adr/ADR-123-pictures-with-numbered-marks.md)). Each card names the word or object, its level, the reason, the source with the date of its
   data, the link to the USPTO and the question, if there is one. What has no problem is folded in one line, with the text read and the typed text in it.
   The levels are "Cần sửa ngay", "Nên xem" and "Ổn". A logo of the gallery has a card and no frame.
   With the [noise reduction](trademark-noise-reduction.md) on, one ordinary English word that is also a registered mark is "Nên xem", with the
   reason, not "Cần sửa ngay" ([ADR-114](adr/ADR-114-long-marks-and-printed-text.md)). A phrase, a name on the watchlist and a well-known brand keep their level.
   With it on, names of the scanner's own lists are found too, with or without a catalog ([ADR-115](adr/ADR-115-well-known-names.md)), and so are slogans,
   product names, fan names and catchphrases ([ADR-122](adr/ADR-122-slogans-and-nicknames.md)). A name that is also a word ("Belle", "Giants") is found when the typed text or the text on the
   picture says whose it is ([ADR-129](adr/ADR-129-cues-from-the-whole-listing.md)).
3. A picture that is not read yet, whose reading failed or was cut is never "Ổn", and the page says why: "Máy đang đọc chữ trên ảnh" while it waits, "Chưa bật
   đọc chữ trên ảnh" when nothing reads pictures, and "Chưa đọc hết chữ trên ảnh" after a reading that failed or was cut. "Đọc lại" asks the reading job to
   try again. After ten minutes without an answer a design is not "Đang kiểm" any more: it stands under "Cần trả lời" with "Xác nhận chữ trên ảnh", and a reading that
   comes later still counts. Where nothing reads pictures it stands there from the start. A check without a served trademark catalog is never "Ổn" either.
   Where only the text is read ([ADR-133](adr/ADR-133-reading-the-text-of-designs-on-an-8-gb-server.md): the sidecar loads no object search, or the setting above is
   `true`), a picture read in full is not "Ổn" until a person confirms the text: the designer looks at the picture, types what the machine missed or read wrong and
   confirms. The page says that drawings and logos on the picture were not checked.
   A picture that was read before the frames existed has none on its text; the page says so, and "Đọc lại" adds them.
4. The text is always checked: what was typed, and what the AI sidecar read on the picture. The rest of the picture is checked only with the flags
   below, each off by default, and every page says what is not checked:

   | Flag that is on | Also checked | What the page says |
   | --- | --- | --- |
   | none of them | nothing else | "Máy chỉ kiểm chữ, nên bỏ sót logo, sản phẩm và nhân vật trong hình. Hãy tự xem ảnh." |
   | `LISTING_GUARD_WORKSPACE_DESIGN_OBJECTS_ENABLED` | a short list of [objects and characters](#objects-and-characters-drawn-in-the-picture) | "Máy có thể bỏ sót logo và nhân vật: nó chỉ tìm một danh sách ngắn. Hãy tự xem ảnh." |
   | `LISTING_GUARD_WORKSPACE_LOGO_GALLERY_ENABLED`, needs the flag above | the logos of the operator's [gallery](logo-gallery.md), no others | the line above, and with the objects one of "Đã so với {n} logo trong thư viện. Logo khác chưa được kiểm.", "Chưa kiểm logo: thư viện logo đang trống." and "Hình này chưa được so với thư viện logo." |
   | `LISTING_GUARD_WORKSPACE_TAKEDOWNS_ENABLED` | designs of the company that were [taken down](taken-down-designs.md) | a line only when the design is the same as one of them or looks like it, or when it was not compared yet or could not be read |

   The objects and the logos need the AI sidecar. The designs that were taken down do not.
5. "Kiểm lại" checks again with the catalog, watchlists and allowlist served now.
6. The list shows each design with a small picture, its level, why it stands there and the one next step. It is filtered by "Cần sửa", "Cần trả lời" (a question is
   open, something is to look at, or a part of the check could not run), "Đang kiểm", "Ổn" and "Tất cả", each with its count. "Trước" and "Tiếp" on a result go
   through the chosen ones. Only the newest two hundred designs are shown and counted.
7. "Gắn vào listing": a lead, an owner or the seller who has the design finds a listing of the same project by its SKU and attaches the design. The picture and
   its reading are copied to the listing as a design picture; the listing is then checked on its own. A text that a person typed **and confirmed** goes into an empty
   "Chữ in trên thiết kế", and the listing says who confirmed it and when. A text that is there is never changed. A listing that was "Sẵn sàng xuất" is a draft again.

## Giving a design to a seller

[ADR-124](adr/ADR-124-handing-a-design-to-a-seller.md). A designer gives a checked design straight to a seller of the project; no lead stands in between.

1. **A corrected picture is a new version.** "Gửi bản sửa" on the result page sends it: "Bản 2" of the same design, with its name and marketplace. The list shows the
   newest version; the older ones stay readable from the page.
2. **"Giao cho seller" opens when nothing is left to do.** Until then the page says what is left. "Cần sửa ngay" needs a new version, a question needs its answer, and
   everything that stays "Nên xem" needs a written reason (at most 500 characters), also a part of the check that did not run. The words of the version before are
   offered. All of it is asked again when the design is given. A reason for a likeness with a design that was taken down counts for that one design only. A reason for a word counts for that word and
   that mark: a new catalog or a new watchlist entry does not ask for it again, another word or a higher level does ([ADR-127](adr/ADR-127-a-reason-belongs-to-what-it-is-about.md)).
3. **When no machine reads the picture** (reading is off, failed, was cut, or the picture has waited for more than ten minutes) the designer types all the text of the
   picture and confirms it. The text is checked, the design stays "Nên xem", and everybody sees "Người xác nhận, máy chưa đọc" with the name and the time. Where only
   the text is read, the designer confirms what the machine read too, and everybody sees "Máy đọc, người đã xác nhận".
4. **The seller** finds the design in the menu under "Thiết kế được giao" and in the row "Thiết kế mới được giao" on "Listing", with the picture and the result. "Tạo listing"
   makes a listing with the design attached; "Gắn vào listing có sẵn" finds one by its SKU.
5. **"Gửi trả"** gives it back with a note: it stands under "Cần sửa" of the designer, who sends a new version. **"Lấy lại"** takes it back while no listing of the project
   has the picture.
6. The numbers in the menu are the notice in the app. E-mails about designs are sent only where the e-mails of the review are on (`LISTING_GUARD_WORKSPACE_REVIEW_EMAIL_ENABLED`),
   to whoever did not turn them off, with the two counts and a link and nothing else.

A design a seller has is not changed by anybody else, one version is with one seller at a time, and a seller who leaves the project sees it no more. When a late reading or
a new entry of a design that was taken down makes it "Cần sửa ngay", the seller can only give it back. In a project that is switched off its designs are only read.

## Objects and characters drawn in the picture

Off by default ([ADR-112](adr/ADR-112-listed-objects-drawn-in-a-picture.md)): `LISTING_GUARD_WORKSPACE_DESIGN_OBJECTS_ENABLED=true`. It needs the asset
store, and the AI sidecar to look. It works on the pictures of listings (tab "Ảnh") too, and does not need the design check itself.

- A short list of objects is looked for: phone, game controller, sneaker, headphones, laptop, wrist watch, camera, car, motorcycle, tractor, toy
  brick, teddy bear, guitar; and thirty characters ([ADR-117](adr/ADR-117-picture-list-with-characters-and-operator-thresholds.md)). Logos are not.
- The page says "Có thể có điện thoại trong hình" and asks questions. A yes to a logo or a brand word is "Cần sửa ngay", a yes to another question
  "Nên xem", all no "Ổn". Who answered and when is kept and shown.
- A character has one question, "Nhân vật trong hình có phải {tên} không?": yes is "Cần sửa ngay", no is "Ổn". At most the three best of a picture are shown.
- A picture not looked at says "Chưa kiểm được hình" and is never "Ổn"; after a failure "Kiểm hình lại" tries again.
- It blocks nothing: not ready, approval or export.
- An answer stays valid under a new list or another threshold while the picture and the questions are the same.

**Thresholds.** Everything starts at a score of 0.10, which is unverified. To change that on a server, write `operator/picture-thresholds.yaml` in the checkout
(the folder is git-ignored), set `LISTING_GUARD_WORKSPACE_PICTURE_THRESHOLDS=/operator/picture-thresholds.yaml` in `.env` and recreate the API:

```yaml
objects:
  default: 0.10        # every object and character without a line of its own
  smartphone: 0.15
  pikachu: 0.20
```

Nothing is looked at again and no answer is lost. A file with a mistake stops the start. The codes are in
[the list](../ai-sidecar/design-objects-2026-12b.yaml); [the sidecar's measuring tool](../ai-sidecar/README.md#the-object-search) shows found, missed and false
flags per code.

## Logos

Off by default: the parts of the picture are compared with a gallery of registered logos an operator chose. See [the gallery of logos](logo-gallery.md)
([ADR-118](adr/ADR-118-gallery-of-logos.md)).

## Designs that were taken down

Off by default: a lead marks a design "Đã bị gỡ", and a design that is the same or looks like it is reported. See
[designs that were taken down](taken-down-designs.md) ([ADR-119](adr/ADR-119-designs-that-were-taken-down.md)).

## USPTO status of a mark

Off by default ([ADR-113](adr/ADR-113-uspto-status-of-the-marks-findings-name.md)): a trademark finding with a USPTO serial number shows the last known
status and the button "Kiểm tra trạng thái USPTO". A designer may ask only on their own checks. The status never changes the level of the check. See
[the catalog guide](trademark-catalog.md#one-finding-at-a-time-kiểm-tra-trạng-thái-uspto).

## The evidence of a check

Off by default. `GET /app-api/design-checks/{id}/evidence` gives, to whoever sees the check, what is known of its picture with each part named by its source: the
picture and its version, the typed text, the lines read, the findings, what the picture looks like, and what was not analysed. It holds no level and changes none.
`POST` on the same path adds an explanation of the findings, only for a current check and only for a tenant the listing review's model is allowed for. No screen
shows it. See [the architecture note](architecture/ai-multimodal-intelligence.md).

When OCR reads no text or flags a line as uncertain, confirm the printed text on that revision before giving it to a seller.
Enter the text you see, or confirm an empty text field after inspecting artwork that has no text. The page shows the OCR result
and the confirmation. Existing findings and the other handoff checks still apply. See [AI-MM02](quality/ai/ocr-reliability-v2.md).

## Measuring it on real designs

`scripts/vps/measure-designs.sh <folder> [labels.csv]` runs the reading, the text check and the object search on a folder of designs on the server itself and
prints totals only: pictures per level, findings per rule, time per picture and, with labels (`file name,FIX|WATCH|OK`), missed and false flags. No file name,
text or mark is printed and nothing is stored. It belongs to no client, so no watchlist or allowlist applies
([ADR-116](adr/ADR-116-server-setup-of-the-trademark-check.md)).

## Data and operations

- Table `workspace_design_check` (V108; the places of the lines read since V114); pictures in the asset store under `client/project/check`, each with a small copy
  (`.small`, at most 320 pixels) once the list has shown it.
- Its columns `catalog_version` and `ruleset_version` (V127) say what a check was compared with. The evidence of a check made before them counts it as outdated
  until it is checked again.
- Table `workspace_design_step` (V115): the log of the versions, reasons, confirmations, givings, uses, returns and takings back. A row is never changed, but for the
  time its e-mail went out.
- `workspace purge` deletes the checks, their pictures and their log with the tenant. `workspace export` does not include them yet.
- Tables `workspace_picture_look` and `workspace_picture_answer` (V109) for the objects; `workspace purge` deletes them, `workspace export`
  does not include them.
- Table `workspace_picture_vector` (V112), the image vectors of pictures compared with the gallery of logos: purged, not exported.
- Logs carry ids only, never the name of a design, its texts, a reason, a note or the name of the uploaded file.
