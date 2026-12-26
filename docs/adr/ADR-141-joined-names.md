# ADR-141 — Recognise joined and split names in candidate 2026-12l

Proposed, 2026-12-26.

## Decision

The candidate uses the same rules on canonical tokens and maps the finding back to the spelling in the field. Use the ruleset setting
`classpath:rulesets/trademark-risk-2026-12l.yaml` to evaluate it. Restore `classpath:rulesets/trademark-risk-2026-12k.yaml` and restart to roll back.
The candidate is unpublished until the combined gate. No migration.

The index uses the pinned labels, teams, events, characters and people. A joined label needs seven letters. Both halves of a split word need three.
The ordinary lists include SCOWL, capitalised words, state words and SSA given names. An ambiguous deletion does not choose between names.
Map sizes estimate compressed references, map nodes, Latin-1 keys and arrays, excluding shared values and transient allocations.

## Measurement

Git Bash, October 2026, 1,040,779 marks. Baseline p95 419 ms. Each row gives Cần sửa ngay / Nên xem / Ổn.

| Set | 12k |
| --- | --- |
| Open clean | 13 / 113 / 175 |
| Open risky | 280 / 40 / 19 |
| Must catch | 175 / 14 / 2 |
| January risky | 75 / 20 / 5 |
| January clean | 5 / 33 / 62 |

The three adr141 text files were written before changing lists. The runner uses lowercase joined titles, separate printed hashtags,
lines on shirts and clean titles with a product noun. Only totals leave the evaluation.

On 30 invented designs (six names in each of five styles, pinned fonts of eval/ocr, 1500 px), Paddle returned 2 complete names joined,
19 complete names spaced and 9 neither. Reproduce with measure_joined.py in the OCR container using the same font directory.
JoinedNamesSurfacesIntegrationTest exercises keyword, design, import and bulk preview on PostgreSQL.

Part 1 on the same catalog gave the same five distributions as 12k. Cold p95 was 367 ms. Estimated map storage was 22,131,600 bytes.
Joined titles and printed hashtags each gave 136 / 5 / 9 of 150. Lines gave 28 / 20 / 52 of 100 and the difficult clean set 19 / 8 / 33 of 60.
The combined decision awaits ADR-142. Run scripts/measure-trademark.sh with --ruleset=classpath:rulesets/trademark-risk-2026-12l.yaml.

## Open questions

Keep the minimum length for errors even for short names like Lego. Consider explicit exceptions only with review.
Capitalised SCOWL covers many surnames and places but is not exhaustive. Keep ordinary readings when a spelling is ambiguous.
