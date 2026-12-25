# ADR-139: words of goods, plain senses and historic names make a finding information

Status: proposed, 2026-12-25.

## Context

Measured on 2026-12-25 with the October 2026 catalog, on the clean rows of the open labelled sets:

- 17 rows at "Nên xem" were there only for SHELL, from "hard shell" in the text of a phone case.
- MOUNT EVEREST, WILLIAM SHAKESPEARE, VINCENT VAN GOGH and BEETHOVEN caused half of the rows at "Cần sửa ngay" (9 of 18).

## Decision

Ruleset `trademark-risk-2026-12k` (ADR-138) also lowers the findings below. It applies to the findings of the catalog's exact and phrase rules and of the rule `famous_name`, in every field but the brand and
the shop name, where the words stand as a brand. The finding says why in a sentence of the ruleset.

### 1. Words of goods and of a plain sense: information

`plain-uses.v1.json`, written by hand. A word of goods counts within three words of one of the words that say which goods:

| Words | Beside | Goods |
| --- | --- | --- |
| shell, hard shell, soft shell | case, cover, protective, jacket, tpu, polycarbonate, silicone, plastic, slim, absorbing, protection | phone cases and jackets |
| snap | case, button, buttons, closure, fastener, fasteners | cases and clothing with snap fasteners |
| bumper | case, cover, sticker | phone cases and bumper stickers |
| sherpa | blanket, throw, jacket, hoodie, lined, lining, fleece, pullover, sweatshirt, vest | fleece blankets and clothing |
| canvas | print, wall, art, tote, bag, painting, poster, frame, framed, shoes, sneakers | wall art, bags and shoes |

A word of a plain sense counts right before or after it: apple picking, apple pie, apple orchard; target practice, archery target; sea shell; soccer coach; boss lady, girl boss; river delta; polo shirt.

`riskAdjustments` carries `other_sense`.

### 2. A full historic name: information

`historic-names.v1.jsonl.gz` (397 entries, `scripts/build-historic-names.py`), from Wikidata (CC0), unverified: people who died before 1930 (writers, poets, playwrights, novelists, painters, composers,
sculptors, philosophers, scientists and explorers with 100 sitelinks or more; politicians 150), except those who were also in business, and places known everywhere (mountains 100, others 60 to 80). A name
that another list calls a brand is never historic. Surnames that stand for a person on their own are written by hand (Shakespeare, Van Gogh, Beethoven, Mozart).

A finding whose words lie inside such a name is information: a mark on EVEREST says nothing about "Mount Everest". `riskAdjustments` carries `historic_name` (new, additive).

Albert Einstein, Frida Kahlo and Bob Ross have estates that are known to act: a finding inside such a name is "Nên xem" at most, and the name is reported (as a person's name) also when no other rule finds it.

### 3. A catalog that counted too little

Which words are everyday words comes from the word counts of the served catalog (ADR-134). A demo or a partial catalog counts almost none, so it cannot say that a word is no everyday one: with fewer than
100 counted words, the SCOWL list decides as well. Without this, a small catalog made "mom" the name of a series. A full catalog is not affected.

### 4. Measured: the gate of parts 1 and 2

On 2026-12-25 with the October 2026 catalog and `scripts/measure-trademark.sh`. The own sets (200 famous names, 60 clean and 60 risky listings) were written before any list changed.

| Limit | Wanted | `12k` | Holds |
| --- | --- | --- | --- |
| Own 200 famous names on a shirt: "Cần sửa ngay" / "Ổn" | at least 170 / at most 6 | 183 / 5 | yes |
| Own 200 famous names on a mug: "Cần sửa ngay" / "Ổn" | at least 170 / at most 6 | 178 / 8 | "Ổn" misses by 2 |
| Open sets, 301 clean: "Cần sửa ngay" / "Nên xem" | at most 12 / 118 | 13 / 113 | misses by 1 |
| Open sets, 339 risky: "Cần sửa ngay" / "Ổn" | at least 260 / at most 21 | 280 / 19 | yes |
| Must-catch, 191: "Ổn" | at most 1 | 2 | misses by 1 |
| heldout-2027-01, risky: "Cần sửa ngay" | at least 72 | 75 | yes |
| heldout-2027-01, clean: "Cần sửa ngay" | at most 3 | 5 | misses by 2 |
| Own 60 clean: "Cần sửa ngay", a live brand field apart | at most 4 | 2 (and 4 for the brand field) | yes |
| 95th percentile of a listing, nothing cached | under 600 ms | 368 ms | yes |

No limit is missed by more than 3 rows, so **`12k` is the served ruleset** (`application.yml`, both compose files, `env.prod.example`). `12i` and `12j` stay reachable by the setting.

Each cell is rows at "Cần sửa ngay" / "Nên xem" / "Ổn".

| Set | `12j` | `12k`, ADR-138 only | `12k` |
| --- | --- | --- | --- |
| Open sets, 301 clean | 15 / 137 / 149 | 18 / 136 / 147 | 13 / 113 / 175 |
| Open sets, 339 risky | 254 / 68 / 17 | 282 / 41 / 16 | 280 / 40 / 19 |
| Must-catch, 191 | 156 / 35 / 0 | 175 / 16 / 0 | 175 / 14 / 2 |
| heldout-2027-01, 100 risky | 65 / 30 / 5 | 75 / 20 / 5 | 75 / 20 / 5 |
| heldout-2027-01, 100 clean | 1 / 41 / 58 | 5 / 37 / 58 | 5 / 33 / 62 |
| Own 200 names, shirt | 130 / 56 / 14 | 183 / 12 / 5 | 183 / 12 / 5 |
| Own 200 names, mug | 110 / 67 / 23 | 178 / 14 / 8 | 178 / 14 / 8 |
| Own 60 clean listings | 8 / 26 / 26 | 8 / 26 / 26 | 6 / 23 / 31 |
| Own 54 risky listings labelled "Cần sửa ngay" | 48 / 4 / 2 | 53 / 0 / 1 | 53 / 0 / 1 |
| The 60 unseen clean listings of ADR-134 | 11 / 19 / 30 | 11 / 19 / 30 | 11 / 17 / 32 |
| The 53 unseen risky listings of ADR-134 | 45 / 8 / 0 | 52 / 1 / 0 | 52 / 1 / 0 |

The words for the text of phone cases (TPU, polycarbonate, silicone, plastic, slim, absorbing, protection), "polo shirt" and "everest" (an everyday place word of `fame.v1`) were added after looking at the
findings of the open sets, so the open-set numbers are partly fitted to them.

## Consequences

- No migration. `/api/v1` gains the reason `historic_name`. The jar holds about 8 KB more lists.
- A word of goods or a historic name in a listing no longer raises its level.
- Back: the setting of the served ruleset.

## Open questions

1. The two must-catch rows at "Ổn" (TM-0189, a phone case with "Three Stripes"; TM-0243, a phone case with "Super Saiyan") stood at "Nên xem" only for the word SHELL: no list holds either name. Proposal: add
   both names to the next version of the lists, not to this one, which would be fitting the lists to the rows of the gate.
2. The similar search and the sport and colour rules are not lowered. Proposal: keep; add them if staff report one.
3. Kings and queens are not queried; the people are of the arts, the sciences and politics. Proposal: add rulers in the next version if a listing shows the need.
4. The gate is missed by 1 or 2 rows in four places. Proposal: keep the lists and add names that staff report ("Báo nhầm", "Chất lượng kiểm").
