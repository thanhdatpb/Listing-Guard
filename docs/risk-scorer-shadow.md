# Risk scorer v0 in shadow mode (PHASE-1 step 6)

The trademark risk scorer ([ADR-092](adr/ADR-092-trademark-risk-scorer-and-enriched-catalog.md)) replaces
"exact match is HIGH" with a measured, explainable score — but v0 only watches. It computes a 0–100 score for
every catalog finding, records the score, the level the score proposes and the three features that contributed
the most in the finding's evidence, and never changes the reported level. Nothing the seller sees changes
while the flag is off, and nothing changes while it is on either, except the extra evidence.

> **The numbers in this document are synthetic.** The weights are hand-set starting values, not a measured
> result, and the measurement below is on the synthetic `fp1.tsv` set with an invented catalog. The real
> numbers are pending a real labelled file and a real catalog run; do not quote them as measurements of the
> service. The release gate for leaving shadow mode is ADR-092 §7, measured on the locked test split of
> step 4 — not on this set.

## Turning it on

The flag is `listing-guard.trademark.risk-scorer.enabled` (off by default;
`LISTING_GUARD_TRADEMARK_RISK_SCORER_ENABLED` in the environment). On, the ruleset
`trademark-risk-2026-12d` is served instead of the configured ruleset (or of the noise-reduction ruleset:
12d is 12c plus the scorer section, so the noise behaviour is the same). 12d carries the
`noise_reduction` section, so turning the scorer on needs the common-word list loaded first, exactly like
noise reduction — without it the application does not start ("never by halves", ADR-082).

On, the fingerprint gains a `risk_scorer_version=risk-scorer-0` line, so cached results are missed once and
the background audit re-runs the affected listings (the served ruleset version changes from 11b/12c to 12d,
which already moves the audit context). Off, the fingerprint is byte-identical to before step 6: no score is
computed, no evidence field is set, no cache is missed.

There is no switch for the proposed level. v0 has none on purpose: turning a proposal into the reported
level is a later step, after the ADR-092 §7 gate passes on the locked test split.

## How the score is built

Weights and bands live in the `risk_scorer` section of `trademark-risk-2026-12d` (a copy of 12c; no
published ruleset was edited). Every weight is `source: unverified`. The highest achievable score is
exactly 100. Bands: score ≥ 70 HIGH, 40–69 MEDIUM, 10–39 LOW, below 10 INFO. The proposed level is
`min(level the ruleset assigns, band level)` — v0 only lowers, never raises — and the hard floors win over
the proposal: a watchlist finding is never scored (it stays HIGH) and `brand` / `shop_name` is never lowered
(the score is still computed, so the shadow evidence shows what it would have proposed).

| Feature | Source on `main` today | Points |
| --- | --- | --- |
| Live serials of the normalized text (`same_mark_count`): 1 / 2–5 / 6–20 / over 20 | `DistinctivenessSignals` | 20 / 10 / 5 / 0 |
| Distinct owners (`owner_count_same_mark`): 1 / 2 / 3–5 / over 5 | `DistinctivenessSignals` | 20 / 10 / 5 / 0 |
| Dictionary word (`dictionary_word`): not a word / a word | `DistinctivenessSignals` | 10 / 0 |
| Mark kind: standard character / words with design / other | `DistinctivenessSignals` | 5 / 2 / 0 |
| Status: REGISTERED / PENDING | `CatalogMark.status` | 5 / 2 |
| Field: title / brand or shop name / other | the match | 5 / 5 / 2 |
| Match starts the title (`title_start`) | the match | 10 |
| Match is all caps (`all_caps`) | the match | 5 |
| Multi-word mark (`multi_word`) | the mark | 5 |
| Not next to a product or descriptive word (`not_next_to_product_word`) | the match + the loaded common-word list | 5 |
| "Inspired by / style / dupe" pattern (`inspired_style_dupe`) | the match | 5 |
| Nice-class overlap with the listing's product type (`goods_overlap`) | the mark + the listing's classes | 5 |

A feature with no data contributes 0 and is listed in `riskMissingFeatures` in evidence; missing data never
raises the risk. The owner-based tier (ADR-046/054) is deliberately not a feature: it would double-count the
serial and owner counts already in the score (ADR-092 §1.1). A match inside an FP-1b safe context never
reaches the scorer: the matcher already skips it, so there is no finding to score.

## The step-3 data bundle (not on `main` yet)

The `tm_*` tables of step 3 (`tm_text_stats`, `tm_disclaimer`, `tm_owner`, `tm_goods`, `tm_mark`) are not on
`main` — the step-3 branch (`feature/catalog-enrichment`) builds them, but its PR is not open, and no step-3
code was copied into this step. The scorer reads what `main` has today (above) and takes the bundle through
the optional, null-safe lookup `EnrichedMarkSignals.EnrichedSignalsLookup` (`trademark-scanner`): a non-null
signal overrides the matching distinctiveness value for that feature, a null field falls back to it, and a
null lookup (today) leaves every bundle-only feature neutral. When the bundle merges, its loader implements
that lookup and the API passes it to the scorer; no scorer code changes.

Three bundle-only features are carried by `EnrichedMarkSignals` but not scored in v0 — word frequency rank,
disclaimed word, Supplemental Register — because no data source for them exists on `main` yet and they stay
neutral until steps 4–5 calibrate weights for them. They are neutral by design, not by default, and the
scorer never fakes a value for them.

## What the evidence carries

For a scored catalog finding, `Evidence` gains four optional fields (null when the flag is off, and for
watchlist and context findings, which are never scored):

- `riskScore`: the 0–100 score;
- `proposedLevel`: HIGH, MEDIUM, LOW or INFO, after the only-lowers rule and the hard floors;
- `riskReasons`: the three features that contributed the most, most first, as `name=value (+points)`;
- `riskMissingFeatures`: the scored features the scorer had no data for.

The score is not yet readable through `/api/v1`: the stored check rows keep the finding columns they have,
and adding the score to the API answer needs additive columns (a migration), the OpenAPI refresh and the SDK
model — a follow-up for when the scorer leaves shadow mode, not part of this step. Until then the shadow
evidence is read in-process (the measurement harness below) and the `/app` check keeps showing today's level.

## Measurement (synthetic)

`RiskScorerMeasureTest` runs the `fp1.tsv` set twice — 12c with the scorer off, 12d with it on, same
invented catalog (strong unique marks vs crowded common words), same watchlists — and holds the gates:
real-risk recall 12/13 before and after (12/12 of the findings that exist; the spaced-letters case is still
uncaught by the matcher), no REAL_RISK proposed below MEDIUM, watchlist and brand still HIGH, harmless
listings at HIGH/MEDIUM 8/15 → 3/15, and the reported level never moves. Its report is
`trademark-scanner/target/risk-scorer-shadow-measure.md`.

`ShadowSyntheticFindingsTest` writes the labelled and findings TSVs for the step-5 script, and
`eval/listing/trademark/shadow-synthetic/` holds the committed example (labelled and findings TSVs plus the
script's report). The script itself lives on the step-5 branch until PR #232 merges; the invocation is:

```bash
python3 scripts/baseline-measure.py --labelled eval/listing/trademark/shadow-synthetic/labelled.tsv \
  --findings eval/listing/trademark/shadow-synthetic/findings.tsv \
  --out <directory> --mode shadow --synthetic
```

Regenerating from the committed copies is byte-identical. The shadow report on the synthetic set:

| Metric | baseline (12c) | shadow (proposed) |
| --- | --- | --- |
| Gate recall | 10/10 | 10/10 |
| Recall on all REAL_RISK rows | 12/12 | 12/12 |
| REAL_RISK rows below MEDIUM | 0 | 0 |
| HARMLESS listings still HIGH or MEDIUM | 8/11 | 3/11 |
| Precision of HIGH | 0.7692 (13 HIGH) | 0.7692 (13 HIGH) |
| Warnings per 100 listings | 86.96 | 65.22 |
| Levels HIGH / MEDIUM / LOW / INFO / NONE | 13 / 7 / 0 / 3 / 0 | 13 / 2 / 0 / 8 / 0 |

That is a 62.5% drop in HARMLESS listings at HIGH/MEDIUM on this synthetic set (8 → 3) with no recall
lost — the direction the ADR-092 §7 gate asks for, on the wrong dataset to claim it. The gate itself is
read off a shadow run on the locked test split of step 4, with a real labelled file and the real catalog.

Two notes on the report as generated: the script's banner names the step-5 inputs directory
(`eval/listing/trademark/baseline-synthetic/`) even in shadow mode — the shadow inputs are in
`eval/listing/trademark/shadow-synthetic/`, and the report records their filenames and SHA-256, so the
numbers are still pinned to the right files. And the script is not in this PR: until PR #232 merges, run it
from that branch (`git show feature/baseline-measurement:scripts/baseline-measure.py`).

## Leaving shadow mode (not this step)

All three of ADR-092 §7 must hold, measured on the locked test split (30%) with a real labelled file and
the real catalog: 100% recall on the gate set, at least 50% fewer HARMLESS listings at HIGH/MEDIUM than
the step-5 baseline, and no REAL_RISK row below MEDIUM. A run that fails means new weights or thresholds —
a new ruleset version — and another measurement, never a lowered gate. Whether the two-clean-weeks bar of
ADR-079 §7 also applies is Tran's call at that point.
