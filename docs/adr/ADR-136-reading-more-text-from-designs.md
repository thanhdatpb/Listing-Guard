# ADR-136: reading more text from designs on an 8 GB server

Status: proposed, 2026-12-25.

## Context

- The text on a design is where most trademark risks of a designer are, and the sidecar missed much of it: on 30 made-up designs it read 56 of 100 words
  ([measurement of 2026-12-03](../ocr-and-embedding-measurement.md)).
- It looked for lines on a copy of at most 2048 px, so a 1500 px design was not made smaller at all. The measurement of then already found that large lettering reads better on a smaller copy.
- On an 8 GB server only the text is read ([ADR-133](ADR-133-reading-the-text-of-designs-on-an-8-gb-server.md)), under a memory limit of 2 GB.

## Decision

### 1. Two detection sizes, the smaller one standing

- Lines are looked for on a copy of at most **640 px** on its longer side and then on one of at most **960 px**; the text is read from the picture as sent. The second reading is left out when the
  picture is not larger than 640 px.
- The 640 px reading stands as it is. The 960 px reading only adds the lines it does not have: two boxes are one line when they share half of the smaller one. With additions, the lines are in the order of the page.
- Why two: 640 px alone read the most words, but on the largest picture the sidecar takes (25 megapixels, 80 lines of small text) it read 72 lines of 80. With 960 px added it reads 80.

### 2. The ONNX engine is not taken

- Tried: RapidOCR 3.10.1 (Apache-2.0) with the PP-OCRv6 small models inside its wheel as ONNX (Apache-2.0, upstream weights of PaddleOCR; the wheel's `MODEL_LICENSES.md` names them and their SHA-256), on ONNX Runtime 1.23.2 (MIT).
- The rule was: take it only if it reads at least as many words and needs at most half the memory. It reads **fewer** words than today's engine at every size on the 30 designs
  (68 against 70 at 960 px, 69 against 73 at 640 px), so it is not taken, although it needs far less memory. Nothing is added to the image and there is no setting for a second engine.

### 3. A smaller memory limit for reading text

- `trademark-setup.sh pictures text` sets **1.5 GB** (`AI_SIDECAR_MEM_LIMIT=1536m`), before 2 GB.
- The image sets `MALLOC_ARENA_MAX=2`: fewer memory pools of the C library. The reading peak fell from 1.18 to 1.05 GiB with no change in speed.
- A picture is decoded inside its engine's turn, not before it. Six large requests at once held six decoded pictures and killed the container, under today's 2 GB too. A request that is refused as busy now
  holds only the bytes it sent.
- A server that still has 2 GB from before keeps working. `pictures on` and `pictures off` read 2 GB as the limit of reading text, as they read 1.5 GB, and set 3 GB again.

### 4. The object model stays where it is

With every engine loaded, a large reading, a large look and 64 long texts at once needed **2.68 GiB** that cannot be given back, under a 3 GB limit; under 2 GB the container was killed. API 2 GB,
PostgreSQL 3 GB and a 3 GB sidecar are 8 GB with nothing left for the system, so it cannot be defended on 8 GB. `pictures on` keeps its 12 GB and 3 GB.

### 5. The page says what is often missed

The note asking to confirm the machine's text, and the place where the text read is shown, say that curved, worn or outlined letters are often missed. The confirmation itself is unchanged.

## Measured

Made-up pictures from a fixed seed, every brand word invented: the 30 designs of the earlier measurement (straight, handwritten-style, curved, worn, busy background) and 18 new ones (small text, text on a
photographed shirt, outlined letters), 160 words. One fresh container per configuration, 2 threads, a development machine (amd64, 12 cores). "Stray" is a word read that was not drawn; memory is the
peak resident set of the process. Script: [eval/ocr/compare_ocr_engines.py](../../eval/ocr/compare_ocr_engines.py).

| Engine and detection size | Words, the 30 designs | Words, all 48 | Stray | Seconds a picture, median | Memory, MB |
| --- | --- | --- | --- | --- | --- |
| PaddleOCR, 2048 px (before) | 56 / 100 | 111 / 160 | 35 | 0.70 | 1377 |
| PaddleOCR, 960 px | 70 / 100 | 128 / 160 | 29 | 0.33 | 1163 |
| PaddleOCR, 640 px | 73 / 100 | 133 / 160 | 20 | 0.13 | 1066 |
| PaddleOCR, 960 and 640 px, the surer line kept | 71 / 100 | 131 / 160 | 21 | 0.54 | 1226 |
| **PaddleOCR, 640 then 960 px, 640 standing** | **73 / 100** | **133 / 160** | **20** | **0.32** | **1159** |
| RapidOCR, 960 px | 68 / 100 | 128 / 160 | 19 | 0.51 | 651 |
| RapidOCR, 640 px | 69 / 100 | 129 / 160 | 20 | 0.24 | 409 |
| RapidOCR, 960 and 640 px | 69 / 100 | 129 / 160 | 21 | 0.75 | 500 |

By kind of picture, before and after: handwritten-style 13 → 19 of 20, curved 12 → 14, busy background 11 → 20, outlined 15 → 20; straight, small and photographed text stay at 20; **worn (hollow and speckled)
letters are 0 of 20 in every configuration**. Six designs at 4500 px with letters of 2% and 1.2% of their height (20 words): 20 of 20 at 640, 960, both and 2048 px, 19 at 1280 px.

The running service, timed with [ai-sidecar/measure.py](../../ai-sidecar/measure.py) (ten calls a size) from a second container, no swap:

| | 1500 px, 20 lines | 4000 px, 20 lines | 5000 px, 80 lines | Lines read of 80 | Memory it cannot give back, peak |
| --- | --- | --- | --- | --- | --- |
| before (2048 px) | 1.3 s | 1.6 to 1.9 s | 4.4 to 4.9 s | 80 | 1.66 GiB |
| 640 px alone | 1.1 s | 1.2 s | 2.5 s | 72 | 1.15 GiB |
| 640 then 960 px | 1.9 to 2.3 s | 2.2 s | 5.8 to 6.1 s | 80 | 1.17 GiB; 1.05 GiB with `MALLOC_ARENA_MAX=2` |

Six requests with the 25 megapixel picture at once, five times: with the picture decoded before the engine's turn the container was killed under 2 GB (today), 1.5 GB and 1.25 GB; decoded inside it, it
answered 5 and said busy to 25 under 1.5 GB, and was killed under 1.25 GB. The application itself sends one reading at a time.

## Consequences

- No migration, no change to `/api/v1`, no new setting. The sidecar image is built again by the update.
- After the update, run `trademark-setup.sh pictures text` again to set the smaller limit.
- Before going back to a release from before this one while reading text is on, run `pictures off` first: the older sidecar needs 1.66 GiB on a large picture and 1.5 GB can kill it. Run `pictures text`
  again after the step back.
- A picture full of text is read about twice as long, up to 6 s for the largest on the development machine; the application waits 30 s.

## Open questions

1. RapidOCR needs 38% of the memory (409 against 1066 MB at 640 px) and reads 4 words of 160 fewer. Proposal: keep PaddleOCR, and compare both on real designs before deciding again.
2. Two readings cost time on pictures full of text (table above). Proposal: keep; reading runs in the background.
3. Nothing reads worn lettering. Proposal: keep the confirmation by a person.
4. Measured on a development machine with made-up pictures, not on the 8 GB server and not on real designs. Proposal: after the update, run `measure-designs.sh` on real designs on the server.
5. 1.5 GB leaves about 0.45 GiB above the measured peak of one reading; a burst of large pictures still kills the service at 1.25 GB. Proposal: keep 1.5 GB.
