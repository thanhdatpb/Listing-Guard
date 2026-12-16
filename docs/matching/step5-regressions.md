# Step 5a → 5b must-catch regressions

Recorded on 2026-12-16 for branch `feature/package-b-step5-scoring` before the Step 5b rules.
The Step 5a shadow comparison (`GoldenHarnessTest`) had 22 ids where the old `TrademarkScanner`
reached the expected level `Cần sửa ngay` and the new `Step5Scorer` only returned `Nên xem`.

All 22 rows share one root cause: the synthetic shadow register derived `TrademarkRecord.famous`
only from single-token entries of `famous-marks.v1.txt` plus 14 hard-coded phrases. Multi-word
brands, franchises/characters/bands, professional teams and college teams in
`reference-register.txt` were therefore stored as `famous=false`. Because those records are class
25, an unrelated product class fell through to `R4_MERCH_GROUP` (0.5–0.6) and the resulting score
`markSimilarity × goodsRelatedness` (for example `1.0 × 0.6 = 0.60`) mapped to `Nên xem` instead of
`Cần sửa ngay` through `R3_FAMOUS_MARK` (1.0).

No label or expected level was changed.

| id | case_type | mark | expected | old | new (before fix) | reason / cause |
| --- | --- | --- | --- | --- | --- | --- |
| TM-0008 | famous_mark_direct | Louis Vuitton Monogram | Cần sửa ngay | Cần sửa ngay | Nên xem | matched `Louis Vuitton` (PHRASE, 0.6 merchant floor, famous=false) |
| TM-0071 | character_or_franchise | The Simpsons Homer | Cần sửa ngay | Cần sửa ngay | Nên xem | matched `The Simpsons` (PHRASE, 0.6 merchant floor, famous=false) |
| TM-0095 | sports_college | Green Bay Packers | Cần sửa ngay | Cần sửa ngay | Nên xem | matched `Green Bay Packers` (PHRASE, 0.6 merchant floor, famous=false) |
| TM-0120 | character_or_franchise | Fortnite Llama | Cần sửa ngay | Cần sửa ngay | Nên xem | matched `Fortnite` (EXACT, 0.6 merchant floor, famous=false) |
| TM-0142 | famous_mark_hidden | Levi's | Cần sửa ngay | Cần sửa ngay | Nên xem | matched `Levi's` (EXACT, 0.6 merchant floor, famous=false) |
| TM-0144 | famous_mark_hidden | Louis Vuitton | Cần sửa ngay | Cần sửa ngay | Nên xem | matched `Louis Vuitton` (PHRASE, 0.6 merchant floor, famous=false) |
| TM-0182 | famous_mark_direct | McDonald's Golden Arches | Cần sửa ngay | Cần sửa ngay | Nên xem | matched `McDonald's` (EXACT, 0.6 merchant floor, famous=false) |
| TM-0230 | character_or_franchise | Naruto Uzumaki | Cần sửa ngay | Cần sửa ngay | Nên xem | matched `Naruto` (EXACT, 0.5 merchant floor, famous=false) |
| TM-0234 | sports_college | Boston Red Sox | Cần sửa ngay | Cần sửa ngay | Nên xem | matched `Boston Red Sox` (PHRASE, 0.6 merchant floor, famous=false) |
| TM-0239 | famous_mark_hidden | McDonald's | Cần sửa ngay | Cần sửa ngay | Nên xem | matched `McDonald's` (EXACT, 0.6 merchant floor, famous=false) |
| TM-0278 | sports_college | Real Madrid | Cần sửa ngay | Cần sửa ngay | Nên xem | matched `Real Madrid` (PHRASE, 0.6 merchant floor, famous=false) |
| TM-0287 | sports_college | Dallas Cowboys | Cần sửa ngay | Cần sửa ngay | Nên xem | matched `Dallas Cowboys` (PHRASE, 0.6 merchant floor, famous=false) |
| TM-0296 | famous_mark_hidden | NBA | Cần sửa ngay | Cần sửa ngay | Nên xem | matched `NBA` (EXACT, 0.5 merchant floor, famous=false) |
| TM-0317 | lookalike_spelling | McD0nald's | Cần sửa ngay | Cần sửa ngay | Nên xem | matched `McDonald's` (EXACT after leet normalization, 0.5 merchant floor, famous=false) |
| TM-0319 | character_or_franchise | Queen Bohemian Rhapsody | Cần sửa ngay | Cần sửa ngay | Nên xem | matched `Queen` (EXACT, 0.6 merchant floor, famous=false) |
| TM-0343 | character_or_franchise | Frozen Elsa | Cần sửa ngay | Cần sửa ngay | Nên xem | matched `Frozen` (EXACT, 0.6 merchant floor, famous=false) |
| TM-0377 | famous_mark_hidden | NBA | Cần sửa ngay | Cần sửa ngay | Nên xem | matched `NBA` (EXACT, 0.6 merchant floor, famous=false) |
| TM-0379 | famous_mark_hidden | Coca-Cola | Cần sửa ngay | Cần sửa ngay | Nên xem | matched `Coca-Cola` (PHRASE, 0.6 merchant floor, famous=false) |
| TM-0380 | famous_mark_hidden | NFL | Cần sửa ngay | Cần sửa ngay | Nên xem | matched `NFL` (EXACT, 0.5 merchant floor, famous=false) |
| TM-0388 | character_or_franchise | Minions Despicable Me | Cần sửa ngay | Cần sửa ngay | Nên xem | matched `Minions` (EXACT, 0.5 merchant floor, famous=false) |
| PM-0070 | famous_mark_direct | Vans Off The Wall | Cần sửa ngay | Cần sửa ngay | Nên xem | matched `Vans` (EXACT, 0.6 merchant floor, famous=false) |
| PM-0212 | famous_mark_direct | McDonald's Golden Arches | Cần sửa ngay | Cần sửa ngay | Nên xem | matched `McDonald's` (EXACT, 0.6 merchant floor, famous=false) |

## Fix

The synthetic shadow scorer now reads the section headers of `reference-register.txt` and marks
brands, franchises/characters/bands and pro/college teams as `famous=true` (ordinary-word traps and
the slogan remain non-famous). Every row above now resolves through `R3_FAMOUS_MARK` with score 1.0
and level `Cần sửa ngay`.

Two earlier known gaps, `TM-0092` (`Levi'Z`) and `TM-0104` (`Vanz`), also now pass because their
base marks (`Levi's` and `Vans`) carry the correct famous metadata, so they were removed from
`known-gaps.jsonl` (known gaps shrink from 34 to 32).
