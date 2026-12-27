# ADR-134: the classes of a product, and words the catalog shows to be ordinary

Status: proposed, 2026-12-25.

## Context

Measured on 2026-12-25 with the October 2026 USPTO catalog (1,040,779 marks) and `trademark-risk-2026-12i`:

- On 120 new listings that the lists had never seen, 57 of 60 risky ones were flagged and 12 of 60 clean ones were "Cần sửa ngay".
- Only the Amazon table of `template_product_types` gave product classes, so no Etsy listing had any. A mark of another kind of goods was not lowered.
- The text printed on a stored listing was checked without classes, and the design check did not ask for the product.
- Everyday words that no list holds (pickleball, nana, irish, camo) were treated as distinctive, although each stands in 40 or more marks of several words of the catalog.
- "Arrives in one piece" made a mug "Nên xem", because One Piece is on the character list.

## Decision

### 1. The classes of a listing

The first that answers:

1. the product type of its template (`noise_reduction.template_product_types`, with more print-on-demand goods of Amazon);
2. for Etsy, its category (`noise_reduction.category_classes`): each part of the path from the last one up, as a whole and then by its last word; a plural counts as its singular;
3. the default classes of its project;
4. the product noun of its title (`noise_reduction.title_nouns`), only when the title names exactly one kind of product.

When nothing answers, the classes are unknown and nothing is lowered, as before. The panel of a listing's findings says which classes were used and where they came from. Both tables are a first draft written
from memory, not checked against Etsy's category tree or Amazon's product type definitions.

### 2. Printed text and designs

- `noise_reduction.classes_on_printed_text` gives the same classes to the text printed on a stored listing.
- The design check has an optional choice "Sản phẩm" (the goods of the ruleset's product table, several allowed). Their classes apply to the text of that design. Without a choice, every class counts, as before.
- The choice is kept with the design (`workspace_design_check.products`, V118) for every later check of it, also after it was given to a seller.

### 3. Words the catalog shows to be ordinary

- `ordinary_words.common_in_catalog_min_marks: 40`: a word that stands in that many different marks of several words of the served catalog version is ordinary, as a word of the lists of
  [ADR-130](ADR-130-a-mark-made-of-ordinary-words.md) is. A limit under 10 is refused.
- Never ordinary this way: the brand and shop name of the listing, a watched mark, `protected_words`, `famous-marks`, every word of the character list (names, franchises, owners), of the event terms and of
  the misspelled brands, and an entry of one word of the teams, slogans and Wikidata labels. A longer entry of those three lists holds cities, nationalities and other words of English.
- The words are counted once per catalog version, at its import and at its activation, or by `admin catalog word-counts` for a version imported before. A check only reads the counts
  (`trademark_catalog_word_count`, `trademark_catalog_word`, V118). Words of fewer than 10 marks are not kept, so a ruleset can raise or lower its limit without counting again.
- A version without counts is checked as before, and the API logs a warning. Once the counts exist, the analysis key of a listing changes, so the workspace is audited again once.
- The finding of such a word says that the catalog holds it in at least that many marks.

### 4. "One Piece"

A name of the character list can be guarded (`famous_name.guarded_characters`). "One Piece" is the character only with a cue (anime, manga, Luffy, Straw Hat, pirate). Without one, it is "Nên xem" only where it is
written exactly as the name ("One Piece" or "ONE PIECE") in the title, the tags or the printed text. After "in" or a word for a baby, and before "swimsuit", "romper" and the like, it is nothing.

### 5. Measured

On 2026-12-25 with the October 2026 catalog and the measuring script of ADR-130. Each cell is rows at "Cần sửa ngay" / "Nên xem" / "Ổn".

| Set | 12i (served) | 12j |
| --- | --- | --- |
| Open sets, 301 clean | 20 / 135 / 146 | 15 / 137 / 149 |
| Open sets, 339 risky | 230 / 82 / 27 | 227 / 85 / 27 |
| Must-catch, 191 | 155 / 35 / 1 | 155 / 35 / 1 |
| heldout-2026-12, 60 risky | 26 / 33 / 1 | 22 / 37 / 1 |
| heldout-2026-12, 100 clean | 100 / 0 / 0 | 100 / 0 / 0 |
| heldout-2027-01, 100 risky | 73 / 22 / 5 | 64 / 30 / 6 |
| heldout-2027-01, 40 "Nên xem" | 5 / 21 / 14 | 4 / 22 / 14 |
| heldout-2027-01, 100 clean | 5 / 38 / 57 | 1 / 41 / 58 |
| Unseen set, 60 clean | 19 / 23 / 18 | 11 / 19 / 30 |
| Unseen set, 53 risky "Cần sửa ngay" | 42 / 9 / 2 | 39 / 11 / 3 |
| Unseen set, 7 "Nên xem" | 3 / 2 / 2 | 3 / 1 / 3 |

With nothing cached, a listing takes 99 ms at the median and 489 ms at the 95th percentile (12i: 79 and 407 ms).

The unseen set is `unseen-pod-120.v1.jsonl` (60 clean and 60 risky, Etsy and Amazon half each), written before any list was changed and judged by totals only. Its writer is also the writer of this change, so
it is not blind.

**The gate is not met, so 12i stays served** and 12j is in the build for the maintainer to measure:

| Limit | 12j |
| --- | --- |
| Open clean at most 15 "Cần sửa ngay" | 15, met |
| Open clean at most 133 "Nên xem" | 137, not met. No clean row has a higher level than with 12i: 3 came down from "Cần sửa ngay" to "Nên xem", 2 to "Ổn", and 1 went from "Nên xem" to "Ổn". This measurement gives 135 for 12i itself, 2 above the limit |
| Open risky missed at most 27, must-catch at most 1 | 27 and 1, met |
| heldout-2026-12 and heldout-2027-01 no worse | one more risky row of heldout-2027-01 is "Ổn" (6 for 5), not met |
| Unseen clean at most 5 of 60 "Cần sửa ngay" | 11, not met. 6 of the 11 rule-and-field causes are in the brand field (open question 6) |
| 95th percentile under 500 ms | 489 ms, met |

What each part does, from runs of 12j with that part taken out (totals only):

- Catalog words: open clean "Cần sửa ngay" 17 to 15, unseen clean 15 to 11.
- Classes on printed text: open clean "Cần sửa ngay" 18 to 15 and "Nên xem" 135 to 137.
- Title nouns: heldout-2027-01 clean "Cần sửa ngay" 3 to 1, and the one extra risky row at "Ổn" (5 without them).
- The Etsy category table and the One Piece guard: no change on these sets.

## Consequences

- One additive migration, V118: two tables of word counts and `workspace_design_check.products`. No change to `/api/v1`. The app API gains the classes line of a listing's findings, the product choices and the choice of a design.
- The role that measures on the server needs `SELECT` on the two new tables ([runbook](../matching/real-catalog-operator-runbook.md)).
- `trademark-setup.sh words` and `noise on` count the words of the stored versions and restart the API; `status` and `check` say when a version is not counted.
- Back: `LISTING_GUARD_TRADEMARK_NOISE_REDUCTION_RULESET=classpath:rulesets/trademark-risk-2026-12i.yaml`. 12i reads no counts and no new class source.

## Open questions

1. A word of a team, slogan or Wikidata entry of several words can become ordinary by the catalog ("irish", "nashville"). Proposal: keep; the whole entry is still found by the famous-name rule.
2. "pirate" is a cue of One Piece, so a title of a swim "one piece" with a pirate theme is "Cần sửa ngay" where it was "Nên xem". Proposal: keep, and use "Báo nhầm" for the numbers.
3. Doormats and phone cases are not offered as products of a design, and their classes (27, 9) are not in the default filter of the catalog import, so a mark registered only there is not found at all, as before.
   Proposal: add both classes to the import filter at the next monthly catalog, after measuring the size.
4. The Etsy category table and the title nouns are unverified. Proposal: compare them with the categories of a few real listings on the server before relying on them; the totals script of ADR-137 counts
   levels and causes, not categories.
5. The panel line of classes is computed when the panel is opened, from the listing as it is now; the draft check shows none. Proposal: keep.
6. A brand or shop name that is a live mark is "Cần sửa ngay" in the brand field, which is most of what stands between the unseen set and its limit ([ADR-131](ADR-131-faster-similar-search-and-misspelled-brands.md),
   open question 1). Proposal: keep the level; show such causes first in "Chất lượng kiểm" and let a lead allow them for a project.
7. The gate is not met. Proposal: keep 12i served. The maintainer measures 12j on their own 120 listings (`LISTING_GUARD_TRADEMARK_NOISE_REDUCTION_RULESET=classpath:rulesets/trademark-risk-2026-12j.yaml`) and
   decides; the names of the next change are meant to bring back the risky rows that product classes lower.

## Amendment (2026-12-27): the same classes on every surface

§1 named the classes of a listing, but the code derived them only for a stored listing. `POST /api/v1/trademark-checks`, the paste
page, the re-audit, the listing edit check, the batch job and the check of a rewrite read a listing from a request and passed no
classes, so one listing could get a higher level there than after an import, and the numbers of ADR-144 were measured with the
classes.

Those checks now derive the classes as a stored listing does: product type of the template table, Etsy category, then the one product
the title names, with an empty project default because they belong to no project. A `product_type` (or a product the person chose)
still wins and is applied as before. Only a ruleset that reduces noise changes; every other ruleset answers as before. The classes are
part of the analysis version, so an answer stored without them is not reused; a check that is new for this reason is counted against
the quota once.

To go back, roll back the release: there is no switch and no migration.

Measured through `POST /api/v1/trademark-checks` with `trademark-risk-2026-12m` and the October 2026 catalog (1,040,779 marks), on the
ADR-144 sets (levels "Cần sửa ngay" / "Nên xem" / "Ổn"; a name is read at the place where it was put):

| Set | Rows | API before | API after | Import path |
|---|---:|---:|---:|---:|
| clean listings of real length | 200 | 16 / 78 / 106 | 10 / 34 / 156 | 10 / 34 / 156 |
| a name in the title | 150 | 139 / 9 / 2 | 136 / 11 / 3 | 136 / 11 / 3 |
| a name in a bullet point | 150 | 76 / 63 / 11 | 62 / 77 / 11 | 62 / 77 / 11 |
| a name in the tags | 150 | 140 / 2 / 8 | 138 / 4 / 8 | 138 / 4 / 8 |

The API now answers every one of the 650 rows as the import path does, so no name is "Ổn" through the API where an import says "Cần
sửa ngay". 20 name placements are lower than the API said before: they are what an import already said. One of them ("Bad Bunny" in
a title) went from "Nên xem" to "Ổn".

### Open questions

1. The Etsy listings export that the re-audit reads has no category column, so the re-audit of such a file uses only the title and
   can stay higher than the import of the same listing. Proposal: keep; the higher level is the safer one.
2. A check outside the workspace has no project, so a project's default classes do not apply there. Proposal: keep.
3. A name that the classes of the product lower is lower on every surface now ("Bad Bunny" in one title is "Ổn", an import
   said so before). Proposal: keep one level everywhere and judge such names in the next change of the name lists.
