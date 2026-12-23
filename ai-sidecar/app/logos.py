"""Image vectors for the comparison with a gallery of logos (ADR-118): of the parts of a picture, and of one logo. No heavy
library here: the model is behind ``app.engines.Looker``.

The sidecar only measures. The gallery, the comparison, the threshold and what a person sees are the Java application's.
"""

from PIL import Image, ImageChops

from . import models, objects

# the parts of a picture whose vectors are returned: those the objects are scored on, or also 4x4 and 5x5 for small logos
GRIDS = {"standard": objects.GRIDS, "fine": (*objects.GRIDS, 4, 5)}

# a pixel belongs to the logo when it differs from the background by more than this in one colour (of 255)
BACKGROUND_NOISE = 24
MARGIN = 0.05
DECIMALS = 5


def rounded(vector: list[float]) -> list[float]:
    return [round(value, DECIMALS) for value in vector]


def look(looker, picture, grid: str) -> tuple[list[dict], list[dict]]:
    """The best score of every object, on the same parts as ``objects.look``, and the vector of every part of the grid."""
    boxes = objects.parts(picture.width, picture.height, GRIDS[grid])
    of_objects = len(objects.parts(picture.width, picture.height))
    seen = looker.look([picture.crop(box) for box in boxes])
    found = objects.best(boxes[:of_objects], [one.scores for one in seen[:of_objects]])
    return found, [{"box": list(box), "vector": rounded(one.vector)} for box, one in zip(boxes, seen, strict=True)]


def trimmed(picture: Image.Image) -> Image.Image:
    """The logo without the empty paper around it, in a square of its background with a small margin. A picture of one colour
    stays as it is."""
    corners = [picture.getpixel(at) for at in ((0, 0), (picture.width - 1, 0), (0, picture.height - 1),
                                               (picture.width - 1, picture.height - 1))]
    background = max(corners, key=corners.count)
    difference = ImageChops.difference(picture, Image.new("RGB", picture.size, background))
    red, green, blue = difference.split()
    drawn = ImageChops.lighter(ImageChops.lighter(red, green), blue).point(lambda value: 255 if value > BACKGROUND_NOISE else 0)
    box = drawn.getbbox()
    if box is None:
        return picture
    logo = picture.crop(box)
    side = round(max(logo.size) * (1 + 2 * MARGIN))
    square = Image.new("RGB", (side, side), background)
    square.paste(logo, ((side - logo.width) // 2, (side - logo.height) // 2))
    return square


def vector(looker, picture) -> list[float]:
    """The vector of one logo."""
    return rounded(looker.look([trimmed(picture)])[0].vector)


def answer_of(vector_: list[float]) -> dict:
    return {"model": models.LOOK.id, "dims": models.LOOK_DIMENSIONS, "vector": vector_}
