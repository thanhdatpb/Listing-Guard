# Phonetic (sound-alike) matching (v1, 2026-12-14)
Source: DeepSeek prompt 42, reviewed and TESTED (commons-codec 1.23.0, the latest on Maven Central; DeepSeek said 1.22.1).

## Test of DeepSeek's weighted score (DeepSeekScoreCheck.java, run 2026-12-14)
| pair | score | DeepSeek threshold | result |
|---|---|---|---|
| Nyke/Nike | 0.819 | 0.86 | MISS (should hit) |
| Kool/Cool | 0.844 | 0.86 | MISS |
| Fone/Phone | 0.820 | 0.86 | MISS |
| Love/Live | 0.819 | 0.86 | same score as Nyke/Nike -> cannot be separated |
| Bland/Blend | 0.860 | 0.80 | HIT (false positive) |
| Adidaz/Adidas, Pepsy/Pepsi, Starbux/Starbucks | 0.88-0.94 | 0.80 | HIT |
Conclusion: a blended weighted sum fails on its own examples. Do NOT use it as the gate.

## Rule we use instead (sound-alike = misspelled mark, not another real word)
A listing token T is a sound-alike of mark token M when ALL hold:
1. Double Metaphone equal (any of primary/alternate pairs), maxCodeLen 8.
2. Edit distance on the visual skeleton (ph->f, ck->k, x->ks, qu->kw; NOT z->s or v->f, those are phonetic) <= max(2, len/3).
3. T is NOT a common English word (dictionary filter, e.g. SCOWL size 50, license to verify). This removes Love/Live, Bland/Blend.
4. len(M) >= 4; marks of 3 letters: exact or leetspeak only.
Checked on DM codes: Nyke/Nike, Kool/Cool, Fone/Phone, Adidaz/Adidas, Pepsy/Pepsi, Reebock/Reebok, Hermez/Hermes, Starbux/Starbucks -> hit;
Mike/Nike, Nook/Nike (distance 3) -> no hit; Love/Live, Bland/Blend -> dictionary filter. Known miss: Gucy/Gucci (DM KS vs KX) -> left to edit-distance path.
- Result feeds mark_similarity as a fixed value (e.g. 0.9) with reason "sound-alike", then x goods relatedness, as before.

## Decisions on encoders
- Use: DoubleMetaphone (gate). Optional extra signal: MatchRatingApproachEncoder.
- Do not use: Soundex/NYSIIS/Caverphone (too many collisions), Metaphone 3 (commercial license), BeiderMorse (built for surnames).
- G2P + ALINE: not now; revisit only if the pilot shows misses on long marks.
- Reuse OUR normalizer (NFKC + confusables skeleton + leetspeak table), not DeepSeek's (it maps 1->l only, deletes spaces, and its 'vv'->'w' rule never fires because 'v'->'f' runs first).

## Evaluation
- Synthetic pairs by transformation type (c/k, ph/f, s/z, y/i, silent e, leetspeak, doubled letters) + hard negatives (real-word neighbours: love/live, bland/blend, mike/nike).
- Split by brand family. Metrics: recall per transformation type, false hits per 1,000 common words, per length bucket.
- Useful references (verified by DeepSeek, not by us): Kondrak 2000 ALINE https://aclanthology.org/A00-2038/ ; FDA POCA thresholds.
