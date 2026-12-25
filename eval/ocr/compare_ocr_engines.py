"""Compares detection sizes and OCR engines on the invented designs of measure_ocr.py and on small, photographed and outlined ones (ADR-136).

Run inside a container of the AI sidecar image with the fonts of fonts.sha256 in /tmp/fonts, one configuration in a fresh
container, so that the peak memory is that configuration's own:

    python compare_ocr_engines.py /tmp/fonts --engine paddle --sides 960
    python compare_ocr_engines.py /tmp/fonts --engine rapid --sides 960,640

With two sides the picture is read at each and a line found twice (its boxes overlap) is kept once: the surer one, or with
``--keep first`` the line of the first side. Every picture
is drawn here from a fixed seed; every brand word is invented and no seller data is used.
"""

import argparse
import io
import json
import random
import resource
import statistics
import time
from collections import Counter
from pathlib import Path

import numpy
from PIL import Image, ImageDraw, ImageFilter, ImageFont

from measure_ocr import BRANDS, FONTS, GROUPS, INK, PHRASES, SIDE, design, words

EXTRA_GROUPS = ["small", "photo", "outlined"]
MODELS = Path("/models")
THREADS = 2
PAPER = (250, 248, 242)


def lines_of(group: str, index: int) -> list[str]:
    offset = EXTRA_GROUPS.index(group) + len(GROUPS)
    lines = [BRANDS[index], " ".join(PHRASES[(index + offset) % len(PHRASES)])]
    return [line.upper() for line in lines] if index % 2 else lines


def small(index: int, fonts: Path):
    """Small text, as on a sleeve or a neck label."""
    random.seed(f"small-{index}")
    lines = lines_of("small", index)
    image = Image.new("RGB", (SIDE, SIDE), PAPER)
    draw = ImageDraw.Draw(image)
    ink = INK[index % len(INK)]
    name = FONTS["anton" if index % 2 else "lobster"]
    draw.text((SIDE * 0.34, 260), lines[0], font=ImageFont.truetype(str(fonts / name), 54), fill=ink, anchor="mm")
    draw.text((SIDE * 0.68, 1240), lines[1], font=ImageFont.truetype(str(fonts / name), 40), fill=ink, anchor="mm")
    return image, [word for line in lines for word in line.split()]


def photo(index: int, fonts: Path):
    """The words printed on a shirt in a photograph: backdrop, folds of light, a slight turn, grain and JPEG."""
    random.seed(f"photo-{index}")
    lines = lines_of("photo", index)
    image = Image.new("RGB", (SIDE, SIDE), (196, 188, 176))
    draw = ImageDraw.Draw(image)
    for _ in range(160):
        x, y, r = random.randrange(SIDE), random.randrange(SIDE), random.randrange(40, 220)
        shade = random.randrange(150, 215)
        draw.ellipse((x - r, y - r, x + r, y + r), fill=(shade, shade - 8, shade - 18))
    image = image.filter(ImageFilter.GaussianBlur(14))
    draw = ImageDraw.Draw(image)
    cloth = [(236, 234, 228), (52, 54, 60), (122, 38, 42), (38, 58, 98), (224, 210, 186), (66, 88, 68)][index % 6]
    shirt = [(560, 190), (660, 250), (840, 250), (940, 190), (1180, 270), (1360, 520), (1180, 640), (1100, 530), (1110, 1380), (390, 1380), (400, 530), (320, 640),
             (140, 520), (320, 270)]
    draw.polygon(shirt, fill=cloth)
    ink = (246, 244, 238) if sum(cloth) < 400 else (28, 28, 34)
    print_layer = Image.new("RGBA", (680, 420), (0, 0, 0, 0))
    layer = ImageDraw.Draw(print_layer)
    name = FONTS["anton" if index % 2 else "bangers"]
    for row, text in enumerate(lines):
        size = 110 if row == 0 else 80
        font = ImageFont.truetype(str(fonts / name), size)
        while font.getlength(text) > 660 and size > 40:
            size -= 4
            font = ImageFont.truetype(str(fonts / name), size)
        layer.text((340, 120 + row * 160), text, font=font, fill=ink + (235,), anchor="mm")
    turned = print_layer.rotate(random.uniform(-7, 7), resample=Image.BICUBIC, expand=True)
    image.paste(turned, (750 - turned.width // 2, 700 - turned.height // 2), turned)
    # light from the left, folds as soft darker bands, grain
    pixels = numpy.asarray(image).astype(numpy.float32)
    across = numpy.linspace(1.08, 0.78, SIDE, dtype=numpy.float32)[None, :, None]
    down = numpy.arange(SIDE, dtype=numpy.float32)
    folds = (1.0 - 0.09 * numpy.clip(numpy.sin(down / 67.0 + index), 0, 1))[:, None, None]
    grain = numpy.random.default_rng(index).normal(0, 6, (SIDE, SIDE, 1)).astype(numpy.float32)
    shot = Image.fromarray(numpy.clip(pixels * across * folds + grain, 0, 255).astype(numpy.uint8))
    out = io.BytesIO()
    shot.save(out, format="JPEG", quality=68)
    return Image.open(io.BytesIO(out.getvalue())).convert("RGB"), [word for line in lines for word in line.split()]


def outlined(index: int, fonts: Path):
    """Hollow letters: a thin outline and nothing inside."""
    random.seed(f"outlined-{index}")
    lines = lines_of("outlined", index)
    image = Image.new("RGB", (SIDE, SIDE), PAPER)
    draw = ImageDraw.Draw(image)
    ink = INK[(index + 2) % len(INK)]
    name = FONTS["anton" if index % 2 else "bangers"]
    for row, text in enumerate(lines):
        size = 230 if row == 0 else 170
        font = ImageFont.truetype(str(fonts / name), size)
        while font.getlength(text) > 1300 and size > 40:
            size -= 6
            font = ImageFont.truetype(str(fonts / name), size)
        draw.text((SIDE / 2, 520 + row * 400), text, font=font, fill=PAPER, stroke_width=4, stroke_fill=ink, anchor="mm")
    return image, [word for line in lines for word in line.split()]


def large(index: int, fonts: Path):
    """A design at print size with tiny text: 2% and 1.2% of its height. A detection copy shrinks this the most."""
    random.seed(f"large-{index}")
    lines = [BRANDS[index], " ".join(PHRASES[(index + 3) % len(PHRASES)])]
    lines = [line.upper() for line in lines] if index % 2 else lines
    side = 4500
    image = Image.new("RGB", (side, side), PAPER)
    draw = ImageDraw.Draw(image)
    ink = INK[(index + 1) % len(INK)]
    name = FONTS["anton" if index % 2 else "bangers"]
    draw.text((side * 0.34, 1100), lines[0], font=ImageFont.truetype(str(fonts / name), 90), fill=ink, anchor="mm")
    draw.text((side * 0.64, 3300), lines[1], font=ImageFont.truetype(str(fonts / name), 54), fill=ink, anchor="mm")
    return image, [word for line in lines for word in line.split()]


def pictures(fonts: Path, only_large: bool):
    if only_large:
        for index in range(6):
            yield "large", index, *large(index, fonts)
        return
    for group in GROUPS:
        for index in range(6):
            yield group, index, *design(group, index, fonts)
    for group, draw_it in zip(EXTRA_GROUPS, (small, photo, outlined)):
        for index in range(6):
            yield group, index, *draw_it(index, fonts)


class Paddle:
    """Today's engine: PaddleOCR with the pinned mobile models."""

    def __init__(self):
        from paddleocr import PaddleOCR

        self._ocr = PaddleOCR(text_detection_model_name="PP-OCRv5_mobile_det", text_detection_model_dir=str(MODELS / "ocr-det"),
                              text_recognition_model_name="en_PP-OCRv5_mobile_rec", text_recognition_model_dir=str(MODELS / "ocr-rec"),
                              use_doc_orientation_classify=False, use_doc_unwarping=False, use_textline_orientation=False,
                              text_det_limit_type="max", text_det_limit_side_len=2048, device="cpu", cpu_threads=THREADS)

    def read(self, pixels, side: int):
        found = []
        for page in self._ocr.predict(pixels, text_det_limit_side_len=side, text_det_limit_type="max"):
            for text, score, box in zip(page["rec_texts"], page["rec_scores"], page["rec_boxes"]):
                if text.strip():
                    found.append((text, float(score), tuple(float(value) for value in box)))
        return found


class Rapid:
    """RapidOCR on ONNX Runtime with the PP-OCRv6 small models inside its wheel; one engine per detection side."""

    def __init__(self, sides: list[int]):
        from rapidocr import RapidOCR

        self._engines = {side: RapidOCR(params={"Global.use_cls": False, "Global.max_side_len": 6000, "Global.log_level": "error",
                                                "Det.limit_type": "max", "Det.limit_side_len": side,
                                                "EngineConfig.onnxruntime.intra_op_num_threads": THREADS,
                                                "EngineConfig.onnxruntime.inter_op_num_threads": 1}) for side in sides}

    def read(self, pixels, side: int):
        result = self._engines[side](pixels)
        if result is None or result.txts is None:
            return []
        found = []
        for text, score, box in zip(result.txts, result.scores, result.boxes):
            if text.strip():
                xs, ys = [float(point[0]) for point in box], [float(point[1]) for point in box]
                found.append((text, float(score), (min(xs), min(ys), max(xs), max(ys))))
        return found


def overlap(one, other) -> float:
    """The part of the smaller box that the two share."""
    width = min(one[2], other[2]) - max(one[0], other[0])
    height = min(one[3], other[3]) - max(one[1], other[1])
    if width <= 0 or height <= 0:
        return 0.0
    smaller = min((one[2] - one[0]) * (one[3] - one[1]), (other[2] - other[0]) * (other[3] - other[1]))
    return width * height / smaller if smaller > 0 else 0.0


def merged(readings: list, keep: str) -> list:
    """One reading of several: a line found twice (its boxes overlap) is kept once. ``surest``: the surer one; ``first``: the reading
    of the first side stands as it is and the others only add lines it does not have."""
    if keep == "first":
        kept, others = list(readings[0]), [line for reading in readings[1:] for line in reading]
    else:
        kept, others = [], sorted((line for reading in readings for line in reading), key=lambda line: -line[1])
    for line in others:
        if all(overlap(line[2], other[2]) < 0.5 for other in kept):
            kept.append(line)
    return kept


def memory_peak() -> float:
    """The most the container held, from its control group, in MB; 0 when unknown."""
    for path in ("/sys/fs/cgroup/memory.peak", "/sys/fs/cgroup/memory/memory.max_usage_in_bytes"):
        try:
            return int(Path(path).read_text(encoding="ascii")) / 2 ** 20
        except OSError:
            continue
    return 0.0


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("fonts", type=Path)
    parser.add_argument("--engine", choices=["paddle", "rapid"], required=True)
    parser.add_argument("--sides", required=True, help="the longest side of the detection copy, one or two, such as 960,640")
    parser.add_argument("--keep", choices=["surest", "first"], default="surest", help="with two sides, which of two overlapping lines is kept")
    parser.add_argument("--large", action="store_true", help="only the designs at print size with tiny text, measured apart from the others")
    arguments = parser.parse_args()
    sides = [int(side) for side in arguments.sides.split(",")]
    engine = Paddle() if arguments.engine == "paddle" else Rapid(sides)
    rows = []
    for group, index, image, truth in pictures(arguments.fonts, arguments.large):
        pixels = numpy.asarray(image)[:, :, ::-1].copy()
        started = time.perf_counter()
        found = merged([engine.read(pixels, side) for side in sides], arguments.keep) if len(sides) > 1 else engine.read(pixels, sides[0])
        seconds = time.perf_counter() - started
        expected, got = Counter(words(truth)), Counter(words(line[0] for line in found))
        brand = BRANDS[index].lower()
        rows.append({"group": group, "words": sum(expected.values()), "read": sum((expected & got).values()), "stray": sum((got - expected).values()),
                     "brand": brand in got, "seconds": seconds})
    summary = {}
    for group in ["large"] if arguments.large else GROUPS + EXTRA_GROUPS + ["original 30", "all"]:
        part = [row for row in rows if row["group"] == group or group == "all" or (group == "original 30" and row["group"] in GROUPS)]
        summary[group] = {"words": sum(row["words"] for row in part), "read": sum(row["read"] for row in part),
                          "stray": sum(row["stray"] for row in part), "brands": sum(row["brand"] for row in part), "pictures": len(part)}
    ordered = sorted(row["seconds"] for row in rows)
    print(json.dumps({"engine": arguments.engine, "sides": sides, "keep": arguments.keep, "groups": summary, "median_s": round(statistics.median(ordered), 2),
                      "max_s": round(ordered[-1], 2), "peak_container_mb": round(memory_peak()),
                      "peak_process_mb": round(resource.getrusage(resource.RUSAGE_SELF).ru_maxrss / 1024)}))


if __name__ == "__main__":
    main()
