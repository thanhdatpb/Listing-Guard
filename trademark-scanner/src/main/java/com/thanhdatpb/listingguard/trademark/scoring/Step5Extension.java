package com.thanhdatpb.listingguard.trademark.scoring;

/**
 * Stable hook for the next scoring layer's contextual signals.
 *
 * <p>The default scorer has no weak-mark, context-lexicon, or sports-team override. A later
 * package can provide one implementation here without changing retrieval, R1-R6, status handling,
 * or the finding schema.</p>
 */
public interface Step5Extension {

    /** Returns the level after the core score, or {@code current} when this extension is silent. */
    default Step5Level adjustLevel(TrademarkRecord record, String productType, double score, Step5Level current) {
        return current;
    }

    /** Adds a Vietnamese note, or an empty string when this extension has no explanation. */
    default String reasonNote(TrademarkRecord record, String productType, double score) {
        return "";
    }
}
