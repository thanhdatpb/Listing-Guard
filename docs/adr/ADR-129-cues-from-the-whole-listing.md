# ADR-129: the words that say whose name it is count anywhere in the listing

Status: proposed, 2026-12-24.

## Context

- A name that is also a word needs a cue: "Belle" is the character with "Disney" near it, "Giants" the team with "football" ([ADR-115](ADR-115-well-known-names.md)). For slogans and nicknames
  printed on a product the cue counts anywhere in the listing or design since [ADR-122](ADR-122-slogans-and-nicknames.md). For characters and teams it counted only in the texts that are scanned
  together: "Belle" on the picture and "Disney" in the title was not found.
- The other direction was open for all of them. What the seller types as printed on the product gave no cue to the title, the bullets, the description and the tags, because the check of those is
  stored by its own input.
- Accents do not count in a match, so the entry "Barça" also finds the Spanish word "barca" (a boat). It was distinctive, therefore "Cần sửa ngay", and held back the export of a listing about boats.
  "War Eagle" is the cheer of a university and also an eagle, a plane and a veterans' motif.
- `TM-0208` (Peter Parker) was a known gap. The advice for "Onesie" said to take the name out and not what to write.

## Decision

A new ruleset version `trademark-risk-2026-12h`: `12g` with two new lists and two new keys. The noise reduction flag (off by default) serves it.
`LISTING_GUARD_TRADEMARK_NOISE_REDUCTION_RULESET=classpath:rulesets/trademark-risk-2026-12g.yaml` goes back. `12g` and the versions before it find exactly what they found; a test compares them.

### 1. Where a cue counts

`cues_from_all_texts: true`. The title, the bullets, the description, the tags and the search terms, the typed text and the texts read on the pictures belong to one listing; the typed text and the text
read on the picture belong to one design.

| Name in | Cue in | 12g | 12h |
| --- | --- | --- | --- |
| a field | the same or another field | counts | counts |
| typed text, a picture | a field, the typed text, another picture | slogans only | counts |
| a field | the typed text | no | counts |
| a field | text read on a picture | no | no (open question 2) |

What counts in another text:

- **A character:** the franchise, its owner, another name of the same franchise. Never the name itself, however it is written: two times "Belle", or "Sonic" of the franchise "Sonic", say nothing.
- **A team:** the sport, the league, the full name of the team. The city counts for a nickname that is no ordinary word ("Steelers" with "Pittsburgh"), not for one that is ("Wild" with "Minnesota",
  "Giants" with "New York").
- **A slogan, product name, fan name or catchphrase:** the cues of its entry, as in ADR-122.
- Not in another text: "official", "licensed" and the like, a cheer and two team colours. They stand beside many ordinary words and count next to the name only, as before.

The levels are those of ADR-115 and ADR-122: with a cue "Cần sửa ngay", without one nothing, or "Nên xem" for a team nickname that is no ordinary word and for a name with another sense. Event terms and
the labels of the Wikidata snapshot have no cues and do not change.

### 2. The identity of a check

The scan of the fields is stored and used again. What the typed text can change in it is part of its analysis version, and nothing else of the text is: `TrademarkScanner.cuesIn` gives the words **of the
scanner's lists** that stand in the text, sorted, and the scan reads only those (`name_cues`, hashed with the rest). So:

- a typed text without a cue has the check of the same fields without that text, and costs no second one;
- another wording with the same cues has the same check;
- no text of the listing goes into the version, a log or a new column.

A new cue in the typed text is one more trademark check of the listing in the month's quota.

### 3. The lists

- `characters.v2.json` is `v1` plus **Peter Parker** (Marvel), distinctive.
- `slogans-and-nicknames.v2.json` is `v1` with four changed entries:
  - **Barça** needs a cue: "Barcelona Barça", "fans of Barça", "Camp Nou", "La Liga", "fútbol", "soccer", "football" and a few more. The city alone is none: a boat trip in Barcelona is no club.
  - **War Eagle** needs a cue: "Auburn University", "Auburn Alabama", "Auburn football", "War Eagle Auburn", "Jordan-Hare", "NCAA", "football" and a few more. "Auburn" alone is none: it is also a colour.
  - **Onesie** and **Onesies** keep their level and their cues. The entry says what to write instead.
- An entry may have `instead`. The ruleset puts one sentence behind the suggestion of its finding: "Nếu chỉ muốn nói loại sản phẩm, hãy viết 'baby bodysuit'." It names a kind of product and says nothing
  about whether a listing may be sold.

Alone, "barca" and "War Eagle" are "Nên xem" and block nothing.

## Measurements

[Report](../eval/name-cues-2026-12-24.md), before (`12g`) and after (`12h`), characters, teams and slogans apart.

- **Gate: passed.** Rows labelled "Ổn" rise by 0 points to "Cần sửa ngay" (allowed: 0) and by 0 to "Nên xem" (allowed: 2) in every open set, text and register. No level falls. The held-out sets show the
  same; they were measured and not used.
- One row of the sets changes: `TM-0208` (Peter Parker), "Nên xem" to "Cần sửa ngay". It is removed from `known-gaps.jsonl` (4 to 3).
- **The sets say little about the cues themselves.** Almost no row has a name in one text and its cue in another, and none of the 301 rows labelled "Ổn" in the open sets holds a cue. What section 1
  decides is shown by tests with made-up listings, not by these numbers.
- Therefore a harder question was asked as well: the same 301 rows beside all 409 cues of the lists at once. 34 of them rise to "Cần sửa ngay", 27 of these by the words wild, heat and liberty
  (Minnesota Wild, Miami Heat, New York Liberty). `12g` gives the same 34 when the cues stand in one more bullet point. `12h` does not add words of this kind; it finds them in the typed text and on the picture too.
- One scan of 2,000 words takes as long as before.

## Consequences

- With the noise reduction on, the first start with this version audits the workspace again once. Reasons that were written stay ([ADR-127](ADR-127-a-reason-belongs-to-what-it-is-about.md)) unless the
  level rises, which is what this change does to a name whose cue is in another text.
- A design with "Belle" and a title with "Disney Princess" is now held back. A design with "Stay wild" and the tag "hockey mom" is held back as well (open question 1).
- A listing about a boat or an eagle is no longer held back by those words alone.
- No migration, no new flag, `/api/v1` is unchanged: a check through the API has no typed text beside it, and its fields were read together already.

## Open questions

1. **Team nicknames that are everyday words** (Wild, Heat, Liberty, Sun, Magic, Jazz) with the name of their sport anywhere in the listing are "Cần sửa ngay", as the task asks and as `12g` did inside the
   fields. A shirt with "Stay wild" for a hockey mom is one of them, and a reason does not open the export; the allowlist of the project does. Proposal: look at the reports of false alarms after two
   weeks of use; when these words are among them, a next version makes them "Nên xem" unless the sport stands in the same text or the full name anywhere.
2. **A cue read on a picture for a name in a field.** Not read: the task names the typed text, a reading can be wrong, and it arrives later than the check of the fields. The name on the picture itself is
   found. Proposal: keep it.
3. **"DC"** is the owner of a franchise and also a city. It is a cue for the ordinary-word names of that franchise ("Flash") since ADR-115, now from any text. Proposal: watch it together with question 1.
4. **The city for a team.** Only for nicknames that are no ordinary words. Proposal: keep it.
5. **Franchises that are ordinary words themselves** ("Frozen", "Peanuts") are cues for the names in them: "Anna" on a design and "frozen drinks" in a tag are reported. Proposal: the same two
   weeks, then cues of two words for those franchises.
6. **Three known gaps stay open:** "Yellow Submarine" with The Beatles, "Ice Cold Coke" and "Swoosh Life" are "Nên xem" and their rows ask for "Cần sửa ngay". Proposal: leave them to the reviewer.
