#!/usr/bin/env python3
"""Build the list of common given names that the trademark ruleset counts as ordinary words (ADR-130).

The input is the national baby-name data of the US Social Security Administration, 1880 to 2008, as republished in
https://github.com/hadley/data-baby-names (file baby-names.csv: year, name, percent, sex). SSA refuses automated
downloads, so that copy is used; its SHA-256 is pinned below. The data is a work of the US government and in the public
domain in the United States.

A name is common when its share of births, both sexes together, averaged over 1940 to 2008 is at least 0.02 %. Names
that are a famous brand in their own right are left out: they keep their level. Running the script again with the same
input writes the same bytes.

    python scripts/build-given-names.py baby-names.csv
"""

import csv
import gzip
import hashlib
import io
import json
import pathlib
import re
import sys

SOURCE_SHA256 = "1259523fa76e5c18151a4c7612b854b22605d07127c596126940e2941ba15d3c"
FIRST_YEAR, LAST_YEAR = 1940, 2008
MIN_MEAN_SHARE = 0.0002

# Given names that are first of all a brand or a character to the people who buy print-on-demand goods.
BRAND_NAMES = {"alexa", "ariel", "chanel", "harley", "jordan", "levi", "mercedes", "mickey", "shelby", "stanley", "tiffany"}

ROOT = pathlib.Path(__file__).resolve().parent.parent
MATCHING = ROOT / "trademark-scanner" / "src" / "main" / "resources" / "matching"

HEADER = """# Common given names (ADR-130). One name a line, lower case. Lines that start with # are not names.
# Source: US Social Security Administration national baby names, {first}-{last}, as republished in hadley/data-baby-names
# (baby-names.csv, SHA-256 {source}). A name is listed when its mean share of births over those
# years is at least {share} %; names that are a famous brand in their own right are left out. Built by scripts/build-given-names.py.
# Licence: the data is a work of the US government, in the public domain in the United States.
# The ruleset names this list with the SHA-256 of its names (sorted, one a line, each line ended by LF). A change is a new file
# (v2) and a new ruleset version.
"""


def main(argv):
    if len(argv) != 2:
        print(__doc__)
        return 2
    data = pathlib.Path(argv[1]).read_bytes()
    found = hashlib.sha256(data).hexdigest()
    if found != SOURCE_SHA256:
        print(f"the input has SHA-256 {found}, expected {SOURCE_SHA256}")
        return 1
    totals = {}
    for row in csv.DictReader(io.StringIO(data.decode("utf-8"))):
        if FIRST_YEAR <= int(row["year"]) <= LAST_YEAR:
            name = row["name"].lower()
            totals[name] = totals.get(name, 0.0) + float(row["percent"])
    years = LAST_YEAR - FIRST_YEAR + 1
    names = {name for name, total in totals.items() if total / years >= MIN_MEAN_SHARE and re.fullmatch("[a-z]+", name)}
    names -= BRAND_NAMES
    names -= single_word_brands()
    lines = "".join(name + "\n" for name in sorted(names))
    out = MATCHING / "given-names-ssa.v1.txt"
    header = HEADER.format(first=FIRST_YEAR, last=LAST_YEAR, source=SOURCE_SHA256, share=f"{MIN_MEAN_SHARE * 100:.2f}")
    out.write_bytes((header + lines).encode("utf-8"))
    print(f"{out.relative_to(ROOT)}: {len(names)} names, SHA-256 {hashlib.sha256(lines.encode('utf-8')).hexdigest()}")
    return 0


def single_word_brands():
    """The one-word brand names of the scanner's shipped entities and famous marks."""
    brands = set()
    with gzip.open(MATCHING / "famous-entities.v2.jsonl.gz") as entities:
        for line in io.TextIOWrapper(entities, encoding="utf-8"):
            entity = json.loads(line)
            if entity.get("kind") == "BRAND":
                for label in [entity["label"], *entity.get("aliases", [])]:
                    if re.fullmatch("[A-Za-z]+", label):
                        brands.add(label.lower())
    for line in (MATCHING / "famous-marks.v1.txt").read_text(encoding="utf-8").splitlines():
        if line.strip() and not line.startswith("#"):
            brands.add(line.strip().lower())
    return brands


if __name__ == "__main__":
    sys.exit(main(sys.argv))
