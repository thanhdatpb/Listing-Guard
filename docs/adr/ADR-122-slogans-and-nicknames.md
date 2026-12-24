# ADR-122: slogans, product names, fan names and catchphrases

Status: proposed, 2026-12-23.

## Context

- The rule `famous_name` ([ADR-115](ADR-115-well-known-names.md)) knows characters, US teams, event terms and the labels of the Wikidata snapshot. It did not
  know "Just Do It", "Big Mac", "Iron Throne" or "Roll Tide": thirteen rows of `known-gaps.jsonl` were still open, most of them of this kind.
- Aliases of the snapshot are not read (open question 5 of ADR-115: many are abbreviations or first names). A short reviewed list was the recommendation.

## Decision

A new ruleset version `trademark-risk-2026-12g`: `12f` plus a fifth list, `slogans-and-nicknames.v1.json`, read by the same rule `famous_name`. The noise
reduction flag (off by default) serves it; `LISTING_GUARD_TRADEMARK_NOISE_REDUCTION_RULESET` goes back to `12f`. With the flag off nothing changes, and `12f`
finds exactly what it found: a ruleset that does not name the list never reads it.

### 1. The list

166 entries: 38 advertising slogans, 26 product names, 49 nicknames and fan names of clubs and US teams, 53 catchphrases of films, series and games. Each has
the text, whose it is, its group, its cues and whether it needs one. Every entry and the list itself say `source.status: unverified`. There is no serial number
and no word about a registration in it; a test reads the file for both. The list was written from general knowledge. No register, no web page and no
held-out set was read for it.

Left out on purpose:

- Phrases that are too ordinary even for "Nên xem" on every listing: This Is the Way, As You Wish, Let's Go Places, Be Our Guest, Eat Fresh, Rise Up, Go Blue.
- Names whose owner was not clear: Bucs, Terrible Towel, Cowabunga, Rocky Top, What Happens in Vegas.
- Electronics (iPhone, AirPods, PlayStation): a listing names them to say what a case fits.
- Characters and book titles: they belong to a later version of the list of characters.

Nothing on the list stands on the lists of characters, teams and events; a test compares them. Nine product names also stand in the Wikidata snapshot (Big Mac,
Happy Meal, Hot Wheels and others). The snapshot says "Nên xem" for each, the reviewed list "Cần sửa ngay" for eight of them, and the higher one is shown. The
ninth, Whopper, is also a word and needs a cue.

### 2. Levels

| Entry | Level |
| --- | --- |
| Distinctive on its own (117 entries) | Cần sửa ngay |
| Also said in ordinary English, or a nickname that is also a word or that several teams share (49), without a cue | Nên xem |
| The same with a cue | Cần sửa ngay |

A cue is the owner, a word the entry names, or its sport or league. For a phrase printed on the product it counts anywhere in the listing or design: in the
title, in the typed text, on the same picture or on another one. "Official", "licensed" and a city are no cues here, because they stand beside many ordinary
phrases. A brand that is also an everyday word counts only where it can mean nothing else: "Think Different Apple" and "Apple logo", but not the apple on a
shirt for a teacher; "Gerber Onesies", but not a gerber daisy; "Army veteran", but not army green. A short team name counts together with its city ("Cleveland
Cavs").

Only the whole phrase counts, word for word. A leading article may be missing, a hyphen may be left out ("Coca-Cola", "Coca Cola", "CocaCola"), and case, accents
and apostrophes do not matter. A plural ("Big Macs") and a changed word are not found.

### 3. Where it runs and what a finding says

On the listing fields, `design_text`, `image_ocr` and the design check, with or without a served catalog, as in ADR-115. The allowlist of a project applies by
name, and the rule is one row of the rule profile. At one place one finding stays, the one of the higher level. The sentence says that the phrase is on the
system's list of well-known names, whose it is, and that this is no result of a register search. It has no serial number and no link.

`TrademarkScanner.scanPrinted` gained the other texts of the same listing or design. They are read for the cues of this list only: no name is looked for in
them, and the levels of ADR-115 do not change.

## Measurements

[Report](../eval/slogans-and-nicknames-2026-12-23.md), before (`12f`) and after (`12g`).

- **Gate: passed.** Rows labelled "Ổn" rise by 0 points to "Cần sửa ngay" (allowed: 0) and by 0 to "Nên xem" (allowed: 2) in every open set, text and
  register. No level falls. In the held-out sets, which were measured and not used, none rises either.
- With an empty catalog, rows labelled "Cần sửa ngay" that are found (either level): `amazon-us-pod-400.v4` 97 to 119 of 238, of them "Cần sửa ngay" 34 to 49;
  the precision set 15 to 19 of 37 (5 to 9); the hard set 29 to 32 of 64 (9 to 14) and 11 to 15 in the printed text (0 to 1); must-catch 85 to 100 of 191
  (39 to 54); held-out v2 39 to 46 of 100 (16 to 22) and 18 to 20 of 33 in the printed text (9 to 11).
- Nine known gaps are closed and removed from `known-gaps.jsonl` (13 to 4).
- One scan of 2,000 words takes as long as before (30.7 and 29.9 ms, median of 40, one busy machine).

The open sets were in reach when the list was written, and the task itself names eight of their gaps. Their numbers are no independent measurement; those of the
held-out sets are.

## Consequences

- With the noise reduction on, the first start with this version audits the workspace again once.
- "Nên xem" blocks nothing. The 49 phrases with an ordinary sense cost a person one look when they stand without a cue.
- The sport is a cue, as the task asks. A school team that shares a nickname ("Dawg Pound High School Football") is therefore "Cần sửa ngay" with the name of the
  professional team in the sentence. "Gig 'Em" is on its own "Cần sửa ngay", because the labelled search terms of the repository say so; a shirt about gigging
  frogs is reported too. For both the allowlist of the project is the way out.
- The list is as good as the knowledge it was written from. It grows by a new version, never by an edit.

## Open questions

1. The task says "about 150 entries"; there are 166. Recommendation: keep them, the maintainer reads the list once and names what should go.
2. "Onesie" (and "Onesies") is on the list as a product name with an ordinary sense, so most listings of baby clothes are "Nên xem". Recommendation: keep it and
   look at the feedback after two weeks of use.
3. A cue that is only on the picture or in the typed text of the design does not raise a phrase that stands in a field of the listing: the scan of the fields is
   stored by its own input. The phrase stays "Nên xem". Recommendation: keep it; the opposite direction is the common one and works.
4. The names of characters, teams and events (ADR-115) still take their cues from the same text only, so "Belle" on a picture with "Disney" in the title is not
   found. Recommendation: the same step for them in a later version, with its own measurement, because it changes levels that are in use.
5. Four known gaps stay open: "Yellow Submarine" with The Beatles, "Ice Cold Coke", "Swoosh Life" and "Peter Parker" are "Nên xem" and their rows ask for "Cần sửa
   ngay". Recommendation: leave the first three to the reviewer; Peter Parker belongs to the next version of the list of characters.

**Answered by [ADR-129](ADR-129-cues-from-the-whole-listing.md)** (`trademark-risk-2026-12h`): question 2, the advice for "Onesie" now says "baby bodysuit"; question 3 for the typed text, not for a
picture; question 4 for characters and teams; question 5 for Peter Parker. "Barça" and "War Eagle", distinctive here, need a cue there.
