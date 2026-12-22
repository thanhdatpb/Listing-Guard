# Synthetic trademark evaluation, 2026-12-11

A measurement of the current scanner, not a pass or fail and not a legal statement. No scanner logic, ruleset or label was changed.

- Data: [the synthetic set](../../trademark-scanner/src/test/resources/eval/synthetic/README.md). Its medium and low labels are not
  ground truth.
- Ruleset: `trademark-risk-2026-11b` (the default the API serves). No product type, no watchlist, noise reduction and risk scorer off.
- Disagreements for human review (brand register, both files):
  [synthetic-trademark-2026-12-11-disagreements.csv](synthetic-trademark-2026-12-11-disagreements.csv).
- Reproduce: `./mvnw -B -pl trademark-scanner -am test`, then read `trademark-scanner/target/synthetic-trademark-eval/`.

## Input and levels

| Record field | Scanner input | Scanned |
| --- | --- | --- |
| `title` | `title` | yes |
| `bullets` | `bulletPoints`, each its own field | yes |
| `description` | `description` | yes |
| `search_terms` | `searchTerms`, one text | yes |
| `brand` | `brand` | yes |

All five listing fields of the set are scanned. The set has no tags, shop name, category or product type. The category is never
scanned by this ruleset, and without a product type no level is lowered for being outside a mark's classes. The other record fields
are labels.

Scanner level to label: `HIGH` is `Cần sửa ngay`, `MEDIUM` is `Nên xem`, `LOW` is `Ổn` (the workspace keeps only `HIGH` and `MEDIUM`
trademark findings).

## The three registers

The result depends on the catalog more than on anything else, and the repository holds no real one. So each file is measured three times.

| Register | Contents | Read it as |
| --- | --- | --- |
| `demo` | The shipped DEMO catalog (invented marks). | The scanner knows no mark of the set. |
| `brand` | Brand names only: [reference-register.txt](../../trademark-scanner/src/test/resources/eval/synthetic/reference-register.txt). | The main measurement. |
| `phrase` | `brand` plus every `mark_text` of both files except the misspellings. | An upper bound built from the labels themselves; its recall is not evidence of what a real register gives. |

None of them is the USPTO catalog. A real register holds far more marks that are ordinary words, so expect **more** false alerts than
shown here. The in-memory catalog also finds fuzzy candidates with its own trigram code, not with `pg_trgm`.

## Findings (`brand` register)

| | main (400) | precision (300) |
| --- | --: | --: |
| Records labelled other than `Ổn` that raise any alert | 231/346 (67%) | 63/90 (70%) |
| `Cần sửa ngay` reported as `Cần sửa ngay` | 134/238 (56%) | 19/30 (63%) |
| False alerts on `Ổn`, by record | 20/54 (37%) | 84/210 (40%) |
| False alerts on `Ổn`, by unique design phrase | 17/51 (33%) | 46/76 (61%) |

In the realistic mix, 84 of the 147 listings that raise an alert are labelled `Ổn`.

1. **Every false alert on an original listing (`clean_original`) comes from three matches**: `phone` is read as a misspelling of
   `iPhone` (fuzzy, `Nên xem`), `shell` in phone-case text matches the mark `Shell` (`Cần sửa ngay`), and `queen` matches `Queen`.
2. **Ordinary words in their ordinary sense are always `Cần sửa ngay`** (all `generic_word_trap` records labelled `Ổn`). The shipped
   `generic_words` list is empty and the records give no product type.
3. **"Flagged at all" overstates recall**: a record also counts when an unrelated word raised the alert. Compare it with "flagged on
   the labelled text" below; for example no `person_name` record is found for the person's name.
4. **Misspellings are mostly noticed but rarely `Cần sửa ngay`** (41% in the main set): a fuzzy match is `MEDIUM`. `Nkie` and `Vanz`
   are not found (four characters, below `fuzzy_min_chars` 5), nor `Nik3` (a digit is read as a letter only with letters on both
   sides) nor the spaced `N I K E`.
5. **A mark of more than three words can never match** (`max_ngram_tokens` 3; solved in `trademark-risk-2026-12e`, [ADR-114](../adr/ADR-114-long-marks-and-printed-text.md)). This includes two college names of the register itself,
   and 51 of the 400 main records have a longer `mark_text`.
6. **Marks named only in a bullet, description or search term are all found** (`famous_mark_hidden`).
7. Names of people, song lines and many slogans and team nicknames are missed because the register does not hold them. Whether they
   belong in a trademark check at all (publicity and copyright are other rights) is a product decision, not a matching defect.

## The regression floor

`SyntheticTrademarkEvalTest` holds the high-confidence records of the main set against the `brand` register. The two hard rules are not
met today, so the current counts are the floor:

| Rule | Floor | Records that break it |
| --- | --: | --- |
| `Cần sửa ngay` is not reported as `Ổn` | 139/166 | TM-0033, TM-0036, TM-0041, TM-0069, TM-0104, TM-0109, TM-0124, TM-0126, TM-0131, TM-0178, TM-0191, TM-0194, TM-0200, TM-0203, TM-0205, TM-0219, TM-0225, TM-0240, TM-0241, TM-0250, TM-0295, TM-0318, TM-0331, TM-0349, TM-0360, TM-0378, TM-0384 |
| `Ổn` is not reported as `Cần sửa ngay` | 5/18 | TM-0043, TM-0076, TM-0080, TM-0107, TM-0115, TM-0132, TM-0135, TM-0160, TM-0176, TM-0180, TM-0204, TM-0221, TM-0308 |

The floor counts records, so a change that fixes one record and breaks another passes it.

<!-- generated: trademark-scanner/target/synthetic-trademark-eval/report.md, without its title -->

## Register: demo

### main (400)

Confusion matrix (rows: label, columns: scanner)

| expected \ actual | Cần sửa ngay | Nên xem | Ổn | total |
| --- | --: | --: | --: | --: |
| Cần sửa ngay | 0 | 0 | 238 | 238 |
| Nên xem | 0 | 0 | 108 | 108 |
| Ổn | 0 | 0 | 54 | 54 |

Recall per case_type (records labelled other than Ổn)

| case_type | flagged at all | flagged on the labelled text | Cần sửa ngay reported as Cần sửa ngay |
| --- | --: | --: | --: |
| character_or_franchise | 0/37 (0%) | 0/37 (0%) | 0/37 (0%) |
| common_phrase_registered | 0/36 (0%) | 0/36 (0%) | 0/6 (0%) |
| descriptive_use | 0/36 (0%) | 0/36 (0%) | - |
| famous_mark_direct | 0/37 (0%) | 0/37 (0%) | 0/37 (0%) |
| famous_mark_hidden | 0/37 (0%) | 0/37 (0%) | 0/37 (0%) |
| generic_word_trap | 0/24 (0%) | 0/24 (0%) | - |
| lookalike_spelling | 0/37 (0%) | 0/37 (0%) | 0/37 (0%) |
| person_name | 0/30 (0%) | 0/30 (0%) | 0/30 (0%) |
| quote_lyric | 0/36 (0%) | 0/36 (0%) | 0/24 (0%) |
| sports_college | 0/36 (0%) | 0/36 (0%) | 0/30 (0%) |

False alerts on records labelled Ổn

| case_type | by record: any alert | by record: Cần sửa ngay | by unique phrase: any alert |
| --- | --: | --: | --: |
| all | 0/54 (0%) | 0/54 (0%) | 0/51 (0%) |
| clean_original | 0/36 (0%) | 0/36 (0%) | 0/36 (0%) |
| generic_word_trap | 0/12 (0%) | 0/12 (0%) | 0/9 (0%) |
| person_name | 0/6 (0%) | 0/6 (0%) | 0/6 (0%) |

### precision (300)

Confusion matrix (rows: label, columns: scanner)

| expected \ actual | Cần sửa ngay | Nên xem | Ổn | total |
| --- | --: | --: | --: | --: |
| Cần sửa ngay | 0 | 0 | 30 | 30 |
| Nên xem | 0 | 0 | 60 | 60 |
| Ổn | 0 | 0 | 210 | 210 |

Recall per case_type (records labelled other than Ổn)

| case_type | flagged at all | flagged on the labelled text | Cần sửa ngay reported as Cần sửa ngay |
| --- | --: | --: | --: |
| character_or_franchise | 0/6 (0%) | 0/6 (0%) | 0/6 (0%) |
| common_phrase_registered | 0/10 (0%) | 0/10 (0%) | - |
| descriptive_use | 0/15 (0%) | 0/15 (0%) | - |
| famous_mark_direct | 0/8 (0%) | 0/8 (0%) | 0/8 (0%) |
| famous_mark_hidden | 0/6 (0%) | 0/6 (0%) | 0/6 (0%) |
| generic_word_trap | 0/20 (0%) | 0/20 (0%) | - |
| lookalike_spelling | 0/5 (0%) | 0/5 (0%) | 0/5 (0%) |
| person_name | 0/5 (0%) | 0/5 (0%) | 0/5 (0%) |
| quote_lyric | 0/8 (0%) | 0/8 (0%) | - |
| sports_college | 0/7 (0%) | 0/7 (0%) | - |

False alerts on records labelled Ổn

| case_type | by record: any alert | by record: Cần sửa ngay | by unique phrase: any alert |
| --- | --: | --: | --: |
| all | 0/210 (0%) | 0/210 (0%) | 0/76 (0%) |
| clean_original | 0/140 (0%) | 0/140 (0%) | 0/43 (0%) |
| generic_word_trap | 0/60 (0%) | 0/60 (0%) | 0/27 (0%) |
| person_name | 0/10 (0%) | 0/10 (0%) | 0/6 (0%) |

## Register: brand

### main (400)

Confusion matrix (rows: label, columns: scanner)

| expected \ actual | Cần sửa ngay | Nên xem | Ổn | total |
| --- | --: | --: | --: | --: |
| Cần sửa ngay | 134 | 28 | 76 | 238 |
| Nên xem | 65 | 4 | 39 | 108 |
| Ổn | 18 | 2 | 34 | 54 |

Recall per case_type (records labelled other than Ổn)

| case_type | flagged at all | flagged on the labelled text | Cần sửa ngay reported as Cần sửa ngay |
| --- | --: | --: | --: |
| character_or_franchise | 31/37 (84%) | 26/37 (70%) | 27/37 (73%) |
| common_phrase_registered | 10/36 (28%) | 6/36 (17%) | 6/6 (100%) |
| descriptive_use | 36/36 (100%) | 36/36 (100%) | - |
| famous_mark_direct | 32/37 (86%) | 30/37 (81%) | 31/37 (84%) |
| famous_mark_hidden | 37/37 (100%) | 37/37 (100%) | 37/37 (100%) |
| generic_word_trap | 24/24 (100%) | 24/24 (100%) | - |
| lookalike_spelling | 31/37 (84%) | 30/37 (81%) | 15/37 (41%) |
| person_name | 7/30 (23%) | 0/30 (0%) | 3/30 (10%) |
| quote_lyric | 7/36 (19%) | 2/36 (6%) | 2/24 (8%) |
| sports_college | 16/36 (44%) | 9/36 (25%) | 13/30 (43%) |

False alerts on records labelled Ổn

| case_type | by record: any alert | by record: Cần sửa ngay | by unique phrase: any alert |
| --- | --: | --: | --: |
| all | 20/54 (37%) | 18/54 (33%) | 17/51 (33%) |
| clean_original | 7/36 (19%) | 5/36 (14%) | 7/36 (19%) |
| generic_word_trap | 12/12 (100%) | 12/12 (100%) | 9/9 (100%) |
| person_name | 1/6 (17%) | 1/6 (17%) | 1/6 (17%) |

What raised them (records per match, ten most frequent)

| match | records |
| --- | --: |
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

### precision (300)

Confusion matrix (rows: label, columns: scanner)

| expected \ actual | Cần sửa ngay | Nên xem | Ổn | total |
| --- | --: | --: | --: | --: |
| Cần sửa ngay | 19 | 2 | 9 | 30 |
| Nên xem | 38 | 4 | 18 | 60 |
| Ổn | 75 | 9 | 126 | 210 |

Recall per case_type (records labelled other than Ổn)

| case_type | flagged at all | flagged on the labelled text | Cần sửa ngay reported as Cần sửa ngay |
| --- | --: | --: | --: |
| character_or_franchise | 4/6 (67%) | 3/6 (50%) | 4/6 (67%) |
| common_phrase_registered | 1/10 (10%) | 0/10 (0%) | - |
| descriptive_use | 15/15 (100%) | 15/15 (100%) | - |
| famous_mark_direct | 8/8 (100%) | 8/8 (100%) | 8/8 (100%) |
| famous_mark_hidden | 6/6 (100%) | 6/6 (100%) | 6/6 (100%) |
| generic_word_trap | 20/20 (100%) | 20/20 (100%) | - |
| lookalike_spelling | 3/5 (60%) | 3/5 (60%) | 1/5 (20%) |
| person_name | 0/5 (0%) | 0/5 (0%) | 0/5 (0%) |
| quote_lyric | 4/8 (50%) | 0/8 (0%) | - |
| sports_college | 2/7 (29%) | 0/7 (0%) | - |

False alerts on records labelled Ổn

| case_type | by record: any alert | by record: Cần sửa ngay | by unique phrase: any alert |
| --- | --: | --: | --: |
| all | 84/210 (40%) | 75/210 (36%) | 46/76 (61%) |
| clean_original | 24/140 (17%) | 15/140 (11%) | 19/43 (44%) |
| generic_word_trap | 60/60 (100%) | 60/60 (100%) | 27/27 (100%) |
| person_name | 0/10 (0%) | 0/10 (0%) | 0/6 (0%) |

What raised them (records per match, ten most frequent)

| match | records |
| --- | --: |
| catalog_fuzzy: 'phone' ~ iPhone | 34 |
| catalog_exact: 'shell' ~ Shell | 21 |
| catalog_exact: 'everest' ~ Everest | 5 |
| catalog_exact: 'liberty' ~ Liberty | 4 |
| catalog_exact: 'titan' ~ Titan | 4 |
| catalog_exact: 'atlas' ~ Atlas | 3 |
| catalog_exact: 'champion' ~ Champion | 3 |
| catalog_exact: 'dove' ~ Dove | 3 |
| catalog_exact: 'eagle' ~ Eagle | 3 |
| catalog_exact: 'mustang' ~ Mustang | 3 |

## Register: phrase

### main (400)

Confusion matrix (rows: label, columns: scanner)

| expected \ actual | Cần sửa ngay | Nên xem | Ổn | total |
| --- | --: | --: | --: | --: |
| Cần sửa ngay | 194 | 18 | 26 | 238 |
| Nên xem | 93 | 6 | 9 | 108 |
| Ổn | 23 | 3 | 28 | 54 |

Recall per case_type (records labelled other than Ổn)

| case_type | flagged at all | flagged on the labelled text | Cần sửa ngay reported as Cần sửa ngay |
| --- | --: | --: | --: |
| character_or_franchise | 36/37 (97%) | 36/37 (97%) | 36/37 (97%) |
| common_phrase_registered | 34/36 (94%) | 33/36 (92%) | 6/6 (100%) |
| descriptive_use | 36/36 (100%) | 36/36 (100%) | - |
| famous_mark_direct | 37/37 (100%) | 37/37 (100%) | 37/37 (100%) |
| famous_mark_hidden | 37/37 (100%) | 37/37 (100%) | 37/37 (100%) |
| generic_word_trap | 24/24 (100%) | 24/24 (100%) | - |
| lookalike_spelling | 31/37 (84%) | 30/37 (81%) | 15/37 (41%) |
| person_name | 30/30 (100%) | 30/30 (100%) | 30/30 (100%) |
| quote_lyric | 11/36 (31%) | 7/36 (19%) | 4/24 (17%) |
| sports_college | 35/36 (97%) | 34/36 (94%) | 29/30 (97%) |

False alerts on records labelled Ổn

| case_type | by record: any alert | by record: Cần sửa ngay | by unique phrase: any alert |
| --- | --: | --: | --: |
| all | 26/54 (48%) | 23/54 (43%) | 23/51 (45%) |
| clean_original | 8/36 (22%) | 5/36 (14%) | 8/36 (22%) |
| generic_word_trap | 12/12 (100%) | 12/12 (100%) | 9/9 (100%) |
| person_name | 6/6 (100%) | 6/6 (100%) | 6/6 (100%) |

What raised them (records per match, ten most frequent)

| match | records |
| --- | --: |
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

### precision (300)

Confusion matrix (rows: label, columns: scanner)

| expected \ actual | Cần sửa ngay | Nên xem | Ổn | total |
| --- | --: | --: | --: | --: |
| Cần sửa ngay | 25 | 2 | 3 | 30 |
| Nên xem | 51 | 5 | 4 | 60 |
| Ổn | 85 | 12 | 113 | 210 |

Recall per case_type (records labelled other than Ổn)

| case_type | flagged at all | flagged on the labelled text | Cần sửa ngay reported as Cần sửa ngay |
| --- | --: | --: | --: |
| character_or_franchise | 5/6 (83%) | 5/6 (83%) | 5/6 (83%) |
| common_phrase_registered | 9/10 (90%) | 9/10 (90%) | - |
| descriptive_use | 15/15 (100%) | 15/15 (100%) | - |
| famous_mark_direct | 8/8 (100%) | 8/8 (100%) | 8/8 (100%) |
| famous_mark_hidden | 6/6 (100%) | 6/6 (100%) | 6/6 (100%) |
| generic_word_trap | 20/20 (100%) | 20/20 (100%) | - |
| lookalike_spelling | 3/5 (60%) | 3/5 (60%) | 1/5 (20%) |
| person_name | 5/5 (100%) | 5/5 (100%) | 5/5 (100%) |
| quote_lyric | 5/8 (63%) | 2/8 (25%) | - |
| sports_college | 7/7 (100%) | 7/7 (100%) | - |

False alerts on records labelled Ổn

| case_type | by record: any alert | by record: Cần sửa ngay | by unique phrase: any alert |
| --- | --: | --: | --: |
| all | 97/210 (46%) | 85/210 (40%) | 53/76 (70%) |
| clean_original | 27/140 (19%) | 15/140 (11%) | 20/43 (47%) |
| generic_word_trap | 60/60 (100%) | 60/60 (100%) | 27/27 (100%) |
| person_name | 10/10 (100%) | 10/10 (100%) | 6/6 (100%) |

What raised them (records per match, ten most frequent)

| match | records |
| --- | --: |
| catalog_fuzzy: 'phone' ~ iPhone | 34 |
| catalog_exact: 'shell' ~ Shell | 21 |
| catalog_exact: 'everest' ~ Everest | 5 |
| catalog_exact: 'liberty' ~ Liberty | 4 |
| catalog_exact: 'titan' ~ Titan | 4 |
| catalog_exact: 'atlas' ~ Atlas | 3 |
| catalog_exact: 'champion' ~ Champion | 3 |
| catalog_exact: 'dove' ~ Dove | 3 |
| catalog_exact: 'eagle' ~ Eagle | 3 |
| catalog_exact: 'mustang' ~ Mustang | 3 |
