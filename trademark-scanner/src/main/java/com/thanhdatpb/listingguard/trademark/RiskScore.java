package com.thanhdatpb.listingguard.trademark;

import java.util.List;

/**
 * What the risk scorer v0 (ADR-092) says about one catalog finding, in shadow mode: the score, the level the
 * score would give, and why. The reported level is unchanged; the proposal only lowers, never raises, and never
 * passes the hard floors (a watchlist finding is never scored; {@code brand} / {@code shop_name} is never
 * lowered).
 *
 * <p>The score is 0–100 on the scale of ADR-092 §3, with bands at 70 / 40 / 10. {@link Level#INFO} is a level of
 * its own here, not a display mapping of LOW: a score below 10 proposes INFO, kept in the store like the INFO
 * findings of ADR-082.
 *
 * @param score           the weighted sum, 0–100
 * @param proposedLevel   the level the score proposes, after the only-lowers rule and the hard floors
 * @param reasons         the three features that contributed the most, most first, as {@code name=value (+points)};
 *                        fewer when fewer contributed
 * @param missingFeatures the scored features the scorer had no data for, in evaluation order; each contributed 0
 *                        and is recorded here rather than guessed
 */
public record RiskScore(int score, Level proposedLevel, List<String> reasons, List<String> missingFeatures) {

    /** The level a score proposes, before the only-lowers rule and the hard floors. */
    public enum Level {
        HIGH,
        MEDIUM,
        LOW,
        INFO;

        /** The lower of two levels. */
        public static Level lower(Level a, Level b) {
            // declared HIGH first, so the lower level has the higher ordinal
            return a.ordinal() >= b.ordinal() ? a : b;
        }

        /** The level of a {@link RiskLevel}: LOW, MEDIUM or HIGH. */
        public static Level of(RiskLevel risk) {
            return switch (risk) {
                case LOW -> LOW;
                case MEDIUM -> MEDIUM;
                case HIGH -> HIGH;
                case UNKNOWN -> throw new IllegalArgumentException("UNKNOWN has no proposed level");
            };
        }
    }

    public RiskScore {
        reasons = List.copyOf(reasons);
        missingFeatures = List.copyOf(missingFeatures);
    }
}
