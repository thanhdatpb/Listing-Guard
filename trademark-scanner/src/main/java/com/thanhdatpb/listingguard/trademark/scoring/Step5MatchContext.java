package com.thanhdatpb.listingguard.trademark.scoring;

import java.util.List;

/**
 * Everything a contextual step-5 extension may need about one verified match.
 *
 * <p>The listing is represented by its normalized tokens and the match span. Keeping the span
 * separate lets an extension require a cue in the same field without seeing a raw title, bullet or
 * description that the caller did not intend to expose.</p>
 */
public record Step5MatchContext(
        TrademarkRecord record,
        List<String> listingTokens,
        int matchStart,
        int matchEndExclusive,
        String productType,
        MatchScore markScore,
        double goodsRelatedness,
        GoodsRelatedness.Rule goodsRule,
        UsptoStatusCodes.Status status,
        boolean famous,
        Step5Level currentLevel) {

    /** Compatibility constructor for extensions written before the famous-entity source was explicit. */
    public Step5MatchContext(TrademarkRecord record, List<String> listingTokens, int matchStart,
                             int matchEndExclusive, String productType, MatchScore markScore,
                             double goodsRelatedness, GoodsRelatedness.Rule goodsRule,
                             UsptoStatusCodes.Status status, Step5Level currentLevel) {
        this(record, listingTokens, matchStart, matchEndExclusive, productType, markScore,
                goodsRelatedness, goodsRule, status, false, currentLevel);
    }

    public Step5MatchContext {
        if (record == null || markScore == null || goodsRule == null || status == null || currentLevel == null) {
            throw new IllegalArgumentException("a step-5 context needs a record, score, rule, status and level");
        }
        listingTokens = listingTokens == null ? List.of() : List.copyOf(listingTokens);
        if (matchStart < 0 || matchEndExclusive < matchStart || matchEndExclusive > listingTokens.size()) {
            throw new IllegalArgumentException("match span is outside the listing tokens");
        }
    }

    /** The normalized listing field, suitable for whole-word/phrase cue matching. */
    public String listingText() {
        return String.join(" ", listingTokens);
    }

    public boolean dead() {
        return status == UsptoStatusCodes.Status.DEAD;
    }
}
