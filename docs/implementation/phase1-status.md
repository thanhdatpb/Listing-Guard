# PHASE-1 status audit (step 0)

Audit of `main` against the PHASE-1 plan ("replace 'exact match is HIGH' with a measured,
explainable risk score without losing real risk", steps 0–6, one PR per step).

- **Audited commit:** `main` `6e967ddb` — "Merge pull request #228 from thanhdatpb/feature/fp-precision-1b",
  2026-12-08 09:50 +07. Local clone `~/lg-phase1`, branch `main-6e967ddb`, verified clean and
  content-identical to remote `main` (remote head confirmed via the GitHub connector:
  `list_commits` on `main` returns `6e967ddb` first).
- **Audit date:** 2026-12-08.
- **Scope of this step:** docs only, no code. Step 0 writes this file and nothing else.

## How it was checked

- Read `CLAUDE.md`, `docs/agent/conventions.md`, `docs/agent/status.md`,
  `docs/trademark-noise-reduction.md`, ADR-088, ADR-009, ADR-030, ADR-046, ADR-051, ADR-054,
  ADR-079, ADR-082, `.github/workflows/ci.yml`, `docs/releases/unreleased.md`,
  `docs/releases/v0.11.0.md`, `eval/listing/baseline.json`, and the Flyway migrations
  V15–V85 in the local clone.
- Remote state checked through the Muse GitHub connector (read tools only):
  `list_tags` (latest tag), `pull_request_read` for #228 and #229, `list_pull_requests`
  (open), `list_commits` on `main`.
- Searched the repo (excluding `target/`) for: `risk scor`, `RiskScorer`, `riskScore`,
  `risk_score`, `kappa`, `Cohen`, `labelling`, `tm_text_stats`, `tm_disclaimer`,
  `tm_owner`, `tm_goods`, `tm_mark`, `design_search`, `prior_mark`.

## What was NOT verified

- **Branch protection / required status checks.** The connector has no read tool for branch
  protection, and it cannot read Checks/Statuses (403). The required-check name could not be
  confirmed from any repo file either (see step 1 below). Check on github.com.
- **CI status of `main` or of any PR.** Same reason: no Checks read access. Nothing in this
  audit claims CI is green.
- **Java tests.** Java is absent from this VM, so no test was run here. All "done" verdicts
  below rest on the files, ADRs and release notes, not on a fresh test run.
- **Real catalog data.** The audit is about the repository, not about a deployed catalog;
  catalog measurements quoted are the ones the repo's own docs record.

## Summary

| Step | Item | Status |
| --- | --- | --- |
| 0 | Status audit (this file) | Done by this PR |
| 1 | CI required check vs job name | **Mismatch suspected, unconfirmed** — see below |
| 2 | ADR risk scorer + data bundle | Not started |
| 3 | Catalog enrichment (statement / design_search / event / prior_mark / classification + lookups) | Not started (adjacent work exists, see below) |
| 4 | Labelling kit for real listings + Cohen's kappa + locked 30% test / 70% tuning split | Partly done (synthetic eval only; no real-listing kit, no kappa, no split) |
| 5 | Baseline measurement | **Done by the step-5 PR (script + synthetic example; real numbers pending)** — see below |
| 6 | Risk scorer v0 in shadow mode (flag off by default) | **Done** — scorer, ruleset 12d, shadow evidence and measurement (see below) |

Hard gates from the plan are already the repo's standing rules and need no new work to state:
watchlist stays HIGH (ADR-031; ADR-082 §1; ADR-088 §2), brand/`shop_name` is never lowered
(ADR-009 A5; ADR-082 §1.2; ADR-088 §2). A risk scorer must keep both.

## Step 1 — CI required check vs job name: mismatch suspected, unconfirmed

`.github/workflows/ci.yml` (on `main` `6e967ddb`) defines exactly four jobs:

| Job | Runs |
| --- | --- |
| `build` | `./mvnw -B verify` (plus SDK release jars, compatibility and eval reports) |
| `ai-sidecar-test` | `python -m pytest -q` |
| `ai-sidecar-image` | Builds the AI sidecar image (linux/amd64, not pushed) |
| `image` | Builds the release image (linux/amd64, not pushed) |

There is **no job named `verify`** in `ci.yml`, and no file in the repo names the branch
protection's required status check: a search of `docs/`, `CLAUDE.md` and `.github/` for
"required check", "required status" and "branch protection" finds no such setting (only
unrelated "required" words). The earlier report — required check `verify` while the CI job
is `build` — cannot be confirmed or refuted from the repository alone.

Consequence if the required check is still `verify`: it can never pass, because no workflow
produces a check by that name, so merges would stay blocked (or would need an admin bypass)
even on a green `build`. Step 1 must settle this on github.com (Settings → Branches →
branch protection for `main`): either rename the required check to `build` (and decide
whether `ai-sidecar-test`, `ai-sidecar-image` and `image` are required too) or rename the
CI job. Until then, treat the required-check name as **unknown, not `verify`**.

Related, already known: the connector cannot push files under `.github/workflows/` (403),
so step 1's workflow change, if any, cannot go through the snapshot-push route used for
this PR — it needs a machine with logged-in git (same limitation as the SHEET-1 CI job,
see below).

## Step 2 — ADR risk scorer + data bundle: not started

- No ADR proposes a risk scorer. The ADR sequence on `main` runs to ADR-088, then ADR-091
  (LIC-1). **ADR-089 and ADR-090 do not exist on `main`** — ADR-089 was written on the
  SHEET-1 branch (PR #229, closed unmerged, see below), so its number is free on `main`
  but would collide with that closed branch if SHEET-1 is ever revived. The risk-scorer ADR
  should take the next free number and note the SHEET-1 numbering in passing.
- No "risk scorer" code, setting, test or doc exists: searches for `risk scor`,
  `RiskScorer`, `riskScore` and `risk_score` return nothing (excluding `target/`).
- No "data bundle" concept exists in the repo. The nearest things are the synthetic eval
  sets under `eval/` (step 4) and the versioned catalog import format `jsonl-1` /
  `jsonl-2` (ADR-009, ADR-046). A data bundle for the scorer (schema, versioning,
  provenance) has to be designed in step 2, not found.
- The closest existing scoring machinery, for reuse or for contrast: the deterministic
  `trademark-scanner` (exact / phrase / fuzzy matching, risk aggregation, ADR-009), the
  LLM context judge (ADR-036; prompt `trademark-judge-2026-11.yaml`, plus the ADR-051
  prompt `trademark-judge-2026-12.yaml` — the judge looks only at MEDIUM catalog findings
  and is off by default), and the readiness scorer (`readiness/readiness-2026-11.yaml`,
  ADR-014, listing-rules pack only). None of these is a risk scorer and none should be
  mistaken for one.

## Step 3 — Catalog enrichment: not started (adjacent work exists)

The plan names enrichment "from statement / design_search / event / prior_mark /
classification + lookups (`tm_text_stats`, `tm_disclaimer`, `tm_owner`, `tm_goods`,
`tm_mark` extra columns)". None of that exists on `main`:

- The named columns do not exist in any Flyway migration (V15–V85) and are not mentioned
  in any doc or source file. The named sources (`statement`, `design_search`, `event`,
  `prior_mark`, `classification`) are not read anywhere; the USPTO converter
  (ADR-009) and the Hugging Face converter (ADR-030) read only the columns their ADRs
  list (`serial_no`, `mark_id_char`, `status_cd`, `mark_draw_cd`, `registration_dt`,
  `filing_dt`, `file_dt_source`, `file_name_source`, `intl_class_cd`).
- `trademark_entry` (V15) stores per mark: `normalized`, `display`, `nice_classes`,
  `status` (`REGISTERED` / `PENDING` / `EXPIRED` / `CANCELLED`), `common_word`,
  `source_id`. That is the whole enrichment surface today.

Adjacent work step 3 can build on (not duplicate):

- **ADR-046 (Proposed) — catalog distinctiveness signals.** Optional metadata and tier
  reporting in `jsonl-2`; treated as unverified metadata, never changing scanner severity
  (CLAUDE.md). Implemented in the v0.11.0 notes.
- **ADR-054 (Proposed) — owner-based distinctiveness.** Converter default
  `distinctiveness-2026-12`; new count `owner_count_same_mark` from the current owner name
  by lineage; `same_mark_count` stays a separate signal. Implemented in the v0.11.0 notes.
- **ADR-079 (conditionally approved 2026-12-02: "chờ khoá ODP của công ty") — catalog base
  + change lots + reverse matching.** Design only: **no code, no migration**. It designs a
  base catalog + daily change lots (GRANTED / ENDED / RECLASSED), an owner-by-serial table
  "for display and grouping only", a phrase index of listings, reverse matching, and a
  weekly shadow mode. Its start gate is explicit: the `odp-check` of TM-READY must pass
  with a real company ODP key first; no reverse-matching code before that. Step 3 must
  not assume ADR-079's tables exist.
- **TSDR status check (ADR-009, done, V34, off by default).** The `tsdr_status` table
  (append-only) records live/dead status per serial number; `TsdrStatusOverlay` adds it
  to answers without storing it or changing any level. A proposal-only signal, usable as
  an enrichment input.
- **ADR-030 (Proposed) — Hugging Face USPTO Parquet source.** Implemented (`hf-convert/`);
  the measured import is 1,040,779 entries from build 2026-10-31. The converter is
  unverified against real USPTO XML (ADR-009).

## Step 4 — Labelling kit: partly done (synthetic eval only)

What exists:

- `eval/listing/cases/*.yaml` — synthetic listing cases with every expected finding listed
  (27 cases when ADR-032 was written; `eval/listing/baseline.json` now records 43 cases),
  scanned with the DEMO catalog only, scored by `ListingEvaluator` against
  `eval/listing/baseline.json` (`ListingEvalGateTest` fails the build when a `verified`
  rule's precision falls below baseline).
- `eval/listing/trademark/fp1.tsv` — 28 synthetic labelled trademark cases (13 real-risk,
  15 harmless), measured by `Fp1MeasureTest` (FP-1, ADR-088).
- `backtest` job (ADR-032) — CSV with label columns (`--claimed-column`,
  `--issue-column`, `--mark-column`), reports recall of claimed rows and the flagged share
  of unclaimed rows; reports hold no listing text.

What does **not** exist:

- No labelling kit for **real** listings (no tool, doc, schema or workflow for labelling
  production listings; the backtest reads operator-supplied CSVs and the eval sets are
  synthetic by rule — "never commit a real trademark, a real catalog or any company's
  data", conventions).
- No Cohen's kappa anywhere (no mention in docs, code or eval; inter-rater agreement has
  never been measured).
- No locked 30% test / 70% tuning split anywhere (no split file, no split logic; the eval
  gate scores all cases against one baseline).

Step 4 is therefore new work that can reuse the synthetic-eval harness (`eval-listing`,
`backtest`, `ListingEvalGateTest`) but must design the real-listing labelling process,
the agreement measure and the split from scratch — and must respect the repo's rule that
real listings, real marks and real label names are never committed.

## Step 5 — Baseline measurement: done by the step-5 PR (script + synthetic example; real numbers pending)

What existed at audit time (all still true, and reused by the step):

- `eval/listing/baseline.json` (format `listing-guard/eval-listing-baseline/v1`, 43 cases;
  rulesets `amazon-2026-12d` / `etsy-2026-12b`, trademark ruleset `trademark-risk-2026-11b`),
  produced only by a real run (`-Deval.listing.update=true` or `--update-baseline`), never
  by hand, and committed in the PR that changes it (ADR-032). `ListingEvalGateTest` enforces
  it in CI and appends `api/target/eval-listing/report.md` to the job summary.
- `eval/listing/trademark/fp1.tsv` + `Fp1MeasureTest` give a before/after precision/recall
  table for trademark (FP-1: real-risk recall 12/13 unchanged, harmless still HIGH 10 → 3).
- The `backtest` job gives recall / flagged-share numbers on labelled CSVs.
- ADR-032's rule: never lower the gate or drop a case to make a build pass; the baseline
  is updated only when precision rises, with a reason (ADR-088 §5 applied this: the
  FP-1b baseline was not updated because gate precision did not change).

What the step-5 PR added (`docs/baseline-measurement.md`): `scripts/baseline-measure.py`,
which takes a step-4 labelled TSV and a findings TSV (the scanner's levels for those rows
under `noise-off` / `noise-on`, or `baseline` / `shadow` in `--mode shadow` for step 6) and
writes an aggregate-only report (`baseline.md` + `baseline.json`): gate recall, recall on
all REAL_RISK rows, REAL_RISK rows below MEDIUM, the share of HARMLESS listings still HIGH
or MEDIUM, precision of HIGH, warnings per 100 listings, and the level distribution. The
gate set is defined by this step — watchlist findings plus `KNOWN_BRAND` / `CLAIMED` strata
— because step 4 defined strata but no gate set; Tran confirms it when the real baseline
is measured. The report records the SHA-256 of both inputs and the ruleset/catalog version
of each variant, and accepts the locked split's `split-manifest.json` to prove which split
it measured. A synthetic example is committed under
`eval/listing/trademark/baseline-synthetic/` (25 rows from `fp1.tsv`, findings produced by
the real scanner in `BaselineSyntheticFindingsTest`): gate recall 10/10 both variants,
real recall 12/12 both, HARMLESS still HIGH/MEDIUM 13/13 → 8/13, precision of HIGH
0.4348 → 0.7692, warnings per 100 100.00 → 80.00 — synthetic numbers, marked as such in
the report. Two limits are stated in every report: recall is conditional on the finding
existing (a listing the scanner misses entirely has no row), and warnings per 100 is per
100 labelled listings, not per 100 workspace listings.

What is still pending: the real labelled file (step-4 kit, locked test split) and the real
catalog run — until then there is no real baseline and step 6 has nothing to gate on — and
the step-4 branch merging, so the format and the kappa/split script are on `main` too. No
migration, no new ruleset, no `analysisVersion` change in this step.


What does **not** exist: any baseline measured on real listings or on the real catalog — every number above
is synthetic or DEMO-catalog. Step 5 has now defined the scorer's baseline metrics and the dataset they are
measured on; the harness and the "never lower the gate" rule already exist to hold it. (A scorer now exists:
step 6 added the shadow scorer and a synthetic shadow baseline — see Step 6 below — but no real baseline.)

## Step 6 — Risk scorer v0 in shadow mode: done

- The scorer (`trademark-scanner`: `RiskScorer`, `RiskScore`) computes a weighted 0–100 score per catalog
  finding from the hand-set weights of the new ruleset `trademark-risk-2026-12d` (a copy of 12c plus a
  `risk_scorer` section; every weight `source: unverified`; max score exactly 100; bands ≥70 HIGH, 40–69
  MEDIUM, 10–39 LOW, <10 INFO). v0 only lowers (`min` of the ruleset level and the band level); a watchlist
  finding is never scored and `brand` / `shop_name` is never lowered. The score, proposed level and top three
  reasons are recorded in evidence (`Evidence.riskScore`, `proposedLevel`, `riskReasons`,
  `riskMissingFeatures`) while the reported level is unchanged.
- Flag `listing-guard.trademark.risk-scorer.enabled`, off by default: on it serves 12d (which carries the
  noise section, so the common-word list must be loaded first, like noise reduction) and the fingerprint gains
  a `risk_scorer_version=risk-scorer-0` line; off, the fingerprint is byte-identical to before step 6.
- The step-3 `tm_*` tables are not on `main` and no step-3 code was copied: per-mark features read
  `DistinctivenessSignals` (plus status and Nice classes) as on `main` today, the bundle plugs in through the
  optional, null-safe `EnrichedMarkSignals` lookup, and word frequency, disclaimed words and the Supplemental
  Register stay neutral in v0 until steps 4–5 calibrate them.
- Measurement is synthetic only: `RiskScorerMeasureTest` on `fp1.tsv` (real-risk recall 12/13 before and
  after, harmless at HIGH/MEDIUM 8/15 → 3/15, no REAL_RISK proposed below MEDIUM) and the step-5 script in
  shadow mode on `eval/listing/trademark/shadow-synthetic/` (gate recall 10/10 → 10/10, real recall 12/12 →
  12/12, HARMLESS at HIGH/MEDIUM 8/11 → 3/11, warnings per 100 listings 86.96 → 65.22). See
  [the shadow-mode doc](../risk-scorer-shadow.md). The release gate of ADR-092 §7 is still to be measured on
  the locked test split with a real labelled file and the real catalog; the score is not yet readable through
  `/api/v1` (that needs additive columns, the OpenAPI refresh and the SDK model — a follow-up, no migration in
  this step). The two-clean-weeks bar of ADR-079 §7 is Tran's call when the scorer leaves shadow mode.
- Tests run here: the trademark-scanner suite via the JUnit Platform Console (Maven Central is blocked in
  this VM, so `./mvnw verify` could not run; CI must run it). The API wiring (flag, ruleset serving,
  fingerprint) was not compiled here — no Spring jars are available in this VM — and CI must verify it.

## What FP-1b already covers (do not duplicate in phase 1)

PR #228, merged into `main` `6e967ddb` (see "Recent history" below). FP-1 (ADR-088,
merged earlier as PR #225) plus FP-1b (PR #228) already provide:

- **Common word matching the product type / Nice class → MEDIUM ("Nên xem")** with an
  explanation, in the new pack `trademark-risk-2026-12c` (a copy of 12b plus
  `product_type_word_note`; not the default — 11b stays shipped, 12b stays the noise
  variant). Never demoted when the term is on the watchlist, the match is a multi-word
  label, or the label is in the right class but the word is not common.
  Measured on `fp1.tsv` (28 synthetic cases): real-risk recall 12/13 before and after
  (unchanged); harmless cases still HIGH 10 → 3.
- **Per-watchlist-item safe contexts** (migration V85, additive): `safe_contexts TEXT[]`
  and `match_type` (`WORD_BOUNDARY` default, `SUBSTRING` only when explicitly chosen) on
  the watchlist entry tables, plus `trademark_watchlist_entry_history` (who / when /
  mandatory reason). The matcher moved to `watchlist-2`, so fingerprint and
  `analysisVersion` change once for watchlist users.
- **False-positive counting:** `GET /app-api/false-positives` counts `FALSE_POSITIVE`
  verdicts (ADR-034) of the last 30 days (configurable) by watchlist entry, by rule and
  by catalog label, for the future UX-3 "Cần chỉnh" tab. LEAD/ADMIN only. It only
  counts — no rule, list or finding is changed, nothing auto-disables. Settings:
  `listing-guard.trademark.watchlist.max-safe-contexts` (20),
  `listing-guard.trademark.false-positives.window-days` (30),
  `.threshold` (3, strictly more than this marks a row as needing adjustment).
- **Noise reduction (ADR-082 §1, V73)** already on `main`: ruleset
  `trademark-risk-2026-12b`, common-word list (SCOWL 2020.12.07, 9,665 words ≥ 5
  letters), `common_english_words` table, flag
  `LISTING_GUARD_TRADEMARK_NOISE_REDUCTION_ENABLED` (off by default). Measured
  2026-12-03 on synthetic + DEMO data; **not yet measured on the real catalog** and the
  maintainer still has to review 100+ demoted findings by hand before turning it on
  for sellers (`docs/trademark-noise-reduction.md`).
- **Hard gates already enforced:** watchlist is a hard HIGH (a watchlist settings file
  with `minimum_risk` below HIGH refuses start-up); product classes and generic words
  never lower a watchlist finding; brand/`shop_name` is never lowered.

Phase 1 must build on these, not rebuild them. In particular the scorer's training/eval
data should reuse `fp1.tsv` and the `eval/listing` harness, and any new demotion rule
must be checked against the FP-1b gates (recall on the real-risk group must not drop;
`ListingEvalGateTest`/baseline must pass).

Open questions FP-1b left for Tran that phase 1 inherits: spaced-letter matching
(`Z O R V E X` still uncaught — known gap, out of FP-1 scope); the false-positive
threshold "more than 3" vs "3 or more"; whether to enable pack 12c on the demo VPS.

## v0.11.0 tag state and `docs/releases/unreleased.md`

- **v0.11.0 is NOT tagged.** Remote tags (via connector `list_tags`): the latest is
  `v0.10.0` (`b7fd4ed0`); then `v0.6.0`, `v0.5.0`, `v0.4.0`, `v0.3.0`, `v0.2.0`,
  `v0.1.0`. No `v0.11.0` tag, no later tag.
- `docs/releases/v0.11.0.md` still says "Released YYYY-MM-DD. Set the date before
  tagging." — the release notes are prepared but the release has not happened. The
  active OpenAPI / input-schema baselines are still v0.10.0 until the v0.11.0 contract is
  published and a separate PR advances them (stated at the top of `unreleased.md` and in
  `docs/releases/v0.11.0.md`).
- `docs/releases/unreleased.md` (517 lines, 28 sections) still lists everything prepared
  for the release after v0.11.0, most recently at the top: LIC-1 (ADR-091, proprietary
  license), FP-1 (ADR-088), THEME-1, UX-7, VPS findings 2026-12-05, FE-0 (ADR-083),
  QC-1a (ADR-087), UI-1 (ADR-080), ADR-075, ADR-074, workspace switches, ADR-073,
  Windows baseline, ADR-071, ADR-070, ADR-069, ADR-068, ADR-066, ADR-067, phrase
  screening (ADR-055), keyword check (ADR-056), demo workspace (ADR-057), ADR-058,
  ADR-059, ADR-060, ADR-061, ADR-062, docs, workspace screenshots, W4 (ADR-063), W5,
  ADR-064, console UI foundation, ADR-072 (V69), and OPS-1. There is **no SHEET-1
  section on `main`** — it lived only on the closed PR #229 branch.
- Consequence for phase 1: the next release is still v0.11.0 (untagged); phase-1 work
  lands in `unreleased.md` under that release until it is tagged. The contract baseline
  stays v0.10.0, so any additive `/api/v1` change phase 1 makes is measured against
  v0.10.0 by `contract-tools` (ADR-022).

## Recent history (context for the audit)

- **PR #228 (FP-1b) — MERGED** by Tran, 2026-12-08 09:50 +07 (merge commit `6e967ddb`,
  the audited head). "feat(trademark): safe contexts and false-positive review (FP-1b)",
  head `feature/fp-precision-1b` → `main`. 3 commits, 36 files changed on the PR
  (+1491/−97). Its CI status could not be read here (connector cannot read Checks).
- **PR #229 (SHEET-1) — CLOSED WITHOUT MERGING**, 2026-12-08 09:50 +07, by Tran.
  "feat(integrations): Google Sheets add-on (SHEET-1)", head `feature/sheets-addon` →
  `main`, 37 files (+3038/−7). Nothing from it is on `main`: no `POST /api/v1/sheet-checks`,
  no ADR-089, no `integrations/google-sheets/`, no SHEET-1 section in `unreleased.md`.
  Its branch `feature/sheets-addon` still exists on the remote (last commit `6c03dbd4`);
  the `sheets-addon-test` CI job was never added to `ci.yml` because the connector cannot
  push workflow files (403) — the patch for that job is kept at
  `~/workspace/lg-backups/sheet1-ci-job.patch` by the SHEET-1 work. Phase 1 must not
  assume any Sheets endpoint exists.
- **No open PRs** on the repo at audit time (connector `list_pull_requests`, state open,
  returns empty).
- **LIC-1 (PR #227, ADR-091)** merged 2026-12-07: proprietary license, HappyC deployment
  pack, README rewritten in Vietnamese. `main` before FP-1b was `e1123ac4`.

## Where the phase-1 brief and the repo disagree (repo files win)

- The brief's base was `main` `e1123ac4`; the actual `main` at audit time is `6e967ddb`
  (FP-1b merged). This audit uses `6e967ddb`.
- The brief's step-3 sources and column names (`statement`, `design_search`, `event`,
  `prior_mark`, `classification`, `tm_text_stats`, `tm_disclaimer`, `tm_owner`,
  `tm_goods`, `tm_mark`) do not exist in the repo. They are treated here as new work to
  design, not as existing state to report.
- The brief's step-1 premise (required check `verify` vs CI job `build`) is not recorded
  anywhere in the repo. Step 1 must establish the required-check name from GitHub branch
  protection, not from the repo.

## ADR status snapshot (for the steps that touch them)

| ADR | Status on `main` | Relevance |
| --- | --- | --- |
| ADR-009 trademark risk scanner | Proposed (implementation PRs A1–A5, TSDR done; A4 evaluation next) | Scanner the scorer must sit beside, not replace |
| ADR-030 HF USPTO Parquet source | Proposed, implemented (`hf-convert/`) | Catalog source |
| ADR-046 catalog distinctiveness signals | Proposed, implemented per v0.11.0 notes | Adjacent enrichment |
| ADR-051 trademark judge evidence pack | Proposed; prompt `trademark-judge-2026-12.yaml` exists | Judge, not a scorer |
| ADR-054 owner-based distinctiveness | Proposed, implemented per v0.11.0 notes | Adjacent enrichment |
| ADR-079 catalog base + change lots + reverse matching | Conditionally approved 2026-12-02 (needs company ODP key); **no code, no migration** | Design step 3 must respect; do not assume its tables |
| ADR-082 noise reduction / OCR / duplicates / VPS export / reverse sync | Approved 2026-12-03; §1 done (V73, 12b), §2 partly (V79 OCR text column, measurement doc), §3 partly (V80 embedding columns), §5 done per the ADR; §4 no implementation found | §1 is the demotion baseline FP-1/phase 1 extend |
| ADR-088 fewer trademark false positives, measured | Accepted 2026-12-07, V85 | FP-1/FP-1b; do not duplicate |

## Next steps (for steps 1–6)

1. Step 1: read branch protection for `main` on github.com; align the required check
   with a job `ci.yml` actually produces (`build`, `ai-sidecar-test`, `ai-sidecar-image`,
   `image`); note the workflow-push limitation if the fix touches `ci.yml`.
2. Step 2: write the risk-scorer ADR (next free number; note ADR-089's history) and
   design the data bundle.
3. Step 3: design enrichment against ADR-079's constraints and the real converter
   columns; no `tm_*` columns exist yet.
4. Step 4: design the real-listing labelling kit, the kappa measure and the locked
   70/30 split; reuse the synthetic harness, do not commit real listings or marks.
5. Step 5: done by the step-5 PR (script, synthetic example, gate-set definition). What remains
   is the real run: the real labelled file on the locked test split, the real catalog, and
   Tran's confirmation of the gate-set definition.
6. Step 6 is done (scorer v0 in shadow mode, flag off by default, score + proposed level + top 3 reasons in
   evidence, level unchanged). What is left is the release gate of ADR-092 §7 on the locked test split with a
   real labelled file and the real catalog, Tran's call on the two-clean-weeks bar of ADR-079 §7, and the
   `/api/v1` surfacing of the score (additive columns, OpenAPI refresh, SDK model).
