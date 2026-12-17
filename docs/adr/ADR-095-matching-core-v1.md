# ADR-095: Trademark Matching Core v1

## Context

Package B replaces the trademark matching pipeline with a new deterministic core (v1) designed for the golden sets.
The existing pipeline (`TrademarkScanner` + `CatalogRule` + `RiskScorer`) is the baseline. This ADR records the mapping
from existing rules to the new pipeline and the decisions on keep/replace/delete.

The design notes in `docs/matching/design/` (copied from `package-b-inputs/design/`) are DECIDED and must be cited.
Contradictions with existing code are reported here.

## Decision

We adopt the v1 matching core with the following rule mapping:

| Existing rule | New pipeline component | Action | Notes |
|---|---|---|---|
| `catalog_exact` (MatchType.EXACT) | Exact lookup (Arena key + open-addressing int map) | KEEP | Same semantics: one normalized token equals one-token catalog mark. |
| `catalog_phrase` (MatchType.PHRASE) | Exact phrase lookup (CSR postings of token sequences) | KEEP | Same semantics: consecutive normalized tokens equal multi-token catalog mark. |
| `catalog_fuzzy` (MatchType.FUZZY) | Symmetric-delete fuzzy on tokens (arena keys) | REPLACE | Old: trigram candidate retrieval + OSA similarity in Java. New: symmetric-delete on tokens, length-adaptive distance (≤4 exact, 5–8 d=1, ≥9 d=2). Always verify with real Damerau-Levenshtein. |
| `geo_sport_combination` | Geo-sport signal (same field, token distance) | KEEP | Same logic: place + sport term within maxTokenDistance. |
| `color_name_contains_mark` | Color-contains annotation (never lowers risk) | KEEP | Same logic: catalog match inside a color phrase is annotated, risk unchanged. |
| `pure_color_description` | Pure color/pattern phrase detection (informational, LOW) | KEEP | Same logic: phrase of only color/pattern words, no catalog match. |
| — | **Sound-alike / phonetic** | ADD | Double Metaphone equal + visual skeleton edit distance ≤ max(2, len/3) + token NOT common English word (SCOWL size 60 lowercase) + mark length ≥4. Result feeds mark_similarity as fixed value (0.9) with reason "sound-alike". |
| — | **Common-word filter** | ADD | Applies ONLY to sound-alike/fuzzy candidates. Exact matches (apple, target, coach, dove, guess, shell) still go through normal scoring. SCOWL size 60 lowercase + slang supplement (bruh, sus, yall, y'all, lowkey...). Subtract famous marks and strong exact live word marks. |
| — | **Weak-mark rules W1–W7** | ADD | W1: multi-word mark matches only when whole phrase appears. W2: single common-word marks → Ổn + note unless owner is known enforcer or filed in last 24 months in class 25. W3: exact phrase of live class-25/merch-group mark → at least Nên xem. W4: disclaimed parts never count. W5: Supplemental Register → note only. W6: crowdedness for ranking/notes only. W7: famous/known enforcers always win. |
| — | **Goods relatedness R1–R6** | ADD | From `goods-relatedness.v1.json`: same class 1.0, class 35 featuring our product 0.85, merch group {9,14,16,18,21,24,25,26,28} floor 0.5, goods text names our product 1.0, famous ignores class, else ~0.15. Product type → class from `nice-class-pod.v1.json`. |
| — | **Step 6 context lexicons** | ADD | From `step6-context-lexicons.v1.2.json`: owner cue → Cần sửa ngay (if famous) else Nên xem + needs_lookup; ordinary cue + no owner cue → Ổn + needs_lookup=false; no cue either way → Nên xem + needs_lookup=true. Famous in apparel never cleared by ordinary cue. |
| — | **US sports teams** | ADD | From `us-sports-teams.v1.json`: nickname alone = Nên xem, escalate only with team cue. |
| — | **USPTO status codes** | ADD | From `uspto-status-codes.v1.json`: DEAD marks = note only. |
| — | **Event terms** | ADD | From `event-terms.v1.json`: Olympic/Paralympic terms = Cần sửa ngay, needs_lookup=true. |

## Contradictions with existing code

1. **Fuzzy matching**: Current `InMemoryTrademarkCatalog.fuzzyCandidates` uses pg_trgm-style trigram similarity with a single candidate threshold. The new design uses symmetric-delete on tokens with length-adaptive distance and CSR postings. This is a full replacement of the fuzzy path; the trigram code path is deleted.

2. **Common-word lowering**: Current `RiskScorer` has a `DICTIONARY_WORD` reason that can lower the score. The new design moves common-word handling to a filter that applies ONLY to sound-alike/fuzzy candidates (never exact/phrase). The `DICTIONARY_WORD` reason is removed from the scorer.

3. **Multi-word mark matching**: Current `CatalogRule` matches multi-word marks as PHRASE when consecutive tokens match. The new W1 rule enforces that the WHOLE normalized phrase must appear (no partial phrase matches). This is a behavior change that reduces false positives.

4. **Single common-word marks**: Current code treats "apple", "shell", "coach" etc. as exact matches with HIGH risk. New W2 rule: exact single-word hit → Ổn + note, unless owner is known enforcer or filed in last 24 months in class 25.

5. **Disclaimed parts**: Current `RiskScorer` has a `DISCLAIMED_WORD` reason. New W4: if matched text is only the disclaimed part → do not count as a match at all (not just lower).

6. **Supplemental Register**: Current `RiskScorer` has `SUPPLEMENTAL_REGISTER` reason. New W5: keep match, add note, never lowers below Nên xem for exact phrase.

7. **Crowdedness**: Current `RiskScorer` has `SERIAL_COUNT_CROWDED` and `OWNER_COUNT_CROWDED` reasons. New W6: crowdedness only for ranking/notes, not level change.

8. **Known enforcers**: New W7: known enforcers (from company complaint notices G6 + manual) always win: minimum Nên xem, usually Cần sửa ngay.

9. **Goods relatedness**: Current `RiskScorer` uses `NICE_CLASS_OVERLAP` / `NICE_CLASS_MISMATCH` with binary overlap. New R1–R6: continuous weights from matrix, goods text beats class, famous ignores class, merch group floor 0.5.

10. **Step 6 context**: New lexicons from `step6-context-lexicons.v1.2.json` replace any ad-hoc context logic. Famous-in-apparel never cleared by ordinary cue.

11. **Sports teams**: New `us-sports-teams.v1.json`: nickname alone = Nên xem, escalate only with team cue (city name, league, logo, etc.).

12. **DEAD marks**: Current code treats all non-registered as PENDING/EXPIRED/CANCELLED with varying risk. New: DEAD marks = note only (never raise risk).

## Implementation order (Package B steps)

1. **Step 0** (this PR): Commit inputs, audit, ADR, baseline.md
2. **Step 1**: Golden harness (JUnit runner over 3 datasets, layer 1 must-catch, layer 2 aggregate gate). Record baseline in `docs/matching/baseline.md`. Run `find_conflicts.v1.2.py` in CI (expect 0 errors).
3. **Step 2**: Normalisation + windows (1–6 word windows, repeat-collapse key, space-free key, plural strip, TR39 skeleton via ICU4J SpoofChecker + own map 3→e 4→a $→s 0→o 1→l). Seeded JUnit 5 property repetitions.
4. **Step 3**: Index (arena keys + open-addressing int map + CSR postings; exact hash lookup; symmetric-delete fuzzy on tokens). Immutable base + weekly delta overlay. JMH benchmark (nightly) on 3M synthetic marks.
5. **Step 4**: Signals and gates (sound-alike, common-word filter, multi-word marks, disclaimed parts).
6. **Step 5**: Scoring = mark similarity × goods relatedness (R1–R6, W1–W7, step 6 lexicons, sports teams, event terms, DEAD marks). Every finding carries: match type, mark, serial, owner, classes, status, reason in Vietnamese, data date.
7. **Step 6**: Wire into `TrademarkScanner` behind existing scorer interface. Shadow-compare old vs new on golden sets. Write `docs/matching/v1-report.md` (per-level confusion matrix, top 20 new false positives and misses with reason). Switch default to v1 only if layer 1 passes and layer 2 not worse.

## Consequences

- The fuzzy path is completely rewritten. The trigram-based candidate retrieval in `InMemoryTrademarkCatalog.fuzzyCandidates` and the `Similarity` scoring are replaced by the symmetric-delete index.
- The `RiskScorer` weight keys change: `DICTIONARY_WORD`, `SERIAL_COUNT_CROWDED`, `OWNER_COUNT_CROWDED`, `SUPPLEMENTAL_REGISTER`, `NICE_CLASS_OVERLAP`, `NICE_CLASS_MISMATCH` are removed. New keys for sound-alike, weak-mark rules, goods relatedness matrix, step 6 cues.
- The catalog interface `TrademarkCatalog` may need a new method for the symmetric-delete index, or a new implementation `FuzzyTrademarkIndex` alongside the existing one.
- Backward compatibility: the old scanner stays available for shadow comparison. The default switches only when the golden gate passes.

## References

- `docs/matching/design/matcher-test-strategy.v1.md`
- `docs/matching/design/in-memory-index-design.v1.md`
- `docs/matching/design/phonetic-matching.v1.md`
- `docs/matching/design/common-word-filter.v1.md`
- `docs/matching/design/weak-mark-rules.v1.md`
- `docs/matching/design/uspto-xml-parsing.v1.md`
- `docs/matching/baseline.md` (created in this PR)
- `trademark-scanner/src/main/resources/matching/goods-relatedness.v1.json`
- `trademark-scanner/src/main/resources/matching/nice-class-pod.v1.json`
- `trademark-scanner/src/main/resources/matching/step6-context-lexicons.v1.2.json`
- `trademark-scanner/src/main/resources/matching/us-sports-teams.v1.json`
- `trademark-scanner/src/main/resources/matching/uspto-status-codes.v1.json`
- `trademark-scanner/src/main/resources/matching/event-terms.v1.json`
- `trademark-scanner/src/test/resources/matching/amazon-us-pod-400.v4.jsonl`
- `trademark-scanner/src/test/resources/matching/amazon-us-pod-300-precision.v4.jsonl`
- `trademark-scanner/src/test/resources/matching/amazon-us-pod-hard-150.v1.1.jsonl`
- `trademark-scanner/src/test/resources/matching/step6-context-tests.v1.2.jsonl`
- `trademark-scanner/src/test/resources/matching/fuzzy-trademark-tests.v1.2/fuzzy-v1.2/`