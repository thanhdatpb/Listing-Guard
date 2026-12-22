"""Measures the search for objects and characters (ADR-112, ADR-117) on designs of your own, on this machine only.

    docker compose --profile ai run --rm --no-deps -v /path/to/designs:/designs:ro ai-sidecar \\
        python measure_objects.py /designs /designs/labels.csv [--thresholds /designs/thresholds.yaml]

``labels.csv`` has the header ``file,objects``: one line per picture, ``file`` relative to the folder and ``objects`` the
codes that are drawn in it, separated by ``;``; empty for a design that shows none of the list. ``--thresholds`` is the
operator file the application reads (docs/design-check.md); without it every threshold is 0.10. Only totals per object are
printed: never a file name, a path or anything of a picture, and nothing is copied or written.
"""

import argparse
import csv
import math
import os
import sys
import time
from pathlib import Path

import yaml

from app import limits, models, objects

LIST_PATH = Path(__file__).resolve().parent / f"{objects.LIST_VERSION}.yaml"

# where the application starts too (PictureThresholds.java): not measured on real designs
STARTING_THRESHOLD = 0.10


def read_thresholds(path: Path | None, codes: list[str]) -> dict[str, float]:
    """The threshold of every code: the operator file's ``objects`` part, its ``default`` for the codes it does not name."""
    given = {} if path is None else (yaml.safe_load(path.read_text(encoding="utf-8")) or {}).get("objects") or {}
    if set(given) - set(codes) - {"default"} or any(
            isinstance(v, bool) or not isinstance(v, (int, float)) or not 0 < v < 1 for v in given.values()):
        raise SystemExit("thresholds: an object that is not in the list, or a value that is not between 0 and 1")
    return {code: float(given.get(code, given.get("default", STARTING_THRESHOLD))) for code in codes}


class Totals:
    def __init__(self, listed, thresholds: dict[str, float]):
        self.listed = listed
        self.thresholds = thresholds
        self.found = {one.code: 0 for one in listed}
        self.missed = {one.code: 0 for one in listed}
        self.false_flags = {one.code: 0 for one in listed}
        self.pictures = 0
        self.unreadable = 0
        self.clean = 0
        self.clean_flagged = 0
        self.times: list[float] = []

    def add(self, expected: set[str], scored: list[dict], milliseconds: float) -> None:
        flagged = {one["code"] for one in scored if one["score"] >= self.thresholds[one["code"]]}
        self.pictures += 1
        self.times.append(milliseconds)
        for code in self.thresholds:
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


def measure(folder: Path, labels: list[tuple[str, set[str]]], listed, thresholds: dict[str, float], looker, decode) -> Totals:
    totals = Totals(listed, thresholds)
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
    print(f"{'object':<20}{'threshold':>10}{'found':>8}{'missed':>8}{'false flags':>13}", file=out)
    for one in totals.listed:
        print(f"{one.code:<20}{totals.thresholds[one.code]:>10.2f}{totals.found[one.code]:>8}{totals.missed[one.code]:>8}"
              f"{totals.false_flags[one.code]:>13}", file=out)
    for kind, of_kind in (("objects", False), ("characters", True)):
        codes = [one.code for one in totals.listed if one.character == of_kind]
        print(f"{kind}: found {sum(totals.found[c] for c in codes)}, missed {sum(totals.missed[c] for c in codes)}, "
              f"false flags {sum(totals.false_flags[c] for c in codes)}", file=out)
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
    parser.add_argument("--thresholds", type=Path)
    given = parser.parse_args(arguments)
    try:
        from app.engines import SiglipLooker
        from app.main import decode_image

        listed = objects.load_list(LIST_PATH)
        labels = read_labels(given.labels, {one.code for one in listed})
        thresholds = read_thresholds(given.thresholds, [one.code for one in listed])
        root = Path(os.environ.get("AI_SIDECAR_MODEL_ROOT", "/models"))
        looker = SiglipLooker(root / models.LOOK.directory, [one.code for one in listed],
                              max(1, int(os.environ.get("AI_SIDECAR_THREADS", "2"))))
        looker.load()
        report(measure(given.folder, labels, listed, thresholds, looker, decode_image))
    except Exception as e:  # no traceback: it could name a file
        raise SystemExit(f"measuring stopped: {type(e).__name__}") from None


if __name__ == "__main__":
    main(sys.argv[1:])
