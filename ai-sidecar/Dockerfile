# The Listing Guard AI sidecar (ADR-081 §1): OCR, text embeddings and the object search (ADR-112). amd64; arm64 is not tested.
# Everything the service needs is in the image; at run time it calls nothing outside.
FROM python:3.12-slim-bookworm@sha256:44cf1793efa7c7a476bb0f2cff81443f4a072c90c1cb127e2924933daa3e8c64 AS packages

# what OpenCV and Paddle load at run time
RUN apt-get update \
    && apt-get install -y --no-install-recommends libgl1 libglib2.0-0 libgomp1 \
    && rm -rf /var/lib/apt/lists/*

WORKDIR /srv

# every package is pinned with its hashes; the extra index serves the CPU build of torch
COPY requirements.lock ./
RUN pip install --no-cache-dir --require-hashes --extra-index-url https://download.pytorch.org/whl/cpu -r requirements.lock

# The object search (ADR-112): the whole look model is fetched in a stage of its own, which makes the text vectors of the
# list and keeps the image part only. Nothing else of that stage reaches the image. The model is a layer of its own, so a
# new list does not fetch it again.
FROM packages AS look
COPY app/__init__.py app/models.py ./app/
COPY download_models.py ./
RUN HF_HOME=/tmp/hf python download_models.py /source look \
    && rm -rf /tmp/hf
COPY app/objects.py ./app/
COPY build_labels.py design-objects-2026-12b.yaml ./
RUN HF_HUB_OFFLINE=1 python build_labels.py /source/look /look design-objects-2026-12b.yaml \
    && chmod -R a+rX /look

FROM packages

# the pinned model revisions, in a layer that changes only when app/models.py does
COPY app/__init__.py app/models.py ./app/
COPY download_models.py ./
RUN HF_HOME=/tmp/hf python download_models.py /models \
    && rm -rf /tmp/hf /models/*/.cache download_models.py
COPY --from=look /look /models/look

COPY app ./app
COPY design-objects-2026-12b.yaml measure_objects.py measure_logos.py ./

RUN useradd --uid 10001 --create-home sidecar
LABEL org.opencontainers.image.licenses="LicenseRef-Proprietary"
USER 10001

# MALLOC_ARENA_MAX: fewer memory pools of the C library; the reading peak fell from 1.18 to 1.05 GiB with no change in speed (ADR-136)
ENV MALLOC_ARENA_MAX=2 \
    HF_HUB_OFFLINE=1 \
    TRANSFORMERS_OFFLINE=1 \
    HF_HUB_DISABLE_TELEMETRY=1 \
    PADDLE_PDX_DISABLE_MODEL_SOURCE_CHECK=True \
    PYTHONDONTWRITEBYTECODE=1 \
    PYTHONUNBUFFERED=1 \
    AI_SIDECAR_MODEL_ROOT=/models \
    AI_SIDECAR_THREADS=2

EXPOSE 8000

# healthy only when every model this server loads is loaded (AI_SIDECAR_ENGINES, ADR-133)
HEALTHCHECK --interval=15s --timeout=5s --start-period=120s --retries=3 \
    CMD ["python", "-c", "import json,sys,urllib.request as u; h=json.load(u.urlopen('http://127.0.0.1:8000/health', timeout=4)); sys.exit(0 if all(h[e]['ready'] or h[e].get('off') for e in ('ocr', 'embed', 'look')) else 1)"]

# one process: each model is held once; no access log
CMD ["uvicorn", "app.main:production_app", "--factory", "--host", "0.0.0.0", "--port", "8000", "--workers", "1", "--no-access-log"]
