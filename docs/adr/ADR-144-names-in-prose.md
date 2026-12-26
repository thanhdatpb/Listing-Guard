# ADR-144 — Read a name by where its words stand

Proposed, 2026-12-26.

## Why

Every set measured before this held short listings. A clean listing of real length (a title of four phrases, five bullet points, a description of
eleven sentences, thirteen search terms) was still held by its washing instructions ("wash inside out"), by a comma in the title ("Tee, Cool Aunt") and
by a cue far from the name ("Baseball Season" in the title made "the office" in a bullet point a TV series).

## Decision

Ruleset `trademark-risk-2026-12m` is 12l plus the following. Rulesets before it behave exactly as before.

- **Title readings.** `title-readings.v1.json` names every title, character and shop of the lists whose words are all dictionary words, and every everyday
  phrase of `fame.v2`, as `everyday` (408: people say these words without thinking of the work) or `title` (1,091). It replaces the two tests of 12l (every
  word in SCOWL, a live mark in two classes). An `everyday` name with no word of its work is "Nên xem" in the title or as the whole printed text and is no
  finding of the rule anywhere else; the catalog's mark of the same words is capped to the same level. A `title` keeps the levels of 12k.
- **Cues in sentences.** In the description and the bullet points a general cue (season, episode, movie, film, band, tour, game and the other words of
  the cue sets of `fame.v2`), and a cue of a team or of a one-word stage name, counts only within ten words of the name (`prose_cue_words`). The title, the
  tags, the search terms and printed text keep the earlier rule.
- **Punctuation.** A name of two or more words that crosses a comma, semicolon, bar, slash, bullet, spaced dash, sentence end or line end is "Nên xem" at
  most (reason `across_punctuation`), unless the name itself is written with one ("AC/DC"). A similar match, a misspelled or a joined reading never
  crosses one. A full stop after one letter or a usual abbreviation ("St.") ends no sentence. Watched marks are never lowered.
- **Misspellings.** A misspelled reading of words that are all ordinary ("red white" for Ed White) is dropped. Two neighbouring letters swapped
  ("Micheal Jordan") are now read back; 12l did not find that name.
- **Shops.** `famous-entities.v5` is v4 without 217 of the 359 shops v4 added that a shopper in the US would not know as a chain ("At The Beach",
  "My Dentist", "Design Research").

The lists are written by the maintainer's agent from general knowledge and are unverified. A finding stays a screening warning, not a legal conclusion.

## Measured

Gate sets written before any rule changed (`adr144-*`, `generate-adr144-clean.py`) and the earlier sets, with the October 2026 catalog
(1,040,779 marks). Levels: Cần sửa ngay / Nên xem / Ổn. `ServedRulesetEval` runs them.

| Set | 12l | 12m |
|---|---|---|
| 200 clean listings of real length | 70 / 113 / 17 | 62 / 55 / 83 |
| the same with the blank named | 127 / 65 / 8 | 122 / 35 / 43 |
| 150 names in such a title, Cần sửa ngay | 132 | 137 |
| the same in a bullet point, in the tags, Ổn | 14, 12 | 10, 8 |
| joined and hashtag (ADR-141), Cần sửa ngay | 135 | 136 |
| lines and songs (ADR-142), Ổn | 7 | 7 |
| 60 clean titles (ADR-142), Cần sửa ngay | 5 | 7 |
| open sets, clean | 13 / 115 / 173 | 13 / 113 / 175 |
| open sets, risky | 294 / 33 / 12 | 293 / 33 / 13 |
| must-catch | 176 / 15 / 0 | 176 / 15 / 0 |
| held out 2027-01, risky; clean | 76 / 19 / 5; 5 / 33 / 62 | 76 / 19 / 5; 5 / 33 / 62 |

Of the 200 famous names of ADR-138, against 12l only The Godfather, Inside Out and Family Guy are lower, and against 12k also Home Alone and Die Hard: all
`everyday`, "Nên xem" instead of "Cần sửa ngay". One listing with nothing cached, p95: 364 ms on the open sets, 244 ms on the long listings.

The clean listings of real length are still held by carriers, payment services, social networks, blank makers and words of the trade: the second part.

## Open questions

- A printed design often stacks a name on two lines, and a line end now caps such a name at "Nên xem". Proposal: when the whole printed text is the name,
  read a line end as a space. Kept strict here because the line end was asked for.
- The readings are one reader's judgement. Proposal: the maintainer reads the 408 `everyday` names; a change is `title-readings.v2` in a new ruleset.
- An `everyday` name in a tag says nothing, also when a seller puts it there for the film. Proposal: keep, and watch the count of causes on the server.
