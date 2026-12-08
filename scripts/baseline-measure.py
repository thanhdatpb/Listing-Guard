#!/usr/bin/env python3
"""Baseline measurement for the trademark risk scorer (PHASE-1 step 5, ADR-092 §7).

Reads a labelled TSV in the step-4 format (``docs/labelling-kit.md``: one row per
trademark finding, with a ``verdict`` per row) and a findings TSV with the scanner's
levels for those same rows under two variants, and writes an aggregate-only report
(``baseline.md`` + ``baseline.json``) with the numbers step 6 gates on.

Usage (baseline mode: the current ruleset with noise reduction OFF and ON):
    python3 scripts/baseline-measure.py --labelled <labelled.tsv> --findings <findings.tsv> \\
        --out <directory> [--split-manifest <split-manifest.json>] [--synthetic]

Usage (shadow mode: step 6 reuses this script to compare the scorer's proposed levels
against the levels the listing shows today):
    python3 scripts/baseline-measure.py --labelled <labelled.tsv> --findings <findings.tsv> \\
        --out <directory> --mode shadow [--split-manifest <split-manifest.json>]

* The labelled TSV is the step-4 format: the 15 columns of
  ``api/.../evaluation/labelling/LabellingTsv`` (``listing_id``, ``sku``,
  ``marketplace``, ``field``, ``matched_text``, ``mark``, ``serial``, ``source``,
  ``risk_level``, ``ruleset_version``, ``catalog_version``, ``stratum``, ``verdict``,
  ``labeler``, ``note``), tab-separated, UTF-8, one header row, ``-`` for a missing
  mark or serial. Only the ``verdict`` (``REAL_RISK`` / ``HARMLESS`` / ``UNSURE``),
  ``stratum`` and ``source`` columns are read; ``risk_level`` is the level the export
  scan saw and is not used for the metrics — the findings file is authoritative.
* The findings TSV has one row per (finding, variant):
  ``listing_id``, ``field``, ``matched_text``, ``mark``, ``serial``, ``source``,
  ``variant``, ``level``, ``ruleset_version``, ``catalog_version``.
  ``variant`` is ``noise-off`` / ``noise-on`` in baseline mode and ``baseline`` /
  ``shadow`` in shadow mode. ``level`` is ``HIGH`` / ``MEDIUM`` / ``LOW`` / ``INFO`` /
  ``NONE`` (``NONE`` = the scanner found nothing for that row under that variant, and
  must be written explicitly: a labelled row with no findings row for a variant is
  refused, because a silent miss would read as a recall of zero for that row).
  The join key is the finding (``listing_id``, ``field``, ``matched_text``, ``mark``,
  ``serial``), the same key the kappa script joins on.
* ``--split-manifest`` is the ``split-manifest.json`` of the locked split the labelled
  file came from (``scripts/labelling-kappa-split.py``). The script checks the labelled
  file's SHA-256 against the manifest's ``test_sha256`` / ``tuning_sha256`` and records
  which split it is; a real run should always pass it.
* The report holds aggregate numbers only — no listing text, no matched text, no
  marks, no per-row tables — so it is safe to commit and to paste into a PR. The
  report records the SHA-256 of both input files and the ruleset/catalog version of
  each variant, so a later reader can tell exactly what was measured.

Metrics, per variant (``caught`` means HIGH or MEDIUM, ADR-088 §1/§5):

* ``gate_recall`` — caught REAL_RISK rows in the gate set / all REAL_RISK rows in
  the gate set. The gate set is defined here, because step 4 defined strata but no
  gate set: a row is in the gate set when it is a famous brand, on the watchlist,
  or a known enforced mark — ``source`` is ``WATCHLIST``, or ``stratum`` is
  ``KNOWN_BRAND`` or ``CLAIMED``. (``KNOWN_BRAND`` is a finding in the ``brand`` /
  ``shop_name`` field or a HIGH finding with no lowering adjustment, per
  ``docs/labelling-kit.md`` §2; ``CLAIMED`` is a recorded IP complaint.)
* ``real_recall`` — caught REAL_RISK rows / all REAL_RISK rows.
* ``real_below_medium`` — REAL_RISK rows at LOW, INFO or NONE (ADR-092 §7 gate 3
  allows none of these).
* ``harmless_high_medium`` — HARMLESS listings (every decided row HARMLESS) whose
  highest level is HIGH or MEDIUM, as a share of all HARMLESS listings; the
  per-row count is reported alongside.
* ``high_precision`` — REAL_RISK rows among HIGH findings with a decided verdict /
  all HIGH findings with a decided verdict.
* ``warnings_per_100`` — listings whose highest level is HIGH or MEDIUM, per 100
  listings in the labelled file.
* ``levels`` — the count of rows at each level.

Two limits of the labelled file shape the numbers, and the report states both:

* A row exists only where the scanner found something, so a REAL_RISK listing the
  scanner misses entirely never appears in the file and cannot lower recall here.
  Recall in this report is conditional on the finding existing. Total misses are
  caught by ``ListingEvalGateTest`` / ``eval/listing/baseline.json`` instead, whose
  cases include the no-finding outcome (``fp1.tsv`` case ``risk-spaced`` is the
  standing example: spaced letters are not caught at all).
* ``warnings_per_100`` is per 100 *labelled* listings (listings with findings), not
  per 100 workspace listings: the export writes no row for a listing with no
  finding, so the denominator is the labelled set, not the client.

``--self-test`` runs the built-in checks (hand-computed metrics for both modes,
determinism, the split-manifest check, refused inputs) and exits.
"""

import argparse
import hashlib
import json
import sys
import tempfile
from pathlib import Path

LABELLED_HEADER = ["listing_id", "sku", "marketplace", "field", "matched_text", "mark", "serial", "source",
                   "risk_level", "ruleset_version", "catalog_version", "stratum", "verdict", "labeler", "note"]
FINDINGS_HEADER = ["listing_id", "field", "matched_text", "mark", "serial", "source", "variant", "level",
                   "ruleset_version", "catalog_version"]
STRATA = ("ORDINARY", "COMMON_WORD", "KNOWN_BRAND", "CLAIMED", "FALSE_POSITIVE")
SOURCES = ("CATALOG", "WATCHLIST")
RISK_LEVELS = ("HIGH", "MEDIUM", "LOW")
LEVELS = ("HIGH", "MEDIUM", "LOW", "INFO", "NONE")
RANK = {"NONE": 0, "INFO": 1, "LOW": 2, "MEDIUM": 3, "HIGH": 4}
DECIDED = ("REAL_RISK", "HARMLESS")
GATE_STRATA = ("KNOWN_BRAND", "CLAIMED")
BASELINE_VARIANTS = ("noise-off", "noise-on")
SHADOW_VARIANTS = ("baseline", "shadow")
FORMAT = "listing-guard/trademark-baseline/v1"


def fail(message):
    print(f"baseline-measure: {message}", file=sys.stderr)
    raise SystemExit(1)


def sha256_file(path):
    digest = hashlib.sha256()
    with open(path, "rb") as handle:
        for chunk in iter(lambda: handle.read(64 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def finding_key(row):
    return "\x01".join([row["listing_id"], row["field"], row["matched_text"], row["mark"], row["serial"]])


def read_labelled(path):
    """The rows of a step-4 labelled TSV. Refuses a bad header, a bad column count, a bad stratum, source, risk level or verdict, and a duplicated finding."""
    text = Path(path).read_text(encoding="utf-8")
    lines = text.split("\n")
    if not lines or not lines[0]:
        fail(f"{path} is empty: no header row.")
    if lines[0].split("\t") != LABELLED_HEADER:
        fail(f"{path} has the wrong header: expected {' '.join(LABELLED_HEADER)}.")
    rows = []
    seen = set()
    for number, line in enumerate(lines[1:], start=2):
        if not line.strip():
            continue
        cells = line.split("\t")
        if len(cells) != len(LABELLED_HEADER):
            fail(f"{path} line {number} has {len(cells)} columns, expected {len(LABELLED_HEADER)}.")
        row = dict(zip(LABELLED_HEADER, cells))
        if row["stratum"] not in STRATA:
            fail(f"{path} line {number}: stratum '{row['stratum']}' is not one of {', '.join(STRATA)}.")
        if row["source"] not in SOURCES:
            fail(f"{path} line {number}: source '{row['source']}' is not CATALOG or WATCHLIST.")
        if row["risk_level"] not in RISK_LEVELS:
            fail(f"{path} line {number}: risk_level '{row['risk_level']}' is not HIGH, MEDIUM or LOW.")
        if row["verdict"] and row["verdict"] not in ("REAL_RISK", "HARMLESS", "UNSURE"):
            fail(f"{path} line {number}: verdict '{row['verdict']}' is not REAL_RISK, HARMLESS or UNSURE.")
        key = finding_key(row)
        if key in seen:
            fail(f"{path} line {number}: the same finding appears twice.")
        seen.add(key)
        rows.append(row)
    if not rows:
        fail(f"{path} holds no rows.")
    return rows


def read_findings(path):
    """The findings TSV, keyed by (finding, variant). Refuses a bad header, a bad level, and a duplicated (finding, variant)."""
    text = Path(path).read_text(encoding="utf-8")
    lines = text.split("\n")
    if not lines or not lines[0]:
        fail(f"{path} is empty: no header row.")
    if lines[0].split("\t") != FINDINGS_HEADER:
        fail(f"{path} has the wrong header: expected {' '.join(FINDINGS_HEADER)}.")
    findings = {}
    for number, line in enumerate(lines[1:], start=2):
        if not line.strip():
            continue
        cells = line.split("\t")
        if len(cells) != len(FINDINGS_HEADER):
            fail(f"{path} line {number} has {len(cells)} columns, expected {len(FINDINGS_HEADER)}.")
        row = dict(zip(FINDINGS_HEADER, cells))
        if row["level"] not in LEVELS:
            fail(f"{path} line {number}: level '{row['level']}' is not one of {', '.join(LEVELS)}.")
        if row["source"] not in SOURCES:
            fail(f"{path} line {number}: source '{row['source']}' is not CATALOG or WATCHLIST.")
        if not row["variant"]:
            fail(f"{path} line {number}: variant is empty.")
        if not row["ruleset_version"] or not row["catalog_version"]:
            fail(f"{path} line {number}: ruleset_version and catalog_version must both be set.")
        key = (finding_key(row), row["variant"])
        if key in findings:
            fail(f"{path} line {number}: the same finding and variant appears twice.")
        findings[key] = row
    if not findings:
        fail(f"{path} holds no rows.")
    return findings


def is_gate(row):
    """A gate row: a watchlist finding, or a famous brand / known enforced mark (step 5's definition; step 4 defined strata but no gate set)."""
    return row["source"] == "WATCHLIST" or row["stratum"] in GATE_STRATA


def caught(level):
    return RANK[level] >= RANK["MEDIUM"]


def variant_versions(findings, variant):
    """The single ruleset/catalog version a variant was measured with; a variant mixing versions is refused."""
    versions = {(row["ruleset_version"], row["catalog_version"]) for (key, name), row in findings.items() if name == variant}
    if len(versions) != 1:
        fail(f"variant '{variant}' mixes versions: {sorted(versions)} — one variant is one scan with one ruleset and one catalog.")
    return versions.pop()


def measure(labelled, findings, variant):
    """The metrics for one variant. A labelled row with no findings row for the variant is refused."""
    levels = {}
    for row in labelled:
        found = findings.get((finding_key(row), variant))
        if found is None:
            fail(f"no findings row for listing '{row['listing_id']}' under variant '{variant}': "
                 "write an explicit NONE row when the scanner found nothing.")
        levels[finding_key(row)] = found["level"]
    listings = sorted({row["listing_id"] for row in labelled})
    decided = [row for row in labelled if row["verdict"] in DECIDED]
    real = [row for row in decided if row["verdict"] == "REAL_RISK"]
    harmless = [row for row in decided if row["verdict"] == "HARMLESS"]
    gate = [row for row in real if is_gate(row)]
    by_listing = {}
    for row in labelled:
        by_listing.setdefault(row["listing_id"], []).append(row)
    listing_max = {listing: max((levels[finding_key(row)] for row in rows), key=RANK.get)
                   for listing, rows in by_listing.items()}
    harmless_listings = [listing for listing, rows in by_listing.items()
                         if rows and all(row["verdict"] == "HARMLESS" for row in rows if row["verdict"] in DECIDED)
                         and any(row["verdict"] == "HARMLESS" for row in rows)]
    harmless_flagged = [listing for listing in harmless_listings if caught(listing_max[listing])]
    high = [row for row in decided if levels[finding_key(row)] == "HIGH"]
    high_real = [row for row in high if row["verdict"] == "REAL_RISK"]
    level_counts = {level: sum(1 for row in labelled if levels[finding_key(row)] == level) for level in LEVELS}
    return {
        "listings": len(listings),
        "rows": len(labelled),
        "decided_rows": len(decided),
        "real_risk_rows": len(real),
        "harmless_rows": len(harmless),
        "unsure_rows": sum(1 for row in labelled if row["verdict"] == "UNSURE"),
        "unlabelled_rows": sum(1 for row in labelled if not row["verdict"]),
        "gate_rows": len(gate),
        "gate_caught": sum(1 for row in gate if caught(levels[finding_key(row)])),
        "gate_recall": round(sum(1 for row in gate if caught(levels[finding_key(row)])) / len(gate), 4) if gate else None,
        "real_caught": sum(1 for row in real if caught(levels[finding_key(row)])),
        "real_recall": round(sum(1 for row in real if caught(levels[finding_key(row)])) / len(real), 4) if real else None,
        "real_below_medium": sum(1 for row in real if RANK[levels[finding_key(row)]] < RANK["MEDIUM"]),
        "harmless_listings": len(harmless_listings),
        "harmless_high_medium_listings": len(harmless_flagged),
        "harmless_high_medium_share": round(len(harmless_flagged) / len(harmless_listings), 4) if harmless_listings else None,
        "harmless_high_medium_rows": sum(1 for row in harmless if caught(levels[finding_key(row)])),
        "high_rows": len(high),
        "high_precision": round(len(high_real) / len(high), 4) if high else None,
        "warnings_per_100_listings": round(100.0 * sum(1 for listing in listings if caught(listing_max[listing])) / len(listings), 4),
        "levels": level_counts,
    }


def check_split_manifest(manifest_path, labelled_path):
    """Which locked split the labelled file is, by SHA-256; a file matching neither split is refused."""
    manifest = json.loads(Path(manifest_path).read_text(encoding="utf-8"))
    if manifest.get("format") != "listing-guard/labelling-split/v1":
        fail(f"{manifest_path} is not a labelling split manifest (format {manifest.get('format')!r}).")
    digest = sha256_file(labelled_path)
    for split in ("test", "tuning"):
        if manifest.get(f"{split}_sha256") == digest:
            return {"split": split, "seed": manifest.get("seed"),
                    "test_rows": manifest.get("test_rows"), "tuning_rows": manifest.get("tuning_rows")}
    fail(f"{labelled_path} (SHA-256 {digest}) matches neither test.tsv nor tuning.tsv of {manifest_path}: "
         "measure the locked split, not a re-labelled copy.")


def fmt_ratio(part, whole):
    return "n/a" if whole == 0 else f"{part}/{whole} ({part / whole:.4f})"


def render_markdown(report):
    first, second = report["variants"]["first"], report["variants"]["second"]
    lines = ["# Trademark baseline measurement (PHASE-1 step 5)", ""]
    if report["synthetic"]:
        lines += ["**SYNTHETIC EXAMPLE — not a real measurement.** The inputs are the synthetic",
                  "set under `eval/listing/trademark/baseline-synthetic/` (invented marks, invented",
                  "listings, the invented catalog of `Fp1MeasureTest`). The numbers below describe",
                  "that set only. The real numbers are pending a real labelled file and a real",
                  "catalog run; do not quote them as measurements of the service.", ""]
    lines += [f"Mode: {report['mode']} — {first['name']} vs {second['name']}.",
              f"Labelled file: `{report['inputs']['labelled']['name']}` "
              f"(SHA-256 `{report['inputs']['labelled']['sha256']}`).",
              f"Findings file: `{report['inputs']['findings']['name']}` "
              f"(SHA-256 `{report['inputs']['findings']['sha256']}`)."]
    if report["split"] is None:
        lines += ["Split manifest: not supplied — a real run passes the locked split's "
                  "`split-manifest.json` so the report can say which split it measured."]
    else:
        lines += [f"Split: locked {report['split']['split']} split, seed {report['split']['seed']} "
                  f"({report['split']['test_rows']} test / {report['split']['tuning_rows']} tuning rows)."]
    lines += ["",
              f"First variant ({first['name']}): ruleset `{first['ruleset_version']}`, catalog `{first['catalog_version']}`.",
              f"Second variant ({second['name']}): ruleset `{second['ruleset_version']}`, catalog `{second['catalog_version']}`.",
              "",
              "| Metric | " + first["name"] + " | " + second["name"] + " | Change |",
              "| --- | --- | --- | --- |"]
    a, b = first["metrics"], second["metrics"]

    def row(label, text_a, text_b, change=""):
        lines.append(f"| {label} | {text_a} | {text_b} | {change} |")

    row("Listings", str(a["listings"]), str(b["listings"]))
    row("Rows (findings)", str(a["rows"]), str(b["rows"]))
    row("Decided rows (REAL_RISK / HARMLESS)", str(a["decided_rows"]), str(b["decided_rows"]))
    row("REAL_RISK rows", str(a["real_risk_rows"]), str(b["real_risk_rows"]))
    row("HARMLESS rows", str(a["harmless_rows"]), str(b["harmless_rows"]))
    row("UNSURE rows", str(a["unsure_rows"]), str(b["unsure_rows"]))
    row("Unlabelled rows", str(a["unlabelled_rows"]), str(b["unlabelled_rows"]))
    row("Gate recall (famous brands, watchlist, known enforced marks)",
        fmt_ratio(a["gate_caught"], a["gate_rows"]), fmt_ratio(b["gate_caught"], b["gate_rows"]),
        "" if a["gate_recall"] is None or b["gate_recall"] is None else f"{b['gate_recall'] - a['gate_recall']:+.4f}")
    row("Recall on all REAL_RISK rows",
        fmt_ratio(a["real_caught"], a["real_risk_rows"]), fmt_ratio(b["real_caught"], b["real_risk_rows"]),
        "" if a["real_recall"] is None or b["real_recall"] is None else f"{b['real_recall'] - a['real_recall']:+.4f}")
    row("REAL_RISK rows below MEDIUM", str(a["real_below_medium"]), str(b["real_below_medium"]),
        f"{b['real_below_medium'] - a['real_below_medium']:+d}")
    row("HARMLESS listings still HIGH or MEDIUM",
        fmt_ratio(a["harmless_high_medium_listings"], a["harmless_listings"]),
        fmt_ratio(b["harmless_high_medium_listings"], b["harmless_listings"]),
        "" if a["harmless_high_medium_share"] is None or b["harmless_high_medium_share"] is None
        else f"{b['harmless_high_medium_share'] - a['harmless_high_medium_share']:+.4f}")
    row("HARMLESS rows still HIGH or MEDIUM",
        f"{a['harmless_high_medium_rows']}/{a['harmless_rows']}", f"{b['harmless_high_medium_rows']}/{b['harmless_rows']}",
        f"{b['harmless_high_medium_rows'] - a['harmless_high_medium_rows']:+d}")
    row("Precision of HIGH",
        "n/a" if a["high_precision"] is None else f"{a['high_precision']:.4f} ({a['high_rows']} HIGH)",
        "n/a" if b["high_precision"] is None else f"{b['high_precision']:.4f} ({b['high_rows']} HIGH)",
        "" if a["high_precision"] is None or b["high_precision"] is None else f"{b['high_precision'] - a['high_precision']:+.4f}")
    row("Warnings per 100 listings",
        f"{a['warnings_per_100_listings']:.2f}", f"{b['warnings_per_100_listings']:.2f}",
        f"{b['warnings_per_100_listings'] - a['warnings_per_100_listings']:+.2f}")
    row("Levels HIGH / MEDIUM / LOW / INFO / NONE",
        " / ".join(str(a["levels"][level]) for level in LEVELS),
        " / ".join(str(b["levels"][level]) for level in LEVELS))
    lines += ["",
              "## Reading this report",
              "",
              "* **Gate recall** is over the gate set defined in `scripts/baseline-measure.py`: "
              "watchlist findings plus `KNOWN_BRAND` / `CLAIMED` strata (famous brands and known "
              "enforced marks). ADR-092 §7 gate 1 needs 100% here and gate 3 needs zero REAL_RISK "
              "rows below MEDIUM — for the scorer, and for this baseline as the bar it must not "
              "fall below.",
              "* **Recall is conditional on the finding existing.** A row exists only where the "
              "scanner found something, so a REAL_RISK listing the scanner misses entirely never "
              "appears in the labelled file. Total misses are caught by `ListingEvalGateTest` / "
              "`eval/listing/baseline.json`, not here.",
              "* **Warnings per 100 is per 100 labelled listings** (listings with findings), not "
              "per 100 workspace listings.",
              "* **A HIGH finding is not a legal conclusion**; precision of HIGH counts how often "
              "a HIGH finding is a labelled real risk, nothing more.",
              ""]
    return "\n".join(lines)


def render_json(report):
    return json.dumps(report, indent=2, sort_keys=True) + "\n"


def run(labelled_path, findings_path, out_dir, mode, split_manifest_path, synthetic):
    variants = BASELINE_VARIANTS if mode == "baseline" else SHADOW_VARIANTS
    labelled = read_labelled(labelled_path)
    findings = read_findings(findings_path)
    found = sorted({row["variant"] for row in findings.values()})
    if found != sorted(variants):
        fail(f"mode '{mode}' needs exactly the variants {', '.join(variants)}; the findings file has {', '.join(found)}.")
    split = check_split_manifest(split_manifest_path, labelled_path) if split_manifest_path else None
    entries = []
    for name in variants:
        ruleset_version, catalog_version = variant_versions(findings, name)
        entries.append({"name": name, "ruleset_version": ruleset_version, "catalog_version": catalog_version,
                        "metrics": measure(labelled, findings, name)})
    report = {
        "format": FORMAT,
        "mode": mode,
        "synthetic": synthetic,
        "inputs": {
            "labelled": {"name": Path(labelled_path).name, "sha256": sha256_file(labelled_path)},
            "findings": {"name": Path(findings_path).name, "sha256": sha256_file(findings_path)},
        },
        "split": split,
        "variants": {"first": entries[0], "second": entries[1]},
    }
    out = Path(out_dir)
    out.mkdir(parents=True, exist_ok=True)
    (out / "baseline.md").write_text(render_markdown(report), encoding="utf-8")
    (out / "baseline.json").write_text(render_json(report), encoding="utf-8")
    a, b = entries[0]["metrics"], entries[1]["metrics"]
    print(f"baseline-measure: {a['rows']} rows, {a['listings']} listings; "
          f"gate recall {a['gate_caught']}/{a['gate_rows']} -> {b['gate_caught']}/{b['gate_rows']}; "
          f"real recall {a['real_caught']}/{a['real_risk_rows']} -> {b['real_caught']}/{b['real_risk_rows']}; "
          f"HARMLESS still HIGH/MEDIUM {a['harmless_high_medium_listings']}/{a['harmless_listings']} -> "
          f"{b['harmless_high_medium_listings']}/{b['harmless_listings']}; "
          f"warnings per 100 {a['warnings_per_100_listings']:.2f} -> {b['warnings_per_100_listings']:.2f}; "
          f"report in {out}.")
    return 0


def self_test():
    """Hand-computed metrics for both modes, determinism, the split-manifest check, and refused inputs."""
    def labelled_row(listing, verdict, source="CATALOG", stratum="ORDINARY", field="title"):
        cells = {"listing_id": listing, "sku": f"SKU-{listing}", "marketplace": "AMAZON", "field": field,
                 "matched_text": f"{listing} tee", "mark": "Zorvex", "serial": "-", "source": source,
                 "risk_level": "HIGH", "ruleset_version": "trademark-risk-2026-11b", "catalog_version": "invented",
                 "stratum": stratum, "verdict": verdict, "labeler": "tester", "note": ""}
        return "\t".join(cells[column] for column in LABELLED_HEADER)

    def findings_row(listing, variant, level, field="title"):
        cells = {"listing_id": listing, "field": field, "matched_text": f"{listing} tee", "mark": "Zorvex",
                 "serial": "-", "source": "CATALOG", "variant": variant, "level": level,
                 "ruleset_version": "trademark-risk-2026-11b" if variant == "noise-off" else "trademark-risk-2026-12c",
                 "catalog_version": "invented"}
        return "\t".join(cells[column] for column in FINDINGS_HEADER)

    def write(path, header, rows):
        Path(path).write_text("\n".join(["\t".join(header)] + rows) + "\n", encoding="utf-8")

    with tempfile.TemporaryDirectory() as tmp:
        tmp = Path(tmp)
        # Baseline mode, hand-computed: 7 listings, 3 REAL_RISK (1 gate), 2 HARMLESS, 1 UNSURE, 1 unlabelled.
        labelled = [
            labelled_row("L1", "REAL_RISK", source="WATCHLIST", stratum="KNOWN_BRAND"),
            labelled_row("L2", "REAL_RISK"),
            labelled_row("L3", "REAL_RISK"),
            labelled_row("L4", "HARMLESS"),
            labelled_row("L5", "HARMLESS"),
            labelled_row("L6", "UNSURE"),
            labelled_row("L7", ""),
        ]
        findings = []
        for listing, off, on in [("L1", "HIGH", "HIGH"), ("L2", "HIGH", "MEDIUM"), ("L3", "HIGH", "INFO"),
                                 ("L4", "HIGH", "INFO"), ("L5", "MEDIUM", "MEDIUM"), ("L6", "HIGH", "HIGH"),
                                 ("L7", "MEDIUM", "NONE")]:
            findings.append(findings_row(listing, "noise-off", off))
            findings.append(findings_row(listing, "noise-on", on))
        write(tmp / "labelled.tsv", LABELLED_HEADER, labelled)
        write(tmp / "findings.tsv", FINDINGS_HEADER, findings)
        assert run(tmp / "labelled.tsv", tmp / "findings.tsv", tmp / "out", "baseline", None, False) == 0
        report = json.loads((tmp / "out" / "baseline.json").read_text())
        off, on = report["variants"]["first"]["metrics"], report["variants"]["second"]["metrics"]
        assert (off["listings"], off["rows"], off["decided_rows"]) == (7, 7, 5), off
        assert (off["gate_rows"], off["gate_caught"], off["gate_recall"]) == (1, 1, 1.0), off
        assert (on["gate_rows"], on["gate_caught"], on["gate_recall"]) == (1, 1, 1.0), on
        assert (off["real_caught"], off["real_recall"]) == (3, 1.0), off
        assert (on["real_caught"], on["real_recall"]) == (2, round(2 / 3, 4)), on
        assert (off["real_below_medium"], on["real_below_medium"]) == (0, 1), (off, on)
        assert (off["harmless_high_medium_listings"], off["harmless_high_medium_share"]) == (2, 1.0), off
        assert (on["harmless_high_medium_listings"], on["harmless_high_medium_share"]) == (1, 0.5), on
        assert off["high_precision"] == 0.75 and on["high_precision"] == 1.0, (off, on)
        assert (off["warnings_per_100_listings"], on["warnings_per_100_listings"]) == (100.0, round(400 / 7, 4)), (off, on)
        assert off["levels"] == {"HIGH": 5, "MEDIUM": 2, "LOW": 0, "INFO": 0, "NONE": 0}, off
        assert on["levels"] == {"HIGH": 2, "MEDIUM": 2, "LOW": 0, "INFO": 2, "NONE": 1}, on
        assert "SYNTHETIC EXAMPLE" not in (tmp / "out" / "baseline.md").read_text()
        # Determinism: the same inputs write the same files.
        assert run(tmp / "labelled.tsv", tmp / "findings.tsv", tmp / "out2", "baseline", None, False) == 0
        assert (tmp / "out2" / "baseline.md").read_bytes() == (tmp / "out" / "baseline.md").read_bytes()
        assert (tmp / "out2" / "baseline.json").read_bytes() == (tmp / "out" / "baseline.json").read_bytes()
        # Split manifest: accepted when the labelled file is the test split, refused otherwise.
        manifest = {"format": "listing-guard/labelling-split/v1", "seed": 20261208,
                    "test_rows": 7, "tuning_rows": 0,
                    "test_sha256": sha256_file(tmp / "labelled.tsv"), "tuning_sha256": "0" * 64}
        (tmp / "split-manifest.json").write_text(json.dumps(manifest), encoding="utf-8")
        assert run(tmp / "labelled.tsv", tmp / "findings.tsv", tmp / "out3", "baseline",
                   tmp / "split-manifest.json", False) == 0
        assert json.loads((tmp / "out3" / "baseline.json").read_text())["split"]["split"] == "test"
        (tmp / "split-manifest.json").write_text(json.dumps({**manifest, "test_sha256": "1" * 64}), encoding="utf-8")
        try:
            run(tmp / "labelled.tsv", tmp / "findings.tsv", tmp / "out4", "baseline", tmp / "split-manifest.json", False)
        except SystemExit as exit:
            assert exit.code == 1
        else:
            raise AssertionError("a labelled file matching neither split was accepted")
        # Shadow mode: the same metrics under the baseline/shadow variant names.
        shadow_findings = [findings_row("L1", "baseline", "HIGH"), findings_row("L1", "shadow", "MEDIUM"),
                           findings_row("L2", "baseline", "HIGH"), findings_row("L2", "shadow", "LOW")]
        write(tmp / "shadow-findings.tsv", FINDINGS_HEADER, shadow_findings)
        write(tmp / "shadow-labelled.tsv", LABELLED_HEADER, labelled[:2])
        assert run(tmp / "shadow-labelled.tsv", tmp / "shadow-findings.tsv", tmp / "shadow-out",
                   "shadow", None, False) == 0
        shadow = json.loads((tmp / "shadow-out" / "baseline.json").read_text())
        base, shad = shadow["variants"]["first"]["metrics"], shadow["variants"]["second"]["metrics"]
        assert (base["real_caught"], base["real_recall"]) == (2, 1.0), base
        assert (shad["real_caught"], shad["real_recall"]) == (1, 0.5), shad
        assert shad["real_below_medium"] == 1
        # Refused inputs: a missing findings row, a wrong variant set, a bad level.
        write(tmp / "short-findings.tsv", FINDINGS_HEADER, findings[:-1])
        for bad_path, mode in [(tmp / "short-findings.tsv", "baseline"), (tmp / "shadow-findings.tsv", "baseline")]:
            try:
                run(tmp / "labelled.tsv", bad_path, tmp / "bad-out", mode, None, False)
            except SystemExit as exit:
                assert exit.code == 1
            else:
                raise AssertionError(f"{bad_path} in mode {mode} was accepted")
        write(tmp / "bad-level.tsv", FINDINGS_HEADER,
              [findings_row("L1", "noise-off", "CRITICAL"), findings_row("L1", "noise-on", "HIGH")])
        try:
            run(tmp / "labelled.tsv", tmp / "bad-level.tsv", tmp / "bad-out", "baseline", None, False)
        except SystemExit as exit:
            assert exit.code == 1
        else:
            raise AssertionError("a bad level was accepted")
    print("baseline-measure self-test: all checks passed.")
    return 0


def main(argv=None):
    parser = argparse.ArgumentParser(description="Baseline measurement for the trademark risk scorer (PHASE-1 step 5).")
    parser.add_argument("--labelled", help="the step-4 labelled TSV (with verdicts)")
    parser.add_argument("--findings", help="the findings TSV: one row per (finding, variant)")
    parser.add_argument("--out", help="the output directory for baseline.md and baseline.json")
    parser.add_argument("--mode", choices=("baseline", "shadow"), default="baseline",
                        help="baseline: noise-off vs noise-on (default); shadow: baseline vs shadow (step 6)")
    parser.add_argument("--split-manifest", help="the locked split's split-manifest.json for the labelled file")
    parser.add_argument("--synthetic", action="store_true",
                        help="mark the report as a synthetic example, not a real measurement")
    parser.add_argument("--self-test", action="store_true", help="run the built-in checks and exit")
    args = parser.parse_args(argv)
    if args.self_test:
        return self_test()
    if not args.labelled or not args.findings or not args.out:
        parser.error("--labelled, --findings and --out are required (or --self-test).")
    return run(args.labelled, args.findings, args.out, args.mode, args.split_manifest, args.synthetic)


if __name__ == "__main__":
    raise SystemExit(main())
