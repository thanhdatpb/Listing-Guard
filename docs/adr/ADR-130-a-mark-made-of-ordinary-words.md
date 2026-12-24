# ADR-130: a catalog mark made of ordinary words says little about a listing

Status: proposed, 2026-12-24.

## Context

- With the real USPTO catalog of October 2026 (1,040,779 marks) and `trademark-risk-2026-12h`, every listing is "Cần sửa ngay": all 301 rows labelled "Ổn" in the three open sets, and all 100 clean rows of
  `heldout-2027-01.v2`. A clean row has 71 findings on average, 21 of them "Cần sửa ngay": THE, TO, WITH, THIS, FOR, AND, IT, WASH, DRY, 20, OZ, RETRO are live one-word marks.
- The loaded word list of the noise reduction ([ADR-082](ADR-082-noise-reduction-ocr-duplicates-vps-export-reverse-sync.md)) has only words of five letters or more, and a common word in the product's own class is still "Nên xem"
  ([ADR-088](ADR-088-fewer-trademark-false-positives-measured.md)).
- The lists alone, without a catalog, flag 0 of the 301 clean rows and 170 of the 339 rows labelled "Cần sửa ngay". The catalog adds recall, and its ordinary words hide it.

## Decision

A new ruleset version `trademark-risk-2026-12i`: `12h` with the section `ordinary_words`. A level changes only while the noise reduction serves the ruleset. A published ruleset is never edited;
`12h` and the versions before it find exactly what they found.

### 1. Which words are ordinary

| List | Words | Source | Licence |
| --- | --- | --- | --- |
| `common-words-sco-s60-v1` | 77,095 | SCOWL, already shipped for [ADR-114](ADR-114-long-marks-and-printed-text.md) | SCOWL |
| `capitalised-words-scowl-v1` | 127 | SCOWL `english-upper.10` and `.35`: days, months, holidays, peoples (`scripts/build-capitalised-words.py`) | SCOWL |
| `function-words.v1` | 202 | written for Listing Guard | repository |
| `contractions.v1` | 70 | written for Listing Guard | repository |
| `units.v1` | 39 | written for Listing Guard | repository |
| `pod-goods-words.v1` | 213 | written for Listing Guard: product, fit, fabric, print, care and selling words | repository |
| `given-names-ssa.v1` | 1,079 | US Social Security Administration baby names 1940-2008, mean share 0.02 % or more, names that are a brand left out (`scripts/build-given-names.py`) | public domain in the US |

Also ordinary: every word of one or two letters, and every number with or without a unit (`20`, `20oz`, `11x14`, `2xl`). The ruleset names each list with the SHA-256 of its words; a changed list is a new file
and a new ruleset version. All lists are unverified.

**Never ordinary:** the `protected_words` of the noise reduction and of `printed_text`, `famous-marks.v1.txt`, and a watched mark. A mark that is the whole brand or shop name keeps the levels of before.

### 2. The level of a catalog hit

| The mark | Title, tags, brand, shop name, printed text | Bullets, description, search terms |
| --- | --- | --- |
| one ordinary word | information; "Nên xem" when it is the whole printed text | information |
| one word that is ordinary English and a famous brand (shell, delta) | "Nên xem" | "Nên xem" |
| two words or more, all ordinary, at least two of them carry meaning, the mark shares the product's class | "Nên xem"; four words or more: "Cần sửa ngay" | information |
| two words or more, all ordinary, otherwise | information | information |
| any word that is not ordinary | as before | as before |
| a similar spelling of a mark of ordinary words | information | information |

- A word **carries meaning** when it is ordinary but no function word, contraction, unit, goods word, number or word of one or two letters. "BE KIND" has one; "BPA FREE", "RELAXED FIT", "THE CLASSIC"
  and "ALL DAY" have at most one and are information.
- Unknown classes of the listing or of the mark count as shared: nothing is lowered for what nobody knows.
- The lowering happens in the catalog rules, before the longest or highest finding of a place wins, so "MAMA BEAR" stands over "MAMA".
- "Cần sửa ngay" for a famous word comes only from the famous-name rule ([ADR-115](ADR-115-well-known-names.md)) or the watchlist.

### 3. Why, in both languages

The stored message of a lowered finding ends with the note of the ruleset. The console and the app show the sentence of their own key in Vietnamese or English. `riskAdjustments` of `/api/v1`
gains the reasons `ordinary_word`, `brand_word` and `ordinary_phrase` (additive).

### 4. Information findings are capped

A listing keeps the first ten marks that are only information, and one finding `information_total` that says how many information findings there are. A mark an open alert or a dashboard risk still speaks of
stays. The check before an import does the same with its items. `/api/v1` trademark checks return every finding as before.

### 5. Every surface

The keyword check, the design check, the check before an import, the preview of a bulk change and the audit go through the same scanner. `OrdinaryWordsSurfacesIntegrationTest` proves each.

## Measurements

`scripts/measure-trademark.sh` starts a throwaway pgvector container with a memory limit, imports a catalog with the `trademark-import` job, runs the served ruleset on the labelled sets as the server checks a
stored listing and prints totals only; on the server it runs against the real catalog with the read-only role of the
[runbook](../matching/real-catalog-operator-runbook.md). It removes the container.

Measured on 2026-12-24 with the October 2026 USPTO catalog (1,040,779 marks), the Nice class guessed from the title, one thread:
`trademark-risk-2026-12h` with the common words loaded (before) and `trademark-risk-2026-12i` (part 1, ADR-130).

| Open sets together | Rows | Cần sửa ngay | Nên xem | Ổn | Findings a listing: HIGH / MEDIUM / LOW |
|---|---:|---:|---:|---:|---|
| labelled Ổn, 2026-12h | 301 | 301 | 0 | 0 | 21.4 / 32.3 / 17.8 |
| labelled Ổn, 2026-12i | 301 | 30 | 269 | 2 | 0.3 / 6.9 / 62.9 |
| labelled Cần sửa ngay, 2026-12i | 339 | 214 | 124 | 1 | 2.2 / 6.5 / 55.9 |
| must-catch, 2026-12h | 191 | 191 | 0 | 0 | 25.0 / 32.4 / 18.8 |
| must-catch, 2026-12i | 191 | 131 | 60 | 0 | 2.9 / 7.3 / 64.4 |

- Lists only, without a catalog: 0 of 301 clean rows flagged, 173 of 339 risky rows flagged; no row is lower than with 2026-12h.
- Held-out sets, totals only, never used to choose an entry. Clean rows "Cần sửa ngay": `heldout-2027-01.v2` 100 of 100 before and 5 of 100 now (the other 95 are
  "Nên xem"); `heldout-2026-12.v1` 100 of 100 before and still 100 of 100. Why that set does not move was not looked at, so that it stays held out.
- Time: 140 forms a listing on average go to the similar search, 173 at the 95th percentile; p50 4.2 s, p95 5.7 s a listing with nothing cached. Part 1 does not
  change this; the next change (fuzzy gating and a cache) does.

**The gate is not met** (clean rows "Cần sửa ngay" at most 20 of 301 and "Nên xem" at most 135): 30 and 269. So the server keeps serving `2026-12h` and `12i` is
not served yet. Of the "Nên xem" findings on those rows, 1,663 of 2,079 are fuzzy hits, which the next change cuts.

[ADR-131](ADR-131-faster-similar-search-and-misspelled-brands.md) meets the gate and serves `12i`.

## Consequences

- A live mark that is one ordinary word ("Love" for apparel) no longer asks for work unless it is famous, watched or the whole brand. The watchlist and the project's rule profile are the tools for a mark
  a company cares about.
- When a server starts to serve `12i`, every listing of the workspace is audited once (the analysis fingerprint changes). No migration.
- With the noise reduction off, nothing changes.

## Open questions

1. "Four words or more" counts every word of the mark, when at least two carry meaning. Proposal: keep.
2. Unknown classes count as shared (the ruleset maps no Etsy category). Proposal: keep until the Etsy categories are mapped and checked.
3. `/api/v1` keeps every information finding; the cap is for the workspace and the check before an import. Proposal: keep the API complete.
4. Capitalised words (days, months, holidays, peoples) and `est` go beyond the categories asked for; without them "christmas" alone was "Cần sửa ngay". Proposal: keep.
5. The goods words were written by hand and are unverified. Proposal: the maintainer reads `pod-goods-words.v1.txt`; a change is `v2`.
6. The keyword check reads a phrase as a tag, so one ordinary word is "Ổn" there even when somebody means to print it. Proposal: keep; the design check is the place for printed text.
7. The given names come from a copy of the SSA data (`hadley/data-baby-names`), as SSA refuses automated downloads. Proposal: keep; the SHA-256 of the file is pinned.
