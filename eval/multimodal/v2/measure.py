"""Measure real pinned OCR on the fixed synthetic v1 + v2 cohort in a fresh, offline sidecar container."""

import argparse
import io
import json
import math
import os
import statistics
import sys
import time
from collections import Counter
from pathlib import Path

from PIL import Image, ImageDraw, ImageOps

from app.engines import PaddleOcrEngine
from app.main import WHITE, on_ground, read_picture, upright_image
from app.limits import MAX_OCR_LINES
from app.models import OCR_MODEL_ID

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "ocr"))
import measure_design_cases as v1
from measure_ocr import words


class MeasuredEngine(PaddleOcrEngine):
    """Counts actual model passes, including the separate detection sizes of a single read."""

    passes = 0

    def _read_at(self, pixels, side):
        self.passes += 1
        return super()._read_at(pixels, side)


def fixtures(fonts):
    for name, draw in v1.cases(fonts):
        for index in range(v1.SAMPLES):
            yield name, *draw(index)
    yield "blank", v1.canvas(), []
    data = json.loads(Path(__file__).with_name("ocr-cases.json").read_text())
    for case in data["additional"]:
        name = case["id"]
        for index in range(case["count"]):
            generator = case["generator"]
            if generator == "turned":
                image, lines = v1.turned(index, case["degrees"])
            elif generator == "small-raster":
                image, lines = v1.written(index, sizes=(58, 45))
                image = image.resize((320, 320), Image.Resampling.LANCZOS)
            elif generator == "faint-ink":
                ink = (case.get("ink", 243),) * 3
                image, lines = v1.written(index, inks=(ink, ink))
            elif generator == "transparent-shapes":
                image, lines = v1.canvas(None), []
                ImageDraw.Draw(image).ellipse((200, 260, 850, 1020), fill=WHITE + (255,))
            elif generator == "text-free-shapes":
                image, lines = dict(v1.unrelated())["shapes"], []
            else:
                raise ValueError(generator)
            yield name, image, lines


def prepared(image):
    out = io.BytesIO()
    image.save(out, format="PNG")
    return out.getvalue()


def probe(engine, data, experiment):
    image = on_ground(upright_image(data), WHITE)
    if experiment in ("90", "270"):
        angle = Image.Transpose.ROTATE_90 if experiment == "90" else Image.Transpose.ROTATE_270
        return engine.read(image.transpose(angle))
    if experiment == "contrast":
        return engine.read(ImageOps.autocontrast(image))
    if experiment == "upsample":
        return engine.read(image.resize((image.width * 2, image.height * 2), Image.Resampling.LANCZOS))
    raise ValueError(experiment)


def peak_memory():
    for path in (Path("/sys/fs/cgroup/memory.peak"), Path("/sys/fs/cgroup/memory/memory.max_usage_in_bytes")):
        if path.is_file():
            return int(path.read_text())
    return None


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--fonts", type=Path, required=True)
    parser.add_argument("--dark-copy", action="store_true")
    parser.add_argument("--rotation-retry", action="store_true")
    parser.add_argument("--probe", choices=("90", "270", "contrast", "upsample"))
    args = parser.parse_args()
    threads = int(os.environ.get("AI_SIDECAR_THREADS", "2"))
    engine = MeasuredEngine(Path(os.environ.get("AI_SIDECAR_MODEL_ROOT", "/models")), threads)
    engine.load()
    read_picture(engine, prepared(v1.written(0)[0]), False)
    experiments = {"90": {"turned-90", "turned-270"}, "270": {"turned-90", "turned-270"},
                   "contrast": {"low-contrast", "faint-ink", "barely-visible", "blurred"},
                   "upsample": {"small-raster"}}
    totals = Counter()
    times = []
    scenarios = {}
    for name, image, labels in fixtures(args.fonts):
        if args.probe and name not in experiments[args.probe]:
            continue
        part = scenarios.setdefault(name, Counter())
        data = prepared(image)
        expected = Counter(words(labels))
        row = Counter(images=1, drawn=sum(expected.values()))
        before = engine.passes
        start = time.perf_counter()
        try:
            lines = probe(engine, data, args.probe) if args.probe else read_picture(engine, data, args.dark_copy, args.rotation_retry)
        except Exception as e:
            row["failed"] += 1
            print(json.dumps({"scenario": name, "error": type(e).__name__}), file=sys.stderr)
        else:
            kept = lines[:MAX_OCR_LINES]
            got = Counter(words(line.text for line in kept))
            row.update(read=sum((expected & got).values()), extra=sum((got - expected).values()),
                       empty=not lines, incomplete=len(lines) > MAX_OCR_LINES,
                       unsure=any(line.confidence < 0.6 for line in kept))
            print(json.dumps({"scenario": name, "lines": [
                {"confidence": line.confidence, "box": line.box} for line in lines
            ], "read": row["read"], "extra": row["extra"]}), file=sys.stderr)
        times.append(time.perf_counter() - start)
        row["passes"] = engine.passes - before
        part.update(row)
        totals.update(row)

    ordered = sorted(times)
    print(json.dumps({
        "version": "design-ocr-cases-2",
        "model": OCR_MODEL_ID,
        "threads": threads,
        "darkCopy": args.dark_copy,
        "rotationRetry": args.rotation_retry,
        "probe": args.probe,
        "scenarios": scenarios,
        "total": totals,
        "secondsP50": statistics.median(ordered),
        "secondsP95": ordered[math.ceil(0.95 * len(ordered)) - 1],
        "imagesPerSecond": len(times) / sum(times),
        "peakBytes": peak_memory(),
    }, indent=2))


if __name__ == "__main__":
    main()
