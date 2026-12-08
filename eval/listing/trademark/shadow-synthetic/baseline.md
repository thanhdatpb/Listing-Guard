# Trademark baseline measurement (PHASE-1 step 5)

**SYNTHETIC EXAMPLE — not a real measurement.** The inputs are the synthetic
set under `eval/listing/trademark/baseline-synthetic/` (invented marks, invented
listings, the invented catalog of `Fp1MeasureTest`). The numbers below describe
that set only. The real numbers are pending a real labelled file and a real
catalog run; do not quote them as measurements of the service.

Mode: shadow — baseline vs shadow.
Labelled file: `labelled.tsv` (SHA-256 `93247e26656d82d0799164f401e715f33cbd18c3675f2b7adb63a7deb85f5145`).
Findings file: `findings.tsv` (SHA-256 `c1326f4d4ce49d903c721e7eafd2a8e4b9a6357e061be7f90966ab98483eb469`).
Split manifest: not supplied — a real run passes the locked split's `split-manifest.json` so the report can say which split it measured.

First variant (baseline): ruleset `trademark-risk-2026-12c`, catalog `invented`.
Second variant (shadow): ruleset `trademark-risk-2026-12d`, catalog `invented`.

| Metric | baseline | shadow | Change |
| --- | --- | --- | --- |
| Listings | 23 | 23 |  |
| Rows (findings) | 23 | 23 |  |
| Decided rows (REAL_RISK / HARMLESS) | 23 | 23 |  |
| REAL_RISK rows | 12 | 12 |  |
| HARMLESS rows | 11 | 11 |  |
| UNSURE rows | 0 | 0 |  |
| Unlabelled rows | 0 | 0 |  |
| Gate recall (famous brands, watchlist, known enforced marks) | 10/10 (1.0000) | 10/10 (1.0000) | +0.0000 |
| Recall on all REAL_RISK rows | 12/12 (1.0000) | 12/12 (1.0000) | +0.0000 |
| REAL_RISK rows below MEDIUM | 0 | 0 | +0 |
| HARMLESS listings still HIGH or MEDIUM | 8/11 (0.7273) | 3/11 (0.2727) | -0.4546 |
| HARMLESS rows still HIGH or MEDIUM | 8/11 | 3/11 | -5 |
| Precision of HIGH | 0.7692 (13 HIGH) | 0.7692 (13 HIGH) | +0.0000 |
| Warnings per 100 listings | 86.96 | 65.22 | -21.74 |
| Levels HIGH / MEDIUM / LOW / INFO / NONE | 13 / 7 / 0 / 3 / 0 | 13 / 2 / 0 / 8 / 0 |  |

## Reading this report

* **Gate recall** is over the gate set defined in `scripts/baseline-measure.py`: watchlist findings plus `KNOWN_BRAND` / `CLAIMED` strata (famous brands and known enforced marks). ADR-092 §7 gate 1 needs 100% here and gate 3 needs zero REAL_RISK rows below MEDIUM — for the scorer, and for this baseline as the bar it must not fall below.
* **Recall is conditional on the finding existing.** A row exists only where the scanner found something, so a REAL_RISK listing the scanner misses entirely never appears in the labelled file. Total misses are caught by `ListingEvalGateTest` / `eval/listing/baseline.json`, not here.
* **Warnings per 100 is per 100 labelled listings** (listings with findings), not per 100 workspace listings.
* **A HIGH finding is not a legal conclusion**; precision of HIGH counts how often a HIGH finding is a labelled real risk, nothing more.
