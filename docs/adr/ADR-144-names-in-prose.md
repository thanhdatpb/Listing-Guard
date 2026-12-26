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
  crosses one. On printed text a line end is how the words are stacked ("DUB" over "NATION") and breaks nothing. A full stop after one letter or a usual abbreviation ("St.") ends no sentence. Watched marks are never lowered.
- **Misspellings.** A misspelled reading of words that are all ordinary ("red white" for Ed White) is dropped, unless it differs only by a plural `s`
  ("Game of Throne"). Two neighbouring letters swapped
  ("Micheal Jordan") are now read back; 12l did not find that name.
- **Shops.** `famous-entities.v5` is v4 without 217 of the 359 shops v4 added that a shopper in the US would not know as a chain ("At The Beach",
  "My Dentist", "Design Research").

The lists are written by the maintainer's agent from general knowledge and are unverified. A finding stays a screening warning, not a legal conclusion.
- **Supply names.** `supply-names.v1.json` has makers of blank goods and their fabric names, carriers and payment services, places to buy from or follow,
  and devices. A name is read this way only within five words of a word of its group (a maker also before a style number). In a description or a bullet
  point the finding is information (reason `supply_name`, the note says which words were read); in a title or a tag a maker is "Nên xem" at most; a device
  after "compatible with", "fits" or "case for" is "Nên xem" at most in descriptions and bullet points. Printed text, the brand, the shop name, the search
  terms and watched marks are unchanged, and nothing is raised.
- **Words of the trade.** `pod-goods-words.v2` adds 37 words that sellers write and the catalog also holds as marks ("stocking stuffer", "bachelorette",
  "y2k", "pickleball").

The lists are written by the maintainer's agent from general knowledge and are unverified. A finding stays a screening warning, not a legal conclusion.

2026-12m is the served ruleset when trademark noise reduction is on. To go back, set
`LISTING_GUARD_TRADEMARK_NOISE_REDUCTION_RULESET=classpath:rulesets/trademark-risk-2026-12l.yaml` and recreate the API.

## Where the noise is

The first real listings on the server are read by nobody, so the counts say where the levels come from. No new page, right or migration.

- `scripts/vps/measure-listings.sh` prints, for Etsy and for Amazon and for "Cần sửa ngay" and "Nên xem", how many listings are held only by the title
  or the tags, only by the description or the bullet points, only by the printed text, only by another field, and by more than one. Only the findings of the
  listing's highest trademark level count. The reading role gets one more column, the name of the field.
- "Chất lượng kiểm", "Nguyên nhân giữ lại nhiều listing nhất": each cause also shows its share of the checked listings and the place where it stands in
  the most of them.
- A mark in 20% or more of at least 20 checked listings gets one line: often a sentence the listings share. It links to the page of the cause, which lists
  those listings and has the existing form that adds the mark to the ignored marks of a project. A watched mark, a mark of a rule and the brand-field
  allowance rules of ADR-131 are unchanged: the line appears only where that form can act.

## Measured

Gate sets written before any rule changed (`adr144-*`, `generate-adr144-clean.py`) and the earlier sets, with the October 2026 catalog
(1,040,779 marks). Levels: Cần sửa ngay / Nên xem / Ổn. `ServedRulesetEval` runs them.

| Set | 12l | 12m |
|---|---|---|
| 200 clean listings of real length | 70 / 113 / 17 | 10 / 34 / 156 |
| the same with the blank named | 127 / 65 / 8 | 10 / 34 / 156 |
| 150 names in such a title, Cần sửa ngay | 132 | 136 |
| the same in a bullet point, in the tags, Ổn | 14, 12 | 11, 8 |
| 300 usual Etsy tags, each alone | 8 / 30 / 262 | 2 / 15 / 283 |
| joined and hashtag (ADR-141), Cần sửa ngay | 135 | 136 |
| lines and songs (ADR-142) | 48 / 45 / 7 | 46 / 47 / 7 |
| 60 clean titles (ADR-142), Cần sửa ngay | 5 | 7 |
| open sets, clean | 13 / 115 / 173 | 13 / 113 / 175 |
| open sets, risky | 294 / 33 / 12 | 293 / 33 / 13 |
| must-catch | 176 / 15 / 0 | 176 / 15 / 0 |
| held out 2027-01, risky; clean | 76 / 19 / 5; 5 / 33 / 62 | 76 / 19 / 5; 5 / 33 / 62 |

One limit of the gate is missed: at most 8 of the 200 clean listings at "Cần sửa ngay" were asked for, and 10 are. They are held by phrases in their
titles that the catalog or the lists hold, such as "Country Roads" and "The Best Is Yet to Come". The gate allows a miss of three rows.

Of the 200 famous names of ADR-138, against 12l only The Godfather, Inside Out and Family Guy are lower, and against 12k also Home Alone and Die Hard: all
`everyday`, "Nên xem" instead of "Cần sửa ngay". One listing with nothing cached, p95: 357 ms on the open sets, 176 ms on the long listings.

## Open questions

- The readings are one reader's judgement. Proposal: the maintainer reads the 408 `everyday` names; a change is `title-readings.v2` in a new ruleset.
- An `everyday` name in a tag says nothing, also when a seller puts it there for the film. Proposal: keep, and watch the count of causes on the server.
- On printed text a line end breaks nothing, also between two phrases of a design ("Pumpkin Spice" over "Girls Weekend" is still Spice Girls).
  Proposal: keep until real designs show the case.
- "A maker of blanks is Nên xem in a title" is read as at most: a maker of ordinary words ("Comfort Colors") that the words already made information
  stays information. Proposal: keep, since raising it would add noise.
- Devices are phones, tablets, watches, readers and consoles. Cups such as Stanley are not in the group. Proposal: add them when a seller reports one.
- The place counts of the server script read the findings of the trademark check only; the places of the quality page read whatever the cause is.
  Proposal: keep, since the script answers where the trademark noise is.
- A carrier or a marketplace in a title or a tag is unchanged, as is every supply name in the Amazon search terms. Proposal: decide from the server counts.
