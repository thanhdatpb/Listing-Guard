"""One reading of a picture from several (ADR-136). The engine looks for lines on copies of more than one size; this puts the
answers together. It works on anything with a ``box`` of ``(left, top, right, bottom)`` and needs no model library."""


def same_region(one, other) -> bool:
    """Whether two boxes share at least half the smaller one's area."""
    width = min(one[2], other[2]) - max(one[0], other[0])
    height = min(one[3], other[3]) - max(one[1], other[1])
    if width <= 0 or height <= 0:
        return False
    smaller = min((one[2] - one[0]) * (one[3] - one[1]), (other[2] - other[0]) * (other[3] - other[1]))
    return smaller > 0 and 2 * width * height >= smaller


def merged(readings: list[list]) -> list:
    """The first reading as it is, and the lines of the later ones that it does not have: a line is the same one when its box
    shares half of the smaller of the two. When a later reading adds lines, all are in the order of the page."""
    kept = list(readings[0])
    for reading in readings[1:]:
        for line in reading:
            if all(not same_region(line.box, other.box) for other in kept):
                kept.append(line)
    if len(kept) > len(readings[0]):
        kept.sort(key=lambda line: (line.box[1], line.box[0]))
    return kept
