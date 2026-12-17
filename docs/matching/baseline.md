# Matching Core v1 — Golden Set Baseline

Recorded on 2026-12-14 from the **brand register** across all three golden sets.

## Layer 2 — Aggregate gate (golden set)

Run on all three golden sets with the brand register. Metrics computed per level across all sets combined.

| Metric | Baseline | Gate threshold |
|---|---|---|
| Recall **Cần sửa ngay** | 54.0% | Drop > 2 pp → FAIL |
| False-positive rate on **Ổn** | 38.5% | Rise > 2 pp → FAIL |

## Per-case-type breakdown (Layer 2 aggregate)

| case_type | Cần sửa ngay recall | Ổn FP rate |
|---|---|---|
| character_or_franchise | 31/43 (72.1%) | 0/0 (0.0%) |
| famous_mark_direct | 39/45 (86.7%) | 0/0 (0.0%) |
| famous_mark_hidden | 43/43 (100.0%) | 0/0 (0.0%) |
| lookalike_spelling | 16/42 (38.1%) | 0/0 (0.0%) |
| sports_college | 7/18 (38.9%) | 0/0 (0.0%) |

## Layer 1 — Must-catch (curated)

| Metric | Baseline | Gate |
|---|---|---|
| Must-catch total | 191 | — |
| Must-catch passing | 136 (71.2%) | Must pass (not in known-gaps) |
| Known gaps | 55 (28.8%) | Must only shrink, never grow |
| Unexpected fails | 0 | Any fail = build failure |

### Per-case-type breakdown (Layer 1)

| case_type | Total | Passing | Known gaps |
|---|---|---|---|
| character_or_franchise | 43 | 31 | 12 |
| famous_mark_direct | 45 | 39 | 6 |
| famous_mark_hidden | 43 | 43 | 0 |
| lookalike_spelling | 42 | 16 | 26 |
| sports_college | 18 | 7 | 11 |

## Known gaps

See `known-gaps.jsonl` for the full list of 55 ids the current implementation misses.
These are expected to fail; known-gaps may only shrink (ids removed when fixed), never grow.

## find_conflicts.v1.2.py baseline

Run on the four datasets against labelling guideline v1.2:

```bash
python3 find_conflicts.v1.2.py --data-dir trademark-scanner/src/test/resources/matching
```

Expected: **0 conflicts** (all datasets already aligned to guideline v1.2).

The audit's seven reviewed context distinctions are bound to source record identities and
SHA-256 fingerprints in `find_conflicts.v1.2.py`. They cover ordinary descriptive designs
versus explicit logo styling or bare multi-owner words. Changed records require a new review;
unknown and same-context label disagreements still fail the zero-conflict gate. The six
Python regression tests run in CI before Maven verification.

The restored `keyword-research-export-400.v1.2.csv` has 400 rows, 160 with `mark_text`,
and the expected nine-column schema. Its SHA-256 is
`29cb028066cd92274612174eedc7a7716b604c75c426ec6d8656c729b9c96055`,
matching the local recovery copy used for this audit.

The standalone `labelling-guideline-vi.v1.2.md` was unavailable during this review.
The context decisions use the v1.2 rules embedded in the audit and the source records'
titles, case types, and rationales; they have not been independently checked against that
standalone document.

## Step 3 — in-memory index benchmark (JMH)

Recorded on 2026-12-15 on the development VM (Windows, Temurin 21.0.12, 31.8 GB RAM, shared CPU).
The benchmark is `TrademarkIndexBenchmark` in `trademark-scanner/src/bench/java`; a normal
`./mvnw test` neither compiles nor runs it.

```bash
./mvnw -B -pl trademark-scanner -Pbench test-compile \
  -Dexec.executable=java -Dexec.classpathScope=test \
  -Dexec.args="-cp %classpath org.openjdk.jmh.Main -f 1 -wi 1 -i 3 -w 1 -r 1 -rf json -rff target/jmh-result.json" \
  exec:exec
```

Input: **3,000,000 synthetic marks** (one in 20 is a 2–6 token mark), 3,450,000 distinct tokens,
3,600,000 keys. Heap: `-Xms4g -Xmx4g -XX:+AlwaysPreTouch` (4096 MB); 377 MB used after the build
(after GC; the build scaffolding itself peaks near 3.5 GB). Index build: 7.1–7.6 s in the refreshed run.

One listing scan = a 60-token listing: every 1- to 6-token window looked up exactly, then every
token goes through the exact + symmetric-delete fuzzy + phonetic candidate union. p50/p95 come from
the JMH sample-mode JSON (`primaryMetric.scorePercentiles`), 36 samples.

| Benchmark | Result |
|---|---|
| exact lookup | 0.055 µs/op |
| fuzzy lookup (one token) | 2.42 µs/op |
| full listing scan (60 tokens, all 1–6 word windows, candidate union) | mean 85.46 ms, **p50 84.54 ms**, **p95 90.90 ms** |

The refreshed scan includes Double Metaphone key generation and phonetic candidate postings in addition
to fuzzy verification. These values are the pre-optimization phonetic regression baseline. The benchmark
exists to catch a 25%+ change over time, not as a PR gate (matcher-test-strategy.v1.md section 4).

### Step 4 — phonetic candidate scan regression and fix

Recorded on 2026-12-15 with the same 3,000,000-mark index, JDK 21.0.12.1, 4 GB heap and one fork.
The final path precomputes each listing token's Double Metaphone keys once, partitions phonetic rows by
code/skeleton-length/first-letter sub-key, skips exact/common/short tokens, and directly verifies
oversized sub-keys without dropping them. The final listing has 20 exact-hit tokens, 20 one-edit tokens,
10 short tokens (`the`) and 10 common tokens (`market`); this makes the required skip paths measurable.
The index remains 3,000,000 records, 3,450,000 tokens and 3,600,000 keys.

| Metric | Before optimization | Capped-skip optimization | Final lossless path |
|---|---:|---:|---:|
| Heap used after build | 377 MB | 412 MB | 477 MB |
| Full listing mean | 85.46 ms | 4.466564 ms | 3.883904 ms |
| Full listing p50 | 84.54 ms | **4.390912 ms** | **3.641344 ms** |
| Full listing p95 | 90.90 ms | **5.350195 ms** | **5.111808 ms** |

Candidate postings per listing token came from the final run's 60-token diagnostic. The capped path is
the measured scan path; its candidate union is lossless even when an individual phonetic sub-key is over
128 postings.

| Candidate path | Uncapped | Capped at 128 |
|---|---:|---:|
| Exact | 20/60 = 0.33/token | 20/60 = 0.33/token |
| Symmetric-delete fuzzy | 2,176/60 = 36.27/token | 2,176/60 = 36.27/token |
| Phonetic | 26,767/60 = 446.12/token | 26,767/60 = 446.12/token |

The final run performed 20 phonetic lookups, encountered 30 over-cap sub-keys, directly verified 2,689
postings, and dropped **0 keys**. It skipped 20 exact-hit, 10 short and 10 common-word phonetic lookups.
The 3M setup planted 50 real-shaped marks and reported planted recall **50/50**, with 0 dropped keys.
`PhoneticCappedRecallTest` repeats the 50-query recall gate at 300,000 marks.

## Step 4 — sound-alike, common-word filter and phrase matcher

Recorded on 2026-12-15. The signals are `SoundAlikeMatcher` (Double Metaphone max code length 8,
visual-skeleton edit distance, common-word gate, mark length at least 4), `CommonWordFilter` (SCOWL
2020.12.07 size 60, lower-case entries only, famous single-token marks subtracted, slang added) and
`PhraseMatcher` (whole phrase only; a word-order variant is a separate match type at lower confidence;
a disclaimed part never matches alone).

`FuzzyGoldenDataTest` with the signals on the span-aligned path:

| Metric | Before Step 4 | After Step 4 |
|---|---|---|
| Flagged retrieved (index headline) | 149/149 | 149/149 |
| Span-aligned window retrieval on flagged rows | 142/149 | **145/149** |

The index-only candidate report is intentionally broader than final sound-alike verification; the
four remaining span-aligned rows need the scoring step. The flagged retrieval headline remains
149/149, with no rows added to `fuzzy-known-gaps.jsonl`.

Focused tests: `SoundAlikeMatcherTest` 11, `CommonWordFilterTest` 7, `PhraseMatcherTest` 9, all
passing. The filter is applied only to fuzzy and sound-alike candidates; exact and plural-strip
retrieval run before it.

## Step 5a — shadow baseline before Step 5b rules

Recorded on 2026-12-16 on branch `feature/package-b-step5-scoring` with `GoldenHarnessTest`
(`.\mvnw.cmd -B -pl trademark-scanner -Dtest=GoldenHarnessTest test`) using the brand register and
default Step 5 scorer (no Step 5b rules yet). Shadow comparison old `TrademarkScanner` vs new
`Step5Scorer`.

### Layer 1 — must-catch shadow

| Metric | Value |
|---|---:|
| Total must-catch | 191 |
| Old pass (not in known-gaps) | 136 |
| New pass (not in known-gaps) | 135 |
| Known gaps | 34 |
| Old unexpected fails (missed by both) | 0 |

| case_type | Old pass | New pass | Known gaps |
|---|---:|---:|---:|
| character_or_franchise | 31 | 25 | 12 |
| famous_mark_direct | 39 | 36 | 5 |
| famous_mark_hidden | 43 | 36 | 0 |
| lookalike_spelling | 16 | 35 | 6 |
| sports_college | 7 | 3 | 11 |

### Layer 2 — per-case_type shadow

| case_type | Recall Cần sửa ngay old | new | FP Ổn old | new | Must-catch old/new | Known gaps |
|---|---:|---:|---:|---:|---:|---:|
| blank | 43.8% | 46.9% | 28.1% | 28.1% | 0/0 | 0 |
| character_or_franchise | 72.1% | 58.1% | n/a | n/a | 31/25 | 12 |
| clean_original | n/a | n/a | 17.6% | 11.4% | 0/0 | 0 |
| common_phrase_registered | 100.0% | 50.0% | 33.3% | 0.0% | 0/0 | 0 |
| descriptive_use | n/a | n/a | n/a | n/a | 0/0 | 0 |
| famous_mark_direct | 86.7% | 80.0% | n/a | n/a | 39/36 | 5 |
| famous_mark_hidden | 100.0% | 83.7% | n/a | n/a | 43/36 | 0 |
| generic_word_trap | n/a | n/a | 100.0% | 100.0% | 0/0 | 0 |
| lookalike_spelling | 38.1% | 83.3% | n/a | n/a | 16/35 | 6 |
| person_name | 8.6% | 8.6% | 6.3% | 6.3% | 0/0 | 0 |
| quote_lyric | 11.1% | 11.1% | n/a | n/a | 0/0 | 0 |
| sports_college | 34.9% | 20.9% | n/a | n/a | 7/3 | 11 |
| **aggregate** | **54.0%** | **52.8%** | **38.5%** | **34.6%** | **136/135** | **34** |

Gate check at Step 5a: old vs new must-catch differs by 22 OLD-pass/NEW-fail regressions
(recorded in the Step 5b regression record), so the new scorer is not wired as the default. The
default scorer was not changed.

## Step 5b — contextual scoring shadow baseline

Recorded on 2026-12-16 from `GoldenHarnessTest` after the W1–W7, step-6 lexicon,
sports-team, event-term, and DEAD-status extensions. The old `TrademarkScanner`
and new `Step5Scorer` ran side by side; the default scorer was not changed.

### Layer 1 — must-catch shadow

| Metric | Old | New |
|---|---:|---:|
| Total must-catch | 191 | 191 |
| Passing (not in known-gaps) | 136 | 168 |
| Known gaps | 23 | 23 |
| Unexpected fails | 0 | 0 |

| case_type | Old pass | New pass | Known gaps |
|---|---:|---:|---:|
| character_or_franchise | 31 | 32 | 11 |
| famous_mark_direct | 39 | 40 | 5 |
| famous_mark_hidden | 43 | 43 | 0 |
| lookalike_spelling | 16 | 38 | 4 |
| sports_college | 7 | 15 | 3 |

### Layer 2 — per-case_type shadow

| case_type | Recall Cần sửa ngay old | new | FP Ổn old | new | Must-catch old/new | Known gaps |
|---|---:|---:|---:|---:|---:|---:|
| blank | 43.8% | 53.1% | 28.1% | 6.3% | 0/0 | 0 |
| character_or_franchise | 72.1% | 74.4% | n/a | n/a | 31/32 | 11 |
| clean_original | n/a | n/a | 17.6% | 11.4% | 0/0 | 0 |
| common_phrase_registered | 100.0% | 100.0% | 33.3% | 0.0% | 0/0 | 0 |
| descriptive_use | n/a | n/a | n/a | n/a | 0/0 | 0 |
| famous_mark_direct | 86.7% | 88.9% | n/a | n/a | 39/40 | 5 |
| famous_mark_hidden | 100.0% | 100.0% | n/a | n/a | 43/43 | 0 |
| generic_word_trap | n/a | n/a | 100.0% | 100.0% | 0/0 | 0 |
| lookalike_spelling | 38.1% | 90.5% | n/a | n/a | 16/38 | 4 |
| person_name | 8.6% | 11.4% | 6.3% | 6.3% | 0/0 | 0 |
| quote_lyric | 11.1% | 11.1% | n/a | n/a | 0/0 | 0 |
| sports_college | 34.9% | 60.5% | n/a | n/a | 7/15 | 3 |
| **aggregate** | **54.0%** | **66.4%** | **38.5%** | **32.2%** | **136/168** | **23** |

`newScorerMissesNoIdOldScorerCatches` passed: there were no old-pass/new-fail IDs.
The working `known-gaps.jsonl` contains 23 IDs; no IDs were added and nine IDs
were removed after passing.

## Step 5c — three weak spots (new scorer only)

Recorded on 2026-12-16 from `GoldenHarnessTest` after three targeted fixes. The default scorer
was not changed; `newScorerMissesNoIdOldScorerCatches` kept passing throughout.

1. **generic_word_trap** (FP 100% → target ≤20%): the step-6 lexicon's "no cue either way" default
   forced `Nên xem` for every lexicon-covered mark, which ran ahead of W3 for common dictionary
   words that also carry a step-6 entry (Target, Delta, Coach, Jaguar, Puma, ...) — most of the 66
   false positives. Both the step-6 no-cue branch and the plain single-SCOWL-word branch now share
   one W3 outcome: a known enforcer or a recent class-25 filing keeps `Nên xem`, otherwise `Ổn`.
2. **person_name** (recall 11.4% → target: correct tiering): `Step5bExtension` now accepts the
   existing `FamousEntityLookup` and scans every 1-4 token window of the listing for a
   `FamousEntity.Kind.CELEBRITY` hit, independent of any catalog match (a name is a publicity
   right, never a trademark registration). A bare celebrity name is at least `Nên xem`; an
   image/likeness or official/signature cue raises it to `Cần sửa ngay`. An ordinary non-famous
   name stays `Ổn`.
3. **quote_lyric** (recall 11.1% → target: correct tiering): no lyric database exists in this
   repository, so this adds an extension point only — `SongLyricLookup` (read-only port, `EMPTY`
   default) and `SongLyricEntry` (`TITLE` or `LYRIC_LINE`). `Step5bExtension` scans every 1-12
   token window: a bare song title is `Nên xem` (titles are not copyrightable but often
   registered); a verbatim lyric line is `Cần sửa ngay`, with the longer lyric-line span winning
   over an embedded title prefix. The shadow harness backs this with a small synthetic song list
   (18 titles, 18 lyric lines) that mirrors the golden set's fixtures — this is test-only data, not
   a shipped catalog.

### Layer 1 — must-catch shadow (unchanged by Step 5c)

| Metric | Old | New |
|---|---:|---:|
| Total must-catch | 191 | 191 |
| Passing (not in known-gaps) | 136 | 168 |
| Known gaps | 23 | 23 |
| Unexpected fails | 0 | 0 |

| case_type | Old pass | New pass | Known gaps |
|---|---:|---:|---:|
| character_or_franchise | 31 | 32 | 11 |
| famous_mark_direct | 39 | 40 | 5 |
| famous_mark_hidden | 43 | 43 | 0 |
| lookalike_spelling | 16 | 38 | 4 |
| sports_college | 7 | 15 | 3 |

None of the three fixes touch a must-catch id: the known-gaps count and the old/new pass counts
per case_type are identical to the Step 5b baseline.

### Layer 2 — shadow tables (production-equivalent is the headline)

The shared USPTO/reference-register input remains the synthetic test register in both tables.
Only `FamousEntityLookup` and `SongLyricLookup` differ. The fixture table reproduces the
hand-authored celebrity and song lists selected from golden cases; its `person_name` and
`quote_lyric` results are circular fixture checks, not recall estimates. The headline is the
production-equivalent table: V87 creates the `famous_entity` schema, but this repository ships no
populated Wikidata bundle or title list, and no song catalog. Its production lookups are therefore
`FamousEntityLookup.EMPTY` and `SongLyricLookup.EMPTY`.

| Production-equivalent (headline) | Recall Cần sửa ngay old | new | FP Ổn old | new | Must-catch old/new | Known gaps |
|---|---:|---:|---:|---:|---:|---:|
| (blank case_type) | 43.8% | 35.9% | 28.1% | 0.0% | 0/0 | 0 |
| character_or_franchise | 72.1% | 16.3% | n/a | n/a | 31/7 | 11 |
| clean_original | n/a | n/a | 17.6% | 0.0% | 0/0 | 0 |
| common_phrase_registered | 100.0% | 33.3% | 33.3% | 0.0% | 0/0 | 0 |
| descriptive_use | n/a | n/a | n/a | n/a | 0/0 | 0 |
| famous_mark_direct | 86.7% | 33.3% | n/a | n/a | 39/15 | 5 |
| famous_mark_hidden | 100.0% | 32.6% | n/a | n/a | 43/14 | 0 |
| generic_word_trap | n/a | n/a | 100.0% | 9.5% | 0/0 | 0 |
| lookalike_spelling | 38.1% | 31.0% | n/a | n/a | 16/13 | 4 |
| person_name | 8.6% | 2.9% | 6.3% | 0.0% | 0/0 | 0 |
| quote_lyric | 11.1% | 0.0% | n/a | n/a | 0/0 | 0 |
| sports_college | 34.9% | 32.6% | n/a | n/a | 7/13 | 3 |
| **aggregate** | **54.0%** | **26.3%** | **38.5%** | **2.3%** | **136/62** | **23** |

| Fixture (circular diagnostic) | Recall Cần sửa ngay old | new | FP Ổn old | new | Must-catch old/new | Known gaps |
|---|---:|---:|---:|---:|---:|---:|
| (blank case_type) | 43.8% | 54.7% | 28.1% | 0.0% | 0/0 | 0 |
| character_or_franchise | 72.1% | 74.4% | n/a | n/a | 31/32 | 11 |
| clean_original | n/a | n/a | 17.6% | 2.3% | 0/0 | 0 |
| common_phrase_registered | 100.0% | 100.0% | 33.3% | 0.0% | 0/0 | 0 |
| descriptive_use | n/a | n/a | n/a | n/a | 0/0 | 0 |
| famous_mark_direct | 86.7% | 88.9% | n/a | n/a | 39/40 | 5 |
| famous_mark_hidden | 100.0% | 100.0% | n/a | n/a | 43/43 | 0 |
| generic_word_trap | n/a | n/a | 100.0% | **14.9%** | 0/0 | 0 |
| lookalike_spelling | 38.1% | 90.5% | n/a | n/a | 16/38 | 4 |
| person_name | 8.6% | **100.0%** | 6.3% | **0.0%** | 0/0 | 0 |
| quote_lyric | 11.1% | **100.0%** | n/a | n/a | 0/0 | 0 |
| sports_college | 34.9% | 60.5% | n/a | n/a | 7/15 | 3 |
| **aggregate** | **54.0%** | **80.5%** | **38.5%** | **5.0%** | **136/168** | **23** |

The headline is production-equivalent: new recall is 26.3% and new false-positive rate is 2.3%.
The fixture-only 100% values for `person_name` and `quote_lyric` are not production
measurements. The title-list loader accepts `title,artist,source`; its test data is synthetic and
contains no lyric lines. Song titles alone remain `Nên xem`. No lawful bulk source for lyric lines
is used or downloaded; production lyric lookup stays `EMPTY`.

`generic_word_trap` FP landed at 9.5% production-equivalent (fixture: 14.9%; target ≤20%, down
from 100%). The 10 remaining fixture false positives are famous-mark-floor and merch-group-floor
rows (`R3_FAMOUS_MARK/W7`, `R4_MERCH_GROUP`), not SCOWL/no-cue rows, and are outside this item's
scope.

One pre-existing non-must-catch regression surfaced by this diagnostic: `HARD-052`
(`amazon-us-pod-hard-150.v1.1.jsonl`, group `4_multi_owner_word`, mark "ATLAS", expected
`Nên xem`) now scores `Ổn`. Its old `Nên xem` came from the same blanket step-6/W3 "no cue"
default that generic_word_trap item 1 narrowed; its stated rationale is multi-owner ambiguity
alone (no known enforcer, no recent filing, no owner cue), which W3 as specified does not treat
as an exception. Flagged here rather than special-cased, since `HARD-052` is not in
`must-catch.jsonl` or `known-gaps.jsonl` and fixing it would mean re-widening the exact default
generic_word_trap needed narrowed.

### Remaining known gaps by case_type (unchanged — Step 5c did not touch these)

| case_type | Count | One-line reason |
|---|---:|---|
| character_or_franchise | 11 | Bare character/franchise names and catchphrases (Charizard, Darth Vader, Peter Parker, Baby Yoda Grogu, Gotta Catch Em All, Iron Throne, Hogwarts School, Beatles Yellow Submarine, Doh Simpsons) are not in the shipped step-6/franchise lexicon or the shadow famous-phrase list, so no signal fires. |
| famous_mark_direct | 5 | Brand slogans and nicknames (Just Do It, Taste the Feeling, Swoosh Life, Ice Cold Coke, Big Mac) are not in the shadow famous-phrase list; this is lexicon breadth, not a scoring rule gap. |
| lookalike_spelling | 4 | Misspelled or letter-spaced variants of a famous mark (Harrry Potter, N I K E) fall outside the fuzzy/symmetric-delete index's retrieval distance, so the candidate is never generated for scoring. |
| sports_college | 3 | Colloquial team nicknames (Barca, Dub Nation, Man United) are not in the shipped `SportsTeams` lexicon. |

All four rows are retrieval/lexicon-coverage gaps (which specific names were curated into the
shipped lists), not the three weak spots this session targeted. They are candidates for the next
session (5d: lexicon/retrieval breadth), alongside W1–W7 extension, step-6 context lexicons and
sports teams already noted as out of scope for 5c.

### Remaining 23 known gaps — data coverage

This is the historical Step 5c assessment, recorded before the packaged snapshot below existed.
Its source statements are possibilities, not claims about current shipped-data coverage; see
Step 5d below for the refreshed per-gap assessment. A source helps only when its exact label/alias
or registered mark is imported and candidate retrieval can reach it.

| Gap | Mark | Production data/source coverage |
|---|---|---|
| TM-0033 | Barca | Wikidata could cover it if the sports-team entity includes this nickname; otherwise add the nickname to `SportsTeams`. An exact USPTO registration could also help. |
| TM-0044 | Charizard | A Wikidata character/franchise entity or alias could cover the name; no populated entity bundle currently ships. An exact USPTO registration is another possible source. |
| TM-0069 | Doh Simpsons | Wikidata may identify The Simpsons, but not the catchphrase/composite by default; needs a phrase/catchphrase alias source or an exact USPTO registration. |
| TM-0084 | Beatles Yellow Submarine | Wikidata can identify the band or title separately, but the composite needs a matching alias/phrase entry or exact USPTO registration. |
| TM-0109 | Ice Cold Coke | Needs an exact USPTO phrase record or curated Coca-Cola slogan/alias data; a Wikidata Coca-Cola entity alone does not cover this phrase. |
| TM-0124 | Baby Yoda Grogu | Wikidata character aliases for “Baby Yoda” and “Grogu” could cover the components; an exact USPTO registration could also help. |
| TM-0148 | Harrry Potter | Canonical USPTO/Wikidata spellings do not cover this typo unless the typo itself is an imported alias/mark; missing typo-tolerant candidate retrieval or a curated typo alias. |
| TM-0194 | Swoosh Life | Needs an exact USPTO phrase record or curated Nike slogan/phrase data; a Wikidata Nike entity alone is insufficient. |
| TM-0200 | Dub Nation | Wikidata could cover it only with this team nickname as an alias; otherwise add it to the sports-team nickname lexicon. An exact USPTO registration could help. |
| TM-0203 | Hogwarts School | A Wikidata Hogwarts entity could cover an exact label/alias; otherwise needs a franchise phrase alias or exact USPTO registration. |
| TM-0205 | N I K E | Nike may exist in USPTO/Wikidata data, but the spaced form is not retrieved; missing whitespace-folded candidate retrieval or a curated normalized alias. |
| TM-0208 | Peter Parker | A Wikidata character entity/alias could cover this name when included in the imported bundle; no populated bundle currently ships. |
| TM-0240 | Big Mac | An exact USPTO product-mark record could cover it if present in the loaded catalog; a Wikidata McDonald’s entity does not guarantee this product name. |
| TM-0250 | Taste the Feeling | Needs an exact USPTO slogan record or curated slogan alias; Wikidata entity data alone does not cover it. |
| TM-0297 | Darth Vader | A Wikidata character entity/alias could supply the missing signal if included in the imported bundle; no populated bundle currently ships. |
| TM-0318 | Man United | Wikidata could cover it if the team has this alias; otherwise add the nickname to the sports-team lexicon. An exact USPTO registration could help. |
| TM-0331 | Gotta Catch Em All | Needs an exact USPTO phrase record or curated Pokémon catchphrase alias; a Wikidata Pokémon entity alone does not guarantee the phrase match. |
| TM-0336 | Harrry Potter | Same source gap as TM-0148: canonical data does not cover the typo without a typo alias or improved typo retrieval. |
| TM-0360 | Just Do It | An exact USPTO slogan record could cover it if present in the loaded catalog; a Wikidata Nike entity alone is insufficient. |
| TM-0384 | Iron Throne | Wikidata could help if this named franchise object is included as a label/alias; otherwise needs a franchise phrase alias or exact USPTO registration. |
| PM-0047 | Darth Vader | Duplicate golden case of TM-0297; same potential Wikidata character entity/alias source. |
| PM-0077 | N I K E | Duplicate spaced-mark case of TM-0205; same whitespace-folded retrieval/alias source is missing. |
| PM-0178 | Gotta Catch Em All | Duplicate phrase case of TM-0331; same USPTO phrase record or curated catchphrase alias source is missing. |

## Step 5d — seeded JUnit properties and packaged Wikidata snapshot

Recorded on 2026-12-16 from `GoldenHarnessTest` after replacing jqwik properties with seeded JUnit
repetitions and loading the packaged famous-entity snapshot. The golden set is not an input to the
snapshot builder. The default scorer remains unchanged, and
`newScorerMissesNoIdOldScorerCatches` stays green.

The 14 former jqwik properties still execute 12,600 seeded cases (1,000 per normalizer property;
300 each for exact and fuzzy lookup). The focused suite now reports 12,632 total executions,
including the three new snapshot tests.

### Packaged production data

[`scripts/build-famous-entities.py`](../../scripts/build-famous-entities.py) retrieves a CC0 Wikidata
subset and writes `trademark-scanner/src/main/resources/matching/famous-entities.v1.jsonl`. It
selects entities by Wikidata class and occupation, then retrieves English aliases. The committed
snapshot is 65,862 bytes, with 238 entities: 86 celebrities, 54 brands, 53 franchises, 40 sports
teams, and 5 characters. Its version is `wikidata-cc0-2026-12-16`; SHA-256 is
`d0a135d8fb814f41c9f235faf6f7b4f639554034e28f15208a3f2e22c6f05a2a`.

The harness's production-equivalent table uses this snapshot and `SongLyricLookup.EMPTY`. Both
tables still use the same synthetic trademark register, so the results do not claim production
USPTO-catalog coverage. The fixture table additionally uses the golden-derived hand-written
celebrity and song lists and is diagnostic only.

The title-list loader accepts `title,artist,source`; its test list is synthetic and is not a
production catalog. A title alone remains `Nên xem`. No lawful bulk source for lyric lines is used;
production lyric lookup remains empty.

### Layer 1 — must-catch

| Metric | Old scorer | New scorer |
|---|---:|---:|
| Total must-catch | 191 | 191 |
| Passing (not in known-gaps) | 136 | 168 |
| Known gaps | 23 | 23 |
| Unexpected fails | 0 | 0 |

| case_type | Old pass | New pass | Known gaps |
|---|---:|---:|---:|
| character_or_franchise | 31 | 32 | 11 |
| famous_mark_direct | 39 | 40 | 5 |
| famous_mark_hidden | 43 | 43 | 0 |
| lookalike_spelling | 16 | 38 | 4 |
| sports_college | 7 | 15 | 3 |

### Layer 2 — shadow tables (production-equivalent is the headline)

| Production-equivalent (headline) | Recall Cần sửa ngay old | new | FP Ổn old | new | Must-catch old/new | Known gaps |
|---|---:|---:|---:|---:|---:|---:|
| (blank case_type) | 43.8% | 37.5% | 28.1% | 0.0% | 0/0 | 0 |
| character_or_franchise | 72.1% | 25.6% | n/a | n/a | 31/11 | 11 |
| clean_original | n/a | n/a | 17.6% | 0.0% | 0/0 | 0 |
| common_phrase_registered | 100.0% | 33.3% | 33.3% | 0.0% | 0/0 | 0 |
| descriptive_use | n/a | n/a | n/a | n/a | 0/0 | 0 |
| famous_mark_direct | 86.7% | 46.7% | n/a | n/a | 39/21 | 5 |
| famous_mark_hidden | 100.0% | 48.8% | n/a | n/a | 43/21 | 0 |
| generic_word_trap | n/a | n/a | 100.0% | 9.5% | 0/0 | 0 |
| lookalike_spelling | 38.1% | 47.6% | n/a | n/a | 16/20 | 4 |
| person_name | 8.6% | 28.6% | 6.3% | 50.0% | 0/0 | 0 |
| quote_lyric | 11.1% | 0.0% | n/a | n/a | 0/0 | 0 |
| sports_college | 34.9% | 32.6% | n/a | n/a | 7/13 | 3 |
| **aggregate** | **54.0%** | **36.3%** | **38.5%** | **5.0%** | **136/86** | **23** |

| Fixture (circular diagnostic) | Recall Cần sửa ngay old | new | FP Ổn old | new | Must-catch old/new | Known gaps |
|---|---:|---:|---:|---:|---:|---:|
| (blank case_type) | 43.8% | 54.7% | 28.1% | 0.0% | 0/0 | 0 |
| character_or_franchise | 72.1% | 74.4% | n/a | n/a | 31/32 | 11 |
| clean_original | n/a | n/a | 17.6% | 2.3% | 0/0 | 0 |
| common_phrase_registered | 100.0% | 100.0% | 33.3% | 0.0% | 0/0 | 0 |
| descriptive_use | n/a | n/a | n/a | n/a | 0/0 | 0 |
| famous_mark_direct | 86.7% | 88.9% | n/a | n/a | 39/40 | 5 |
| famous_mark_hidden | 100.0% | 100.0% | n/a | n/a | 43/43 | 0 |
| generic_word_trap | n/a | n/a | 100.0% | 14.9% | 0/0 | 0 |
| lookalike_spelling | 38.1% | 90.5% | n/a | n/a | 16/38 | 4 |
| person_name | 8.6% | 100.0% | 6.3% | 0.0% | 0/0 | 0 |
| quote_lyric | 11.1% | 100.0% | n/a | n/a | 0/0 | 0 |
| sports_college | 34.9% | 60.5% | n/a | n/a | 7/15 | 3 |
| **aggregate** | **54.0%** | **80.5%** | **38.5%** | **5.0%** | **136/168** | **23** |

The headline is the snapshot-backed production-equivalent result: new recall **36.3%**, new false
positive rate **5.0%**. The fixture-only `person_name` and `quote_lyric` recall of 100% is circular,
not a production estimate. `person_name` false positives are 50.0% in the production-equivalent
run; `quote_lyric` recall is 0.0%. The must-catch known-gap set remains at 23, with no additions.
One separate diagnostic remains: `HARD-052` is an old-pass/new-fail (`Nên xem` → `Ổn`), outside the
must-catch and known-gap sets.

### Remaining 23 known gaps — shipped-source coverage

The following checks use exact normalized 1–4 token lookup windows against the packaged snapshot's
labels and aliases. Only `Big Mac` has an exact lookup window. A Wikidata identity/fame hit is not
proof of trademark registration; a USPTO record can support a registration-based result only if the
exact mark is present in the loaded catalog and candidate retrieval reaches it. No full production
USPTO export was used in this harness.

| Gap | Mark | Coverage in shipped snapshot / remaining source |
|---|---|---|
| TM-0033 | Barca | No exact team-name or nickname window. Needs a sports-team nickname alias/lexicon entry; an exact loaded USPTO mark could also provide a candidate. |
| TM-0044 | Charizard | No exact character window. Needs a Wikidata character label/alias in the imported subset or an exact loaded USPTO mark. |
| TM-0069 | Doh Simpsons | No exact phrase window. Needs a catchphrase/composite alias source; a Simpsons entity alone is insufficient. An exact USPTO phrase record could provide a candidate. |
| TM-0084 | Beatles Yellow Submarine | No exact composite window. Needs a phrase alias covering the combined wording or an exact USPTO phrase record. |
| TM-0109 | Ice Cold Coke | No exact phrase window. Needs curated Coca-Cola slogan/phrase data or an exact USPTO phrase record. |
| TM-0124 | Baby Yoda Grogu | No exact character/alias window. Needs a character alias source covering the queried forms or an exact USPTO mark. |
| TM-0148 | Harrry Potter | No exact typo window. Needs typo-tolerant candidate retrieval or a curated typo alias; canonical Wikidata/USPTO spellings alone do not cover it. |
| TM-0194 | Swoosh Life | No exact phrase window. Needs Nike slogan/phrase data or an exact USPTO phrase record. |
| TM-0200 | Dub Nation | No exact team-nickname window. Needs a sports-team nickname alias/lexicon entry or an exact USPTO mark. |
| TM-0203 | Hogwarts School | No exact phrase window. Needs a Hogwarts phrase alias or an exact USPTO mark. |
| TM-0205 | N I K E | No exact spaced-form window. Needs whitespace-folded candidate retrieval or a spaced alias; a canonical `NIKE` record alone is not enough unless normalization reaches it. |
| TM-0208 | Peter Parker | No exact character window. Needs a Peter Parker Wikidata label/alias in the imported subset or an exact USPTO mark. |
| TM-0240 | Big Mac | Exact Wikidata brand label is present, but that famous-entity signal does not establish registration or meet this case's expected tier. Needs an exact loaded USPTO mark or a separately justified scoring signal. |
| TM-0250 | Taste the Feeling | No exact phrase window. Needs Coca-Cola slogan/phrase data or an exact USPTO phrase record. |
| TM-0297 | Darth Vader | No exact character window. Needs a Wikidata character label/alias in the imported subset or an exact USPTO mark. |
| TM-0318 | Man United | No exact team-nickname window. Needs a Manchester United nickname alias/lexicon entry or an exact USPTO mark. |
| TM-0331 | Gotta Catch Em All | No exact catchphrase window. Needs curated Pokémon phrase data or an exact USPTO phrase record. |
| TM-0336 | Harrry Potter | Same missing typo alias/retrieval coverage as TM-0148. |
| TM-0360 | Just Do It | No exact phrase window. Needs Nike slogan data or an exact USPTO phrase record. |
| TM-0384 | Iron Throne | No exact named-object window. Needs a franchise object/phrase alias or an exact USPTO mark. |
| PM-0047 | Darth Vader | Duplicate case of TM-0297; same missing character alias or exact USPTO mark. |
| PM-0077 | N I K E | Duplicate case of TM-0205; same whitespace-folded retrieval or spaced-alias gap. |
| PM-0178 | Gotta Catch Em All | Duplicate case of TM-0331; same missing catchphrase alias or exact USPTO phrase record. |


## Step 5e: phrase retrieval and the 4,599-entity snapshot

Recorded on 2026-12-17 on `feature/package-b-finish`. `famous-entities.v1.jsonl` (238 entities) is replaced by
`famous-entities.v2.jsonl.gz`: 168,795 bytes, 4,599 entities (684 brands, 1,276 celebrities, 1,073 characters,
375 franchises, 1,191 sports teams), version `wikidata-cc0-2026-12-17`, SHA-256
`d16b8dd4043b57e928a972248a8ca8c3b1a8074f8e4232a6737dd5516a262b98`. Sitelink thresholds are in
[`scripts/build-famous-entities.py`](../../scripts/build-famous-entities.py). `known-gaps.jsonl` went from 23 to 19 ids.

The production-equivalent numbers, the confusion matrix and the Step 6 decision (the old scanner stays the default)
are in [v1-report.md](v1-report.md).

## Step 6 shared-reference release validation

The measurements above record the original register and historical shadow methodology. The
current comparison builds both engines from the normalized, deduplicated display marks in
`eval/synthetic/reference-register.txt`. The shared source has no row-level status, class,
owner, goods, serial, date, or fame metadata. Both adapters leave those fields absent. Step5
uses the packaged famous-entity lookup and shipped extensions with empty lyric and enforcer
lookups. The golden labels and known-gap inputs are unchanged.

Run the diagnostic report with `./mvnw -B -pl trademark-scanner -am -Dtest=GoldenHarnessTest test`.
Run the strict synthetic release evaluation with:

```bash
./mvnw -B -pl trademark-scanner -am \
  -Dtest=GoldenHarnessTest#productionEquivalentSyntheticReleaseReadiness \
  -Dmatching.release.strict=true test
```

Read `trademark-scanner/target/production-equivalent-synthetic.json` for the decision and failure
reasons. The historical comparison is written to `trademark-scanner/target/historical-golden-report.json`. Strict mode exits nonzero on a failed gate. Ordinary tests still run the comparison and
report NO-GO as a release decision while retaining the fixture regression protections.

The release test uses the stricter of the shared old result and the historical thresholds
(183 high-risk hits out of 339 and at most 116 false positives out of 301). Every golden
old-correct/new-wrong outcome is prohibited. Every must-catch row outside the existing gap list
must receive its expected label. The gap list may shrink from 19 and passing gaps are flagged.
The synthetic sets are development data previously inspected during tuning. The deployed catalog
and an independent holdout require separate evidence. See [the Step 6 report](v1-report.md).
