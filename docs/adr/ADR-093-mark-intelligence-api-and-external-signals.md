# ADR-093: Mark intelligence API, external signals and USPTO code lookups

- Status: Proposed
- Date: 2026-12-08
- Depends on: [ADR-092](ADR-092-trademark-risk-scorer-and-enriched-catalog.md) (scorer, thresholds, shadow mode, bundle tables, release gate),
  [ADR-021](ADR-021-enforcement-signal.md) (enforcement catalog), [ADR-022](ADR-022-api-contract-and-compatibility.md),
  [ADR-030](ADR-030-hugging-face-uspto-parquet-source.md), [ADR-046](ADR-046-catalog-distinctiveness-signals.md),
  [ADR-054](ADR-054-owner-based-distinctiveness.md), [ADR-055](ADR-055-phrase-screening-for-keywords-and-print-text.md),
  [ADR-007](ADR-007-multi-client-model.md), [ADR-088](ADR-088-fewer-trademark-false-positives-measured.md)
- Acceptance convention: Keep Proposed until the PR implementing it is merged. This record is documentation only: no code, no data,
  no migration.

## Context

[ADR-092](ADR-092-trademark-risk-scorer-and-enriched-catalog.md) (merged, Proposed) already decides the risk scorer: the feature list,
the 0-100 score and its 70/40/10 thresholds, "v0 only lowers", shadow mode, the `analysisVersion` components, the five `tm_*` bundle
tables and the release gate. This record does **not** repeat or change any of that. It decides what ADR-092 leaves out and what the
standalone-product brief adds:

1. the manifest of a data bundle and its file checks (ADR-092 section 6 lists tables, not a manifest);
2. the USPTO lookup codes the bundle builder may rely on, and which are still unverified (ADR-092 section 6 asks step 3 to verify them);
3. two external signals, famous entities and enforcement, and how they relate to ADR-021;
4. the public API: risk score on existing endpoints, and three new read-only endpoints.

## Where the brief and the repository disagree (the repository wins)

| Brief | Repository | Decision here |
| --- | --- | --- |
| Score in `[0,1]` | ADR-092 section 3: scale 0-100, thresholds 70/40/10 | Use ADR-092. The API exposes `riskScore` as the 0-100 integer of the ruleset, never a second scale. |
| A famous-entity or enforced-owner match sets a HIGH floor | ADR-092 section 3: v0 only lowers, never raises | A floor raises. In v0 it is computed and returned as evidence (`floorReason`) while the reported level and `proposedRiskLevel` stay `min(ruleset level, threshold level)`. Enforcing a raise needs a later ADR and labelled data (open question 2). |
| Store plaintiff, defendant count, derive an owner `enforcement_score` | ADR-021 rules 2 and 3: no party name stored (no plaintiff), a case attaches to a mark only by a reviewed link, never by owner name | Follow ADR-021. No plaintiff column, no owner-derived score. |
| CourtListener importer from an API token | ADR-021: the CourtListener terms page answered 403 (unread); the one usage statement read limits membership access to personal, educational, research, journalistic and exploratory use; "no import is built before" the maintainer decides the source | **Blocked** (section 4). |
| New `docs/implementation/data-api-status.md` | `docs/implementation/phase1-status.md` (PR #230) already audits the same steps | No second audit file. |
| `tm_owner` carries `enforcement_score` | ADR-092 section 6: `tm_owner` is per serial, only to count owners and group; it does not take part in matching | Keep ADR-092. Owner portfolio size and TTAB opposition counts need a new table (`tm_owner_stats`), decided in the step-2 PR. |

## Decision

### 1. Data bundle manifest

A bundle is an immutable directory of offline-built files plus `manifest.yaml`. The bundle directory is never committed; fixtures in tests
are synthetic.

```yaml
format: listing-guard/data-bundle/v1
version: <bundle label>
catalog_version: <trademark_catalog_version label it was built from>
created_at: <ISO-8601>
embedding_model_id: none        # pinned id when vectors are added, so spaces never mix silently (ADR-012)
sources:
  - key: uspto_hf
    name: illeatmyhat/uspto-trademarks
    url: https://huggingface.co/datasets/illeatmyhat/uspto-trademarks
    revision: <dataset revision sha>
    license: <as stated on the dataset card at retrieval>
    retrieved_at: <date>
    sha256: <64 hex>
files:
  - { role: tm_text_stats, path: tm_text_stats.jsonl, format: jsonl-1, rows: <n>, sha256: <64 hex> }
```

- `trademark-import` verifies every file's SHA-256 and row count before any database write; a missing file, an unknown `role`, a missing
  `license`, `retrieved_at` or `revision`, or a mismatch refuses the whole import.
- Roles: the five tables of ADR-092 section 6, plus `famous_entity` (section 3 below). No enforcement role is defined here (section 4).
- Bundle and scorer versions enter `analysisVersion` as ADR-092 section 5 decides (`external.*` components, absent when the scorer is off).

### 2. USPTO codes

Read in this clone (`catalogs/raw/`, git-ignored) on 2026-12-08:

| Item | Value | Source |
| --- | --- | --- |
| `case_file.mark_draw_cd` | `1` no longer used (pre-2003 typeset words), `2` design only, `3` design with words, `4` standard character, `5` stylized words, `6` no drawing possible (sound) | `lookups/drawing_codes.csv` (USPTO DTD v2.0 pp. 7-8) |
| Register flags | `supp_reg_in`, `amend_supp_reg_in`, `amend_principal_in` exist, null rate 0.0 | `profile/null_rates.csv` |
| TTAB flags | `opposition_pend_in`, `cancel_pend_in` exist, null rate 0.0 | `profile/null_rates.csv` |

**Not verified in this clone.** Only `case_file` and `intl_class` are downloaded; `statement`, `event`, `owner` and the lookups
`statement_types.csv` and `event_codes.csv` are not. So these are still open: the statement-type codes that mean a disclaimer, the event
codes that mean opposition or cancellation, and the exact value set of the register flags (`T`/`F` is the DTD convention, unconfirmed on
this revision). The step-2 PR must read the dataset's own `lookup_statement_types`, `lookup_event_codes` and `lookup_drawing_codes` and
record the values and the dataset revision in its report. Until then no feature built on them ships, and the scorer treats a missing
feature as "missing", never as high or low (ADR-092 section 3).

### 3. Famous entities (Wikidata, CC0)

An offline builder job with a pinned SPARQL query and dump date writes `famous_entity` rows (`wikidata_id`, `label`, `aliases`, `kind` in
`BRAND | CHARACTER | FRANCHISE | SPORTS_TEAM | CELEBRITY`, `bundle_version`) into the bundle. Matching uses the scanner's `TextNormalizer`.
A match is a **signal with a floor reason**, not a mark: Wikidata proves fame, not a registration. In v0 it is shadow evidence only (table
above). Labels that are common words (an entity named "Gold") are filtered at build time and listed in the builder's report, so the floor
cannot recreate the noise ADR-088 removed. The Wikidata terms are read and recorded in the manifest before the first build.

### 4. Enforcement: blocked, nothing built

ADR-021 already designs the enforcement catalog and says no import is built until the maintainer chooses a source after reading its terms.
That has not happened: CourtListener's terms were unread (403) and the usage statement read points to non-commercial use. This record adds
nothing that bypasses that. When the maintainer decides, the implementing PR follows ADR-021 (reviewed links by registration number, no
party names, counts and dates only). The brief's plaintiff and owner-score fields are dropped.

### 5. Public API

All additive under `/api/v1` ([ADR-022](ADR-022-api-contract-and-compatibility.md): OpenAPI refresh, compatibility report, baseline
rules); all behind the scorer flag, off by default.

**Existing endpoints** (`POST`/`GET /trademark-checks`, `/listing-edits`, `/phrase-screenings`): each catalog finding may add `riskScore`
(0-100 integer), `proposedRiskLevel`, `reasons[]` (`code`, `params`, `messageKey` with VI and EN texts) and a top-level `dataVersions`
(`catalog`, `bundle`, `scorer`). Absent when the flag is off, so a response does not change for a deployment that never enables it. The
reported `riskLevel` does not change.

**New endpoints** (X-API-Key, `TRADEMARK_RISK` pack, rate limited, quota unit configurable, RFC 7807 errors, usage counted per client,
no request text stored or logged):

- `GET /api/v1/marks/lookup?text=&classes=`: normalized text, live serials (capped, paged), owner count, classes, distinctiveness stats,
  disclaimer flag, famous-entity match, and USPTO TSDR links (the ruleset already holds the URL pattern). No enforcement block until
  section 4 is unblocked.
- `POST /api/v1/marks/screen`: up to a configured maximum of short phrases; per phrase the candidates with score and reasons; built on the
  phrase screening of ADR-055.
- `GET /api/v1/data-versions`: active catalog, bundle and scorer versions with dates and sources.

Matching SDK methods, read-only MCP tools and a `skills/listing-guard/` update ship in the same PR as each endpoint (CLAUDE.md).

### 6. Order of work

1. ADR-092 and this ADR accepted. 2. Step 2 (enriched tables, manifest check, code verification). 3. Scorer v0 in shadow (ADR-092).
4. Public API on existing endpoints. 5. New endpoints. 6. Measurement and gate (PR #232 and the labelling kit are the start). Famous
entities slot in after step 2; enforcement waits for the maintainer.

## Consequences

- A deployment that enables nothing sees no change in `/api/v1` payloads, `riskLevel` or `analysisVersion`.
- The two ADRs together carry the whole design without a second scorer definition.
- The public API exposes a score the maintainer has not validated; it is labelled shadow and unverified in the response and in the OpenAPI
  description until the ADR-092 gate passes.

## Open questions for the maintainer

1. Which enforcement source, under whose account, after reading the CourtListener and PACER terms (ADR-021 questions 2 and 3)?
2. Should a famous-entity or reviewed-enforcement floor ever raise a level (a change to ADR-092 "v0 only lowers")?
3. May `riskScore` be shown to API customers while the scorer is still in shadow, or only after the gate?
4. Quota unit for `marks/lookup` and `marks/screen`: free, one unit, or per-phrase?
