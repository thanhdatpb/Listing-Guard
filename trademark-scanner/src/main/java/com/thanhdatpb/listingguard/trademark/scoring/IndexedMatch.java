package com.thanhdatpb.listingguard.trademark.scoring;

/** One verified match returned after index candidate retrieval. */
public record IndexedMatch(TrademarkRecord record, int start, int endExclusive, MatchScore score) {
    public IndexedMatch {
        if (record == null || score == null || start < 0 || endExclusive <= start) {
            throw new IllegalArgumentException("a verified match needs a record, span and score");
        }
    }
}
