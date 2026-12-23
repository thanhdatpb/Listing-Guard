"""Measures the comparison with a gallery of logos (ADR-118) on invented logos drawn here: no file is read or written.

    docker compose --profile ai run --rm --no-deps ai-sidecar python measure_logos.py [--wanted 10] [--gallery 40]

Each wanted logo is printed on an invented design at 5, 10, 20 and 40% of the picture's width, with other drawings and words around
it. Printed are how often the right logo has the highest score of the gallery, the scores with and without a logo of the gallery in
the picture, and the time per picture, for the 14 parts and for the finer grid. The logos are simple shapes with invented letters:
this says how size and grid change the result, not how often a real logo is found.
"""

import argparse
import math
import os
import random
import sys
import time
from pathlib import Path

from PIL import Image, ImageDraw, ImageFont

from app import logos, models, objects

WIDTHS = (0.05, 0.10, 0.20, 0.40)
SIDE = 2000
LOGO_SIDE = 600
COLOURS = [(200, 30, 40), (20, 60, 160), (20, 120, 70), (240, 140, 20), (90, 40, 130), (30, 30, 30), (0, 140, 170), (180, 20, 110)]
WORDS = ["GOOD VIBES", "CAMP CREW", "LAKE DAYS", "COFFEE FIRST", "SUNDAY RUN", "TEAM BRIDE", "BEST DAD", "WILD AT HEART"]


def drawn_logo(seed: int) -> Image.Image:
    """An invented logo on a transparent ground: a frame, a sign in it and two or three letters."""
    chance = random.Random(seed)
    image = Image.new("RGBA", (LOGO_SIDE, LOGO_SIDE), (0, 0, 0, 0))
    draw = ImageDraw.Draw(image)
    first, second = chance.sample(COLOURS, 2)
    c, r = LOGO_SIDE / 2, LOGO_SIDE * 0.45

    def polygon(points: int, radius: float, turn: float, inner: float = 1.0):
        steps = points * (1 if inner == 1.0 else 2)
        return [(c + radius * (inner if inner != 1.0 and i % 2 else 1.0) * math.sin(turn + 2 * math.pi * i / steps),
                 c - radius * (inner if inner != 1.0 and i % 2 else 1.0) * math.cos(turn + 2 * math.pi * i / steps)) for i in range(steps)]

    frame = chance.choice(["ring", "disc", "shield", "polygon", "bars", "open"])
    if frame == "ring":
        draw.ellipse((c - r, c - r, c + r, c + r), outline=first, width=chance.randint(30, 80))
    elif frame == "disc":
        draw.ellipse((c - r, c - r, c + r, c + r), fill=first)
    elif frame == "shield":
        draw.polygon([(c - r, c - r), (c + r, c - r), (c + r, c + r * 0.2), (c, c + r), (c - r, c + r * 0.2)], fill=first)
    elif frame == "polygon":
        draw.polygon(polygon(chance.choice([3, 5, 6, 8]), r, chance.random()), fill=first)
    elif frame == "bars":
        for i in range(chance.randint(3, 5)):
            draw.rectangle((c - r, c - r + i * r * 0.45, c + r - i * r * 0.2, c - r + i * r * 0.45 + r * 0.25), fill=first)
    paper = (255, 255, 255) if frame in ("disc", "shield", "polygon") else second
    sign = chance.choice(["star", "crescent", "wave", "arrow", "dots"])
    if sign == "star":
        draw.polygon(polygon(chance.randint(4, 9), r * 0.55, chance.random(), 0.45), fill=paper)
    elif sign == "crescent":
        draw.chord((c - r * 0.5, c - r * 0.5, c + r * 0.5, c + r * 0.5), chance.randint(0, 180), chance.randint(200, 340), fill=paper)
    elif sign == "wave":
        for i in range(3):
            draw.arc((c - r * 0.6, c - r * 0.5 + i * 90, c + r * 0.6, c + r * 0.1 + i * 90), 200, 340, fill=paper, width=34)
    elif sign == "arrow":
        draw.polygon([(c - r * 0.5, c + r * 0.4), (c, c - r * 0.6), (c + r * 0.5, c + r * 0.4), (c, c + r * 0.1)], fill=paper)
    else:
        for i in range(chance.randint(3, 6)):
            x, y = c - r * 0.4 + chance.random() * r * 0.8, c - r * 0.4 + chance.random() * r * 0.8
            draw.ellipse((x - 45, y - 45, x + 45, y + 45), fill=paper)
    if chance.random() < 0.6:
        letters = "".join(chance.choice("BKQVXZJW") for _ in range(chance.randint(2, 3)))
        draw.text((c, c + r * 0.55), letters, font=ImageFont.load_default(150), fill=second, anchor="mm", stroke_width=5)
    return image


def design(seed: int, logo: Image.Image | None, share: float) -> Image.Image:
    """A print of 2000 by 2000 pixels: a big drawing, two lines of words and, when given, the logo at ``share`` of the width."""
    chance = random.Random(seed)
    ground = chance.choice([(255, 255, 255), (235, 235, 230), (25, 25, 30), (200, 215, 225)])
    ink = (245, 245, 245) if sum(ground) < 300 else (40, 40, 45)
    picture = Image.new("RGB", (SIDE, SIDE), ground)
    draw = ImageDraw.Draw(picture)
    left = chance.random() < 0.5
    x = 250 if left else 900
    colour = chance.choice(COLOURS)
    draw.ellipse((x, 600, x + 800, 1400), fill=colour)
    for i in range(4):
        draw.polygon([(x - 50 + i * 200, 1450), (x + 100 + i * 200, 900 + chance.randint(0, 250)), (x + 260 + i * 200, 1450)],
                     fill=chance.choice(COLOURS))
    draw.text((SIDE / 2, 330), chance.choice(WORDS), font=ImageFont.load_default(230), fill=ink, anchor="mm")
    draw.text((SIDE / 2, 1720), chance.choice(WORDS), font=ImageFont.load_default(170), fill=ink, anchor="mm")
    if logo is not None:
        side = round(SIDE * share)
        small = logo.crop(logo.getbbox())
        small = small.resize((side, max(1, round(side * small.height / small.width))), Image.Resampling.LANCZOS)
        free = (1200, 1900) if left else (100, 800)
        at = (chance.randint(free[0], max(free[0], free[1] - small.width)), chance.randint(500, max(500, 1500 - small.height)))
        picture.paste(small, at, small)
    return picture


def scores(gallery: list[list[float]], parts: list[dict]) -> list[float]:
    """The best score of every logo over the parts."""
    return [max(sum(a * b for a, b in zip(logo, part["vector"])) for part in parts) for logo in gallery]


def main(arguments: list[str]) -> None:
    parser = argparse.ArgumentParser(description="How often an invented logo is found, by its size and the grid.")
    parser.add_argument("--wanted", type=int, default=10)
    parser.add_argument("--gallery", type=int, default=40)
    parser.add_argument("--threshold", type=float, default=0.85, help="where the application starts (PictureThresholds.java)")
    given = parser.parse_args(arguments)

    from app.engines import SiglipLooker

    listed = objects.load_list(Path(__file__).resolve().parent / f"{objects.LIST_VERSION}.yaml")
    looker = SiglipLooker(Path(os.environ.get("AI_SIDECAR_MODEL_ROOT", "/models")) / models.LOOK.directory,
                          [one.code for one in listed], max(1, int(os.environ.get("AI_SIDECAR_THREADS", "2"))))
    looker.load()
    on_paper = []
    for seed in range(given.gallery):
        paper = Image.new("RGB", (LOGO_SIDE + 200, LOGO_SIDE + 100), (255, 255, 255))
        logo = drawn_logo(seed)
        paper.paste(logo, (100, 50), logo)
        on_paper.append(paper)
    gallery = [logos.vector(looker, paper) for paper in on_paper]
    fourteen = len(objects.parts(SIDE, SIDE))
    print(f"model {models.LOOK.id}; {given.gallery} invented logos in the gallery, {given.wanted} looked for, reported from {given.threshold}")

    alone = [scores(gallery, logos.look(looker, design(900 + i, None, 0), "fine")[1][:n])
             for i in range(given.wanted) for n in (fourteen, None)]
    print(f"{'width':<8}{'grid':<10}{'right first':>12}{'reported':>12}{'right score min/median':>25}")
    for share in WIDTHS:
        ranks: dict[str, list[tuple[int, float]]] = {"standard": [], "fine": []}
        others = {"standard": 0, "fine": 0}
        for seed in range(given.wanted):
            parts = logos.look(looker, design(seed, drawn_logo(seed), share), "fine")[1]
            for grid, count in (("standard", fourteen), ("fine", None)):
                of = scores(gallery, parts[:count])
                ranks[grid].append((sum(other > of[seed] for other in of), of[seed]))
                others[grid] += any(score >= given.threshold for logo, score in enumerate(of) if logo != seed)
        for grid, of_grid in ranks.items():
            right = sorted(score for _, score in of_grid)
            print(f"{share:<8.0%}{grid:<10}{sum(rank == 0 for rank, _ in of_grid):>6} of {len(of_grid):<3}"
                  f"{sum(rank < 3 and score >= given.threshold for rank, score in of_grid):>6} of {len(of_grid):<3}"
                  f"{right[0]:>17.3f} / {right[len(right) // 2]:.3f}   another logo reported too: {others[grid]}", flush=True)
    for grid, of_grid in (("standard", alone[0::2]), ("fine", alone[1::2])):
        best = sorted(max(of) for of in of_grid)
        print(f"no logo in the picture, {grid}: best score of the gallery median {best[len(best) // 2]:.3f}, highest {best[-1]:.3f}, "
              f"pictures with a report {sum(score >= given.threshold for score in best)} of {len(best)}")

    timed = design(1, drawn_logo(1), 0.2)
    for grid in logos.GRIDS:
        times = []
        for _ in range(3):
            started = time.perf_counter()
            logos.look(looker, timed, grid)
            times.append(time.perf_counter() - started)
        print(f"time per picture, {grid} ({len(objects.parts(SIDE, SIDE, logos.GRIDS[grid]))} parts): median {sorted(times)[1]:.1f} s")


if __name__ == "__main__":
    main(sys.argv[1:])
