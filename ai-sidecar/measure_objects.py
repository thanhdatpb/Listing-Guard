"""Measures the object search (ADR-112) on designs of your own, on this machine only.

    docker compose --profile ai run --rm --no-deps -v /path/to/designs:/designs:ro ai-sidecar \\
        python measure_objects.py /designs /designs/labels.csv

``labels.csv`` has the header ``file,objects``: one line per picture, ``file`` relative to the folder and ``objects`` the
codes that are drawn in it, separated by ``;``; empty for a design that shows none of the list. Only totals per object are
printed: never a file name, a path or anything of a picture, and nothing is copied or written.
"""

import argparse
import csv
import math
import os
import sys
import time
from pathlib import Path

from app import limits, models, objects

LIST_PATH = Path(__file__).resolve().parent / f"{objects.LIST_VERSION}.yaml"


class Totals:
    def __init__(self, listed):
        self.listed = listed
        self.found = {one.code: 0 for one in listed}
        self.missed = {one.code: 0 for one in listed}
        self.false_flags = {one.code: 0 for one in listed}
        self.pictures = 0
        self.unreadable = 0
        self.clean = 0
        self.clean_flagged = 0
        self.times: list[float] = []

    def add(self, expected: set[str], scored: list[dict], milliseconds: float) -> None:
        thresholds = {one.code: one.threshold for one in self.listed}
        flagged = {one["code"] for one in scored if one["score"] >= thresholds[one["code"]]}
        self.pictures += 1
        self.times.append(milliseconds)
        for code in thresholds:
            if code in expected:
                (self.found if code in flagged else self.missed)[code] += 1
            elif code in flagged:
                self.false_flags[code] += 1
        if not expected:
            self.clean += 1
            self.clean_flagged += bool(flagged)


def percentile(values: list[float], share: float) -> float:
    ordered = sorted(values)
    return ordered[max(0, math.ceil(share * len(ordered)) - 1)]


def peak_memory() -> str:
    try:
        import resource
    except ImportError:  # not on Windows: run it in the sidecar container
        return "not measured on this system"
    return f"{resource.getrusage(resource.RUSAGE_SELF).ru_maxrss / 1024:.0f} MB"


def read_labels(path: Path, codes: set[str]) -> list[tuple[str, set[str]]]:
    with path.open(encoding="utf-8-sig", newline="") as handle:
        rows = list(csv.DictReader(handle))
    labels = []
    for number, row in enumerate(rows, start=2):
        name = (row.get("file") or "").strip()
        wanted = {code.strip() for code in (row.get("objects") or "").split(";") if code.strip()}
        if not name or wanted - codes:
            # the line number only: a value could be a file name
            raise SystemExit(f"labels line {number}: an empty file or an object code that is not in the list")
        labels.append((name, wanted))
    return labels


def measure(folder: Path, labels: list[tuple[str, set[str]]], listed, looker, decode) -> Totals:
    totals = Totals(listed)
    root = folder.resolve()
    for name, expected in labels:
        try:
            file = (root / name).resolve()
            if not file.is_relative_to(root) or file.stat().st_size > limits.MAX_IMAGE_BYTES:
                raise ValueError
            picture = decode(file.read_bytes())
        except Exception:  # the message of a file error names the file
            totals.unreadable += 1
            continue
        started = time.perf_counter()
        scored = objects.look(looker, picture)
        totals.add(expected, scored, (time.perf_counter() - started) * 1000)
    return totals


def report(totals: Totals, out=None) -> None:
    out = out or sys.stdout
    print(f"list {objects.LIST_VERSION}; model {models.LOOK.id}", file=out)
    print(f"pictures measured {totals.pictures}, unreadable or over the limits {totals.unreadable}", file=out)
    print(f"{'object':<18}{'threshold':>10}{'found':>8}{'missed':>8}{'false flags':>13}", file=out)
    for one in totals.listed:
        print(f"{one.code:<18}{one.threshold:>10.2f}{totals.found[one.code]:>8}{totals.missed[one.code]:>8}"
              f"{totals.false_flags[one.code]:>13}", file=out)
    share = "no clean design labelled" if totals.clean == 0 else (
        f"{totals.clean_flagged} of {totals.clean} ({100 * totals.clean_flagged / totals.clean:.1f}%)")
    print(f"clean designs with any flag: {share}", file=out)
    if totals.times:
        print(f"time per picture: p50 {percentile(totals.times, 0.5):.0f} ms, p95 {percentile(totals.times, 0.95):.0f} ms", file=out)
    print(f"peak memory of this process (the look model alone, not the whole sidecar): {peak_memory()}", file=out)
    if totals.pictures < 100:
        print("fewer than 100 pictures: the thresholds stay unverified", file=out)


def main(arguments: list[str]) -> None:
    parser = argparse.ArgumentParser(description="Totals of the object search on designs of your own.")
    parser.add_argument("folder", type=Path)
    parser.add_argument("labels", type=Path)
    given = parser.parse_args(arguments)
    try:
        from app.engines import SiglipLooker
        from app.main import decode_image

        listed = objects.load_list(LIST_PATH)
        labels = read_labels(given.labels, {one.code for one in listed})
        root = Path(os.environ.get("AI_SIDECAR_MODEL_ROOT", "/models"))
        looker = SiglipLooker(root / models.LOOK.directory, [one.code for one in listed],
                              max(1, int(os.environ.get("AI_SIDECAR_THREADS", "2"))))
        looker.load()
        report(measure(given.folder, labels, listed, looker, decode_image))
    except Exception as e:  # no traceback: it could name a file
        raise SystemExit(f"measuring stopped: {type(e).__name__}") from None


if __name__ == "__main__":
    main(sys.argv[1:])
