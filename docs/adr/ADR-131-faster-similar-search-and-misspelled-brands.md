# ADR-131: a faster similar search, misspelled famous brands, and `2026-12i` served

Status: proposed, 2026-12-25.

## Context

- [ADR-130](ADR-130-a-mark-made-of-ordinary-words.md) lowered the catalog marks made of ordinary words, but its gate failed: 30 of 301 clean rows "Cần sửa ngay" and 269 "Nên xem". Of the findings that made those
  rows "Nên xem", 1,663 of 2,079 came from the similar search.
- With the real catalog one listing took 4.2 to 4.6 s at the median and 5.7 to 6.9 s at the 95th percentile, nearly all of it in the similar search: 140 forms a listing on average, 20 to 40 ms each.
- A famous brand misspelled on purpose ("Nkie", "Nik3", "Vanz", "N I K E") asks for work only when the similar search happens to find a mark of that spelling in the product's class.

## Decision

All of it is part of `trademark-risk-2026-12i`, which was not released when this was written. A ruleset before it finds exactly what it found.

### 1. Which words go to the similar search

- Only a run of words that holds a word of **four letters or more that is not ordinary** (`similar_search_min_letters: 4`).
- A run of words that stands, in its order, inside the listing's own brand or shop name does not: a seller's own name is not compared with look-alikes. An exact match of it is found as before.
- A similar hit on a mark of ordinary words stays information (ADR-130). The watchlist's own similar matching does not change.

### 2. A bounded memory of the answers

`CachedTrademarkCatalog` keeps the last 100,000 answers of the similar search, keyed by the form of words and the two thresholds, one cache for one catalog version (a new version is a new catalog object, so
nothing old is served). The least recently used answer goes first. A form is listing text, so the cache is never logged and never leaves the process.

### 3. Misspelled famous brands

A new list `misspelled-brands.v1` (57 brand names, written for the project, unverified) and the group `brand_misspelled` of the rule `famous_name`: **"Cần sửa ngay", whatever the class of the listing**. The
finding says which brand the words look like. A project's allowlist applies.

| Seen | Example |
| --- | --- |
| three or more single letters in a row that spell the brand | N I K E, N.I.K.E |
| a digit or symbol written for a letter, at the end of a word too | Nik3, Gucc1 |
| z for s | Vanz, Starbuckz |
| two neighbouring letters swapped | Nkie |
| one letter doubled or a doubled one dropped | Pumma, Cocca-Cola, Appel |
| one letter replaced, added or missing, brands of six letters or more | Samsumg, Louis Vuiton |

What keeps false alarms away: an ordinary word is never compared (so "Channel" is not Chanel), brands under four letters are not compared, the first letter is the brand's own (digits apart), a plural is no
misspelling, and a brand written as it is stays with the other rules. League names of three letters are never ordinary; their own findings are unchanged.

### 4. Two more groups of ordinary words

Measured on the open sets after the changes above, three kinds of word still made clean listings "Cần sửa ngay" although they say nothing about a brand:

- `eco` and `usa` (as in "eco-friendly" and "Made in USA"; a mark "U5A" is read as "usa") are added to `pod-goods-words.v1`, now 215 words.
- The words of the US state names are a new list `us-state-words.v1` (48 words; "columbia" is left out, it is a brand first). "Washington" on a mug is where the picture is from, not a mark.

The two lists and the ruleset were edited in place because [ADR-130](ADR-130-a-mark-made-of-ordinary-words.md) was not released. **If it is released before this is merged, these changes become
`pod-goods-words.v2`, a new ruleset version and new measurements.**

### 5. `2026-12i` is served

The gate is met, so the noise reduction serves `trademark-risk-2026-12i`. `LISTING_GUARD_TRADEMARK_NOISE_REDUCTION_RULESET=classpath:rulesets/trademark-risk-2026-12h.yaml` goes back. With the noise reduction
off nothing changes.

## Measurements

`scripts/measure-trademark.sh`, October 2026 USPTO catalog (1,040,779 marks), the Nice class guessed from the title, one thread. "Before" is `2026-12h`.

| Open sets together | Rows | Cần sửa ngay | Nên xem | Ổn | Findings a listing: HIGH / MEDIUM / LOW |
|---|---:|---:|---:|---:|---|
| labelled Ổn, before | 301 | 301 | 0 | 0 | 21.4 / 32.3 / 17.8 |
| labelled Ổn, ADR-130 alone | 301 | 30 | 269 | 2 | 0.3 / 6.9 / 62.9 |
| labelled Ổn, now | 301 | **20** | **135** | 146 | 0.2 / 1.4 / 52.4 |
| labelled Cần sửa ngay, before | 339 | 338 | 1 | 0 | |
| labelled Cần sửa ngay, ADR-130 alone | 339 | 214 | 124 | 1 | 2.2 / 6.5 / 55.9 |
| labelled Cần sửa ngay, now | 339 | **230** | 82 | 27 | 2.5 / 1.1 / 46.4 |
| must-catch, before | 191 | 191 | 0 | 0 | 25.0 / 32.4 / 18.8 |
| must-catch, now | 191 | 155 | 35 | **1** | 3.5 / 1.0 / 53.5 |

- Gate: clean "Cần sửa ngay" at most 20 (20) and "Nên xem" at most 135 (135); risky flagged at least 300 of 339 (312) with "Cần sửa ngay" at least 215 (230); no row lower with the lists alone; p95 under
  500 ms (382 ms); must-catch rows left at "Ổn" at most 7 (1). Both limits of the clean rows are met with nothing to spare.
- Must-catch left at "Ổn": `TM-0156`, "Let It Go Frozen" on a hoodie. All its words are ordinary and the shipped lists do not name the film; part 1 alone found a mark there only through a similar spelling.
- Lists only, without a catalog: 0 of 301 clean rows flagged, 206 of the 339 risky rows (173 before the misspellings).
- Held-out sets, totals only, never used to choose an entry:

| Held-out | Rows | Before: Cần sửa ngay / Nên xem / Ổn | Now |
|---|---:|---|---|
| `heldout-2027-01.v2` clean | 100 | 100 / 0 / 0 | 5 / 38 / 57 |
| `heldout-2027-01.v2` "Cần sửa ngay" | 100 | 100 / 0 / 0 | 73 / 22 / 5 |
| `heldout-2027-01.v2` "Nên xem" | 40 | 40 / 0 / 0 | 5 / 21 / 14 |
| `heldout-2026-12.v1` clean | 100 | 100 / 0 / 0 | 100 / 0 / 0 |
| `heldout-2026-12.v1` "Cần sửa ngay" | 60 | 60 / 0 / 0 | 26 / 33 / 1 |

  All 100 clean rows of `heldout-2026-12.v1` stay "Cần sửa ngay" because their own brand field is a live mark of the catalog (a total by rule and field; 44 also have one in the title). That is what ADR-130
  asks for a mark that is the whole brand.

- Forms sent to the similar search: 7 a listing on average, 19 at the 95th percentile (140 and 173 before).

| Time | Before | Now |
|---|---|---|
| one listing, nothing cached: p50 / p95 | 4.6 s / 6.9 s (100 listings) | 0.10 s / 0.38 s (200 listings) |
| 1,000 listings in one run | 4,623 s (77 min) | 63 s |

The 1,000 listings are the 831 rows of the open sets (must-catch included) and 169 of them again, so the second figure has repeated words to remember, as an audit of one store does. Builds ran beside part of the run before; alone, its first 300 listings took 1,457 s.

## Consequences

- With the noise reduction on, every listing of the workspace is audited once after the update (the analysis fingerprint changes). No migration.
- A misspelled brand asks for work even where the similar search found nothing and whatever the product is. An honest typo ("Adiddas" in a tag) asks too.
- The similar search no longer looks for look-alikes of ordinary words, of runs without a word of four letters, or of the seller's own name.

## Open questions

1. A seller's own registered brand is "Cần sửa ngay" in the brand field, as the system cannot know whose it is. Proposal: the project's allowlist; the block "Chất lượng kiểm" shows such causes first and lets a
   lead allow them.
2. A misspelling of the seller's own brand is still reported when the brand is on the list. Proposal: keep.
3. Only the brands of `misspelled-brands.v1` are targets; the brand labels of the Wikidata snapshot are not, as many are ordinary words. Proposal: grow the list by the false negatives staff report.
4. The cache is shared by all companies of one server: it holds public catalog answers, so the only thing another company could learn is timing. Proposal: keep.
5. "Let It Go" is not in the list of slogans. Proposal: add it, with the film's names as its cues, in the next version of that list.
