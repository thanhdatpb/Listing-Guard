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