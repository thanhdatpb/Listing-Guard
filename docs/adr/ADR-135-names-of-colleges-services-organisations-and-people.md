# ADR-135: names of US colleges, services, organisations and people

Status: proposed, 2026-12-25.

## Context

- With the product classes of [ADR-134](ADR-134-the-classes-of-a-product-and-words-the-catalog-shows.md) known, "MICHIGAN FOOTBALL" with "GO BLUE", "PROUD ARMY DAD" and the "COOKIE DEALER" of the Girl Scouts are missed.
  `us-sports-teams.v1` has 185 professional teams and no college.
- With the catalog words of ADR-134, names made of ordinary names or words (Dwayne Johnson, Whitney Houston, Serena Williams) fall to "Nên xem".
- [ADR-131](ADR-131-faster-similar-search-and-misspelled-brands.md) left two questions open with a proposal: show causes of a seller's own brand first, and add "Let It Go".

## Decision

### 1. Three lists

`scripts/build-us-names.py` asks Wikidata (CC0) and adds what is written by hand. Every entry names its source and says "unverified". A list is never edited; a change is a new file and a new ruleset version.

| List | Holds |
| --- | --- |
| `college-teams.v1.json` | The 361 NCAA Division I programmes of Wikidata and Maryland by hand: team, university, acronym, nickname; cheers and a few nicknames by hand. |
| `organisations.v1.json` | US forces and services with family phrases ("army dad", "navy mom"), Girl and Boy Scouts with "cookie dealer" and "troop leader", the Red Cross, Greek letter societies; singular and plural. |
| `famous-people.v1.jsonl.gz` | Actors, musicians and athletes: citizens of the United States with at least 25 Wikipedia sitelinks, others with at least 50, born from 1900, alive or died from 1955. |

### 2. Levels

| Found | Level |
| --- | --- |
| A team or university name; a school or nickname beside the other, or a cheer | Cần sửa ngay |
| A nickname that is no ordinary word, beside a sport or the state | Cần sửa ngay |
| An ordinary nickname beside a sport or the state; an acronym or a nickname that is no ordinary word, alone | Nên xem |
| A nickname of many schools beside a sport | Nên xem, naming up to three of them |
| A force, a service or a family phrase of one | Nên xem, with the line that the services license their names |
| A Scout organisation, the Red Cross, a Greek letter society; "cookie dealer" beside a word of Scouting | Cần sửa ngay |
| "cookie dealer" alone; "troop leader" beside cookies | Nên xem |
| The full name of a person in the title, the tags or a printed text | Cần sửa ngay |
| The same in another field | Nên xem |
| A single name (Drake, Prince) beside a word of the person's work | Nên xem |

- "Army green", "navy blue" and "air dry" give nothing. "Air Force 1" is left to the list of phrases, which knows it as a shoe. "Red Cross stitch" gives nothing.
- A name of several words is a person's when it starts with their given name, ends with their family name, or holds a word that is not ordinary English. Otherwise ("Ice Cube"), and for a few names that read as words of goods ("art farmer"),
  it counts only beside a word of work. A name that ends in "Long", "Short" or "Wall" is not read before "sleeve" or "art" and the like ("Dallas long sleeve", "St John wall art").

### 3. "Let It Go"

`slogans-and-nicknames.v3` adds it, reported only beside a word of the film or its singer (`cue_only`). No list of song titles was added; no lyrics are held and nothing was scraped.

### 4. The seller's own brand

"Chất lượng kiểm" lists causes of the brand field first and says so ("ở ô thương hiệu"). The page of such a cause says: if it is the shop's own brand, allow it in the project (the existing list of ignored marks).

### 5. In the ruleset

Ruleset 2026-12j (not served; 12i is, see ADR-134) names the three lists and `slogans-and-nicknames.v3`, sets `full_name_fields: [title, tags]` and seven groups (`college`, `college_review`, `service`, `organisation`,
`organisation_review`, `full_name`, `single_name`).

### 6. Measured

On 2026-12-25 with the October 2026 catalog and the measuring script of ADR-130. Each cell is rows at "Cần sửa ngay" / "Nên xem" / "Ổn". "12j of ADR-134" is 12j before these lists.

| Set | 12i (served) | 12j of ADR-134 | 12j |
| --- | --- | --- | --- |
| Open sets, 301 clean | 20 / 135 / 146 | 15 / 137 / 149 | 15 / 137 / 149 |
| Open sets, 339 risky | 230 / 82 / 27 | 227 / 85 / 27 | 254 / 68 / 17 |
| Must-catch, 191 | 155 / 35 / 1 | 155 / 35 / 1 | 156 / 35 / 0 |
| heldout-2026-12, 60 risky | 26 / 33 / 1 | 22 / 37 / 1 | 23 / 36 / 1 |
| heldout-2026-12, 100 clean | 100 / 0 / 0 | 100 / 0 / 0 | 100 / 0 / 0 |
| heldout-2027-01, 100 risky | 73 / 22 / 5 | 64 / 30 / 6 | 65 / 30 / 5 |
| heldout-2027-01, 40 "Nên xem" | 5 / 21 / 14 | 4 / 22 / 14 | 7 / 19 / 14 |
| heldout-2027-01, 100 clean | 5 / 38 / 57 | 1 / 41 / 58 | 1 / 41 / 58 |
| Unseen set, 60 clean | 19 / 23 / 18 | 11 / 19 / 30 | 11 / 19 / 30 |
| Unseen set, 53 risky "Cần sửa ngay" | 42 / 9 / 2 | 39 / 11 / 3 | 45 / 8 / 0 |
| Unseen set, 7 "Nên xem" | 3 / 2 / 2 | 3 / 1 / 3 | 3 / 4 / 0 |

With nothing cached, 100 listings take 74 ms at the median and 375 ms at the 95th percentile.

Against the limits of this change:

- No clean row of the open sets has a higher level than before these lists: met.
- At most 2 of the 60 risky rows of the unseen set left at "Ổn": met, none is.
- The limits of ADR-134 still hold where they held before. Open clean "Nên xem" (137 for at most 133) and unseen clean "Cần sửa ngay" (11 for at most 5) are still not met, so **12i stays served**. The missed rows
  of heldout-2027-01 are back to those of 12i. Two more rows of heldout-2027-01 that are labelled "Nên xem" are "Cần sửa ngay" than with 12i.

## Consequences

- No migration and no change to `/api/v1`. The jar holds about 0.6 MB more lists.
- A full name of the list equal to a common phrase would be "Cần sửa ngay"; "Báo nhầm" and the numbers of "Chất lượng kiểm" show it.
- Back: the setting of the served ruleset, as in ADR-134 (12i names none of these lists).

## Open questions

1. No broad list of song titles. Proposal: add only titles that staff report, each with its artist as cue, from open data.
2. The floor of 25 and 50 sitelinks leaves out less known athletes and creators. Proposal: lower it for the names staff report.
3. A seller or a customer may carry the name of a famous person (a personalised gift). Proposal: keep the level and use "Báo nhầm".
4. Greek letter societies are those Wikidata lists with a sitelink, with plural forms made by adding "s". Proposal: keep.
5. A nickname of many schools names three of them. Proposal: keep.
6. The two more rows of heldout-2027-01 labelled "Nên xem" that are "Cần sửa ngay" were not looked at, to keep the set held out. Proposal: look at them once the maintainer has measured 12j, and only then change a
   list.
7. 12i stays served while ADR-134's gate is not met. Proposal: the maintainer measures 12j on their own set, and switches the setting on the server if the totals are acceptable.
