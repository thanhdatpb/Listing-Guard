# Slogans, product names and nicknames: before and after (2026-12-23)

`trademark-risk-2026-12f` (before) against `trademark-risk-2026-12g` (after), [ADR-122](../adr/ADR-122-slogans-and-nicknames.md). Reproduce:

```bash
./mvnw -B -pl trademark-scanner -am -Dtest=PhraseListMeasureTest -Dsurefire.failIfNoSpecifiedTests=false test   # target/phrase-list-measure.md
```

## How to read it

- The sets, texts, registers and columns are those of [the report on well-known names](famous-names-2026-12-22.md). The register `empty` is a catalog without
  marks: everything it shows comes from the lists of names alone.
- The held-out sets (`heldout-*`) are measured for the totals only. No entry was chosen, changed or left out by looking at them, and the names behind their
  changes are not listed here.
- The five open sets were in reach when the list was written, and the task names eight of their gaps, so their numbers are not an independent measurement.
- Every row is one text on its own. That a cue in the title raises a phrase on the picture of the same listing does not show here; it has tests of its own.

**Gate: passed.** Rows labelled "Ổn" rise to "Cần sửa ngay" by 0 points (allowed: 0) and to "Nên xem" by 0 points (allowed: 2) in every open set, text and
register. The held-out sets show the same. No row gets a lower level.

## Known gaps closed

`TM-0033` (Barça), `TM-0200` (Dub Nation), `TM-0240` (Big Mac), `TM-0250` (Taste the Feeling), `TM-0318` (Man United), `TM-0331` and `PM-0178` (Gotta Catch 'Em
All), `TM-0360` (Just Do It) and `TM-0384` (Iron Throne) are removed from `known-gaps.jsonl` (13 to 4). `TM-0084`, `TM-0109`, `TM-0194` and `TM-0208` stay: their
rows ask for "Cần sửa ngay" and get "Nên xem".

## Levels

### Register `empty`

| Set | Text | Label | Rows | Before: now / watch / ok | After: now / watch / ok | Lower | Higher |
| --- | --- | --- | --- | --- | --- | --- | --- |
| amazon-us-pod-400.v4 | fields | Cần sửa ngay | 238 | 34 / 63 / 141 | 49 / 70 / 119 | 0 | 25 |
| amazon-us-pod-400.v4 | fields | Nên xem | 105 | 0 / 8 / 97 | 0 / 8 / 97 | 0 | 0 |
| amazon-us-pod-400.v4 | fields | Ổn | 57 | 0 / 0 / 57 | 0 / 0 / 57 | 0 | 0 |
| amazon-us-pod-300-precision.v4 | fields | Cần sửa ngay | 37 | 5 / 10 / 22 | 9 / 10 / 18 | 0 | 4 |
| amazon-us-pod-300-precision.v4 | fields | Nên xem | 51 | 0 / 3 / 48 | 0 / 3 / 48 | 0 | 0 |
| amazon-us-pod-300-precision.v4 | fields | Ổn | 212 | 0 / 0 / 212 | 0 / 0 / 212 | 0 | 0 |
| amazon-us-pod-hard-150.v1.1 | fields | Cần sửa ngay | 64 | 9 / 20 / 35 | 14 / 18 / 32 | 0 | 5 |
| amazon-us-pod-hard-150.v1.1 | fields | Nên xem | 54 | 0 / 4 / 50 | 0 / 4 / 50 | 0 | 0 |
| amazon-us-pod-hard-150.v1.1 | fields | Ổn | 32 | 0 / 0 / 32 | 0 / 0 / 32 | 0 | 0 |
| amazon-us-pod-hard-150.v1.1 | printed | Cần sửa ngay | 64 | 0 / 11 / 53 | 1 / 14 / 49 | 0 | 4 |
| amazon-us-pod-hard-150.v1.1 | printed | Nên xem | 54 | 1 / 0 / 53 | 1 / 0 / 53 | 0 | 0 |
| amazon-us-pod-hard-150.v1.1 | printed | Ổn | 32 | 0 / 0 / 32 | 0 / 0 / 32 | 0 | 0 |
| must-catch | fields | Cần sửa ngay | 191 | 39 / 46 / 106 | 54 / 46 / 91 | 0 | 18 |
| heldout-2026-12.v1 | fields | Cần sửa ngay | 60 | 0 / 59 / 1 | 2 / 57 / 1 | 0 | 2 |
| heldout-2026-12.v1 | fields | Ổn | 100 | 0 / 0 / 100 | 0 / 0 / 100 | 0 | 0 |
| heldout-2027-01.v2 | fields | Cần sửa ngay | 100 | 16 / 23 / 61 | 22 / 24 / 54 | 0 | 7 |
| heldout-2027-01.v2 | fields | Nên xem | 40 | 0 / 6 / 34 | 0 / 6 / 34 | 0 | 0 |
| heldout-2027-01.v2 | fields | Ổn | 100 | 0 / 5 / 95 | 0 / 5 / 95 | 0 | 0 |
| heldout-2027-01.v2 | printed | Cần sửa ngay | 33 | 9 / 9 / 15 | 11 / 9 / 13 | 0 | 2 |
| heldout-2027-01.v2 | printed | Nên xem | 14 | 0 / 3 / 11 | 0 / 3 / 11 | 0 | 0 |
| heldout-2027-01.v2 | printed | Ổn | 33 | 0 / 1 / 32 | 0 / 1 / 32 | 0 | 0 |

### Register `brand`

| Set | Text | Label | Rows | Before: now / watch / ok | After: now / watch / ok | Lower | Higher |
| --- | --- | --- | --- | --- | --- | --- | --- |
| amazon-us-pod-400.v4 | fields | Cần sửa ngay | 238 | 150 / 42 / 46 | 161 / 44 / 33 | 0 | 14 |
| amazon-us-pod-400.v4 | fields | Nên xem | 105 | 64 / 2 / 39 | 64 / 2 / 39 | 0 | 0 |
| amazon-us-pod-400.v4 | fields | Ổn | 57 | 18 / 3 / 36 | 18 / 3 / 36 | 0 | 0 |
| amazon-us-pod-300-precision.v4 | fields | Cần sửa ngay | 37 | 21 / 8 / 8 | 24 / 8 / 5 | 0 | 3 |
| amazon-us-pod-300-precision.v4 | fields | Nên xem | 51 | 35 / 3 / 13 | 35 / 3 / 13 | 0 | 0 |
| amazon-us-pod-300-precision.v4 | fields | Ổn | 212 | 77 / 9 / 126 | 77 / 9 / 126 | 0 | 0 |
| amazon-us-pod-hard-150.v1.1 | fields | Cần sửa ngay | 64 | 33 / 14 / 17 | 36 / 14 / 14 | 0 | 3 |
| amazon-us-pod-hard-150.v1.1 | fields | Nên xem | 54 | 12 / 4 / 38 | 12 / 4 / 38 | 0 | 0 |
| amazon-us-pod-hard-150.v1.1 | fields | Ổn | 32 | 8 / 1 / 23 | 8 / 1 / 23 | 0 | 0 |
| amazon-us-pod-hard-150.v1.1 | printed | Cần sửa ngay | 64 | 0 / 11 / 53 | 1 / 14 / 49 | 0 | 4 |
| amazon-us-pod-hard-150.v1.1 | printed | Nên xem | 54 | 4 / 5 / 45 | 4 / 5 / 45 | 0 | 0 |
| amazon-us-pod-hard-150.v1.1 | printed | Ổn | 32 | 1 / 0 / 31 | 1 / 0 / 31 | 0 | 0 |
| must-catch | fields | Cần sửa ngay | 191 | 151 / 21 / 19 | 161 / 22 / 8 | 0 | 12 |
| heldout-2026-12.v1 | fields | Cần sửa ngay | 60 | 4 / 55 / 1 | 6 / 53 / 1 | 0 | 2 |
| heldout-2026-12.v1 | fields | Ổn | 100 | 0 / 20 / 80 | 0 / 20 / 80 | 0 | 0 |
| heldout-2027-01.v2 | fields | Cần sửa ngay | 100 | 34 / 22 / 44 | 39 / 22 / 39 | 0 | 6 |
| heldout-2027-01.v2 | fields | Nên xem | 40 | 6 / 9 / 25 | 6 / 9 / 25 | 0 | 0 |
| heldout-2027-01.v2 | fields | Ổn | 100 | 18 / 12 / 70 | 18 / 12 / 70 | 0 | 0 |
| heldout-2027-01.v2 | printed | Cần sửa ngay | 33 | 19 / 9 / 5 | 20 / 9 / 4 | 0 | 1 |
| heldout-2027-01.v2 | printed | Nên xem | 14 | 4 / 3 / 7 | 4 / 3 / 7 | 0 | 0 |
| heldout-2027-01.v2 | printed | Ổn | 33 | 9 / 1 / 23 | 9 / 1 / 23 | 0 | 0 |

### Register `phrase`

| Set | Text | Label | Rows | Before: now / watch / ok | After: now / watch / ok | Lower | Higher |
| --- | --- | --- | --- | --- | --- | --- | --- |
| amazon-us-pod-400.v4 | fields | Cần sửa ngay | 238 | 227 / 6 / 5 | 227 / 6 / 5 | 0 | 0 |
| amazon-us-pod-400.v4 | fields | Nên xem | 105 | 105 / 0 / 0 | 105 / 0 / 0 | 0 | 0 |
| amazon-us-pod-400.v4 | fields | Ổn | 57 | 40 / 1 / 16 | 40 / 1 / 16 | 0 | 0 |
| amazon-us-pod-300-precision.v4 | fields | Cần sửa ngay | 37 | 35 / 1 / 1 | 35 / 1 / 1 | 0 | 0 |
| amazon-us-pod-300-precision.v4 | fields | Nên xem | 51 | 51 / 0 / 0 | 51 / 0 / 0 | 0 | 0 |
| amazon-us-pod-300-precision.v4 | fields | Ổn | 212 | 136 / 9 / 67 | 136 / 9 / 67 | 0 | 0 |
| amazon-us-pod-hard-150.v1.1 | fields | Cần sửa ngay | 64 | 60 / 0 / 4 | 60 / 0 / 4 | 0 | 0 |
| amazon-us-pod-hard-150.v1.1 | fields | Nên xem | 54 | 14 / 2 / 38 | 14 / 2 / 38 | 0 | 0 |
| amazon-us-pod-hard-150.v1.1 | fields | Ổn | 32 | 22 / 0 / 10 | 22 / 0 / 10 | 0 | 0 |
| amazon-us-pod-hard-150.v1.1 | printed | Cần sửa ngay | 64 | 19 / 1 / 44 | 19 / 2 / 43 | 0 | 1 |
| amazon-us-pod-hard-150.v1.1 | printed | Nên xem | 54 | 33 / 7 / 14 | 33 / 7 / 14 | 0 | 0 |
| amazon-us-pod-hard-150.v1.1 | printed | Ổn | 32 | 10 / 1 / 21 | 10 / 1 / 21 | 0 | 0 |
| must-catch | fields | Cần sửa ngay | 191 | 180 / 7 / 4 | 180 / 7 / 4 | 0 | 0 |
| heldout-2026-12.v1 | fields | Cần sửa ngay | 60 | 4 / 55 / 1 | 6 / 53 / 1 | 0 | 2 |
| heldout-2026-12.v1 | fields | Ổn | 100 | 0 / 20 / 80 | 0 / 20 / 80 | 0 | 0 |
| heldout-2027-01.v2 | fields | Cần sửa ngay | 100 | 40 / 22 / 38 | 42 / 21 / 37 | 0 | 2 |
| heldout-2027-01.v2 | fields | Nên xem | 40 | 14 / 5 / 21 | 14 / 5 / 21 | 0 | 0 |
| heldout-2027-01.v2 | fields | Ổn | 100 | 21 / 12 / 67 | 21 / 12 / 67 | 0 | 0 |
| heldout-2027-01.v2 | printed | Cần sửa ngay | 33 | 20 / 9 / 4 | 20 / 9 / 4 | 0 | 0 |
| heldout-2027-01.v2 | printed | Nên xem | 14 | 6 / 3 / 5 | 6 / 3 / 5 | 0 | 0 |
| heldout-2027-01.v2 | printed | Ổn | 33 | 10 / 3 / 20 | 10 / 3 / 20 | 0 | 0 |

### Register `crowded`

| Set | Text | Label | Rows | Before: now / watch / ok | After: now / watch / ok | Lower | Higher |
| --- | --- | --- | --- | --- | --- | --- | --- |
| amazon-us-pod-400.v4 | fields | Cần sửa ngay | 238 | 238 / 0 / 0 | 238 / 0 / 0 | 0 | 0 |
| amazon-us-pod-400.v4 | fields | Nên xem | 105 | 105 / 0 / 0 | 105 / 0 / 0 | 0 | 0 |
| amazon-us-pod-400.v4 | fields | Ổn | 57 | 57 / 0 / 0 | 57 / 0 / 0 | 0 | 0 |
| amazon-us-pod-300-precision.v4 | fields | Cần sửa ngay | 37 | 37 / 0 / 0 | 37 / 0 / 0 | 0 | 0 |
| amazon-us-pod-300-precision.v4 | fields | Nên xem | 51 | 51 / 0 / 0 | 51 / 0 / 0 | 0 | 0 |
| amazon-us-pod-300-precision.v4 | fields | Ổn | 212 | 212 / 0 / 0 | 212 / 0 / 0 | 0 | 0 |
| amazon-us-pod-hard-150.v1.1 | fields | Cần sửa ngay | 64 | 64 / 0 / 0 | 64 / 0 / 0 | 0 | 0 |
| amazon-us-pod-hard-150.v1.1 | fields | Nên xem | 54 | 54 / 0 / 0 | 54 / 0 / 0 | 0 | 0 |
| amazon-us-pod-hard-150.v1.1 | fields | Ổn | 32 | 32 / 0 / 0 | 32 / 0 / 0 | 0 | 0 |
| amazon-us-pod-hard-150.v1.1 | printed | Cần sửa ngay | 64 | 19 / 45 / 0 | 19 / 45 / 0 | 0 | 0 |
| amazon-us-pod-hard-150.v1.1 | printed | Nên xem | 54 | 33 / 20 / 1 | 33 / 20 / 1 | 0 | 0 |
| amazon-us-pod-hard-150.v1.1 | printed | Ổn | 32 | 10 / 20 / 2 | 10 / 20 / 2 | 0 | 0 |
| must-catch | fields | Cần sửa ngay | 191 | 191 / 0 / 0 | 191 / 0 / 0 | 0 | 0 |
| heldout-2026-12.v1 | fields | Cần sửa ngay | 60 | 60 / 0 / 0 | 60 / 0 / 0 | 0 | 0 |
| heldout-2026-12.v1 | fields | Ổn | 100 | 100 / 0 / 0 | 100 / 0 / 0 | 0 | 0 |
| heldout-2027-01.v2 | fields | Cần sửa ngay | 100 | 100 / 0 / 0 | 100 / 0 / 0 | 0 | 0 |
| heldout-2027-01.v2 | fields | Nên xem | 40 | 40 / 0 / 0 | 40 / 0 / 0 | 0 | 0 |
| heldout-2027-01.v2 | fields | Ổn | 100 | 100 / 0 / 0 | 100 / 0 / 0 | 0 | 0 |
| heldout-2027-01.v2 | printed | Cần sửa ngay | 33 | 23 / 10 / 0 | 23 / 10 / 0 | 0 | 0 |
| heldout-2027-01.v2 | printed | Nên xem | 14 | 6 / 8 / 0 | 6 / 8 / 0 | 0 | 0 |
| heldout-2027-01.v2 | printed | Ổn | 33 | 10 / 21 / 2 | 10 / 21 / 2 | 0 | 0 |

### Names behind the changes (register `empty`, the open sets)

| Record | Text | Label | After | Names |
| --- | --- | --- | --- | --- |
| TM-0033 | fields | Cần sửa ngay | Cần sửa ngay | Barça (HIGH) |
| TM-0060 | fields | Cần sửa ngay | Nên xem | Life Is Good (MEDIUM) |
| TM-0093 | fields | Cần sửa ngay | Nên xem | Life Is Good (MEDIUM) |
| TM-0109 | fields | Cần sửa ngay | Nên xem | Coke (MEDIUM) |
| TM-0137 | fields | Cần sửa ngay | Nên xem | Life Is Good (MEDIUM) |
| TM-0194 | fields | Cần sửa ngay | Nên xem | Swoosh (MEDIUM) |
| TM-0200 | fields | Cần sửa ngay | Cần sửa ngay | Dub Nation (HIGH) |
| TM-0206 | fields | Cần sửa ngay | Cần sửa ngay | Hook 'Em Horns (HIGH) |
| TM-0226 | fields | Cần sửa ngay | Cần sửa ngay | Think Different (HIGH) |
| TM-0228 | fields | Cần sửa ngay | Cần sửa ngay | Winter Is Coming (HIGH) |
| TM-0240 | fields | Cần sửa ngay | Cần sửa ngay | Big Mac (HIGH) |
| TM-0248 | fields | Cần sửa ngay | Cần sửa ngay | Roll Tide (HIGH) |
| TM-0250 | fields | Cần sửa ngay | Cần sửa ngay | Taste the Feeling (HIGH) |
| TM-0269 | fields | Cần sửa ngay | Nên xem | Life Is Good (MEDIUM) |
| TM-0285 | fields | Cần sửa ngay | Nên xem | Life Is Good (MEDIUM) |
| TM-0299 | fields | Cần sửa ngay | Nên xem | You'll Never Walk Alone (MEDIUM) |
| TM-0318 | fields | Cần sửa ngay | Cần sửa ngay | Man United (HIGH) |
| TM-0320 | fields | Cần sửa ngay | Cần sửa ngay | Nike (MEDIUM), Air Max (HIGH) |
| TM-0331 | fields | Cần sửa ngay | Cần sửa ngay | Gotta Catch 'Em All (HIGH) |
| TM-0353 | fields | Cần sửa ngay | Nên xem | Life Is Good (MEDIUM) |
| TM-0360 | fields | Cần sửa ngay | Cần sửa ngay | Just Do It (HIGH) |
| TM-0363 | fields | Cần sửa ngay | Cần sửa ngay | Frappuccino (HIGH) |
| TM-0378 | fields | Cần sửa ngay | Cần sửa ngay | Expecto Patronum (HIGH) |
| TM-0383 | fields | Cần sửa ngay | Nên xem | Fighting Irish (MEDIUM) |
| TM-0384 | fields | Cần sửa ngay | Cần sửa ngay | Iron Throne (HIGH) |
| PM-0025 | fields | Cần sửa ngay | Cần sửa ngay | Roll Tide (HIGH) |
| PM-0099 | fields | Cần sửa ngay | Cần sửa ngay | Hook 'Em Horns (HIGH) |
| PM-0178 | fields | Cần sửa ngay | Cần sửa ngay | Gotta Catch 'Em All (HIGH) |
| PM-0229 | fields | Cần sửa ngay | Cần sửa ngay | Expecto Patronum (HIGH) |
| HARD-018 | fields | Cần sửa ngay | Cần sửa ngay | Nike (MEDIUM), Swoosh (HIGH) |
| HARD-035 | fields | Cần sửa ngay | Cần sửa ngay | Nike (MEDIUM), Swoosh (HIGH) |
| HARD-072 | fields | Cần sửa ngay | Cần sửa ngay | Roll Tide (HIGH) |
| HARD-073 | fields | Cần sửa ngay | Cần sửa ngay | Geaux Tigers (HIGH) |
| HARD-074 | fields | Cần sửa ngay | Cần sửa ngay | Hook 'Em Horns (HIGH) |
| HARD-017 | printed | Cần sửa ngay | Cần sửa ngay | Just Do It (HIGH) |
| HARD-018 | printed | Cần sửa ngay | Nên xem | Swoosh (MEDIUM) |
| HARD-023 | printed | Cần sửa ngay | Nên xem | I'm Lovin' It (MEDIUM) |
| HARD-030 | printed | Cần sửa ngay | Nên xem | Think Different (MEDIUM) |

### Time of one scan of 2,000 words with an empty catalog, median of 40

| Ruleset | Time |
| --- | --- |
| `trademark-risk-2026-12f` | 30.7 ms |
| `trademark-risk-2026-12g` | 29.9 ms |
