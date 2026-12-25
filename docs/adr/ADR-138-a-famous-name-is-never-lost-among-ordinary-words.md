# ADR-138: a world-famous name is "Cần sửa ngay", whatever its words and class

Status: proposed, 2026-12-25.

## Context

Measured on 2026-12-25 with the October 2026 catalog:

- Of 299 world-famous names, each alone in the title and the printed text of a shirt, `12j` gave "Cần sửa ngay" to 195, "Nên xem" to 85 and "Ổn" to 19.
- Four causes: the words of a name decide before its fame (STAR WARS is made of ordinary words, ADR-130); one word of the SCOWL list is ordinary (BATMAN, FORD, JEEP, GOOGLE); a mark of another class
  lowers a famous name (ELSA on a shirt, NFL on a mug); the lists lack many series, films, games, shops, sweets, events and people.
- A marketplace takes a listing with a famous name down, whatever its class.

## Decision

Ruleset `trademark-risk-2026-12k` is `12j` with the changes below in the rule `famous_name`.

### 1. The field decides the level

| Where the name stands | Level |
| --- | --- |
| Title, tags or a printed text | Cần sửa ngay |
| Any other field (description, brand, shop name, bullet points, search terms) | Nên xem |

The words of the name and the classes of a catalog mark do not lower it. The catalog is not needed: a famous name is reported when no mark is found.

### 2. A one-word name

A one-word name is famous on its own only when it is no everyday word: it stands in fewer than 10 marks of several words of the served catalog (without counted words: the SCOWL list), or `fame.v1` names it
as an exception with a reason (Disney, Nike, Batman, Jeep, Google, Subway and others). `fame.v1` also lists everyday words with a reason (English words used as titles, first names, places, foods, figures
of legend).

An everyday word that is also a famous name (Target, Apple, Shell, Coach, Frozen, Wicked, Prince, Mario, Stitch and others) is "Nên xem" in the title or as the whole printed text, and "Cần sửa ngay" with a
word of its own field (Elsa or Arendelle for Frozen; Luigi, Nintendo or kart for Mario). Elsewhere it is nothing.

A team nickname that the team list calls ordinary (ADR-134) still needs a team cue, except the ones `fame.v1` names (Lakers, Dodgers).

### 3. A name beside a word of another sense

Puma, jaguar, mustang, falcon, eagle, subway, caterpillar, black panther and the other names of `fame.v1` `senses` are "Nên xem" at most beside a word of that sense (mountain lion, jungle, train,
butterfly, cat dad and others). This holds for the catalog's findings on the same words too, except in the brand and the shop name. The finding says why, with the word, and `riskAdjustments` carries
`other_sense` (additive).

### 4. A name of a device beside what fits it

"Case for iPhone", "Samsung Galaxy case": a name that `fame.v1` marks `fits` (iPhone, Samsung, MagSafe, Apple) is "Nên xem" after "for", "with" or "fits", or before "case", "cover", "charger" and the
like. It says what the goods fit.

### 5. Lists

| List | Holds |
| --- | --- |
| `famous-entities.v3.jsonl.gz` | 8,040 names of Wikidata (CC0), by `scripts/build-famous-entities.py`, each with a type (film, series, game and so on) that the sentence says. Sitelink floors: teams of the named leagues all; football clubs 40; characters 20; toy lines 5; films 45; series 30; games 30 (series of games 20); bands 45 and groups 50; restaurant chains 10; shop chains 15; sweets, food and drinks 10; beer 20; car makers 30; fashion houses 10; leagues 30; events 25 to 50; franchises 20; brands 20; companies 50; people 70. |
| `famous-people.v2.jsonl.gz` | 9,696 entries: `v1` plus golfers, baseball players and boxers (Tiger Woods, Shohei Ohtani). Floors of ADR-135. |
| `fame.v1.json` | Written by hand: exceptions and everyday words with reasons, names to add (Samsung, iPhone, Marvel and others), everyday names with their cues, everyday phrases (THE OFFICE, FRIENDS, WORLD CUP, BACK TO THE FUTURE) that need a cue or must be the whole printed text, and the words of another sense. |

Every entry is unverified: it says that a name is well known, never that it is registered. The sentence of a finding says so, names the kind of name and what to do: remove it, or keep it only with a
licence. It names a mark of the catalog only when the catalog holds the same words at the same place.

`ordinary_labels` gains 42 phrases that are dates, places and common expressions (independence day, wall street, love story and others).

### 6. Surfaces

The keyword check, the design check, the check before an import, the preview of a bulk change and the audit use the served ruleset, so they give the same levels (`FamousNamesSurfacesIntegrationTest`).
The keyword check calls a famous name "tên nổi tiếng", not a registered mark; before this change it called it a registered mark with any ruleset. `/api/v1` phrase screening keeps `source: CATALOG` for it.

### 7. Measured

On 2026-12-25 with the October 2026 catalog and `scripts/measure-trademark.sh`. Each cell is rows at "Cần sửa ngay" / "Nên xem" / "Ổn".

| Set | 12j | 12k |
| --- | --- | --- |
| Open sets, 301 clean | 15 / 137 / 149 | 18 / 136 / 147 |
| Open sets, 339 risky | 254 / 68 / 17 | 282 / 41 / 16 |
| Must-catch, 191 | 156 / 35 / 0 | 175 / 16 / 0 |
| heldout-2026-12, 60 risky | 23 / 36 / 1 | 59 / 0 / 1 |
| heldout-2027-01, 100 risky | 65 / 30 / 5 | 75 / 20 / 5 |
| heldout-2027-01, 100 clean | 1 / 41 / 58 | 5 / 37 / 58 |
| Own 200 famous names, shirt | 130 / 56 / 14 | 183 / 12 / 5 |
| Own 200 famous names, mug | 110 / 67 / 23 | 178 / 14 / 8 |
| Own 60 clean listings | 8 / 26 / 26 | 8 / 26 / 26 |
| Own 54 risky listings labelled "Cần sửa ngay" | 48 / 4 / 2 | 53 / 0 / 1 |
| Own 6 risky listings labelled "Nên xem" | 5 / 1 / 0 | 4 / 2 / 0 |

With nothing cached, 100 listings take 79 ms at the median and 397 ms at the 95th percentile. Four of the eight own clean listings at "Cần sửa ngay" are there only for a brand field that is a live mark.

The gate of parts 1 and 2 together is checked with part 2, in [ADR-139](ADR-139-fewer-findings-from-goods-words-plain-senses-and-historic-names.md).

## Consequences

- No migration. `/api/v1` gains the reason `other_sense`. The jar holds about 1 MB more lists.
- A listing that uses a famous name without a licence is "Cần sửa ngay" also when it is a fan design of an ordinary phrase; "Báo nhầm" and "Chất lượng kiểm" show a wrong one.
- Back: the setting of the served ruleset (`12i` and `12j` name none of the new lists).

## Open questions

1. A device name beside what fits it stays "Nên xem". Proposal: keep; a marketplace allows "compatible with".
2. The level by field applies to the famous-name finding only; the catalog's own findings keep their levels in the description and the brand. Proposal: keep.
3. At equal level the famous-name finding stands in place of a longer catalog mark over the same words. Proposal: keep; the drawer of the keyword check still lists the catalog's marks.
4. A one-word name of the Wikidata list that is an everyday word is no longer reported; `12j` showed some, such as a first name, as "Nên xem". Proposal: add to `fame.v1` the ones staff report.
5. A famous name in the brand field is "Nên xem" (the seller's own brand may be one). Proposal: keep.
6. An article before one everyday word ("the crown") needs a cue. Proposal: keep.
7. English screens show the sentences of the ruleset in Vietnamese, as for every trademark finding; only why a finding is lower and the lines of the keyword check are in both languages. Proposal: an
   English version of every ruleset sentence, as its own change.
8. "black cat" stays an ordinary label: the character is not reported by that name. Proposal: keep.
9. Of the own 200 names, 8 are "Ổn" on a mug against a limit of 6 (the gate of part 2). The rows were not looked at, so that the set stays unseen. Proposal: keep the lists and add names that staff report.
