"""Measures the AI sidecar's OCR on 30 invented print-on-demand designs (ADR-082 section 2).

Run inside a running sidecar container, with the fonts of fonts.lock in /tmp/fonts:

    python measure_ocr.py /tmp/fonts [--save /tmp/ocr-images]

Every picture is drawn here from a fixed seed; every brand word is invented (the DEMO catalog's) and no seller data is used.
Word accuracy is the share of the words drawn that are in what the engine returned, ignoring case and punctuation.
"""

import io
import json
import math
import random
import re
import statistics
import sys
import time
import urllib.request
import uuid
from collections import Counter
from pathlib import Path

from PIL import Image, ImageDraw, ImageFilter, ImageFont

BASE = "http://127.0.0.1:8000"
SIDE = 1500
FONTS = {"anton": "Anton-Regular.ttf", "bangers": "Bangers-Regular.ttf", "lobster": "Lobster-Regular.ttf",
         "pacifico": "Pacifico-Regular.ttf", "marker": "PermanentMarker-Regular.ttf"}
BRANDS = ["Zibblefrax", "Quonkleberry", "Grumbleflux", "Plimbusto", "Snazzlefrop", "Frumblecrast"]
PHRASES = [["best", "dad", "ever"], ["coffee", "then", "chaos"], ["garden", "club"], ["stay", "wild"], ["mountain", "mama"], ["lucky", "otter"]]
GROUPS = ["straight", "handwritten", "curved", "distressed", "busy"]
INK = [(20, 20, 20), (140, 30, 30), (20, 60, 120), (30, 100, 60), (90, 40, 110)]


def design(group: str, index: int, fonts: Path):
    """One picture and the words drawn on it: a brand word and a short phrase."""
    random.seed(f"{group}-{index}")
    lines = [BRANDS[index], " ".join(PHRASES[(index + GROUPS.index(group)) % len(PHRASES)])]
    if index % 2:
        lines = [line.upper() for line in lines]
    ink = INK[(index + GROUPS.index(group)) % len(INK)]
    names = {"straight": ["anton", "bangers"], "handwritten": ["pacifico", "marker"], "curved": ["anton", "lobster"],
             "distressed": ["bangers", "anton"], "busy": ["anton", "lobster"]}[group]
    name = names[index % 2]

    def font_for(text: str, width: int, size: int):
        font = ImageFont.truetype(str(fonts / FONTS[name]), size)
        while font.getlength(text) > width and size > 40:
            size -= 6
            font = ImageFont.truetype(str(fonts / FONTS[name]), size)
        return font

    image = Image.new("RGB", (SIDE, SIDE), (250, 248, 242))
    draw = ImageDraw.Draw(image)
    if group == "busy":
        for _ in range(260):
            x, y, r = random.randrange(SIDE), random.randrange(SIDE), random.randrange(20, 140)
            shade = tuple(random.randrange(110, 245) for _ in range(3))
            if random.random() < 0.5:
                draw.ellipse((x - r, y - r, x + r, y + r), fill=shade)
            else:
                draw.line((x, y, x + random.randrange(-300, 300), y + random.randrange(-300, 300)), fill=shade, width=random.randrange(6, 30))
    if group == "curved":
        for row, text in enumerate(lines):
            curve(image, text, font_for(text, 1500, 150 if row == 0 else 110), ink, up=row == 0)
    else:
        for row, text in enumerate(lines):
            font = font_for(text, 1300, 240 if row == 0 else 170)
            position = (SIDE / 2, 520 + row * 400)
            if group == "distressed":
                draw.text(position, text, font=font, fill=(250, 248, 242), stroke_width=9, stroke_fill=ink, anchor="mm")
            elif group == "busy":
                draw.text(position, text, font=font, fill=ink, stroke_width=8, stroke_fill=(255, 255, 255), anchor="mm")
            else:
                draw.text(position, text, font=font, fill=ink, anchor="mm")
    if group == "distressed":
        for _ in range(5200):
            x, y, r = random.randrange(SIDE), random.randrange(300, 1150), random.randrange(2, 8)
            draw.ellipse((x - r, y - r, x + r, y + r), fill=(250, 248, 242) if random.random() < 0.75 else ink)
        image = image.filter(ImageFilter.GaussianBlur(1.6))
    return image, [word for line in lines for word in line.split()]


def curve(image: Image.Image, text: str, font, ink, up: bool) -> None:
    """Draws the text letter by letter along an arc."""
    radius = 760
    centre_y = 1250 if up else 250
    widths = [font.getlength(letter) for letter in text]
    angle = -sum(widths) / 2 / radius
    for letter, width in zip(text, widths):
        middle = angle + width / 2 / radius
        tile = Image.new("RGBA", (320, 320), (0, 0, 0, 0))
        ImageDraw.Draw(tile).text((160, 160), letter, font=font, fill=ink + (255,), anchor="mm")
        tile = tile.rotate(-math.degrees(middle) if up else math.degrees(middle), resample=Image.BICUBIC)
        x = SIDE / 2 + radius * math.sin(middle)
        y = centre_y - radius * math.cos(middle) if up else centre_y + radius * math.cos(middle)
        image.paste(tile, (int(x - 160), int(y - 160)), tile)
        angle += width / radius


def read(data: bytes):
    boundary = uuid.uuid4().hex
    body = (f'--{boundary}\r\nContent-Disposition: form-data; name="image"; filename="design"\r\nContent-Type: image/png\r\n\r\n').encode()
    body += data + f"\r\n--{boundary}--\r\n".encode()
    request = urllib.request.Request(BASE + "/internal/ocr", data=body, headers={"Content-Type": f"multipart/form-data; boundary={boundary}"})
    started = time.perf_counter()
    with urllib.request.urlopen(request, timeout=120) as response:
        answer = json.load(response)
    return [line["text"] for line in answer["lines"]], time.perf_counter() - started


def words(texts) -> list[str]:
    return [word for text in texts for word in re.findall(r"[a-z0-9]+", text.lower())]


def main() -> None:
    fonts = Path(sys.argv[1])
    save = Path(sys.argv[sys.argv.index("--save") + 1]) if "--save" in sys.argv else None
    if save:
        save.mkdir(parents=True, exist_ok=True)
    rows, times = [], []
    for group in GROUPS:
        for index in range(6):
            image, truth = design(group, index, fonts)
            if "--send-side" in sys.argv:
                # the same design sent smaller: the detector looks for lines of limited height
                side = int(sys.argv[sys.argv.index("--send-side") + 1])
                image = image.resize((side, side), Image.LANCZOS)
            out = io.BytesIO()
            image.save(out, format="PNG")
            if save:
                (save / f"{group}-{index}.png").write_bytes(out.getvalue())
            found, seconds = read(out.getvalue())
            expected, got = Counter(words(truth)), Counter(words(found))
            hit = sum((expected & got).values())
            brand = BRANDS[index].lower()
            rows.append((group, index, sum(expected.values()), hit, brand in got, sum((got - expected).values()), seconds, truth, found))
            times.append(seconds)
    print("| Nhóm | Ảnh | Từ đúng / từ vẽ | Tỉ lệ | Nhãn hư cấu tìm ra | Từ thừa | Giây/ảnh (trung vị) |")
    print("| --- | --- | --- | --- | --- | --- | --- |")
    for group in GROUPS + [None]:
        part = [row for row in rows if group is None or row[0] == group]
        total, hit = sum(row[2] for row in part), sum(row[3] for row in part)
        print(f"| {group or 'tất cả'} | {len(part)} | {hit} / {total} | {100 * hit / total:.0f}% | {sum(row[4] for row in part)} / {len(part)} | "
              f"{sum(row[5] for row in part)} | {statistics.median(row[6] for row in part):.1f} |")
    ordered = sorted(times)
    print(f"\nThời gian một ảnh {SIDE}x{SIDE}: trung vị {statistics.median(ordered):.1f} s, p95 {ordered[int(0.95 * (len(ordered) - 1) + 0.5)]:.1f} s, lớn nhất {ordered[-1]:.1f} s.")
    print("\nẢnh đọc sai ít nhất một từ:")
    for row in rows:
        if row[3] < row[2]:
            print(f"- {row[0]}-{row[1]}: vẽ {row[7]} / đọc {row[8]}")


if __name__ == "__main__":
    main()
