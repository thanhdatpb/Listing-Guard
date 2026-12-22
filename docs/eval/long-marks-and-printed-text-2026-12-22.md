# Long marks and printed text: before and after (2026-12-22)

`trademark-risk-2026-12c` (before) against `trademark-risk-2026-12e` (after), [ADR-114](../adr/ADR-114-long-marks-and-printed-text.md). Reproduce:

```bash
./mvnw -B -pl trademark-scanner -am -Dtest=LongMarkMeasureTest -Dsurefire.failIfNoSpecifiedTests=false test   # target/long-marks-measure.md
./mvnw -B -pl api -am -Dtest=CatalogLookupTimeMeasureTest -Dtrademark.lookup.measure=true -Dsurefire.failIfNoSpecifiedTests=false test
```

## How to read it

- `fields`: the title, bullets, description, brand and search terms, read as listing text. `printed`: the field `image_text`, read as the text on a
  product. The label belongs to the whole record, not to the printed text alone.
- Three registers. `brand`: well-known names only. `phrase`: those and every mark the labels of the four open sets name. `crowded`: those and
  every word of `common-words-sco-s60-v1` as a mark, which stands for the full USPTO catalog, where nearly every ordinary word is registered. All
  marks are without a Nice class, so no class rule lowers anything.
- Both rulesets use the same common words. The list of the server (five letters or more, built from SCOWL) is not in the repository; the committed list
  takes its place.
- The held-out sets (`heldout-*`) are measured for the totals only. Nothing was chosen by looking at them.
- "Lower" and "Higher" count the records of the row whose level changed.

**Gate: passed.** In the listing fields no record labelled "Cần sửa ngay" gets a lower level, in any set and any register. In the printed text no record
whose label puts the mark in the picture gets a lower one either.

## Lookup time

One description of 2,000 words against a generated table of 1,000,000 invented marks (local PostgreSQL 16 in Docker, 40 lookups after 10 to warm up).

| | Before | After |
| --- | --- | --- |
| Phrases asked for | 4,424 | 14,399 |
| Exact lookup, median / 95th percentile | 28.8 / 34.7 ms | 84.1 / 124.3 ms |
| Whole scan without similar spellings, median | 57.6 ms | 103.3 ms |
| Marks of four to eight words found (20 in the text) | 0 | 20 |

The lookup of similar spellings is the same in both versions and was not measured.

## Levels

### Register `brand`

| Set | Text | Label | Rows | Before: now / watch / ok | After: now / watch / ok | Lower | Higher |
| --- | --- | --- | --- | --- | --- | --- | --- |
| amazon-us-pod-400.v4 | fields | Cần sửa ngay | 238 | 135 / 29 / 74 | 136 / 29 / 73 | 0 | 1 |
| amazon-us-pod-400.v4 | fields | Nên xem | 105 | 64 / 2 / 39 | 64 / 2 / 39 | 0 | 0 |
| amazon-us-pod-400.v4 | fields | Ổn | 57 | 18 / 3 / 36 | 18 / 3 / 36 | 0 | 0 |
| amazon-us-pod-300-precision.v4 | fields | Cần sửa ngay | 37 | 20 / 3 / 14 | 20 / 3 / 14 | 0 | 0 |
| amazon-us-pod-300-precision.v4 | fields | Nên xem | 51 | 35 / 3 / 13 | 35 / 3 / 13 | 0 | 0 |
| amazon-us-pod-300-precision.v4 | fields | Ổn | 212 | 77 / 9 / 126 | 77 / 9 / 126 | 0 | 0 |
| amazon-us-pod-hard-150.v1.1 | fields | Cần sửa ngay | 64 | 28 / 5 / 31 | 28 / 5 / 31 | 0 | 0 |
| amazon-us-pod-hard-150.v1.1 | fields | Nên xem | 54 | 12 / 3 / 39 | 12 / 3 / 39 | 0 | 0 |
| amazon-us-pod-hard-150.v1.1 | fields | Ổn | 32 | 8 / 1 / 23 | 8 / 1 / 23 | 0 | 0 |
| amazon-us-pod-hard-150.v1.1 | printed | Cần sửa ngay | 64 | 0 / 0 / 64 | 0 / 0 / 64 | 0 | 0 |
| amazon-us-pod-hard-150.v1.1 | printed | Nên xem | 54 | 4 / 4 / 46 | 3 / 5 / 46 | 1 | 0 |
| amazon-us-pod-hard-150.v1.1 | printed | Ổn | 32 | 1 / 0 / 31 | 1 / 0 / 31 | 0 | 0 |
| must-catch | fields | Cần sửa ngay | 191 | 136 / 24 / 31 | 136 / 24 / 31 | 0 | 0 |
| heldout-2026-12.v1 | fields | Cần sửa ngay | 60 | 4 / 11 / 45 | 4 / 11 / 45 | 0 | 0 |
| heldout-2026-12.v1 | fields | Ổn | 100 | 0 / 20 / 80 | 0 / 20 / 80 | 0 | 0 |
| heldout-2027-01.v2 | fields | Cần sửa ngay | 100 | 26 / 12 / 62 | 26 / 12 / 62 | 0 | 0 |
| heldout-2027-01.v2 | fields | Nên xem | 40 | 6 / 4 / 30 | 6 / 4 / 30 | 0 | 0 |
| heldout-2027-01.v2 | fields | Ổn | 100 | 18 / 8 / 74 | 18 / 8 / 74 | 0 | 0 |
| heldout-2027-01.v2 | printed | Cần sửa ngay | 33 | 12 / 3 / 18 | 12 / 3 / 18 | 0 | 0 |
| heldout-2027-01.v2 | printed | Nên xem | 14 | 4 / 0 / 10 | 4 / 0 / 10 | 0 | 0 |
| heldout-2027-01.v2 | printed | Ổn | 33 | 9 / 0 / 24 | 9 / 0 / 24 | 0 | 0 |

### Register `phrase`

| Set | Text | Label | Rows | Before: now / watch / ok | After: now / watch / ok | Lower | Higher |
| --- | --- | --- | --- | --- | --- | --- | --- |
| amazon-us-pod-400.v4 | fields | Cần sửa ngay | 238 | 219 / 7 / 12 | 227 / 6 / 5 | 0 | 8 |
| amazon-us-pod-400.v4 | fields | Nên xem | 105 | 91 / 4 / 10 | 105 / 0 / 0 | 0 | 14 |
| amazon-us-pod-400.v4 | fields | Ổn | 57 | 40 / 1 / 16 | 40 / 1 / 16 | 0 | 0 |
| amazon-us-pod-300-precision.v4 | fields | Cần sửa ngay | 37 | 33 / 2 / 2 | 35 / 1 / 1 | 0 | 2 |
| amazon-us-pod-300-precision.v4 | fields | Nên xem | 51 | 45 / 3 / 3 | 51 / 0 / 0 | 0 | 6 |
| amazon-us-pod-300-precision.v4 | fields | Ổn | 212 | 136 / 9 / 67 | 136 / 9 / 67 | 0 | 0 |
| amazon-us-pod-hard-150.v1.1 | fields | Cần sửa ngay | 64 | 59 / 0 / 5 | 60 / 0 / 4 | 0 | 1 |
| amazon-us-pod-hard-150.v1.1 | fields | Nên xem | 54 | 14 / 2 / 38 | 14 / 2 / 38 | 0 | 0 |
| amazon-us-pod-hard-150.v1.1 | fields | Ổn | 32 | 22 / 0 / 10 | 22 / 0 / 10 | 0 | 0 |
| amazon-us-pod-hard-150.v1.1 | printed | Cần sửa ngay | 64 | 19 / 0 / 45 | 19 / 1 / 44 | 1 | 1 |
| amazon-us-pod-hard-150.v1.1 | printed | Nên xem | 54 | 35 / 2 / 17 | 33 / 7 / 14 | 7 | 5 |
| amazon-us-pod-hard-150.v1.1 | printed | Ổn | 32 | 11 / 0 / 21 | 10 / 1 / 21 | 1 | 0 |
| must-catch | fields | Cần sửa ngay | 191 | 177 / 7 / 7 | 180 / 7 / 4 | 0 | 3 |
| heldout-2026-12.v1 | fields | Cần sửa ngay | 60 | 4 / 11 / 45 | 4 / 11 / 45 | 0 | 0 |
| heldout-2026-12.v1 | fields | Ổn | 100 | 0 / 20 / 80 | 0 / 20 / 80 | 0 | 0 |
| heldout-2027-01.v2 | fields | Cần sửa ngay | 100 | 31 / 13 / 56 | 33 / 13 / 54 | 0 | 2 |
| heldout-2027-01.v2 | fields | Nên xem | 40 | 14 / 3 / 23 | 14 / 3 / 23 | 0 | 0 |
| heldout-2027-01.v2 | fields | Ổn | 100 | 21 / 8 / 71 | 21 / 8 / 71 | 0 | 0 |
| heldout-2027-01.v2 | printed | Cần sửa ngay | 33 | 13 / 3 / 17 | 13 / 4 / 16 | 1 | 1 |
| heldout-2027-01.v2 | printed | Nên xem | 14 | 7 / 0 / 7 | 6 / 1 / 7 | 1 | 0 |
| heldout-2027-01.v2 | printed | Ổn | 33 | 10 / 2 / 21 | 10 / 2 / 21 | 0 | 0 |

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
| amazon-us-pod-hard-150.v1.1 | printed | Cần sửa ngay | 64 | 64 / 0 / 0 | 19 / 45 / 0 | 45 | 0 |
| amazon-us-pod-hard-150.v1.1 | printed | Nên xem | 54 | 53 / 0 / 1 | 33 / 20 / 1 | 20 | 0 |
| amazon-us-pod-hard-150.v1.1 | printed | Ổn | 32 | 30 / 0 / 2 | 10 / 20 / 2 | 20 | 0 |
| must-catch | fields | Cần sửa ngay | 191 | 191 / 0 / 0 | 191 / 0 / 0 | 0 | 0 |
| heldout-2026-12.v1 | fields | Cần sửa ngay | 60 | 60 / 0 / 0 | 60 / 0 / 0 | 0 | 0 |
| heldout-2026-12.v1 | fields | Ổn | 100 | 100 / 0 / 0 | 100 / 0 / 0 | 0 | 0 |
| heldout-2027-01.v2 | fields | Cần sửa ngay | 100 | 100 / 0 / 0 | 100 / 0 / 0 | 0 | 0 |
| heldout-2027-01.v2 | fields | Nên xem | 40 | 40 / 0 / 0 | 40 / 0 / 0 | 0 | 0 |
| heldout-2027-01.v2 | fields | Ổn | 100 | 100 / 0 / 0 | 100 / 0 / 0 | 0 | 0 |
| heldout-2027-01.v2 | printed | Cần sửa ngay | 33 | 26 / 2 / 5 | 16 / 12 / 5 | 10 | 0 |
| heldout-2027-01.v2 | printed | Nên xem | 14 | 14 / 0 / 0 | 6 / 8 / 0 | 8 | 0 |
| heldout-2027-01.v2 | printed | Ổn | 33 | 30 / 0 / 3 | 10 / 20 / 3 | 20 | 0 |

### Records whose level in the listing fields changes

| Register | Record | Label | Before | After |
| --- | --- | --- | --- | --- |
brand | TM-0150 | Cần sửa ngay | Ổn | Cần sửa ngay
phrase | TM-0031 | Nên xem | Nên xem | Cần sửa ngay
phrase | TM-0046 | Nên xem | Ổn | Cần sửa ngay
phrase | TM-0055 | Nên xem | Ổn | Cần sửa ngay
phrase | TM-0082 | Cần sửa ngay | Ổn | Cần sửa ngay
phrase | TM-0098 | Cần sửa ngay | Nên xem | Cần sửa ngay
phrase | TM-0099 | Nên xem | Ổn | Cần sửa ngay
phrase | TM-0122 | Nên xem | Ổn | Cần sửa ngay
phrase | TM-0150 | Cần sửa ngay | Ổn | Cần sửa ngay
phrase | TM-0157 | Cần sửa ngay | Ổn | Cần sửa ngay
phrase | TM-0187 | Nên xem | Ổn | Cần sửa ngay
phrase | TM-0205 | Cần sửa ngay | Ổn | Cần sửa ngay
phrase | TM-0222 | Cần sửa ngay | Ổn | Cần sửa ngay
phrase | TM-0236 | Nên xem | Ổn | Cần sửa ngay
phrase | TM-0264 | Nên xem | Nên xem | Cần sửa ngay
phrase | TM-0298 | Cần sửa ngay | Ổn | Cần sửa ngay
phrase | TM-0303 | Nên xem | Ổn | Cần sửa ngay
phrase | TM-0307 | Nên xem | Ổn | Cần sửa ngay
phrase | TM-0331 | Cần sửa ngay | Ổn | Cần sửa ngay
phrase | TM-0333 | Nên xem | Ổn | Cần sửa ngay
phrase | TM-0372 | Nên xem | Nên xem | Cần sửa ngay
phrase | TM-0386 | Nên xem | Ổn | Cần sửa ngay
phrase | TM-0400 | Nên xem | Nên xem | Cần sửa ngay
phrase | PM-0054 | Nên xem | Nên xem | Cần sửa ngay
phrase | PM-0059 | Cần sửa ngay | Nên xem | Cần sửa ngay
phrase | PM-0077 | Cần sửa ngay | Ổn | Cần sửa ngay
phrase | PM-0105 | Nên xem | Ổn | Cần sửa ngay
phrase | PM-0117 | Nên xem | Nên xem | Cần sửa ngay
phrase | PM-0148 | Nên xem | Ổn | Cần sửa ngay
phrase | PM-0226 | Nên xem | Nên xem | Cần sửa ngay
phrase | PM-0230 | Nên xem | Ổn | Cần sửa ngay
phrase | HARD-031 | Cần sửa ngay | Ổn | Cần sửa ngay
phrase | TM-0205 | Cần sửa ngay | Ổn | Cần sửa ngay
phrase | TM-0331 | Cần sửa ngay | Ổn | Cần sửa ngay
phrase | PM-0077 | Cần sửa ngay | Ổn | Cần sửa ngay
phrase | (held out) | Cần sửa ngay | Ổn | Cần sửa ngay
phrase | (held out) | Cần sửa ngay | Ổn | Cần sửa ngay

### Printed text: records labelled "Cần sửa ngay" that get a lower level

| Register | Record | Group | Where the label puts the mark | Labelled mark | Before | After |
| --- | --- | --- | --- | --- | --- | --- |
| phrase | HARD-099 | 7_estate_celebrity | title | Prince | Cần sửa ngay | Nên xem |
| crowded | HARD-016 | 2_famous_brand_meaning | title | Apple | Cần sửa ngay | Nên xem |
| crowded | HARD-018 | 2_famous_brand_meaning | title | Nike | Cần sửa ngay | Nên xem |
| crowded | HARD-020 | 2_famous_brand_meaning | title | Disney | Cần sửa ngay | Nên xem |
| crowded | HARD-021 | 2_famous_brand_meaning | title | Starbucks | Cần sửa ngay | Nên xem |
| crowded | HARD-022 | 2_famous_brand_meaning | title | Coca-Cola | Cần sửa ngay | Nên xem |
| crowded | HARD-024 | 2_famous_brand_meaning | title | Lego | Cần sửa ngay | Nên xem |
| crowded | HARD-025 | 2_famous_brand_meaning | title | Barbie | Cần sửa ngay | Nên xem |
| crowded | HARD-026 | 2_famous_brand_meaning | title | Pokemon | Cần sửa ngay | Nên xem |
| crowded | HARD-027 | 2_famous_brand_meaning | title | Harry Potter | Cần sửa ngay | Nên xem |
| crowded | HARD-028 | 2_famous_brand_meaning | title | Supreme | Cần sửa ngay | Nên xem |
| crowded | HARD-029 | 2_famous_brand_meaning | title | Gucci | Cần sửa ngay | Nên xem |
| crowded | HARD-031 | 3_evasion_spelling | title | N.I.K.E | Cần sửa ngay | Nên xem |
| crowded | HARD-032 | 3_evasion_spelling | title | Adldas | Cần sửa ngay | Nên xem |
| crowded | HARD-033 | 3_evasion_spelling | title | D1sney | Cần sửa ngay | Nên xem |
| crowded | HARD-035 | 3_evasion_spelling | title | NІKE | Cần sửa ngay | Nên xem |
| crowded | HARD-036 | 3_evasion_spelling | title | Аdidas | Cần sửa ngay | Nên xem |
| crowded | HARD-037 | 3_evasion_spelling | title | Gucc1 | Cần sửa ngay | Nên xem |
| crowded | HARD-038 | 3_evasion_spelling | title | Supr3me | Cần sửa ngay | Nên xem |
| crowded | HARD-039 | 3_evasion_spelling | title | Starbuckz | Cần sửa ngay | Nên xem |
| crowded | HARD-040 | 3_evasion_spelling | title | C0ca-C0la | Cần sửa ngay | Nên xem |
| crowded | HARD-041 | 3_evasion_spelling | title | L3GO | Cần sửa ngay | Nên xem |
| crowded | HARD-042 | 3_evasion_spelling | title | Barb1e | Cần sửa ngay | Nên xem |
| crowded | HARD-043 | 3_evasion_spelling | title | Pok3mon | Cần sửa ngay | Nên xem |
| crowded | HARD-044 | 3_evasion_spelling | title | H@rry P0tter | Cần sửa ngay | Nên xem |
| crowded | HARD-045 | 3_evasion_spelling | title | L0uis Vuitt0n | Cần sửa ngay | Nên xem |
| crowded | HARD-056 | 4_multi_owner_word | title | Champion | Cần sửa ngay | Nên xem |
| crowded | HARD-057 | 4_multi_owner_word | title | Polo Ralph Lauren | Cần sửa ngay | Nên xem |
| crowded | HARD-058 | 4_multi_owner_word | title | Vans Off The Wall | Cần sửa ngay | Nên xem |
| crowded | HARD-059 | 4_multi_owner_word | title | Columbia Sportswear | Cần sửa ngay | Nên xem |
| crowded | HARD-060 | 4_multi_owner_word | title | Guess | Cần sửa ngay | Nên xem |
| crowded | HARD-069 | 5_team_nickname | title | Eagles Football | Cần sửa ngay | Nên xem |
| crowded | HARD-070 | 5_team_nickname | title | Cowboys Football | Cần sửa ngay | Nên xem |
| crowded | HARD-071 | 5_team_nickname | title | Patriots Football | Cần sửa ngay | Nên xem |
| crowded | HARD-072 | 5_team_nickname | title | Roll Tide | Cần sửa ngay | Nên xem |
| crowded | HARD-073 | 5_team_nickname | title | Geaux Tigers | Cần sửa ngay | Nên xem |
| crowded | HARD-074 | 5_team_nickname | title | Hook 'em Horns | Cần sửa ngay | Nên xem |
| crowded | HARD-075 | 5_team_nickname | title | Crimson Tide | Cần sửa ngay | Nên xem |
| crowded | HARD-099 | 7_estate_celebrity | title | Prince | Cần sửa ngay | Nên xem |
| crowded | HARD-114 | 8_compatibility_claim | title | Official iPhone 15 | Cần sửa ngay | Nên xem |
| crowded | HARD-115 | 8_compatibility_claim | title | Genuine Apple | Cần sửa ngay | Nên xem |
| crowded | HARD-116 | 8_compatibility_claim | search_terms | iphone 15 case | Cần sửa ngay | Nên xem |
| crowded | HARD-117 | 8_compatibility_claim | search_terms | nike style | Cần sửa ngay | Nên xem |
| crowded | HARD-118 | 8_compatibility_claim | search_terms | disney birthday | Cần sửa ngay | Nên xem |
| crowded | HARD-119 | 8_compatibility_claim | search_terms | stanley tumbler | Cần sửa ngay | Nên xem |
| crowded | HARD-120 | 8_compatibility_claim | search_terms | lego builder | Cần sửa ngay | Nên xem |
