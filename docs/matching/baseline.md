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
3,600,000 keys. Heap: `-Xms4g -Xmx4g -XX:+AlwaysPreTouch` (4096 MB); 358 MB used after the build
(after GC; the build scaffolding itself peaks near 3.5 GB). Index build: 4.1–4.4 s.

One listing scan = a 60-token listing: every 1- to 6-token window looked up exactly, then every
token looked up in the fuzzy (symmetric-delete) index. p50/p95 come from the JMH sample-mode JSON
(`primaryMetric.scorePercentiles`), 684 samples.

| Benchmark | Result |
|---|---|
| exact lookup | 0.057 µs/op |
| fuzzy lookup (one token) | 2.36 µs/op |
| full listing scan (60 tokens, all 1–6 word windows) | mean 4.43 ms, **p50 4.18 ms**, **p95 6.30 ms** |

The scan cost is dominated by fuzzy verification of 6-letter tokens: deleting one character from a
token in a dense 6-letter space reaches about 130 candidates for verification. This is the shape of
the index, not a regression; the benchmark exists to catch a 25%+ change over time, not as a PR gate
(matcher-test-strategy.v1.md section 4).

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
| Span-aligned window retrieval on flagged rows | 142/149 | **144/149** |

The two recovered rows are the phonetic evasions `aur`/`air` and `ari`/`air` inside KESTREL AIR
(FT-049, FT-060). The five remaining rows need the scoring step: `mason` is a common word,
`airline` is not a Double Metaphone match, and the other listings have no token for the second mark
token at all.

Focused tests: `SoundAlikeMatcherTest` 11, `CommonWordFilterTest` 7, `PhraseMatcherTest` 9, all
passing. The filter is applied only to fuzzy and sound-alike candidates; exact and plural-strip
retrieval run before it.

