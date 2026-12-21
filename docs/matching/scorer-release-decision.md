# Trademark scorer evaluation and release recommendation

## Executive decision

**Keep the current production `TrademarkScanner` / `RiskScorer` as default. Do not activate Step5, H1, H2 or H3.**
The synthetic evidence below is reproducible and shows trade-offs, but does not satisfy all release gates.
The real-catalog evaluation is **NOT RUN** because this environment has no configured, authorized PostgreSQL
catalog connection. No claim that a candidate is production-ready can be made without that evidence.

No production scorer, threshold, label, known-gap list or existing release gate was changed for this task.
`Step5Scorer` and `HybridPolicy` remain evaluation-only. H1–H3 are comparison policies, not independent
production scorers.

## What is production and what was evaluated

- **Production baseline:** `TrademarkScanner` uses `TrademarkCatalog` candidate retrieval and
  [`RiskScorer`](../../trademark-scanner/src/main/java/com/thanhdatpb/listingguard/trademark/scoring/RiskScorer.java).
  Its production/default ruleset in this benchmark is `trademark-risk-2026-11b`.
- **Step5:** [`Step5Scorer`](../../trademark-scanner/src/main/java/com/thanhdatpb/listingguard/trademark/scoring/Step5Scorer.java)
  plus `Step5bExtension`; experimental, not wired as default.
- **H1:** severity union of old scanner and Step5; preserves the more severe level.
- **H2:** Step5 with old HIGH/Fix-now misses raised to Review.
- **H3:** H2 floor only for the existing eligible-category rule. Real-catalog H3 eligibility additionally requires
  an old HIGH finding whose matched mark has a packaged entity kind (or the old sports rule); unknown categories
  do not qualify.

The harness ran three golden sets through the shared synthetic register (102 records), plus a separate
must-catch set. Heldout sets are reported separately and are not merged into golden metrics. See ADR-095 and
the [evaluation result template](evaluation-result-template.md) for mode distinctions and denominators.

## Reproduction on current `origin/main`

The branch started from `origin/main` at `dd403fb7` (2026-12-21). The focused `GoldenHarnessTest` reproduction
reported 850 golden listings: 339 expected Fix now, 210 Review and 301 OK. It separately evaluated 191
must-catch cases. Current known-gaps contains 19 IDs; all 19 remained failing, and none passed unexpectedly.
The ruleset, catalog reference and packaged snapshot identities from the generated production-equivalent
synthetic report are:

| Input | Identity |
|---|---|
| Production-equivalent mode | `PRODUCTION_EQUIVALENT_SYNTHETIC` |
| Shared reference register | `synthetic-reference-v1`, 102 records, SHA-256 `a1ba52903d48a527e9d1e058a2240b7cb58bb91dc806b8e78834013505dd6b5e` |
| Ruleset | `trademark-risk-2026-11b`, SHA-256 `5e2dbfc50b0f08f9a3382fd47ecd53b37c0ef3058231df146e83d4a79b496fe8` |
| Entity snapshot | `wikidata-cc0-2026-12-17`, SHA-256 `d16b8dd4043b57e928a972248a8ca8c3b1a8074f8e4232a6737dd5516a262b98` |
| Synthetic known-gap list | 19 IDs, SHA-256 `9ad4c382e3b1666e3cb837aa10e4456bced04765fcaf1f70a74c9c0ccf1914df` |

Dataset byte counts and hashes below use canonical checked-in bytes (LF line endings), so they are stable
across Windows and Unix checkouts.

| Dataset | Rows | Bytes | SHA-256 |
|---|---:|---:|---|
| `amazon-us-pod-400.v4.jsonl` | 400 | 397,060 | `384af6d4ed4d554c3a32a3dee9769545eb166792f73e7cc31d81a524ee52bf50` |
| `amazon-us-pod-300-precision.v4.jsonl` | 300 | 290,323 | `b4d3156536db6121a5074301a6338c4eb55537aba82640a5fc1ea6bce8266938` |
| `amazon-us-pod-hard-150.v1.1.jsonl` | 150 | 108,612 | `772934b83c9d2642fd34624e41f309338b5baad4891d62c46981feef9607d71e` |
| `must-catch.jsonl` | 191 | 180,268 | `6f4c4eadea1f81162a5c01415f52eeed8b753b0455202cb9b77105075e6699ef` |
| `known-gaps.jsonl` | 19 | 3,157 | `9ad4c382e3b1666e3cb837aa10e4456bced04765fcaf1f70a74c9c0ccf1914df` |
| `heldout-2026-12.v1.jsonl` | 160 | 58,678 | `86adc5da9e83bf416877514a587f93bfde36a0491db5b7e60ce674e75001e463` |
| `heldout-2027-01.v2.jsonl` | 240 | 85,677 | `a49d13bb32103aeb4f7eebd1931251ef2220c8a9aa43215456220042096357f7` |

The three golden sets contain 850 rows; `must-catch` and heldouts are independent supplementary evaluations and
are not added to that denominator. These are curated/fixed datasets, not probability samples; no prevalence
confidence intervals are claimed.

## Comparable synthetic golden results

Confusion matrices use **expected rows** and **predicted columns** in the order Fix now / Review / OK. All variants
in this synthetic harness returned zero UNKNOWN outcomes.

| Variant | Fix now recall | Fix now precision | OK false-positive rate | Fix now → Review / OK | Old-correct → new-wrong | Old-wrong → new-correct | Fix now → OK | Must-catch failures outside gaps | Accuracy |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| Production baseline | 183/339 (54.0%) | 183/397 (46.1%) | 116/301 (38.5%) | 37 / 119 | — | — | 119 | baseline | 376/850 (44.2%) |
| Step5 | 233/339 (68.7%) | 233/343 (67.9%) | 45/301 (15.0%) | 12 / 94 | 22 | 139 | 94 | 20 (13 regressions + 7 missed by both) | 493/850 (58.0%) |
| H1 union | 248/339 (73.2%) | 248/464 (53.4%) | 116/301 (38.5%) | 26 / 65 | 0 | 65 | 65 | 7 missed by both | 441/850 (51.9%) |
| H2 floor | 233/339 (68.7%) | 233/343 (67.9%) | 103/301 (34.2%) | 27 / 79 | 22 | 125 | 79 | 20 (13 regressions + 7 missed by both) | 479/850 (56.4%) |
| H3 strict floor | 233/339 (68.7%) | 233/343 (67.9%) | 50/301 (16.6%) | 26 / 80 | 22 | 135 | 80 | 20 (13 regressions + 7 missed by both) | 489/850 (57.5%) |

Confusion matrices:

| Variant | Expected Fix now | Expected Review | Expected OK |
|---|---|---|---|
| Production | `183, 37, 119` | `111, 8, 91` | `103, 13, 185` |
| Step5 | `233, 12, 94` | `66, 4, 140` | `44, 1, 256` |
| H1 | `248, 26, 65` | `113, 8, 89` | `103, 13, 185` |
| H2 | `233, 27, 79` | `66, 48, 96` | `44, 59, 198` |
| H3 | `233, 26, 80` | `66, 5, 139` | `44, 6, 251` |

Step5 old-correct/new-wrong IDs (22):
`TM-0034`, `TM-0144`, `TM-0153`, `TM-0173`, `TM-0220`, `TM-0226`, `TM-0264`, `TM-0296`, `TM-0337`,
`TM-0358`, `TM-0377`, `TM-0380`, `TM-0388`, `PM-0054`, `PM-0117`, `PM-0145`, `PM-0165`, `PM-0259`,
`HARD-045`, `HARD-052`, `HARD-116`, `HARD-123`. H2/H3 retain those 22; H1 has none because it takes the
more severe old decision.

The 13 old-correct/new-wrong must-catch regressions for Step5, H2 and H3 are:
`TM-0034`, `TM-0144`, `TM-0153`, `TM-0220`, `TM-0226`, `TM-0296`, `TM-0337`, `TM-0358`, `TM-0377`,
`TM-0380`, `TM-0388`, `PM-0165`, `PM-0259`. The seven additional must-catch failures outside known gaps are
missed by both production and Step5; H1 also misses those. No variant passed a known-gap case.

False-positive changes versus production on expected-OK rows: Step5 reduces flagged OK cases by 71 (116→45);
H1 is unchanged (116); H2 reduces by 13 (116→103); H3 reduces by 66 (116→50). Severe Fix-now→OK outcomes are
94 for Step5, 65 for H1, 79 for H2 and 80 for H3; the production baseline has 119 on this set.

### Frozen heldout v2 (240 rows; separate from golden)

| Variant | Fix now recall | OK false-positive rate | Accuracy |
|---|---:|---:|---:|
| Step5 | 49/100 (49%) | 6/100 (6%) | 63.8% |
| H1 | 57/100 (57%) | 28/100 (28%) | 58.8% |
| H2 | 49/100 (49%) | 20/100 (20%) | 59.2% |
| H3 | 49/100 (49%) | 9/100 (9%) | 62.9% |

This heldout contains 100 expected Fix now, 40 Review and 100 OK. Its synthetic scenario construction also does not
estimate production prevalence. In particular, H1's broader catch comes with materially more OK false positives.

## Differences from earlier documented numbers

- The Step 6 **shared-reference** table in [`v1-report.md`](v1-report.md) reproduces the current counts:
  Step5 233/339 Fix-now recall, 45/301 OK false positives, 22 old-correct/new-wrong, and 13 must-catch
  regressions; H1–H3 matrices match the generated hybrid-trials output.
- The earlier dated historical/asymmetric section reports Step5 225/339 recall and 50/301 false positives.
  The current re-run of `historicalAsymmetricComparison` reports 71.7% recall and 15.0% FP; it also reports
  fixture diagnostics separately at 82.0% / 5.0%. The historical run used a different/asymmetric register
  and different fixture evidence; those metrics must not be compared as if catalog, scorer inputs and harness
  were identical. The older record does not contain all input fingerprints needed to attribute the remaining
  drift to one source change. Use the fingerprints above and current shared-reference output for reproducible
  comparison, and retain the prior results as historical evidence rather than overwriting them.
- [`baseline.md`](baseline.md) records the initial 2026-12-14 baseline: 55 known gaps. Later datasets and
  accepted fixes shrank the current list to 19 (and the current list's hash is recorded above). Historical
  counts of 23/32/55 refer to earlier checkpoints; they do not authorize growing or editing today's known-gap
  list to pass a candidate.

## Real catalog: NOT RUN

No `LG_EVAL_DB_URL`, `LG_EVAL_DB_USER`, `LG_EVAL_DB_PASSWORD` or `LG_EVAL_CATALOG_VERSION` was configured in this
environment. No authorized real-catalog PostgreSQL access was available, so no real-catalog result, catalog
fingerprint, production catalog coverage, or production performance is asserted.

Completed fixture validation is limited to PostgreSQL 16 with four invented marks. `RealCatalogEvalTest` verifies
aggregate-only output, deterministic rerun, a read-only role, unchanged fixture rows, explicit/unknown/empty
version handling and the entry limit. This proves tool behavior, not scorer accuracy on USPTO data.
The evaluator's catalog capabilities are also limited: no owner/goods-text/known-enforcer evidence is available
from the current catalog schema; dead statuses are approximated from `EXPIRED`/`CANCELLED`. See the exact
[operator commands and transfer runbook](real-catalog-operator-runbook.md).

## Decision per variant and unchanged gates

ADR-095 and the current strict harness rules remain unchanged:

1. production-equivalent synthetic evidence only; fixture diagnostics are ineligible;
2. Fix-now hits cannot fall below `max(old hits, 183/339)` and OK false positives cannot exceed
   `min(old count, 116/301)`;
3. zero old-correct/new-wrong outcomes;
4. zero must-catch failures outside known gaps;
5. known gaps remain within the frozen baseline, only shrink, and no known-gap case may start passing without
   review/removal through the existing process.

| Variant | Synthetic recall/FP | Zero regressions | Must-catch | Known gaps | Real catalog | Recommendation |
|---|---|---|---|---|---|---|
| Production `TrademarkScanner` | Reference baseline | Baseline | Baseline behavior | Current reference list | Not run | **Keep active as-is** |
| Step5 | Passes recall and FP floors | **Fail: 22** | **Fail: 20 outside gaps** | No unexpected pass | Not run | **NO-GO; research baseline only** |
| H1 | Passes recall and FP floors; FP at old cap | Pass: 0 | **Fail: 7 outside gaps** | No unexpected pass | Not run | **NO-GO; exploratory only** |
| H2 | Passes recall and FP floors | **Fail: 22** | **Fail: 20 outside gaps** | No unexpected pass | Not run | **NO-GO** |
| H3 | Passes recall and FP floors | **Fail: 22** | **Fail: 20 outside gaps** | No unexpected pass | Not run | **NO-GO** |

Step5 is the most useful next **research** baseline because it has the strongest balance/accuracy in the shared
golden and heldout v2 among variants within the OK false-positive cap. It is not releaseable: high-risk misses,
known old-correct regressions and must-catch failures remain. H1 removes old-correct regressions only by retaining
the old severity and incurs many more heldout-v2 OK false positives. No scorer is activated or ready for
production without the real-catalog run and all existing release gates passing.

## Verified commands

- Focused `GoldenHarnessTest`, `Heldout2027IntegrityTest` and `RealCatalogEvalTest`: 23 tests passed, 0 failures,
  errors or skips. This reproduced the 850-case synthetic benchmark and validated the evaluator against its
  four-row PostgreSQL fixture.
- Full `.\mvnw.cmd -B verify`: **BUILD SUCCESS** across all 16 reactor modules. Earlier attempts exposed one
  order-sensitive API assertion and one local performance-measurement miss; each passed when rerun alone, and
  neither recurred in the final full verification.
- Real-catalog evaluator bundle: `.\mvnw.cmd -B -pl trademark-scanner -Peval-real package -DskipTests`
  completed successfully. The bundle contains the evaluator and required jars; it contains no real catalog data.
- Python pilot evaluator tests: 6 passed. Python conflict tests: 6 passed; v1.2 conflict audit: 0 conflicts,
  0 unresolved. Documentation links: 222 Markdown files and 3 SVG documents checked, no errors; `git diff --check`
  passed.
- No real-catalog report or company pilot data is included in Git. Real-catalog evidence remains **NOT RUN**.
