# ADR-112: listed objects drawn in a picture

Status: proposed, 2026-12-22.

## Context

A design can show a recognisable branded product with no logo and no text: a person holding a phone that looks like an iPhone, for
example. The text checks ([ADR-104](ADR-104-text-on-listing-pictures.md), [ADR-105](ADR-105-text-printed-on-the-design.md),
[ADR-111](ADR-111-design-check-before-listing.md)) see nothing of it, and every page of the design check says that the picture
itself is not looked at.

A model can say "there may be a phone here". It cannot say whose phone it is, and it is not asked to.

## Decision

### What the model does

- A third route of the AI sidecar ([ADR-081](ADR-081-split-pane-workbench-and-hybrid-ai-sidecar.md)): `POST /internal/look`, one
  picture in, `{model, list, objects: [{code, score, box}]}` out. `objects` has one entry per object of the list, with its best
  score and the box of the part that scored it. The thresholds are applied by the application, not by the sidecar.
- Model `google/siglip2-base-patch16-256`, pinned to commit `3f9f96cb90da5dbc758b01813f2f6f1aee24c1ab` in `app/models.py`.
  Its model page states the licence Apache 2.0 (read 2026-12-22).
- The text vectors of the list are computed while the image is built (`build_labels.py`); only the image part of the model is in
  the running service. The build fails when "image part times stored vectors" differs from the whole model.
- The whole picture and overlapping 2x2 and 3x3 parts of it (14 in all) are scored, so that a small object is not lost.
- The limits of `/internal/ocr` (10 MB, 25 megapixels, JPEG or PNG by content) and its rule of one request at a time (503 with
  `Retry-After` when busy). Nothing leaves the server; no answer and no log line holds anything of a picture.

### The list

`design-objects-2026-12.yaml` is versioned and held twice, byte for byte: by the sidecar (phrases) and by `image-checker`
(names, thresholds, questions, fix suggestions). A test compares the two. The application refuses an answer made with another
list. Thirteen objects: smartphone, game controller, sneaker, headphones, laptop, wrist watch, camera, car, motorcycle, tractor,
toy brick, teddy bear, guitar.

**Every threshold is 0.10 and unverified** (`verified: false`). They stay unverified until the owner has run
`measure_objects.py` on at least 100 real designs.

### Levels

A person decides; the model only asks.

| Situation | Level |
| --- | --- |
| The model reports an object, nobody answered | "Nên xem", worded "Có thể có điện thoại trong hình" |
| A question about a logo or a brand word answered yes | "Cần sửa ngay" |
| Only other questions answered yes | "Nên xem" |
| Every question answered no | "Ổn" |
| The picture was not looked at, or looking failed, or the sidecar is off | "Chưa kiểm được hình", at least "Nên xem" |

The model alone never gives more than "Nên xem". No wording says that anything is, or is not, allowed.

Answers are appended to `workspace_picture_answer` with who and when; the latest counts. An answer is for the bytes (SHA-256)
and the list version it was given for: a new picture, or a new list, has no answers.

### Data and jobs (V109)

`workspace_picture_look` (what was seen in one picture) and `workspace_picture_answer`. Both carry `client_id`; neither has a
foreign key to a picture. A job (`workspace-picture-look`) looks at the pictures of listings and of design checks, oldest first,
one at a time. A picture a ready sidecar fails on three times is kept as `FAILED`; a person may ask again. `workspace purge`
deletes both tables with the tenant; `workspace export` does not include them.

### Where it shows

"Kiểm thiết kế" (the list, the result and its level, which is the worse of the text and of the picture) and the "Ảnh" tab of a
listing. **It blocks nothing** in this version: no audit finding, no change of a listing's state, of approval or of export.

### Flag

`listing-guard.workspace.design-objects.enabled` (`LISTING_GUARD_WORKSPACE_DESIGN_OBJECTS_ENABLED`), default `false`. It needs the
asset store. Looking needs `listing-guard.ai.sidecar.base-url`.

## Measured so far

On drawn pictures only, in Docker on a developer's x86 machine, `AI_SIDECAR_THREADS=2`, no network:

- Twelve pictures through `measure_objects.py`: the six with a drawn phone were reported as `smartphone`, the six without any
  object had no flag. About 3.8 s per picture (p50), 4.0 s (p95). Peak memory of the measuring process, the look model alone:
  1014 MB.
- Drawn guitar and laptop pictures scored 0.82 and 0.87 for their own object.

This shows that the pieces work. It says **nothing** about how often the model is right on real designs. arm64 (the deployment
target in [deploy-oracle.md](../deploy-oracle.md)) was not measured.

## Limits and consequences

- Only the thirteen listed objects are looked for. A logo, a character or any other product is not, and the screens say so.
- A miss is silent: "no listed object seen" is not "no branded product in the picture", and the screen says to look.
- The image of the sidecar grows by the look model (about 370 MB of weights), and it holds one more model in memory. Its Compose
  limit (`AI_SIDECAR_MEM_LIMIT`, 3 GB) was not measured with a large OCR and a look at once.
- Looking has its own slot: one look and one OCR can run at the same time.
- The statements the two screens add with the flag on were not measured against the budget of 15 per request.

## Open questions for the maintainer

1. Should a "Cần sửa ngay" from these answers block ready or approval in a later version?
2. Should the answers go into `workspace export`?
3. Who may answer on a listing picture? Today: who may edit the listing.
