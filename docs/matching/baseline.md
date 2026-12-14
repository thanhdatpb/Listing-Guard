# Matching Core v1 — Golden Set Baseline

Recorded on 2026-12-14 from the **brand register** (synthetic brand marks, 400 main + 300 precision).

## Layer 1 — Must-catch (curated, per-case @ParameterizedTest)

Not yet extracted from the datasets. Will be a small JSONL (`must-catch.jsonl`) with 100% pass requirement.
Each case: input listing, expected level (Cần sửa ngay / Nên xem / Ổn), the exact mark text that must be caught.

## Layer 2 — Aggregate gate (golden set)

Run on `amazon-us-pod-400.v4.jsonl` (400 records) and `amazon-us-pod-300-precision.v4.jsonl` (300 records)
with the **brand register**. Metrics computed per level.

| Metric | Baseline (brand register, main 400) | Gate threshold |
|---|---|---|
| Recall **Cần sửa ngay** (label = Cần sửa ngay, scanner = Cần sửa ngay) | 134 / 238 = **56.3%** | Drop > 2 percentage points → FAIL |
| False-positive rate on **Ổn** (label = Ổn, scanner ≠ Ổn) | 18 / 54 = **33.3%** | Rise > 2 percentage points → FAIL |

### Per-case-type recall (brand register, main 400, label ≠ Ổn)

| case_type | total (label ≠ Ổn) | flagged at all | flagged on labelled text | Cần sửa ngay → Cần sửa ngay |
|---|---|---|---|---|
| character_or_franchise | 37 | 31 (84%) | 26 (70%) | 27 (73%) |
| common_phrase_registered | 36 | 10 (28%) | 6 (17%) | 6 (100%) |
| descriptive_use | 36 | 36 (100%) | 36 (100%) | — |
| famous_mark_direct | 37 | 32 (86%) | 30 (81%) | 31 (84%) |
| famous_mark_hidden | 37 | 37 (100%) | 37 (100%) | 37 (100%) |
| generic_word_trap | 24 | 24 (100%) | 24 (100%) | — |
| lookalike_spelling | 37 | 31 (84%) | 30 (81%) | 15 (41%) |
| person_name | 30 | 7 (23%) | 0 (0%) | 3 (10%) |
| quote_lyric | 36 | 7 (19%) | 2 (6%) | 2 (8%) |
| sports_college | 36 | 16 (44%) | 9 (25%) | 13 (43%) |

### False alerts on Ổn-labelled records (brand register, main 400)

| case_type | any alert | Cần sửa ngay alert | unique phrase any alert |
|---|---|---|---|
| all | 20/54 (37%) | 18/54 (33%) | 17/51 (33%) |
| clean_original | 7/36 (19%) | 5/36 (14%) | 7/36 (19%) |
| generic_word_trap | 12/12 (100%) | 12/12 (100%) | 9/9 (100%) |
| person_name | 1/6 (17%) | 1/6 (17%) | 1/6 (17%) |

### Top false positive causes (brand register, main 400)

| match | records |
|---|---|
| catalog_fuzzy: 'phone' ~ iPhone | 12 |
| catalog_exact: 'shell' ~ Shell | 6 |
| catalog_exact: 'boss' ~ Boss | 3 |
| catalog_exact: 'apple' ~ Apple | 2 |
| catalog_exact: 'coach' ~ Coach | 1 |
| catalog_exact: 'delta' ~ Delta | 1 |
| catalog_exact: 'everest' ~ Everest | 1 |
| catalog_exact: 'falcon' ~ Falcon | 1 |
| catalog_exact: 'orange' ~ Orange | 1 |
| catalog_exact: 'polo' ~ Polo | 1 |

---

## Precision set (300 records) — brand register

| Metric | Baseline (brand register, precision 300) |
|---|---|
| Recall **Cần sửa ngay** | 19 / 30 = **63.3%** |
| False-positive rate on **Ổn** | 75 / 210 = **35.7%** |

### Per-case-type recall (precision 300, label ≠ Ổn)

| case_type | total | flagged at all | flagged on labelled text | Cần sửa ngay → Cần sửa ngay |
|---|---|---|---|---|
| character_or_franchise | 6 | 4 (67%) | 3 (50%) | 4 (67%) |
| common_phrase_registered | 10 | 1 (10%) | 0 (0%) | — |
| descriptive_use | 15 | 15 (100%) | 15 (100%) | — |
| famous_mark_direct | 8 | 8 (100%) | 8 (100%) | 8 (100%) |
| famous_mark_hidden | 6 | 6 (100%) | 6 (100%) | 6 (100%) |
| generic_word_trap | 20 | 20 (100%) | 20 (100%) | — |
| lookalike_spelling | 5 | 3 (60%) | 3 (60%) | 1 (20%) |
| person_name | 5 | 0 (0%) | 0 (0%) | 0 (0%) |
| quote_lyric | 8 | 4 (50%) | 0 (0%) | — |
| sports_college | 7 | 2 (29%) | 0 (0%) | — |

### False alerts on Ổn-labelled records (precision 300)

| case_type | any alert | Cần sửa ngay alert | unique phrase any alert |
|---|---|---|---|
| all | 84/210 (40%) | 75/210 (36%) | 46/76 (61%) |
| clean_original | 24/140 (17%) | 15/140 (11%) | 19/43 (44%) |
| generic_word_trap | 60/60 (100%) | 60/60 (100%) | 27/27 (100%) |
| person_name | 0/10 (0%) | 0/10 (0%) | 0/6 (0%) |

---

## Hard set (150 records) — amazon-us-pod-hard-150.v1.1.jsonl

Not yet evaluated with the current scanner. Will be added to the harness in Step 1.

---

## find_conflicts.v1.2.py baseline

Run on the four datasets against labelling guideline v1.2:

```bash
python3 find_conflicts.v1.2.py --data-dir trademark-scanner/src/test/resources/matching
```

Expected: **0 conflicts** (all datasets already aligned to guideline v1.2).