# OCR and embedding measurement

Scripts of [docs/ocr-and-embedding-measurement.md](../../docs/ocr-and-embedding-measurement.md). Everything they draw or write is invented. They run inside a
container of the AI sidecar image (ADR-081), which has the pinned OCR models and `all-MiniLM-L6-v2`.

The decorative fonts are not committed. Fetch them from `https://github.com/google/fonts` at commit `659809eda7ec80537c26fcc286990c183a71dab0` and check them
against [fonts.sha256](fonts.sha256): `ofl/anton`, `ofl/bangers`, `ofl/lobster`, `ofl/pacifico`, `apache/permanentmarker`. Their licences are in the same folders.

```bash
docker run -d --name ocr-measure --network none --memory 3g listing-guard-ai-sidecar:dev   # wait until healthy
docker cp <fonts folder> ocr-measure:/tmp/fonts
docker cp eval/ocr/measure_ocr.py ocr-measure:/tmp/
docker exec ocr-measure python /tmp/measure_ocr.py /tmp/fonts                      # designs 1500 x 1500
docker exec ocr-measure python /tmp/measure_ocr.py /tmp/fonts --send-side 640      # the same designs sent smaller

# detection sizes and engines (ADR-136): one configuration in a fresh container, so that its peak memory is its own;
# --large measures designs at print size with tiny text apart; --engine rapid needs rapidocr==3.10.1 and onnxruntime==1.23.2 on top
docker run --rm --network none --memory 3g -v "$PWD/eval/ocr:/eval:ro" -v <fonts folder>:/tmp/fonts:ro -w /tmp listing-guard-ai-sidecar:dev \
    python /eval/compare_ocr_engines.py /tmp/fonts --engine paddle --sides 640,960 --keep first

# synthetic design cases design-cases-1 (light print on a transparent ground, turned, curved, blurred ...); it imports measure_ocr.py, so copy the folder.
# Start the container with -e AI_SIDECAR_OCR_DARK_COPY=true to measure the second reading; --look also sends pictures that show no listed object
docker cp eval/ocr ocr-measure:/tmp/ocr
docker exec ocr-measure python /tmp/ocr/measure_design_cases.py --fonts /tmp/fonts

# the comparison of embedding models downloads the second one (pinned revision), so this container needs a network
docker run -d --name embed-compare --memory 3g -e HF_HUB_OFFLINE=0 -e TRANSFORMERS_OFFLINE=0 -e HF_HOME=/tmp/hf listing-guard-ai-sidecar:dev sleep 3600
docker cp eval/embedding/compare_embeddings.py embed-compare:/tmp/
docker exec embed-compare python /tmp/compare_embeddings.py
```
