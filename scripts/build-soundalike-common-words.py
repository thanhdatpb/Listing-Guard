#!/usr/bin/env python3
"""Builds the common-English-word list of the sound-alike matcher (phonetic-matching.v1.md, common-word-filter.v1.md).

    python3 -I scripts/build-soundalike-common-words.py <scowl-2020.12.07.tar.gz> <output folder>

The input is the SCOWL 2020.12.07 release file, checked against its SHA-256 below; nothing is downloaded here:
    https://downloads.sourceforge.net/project/wordlist/SCOWL/2020.12.07/scowl-2020.12.07.tar.gz

The size-60 list is cumulative: the files english-words.N and american-words.N for N = 10, 20, 35, 40, 50,
55, 60 together are that size. On the pinned release this keeps 77,095 all-lowercase ASCII words. SCOWL
marks proper names and brands with a capital, so "Nike", "Pepsi" and "Gucci" never reach the filter.
Entries with an apostrophe or any other non a-z character are dropped with them. The result is sorted,
one word a line, LF. It stays a few hundred kilobytes.

The output folder gets the list and SCOWL's copyright notice, which must travel with the list. The list is
committed to trademark-scanner/src/main/resources/matching/ so tests and offline builds read the same data.
"""

import hashlib
import re
import sys
import tarfile
from pathlib import Path

ARCHIVE_SHA256 = "5587667caa20c4891390c2d42dbb4d5c4c3f41bee77af1457ece3ba23fb859cc"
ROOT = "scowl-2020.12.07"
SIZES = (10, 20, 35, 40, 50, 55, 60)
LISTS = [f"{category}.{size}" for category in ("english-words", "american-words") for size in SIZES]
LIST_VERSION = "common-words-sco-s60-v1"


def main(archive: Path, target: Path) -> None:
    found = hashlib.sha256(archive.read_bytes()).hexdigest()
    if found != ARCHIVE_SHA256:
        sys.exit(f"The archive has SHA-256 {found}, not the pinned {ARCHIVE_SHA256}")
    words: set[str] = set()
    # members are read into memory by their exact names: nothing of the archive is written to disk by its own path
    with tarfile.open(archive) as release:
        for name in LISTS:
            text = release.extractfile(f"{ROOT}/final/{name}").read().decode("iso-8859-1")
            lowercase = (word for word in text.split() if re.fullmatch("[a-z]+", word))
            words.update(lowercase)
        notice = release.extractfile(f"{ROOT}/Copyright").read()
    data = "".join(f"{word}\n" for word in sorted(words)).encode("ascii")
    target.mkdir(parents=True, exist_ok=True)
    (target / f"{LIST_VERSION}.txt").write_bytes(data)
    (target / f"{LIST_VERSION}.COPYRIGHT").write_bytes(notice)
    print(f"list_version={LIST_VERSION}")
    print(f"words={len(words)}")
    print(f"sha256={hashlib.sha256(data).hexdigest()}")


if __name__ == "__main__":
    if len(sys.argv) != 3:
        sys.exit(__doc__)
    main(Path(sys.argv[1]), Path(sys.argv[2]))
