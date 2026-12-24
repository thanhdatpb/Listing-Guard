# ADR-115: names of the scanner's own lists in the check people see

Status: proposed, 2026-12-22.

## Context

Read on `main` and checked in the code before building:

- The scanner module ships four lists: `characters.v1.json` (203 characters, 66 of them need a cue), `us-sports-teams.v1.json` (185 teams),
  `event-terms.v1.json` (23 entries) and `famous-entities.v2` (4,599 Wikidata labels). Only the Step5 evaluation and the shadow scorer read them.
  The check people see did not: with a catalog that lacks "Darth Vader" the listing had no finding.
- The Step5 scorer is NO-GO ([decision](../matching/scorer-release-decision.md)). It stays off. Nothing here reads its levels.
- Without a served catalog a check ran only for a client with a watchlist ([ADR-031](ADR-031-client-trademark-watchlist.md)).

## Decision

A new ruleset version `trademark-risk-2026-12f`: `12e` plus the deterministic rule `famous_name`. The noise reduction flag (off by default) serves it;
`LISTING_GUARD_TRADEMARK_NOISE_REDUCTION_RULESET` goes back to `12e`. With the flag off nothing changes. The rule is optional in the schema: a ruleset
without it has the same texts, findings and fingerprint as before.

### 1. Where it runs

On the listing fields, `design_text`, `image_ocr` and the design check. It reads no catalog. With this ruleset a check is answered although no catalog is
served and the client has no watchlist; the result stays `INCOMPLETE` (`WATCHLIST_ONLY` in the workspace), so a listing is never "Ổn" by it.

### 2. Levels

| Group | Level |
| --- | --- |
| Distinctive character; a character that needs a cue and has it | Cần sửa ngay |
| Full team name; a nickname with a cue | Cần sửa ngay |
| Event term the list suggests as "Cần sửa ngay" | Cần sửa ngay |
| Event term the list suggests as "Nên xem" | Nên xem |
| Distinctive team nickname without a cue ("Yankees") | Nên xem |
| Brand, franchise or character of the Wikidata snapshot | Nên xem |
| Person of the Wikidata snapshot, worded as the name of a real person | Nên xem |

A name that needs a cue is silent without one. The cue is the franchise, the owner, another distinctive character of the franchise, or the league or sport,
anywhere in the same listing or picture. A city, a cheer slogan or two team colours count in the same field. A word that claims an owner ("official",
"licensed") counts within four words of the name. An ordinary word counts as a team only as the list writes it: "Eagles" with "football", not "eagle"; the
team called "Athletics" needs a cue, and "athletic fit" is no team.

A Wikidata label counts only when it is not one common word (`common-words-sco-s60-v1`), has three letters or more, and is not one of 115 labels the
ruleset names as ordinary (a first name, a place, a holiday, a common phrase: `halloween`, `alice`, `big brother`). Aliases and sports teams of the snapshot
are not read. "one piece" and "snow white" are "Nên xem" without a cue: the list calls them distinctive, a clothing listing writes them as a cut and a colour.

### 3. No second copy

`FamousNames` joins `SportsTeams`, `EventTerms`, the Wikidata snapshot and the owner words of `Step5bExtension`. The first two gained a form of `find` that
also takes the other texts of the listing; the form Step5 calls gives what it gave. The ruleset names the SHA-256 of each list, so a changed list
does not load.

### 4. What a finding says

It says that the text is on a list of well-known names and is not the result of a register search. It has no serial number and no look-up link. The allowlist
of a project applies to it by name. The rule is a row of the project's rule profile, locked like the other trademark rules. At one place one finding stays, the
one of the higher level; at the same level an exact match of the catalog stays (it has a source), a similar spelling does not. Feedback counts it as a rule, not
as a catalog mark, and the report of the most matched catalog marks leaves it out.

## Measurements

[Report](../eval/famous-names-2026-12-22.md), before (`12e`) and after (`12f`).

- **Gate**: "Cần sửa ngay" on rows labelled "Ổn" rises by 0 points in every set, text and register (allowed: 2). No level falls.
- With an empty catalog, rows labelled "Cần sửa ngay" that get a finding: `amazon-us-pod-400.v4` 97 of 238 (34 "Cần sửa ngay", 63 "Nên xem"), the
  precision set 15 of 37 (5, 10), the hard set 29 of 64 (9, 20) and 11 of 64 in the printed text, must-catch 85 of 191 (39, 46), held-out v1 59 of 60 (0, 59),
  held-out v2 39 of 100 (16, 23) and 18 of 33 in the printed text (9, 9). The other rows name marks on no list: the names do not replace the catalog.
- With the well-known brands in the catalog, "Cần sửa ngay" on rows so labelled: 136 to 150 of 238, 20 to 21 of 37, 28 to 33 of 64, must-catch 136 to 151 of
  191, held-out v2 26 to 34 of 100.
- Rows labelled "Ổn" that rise to "Nên xem": none in the open sets, 5 of 100 (fields) and 1 of 33 (printed) in held-out v2.
- One scan of 2,000 words with an empty catalog takes 24.8 ms instead of 5.4 ms (median of 40, one machine).
- Six known gaps are closed and removed from `known-gaps.jsonl` (19 to 13): Charizard, Simpsons, Baby Yoda, Hogwarts and Darth Vader (twice).

## Consequences

- With the noise reduction on, the first start with this version audits the workspace again once.
- A celebrity or a brand of the snapshot is "Nên xem" and blocks nothing. A brand becomes "Cần sửa ngay" when the catalog has it.
- The lists are as good as their sources: compiled for the evaluation and a CC0 snapshot of 2026-12-17, not checked against any register.

## Open questions

1. A distinctive team nickname without a cue ("Yankees") is "Nên xem"; the task does not name this case. Recommendation: keep it.
2. The character list calls some names distinctive that are also ordinary phrases or old tales: Black Widow, Black Panther, Road Runner, Cinderella,
   Rapunzel, Pocahontas, Woodstock. They are "Cần sửa ngay", as the task asks. Recommendation: after two weeks of use, move those that people mark as
   false alarms to `characters_with_an_ordinary_sense` in a new version.
3. The 115 ordinary labels are a first draft made by reading the snapshot. Recommendation: the maintainer reads the list once.
4. A play on words such as "Barbie-Q" is found as the name in it ("Cần sửa ngay", labelled "Nên xem" in the hard set). Recommendation: keep it; a person
   decides.
5. Aliases of the snapshot (Coke, Barca) are not read: many are abbreviations or first names. Recommendation: a short reviewed list of aliases in a later
   version; it would close three more known gaps. **Done in [ADR-122](ADR-122-slogans-and-nicknames.md)** (`trademark-risk-2026-12g`).

**Changed by [ADR-129](ADR-129-cues-from-the-whole-listing.md)** (`trademark-risk-2026-12h`): the cue of a character or a team counts in every text of the listing or design, not only in the texts
scanned together, and Peter Parker is on the list of characters.
