"""One reading of a picture from several (ADR-136). The engine looks for lines on copies of more than one size; this puts the
answers together. It works on anything with a ``box`` of ``(left, top, right, bottom)`` and needs no model library."""


def _shared(one, other) -> float:
    """The part of the smaller box that the two share."""
    width = min(one[2], other[2]) - max(one[0], other[0])
    height = min(one[3], other[3]) - max(one[1], other[1])
    if width <= 0 or height <= 0:
        return 0.0
    smaller = min((one[2] - one[0]) * (one[3] - one[1]), (other[2] - other[0]) * (other[3] - other[1]))
    return width * height / smaller if smaller > 0 else 0.0


def merged(readings: list[list]) -> list:
    """The first reading as it is, and the lines of the later ones that it does not have: a line is the same one when its box
    shares half of the smaller of the two. When a later reading adds lines, all are in the order of the page."""
    kept = list(readings[0])
    for reading in readings[1:]:
        for line in reading:
            if all(_shared(line.box, other.box) < 0.5 for other in kept):
                kept.append(line)
    if len(kept) > len(readings[0]):
        kept.sort(key=lambda line: (line.box[1], line.box[0]))
    return kept
