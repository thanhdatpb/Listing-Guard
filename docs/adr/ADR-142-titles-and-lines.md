# ADR-142 — Check everyday titles against context and live POD classes

Proposed, 2026-12-26.

## Decision

12l is the unpublished candidate from ADR-141. A multiword film, series, game or character made from SCOWL words needs
a cue of its kind or a live mark covering at least two distinct POD classes. Otherwise show Nên xem in titles and on a whole
print and information in other positions. Teams, slogans and fan names keep their own rules. The everyday figures in fame.v2
use the same check. A phrase of slogans-and-nicknames.v4 with needs_cue and no cue is Nên xem unless cue_only hides it.
The new entries name the work or brand in owner and carry unverified source status. Only song titles are used.

The runner checks the same clean sample at thresholds 1 and 3 by parsing temporary copies in memory. The shipped candidate
uses 2. For comparison use scripts/measure-trademark.sh --catalog=catalogs/raw/hf-uspto-2026-10.jsonl
--ruleset=classpath:rulesets/trademark-risk-2026-12l.yaml.

## Sources and coverage

Wikidata CC0 on 26 December 2026, unverified. The old sitelink floor does not apply to the added entries.
The queries selected dated awards (P166 or winner P1346 with P585 from 2017 through 2026), participants (P710 or P1344)
of dated games, and a handwritten shortlist checked by team and league (P54/P118, NBA Q155223, MLB Q1163715,
NFL Q1215884 and NHL Q1215892). The league check confirms membership only. Dated records returned 265 award rows
and four participant rows. The shortlist returned 167 rows before deduplication. US creators use P106 YouTuber or internet
celebrity and a P8687 statement of at least five million followers. Child entertainers and additional creators were selected
by hand. There are 337 additions to famous-people.v3. US retail chains use P31 Q507619 and country, origin or headquarters
in the US, with 360 additions to famous-entities.v4. Names are evidence for review only. FBI is in organisations.v2.

## Open questions

Wikidata does not cover every selection and some seasons lack dates. Keep the provenance of every name and add a curated
annual roster to close gaps. Treat nicknames in the exception as team and fan names, and character names by their own field.
## Combined gate

October catalog, Cần sửa ngay / Nên xem / Ổn. The first run gave 24 / 109 / 168 on open clean. The line “I'm ready” was missing its
cue requirement. After correction, open clean 13 / 115 / 173, open risky 294 / 33 / 12, must-catch 176 / 15 / 0, January risky 76 / 19 / 5
and January clean 5 / 33 / 62. Cold p95 376 ms. Estimated map bytes 23,522,024.
The 60 clean titles at one, two and three classes gave 10 / 24 / 26, 5 / 29 / 26 and 5 / 29 / 26.
Lines gave 48 / 45 / 7. Joined and hashtag each gave 135 / 6 / 9, three more at Ổn than the target of six.
Within the agreed margin, serve 12l with noise reduction. Restore 12k by the ruleset setting and recreate api.

A word ending in "in" whose form with "g" is an ordinary word ("chillin") is not read as a misspelled name. The numbers above were
measured before this rule and were not measured again.
