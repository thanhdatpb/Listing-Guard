#!/usr/bin/env python3
"""Find label conflicts across the four Listing Guard trademark datasets
and against labelling guideline v1.2. Read-only: datasets are never edited.

Outputs conflicts.csv + summary.md next to this script (or --out-dir).

Grouping key: (normalised mark_text, product_type, location_family).
Location families harmonise the datasets' different vocabularies:
  title / image_text / keyword expected_level  -> "title"  (design text)
  bullets, description, search_terms, brand    -> kept distinct
For amazon-us-pod-400/300 (no product_type/location fields) product_type is
inferred from the title and location is "title" unless case_type is
famous_mark_hidden, where the field actually containing the mark is used.
Keyword rows use expected_level at location "title"; level_if_search_terms
is checked separately against the search-terms rule.

Guideline v1.2 rules encoded (steps from guideline v1.1 on disk, plus the
v1.2 changes stated by Tran 2026-12-12):
  step 3   team/school signature slogans are "Cần sửa ngay"
  step 4   a song title / short phrase alone is at most "Nên xem" and must
           never carry a copyright reason (lyric quotations stay
           "Cần sửa ngay")
  step 6/8 clearly descriptive ordinary-meaning use (apple pie, river
           delta) is "Ổn" without lookup; "Be Kind" is "Ổn"
  step 1   another brand in backend search terms is "Cần sửa ngay"
           (song titles and clean phrases excepted)

Usage: python3 find_conflicts.py [--data-dir DIR] [--out-dir DIR]
Attached filenames (…v1.2 / …muse-v3 / …v1.1) are preferred when present;
otherwise the on-disk equivalents in --data-dir are used.
"""
import argparse, csv, json, re, sys, unicodedata
from collections import Counter, defaultdict
from pathlib import Path

CAN, NEN, ON = "Cần sửa ngay", "Nên xem", "Ổn"
GUIDELINE_FILE = "labelling-guideline-vi.v1.2.md"

# (attached name, on-disk equivalent)
DATASETS = [
    (("amazon-us-pod-400.v4.jsonl", "amazon-us-pod-400.muse-v3.jsonl"), "amazon-us-pod-400.jsonl"),
    (("amazon-us-pod-300-precision.v4.jsonl", "amazon-us-pod-300-precision.muse-v3.jsonl"), "amazon-us-pod-300-precision.jsonl"),
    ("amazon-us-pod-hard-150.v1.1.jsonl", "amazon-us-pod-hard-150.jsonl"),
    ("keyword-research-export-400.v1.2.csv", "keyword-research-export-400.csv"),
]

TEAM_SLOGANS = {  # normalised; step 3
    "roll tide", "hook em horns", "we are penn state", "go gators",
    "go blue", "fight on", "war eagle", "geaux tigers", "hotty toddy",
    "boomer sooner", "go dawgs", "skol", "gig em", "hail state",
    "go birds", "rock chalk", "crimson tide",
}
# quote_lyric rows whose mark_text is the song title alone (no lyric
# continuation): step 4 caps these at Nên xem, no copyright reason.
TITLE_ONLY = {
    "rolling in the deep", "stairway to heaven", "smells like teen spirit",
    "what a wonderful world", "i wanna dance with somebody",
    "thriller night",  # short phrase, not a lyric line: medium confidence
}
DESCRIPTIVE_OK = {  # (normalised mark, title pattern) -> Ổn without lookup
    ("delta", "river delta"), ("apple", "apple pie"),
}
PRODUCTS = [  # longest first; normalised text -> product_type
    ("phone case", "phone_case"), ("insulated tumbler", "tumbler"),
    ("coffee mug", "mug"), ("wall art poster", "poster"),
    ("t shirt", "t-shirt"), ("sweatshirt", "sweatshirt"),
    ("hoodie", "hoodie"), ("poster", "poster"), ("tumbler", "tumbler"),
    ("mug", "mug"), ("shirt", "t-shirt"), ("sticker", "sticker"),
    ("pillow", "pillow"), ("blanket", "blanket"), ("apron", "apron"),
    ("bottle", "bottle"), ("bag", "bag"), ("hat", "hat"), ("cap", "cap"),
    ("case", "phone_case"), ("shoes", "shoes"), ("top", "top"),
]


def norm(s):
    s = unicodedata.normalize("NFKD", s or "")
    s = "".join(c for c in s if not unicodedata.combining(c))
    s = s.casefold().replace("'", "").replace("\u2019", "")
    return " ".join(re.sub(r"[^a-z0-9]+", " ", s).split())


def product_of(text):
    t = " " + norm(text) + " "
    for key, val in PRODUCTS:
        if f" {key} " in t:
            return val
    return "other"


def load(data_dir):
    rows, used = [], []
    for attached, fallback in DATASETS:
        names = list(attached) if isinstance(attached, tuple) else [attached]
        path = next((data_dir / n for n in names if (data_dir / n).exists()), data_dir / fallback)
        if not path.exists():
            sys.exit(f"missing dataset: {attached} (nor {fallback}) in {data_dir}")
        used.append(path.name)
        if path.suffix == ".csv":
            for i, r in enumerate(csv.DictReader(open(path, encoding="utf-8")), 2):
                if not r["mark_text"]:
                    continue
                rows.append(dict(file=path.name, id=f"row{i}", mark=norm(r["mark_text"]),
                                 product=product_of(r["keyword"]), location="title",
                                 label=r["expected_level"], case=r["case_type"],
                                 title=r["keyword"], reason=r["reason"], codes=[],
                                 search_label=r["level_if_search_terms"]))
        else:
            for line in open(path, encoding="utf-8"):
                r = json.loads(line)
                if not r.get("mark_text"):
                    continue
                if "group" in r:  # hard-150
                    loc = "title" if r["location"] in ("title", "image_text") else r["location"]
                    rows.append(dict(file=path.name, id=r["id"], mark=norm(r["mark_text"]),
                                     product=r["product_type"], location=loc,
                                     label=r["expected_level"], case=r["group"],
                                     title=r["title"], reason=r["rationale_vi"],
                                     codes=r.get("reason_codes", []), search_label=None))
                else:  # 400 / 300-precision
                    loc = "title"
                    if r["case_type"] == "famous_mark_hidden":
                        m = r["mark_text"].lower()
                        for name, val in [("bullets", " ".join(r["bullets"])),
                                          ("description", r["description"]),
                                          ("search_terms", r["search_terms"]),
                                          ("brand", r["brand"])]:
                            if m in val.lower():
                                loc = name
                                break
                    rows.append(dict(file=path.name, id=r["id"], mark=norm(r["mark_text"]),
                                     product=product_of(r["title"]), location=loc,
                                     label=r["expected_level"], case=r["case_type"],
                                     title=r["title"], reason=r["reason"], codes=[],
                                     search_label=None))
    return rows, used


def guideline_verdict(r):
    """Return (label, step, conflict_type, confidence) if a v1.2 rule
    decides this row, else None."""
    if r["mark"] in TEAM_SLOGANS or "team slogan" in r["reason"].lower():
        return CAN, "3", "team_slogan", "high"
    if r["mark"] == "be kind":
        return ON, "8", "common_phrase_be_kind", "high"
    if r["case"] in ("song_title", "6_song_title_short_phrase"):
        return NEN, "4", "song_title", "high"
    if r["case"] == "quote_lyric" and r["mark"] in TITLE_ONLY:
        conf = "medium" if r["mark"] in ("thriller night", "i wanna dance with somebody") else "high"
        return NEN, "4", "song_title", conf
    for mark, pat in DESCRIPTIVE_OK:
        if r["mark"] == mark and pat in norm(r["title"]):
            return ON, "6/8", "descriptive_ordinary_meaning", "medium"
    if r["location"] == "search_terms" and r["case"] not in ("song_title",):
        return CAN, "1", "brand_in_search_terms", "high"
    return None


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--data-dir", type=Path, default=Path(__file__).resolve().parent.parent)
    ap.add_argument("--out-dir", type=Path, default=Path(__file__).resolve().parent)
    args = ap.parse_args()
    rows, used = load(args.data_dir)
    conflicts, emitted_pairs, guideline_rows = [], set(), set()

    def corroborator(r, label):
        """A row in another file, same mark + location family, carrying the
        guideline label (any product: these rules are product-independent)."""
        cands = [x for x in rows if x["file"] != r["file"] and x["mark"] == r["mark"]
                 and x["location"] == r["location"] and x["label"] == label]
        cands.sort(key=lambda x: (x["product"] != r["product"], x["file"], x["id"]))
        return cands[0] if cands else None

    # 1) dataset row vs guideline v1.2
    for r in rows:
        v = guideline_verdict(r)
        if not v:
            continue
        label, step, ctype, conf = v
        copyright_reason = (ctype == "song_title" and
                            ("copyright risk" in r["reason"].lower()
                             or any("copyright" in c or "lyric" in c for c in r["codes"])))
        if r["label"] == label and not copyright_reason:
            continue
        b = corroborator(r, label)
        fix = f"Change {r['file']} {r['id']} from '{r['label']}' to '{label}'"
        if copyright_reason:
            fix += "; replace the copyright reason with a trademark/registered-slogan reason (step 4)"
        conflicts.append(dict(
            mark_text=r["mark"], product_type=r["product"], location=r["location"],
            file_a=r["file"], id_a=r["id"], label_a=r["label"],
            file_b=b["file"] if b else GUIDELINE_FILE,
            id_b=b["id"] if b else f"step {step}",
            label_b=b["label"] if b else label,
            guideline_v1_2_label=label, guideline_step=step,
            recommended_fix=fix, confidence=conf, conflict_type=ctype))
        guideline_rows.add((r['file'], r['id']))
        if b:
            emitted_pairs.add(frozenset([(r["file"], r["id"]), (b["file"], b["id"])]))

    # keyword level_if_search_terms vs step 1 (brand in search terms)
    for r in rows:
        if r["search_label"] is None:
            continue
        # plain multi-owner dictionary words (nova, summit...) are not "another
        # brand" in search terms; only team nicknames escalate (keyword v1.2)
        plain_word = r["case"] == "multi_owner_word" and "stays" in r["reason"]
        want = r["label"] if (r["case"] in ("song_title", "clean_niche") or plain_word) else CAN
        if r["search_label"] != want:
            conflicts.append(dict(
                mark_text=r["mark"], product_type=r["product"], location="search_terms",
                file_a=r["file"], id_a=r["id"], label_a=r["search_label"],
                file_b=GUIDELINE_FILE, id_b="step 1", label_b=want,
                guideline_v1_2_label=want, guideline_step="1",
                recommended_fix=f"Change {r['file']} {r['id']} level_if_search_terms to '{want}'",
                confidence="high", conflict_type="brand_in_search_terms"))

    # 2) exact group disagreements: same mark + product + location
    groups = defaultdict(list)
    for r in rows:
        groups[(r["mark"], r["product"], r["location"])].append(r)
    for (mark, product, loc), grp in sorted(groups.items()):
        if len({x["label"] for x in grp}) < 2:
            continue
        for i, a in enumerate(grp):
            for b in grp[i + 1:]:
                if a["label"] == b["label"]:
                    continue
                if frozenset([(a["file"], a["id"]), (b["file"], b["id"])]) in emitted_pairs:
                    continue
                if (a["file"], a["id"]) in guideline_rows or (b["file"], b["id"]) in guideline_rows:
                    continue  # already reported against the guideline
                va, vb = guideline_verdict(a), guideline_verdict(b)
                glabel = (va or vb or (None,))[0]
                step = (va or vb or (None, "6"))[1]
                # Context the key cannot see: brand/logo meaning or bare
                # typography vs a descriptive ordinary-meaning phrase.
                ctx = lambda x: ("brand/logo" if re.search(r"logo|brand meaning|script logo", norm(x["title"] + " " + x["case"]))
                                 else "bare typography" if "typography" in norm(x["title"]) or x["case"] == "multi_owner_word"
                                 else "descriptive phrase")
                # a descriptive step-6 verdict on one row does not decide a
                # bare-word row: still a context difference, not a label error
                desc = any(v and v[2] == "descriptive_ordinary_meaning" for v in (va, vb))
                explained = ctx(a) != ctx(b) and (not glabel or desc)
                conflicts.append(dict(
                    mark_text=mark, product_type=product, location=loc,
                    file_a=a["file"], id_a=a["id"], label_a=a["label"],
                    file_b=b["file"], id_b=b["id"], label_b=b["label"],
                    guideline_v1_2_label=("depends on context (step 6)" if explained else glabel) or "depends on context (step 6)",
                    guideline_step=step,
                    recommended_fix=("No label change: contexts differ "
                                     f"({ctx(a)} vs {ctx(b)}); add a context qualifier to mark_text/grouping"
                                     if explained else
                                     f"Align both rows to '{glabel}'"),
                    confidence="high" if explained else "medium",
                    conflict_type="context_explained" if explained else "cross_dataset"))

    conflicts.sort(key=lambda c: (c["conflict_type"], c["mark_text"], c["file_a"], c["id_a"]))
    args.out_dir.mkdir(parents=True, exist_ok=True)
    cols = ["mark_text", "product_type", "location", "file_a", "id_a", "label_a",
            "file_b", "id_b", "label_b", "guideline_v1_2_label", "guideline_step",
            "recommended_fix", "confidence", "conflict_type"]
    with open(args.out_dir / "conflicts.csv", "w", newline="", encoding="utf-8") as f:
        w = csv.DictWriter(f, fieldnames=cols)
        w.writeheader()
        w.writerows(conflicts)

    by_type = Counter(c["conflict_type"] for c in conflicts)
    by_file = Counter(c["file_a"] for c in conflicts)
    summary = [
        "# Conflict summary — datasets vs guideline v1.2", "",
        f"Files checked: {', '.join(used)} ({len(rows)} rows with a mark_text).",
        f"Total conflicts: {len(conflicts)}", "",
        "## By type", "",
        *[f"- {k}: {by_type.get(k, 0)}" for k in
          ["team_slogan", "song_title", "common_phrase_be_kind",
           "descriptive_ordinary_meaning", "brand_in_search_terms",
           "cross_dataset", "context_explained"]], "",
        "## By file_a (row to change, or first row of the pair)", "",
        *[f"- {k}: {v}" for k, v in by_file.most_common()], "",
        "Notes: location families harmonise title/image_text/keyword as design text;",
        "keyword level_if_search_terms checked separately (step 1). Lyric quotations",
        "(mark_text with a lyric continuation) are not song-title conflicts.",
        "context_explained pairs need a context qualifier, not a label change.", "",
    ]
    (args.out_dir / "summary.md").write_text("\n".join(summary), encoding="utf-8")
    print("\n".join(summary))


if __name__ == "__main__":
    main()
