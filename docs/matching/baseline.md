# Matching Core v1 — Golden Set Baseline

Recorded on 2026-12-14 from the **brand register** across all three golden sets (main 400 + precision 300 + hard 150).

## Layer 1 — Must-catch (curated, per-case @ParameterizedTest)

Not yet extracted from the datasets. Will be a small JSONL (`must-catch.jsonl`) with 100% pass requirement.
Each case: input listing, expected level (Cần sửa ngay / Nên xem / Ổn), the exact mark text that must be caught.

## Layer 2 — Aggregate gate (golden set)

Run on `amazon-us-pod-400.v4.jsonl` (400 records), `amazon-us-pod-300-precision.v4.jsonl` (300 records),
and `amazon-us-pod-hard-150.v1.1.jsonl` (150 records) with the brand register.
Metrics computed per level across all three sets combined.

| Metric | Baseline (brand register, all sets combined) | Gate threshold |
|---|---|---|
| Recall **Cần sửa ngay** (label = Cần sửa ngay, scanner = Cần sửa ngay) | **54.0%** | Drop > 2 percentage points → FAIL |
| False-positive rate on **Ổn** (label = Ổn, scanner ≠ Ổn) | **38.5%** | Rise > 2 percentage points → FAIL |

### Per-set breakdown (brand register)

| Set | Recall Cần sửa ngay | FP rate on Ổn |
|---|---|---|
| main 400 | 56.3% (134/238) | 33.3% (18/54) |
| precision 300 | 63.3% (19/30) | 35.7% (75/210) |
| hard 150 | TBD | TBD |

---

## find_conflicts.v1.2.py baseline

Run on the four datasets against labelling guideline v1.2:

```bash
python3 find_conflicts.v1.2.py --data-dir trademark-scanner/src/test/resources/matching
```

Expected: **0 conflicts** (all datasets already aligned to guideline v1.2).