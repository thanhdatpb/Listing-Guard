package com.thanhdatpb.listingguard.trademark.scoring;

import java.util.List;

/**
 * Stable hook for the next scoring layer's contextual signals.
 *
 * <p>The default scorer has no weak-mark, context-lexicon, sports-team or event-term override. A
 * later package can provide one implementation here without changing retrieval, R1-R6 or status
 * handling. The older {@link #adjustLevel} and {@link #reasonNote} hooks stay available so step-5a
 * callers keep working; {@link #decide} adds the needs-lookup flag and the listing context.</p>
 */
public interface Step5Extension {

    /** Returns the contextual level, lookup flag and note for one verified match. */
    default Step5Decision decide(Step5MatchContext context) {
        return Step5Decision.unchanged(context.currentLevel());
    }

    /** Findings that are independent of a catalog match, such as protected event terms. */
    default List<Step5Finding> additionalFindings(List<String> listingTokens, String productType) {
        return List.of();
    }

    /** Returns the level after the core score, or {@code current} when this extension is silent. */
    default Step5Level adjustLevel(TrademarkRecord record, String productType, double score, Step5Level current) {
        return current;
    }

    /** Adds a Vietnamese note, or an empty string when this extension has no explanation. */
    default String reasonNote(TrademarkRecord record, String productType, double score) {
        return "";
    }
}
