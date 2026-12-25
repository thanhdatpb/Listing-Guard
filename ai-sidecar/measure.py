"""Times the calls of a running sidecar with made-up pictures and made-up texts, and says the peak memory of its container. Run inside the container:

    docker compose exec -T ai-sidecar python - < ai-sidecar/measure.py

An engine that is off (AI_SIDECAR_ENGINES, ADR-133) is not timed. The peak counts what the container held since it started, file cache included.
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
# a design sent for print, a large original, and the largest picture the sidecar takes (25 megapixels) full of text;
# twenty lines of text are more than a design usually has
PICTURES = ((1500, 20), (4000, 20), (5000, 80))


def picture(side: int, lines: int) -> bytes:
    image = Image.new("RGB", (side, side), "white")
    draw = ImageDraw.Draw(image)
    step = side // (lines + 1)
    font = ImageFont.load_default(size=step * 2 // 3)
    for index in range(lines):
        draw.text((side // 12, step // 2 + index * step), f"{WORDS[index % len(WORDS)]} {index}", fill="black", font=font)
    out = io.BytesIO()
    image.save(out, format="PNG")
    return out.getvalue()


def peak() -> str:
    """The most the container held, from its control group (version 2, else version 1)."""
    for path in ("/sys/fs/cgroup/memory.peak", "/sys/fs/cgroup/memory/memory.max_usage_in_bytes"):
        try:
            with open(path, encoding="ascii") as file:
                return f"{int(file.read()) / 2 ** 30:.2f} GiB"
        except OSError:
            continue
    return "unknown"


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
    with urllib.request.urlopen(BASE + "/health", timeout=10) as response:
        health = json.load(response)
    print("engines on:", [name for name, state in health.items() if not state.get("off")])
    if not health["ocr"].get("off"):
        for side, lines in PICTURES:
            data = picture(side, lines)
            answers = [ocr(data) for _ in range(ROUNDS)]
            print(f"ocr {side}x{side}: {len(answers[0][0]['lines'])} lines read of {lines}")
            report(f"ocr {side}x{side}", [elapsed for _, elapsed in answers])
    if not health["embed"].get("off"):
        for count in (1, 16, 64):
            report(f"embed {count} texts", [embed(count)[1] for _ in range(ROUNDS)])
    print("peak memory of the container:", peak())
