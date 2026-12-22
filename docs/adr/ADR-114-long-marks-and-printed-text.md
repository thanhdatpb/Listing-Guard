# ADR-114: marks of more than three words, and one ordinary word printed on a product

Status: proposed, 2026-12-22.

## Context

Read on `main` and checked in the code before building:

- `CatalogHits.grams` stops at `max_ngram_tokens` (3), so a catalog mark of four or more words never matches exactly
  ([synthetic evaluation](../eval/synthetic-trademark-2026-12-11.md), finding 5: 51 of the 400 main records name one).
- The text typed as printed on a design ([ADR-105](ADR-105-text-printed-on-the-design.md)) and the text read on a picture
  ([ADR-104](ADR-104-text-on-listing-pictures.md)) get no noise reduction, an exact catalog match is HIGH, and a HIGH finding blocks
  `READY_TO_EXPORT`. The full USPTO catalog holds about 1.04 million live marks and nearly every ordinary word is one of them, so a design
  that prints one word is "Cần sửa ngay".
- The documents said that the noise reduction serves `trademark-risk-2026-12b`. The code served `12c` since ADR-088.
- [ADR-079](ADR-079-catalog-base-plus-change-lots-and-reverse-matching.md) is a design: there is no `PhraseGrams`, no `index_version` and no reverse matching in the code
  yet. Its text is changed, nothing else.

## Decision

A new ruleset version `trademark-risk-2026-12e`: `12c` plus the three points below. `12d` is the variant of the shadow scorer and is not part of
it. The noise reduction flag (off by default) serves the new version. `LISTING_GUARD_TRADEMARK_NOISE_REDUCTION_RULESET` names another one; `12c`
is the way back and uses the same word list. With the flag off nothing changes.

### 1. Long marks: `matching.max_exact_tokens: 8`

The exact lookup asks for phrases of one to eight words. The similar spellings stay at `max_ngram_tokens` (3), where the cost of a comparison is.
The key is optional: a ruleset without it looks as far as before.

### 2. A long mark over the shorter ones inside it: `matching.prefer_longer_mark: true`

At one place the finding of the highest risk stays, as before. At equal risk the mark of more words now wins, whether the shorter one was a
single word (`catalog_exact`) or a phrase (`catalog_phrase`). The risk decides first, so a long mark never hides a finding that is worse.

An allowlist entry for the long mark also covers the shorter marks inside it at that place: they were already dropped as "the same place".

### 3. Printed text: the section `printed_text`

`TrademarkScanner.scanPrinted` reads the text of `design_text`, `image_ocr` and the design check. A catalog match goes from HIGH to MEDIUM
("Nên xem") when all of this holds:

1. it is an exact match of **one** word;
2. the word is in `common-words-sco-s60-v1` or is one of 28 short function words the ruleset names (`my`, `is`, `of`, ...);
3. the word is not in the `protected_words` of the section, not in those of `noise_reduction`, and not in `famous-marks.v1.txt`;
4. the mark is not on the watchlist.

It never goes lower and is never hidden. The message says that the word is an ordinary English word and is a registered mark, and that a person
decides how it is used. A phrase of two or more words, a similar spelling and the listing fields keep their level. Custom values of an Amazon
listing are read as listing text, not as printed text.

**The word list.** `common-words-sco-s60-v1` fits: it is committed with its hash and its licence, it holds words of three and four letters
(`love`, `mom`, `beer`), and the effect here is "Nên xem" at the lowest. Its size (60) also takes in words that are names of large brands, so the
section has its own `protected_words`. It has no words of one or two letters, hence the short list in the ruleset. The list of the noise reduction
(words of five letters or more) is not changed.

### 4. Two columns on a picture

A mark printed over several lines is found, because the lines are put together in reading order before the check. A mark that runs down one of two
columns was not: the lines of both columns were read as rows. `LISTING_GUARD_WORKSPACE_IMAGE_TEXT_COLUMNS` (off by default) reads a block that is
clearly two columns (two lines or more on each side, a gap of at least one line height, no line across) column by column. It applies to pictures
read from then on.

## Measurements

[Report](../eval/long-marks-and-printed-text-2026-12-22.md), before (`12c`) and after (`12e`), every set and three registers.

- **Gate**: no record labelled "Cần sửa ngay" gets a lower level in the listing fields, in any set and register.
- With the marks of the labels in the register, 8 of 238 (main), 2 of 37 (precision), 1 of 64 (hard) and 3 of 191 (must-catch) records labelled
  "Cần sửa ngay" rise to it. No record labelled "Ổn" changes in the listing fields.
- With every ordinary word as a mark, the printed text of rows labelled "Ổn" goes from 30 to 10 "Cần sửa ngay" of 32, and that of rows labelled
  "Cần sửa ngay" from 64 to 19 of 64. All 45 are listed in the report. In none of them is the labelled mark in the printed text: it is in the title
  or the search terms, which are read as before.
- Looking up a description of 2,000 words in a generated table of 1,000,000 marks asks for 14,399 phrases instead of 4,424. The exact lookup goes from
  29 to 84 ms (median) and from 35 to 124 ms (95th percentile) on a local PostgreSQL.

## Consequences

- With the noise reduction on, the first start with this version audits the workspace again once, because the ruleset is part of the hash.
- A slogan of four or more words that is a registered mark is now "Cần sửa ngay". On the labelled sets this also raises rows labelled "Nên xem"
  (14 of 105, 6 of 51).
- A design that prints one ordinary word no longer stops an export. A person still sees it.

## Open questions

1. `protected_words` of `printed_text` is a first draft (about 60 words that are also large brands, characters or teams). Recommendation: read it
   again after `measure-designs.sh` ran on real designs, and change it in a new version.
2. A contraction (`don't`) is one word in the text and is not in the list, so it keeps "Cần sửa ngay" if it is a mark. Recommendation: leave it until
   it shows up in a measurement.
3. An allowlist entry for a long mark covers the shorter marks inside it. Recommendation: keep it; the entry was a person's decision about that place.
4. The setting for two columns is off. Recommendation: turn it on with the pictures of the design check (`trademark-setup.sh pictures on` does).
5. The lookup time was measured with invented marks on one computer. Recommendation: measure once on the server with the real catalog.
