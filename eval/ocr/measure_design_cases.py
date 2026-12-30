"""Synthetic design cases ``design-cases-1`` against a running AI sidecar (docs/quality/ai/multimodal-evaluation.md).

Run inside a container of the sidecar image, with this folder at /eval:

    python /eval/measure_design_cases.py [--fonts /tmp/fonts] [--look]

Every picture is drawn here; every word is invented or ordinary, and no seller data is read. ``--fonts`` adds the decorative faces of
fonts.sha256. ``--look`` also sends pictures that show nothing of the object list and prints what scored at least 0.10, the starting
threshold. Recall is the share of the drawn words that the engine returned, ignoring case and punctuation.
"""

import argparse
import io
import json
import math
import statistics
import time
import urllib.request
import uuid
from collections import Counter
from pathlib import Path

from PIL import Image, ImageDraw, ImageFilter, ImageFont

from measure_ocr import BASE, BRANDS, FONTS, PHRASES, SIDE, curve, words

VERSION = "design-cases-1"
SAMPLES = 4
INK = (20, 20, 20)
WHITE = (255, 255, 255)


def lines_of(index: int) -> list[str]:
    lines = [BRANDS[index], " ".join(PHRASES[index])]
    return [line.upper() for line in lines] if index % 2 else lines


def canvas(background=WHITE):
    """``background`` None is a transparent ground, as a print file has."""
    if background is None:
        return Image.new("RGBA", (SIDE, SIDE), (0, 0, 0, 0))
    return Image.new("RGB", (SIDE, SIDE), background)


def font(size: int, text: str = "", width: int = 1300, face: Path | None = None):
    while True:
        made = ImageFont.truetype(str(face), size) if face else ImageFont.load_default(size=size)
        if size <= 20 or made.getlength(text) <= width:
            return made
        size -= 6


def written(index: int, background=WHITE, inks=(INK, INK), sizes=(200, 140), face: Path | None = None, stroke: int = 0):
    image = canvas(background)
    draw = ImageDraw.Draw(image)
    for row, (text, ink, size) in enumerate(zip(lines_of(index), inks, sizes)):
        draw.text((SIDE / 2, 520 + row * 400), text, font=font(size, text, face=face), fill=ink, anchor="mm",
                  stroke_width=stroke, stroke_fill=(90, 90, 90))
    return image, lines_of(index)


def turned(index: int, degrees: float):
    image, lines = written(index, sizes=(180, 120))
    return image.rotate(degrees, resample=Image.BICUBIC, fillcolor=WHITE), lines


def regions(index: int):
    image = canvas()
    draw = ImageDraw.Draw(image)
    lines = lines_of(index) + [" ".join(PHRASES[(index + more) % len(PHRASES)]) for more in (1, 2, 3, 4)]
    for number, text in enumerate(lines):
        draw.text((390 + (number % 2) * 720, 260 + (number // 2) * 470), text, font=font(90, text, 640), fill=INK, anchor="mm")
    return image, lines


def curved(index: int):
    image = canvas((250, 248, 242))
    lines = lines_of(index)
    for row, text in enumerate(lines):
        curve(image, text, font(150 if row == 0 else 110, text, 1500), INK, up=row == 0)
    return image, lines


def blurred(index: int):
    image, lines = written(index, sizes=(90, 70))
    return image.filter(ImageFilter.GaussianBlur(14)), lines


def cases(fonts: Path | None):
    """Name, then the picture and the lines drawn on it for one index."""
    yield "plain", lambda i: written(i)
    yield "small", lambda i: written(i, sizes=(34, 28))
    yield "low-contrast", lambda i: written(i, inks=((222, 222, 222), (222, 222, 222)))
    yield "many-regions", regions
    yield "turned-15", lambda i: turned(i, 15)
    yield "turned-90", lambda i: turned(i, 90)
    yield "curved", curved
    yield "opaque-white-ink", lambda i: written(i, background=(20, 20, 24), inks=(WHITE, WHITE))
    yield "transparent-dark-ink", lambda i: written(i, background=None, inks=(INK, INK))
    yield "transparent-white-ink", lambda i: written(i, background=None, inks=(WHITE, WHITE))
    yield "transparent-mixed-ink", lambda i: written(i, background=None, inks=(WHITE, (200, 30, 40)))
    yield "transparent-dark-and-white", lambda i: written(i, background=None, inks=(INK, WHITE))
    yield "blurred", blurred
    if fonts:
        faces = ["lobster", "pacifico", "marker", "bangers"]
        yield "stylized", lambda i: written(i, face=fonts / FONTS[faces[i]], stroke=2)


def post(path: str, image: Image.Image):
    out = io.BytesIO()
    image.save(out, format="PNG")
    boundary = uuid.uuid4().hex
    body = (f'--{boundary}\r\nContent-Disposition: form-data; name="image"; filename="design"\r\n'
            "Content-Type: image/png\r\n\r\n").encode() + out.getvalue() + f"\r\n--{boundary}--\r\n".encode()
    request = urllib.request.Request(BASE + path, data=body, headers={"Content-Type": f"multipart/form-data; boundary={boundary}"})
    started = time.perf_counter()
    with urllib.request.urlopen(request, timeout=120) as response:
        answer = json.load(response)
    return answer, time.perf_counter() - started


def unrelated():
    """Pictures that show nothing of the object list: any score at or above the threshold on them is a false flag."""
    for name in ("words", "shapes", "stripes", "face", "monogram"):
        image = canvas()
        draw = ImageDraw.Draw(image)
        if name == "words":
            image = written(0)[0]
        elif name == "shapes":
            draw.ellipse((200, 200, 800, 800), fill=(20, 60, 160))
            draw.polygon([(900, 1300), (1300, 1300), (1100, 800)], fill=(20, 120, 70))
        elif name == "stripes":
            for x in range(100, SIDE, 200):
                draw.rectangle((x, 100, x + 90, SIDE - 100), fill=(240, 140, 20))
        elif name == "face":
            draw.ellipse((300, 300, 1200, 1200), fill=(250, 210, 40))
            for x in (540, 880):
                draw.ellipse((x, 560, x + 80, 680), fill=INK)
            draw.arc((520, 620, 980, 1000), 20, 160, fill=INK, width=30)
        else:
            draw.ellipse((250, 250, 1250, 1250), outline=(180, 20, 110), width=40)
            draw.text((SIDE / 2, SIDE / 2), "QZ", font=font(460), fill=(180, 20, 110), anchor="mm")
        yield name, image


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--fonts", type=Path)
    parser.add_argument("--look", action="store_true")
    given = parser.parse_args()
    times: list[float] = []
    errors = 0
    total = Counter()
    print(f"{VERSION}: case, words read / drawn, words not drawn, pictures with no line")
    for name, draw_case in cases(given.fonts):
        part = Counter()
        for index in range(SAMPLES):
            image, lines = draw_case(index)
            try:
                answer, seconds = post("/internal/ocr", image)
            except OSError:
                errors += 1
                continue
            times.append(seconds)
            expected, got = Counter(words(lines)), Counter(words(line["text"] for line in answer["lines"]))
            part.update(drawn=sum(expected.values()), read=sum((expected & got).values()), stray=sum((got - expected).values()),
                        silent=0 if answer["lines"] else 1)
        total.update(part)
        print(f"| {name} | {part['read']} / {part['drawn']} | {part['stray']} | {part['silent']} |")
    blank, seconds = post("/internal/ocr", canvas())
    times.append(seconds)
    print(f"| blank | 0 / 0 | {len(words(line['text'] for line in blank['lines']))} | - |")
    print(f"| all | {total['read']} / {total['drawn']} | {total['stray']} | {total['silent']} |")
    ordered = sorted(times)
    print(f"pictures {len(times)}, errors {errors}, p50 {statistics.median(ordered):.2f} s, "
          f"p95 {ordered[math.ceil(0.95 * len(ordered)) - 1]:.2f} s, {len(times) / sum(times):.2f} pictures/s one at a time")
    if given.look:
        for name, image in unrelated():
            answer, seconds = post("/internal/look", image)
            flagged = {one["code"]: round(one["score"], 2) for one in answer["objects"] if one["score"] >= 0.10}
            print(f"look {name}: flagged {flagged or 'nothing'} in {seconds:.2f} s")
    for path in ("/sys/fs/cgroup/memory.peak", "/sys/fs/cgroup/memory/memory.max_usage_in_bytes"):
        if Path(path).exists():
            print(f"container peak memory {int(Path(path).read_text()) / 2 ** 30:.2f} GiB (file cache included)")
            break


if __name__ == "__main__":
    main()
