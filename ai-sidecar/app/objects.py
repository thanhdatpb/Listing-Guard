"""The objects and characters looked for in a picture (ADR-112, ADR-117): the pinned list, the parts of the picture that are
scored and the best score of each object. No heavy library here: the model is behind ``app.engines.Looker``.

The sidecar only measures. The thresholds, the questions and what a person sees are the Java application's.
"""

from dataclasses import dataclass
from pathlib import Path

import yaml

LIST_VERSION = "design-objects-2026-12b"

# the whole picture, then 2x2 and 3x3 parts of it that overlap, so that an object small in a design fills a part
GRIDS = (1, 2, 3)
OVERLAP = 0.25


@dataclass(frozen=True)
class DesignObject:
    code: str
    phrases: tuple[str, ...]
    character: bool = False


@dataclass(frozen=True)
class Seen:
    """What the model makes of one picture or part: a score per object code and its vector, of length one."""

    scores: dict[str, float]
    vector: list[float]


def load_list(path: Path) -> list[DesignObject]:
    """The objects of the list, in order. A list of another version or with a repeated code is refused."""
    data = yaml.safe_load(path.read_text(encoding="utf-8"))
    if data.get("version") != LIST_VERSION:
        raise ValueError("The list of design objects is not the pinned version")
    listed = [DesignObject(o["code"], tuple(o["phrases"])) for o in data["objects"]]
    characters = data["characters"]
    listed += [DesignObject(c["code"], tuple(phrase.replace("{name}", c["name"]) for phrase in characters["phrases"]), True)
               for c in characters["list"]]
    if not listed or len({o.code for o in listed}) != len(listed) or any(not o.phrases for o in listed):
        raise ValueError("The list of design objects is not complete")
    return listed


def _spans(length: int, grid: int) -> list[tuple[int, int]]:
    """``grid`` spans over ``length`` that cover it and overlap their neighbours by ``OVERLAP`` of a span."""
    if grid == 1:
        return [(0, length)]
    size = max(1, min(length, round(length / (grid - (grid - 1) * OVERLAP))))
    step = (length - size) / (grid - 1)
    return [(round(i * step), round(i * step) + size) for i in range(grid)]


def parts(width: int, height: int, grids: tuple[int, ...] = GRIDS) -> list[tuple[int, int, int, int]]:
    """The boxes (left, top, right, bottom) that are scored, the whole picture first. A repeated box is scored once."""
    boxes: list[tuple[int, int, int, int]] = []
    for grid in grids:
        for top, bottom in _spans(height, grid):
            for left, right in _spans(width, grid):
                box = (left, top, right, bottom)
                if box not in boxes:
                    boxes.append(box)
    return boxes


def best(boxes: list[tuple[int, int, int, int]], scores: list[dict[str, float]]) -> list[dict]:
    """For every object the part where it scored highest: ``[{code, score, box}]``. The first part wins a tie."""
    found: dict[str, tuple[float, tuple[int, int, int, int]]] = {}
    for box, of_box in zip(boxes, scores, strict=True):
        for code, score in of_box.items():
            if code not in found or score > found[code][0]:
                found[code] = (score, box)
    return [{"code": code, "score": round(float(score), 4), "box": list(box)} for code, (score, box) in found.items()]


def look(looker, picture) -> list[dict]:
    """Scores the whole picture and its parts with a loaded ``Looker``."""
    boxes = parts(picture.width, picture.height)
    return best(boxes, [seen.scores for seen in looker.look([picture.crop(box) for box in boxes])])
