"""Validate fuzzy-tests.v1.1.jsonl against fuzzy.v1.1.py and
benchmark 10,000 random texts. Deterministic (seed 20261212).

Usage: python3 validate_fuzzy_v1_1.py [--no-benchmark]
"""

import importlib.util
import json
import os
import random
import sys
import time
from collections import Counter

HERE = os.path.dirname(os.path.abspath(__file__))
spec = importlib.util.spec_from_file_location(
    "fuzzy_v1_1", os.path.join(HERE, "fuzzy.v1.1.py"))
fuzzy = importlib.util.module_from_spec(spec)
spec.loader.exec_module(fuzzy)

BASE_MARKS = [
    "Zorvix", "Klymba", "Vexlor", "Lunmora", "Kestrel Air",
    "Orchid Maison", "Tundra", "Supreme", "Apple", "Nike",
    "Adidas", "Champion", "Delta", "Puma", "Polo", "Coach",
    "Mango", "Dove", "Summit",
]
OK = "Ổn"


def marks_for(candidate):
    marks = list(BASE_MARKS)
    if candidate not in marks:
        marks.append(candidate)
    return marks


def main():
    with open(os.path.join(HERE, "fuzzy-tests.v1.1.jsonl"),
              encoding="utf-8") as handle:
        rows = [json.loads(line) for line in handle if line.strip()]
    assert len(rows) == 360, len(rows)
    assert len({(r["input"], r["candidate_mark"]) for r in rows}) == 360

    groups = {
        "v1 (240)": [r for r in rows if r["source"] == "v1"],
        "new dictionary_ordinary (40)": [
            r for r in rows if r["category"] == "dictionary_ordinary"],
        "new plural_possessive (40)": [
            r for r in rows if r["category"] == "plural_possessive"],
        "new neutral_only (40)": [
            r for r in rows if r["category"] == "neutral_only"],
        "new total (120)": [r for r in rows if r["source"] == "new_v1_1"],
    }
    failures = []
    for name, group in groups.items():
        passed = 0
        for row in group:
            results = fuzzy.fuzzy_candidates(
                row["input"], marks_for(row["candidate_mark"]))
            by_mark = {r["mark"]: r for r in results}
            if row["expected_level_hint"] == OK:
                ok = not results
            else:
                result = by_mark.get(row["candidate_mark"])
                ok = bool(
                    result
                    and set(by_mark) == {row["candidate_mark"]}
                    and result["level_hint"] == row["expected_level_hint"]
                    and result["needs_lookup"] == row["needs_lookup"]
                    and result["matched_span"] == row["matched_span"]
                    and result["matched_mark"] == row["matched_mark"]
                    and result["edit_distance"] == row["edit_distance"]
                    and result["jaro_winkler"] == row["jaro_winkler"])
            passed += ok
            if not ok and name in ("v1 (240)", "new total (120)"):
                failures.append((row["input"], row["candidate_mark"],
                                 row["expected_level_hint"], results))
        print(f"{name}: {passed}/{len(group)} pass")
    for failure in failures:
        print("FAIL", failure)
    assert not failures

    # Agreement with the ORIGINAL v1 labels (before the 62 listed
    # lexicon-coverage label changes).
    v1 = groups["v1 (240)"]
    agree = Counter()
    for row in v1:
        results = fuzzy.fuzzy_candidates(
            row["input"], marks_for(row["candidate_mark"]))
        level = next((r["level_hint"] for r in results
                      if r["mark"] == row["candidate_mark"]), OK)
        agree[(row["v1_expected_level_hint"], level)] += 1
    print("v1 original-label agreement:",
          sum(n for (old, new), n in agree.items() if old == new),
          "/240;", dict(sorted(agree.items())))
    print("label changes:", sum(r["label_changed"] for r in v1),
          Counter(r["category"] for r in v1 if r["label_changed"]))
    print("wordlist loaded:", fuzzy.WORDLIST_LOADED,
          "folded dictionary size:", len(fuzzy.DICTIONARY_WORDS),
          "lexicon entries:", len(fuzzy.LEXICON_WORDS))

    if "--no-benchmark" in sys.argv:
        return
    # 10,000 random texts: 3-8 tokens drawn from a fixed vocab of
    # neutral words, cue words, mark tokens and ordinary listing
    # words, checked against all 19 base marks.
    vocab = (
        "gift lover vibes winter jacket shirt mug poster vintage "
        "cute funny tote bag supreme pizza apple pie orchid petals "
        "tundra biome kestrel meadow champion trophy nikes running "
        "zorvix klymba vexlor lunmora delta river puma cat coach "
        "trainer mango smoothie dove bird summit mountain official "
        "logo streaming maison air garden flower snow frozen plain "
        "habitat nesting flowering arctic siberia patagonia"
    ).split()
    rng = random.Random(20261212)
    texts = [" ".join(rng.choice(vocab)
                      for _ in range(rng.randint(3, 8)))
             for _ in range(10000)]
    start = time.perf_counter()
    flags = sum(len(fuzzy.fuzzy_candidates(text, BASE_MARKS))
                for text in texts)
    elapsed = time.perf_counter() - start
    print(f"runtime: 10,000 random texts x {len(BASE_MARKS)} marks "
          f"in {elapsed:.3f}s ({10000 / elapsed:.0f} texts/s, "
          f"{flags} flags), Python {sys.version.split()[0]}")


if __name__ == "__main__":
    main()
