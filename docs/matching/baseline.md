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

