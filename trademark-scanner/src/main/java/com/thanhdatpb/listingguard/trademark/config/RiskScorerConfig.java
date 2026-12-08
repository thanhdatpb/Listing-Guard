package com.thanhdatpb.listingguard.trademark.config;

/**
 * The optional {@code risk_scorer} section of a ruleset (ADR-092 §3): the hand-set weights of the trademark risk
 * scorer v0 and the score bands they map to. Every weight is {@code source: unverified} in the file, like every
 * other threshold here. The scorer only lowers, never raises, and v0 runs in shadow mode only: the score, the
 * proposed level and the top three reasons are recorded in evidence while the reported level is unchanged.
 *
 * <p>The score is 0–100, the sum of one contribution per feature. A feature with no data contributes 0 and is
 * recorded as missing in evidence; missing data never raises the risk. The count bands are fixed in code
 * ({@link com.thanhdatpb.listingguard.trademark.RiskScorer}): one serial / 2–5 / 6–20 / more than 20, and one
 * owner / two / 3–5 / more than 5. Word frequency, disclaimed words and the Supplemental Register are not scored
 * in v0: no data source for them exists on {@code main} yet (see
 * {@link com.thanhdatpb.listingguard.trademark.catalog.EnrichedMarkSignals}), so they are neutral by design, not
 * by default.
 *
 * @param version    the scorer version, {@code risk-scorer-0} for v0; part of the analysis fingerprint when the
 *                   scorer flag is on, absent from it when the flag is off
 * @param thresholds the score bands: at or above {@code high} is HIGH, at or above {@code medium} is MEDIUM, at
 *                   or above {@code low} is LOW, below {@code low} is INFO
 * @param weights    the points each feature contributes at most
 */
public record RiskScorerConfig(String version, Thresholds thresholds, Weights weights) {

    /** The score bands of ADR-092 §3: {@code high} &gt; {@code medium} &gt; {@code low}, each 1–99. */
    public record Thresholds(int high, int medium, int low) {
    }

    /**
     * The points each feature contributes. The banded records hold one value per band, highest first; the plain
     * integers are the points when the feature holds (title start, all caps, multi-word mark, not next to a
     * product word, an "inspired by / style / dupe" pattern, Nice-class overlap with the listing's product type).
     */
    public record Weights(SameMarkCount sameMarkCount, OwnerCount ownerCount, DictionaryWord dictionaryWord,
                          MarkKind markKind, Status status, Field field, int titleStart, int allCaps, int multiWord,
                          int notNextToProductWord, int inspiredStyleDupe, int goodsOverlap) {

        /** Live serials of the normalized text: one / 2–5 / 6–20 / more than 20. */
        public record SameMarkCount(int one, int few, int many, int crowded) {
        }

        /** Distinct owners of the normalized text: one / two / 3–5 / more than 5. */
        public record OwnerCount(int one, int two, int few, int many) {
        }

        /** Whether the mark is a dictionary word. */
        public record DictionaryWord(int notWord, int word) {
        }

        /** The drawing code of the mark: standard character / words with design / anything else. */
        public record MarkKind(int standardCharacter, int wordsWithDesign, int other) {
        }

        /** The status of the source record. */
        public record Status(int registered, int pending) {
        }

        /** The field the match is in: title / brand or shop name / any other field. */
        public record Field(int title, int brandOrShop, int other) {
        }
    }

    /** The highest score the weights can give: every feature at its maximum. The loader keeps it at most 100. */
    public int maxScore() {
        return Math.max(Math.max(weights.sameMarkCount().one(), weights.sameMarkCount().few()),
                Math.max(weights.sameMarkCount().many(), weights.sameMarkCount().crowded()))
                + Math.max(Math.max(weights.ownerCount().one(), weights.ownerCount().two()),
                        Math.max(weights.ownerCount().few(), weights.ownerCount().many()))
                + Math.max(weights.dictionaryWord().notWord(), weights.dictionaryWord().word())
                + Math.max(Math.max(weights.markKind().standardCharacter(), weights.markKind().wordsWithDesign()),
                        weights.markKind().other())
                + Math.max(weights.status().registered(), weights.status().pending())
                + Math.max(Math.max(weights.field().title(), weights.field().brandOrShop()), weights.field().other())
                + weights.titleStart() + weights.allCaps() + weights.multiWord() + weights.notNextToProductWord()
                + weights.inspiredStyleDupe() + weights.goodsOverlap();
    }
}
