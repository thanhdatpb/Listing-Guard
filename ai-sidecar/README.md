# AI sidecar

A small, stateless Python service that does three computations for Listing Guard ([ADR-081](../docs/adr/ADR-081-split-pane-workbench-and-hybrid-ai-sidecar.md) §1):
reading the text of a picture, turning texts into vectors, and scoring a picture against a short list of objects and characters
([ADR-112](../docs/adr/ADR-112-listed-objects-drawn-in-a-picture.md), [ADR-117](../docs/adr/ADR-117-picture-list-with-characters-and-operator-thresholds.md)). It has no database, knows nothing about clients, and has **no authentication**:
it is reachable on the Compose network only. All business decisions stay in the Java application.

| Route | In | Out |
| --- | --- | --- |
| `POST /internal/ocr` | multipart, one part `image` (JPEG or PNG) | `{engine, model, lines[{text, confidence, box}], truncated}` |
| `POST /internal/embed` | `{"texts": [...]}` | `{model, dims: 384, vectors[]}` |
| `POST /internal/look` | multipart, one part `image` (JPEG or PNG) | `{model, list, objects[{code, score, box}]}`: every object of the list, its best score and where. With `?vectors=true` also `dims` and `parts[{box, vector}]`, the image vector of every part (ADR-118) |
| `POST /internal/logo` | multipart, one part `image` (JPEG or PNG) | `{model, dims, vector}`: the image vector of one logo, without the empty paper around it (ADR-118) |
| `GET /health` | | `{ocr: {ready, model}, embed: {ready, model}, look: {ready, model}}`; an engine that is off also says `off: true` |

## Engines

`AI_SIDECAR_ENGINES` names the engines to load, separated by commas: `ocr`, `embed`, `look`. Empty or `all` (the default) loads every one; an unknown
name stops the start ([ADR-133](../docs/adr/ADR-133-reading-the-text-of-designs-on-an-8-gb-server.md)). An engine that is off is never loaded, its routes answer
`503` with `{"error": "off"}` and no `Retry-After`, `/health` says `off: true`, and the application does not wait for its answer. `look` also serves the
logo search.

## Light print on a transparent ground

A picture that can be seen through is read as printed on white, so white or very light ink is not there at all. With
`AI_SIDECAR_OCR_DARK_COPY=true` (off by default) a picture that has a solid light pixel is also read on a dark ground, and
the lines the first reading does not have are added; `/health` then says `ocr.darkCopy: true`. It costs a second reading for
such pictures only. A picture read before the setting keeps its reading until a person has it read again. Measured in
[the multimodal evaluation](../docs/quality/ai/multimodal-evaluation.md).

## Quarter-turn retry

`AI_SIDECAR_OCR_ROTATION_RETRY=true` enables the experimental retry. It runs when every region from the first OCR
result is tall and below 0.60 confidence. It tests up to two quarter turns and keeps a retry only if its confident
horizontal regions cover the original regions. Returned boxes use the upright image's coordinates. An image that
needs the dark-ground pass follows that path alone. `/health` reports `ocr.rotationRetry: true` when enabled.
The flag defaults to off. See [the AI-MM02 measurement](../docs/quality/ai/ocr-reliability-v2.md).

## Limits

| Input | Limit | Over it |
| --- | --- | --- |
| picture | 10 MB; 25 megapixels, checked from the header before decoding; JPEG or PNG by content | 413, 415 |
| texts | 1 to 64 per request, each 1 to 8,000 characters | 422, 413 |
| lines of one picture | 500 | the answer says `truncated` |

One picture is read at a time; a second request meanwhile gets `503` with `Retry-After`. An embed request waits up to 8 s for its turn.
One picture is looked at at a time, under the same picture limits and the same `503`, in a slot of its own.
While a model is loading, or if it could not be loaded, its route answers `503` and `/health` says `ready: false`. No answer and no log
line repeats a text, a picture or a vector.

The embedding model reads at most 256 word pieces of a text; the rest is cut off without an error.

## Reading text

Lines are looked for on a copy of at most 640 px and then on one of at most 960 px, and read from the picture as sent; the 640 px reading stands and the 960 px one only adds the lines it does not have
([ADR-136](../docs/adr/ADR-136-reading-more-text-from-designs.md), with the measurement; script [eval/ocr/compare_ocr_engines.py](../eval/ocr/compare_ocr_engines.py)).
A picture is decoded inside its engine's turn, so a burst of requests holds no decoded pictures. The image sets `MALLOC_ARENA_MAX=2`. With only `ocr` loaded, reading peaked at 1.05 GiB on the
development machine; `trademark-setup.sh pictures text` limits the container to 1.5 GB.

## Models

Pinned to a Hugging Face commit in [app/models.py](app/models.py), downloaded while the image is built, read from the image at run time.

| Use | Model | Licence |
| --- | --- | --- |
| embeddings (384 dimensions) | `sentence-transformers/all-MiniLM-L6-v2` | Apache 2.0 |
| text detection | `PaddlePaddle/PP-OCRv5_mobile_det` | Apache 2.0 |
| text recognition (English, Latin letters and digits) | `PaddlePaddle/en_PP-OCRv5_mobile_rec` | Apache 2.0 |
| objects in a picture | `google/siglip2-base-patch16-256` (read 2026-12-22) | Apache 2.0 |

The recognition model is the English one: Vietnamese diacritics are not read reliably. The licences are what the model pages state
(read 2026-12-03).

## The object search

[design-objects-2026-12b.yaml](design-objects-2026-12b.yaml) lists the objects and characters and the phrases they are searched with. The build turns the phrases into
vectors (`build_labels.py`) and keeps only the image part of the model. The application holds a byte-for-byte copy of the file in `image-checker`;
change both together and give a changed list a new version.

**The thresholds are unverified.** They are not in the list: the application compares the scores with a file of the operator
([how](../docs/design-check.md#objects-and-characters-drawn-in-the-picture)). Measure them on at least 100 real designs of your own before trusting them:

```bash
docker compose --profile ai run --rm --no-deps -v /path/to/designs:/designs:ro ai-sidecar \
    python measure_objects.py /designs /designs/labels.csv --thresholds /designs/picture-thresholds.yaml    # the file is optional
```

`labels.csv` has the header `file,objects`; `objects` are codes of the list separated by `;`, empty for a design that shows none of them. The tool
prints totals only (found, missed, false flags per object, share of clean designs with any flag, p50 and p95 time, peak memory), never a file name,
and writes nothing. It runs on the machine that holds the designs.

## The vectors for the gallery of logos

The application compares the vectors of a picture's parts with its own gallery ([guide](../docs/logo-gallery.md)); the sidecar knows no logo.
`AI_SIDECAR_LOGO_GRID` is `standard` (the 14 parts of the object search) or `fine` (also 4x4 and 5x5, 55 parts). To see what size and grid change, on logos
invented by the script:

```bash
docker compose --profile ai run --rm --no-deps ai-sidecar python measure_logos.py
```

## Run

```bash
docker compose --profile ai up -d --build          # with LISTING_GUARD_AI_SIDECAR_BASE_URL=http://ai-sidecar:8000 in .env
docker compose exec -T ai-sidecar python - < ai-sidecar/measure.py   # times the calls with made-up input
```

To run the API outside Docker against it, publish the port in an override file of your own machine, on `127.0.0.1` only.
amd64 is the target; arm64 is not tested.

## Test

The tests use fake engines, so they need neither the models nor PaddlePaddle or torch:

```bash
cd ai-sidecar
python -m venv .venv && . .venv/bin/activate     # Python 3.12
pip install --require-hashes -r requirements-test.lock
python -m pytest -q
```

## Changing a dependency

Edit `requirements.in` (or `requirements-test.in`) and lock again with [uv](https://docs.astral.sh/uv/):

```bash
uv pip compile requirements.in --python-version 3.12 --python-platform x86_64-manylinux_2_28 --torch-backend cpu --generate-hashes --emit-index-annotation -o requirements.lock
uv pip compile requirements-test.in --python-version 3.12 --python-platform x86_64-manylinux_2_28 -c requirements.lock --generate-hashes -o requirements-test.lock
```

A new model revision changes the vectors: change `app/models.py` and `SidecarEmbeddingProvider.MODEL` together (a test compares them).
