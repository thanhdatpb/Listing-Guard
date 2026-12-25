# ADR-133: reading the text of designs on an 8 GB server

Status: proposed, 2026-12-25.

## Context

- The text on a design is where most trademark risks of a designer are.
- The AI sidecar always loaded the models for reading text, for embeddings and for objects, and `trademark-setup.sh pictures on` refuses a server under 12 GB
  ([ADR-116](ADR-116-server-setup-of-the-trademark-check.md)). A smaller server read no picture: the designer typed all the text ([ADR-128](ADR-128-the-design-check-on-a-server-that-reads-no-pictures.md)).
- With text reading and embeddings loaded the container peaked at 1.85 GiB, before the object model joined ([measurement of 2026-12-03](../ocr-and-embedding-measurement.md)).

## Decision

### 1. `AI_SIDECAR_ENGINES`

- Names the engines the sidecar loads, separated by commas: `ocr`, `embed`, `look`. Empty or `all` is every one, the default, so a server that does not set it changes nothing. An unknown name stops the start.
- An engine that is off is never loaded. Its routes answer `503` with `off` and no `Retry-After`, `/health` says `off: true` for it, and the container is healthy when every engine it loads is ready.
- The application tells "off" from "not ready" (`SidecarState.OFF`). It asks at most once a minute whether the object search is loaded, and then nothing waits for objects or logos: no picture is
  "Đang kiểm" for them, "Quản trị · Tổng quan" says the object part is off, the duplicate finder asks for no embeddings from a sidecar that loads none, and `measure-designs.sh` measures the text alone.

### 2. A person confirms what the machine read

- Where only the text is read (the setting `listing-guard.workspace.design-check.confirm-read-text`, or a sidecar that says it does not load the object search), a picture read in full is **"Nên xem" at
  least** until a person confirms. The designer looks at the picture, types what the machine missed or read wrong, and confirms. Then the level is the level of the text, and everybody sees "Máy đọc,
  người đã xác nhận" with the name and the time.
- The page says "Hình vẽ và logo trên ảnh chưa được kiểm. Hãy tự xem."
- A design cannot be given to a seller before that confirmation.

### 3. `trademark-setup.sh pictures text`

- Builds the sidecar and runs it with `AI_SIDECAR_ENGINES=ocr` under a memory limit of 2 GB, then turns on the picture store, the design check, the text of listing pictures and the confirmation, and
  turns off the object search and the logo gallery. The `.env` is changed only after the sidecar is ready, and put back when the API does not come up, like the other commands.
- It refuses a server with less than 7,500,000,000 bytes of RAM. A server sold as 8 GB reports about 8.1 billion.
- `pictures on` keeps its rule of 12 GB and sets every engine and 3 GB again; `pictures off` turns reading off in both cases.

### 4. Measured

Text reading only (`AI_SIDECAR_ENGINES=ocr`, 2 threads) on a development machine (amd64, 12 cores, with other programs running), made-up pictures
([ai-sidecar/measure.py](../../ai-sidecar/measure.py)), ten calls a size:

| Container limit | Memory it cannot give back, peak | Container peak with file cache | 1500 px, 20 lines: median | 4000 px, 20 lines: median |
| --- | --- | --- | --- | --- |
| 4 GB | 1.45 GiB | 1.87 GiB | 5.9 s | 1.8 s |
| 2 GB, first run | 1.51 GiB | 1.62 GiB | 2.3 s | 2.3 s |
| 2 GB, second run | 1.59 GiB | 2.00 GiB (the limit: file cache was given back) | 1.8 s | 1.8 s |
| 1.5 GB | killed for memory at 4000 px | | 1.2 s | |

- The largest picture the sidecar takes (25 megapixels, here 5000 px) under 2 GB: with 20 lines a median of 2.4 s; with 80 lines 1.58 GiB, a median of 8 s and 20 s at worst.
- The first picture after a start took up to 9 s. The application waits 30 s for a reading; after that the design says it was not read and the designer types the text.
- **The limit is 2 GB and the least RAM 8 GB.** API 2 GB, PostgreSQL 3 GB and the sidecar 2 GB leave about 1 GB for the system and Docker, and a limit is a ceiling, not what a service uses while idle. So text reading fits
  next to the API and PostgreSQL on 8 GB.

## Consequences

- No migration, no change to `/api/v1`, no new field in the app API: only words.
- A server with `pictures on` behaves as before: the setting is off and every engine is loaded.
- A version from before this one loads every engine whatever `.env` says. So run `pictures off` before going back to it: it sets `AI_SIDECAR_ENGINES=all` and 3 GB again and stops the sidecar.
- A server that reads text only has no embeddings from the sidecar. Where `LISTING_GUARD_EMBEDDING_PROVIDER` is the sidecar, duplicates by meaning are not found until it loads them.

## Open questions

1. Reading is not complete: on made-up designs it read 56% of the words at 1500 px and none of the outlined lettering ([measurement](../ocr-and-embedding-measurement.md)). Proposal: keep the confirmation.
2. After the confirmation a design without a finding is "Ổn", although nothing looked at its drawings; the page says so. Proposal: keep, as on a server whose object search is off today.
3. Measured on a development machine with made-up pictures, not on the 8 GB server and not on real designs. Proposal: after `pictures text`, run `measure-designs.sh` on real designs before relying on the reading.
4. 8 GB holds the limits of the three services only when PostgreSQL is limited to 3 GB, as [the server guide](../deploy-vps.md) says; the Compose default is 4 GB. Proposal: `pictures text` says so and does not change the database.
