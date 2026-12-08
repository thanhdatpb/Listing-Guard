# Trademark baseline measurement (PHASE-1 step 5)

**SYNTHETIC EXAMPLE — not a real measurement.** The inputs are the synthetic
set under `eval/listing/trademark/baseline-synthetic/` (invented marks, invented
listings, the invented catalog of `Fp1MeasureTest`). The numbers below describe
that set only. The real numbers are pending a real labelled file and a real
catalog run; do not quote them as measurements of the service.

Mode: baseline — noise-off vs noise-on.
Labelled file: `labelled.tsv` (SHA-256 `c83e2da52feb6e02ed45706f138bff4b5577c670ea11ffdf6bfe6ce8a4dce4a1`).
Findings file: `findings.tsv` (SHA-256 `726f79effd5d5205ffa3d34d75b460ad91098516a74f6f2c8ad443eca94e83e5`).
Split manifest: not supplied — a real run passes the locked split's `split-manifest.json` so the report can say which split it measured.

First variant (noise-off): ruleset `trademark-risk-2026-11b`, catalog `invented`.
Second variant (noise-on): ruleset `trademark-risk-2026-12c`, catalog `invented`.

| Metric | noise-off | noise-on | Change |
| --- | --- | --- | --- |
| Listings | 25 | 25 |  |
| Rows (findings) | 25 | 25 |  |
| Decided rows (REAL_RISK / HARMLESS) | 25 | 25 |  |
| REAL_RISK rows | 12 | 12 |  |
| HARMLESS rows | 13 | 13 |  |
| UNSURE rows | 0 | 0 |  |
| Unlabelled rows | 0 | 0 |  |
| Gate recall (famous brands, watchlist, known enforced marks) | 10/10 (1.0000) | 10/10 (1.0000) | +0.0000 |
| Recall on all REAL_RISK rows | 12/12 (1.0000) | 12/12 (1.0000) | +0.0000 |
| REAL_RISK rows below MEDIUM | 0 | 0 | +0 |
| HARMLESS listings still HIGH or MEDIUM | 13/13 (1.0000) | 8/13 (0.6154) | -0.3846 |
| HARMLESS rows still HIGH or MEDIUM | 13/13 | 8/13 | -5 |
| Precision of HIGH | 0.4348 (23 HIGH) | 0.7692 (13 HIGH) | +0.3344 |
| Warnings per 100 listings | 100.00 | 80.00 | -20.00 |
| Levels HIGH / MEDIUM / LOW / INFO / NONE | 23 / 2 / 0 / 0 / 0 | 13 / 7 / 0 / 3 / 2 |  |

## Reading this report

* **Gate recall** is over the gate set defined in `scripts/baseline-measure.py`: watchlist findings plus `KNOWN_BRAND` / `CLAIMED` strata (famous brands and known enforced marks). ADR-092 §7 gate 1 needs 100% here and gate 3 needs zero REAL_RISK rows below MEDIUM — for the scorer, and for this baseline as the bar it must not fall below.
* **Recall is conditional on the finding existing.** A row exists only where the scanner found something, so a REAL_RISK listing the scanner misses entirely never appears in the labelled file. Total misses are caught by `ListingEvalGateTest` / `eval/listing/baseline.json`, not here.
* **Warnings per 100 is per 100 labelled listings** (listings with findings), not per 100 workspace listings.
* **A HIGH finding is not a legal conclusion**; precision of HIGH counts how often a HIGH finding is a labelled real risk, nothing more.
