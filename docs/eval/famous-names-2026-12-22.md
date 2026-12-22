# Well-known names: before and after (2026-12-22)

`trademark-risk-2026-12e` (before) against `trademark-risk-2026-12f` (after), [ADR-115](../adr/ADR-115-well-known-names.md). Reproduce:

```bash
./mvnw -B -pl trademark-scanner -am -Dtest=FamousNameMeasureTest -Dsurefire.failIfNoSpecifiedTests=false test   # target/famous-names-measure.md
```

## How to read it

- `fields`, `printed`, the registers `brand`, `phrase` and `crowded` and the columns are those of [the report on long marks](long-marks-and-printed-text-2026-12-22.md).
  The register `empty` is new: a catalog without marks, so everything it shows comes from the names alone.
- The lists of names existed before this work and were not changed. The held-out sets (`heldout-*`) are measured for the totals only; nothing was chosen by
  looking at them.
- The five open sets were in reach when the 115 ordinary labels and the cues of the event terms were chosen, so their numbers are not an independent
  measurement.

**Gate: passed.** "Cần sửa ngay" on rows labelled "Ổn" rises by 0 points in every set, text and register (allowed: 2). No row gets a lower level.

What the names cost: rows labelled "Ổn" that rise to "Nên xem" are 0 in the open sets, and in `heldout-2027-01.v2` 5 of 100 (fields) and 1 of 33 (printed).

What they do not do: with an empty catalog about four in ten rows labelled "Cần sửa ngay" of `amazon-us-pod-400.v4` get a finding. The others name marks that
are on no list. The names do not replace the catalog.

## Known gaps closed

`TM-0044` (Charizard), `TM-0069` (Simpsons), `TM-0124` (Baby Yoda), `TM-0203` (Hogwarts), `TM-0297` and `PM-0047` (Darth Vader) are removed from
`known-gaps.jsonl` (19 to 13).

## Levels

### Register `empty`

| Set | Text | Label | Rows | Before: now / watch / ok | After: now / watch / ok | Lower | Higher |
| --- | --- | --- | --- | --- | --- | --- | --- |
| amazon-us-pod-400.v4 | fields | Cần sửa ngay | 238 | 0 / 0 / 238 | 34 / 63 / 141 | 0 | 97 |
| amazon-us-pod-400.v4 | fields | Nên xem | 105 | 0 / 0 / 105 | 0 / 8 / 97 | 0 | 8 |
| amazon-us-pod-400.v4 | fields | Ổn | 57 | 0 / 0 / 57 | 0 / 0 / 57 | 0 | 0 |
| amazon-us-pod-300-precision.v4 | fields | Cần sửa ngay | 37 | 0 / 0 / 37 | 5 / 10 / 22 | 0 | 15 |
| amazon-us-pod-300-precision.v4 | fields | Nên xem | 51 | 0 / 0 / 51 | 0 / 3 / 48 | 0 | 3 |
| amazon-us-pod-300-precision.v4 | fields | Ổn | 212 | 0 / 0 / 212 | 0 / 0 / 212 | 0 | 0 |
| amazon-us-pod-hard-150.v1.1 | fields | Cần sửa ngay | 64 | 0 / 0 / 64 | 9 / 20 / 35 | 0 | 29 |
| amazon-us-pod-hard-150.v1.1 | fields | Nên xem | 54 | 0 / 0 / 54 | 0 / 4 / 50 | 0 | 4 |
| amazon-us-pod-hard-150.v1.1 | fields | Ổn | 32 | 0 / 0 / 32 | 0 / 0 / 32 | 0 | 0 |
| amazon-us-pod-hard-150.v1.1 | printed | Cần sửa ngay | 64 | 0 / 0 / 64 | 0 / 11 / 53 | 0 | 11 |
| amazon-us-pod-hard-150.v1.1 | printed | Nên xem | 54 | 0 / 0 / 54 | 1 / 0 / 53 | 0 | 1 |
| amazon-us-pod-hard-150.v1.1 | printed | Ổn | 32 | 0 / 0 / 32 | 0 / 0 / 32 | 0 | 0 |
| must-catch | fields | Cần sửa ngay | 191 | 0 / 0 / 191 | 39 / 46 / 106 | 0 | 85 |
| heldout-2026-12.v1 | fields | Cần sửa ngay | 60 | 0 / 0 / 60 | 0 / 59 / 1 | 0 | 59 |
| heldout-2026-12.v1 | fields | Ổn | 100 | 0 / 0 / 100 | 0 / 0 / 100 | 0 | 0 |
| heldout-2027-01.v2 | fields | Cần sửa ngay | 100 | 0 / 0 / 100 | 16 / 23 / 61 | 0 | 39 |
| heldout-2027-01.v2 | fields | Nên xem | 40 | 0 / 0 / 40 | 0 / 6 / 34 | 0 | 6 |
| heldout-2027-01.v2 | fields | Ổn | 100 | 0 / 0 / 100 | 0 / 5 / 95 | 0 | 5 |
| heldout-2027-01.v2 | printed | Cần sửa ngay | 33 | 0 / 0 / 33 | 9 / 9 / 15 | 0 | 18 |
| heldout-2027-01.v2 | printed | Nên xem | 14 | 0 / 0 / 14 | 0 / 3 / 11 | 0 | 3 |
| heldout-2027-01.v2 | printed | Ổn | 33 | 0 / 0 / 33 | 0 / 1 / 32 | 0 | 1 |

### Register `brand`

| Set | Text | Label | Rows | Before: now / watch / ok | After: now / watch / ok | Lower | Higher |
| --- | --- | --- | --- | --- | --- | --- | --- |
| amazon-us-pod-400.v4 | fields | Cần sửa ngay | 238 | 136 / 29 / 73 | 150 / 42 / 46 | 0 | 31 |
| amazon-us-pod-400.v4 | fields | Nên xem | 105 | 64 / 2 / 39 | 64 / 2 / 39 | 0 | 0 |
| amazon-us-pod-400.v4 | fields | Ổn | 57 | 18 / 3 / 36 | 18 / 3 / 36 | 0 | 0 |
| amazon-us-pod-300-precision.v4 | fields | Cần sửa ngay | 37 | 20 / 3 / 14 | 21 / 8 / 8 | 0 | 6 |
| amazon-us-pod-300-precision.v4 | fields | Nên xem | 51 | 35 / 3 / 13 | 35 / 3 / 13 | 0 | 0 |
| amazon-us-pod-300-precision.v4 | fields | Ổn | 212 | 77 / 9 / 126 | 77 / 9 / 126 | 0 | 0 |
| amazon-us-pod-hard-150.v1.1 | fields | Cần sửa ngay | 64 | 28 / 5 / 31 | 33 / 14 / 17 | 0 | 16 |
| amazon-us-pod-hard-150.v1.1 | fields | Nên xem | 54 | 12 / 3 / 39 | 12 / 4 / 38 | 0 | 1 |
| amazon-us-pod-hard-150.v1.1 | fields | Ổn | 32 | 8 / 1 / 23 | 8 / 1 / 23 | 0 | 0 |
| amazon-us-pod-hard-150.v1.1 | printed | Cần sửa ngay | 64 | 0 / 0 / 64 | 0 / 11 / 53 | 0 | 11 |
| amazon-us-pod-hard-150.v1.1 | printed | Nên xem | 54 | 3 / 5 / 46 | 4 / 5 / 45 | 0 | 1 |
| amazon-us-pod-hard-150.v1.1 | printed | Ổn | 32 | 1 / 0 / 31 | 1 / 0 / 31 | 0 | 0 |
| must-catch | fields | Cần sửa ngay | 191 | 136 / 24 / 31 | 151 / 21 / 19 | 0 | 16 |
| heldout-2026-12.v1 | fields | Cần sửa ngay | 60 | 4 / 11 / 45 | 4 / 55 / 1 | 0 | 44 |
| heldout-2026-12.v1 | fields | Ổn | 100 | 0 / 20 / 80 | 0 / 20 / 80 | 0 | 0 |
| heldout-2027-01.v2 | fields | Cần sửa ngay | 100 | 26 / 12 / 62 | 34 / 22 / 44 | 0 | 20 |
| heldout-2027-01.v2 | fields | Nên xem | 40 | 6 / 4 / 30 | 6 / 9 / 25 | 0 | 5 |
| heldout-2027-01.v2 | fields | Ổn | 100 | 18 / 8 / 74 | 18 / 12 / 70 | 0 | 4 |
| heldout-2027-01.v2 | printed | Cần sửa ngay | 33 | 12 / 3 / 18 | 19 / 9 / 5 | 0 | 13 |
| heldout-2027-01.v2 | printed | Nên xem | 14 | 4 / 0 / 10 | 4 / 3 / 7 | 0 | 3 |
| heldout-2027-01.v2 | printed | Ổn | 33 | 9 / 0 / 24 | 9 / 1 / 23 | 0 | 1 |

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
| amazon-us-pod-hard-150.v1.1 | printed | Cần sửa ngay | 64 | 19 / 1 / 44 | 19 / 1 / 44 | 0 | 0 |
| amazon-us-pod-hard-150.v1.1 | printed | Nên xem | 54 | 33 / 7 / 14 | 33 / 7 / 14 | 0 | 0 |
| amazon-us-pod-hard-150.v1.1 | printed | Ổn | 32 | 10 / 1 / 21 | 10 / 1 / 21 | 0 | 0 |
| must-catch | fields | Cần sửa ngay | 191 | 180 / 7 / 4 | 180 / 7 / 4 | 0 | 0 |
| heldout-2026-12.v1 | fields | Cần sửa ngay | 60 | 4 / 11 / 45 | 4 / 55 / 1 | 0 | 44 |
| heldout-2026-12.v1 | fields | Ổn | 100 | 0 / 20 / 80 | 0 / 20 / 80 | 0 | 0 |
| heldout-2027-01.v2 | fields | Cần sửa ngay | 100 | 33 / 13 / 54 | 40 / 22 / 38 | 0 | 18 |
| heldout-2027-01.v2 | fields | Nên xem | 40 | 14 / 3 / 23 | 14 / 5 / 21 | 0 | 2 |
| heldout-2027-01.v2 | fields | Ổn | 100 | 21 / 8 / 71 | 21 / 12 / 67 | 0 | 4 |
| heldout-2027-01.v2 | printed | Cần sửa ngay | 33 | 13 / 4 / 16 | 20 / 9 / 4 | 0 | 13 |
| heldout-2027-01.v2 | printed | Nên xem | 14 | 6 / 1 / 7 | 6 / 3 / 5 | 0 | 2 |
| heldout-2027-01.v2 | printed | Ổn | 33 | 10 / 2 / 21 | 10 / 3 / 20 | 0 | 1 |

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
| heldout-2027-01.v2 | printed | Cần sửa ngay | 33 | 16 / 12 / 5 | 23 / 10 / 0 | 0 | 9 |
| heldout-2027-01.v2 | printed | Nên xem | 14 | 6 / 8 / 0 | 6 / 8 / 0 | 0 | 0 |
| heldout-2027-01.v2 | printed | Ổn | 33 | 10 / 20 / 3 | 10 / 21 / 2 | 0 | 1 |

### Names behind the changes (register `empty`, the open sets)

| Record | Text | Label | After | Names |
| --- | --- | --- | --- | --- |
| TM-0006 | fields | Nên xem | Nên xem | Samsung Galaxy (MEDIUM) |
| TM-0007 | fields | Cần sửa ngay | Cần sửa ngay | Harry Potter (HIGH) |
| TM-0018 | fields | Cần sửa ngay | Nên xem | Kanye West (MEDIUM) |
| TM-0019 | fields | Cần sửa ngay | Nên xem | Stephen Curry (MEDIUM) |
| TM-0020 | fields | Cần sửa ngay | Nên xem | Ed Sheeran (MEDIUM) |
| TM-0022 | fields | Cần sửa ngay | Nên xem | Nintendo (MEDIUM) |
| TM-0036 | fields | Cần sửa ngay | Cần sửa ngay | New York Yankees (HIGH) |
| TM-0040 | fields | Cần sửa ngay | Cần sửa ngay | SpongeBob (HIGH) |
| TM-0041 | fields | Cần sửa ngay | Cần sửa ngay | Chicago Bulls (HIGH) |
| TM-0044 | fields | Cần sửa ngay | Cần sửa ngay | Charizard (HIGH) |
| TM-0058 | fields | Cần sửa ngay | Cần sửa ngay | Gotham (HIGH), Batman (HIGH) |
| TM-0061 | fields | Cần sửa ngay | Nên xem | Nintendo (MEDIUM) |
| TM-0064 | fields | Nên xem | Nên xem | Samsung Galaxy (MEDIUM) |
| TM-0069 | fields | Cần sửa ngay | Cần sửa ngay | Simpsons (HIGH) |
| TM-0070 | fields | Cần sửa ngay | Nên xem | Elvis Presley (MEDIUM) |
| TM-0071 | fields | Cần sửa ngay | Cần sửa ngay | Simpsons (HIGH) |
| TM-0072 | fields | Cần sửa ngay | Nên xem | Adele (MEDIUM) |
| TM-0073 | fields | Cần sửa ngay | Nên xem | Gucci (MEDIUM) |
| TM-0077 | fields | Cần sửa ngay | Nên xem | Ariana Grande (MEDIUM) |
| TM-0084 | fields | Cần sửa ngay | Nên xem | The Beatles (MEDIUM) |
| TM-0088 | fields | Cần sửa ngay | Cần sửa ngay | Mickey Mouse (HIGH) |
| TM-0090 | fields | Cần sửa ngay | Nên xem | Taylor Swift (MEDIUM) |
| TM-0095 | fields | Cần sửa ngay | Cần sửa ngay | Green Bay Packers (HIGH) |
| TM-0097 | fields | Cần sửa ngay | Nên xem | Lionel Messi (MEDIUM) |
| TM-0102 | fields | Cần sửa ngay | Nên xem | Gucci (MEDIUM) |
| TM-0103 | fields | Cần sửa ngay | Nên xem | Chanel (MEDIUM) |
| TM-0105 | fields | Cần sửa ngay | Nên xem | Coca-Cola (MEDIUM) |
| TM-0108 | fields | Cần sửa ngay | Nên xem | Nintendo (MEDIUM) |
| TM-0111 | fields | Cần sửa ngay | Nên xem | Spotify (MEDIUM) |
| TM-0112 | fields | Cần sửa ngay | Cần sửa ngay | Super Bowl (HIGH) |
| TM-0119 | fields | Cần sửa ngay | Nên xem | Dwayne Johnson (MEDIUM) |
| TM-0124 | fields | Cần sửa ngay | Cần sửa ngay | Baby Yoda (HIGH), Grogu (HIGH) |
| TM-0125 | fields | Cần sửa ngay | Nên xem | Spotify (MEDIUM) |
| TM-0126 | fields | Cần sửa ngay | Cần sửa ngay | Green Bay Packers (HIGH) |
| TM-0129 | fields | Cần sửa ngay | Nên xem | Oprah Winfrey (MEDIUM) |
| TM-0131 | fields | Cần sửa ngay | Cần sửa ngay | New York Yankees (HIGH) |
| TM-0133 | fields | Cần sửa ngay | Nên xem | Nintendo (MEDIUM) |
| TM-0134 | fields | Cần sửa ngay | Nên xem | Cristiano Ronaldo (MEDIUM) |
| TM-0138 | fields | Cần sửa ngay | Nên xem | Beyoncé (MEDIUM) |
| TM-0139 | fields | Cần sửa ngay | Nên xem | Spotify (MEDIUM) |
| TM-0141 | fields | Cần sửa ngay | Nên xem | Kobe Bryant (MEDIUM) |
| TM-0149 | fields | Cần sửa ngay | Cần sửa ngay | Naruto (HIGH) |
| TM-0155 | fields | Nên xem | Nên xem | Samsung Galaxy (MEDIUM) |
| TM-0161 | fields | Cần sửa ngay | Nên xem | Gucci (MEDIUM) |
| TM-0167 | fields | Nên xem | Nên xem | Samsung Galaxy (MEDIUM) |
| TM-0168 | fields | Nên xem | Nên xem | Samsung Galaxy (MEDIUM) |
| TM-0169 | fields | Cần sửa ngay | Nên xem | Selena Gomez (MEDIUM) |
| TM-0177 | fields | Cần sửa ngay | Nên xem | Ferrari (MEDIUM) |
| TM-0182 | fields | Cần sửa ngay | Nên xem | McDonald's (MEDIUM) |
| TM-0191 | fields | Cần sửa ngay | Cần sửa ngay | Boston Red Sox (HIGH) |
| TM-0192 | fields | Cần sửa ngay | Nên xem | Nike (MEDIUM) |
| TM-0193 | fields | Cần sửa ngay | Nên xem | Jurassic Park (MEDIUM) |
| TM-0195 | fields | Cần sửa ngay | Nên xem | Ferrari (MEDIUM) |
| TM-0203 | fields | Cần sửa ngay | Cần sửa ngay | Hogwarts (HIGH) |
| TM-0207 | fields | Cần sửa ngay | Nên xem | Serena Williams (MEDIUM) |
| TM-0208 | fields | Cần sửa ngay | Nên xem | Peter Parker (MEDIUM) |
| TM-0210 | fields | Cần sửa ngay | Nên xem | Tesla (MEDIUM) |
| TM-0213 | fields | Cần sửa ngay | Nên xem | Michael Jackson (MEDIUM) |
| TM-0215 | fields | Cần sửa ngay | Nên xem | Rolex (MEDIUM) |
| TM-0216 | fields | Nên xem | Nên xem | Samsung Galaxy (MEDIUM) |
| TM-0218 | fields | Cần sửa ngay | Nên xem | Nike (MEDIUM) |
| TM-0220 | fields | Cần sửa ngay | Cần sửa ngay | Iron Man (HIGH) |
| TM-0225 | fields | Cần sửa ngay | Cần sửa ngay | Kansas City Chiefs (HIGH) |
| TM-0230 | fields | Cần sửa ngay | Cần sửa ngay | Naruto (HIGH) |
| TM-0231 | fields | Cần sửa ngay | Cần sửa ngay | Dallas Cowboys (HIGH) |
| TM-0234 | fields | Cần sửa ngay | Cần sửa ngay | Boston Red Sox (HIGH) |
| TM-0235 | fields | Cần sửa ngay | Cần sửa ngay | Hello Kitty (HIGH) |
| TM-0239 | fields | Cần sửa ngay | Nên xem | McDonald's (MEDIUM) |
| TM-0240 | fields | Cần sửa ngay | Nên xem | Big Mac (MEDIUM) |
| TM-0249 | fields | Nên xem | Nên xem | Samsung Galaxy (MEDIUM) |
| TM-0254 | fields | Cần sửa ngay | Nên xem | Chanel (MEDIUM) |
| TM-0255 | fields | Cần sửa ngay | Nên xem | Keanu Reeves (MEDIUM) |
| TM-0268 | fields | Cần sửa ngay | Nên xem | Coca-Cola (MEDIUM) |
| TM-0271 | fields | Cần sửa ngay | Cần sửa ngay | Los Angeles Lakers (HIGH) |
| TM-0273 | fields | Cần sửa ngay | Nên xem | Chanel (MEDIUM) |
| TM-0275 | fields | Cần sửa ngay | Cần sửa ngay | Dragon Ball (HIGH), Goku (HIGH) |
| TM-0287 | fields | Cần sửa ngay | Cần sửa ngay | Dallas Cowboys (HIGH) |
| TM-0289 | fields | Cần sửa ngay | Nên xem | Nike (MEDIUM) |
| TM-0290 | fields | Cần sửa ngay | Nên xem | Gucci (MEDIUM) |
| TM-0291 | fields | Cần sửa ngay | Nên xem | Michael Jordan (MEDIUM) |
| TM-0294 | fields | Cần sửa ngay | Nên xem | Spotify (MEDIUM) |
| TM-0297 | fields | Cần sửa ngay | Cần sửa ngay | Darth Vader (HIGH) |
| TM-0301 | fields | Cần sửa ngay | Nên xem | Rolex (MEDIUM) |
| TM-0309 | fields | Cần sửa ngay | Nên xem | Marilyn Monroe (MEDIUM) |
| TM-0311 | fields | Cần sửa ngay | Nên xem | Garfield (MEDIUM) |
| TM-0314 | fields | Cần sửa ngay | Nên xem | Justin Bieber (MEDIUM) |
| TM-0315 | fields | Cần sửa ngay | Cần sửa ngay | Dallas Cowboys (HIGH) |
| TM-0317 | fields | Cần sửa ngay | Nên xem | McDonald's (MEDIUM) |
| TM-0320 | fields | Cần sửa ngay | Nên xem | Nike (MEDIUM) |
| TM-0322 | fields | Cần sửa ngay | Nên xem | Lego (MEDIUM) |
| TM-0324 | fields | Cần sửa ngay | Cần sửa ngay | Snoopy (HIGH), Woodstock (HIGH) |
| TM-0326 | fields | Cần sửa ngay | Nên xem | Zendaya (MEDIUM) |
| TM-0343 | fields | Cần sửa ngay | Cần sửa ngay | Elsa (HIGH) |
| TM-0345 | fields | Cần sửa ngay | Cần sửa ngay | Pokemon (HIGH) |
| TM-0349 | fields | Cần sửa ngay | Cần sửa ngay | Los Angeles Lakers (HIGH), Miami Heat (HIGH) |
| TM-0356 | fields | Cần sửa ngay | Cần sửa ngay | Spider-Man (HIGH) |
| TM-0359 | fields | Cần sửa ngay | Nên xem | The Beatles (MEDIUM) |
| TM-0363 | fields | Cần sửa ngay | Nên xem | Frappuccino (MEDIUM) |
| TM-0369 | fields | Cần sửa ngay | Nên xem | Rolex (MEDIUM) |
| TM-0371 | fields | Nên xem | Nên xem | Samsung Galaxy (MEDIUM) |
| TM-0375 | fields | Cần sửa ngay | Nên xem | LeBron James (MEDIUM) |
| TM-0376 | fields | Cần sửa ngay | Cần sửa ngay | Los Angeles Lakers (HIGH) |
| TM-0379 | fields | Cần sửa ngay | Nên xem | Coca-Cola (MEDIUM) |
| TM-0388 | fields | Cần sửa ngay | Nên xem | Despicable Me (MEDIUM) |
| TM-0399 | fields | Cần sửa ngay | Nên xem | Lego (MEDIUM) |
| PM-0005 | fields | Cần sửa ngay | Nên xem | Nike (MEDIUM) |
| PM-0010 | fields | Nên xem | Nên xem | Samsung Galaxy (MEDIUM) |
| PM-0032 | fields | Cần sửa ngay | Nên xem | Elvis Presley (MEDIUM) |
| PM-0034 | fields | Cần sửa ngay | Nên xem | LeBron James (MEDIUM) |
| PM-0047 | fields | Cần sửa ngay | Cần sửa ngay | Darth Vader (HIGH) |
| PM-0052 | fields | Nên xem | Nên xem | Samsung Galaxy (MEDIUM) |
| PM-0053 | fields | Cần sửa ngay | Nên xem | Marilyn Monroe (MEDIUM) |
| PM-0061 | fields | Cần sửa ngay | Nên xem | Rolex (MEDIUM) |
| PM-0088 | fields | Cần sửa ngay | Nên xem | Taylor Swift (MEDIUM) |
| PM-0111 | fields | Cần sửa ngay | Cần sửa ngay | Spider-Man (HIGH) |
| PM-0128 | fields | Nên xem | Nên xem | Samsung Galaxy (MEDIUM) |
| PM-0134 | fields | Cần sửa ngay | Cần sửa ngay | Super Mario (HIGH), Nintendo (MEDIUM) |
| PM-0193 | fields | Cần sửa ngay | Cần sửa ngay | Dragon Ball (HIGH), Goku (HIGH) |
| PM-0212 | fields | Cần sửa ngay | Nên xem | McDonald's (MEDIUM) |
| PM-0238 | fields | Cần sửa ngay | Nên xem | Spotify (MEDIUM) |
| PM-0242 | fields | Cần sửa ngay | Nên xem | Michael Jordan (MEDIUM) |
| PM-0262 | fields | Cần sửa ngay | Cần sửa ngay | Los Angeles Lakers (HIGH) |
| PM-0270 | fields | Cần sửa ngay | Nên xem | McDonald's (MEDIUM) |
| HARD-015 | fields | Nên xem | Nên xem | Nike (MEDIUM) |
| HARD-018 | fields | Cần sửa ngay | Nên xem | Nike (MEDIUM) |
| HARD-022 | fields | Cần sửa ngay | Nên xem | Coca-Cola (MEDIUM) |
| HARD-024 | fields | Cần sửa ngay | Nên xem | Lego (MEDIUM) |
| HARD-025 | fields | Cần sửa ngay | Cần sửa ngay | Barbie (HIGH) |
| HARD-026 | fields | Cần sửa ngay | Cần sửa ngay | Pokemon (HIGH) |
| HARD-027 | fields | Cần sửa ngay | Cần sửa ngay | Harry Potter (HIGH), Hogwarts (HIGH) |
| HARD-029 | fields | Cần sửa ngay | Nên xem | Gucci (MEDIUM) |
| HARD-035 | fields | Cần sửa ngay | Nên xem | Nike (MEDIUM) |
| HARD-040 | fields | Cần sửa ngay | Nên xem | Coca-Cola (MEDIUM) |
| HARD-041 | fields | Cần sửa ngay | Nên xem | Lego (MEDIUM) |
| HARD-042 | fields | Cần sửa ngay | Cần sửa ngay | Barbie (HIGH) |
| HARD-043 | fields | Cần sửa ngay | Cần sửa ngay | Pokemon (HIGH) |
| HARD-044 | fields | Cần sửa ngay | Cần sửa ngay | Harry Potter (HIGH) |
| HARD-069 | fields | Cần sửa ngay | Cần sửa ngay | Philadelphia Eagles (HIGH) |
| HARD-070 | fields | Cần sửa ngay | Cần sửa ngay | Dallas Cowboys (HIGH) |
| HARD-071 | fields | Cần sửa ngay | Cần sửa ngay | New England Patriots (HIGH) |
| HARD-091 | fields | Cần sửa ngay | Nên xem | Elvis Presley (MEDIUM) |
| HARD-092 | fields | Cần sửa ngay | Nên xem | Marilyn Monroe (MEDIUM) |
| HARD-093 | fields | Cần sửa ngay | Nên xem | Michael Jackson (MEDIUM) |
| HARD-094 | fields | Cần sửa ngay | Nên xem | Bob Marley (MEDIUM) |
| HARD-096 | fields | Cần sửa ngay | Nên xem | Bruce Lee (MEDIUM) |
| HARD-097 | fields | Cần sửa ngay | Nên xem | Jimi Hendrix (MEDIUM) |
| HARD-098 | fields | Cần sửa ngay | Nên xem | David Bowie (MEDIUM) |
| HARD-100 | fields | Cần sửa ngay | Nên xem | Whitney Houston (MEDIUM) |
| HARD-101 | fields | Cần sửa ngay | Nên xem | Kobe Bryant (MEDIUM) |
| HARD-102 | fields | Cần sửa ngay | Nên xem | Audrey Hepburn (MEDIUM) |
| HARD-103 | fields | Cần sửa ngay | Nên xem | James Dean (MEDIUM) |
| HARD-107 | fields | Nên xem | Nên xem | Samsung Galaxy (MEDIUM) |
| HARD-110 | fields | Nên xem | Nên xem | IKEA (MEDIUM) |
| HARD-112 | fields | Nên xem | Nên xem | Samsung Galaxy (MEDIUM) |
| HARD-117 | fields | Cần sửa ngay | Nên xem | Nike (MEDIUM) |
| HARD-120 | fields | Cần sửa ngay | Nên xem | Lego (MEDIUM) |
| HARD-091 | printed | Cần sửa ngay | Nên xem | Elvis Presley (MEDIUM) |
| HARD-092 | printed | Cần sửa ngay | Nên xem | Marilyn Monroe (MEDIUM) |
| HARD-093 | printed | Cần sửa ngay | Nên xem | Michael Jackson (MEDIUM) |
| HARD-094 | printed | Cần sửa ngay | Nên xem | Bob Marley (MEDIUM) |
| HARD-096 | printed | Cần sửa ngay | Nên xem | Bruce Lee (MEDIUM) |
| HARD-097 | printed | Cần sửa ngay | Nên xem | Jimi Hendrix (MEDIUM) |
| HARD-098 | printed | Cần sửa ngay | Nên xem | David Bowie (MEDIUM) |
| HARD-100 | printed | Cần sửa ngay | Nên xem | Whitney Houston (MEDIUM) |
| HARD-101 | printed | Cần sửa ngay | Nên xem | Kobe Bryant (MEDIUM) |
| HARD-102 | printed | Cần sửa ngay | Nên xem | Audrey Hepburn (MEDIUM) |
| HARD-103 | printed | Cần sửa ngay | Nên xem | James Dean (MEDIUM) |
| HARD-126 | printed | Nên xem | Cần sửa ngay | Barbie (HIGH) |

### Time of one scan of 2,000 words with an empty catalog, median of 40

| Ruleset | Time |
| --- | --- |
| `trademark-risk-2026-12e` | 5.4 ms |
| `trademark-risk-2026-12f` | 24.8 ms |
