# Fuzzy trademark matching v1.1

Fixes the three known v1 problems: (a) no dictionary-word gate
(`supreme pizza` flagged `Cần sửa ngay` for Supreme), (b) no
plural strip (`nikes running` missed), (c) overfitted
`ORDINARY_CONTEXT` (cleared `tundra vibes winter jacket`, flagged
`orchid lover gift`).

## Files

- `fuzzy.v1.1.py` — `fuzzy_candidates(text, marks)`, stdlib only.
  Results add `needs_lookup`, `match_type`, `dictionary_word`,
  `cue_found` to the v1 fields. Suppressed (`Ổn`) matches are not
  returned, as in v1.
- `fuzzy-tests.v1.1.jsonl` — 360 rows: the 240 v1 rows (with
  listed label changes) + 120 new rows (40 dictionary-ordinary,
  40 plural/possessive, 40 neutral-only). New rows carry
  `raw_input`; `input` is normalised space (`apple pie` ->
  `aple pie`, `supreme pizza` -> `supreme piza`, `nike's` ->
  `nikes`), matching the `normalise()` contract.
- `english-words-enable.txt` + `WORDLIST-LICENCE.txt` — the
  bundled wordlist (below). It must ship beside `fuzzy.v1.1.py`;
  check `WORDLIST_LOADED` if in doubt. Without it the gate falls
  back to the lexicon tokens plus a small starter list and is
  degraded, not equivalent.
- `step6-context-lexicons.v1.1.json` — the step-6 lexicons the
  code uses (also embedded in the .py; the JSON beside it wins).
- `label-changes.v1.1.csv` — every v1 label change with its reason.
- `fuzzy-tests.v1.jsonl` — the unchanged v1 input, for regeneration.
- `generate_fuzzy_v1_1.py` — deterministic generator; re-running
  it reproduces `fuzzy-tests.v1.1.jsonl` and
  `label-changes.v1.1.csv` byte-for-byte (verified by SHA-256).
- `validate_fuzzy_v1_1.py` — pass counts + 10,000-text benchmark.

## Input discrepancy (flagged, not silently assumed)

The task names `step6-context-lexicons.v1.1.json` "including
famous_in_apparel", but the attached file is
`step6-context-lexicons.json`, version `step6-context-lexicons
v1`, with **no `famous_in_apparel` field** and no `supreme` or
`maison` entries. The v1.1 lexicons here are built from that
attached v1 file with no v1 cue/`apparel_risk`/`famous_mark`
value changed, plus:

- `famous_in_apparel` on every entry (labelling assumption,
  owner unverified, like `famous_mark`). True for: champion,
  orchid, eagle, falcon, phoenix, titan, puma, polo, coach,
  mango, warrior, ranger, wolf, tiger, lion, panther, raven,
  cardinal, supreme, maison — apparel/footwear brands and team
  nicknames known on apparel.
- Two supplement entries: `supreme` (the task example) and
  `maison` (second token of Orchid Maison; not in ENABLE).

If a real v1.1 lexicon file exists with different values, drop it
beside `fuzzy.v1.1.py` under that filename and re-run the
generator/validator; expect label changes to move.

## Rules

**Dictionary-word gate.** Wordlist: ENABLE (Enhanced North
American Benchmark LExicon), 172,823 words, compiled by Mendel
Cooper with Alan Beale, formally released into the public domain;
bundled file byte-identical to `enable1.txt` from
`github.com/dolph/dictionary` (SHA-256 in
`WORDLIST-LICENCE.txt`). A small supplement covers ordinary words
ENABLE lacks (`maison`, `saison`, `raison`, `tundral`, proper
names `madison`/`jason`) plus the v1 starter list as fallback.
Words, marks and cues are folded into normalised space
(repeated letters collapsed), so `apple`/`apples` are looked up
as `aple`/`aples`.

An exact/plural dictionary-word mark token is decided by step 6
only:

| Context in the same text | Level |
|---|---|
| Owner cue, famous mark (or other mark token corroborates) | `Cần sửa ngay` |
| Owner cue, mark not recorded as famous | `Nên xem` + needs_lookup |
| Ordinary-meaning cue, no owner cue | suppressed (`Ổn`) |
| Ordinary cue + `famous_in_apparel` + apparel token (shirt/hoodie/…) | `Nên xem` + needs_lookup |
| No cue either way (incl. neutral words only) | `Nên xem` + needs_lookup |

Owner cue overrides ordinary cue. Neutral words (gift, lover,
vibes, winter, jacket, tote bag, colours, seasons, product
words…) never count either way: `tundra vibes winter jacket` and
`orchid lover gift` are `Nên xem` + needs_lookup — neither
cleared nor `Cần sửa ngay`. A dictionary-word mark with no
lexicon entry can never clear to `Ổn` here (no ordinary cues are
known for it); it stays `Nên xem` + needs_lookup until an entry
is added. Absence of evidence is a lookup, not a clearance and
not a `Cần sửa ngay`.

**Plural/possessive strip.** `-ies -> -y`, `-es -> base`
(`adidases -> adidas`, `coaches -> coach`, `mangoes -> mango`,
`zorvixes -> zorvix`), `-s -> base` (`nikes -> nike`,
`apples -> apple`); possessives arrive apostrophe-free
(`nike's -> nikes`). A strip is accepted only when the base is a
known mark token being compared. Guard: a plural form that is
itself a dictionary word (`apples`, `champions`, `orchids`)
never auto-flags — it is routed through the step-6 gate like the
exact ordinary word, so `apples pie` is suppressed, `apples
gift` is `Nên xem`, `apples smartphone` is `Cần sửa ngay`.
Non-dictionary plurals of known marks auto-flag (`nikes
running`, `adidases running`), which also fixes short marks
below the fuzzy distance budget (`nike`, length 4).

**Fuzzy layer unchanged:** distance budget by compared mark
length (≤5: 0, 6–8: 1, 9+: 2), Jaro-Winkler floor 0.80, lone
dictionary-word neighbours suppressed (`mason jar`, `orchard
cider`), full multi-word windows corroborate (`orchid mason`
`Cần sửa ngay`, `orkid maison` `Nên xem`), generic `air` never
flags alone.

## Pass counts (validator, 19 base marks + candidate per row)

- v1 rows against v1.1 labels: **240/240**
- New dictionary-ordinary: **40/40** (all suppressed `Ổn`)
- New plural/possessive: **40/40** (27 `Cần sửa ngay`,
  2 `Nên xem` + needs_lookup, 11 `Ổn`)
- New neutral-only: **40/40** (all `Nên xem` + needs_lookup)
- No cross-mark flags on any of the 360 rows.

Against the **original v1 labels**, agreement is **178/240**.
All 62 disagreements are `Ổn -> Nên xem`; there is no new
`Cần sửa ngay` and no missed evasion (79/79 `Cần sửa ngay` and
the 1 `Nên xem` evasion are preserved).

## Label changes: 62, all `Ổn -> Nên xem` + needs_lookup

Every change is listed with its reason in
`label-changes.v1.1.csv` and in the row (`label_changed`,
`change_reason`, `v1_expected_level_hint`). Summary: ordinary
48 (Kestrel Air 20, Tundra 17, Orchid Maison 11), trap 14
(Kestrel Air 6, Tundra 6, Orchid Maison 2). No evasion label
changed.

Reason, in every case: v1 `ORDINARY_CONTEXT` cleared an
exact/plural ordinary word on broad descriptive context
(`tundra plains in patagonia`, `tundra habitat in siberia`,
`orchid flowering in garden`, `kestrels nesting in barn`,
`tundras of siberia`, …), but the step-6 lexicons have no
ordinary-meaning cue for that word in that text and no owner
cue, so the step-6 no-cue branch gives `Nên xem` +
needs_lookup. Cue matching is whole-word/phrase per the lexicon
spec, so `flowering` does not match the `flower` cue and
`nesting` does not match `nest`.

Read this correctly: these 62 are **lexicon-coverage** changes,
not a claim that a human reviewer following guideline v1.2
step 6 semantically would label `tundra plains in patagonia`
`Nên xem`. They are the layer's hint when its cue list cannot
clear the text. The fix, if the `Nên xem` volume is too high,
is to grow the lexicon cues from reviewer `ordinary_meaning`
thumbs-downs (candidates visible in the change list: `habitat`,
`snow`, `frozen`, `plain(s)`, `garden`, `flowering`, `nesting`,
`soaring`, `hunting`, `perched`, country names…) — measured,
not by restoring the overfitted `ORDINARY_CONTEXT`.

## Runtime

`python3 validate_fuzzy_v1_1.py`, Python 3.12.3, this VM
(shared CPU, so treat as approximate): 10,000 random texts
(3–8 tokens, seed 20261212) × 19 marks in **about 4–6 s**
(≈1,700–2,400 texts/s; runs measured 4.12 s, 4.77 s, 5.70 s,
5.88 s). Import + wordlist/lexicon load ≈0.5–0.6 s once.
Distance/Jaro-Winkler and mark preparation are `lru_cache`d;
the wordlist is a folded set (169,850 entries) with O(1) lookup.

## Known limits

- `famous_mark` / `famous_in_apparel` / `apparel_risk` are
  labelling assumptions with `owner: unverified`; replace with a
  verified mark record before production use. Owner cues name
  categories, never owners.
- ENABLE is a word-game lexicon: it contains obscure words and
  lacks some ordinary ones (hence the supplement). A token being
  in ENABLE proves only "ordinary word", nothing about trademark
  status. Proper-name marks that are also dictionary words in
  another sense will go through step 6.
- Cue lists are narrow by design (sense-disambiguating only).
  Expect `Nên xem` volume on ordinary uses whose context words
  are not yet cues — see the 62 changes.
- Multi-word windows must be adjacent tokens; a word inserted
  between `kestrel` and `air` breaks the full-window match (the
  lone `kestrel` may still flag `Nên xem`).
- Two-edit evasions of 6–8-letter single tokens still do not
  flag, by design (that budget flags real-word traps).

## v1.2 review changes (2026-12-12)
- Lexicon (file name kept as step6-context-lexicons.v1.1.json so the code finds it; content version "v1.2"): added ordinary-meaning cues for tundra (arctic, alpine, plains, frozen, snow, habitat...), orchid (flowering, garden, vase, buds, rainforest...) and kestrel (nesting, soaring, perched, hunting, gliding, field...). The v1.1 package changed 62 clearly ordinary rows to "Nên xem" only because these cues were missing; with them all 240 v1 labels are kept (0 label changes) and all 360 rows pass.
- famous_in_apparel: the 20-word list from v1.1 is adopted (apparel brands + team nicknames on apparel); the same lexicon is published as test-data/step6/step6-context-lexicons.v1.2.json.
