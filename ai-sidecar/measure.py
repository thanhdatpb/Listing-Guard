"""Times the calls of a running sidecar with a made-up picture and made-up texts. Run inside the container:

    docker compose exec -T ai-sidecar python - < ai-sidecar/measure.py
"""

import io
import json
import statistics
import time
import urllib.request
import uuid

from PIL import Image, ImageDraw, ImageFont

BASE = "http://127.0.0.1:8000"
ROUNDS = 10
WORDS = ["MOONLIT OTTER CLUB", "best dad ever", "Est. 2041", "Paper Lantern Co", "coffee then chaos"]


def picture() -> bytes:
    image = Image.new("RGB", (1200, 1200), "white")
    draw = ImageDraw.Draw(image)
    font = ImageFont.load_default(size=72)
    for index, words in enumerate(WORDS):
        draw.text((120, 150 + index * 190), words, fill="black", font=font)
    out = io.BytesIO()
    image.save(out, format="PNG")
    return out.getvalue()


def post(path: str, body: bytes, content_type: str):
    request = urllib.request.Request(BASE + path, data=body, headers={"Content-Type": content_type})
    started = time.perf_counter()
    with urllib.request.urlopen(request, timeout=120) as response:
        answer = json.load(response)
    return answer, (time.perf_counter() - started) * 1000


def ocr(data: bytes):
    boundary = uuid.uuid4().hex
    head = (f'--{boundary}\r\nContent-Disposition: form-data; name="image"; filename="design"\r\n'
            "Content-Type: image/png\r\n\r\n").encode()
    return post("/internal/ocr", head + data + f"\r\n--{boundary}--\r\n".encode(),
                f"multipart/form-data; boundary={boundary}")


def embed(count: int):
    texts = [f"made up listing title number {i} with a few ordinary words about a mug" for i in range(count)]
    return post("/internal/embed", json.dumps({"texts": texts}).encode(), "application/json")


def report(name: str, times: list[float]) -> None:
    ordered = sorted(times)
    print(f"{name}: first {times[0]:.0f} ms, median {statistics.median(ordered):.0f} ms, max {ordered[-1]:.0f} ms, n={len(times)}")


if __name__ == "__main__":
    data = picture()
    answers = [ocr(data) for _ in range(ROUNDS)]
    print("lines read:", [line["text"] for line in answers[0][0]["lines"]])
    report("ocr 1200x1200", [elapsed for _, elapsed in answers])
    for count in (1, 16, 64):
        report(f"embed {count} texts", [embed(count)[1] for _ in range(ROUNDS)])
