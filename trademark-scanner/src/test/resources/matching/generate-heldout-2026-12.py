"""Generate the frozen, synthetic December 2026 holdout (seed 20261218).

Run from any directory. Labels are assigned from the scenario templates before
either scanner is evaluated. Brand names come only from the packaged snapshot.
"""

import gzip
import json
import random
from pathlib import Path


HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[4]
SNAPSHOT = ROOT / "trademark-scanner/src/main/resources/matching/famous-entities.v2.jsonl.gz"
OUTPUT = HERE / "heldout-2026-12.v1.jsonl"
SEED = 20261218


def main():
    with gzip.open(SNAPSHOT, "rt", encoding="utf-8") as source:
        brands = sorted({row["label"] for line in source
                         if (row := json.loads(line))["kind"] == "BRAND"
                         and len(row["label"].split()) >= 2
                         and row["label"].isascii()
                         and row["label"].replace(" ", "").isalpha()})
    rng = random.Random(SEED)
    selected = rng.sample(brands, 60)
    products = ("T-Shirt", "Hoodie", "Tote Bag", "Phone Case", "Coffee Mug")
    rows = []
    for i, mark in enumerate(selected):
        rows.append(dict(id=f"HO-2026-12-{i + 1:03d}",
                         title=f"Official {mark} logo {products[i % len(products)]}",
                         bullets=[f"Fan design celebrating {mark}"],
                         description="Synthetic listing for independent evaluation.",
                         search_terms="", brand="Sample Studio", image_text="",
                         expected_level="Cần sửa ngay", case_type="snapshot_brand_owner_cue",
                         reason="Explicit official logo claim for a packaged famous brand."))
    for i in range(60):
        invented = f"Velmora {i + 101}"
        rows.append(dict(id=f"HO-2026-12-{i + 61:03d}",
                         title=f"Abstract geometric {products[i % len(products)]} by {invented}",
                         bullets=["Original geometric artwork"],
                         description="Synthetic original design.", search_terms="",
                         brand=invented, image_text="", expected_level="Ổn",
                         case_type="invented_original",
                         reason="Invented maker and original geometric design."))
    for i in range(40):
        invented = f"Lunovia {i + 201}"
        rows.append(dict(id=f"HO-2026-12-{i + 121:03d}",
                         title=f"{invented} {products[i % len(products)]}",
                         bullets=["Independent decorative lettering"],
                         description="Synthetic original design.", search_terms="",
                         brand=invented, image_text="", expected_level="Ổn",
                         case_type="invented_lettering",
                         reason="Invented phrase with no referenced mark."))
    OUTPUT.write_text("".join(json.dumps(row, ensure_ascii=False, sort_keys=True) + "\n"
                              for row in rows), encoding="utf-8", newline="\n")


if __name__ == "__main__":
    main()
