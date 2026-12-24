#!/usr/bin/env python3
"""Builds the list of capitalised English words that the trademark ruleset counts as ordinary words (ADR-130).

SCOWL keeps words English writes with a capital (days, months, holidays, peoples, religions) apart from its word lists, so
the list of common words does not hold them; a listing writes them all the time.

    python3 -I scripts/build-capitalised-words.py <scowl-2020.12.07.tar.gz>

The input is the release file of SCOWL 2020.12.07, checked against its SHA-256 below (the one of build-common-words.py);
nothing is downloaded here. Taken: the lists english-upper of the size levels 10 and 35, words of the letters a to z only
(possessives left out), at least 3 letters long, lower case. Running the script again with the same input writes the same
bytes.
"""

import hashlib
import re
import sys
import tarfile
from pathlib import Path

ARCHIVE_SHA256 = "5587667caa20c4891390c2d42dbb4d5c4c3f41bee77af1457ece3ba23fb859cc"
ROOT = "scowl-2020.12.07"
LISTS = ["english-upper.10", "english-upper.35"]
MIN_LENGTH = 3
MATCHING = Path(__file__).resolve().parent.parent / "trademark-scanner" / "src" / "main" / "resources" / "matching"
NAME = "capitalised-words-scowl-v1"

HEADER = """# Words English writes with a capital that are ordinary words (ADR-130): days, months, holidays, peoples, religions. One word a line, lower case.
# Lines that start with # are not words.
# Source: SCOWL 2020.12.07 by Kevin Atkinson and others, lists english-upper.10 and english-upper.35, words of 3 letters or more. Built by
# scripts/build-capitalised-words.py from the release file (SHA-256 {archive}).
# Licence: SCOWL's copyright notice, {notice} next to this file.
# The ruleset names this list with the SHA-256 of its words (sorted, one a line, each line ended by LF). A change is a new file (v2) and a
# new ruleset version.
"""


def main(archive: Path) -> None:
    found = hashlib.sha256(archive.read_bytes()).hexdigest()
    if found != ARCHIVE_SHA256:
        sys.exit(f"The archive has SHA-256 {found}, not the pinned {ARCHIVE_SHA256}")
    words: set[str] = set()
    # members are read into memory by their exact names: nothing of the archive is written to disk by its own path
    with tarfile.open(archive) as release:
        for name in LISTS:
            text = release.extractfile(f"{ROOT}/final/{name}").read().decode("iso-8859-1")
            words.update(w.lower() for w in text.split() if len(w) >= MIN_LENGTH and re.fullmatch("[A-Za-z]+", w))
        notice = release.extractfile(f"{ROOT}/Copyright").read()
    listed = sorted(words)
    header = HEADER.format(archive=ARCHIVE_SHA256, notice=f"{NAME}.COPYRIGHT")
    (MATCHING / f"{NAME}.txt").write_bytes((header + "".join(f"{word}\n" for word in listed)).encode("ascii"))
    (MATCHING / f"{NAME}.COPYRIGHT").write_bytes(notice)
    print(f"words={len(listed)}")
    print(f"sha256={hashlib.sha256(''.join(f'{word}{chr(10)}' for word in listed).encode('ascii')).hexdigest()}")


if __name__ == "__main__":
    if len(sys.argv) != 2:
        sys.exit(__doc__)
    main(Path(sys.argv[1]))
