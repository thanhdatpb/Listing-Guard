# Baseline measurement for the trademark risk scorer

Measures the current trademark ruleset — with noise reduction OFF and ON — against
a labelled set, so step 6 can tell whether the risk scorer ([ADR-092](adr/ADR-092-trademark-risk-scorer-and-enriched-catalog.md)
§7) beats it without losing real risk (PHASE-1 step 5). The script is
[`scripts/baseline-measure.py`](../scripts/baseline-measure.py); it reads a labelled
TSV and the scanner's findings for those rows and writes an aggregate-only report.
It never scans anything itself and needs no deployment, database or catalog: it runs
end-to-end on the synthetic example committed with it.

> **The real numbers are pending.** No real labelled file exists in this environment
> and the real catalog is not here, so the committed report is a synthetic example
> only (see §5). Nothing in this step presents synthetic numbers as measurements of
> the service.

## 1. The two variants

Noise reduction is a ruleset choice, not a per-finding switch
([`TrademarkRulesets`](../api/src/main/java/com/thanhdatpb/listingguard/api/trademark/TrademarkRulesets.java)):

| Variant | Ruleset served | When |
| --- | --- | --- |
| `noise-off` | `trademark-risk-2026-11b` (shipped) | `listing-guard.trademark.noise-reduction.enabled` is false (the default) |
| `noise-on` | `trademark-risk-2026-12c` (12b noise reduction plus the FP-1 product-type-word demotion; the flag serves `12e` since ADR-114, which this baseline does not cover) | The flag is true and the word list it names is loaded |

Both variants scan the same listings against the same catalog. Only the ruleset
(and therefore the levels) differs. No migration, no new ruleset, no
`analysisVersion` change in this step: the measurement reads what the service
already serves.

## 2. What a real run needs (inputs)

1. **A labelled TSV in the step-4 format** — one row per trademark finding, with a
   `verdict` per row (`REAL_RISK` / `HARMLESS` / `UNSURE`). The format is defined
   by `LabellingTsv` on the step-4 branch (`feature/labelling-kit`, PR not yet
   open): 15 columns, tab-separated, UTF-8, `-` for a missing mark or serial.
   The labelled file holds matched listing text, so it is **never committed** and
   never pasted into a PR or a chat; it lives in the operator's directory.
2. **The locked split it came from** — `test.tsv` (30%) or `tuning.tsv` (70%) plus
   `split-manifest.json` from `scripts/labelling-kappa-split.py` (also on the
   step-4 branch). The baseline is measured on the **test split**; the tuning
   split is what steps 4–5 calibrate weights and thresholds with. Pass the
   manifest with `--split-manifest`: the script checks the labelled file's
   SHA-256 against it and refuses a file that matches neither split.
3. **A findings TSV** with the scanner's levels for those same rows under both
   variants — one row per (finding, variant):
   `listing_id`, `field`, `matched_text`, `mark`, `serial`, `source`, `variant`,
   `level`, `ruleset_version`, `catalog_version`. `variant` is `noise-off` /
   `noise-on`; `level` is `HIGH` / `MEDIUM` / `LOW` / `INFO` / `NONE`. The join
   key is the finding (`listing_id`, `field`, `matched_text`, `mark`, `serial`),
   the same key the kappa script joins on. A row the scanner found nothing for
   under a variant is written explicitly with level `NONE`: a labelled row with
   no findings row for a variant is refused, because a silent miss would read
   as a recall of zero for that row. One variant is one scan with one ruleset
   and one catalog: a variant mixing versions is refused.
4. **How the findings file is produced** (operator procedure, outside the
   repository): re-scan the same listings twice with the served catalog — once
   with the flag off (11b) and once with it on (12c) — and assemble one findings
   row per finding per variant. The labelling export already records the served
   ruleset and catalog version per row, so a later reader can tell what the rows
   were measured against; the report records the versions from the findings
   file. The script does not depend on the step-3 tables (`tm_text_stats`,
   `tm_disclaimer`, `tm_owner`, `tm_goods`, `tm_mark`): they are not on `main`
   yet, and the measurement works on the existing matcher outputs.

## 3. Metrics

Per variant, with `caught` meaning HIGH or MEDIUM (ADR-088 §1/§5). All of them
are in the report; the script's docstring is the exact definition.

| Metric | Definition |
| --- | --- |
| Gate recall | Caught REAL_RISK rows in the **gate set** / all REAL_RISK rows in the gate set |
| Recall on all REAL_RISK rows | Caught REAL_RISK rows / all REAL_RISK rows |
| REAL_RISK rows below MEDIUM | REAL_RISK rows at LOW, INFO or NONE (ADR-092 §7 gate 3 allows none) |
| HARMLESS listings still HIGH or MEDIUM | HARMLESS listings (every decided row HARMLESS) whose highest level is HIGH or MEDIUM, as a share of all HARMLESS listings; the per-row count is reported alongside |
| Precision of HIGH | REAL_RISK rows among HIGH findings with a decided verdict / all HIGH findings with a decided verdict |
| Warnings per 100 listings | Listings whose highest level is HIGH or MEDIUM, per 100 listings in the labelled file |
| Level distribution | Count of rows at HIGH / MEDIUM / LOW / INFO / NONE |

**The gate set is defined here**, because step 4 defined strata but no gate set:
a row is in the gate set when it is a famous brand, on the watchlist, or a known
enforced mark — `source` is `WATCHLIST`, or `stratum` is `KNOWN_BRAND` or
`CLAIMED`. (`KNOWN_BRAND` is a finding in the `brand` / `shop_name` field or a
HIGH finding with no lowering adjustment; `CLAIMED` is a recorded IP complaint;
see the labelling kit §2.) Tran confirms this definition when the real baseline
is measured: if the gate set should be narrower or wider, it changes here and
the baseline is re-measured, not silently redefined.

**Two limits, stated in every report:**

- **Recall is conditional on the finding existing.** A row exists only where the
  scanner found something, so a REAL_RISK listing the scanner misses entirely
  never appears in the labelled file. Total misses are caught by
  `ListingEvalGateTest` / `eval/listing/baseline.json`, not here: its cases
  include the no-finding outcome (`fp1.tsv` case `risk-spaced` is the standing
  example — spaced letters are not caught at all).
- **Warnings per 100 is per 100 labelled listings** (listings with findings),
  not per 100 workspace listings: the export writes no row for a listing with
  no finding.

UNSURE rows and unlabelled rows are excluded from the verdict metrics and
counted separately. A HIGH finding is not a legal conclusion; precision of HIGH
counts how often a HIGH finding is a labelled real risk, nothing more.

## 4. Running it

```bash
python3 scripts/baseline-measure.py --labelled <labelled.tsv> --findings <findings.tsv> \
  --out <directory> [--split-manifest <split-manifest.json>] [--synthetic]
python3 scripts/baseline-measure.py --self-test   # the built-in checks: hand-computed metrics, determinism, the split check, refused inputs
```

`--out` holds `baseline.md` and `baseline.json` (the same numbers in both). The
report holds aggregate numbers only — no listing text, no matched text, no marks,
no per-row tables — plus the SHA-256 of both input files and the ruleset/catalog
version of each variant, so a later reader can tell exactly what was measured.
It has no timestamp, so the same inputs write byte-identical files; the
regeneration check is running the command twice and diffing.

### Shadow mode (for step 6)

Step 6 reuses this script unchanged to compare the scorer's proposed levels
against the levels the listing shows today. The findings file keeps the same
shape, with variants `baseline` (the level the listing shows) and `shadow` (the
scorer's proposed level, from the shadow evidence of the same scan):

```bash
python3 scripts/baseline-measure.py --labelled <labelled.tsv> --findings <findings.tsv> \
  --out <directory> --mode shadow [--split-manifest <split-manifest.json>]
```

In shadow mode the metrics are the same, read as "what the scorer would do":
gate recall of the proposed levels, HARMLESS listings still HIGH/MEDIUM under
the proposal, precision of proposed HIGH, warnings per 100 under the proposal,
and the change columns against the baseline variant. The release gate of
ADR-092 §7 (100% gate recall, at least 50% fewer HARMLESS listings at
HIGH/MEDIUM than this baseline on the locked test split, no REAL_RISK row below
MEDIUM) is read off the shadow report.

## 5. The synthetic example

`eval/listing/trademark/baseline-synthetic/` holds the example end to end:

- `labelled.tsv` — the 28 `fp1.tsv` cases as step-4 labelled rows (25 rows: the
  three cases the scanner never finds — `risk-spaced`, `safe-short-moment`,
  `safe-short-muggy` — have no finding and therefore no row).
- `findings.tsv` — the scanner's levels for those rows under `noise-off` (11b)
  and `noise-on` (12c), produced by the real scanner, not by hand:
  [`BaselineSyntheticFindingsTest`](../trademark-scanner/src/test/java/com/thanhdatpb/listingguard/trademark/BaselineSyntheticFindingsTest.java)
  scans each case under both rulesets with the invented catalog and word list
  of `Fp1MeasureTest` and writes both files to `trademark-scanner/target/`.
  It asserts the 12c levels still match the `expected` column of `fp1.tsv`,
  so the fixture cannot drift from the scanner silently. Refresh it with
  `./mvnw -B -pl trademark-scanner -am test -Dtest='BaselineSyntheticFindingsTest'`
  (or the JUnit console workaround while Maven Central is blocked — see the PR
  body) and copy the two files back.
- `baseline.md` / `baseline.json` — the example report, generated with
  `--synthetic` and marked as such on its first line. Regenerate it with:
  `python3 scripts/baseline-measure.py --labelled eval/listing/trademark/baseline-synthetic/labelled.tsv --findings eval/listing/trademark/baseline-synthetic/findings.tsv --out eval/listing/trademark/baseline-synthetic --synthetic`
  (a clean `git status` afterwards means byte-identical).

Headline numbers of the example (**synthetic — not real measurements**):

| Metric | noise-off (11b) | noise-on (12c) |
| --- | --- | --- |
| Gate recall | 10/10 (1.0000) | 10/10 (1.0000) |
| Recall on all REAL_RISK rows | 12/12 (1.0000) | 12/12 (1.0000) |
| REAL_RISK rows below MEDIUM | 0 | 0 |
| HARMLESS listings still HIGH or MEDIUM | 13/13 (1.0000) | 8/13 (0.6154) |
| Precision of HIGH | 0.4348 (23 HIGH) | 0.7692 (13 HIGH) |
| Warnings per 100 listings | 100.00 | 80.00 |

Read them as a check that the script works, not as a result: 25 invented
listings, one finding each, no UNSURE rows, and the "real risk" recall of 12/12
hides the thirteenth real-risk case (`risk-spaced`), which has no row at all
(§3, first limit). The drop in HARMLESS listings still HIGH/MEDIUM (13 → 8)
is the FP-1 effect already measured by `Fp1MeasureTest` (harmless still HIGH
10 → 3 on the full 28 cases) — the baseline counts HIGH **or** MEDIUM, so its 8
is those 3 HIGH plus the 5 harmless cases demoted to MEDIUM. The baseline
re-states FP-1 in the step-5 metric shape; it does not re-prove it.

## 6. What is still pending

- The real labelled file (step-4 kit, two labelers, locked test split) and the
  real catalog run: until then there is no real baseline, and step 6 has
  nothing to gate on.
- Tran's confirmation of the gate-set definition (§3).
- The step-4 branch (`feature/labelling-kit`) merging, so the format and the
  kappa/split script this step builds on are on `main` too.
