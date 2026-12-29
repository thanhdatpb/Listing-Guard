package com.thanhdatpb.listingguard.trademark.rules;

import com.thanhdatpb.listingguard.trademark.RiskLevel;
import com.thanhdatpb.listingguard.trademark.config.RuleIds;
import com.thanhdatpb.listingguard.trademark.config.TrademarkRuleset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.TreeSet;

/**
 * When candidates overlap in the same field, the one with the highest risk wins that span and the others are not
 * reported; the winner lists the other rule ids that matched. Equal risk goes to the rule declared first in the
 * ruleset, then to the higher score, so the result is deterministic (ADR-009). A watchlist match (ADR-031) is not declared by
 * the ruleset and comes before every declared rule, so it wins a span at equal risk. With the list of ADR-138 the rule
 * {@code famous_name} comes next, wherever it is declared.
 *
 * <p>With {@code prefer_longer_mark} (ADR-114) the two exact rules are one place in that order and the match of more words
 * comes first, so at equal risk a mark of several words is reported instead of the one-word mark inside it. A match of
 * higher risk still wins, whatever its length: no level is lowered by this.
 *
 * <p>With {@code preserve_existing_high}, established HIGH candidates keep priority over HIGH exact phrases outside
 * the original window of {@code max_ngram_tokens}.
 */
public final class Precedence {

    private Precedence() {
    }

    /** The winners, ordered by field (as in {@code fieldOrder}), span start, then rule order. */
    public static List<Candidate> resolve(TrademarkRuleset ruleset, List<Candidate> candidates,
                                          List<String> fieldOrder) {
        Comparator<Candidate> strength = Comparator
                .comparing((Candidate c) -> c.risk().ordinal()).reversed()
                .thenComparing(c -> isExtendedHighPhrase(ruleset.matching(), c))
                .thenComparingInt(c -> strengthIndex(ruleset, c.ruleId()))
                .thenComparingInt(c -> longer(ruleset, c))
                .thenComparing((Candidate c) -> c.score() == null ? 1.0 : c.score(), Comparator.reverseOrder())
                .thenComparingInt(Candidate::start)
                .thenComparing(Candidate::end, Comparator.reverseOrder())
                .thenComparing(c -> c.mark() == null ? "" : c.mark());

        List<Candidate> sorted = new ArrayList<>(candidates);
        sorted.sort(strength);

        List<Candidate> winners = new ArrayList<>();
        List<TreeSet<Integer>> losers = new ArrayList<>();
        for (Candidate candidate : sorted) {
            int winner = -1;
            for (int i = 0; i < winners.size(); i++) {
                if (winners.get(i).overlaps(candidate)) {
                    winner = i;
                    break;
                }
            }
            if (winner < 0) {
                winners.add(candidate);
                losers.add(new TreeSet<>());
            } else if (!winners.get(winner).ruleId().equals(candidate.ruleId())) {
                losers.get(winner).add(index(ruleset, candidate.ruleId()));
            }
        }

        List<Candidate> result = new ArrayList<>();
        for (int i = 0; i < winners.size(); i++) {
            List<String> others = losers.get(i).stream().map(index -> ruleId(ruleset, index)).toList();
            result.add(winners.get(i).withOtherRuleIds(others));
        }
        result.sort(Comparator.comparingInt((Candidate c) -> fieldOrder.indexOf(c.field()))
                .thenComparingInt(Candidate::start)
                .thenComparingInt(c -> index(ruleset, c.ruleId()))
                .thenComparing(Candidate::end));
        return result;
    }

    /**
     * {@link #index}, with the two exact rules in one place when the ruleset prefers the longer mark. With the list of ADR-138 a well-known name comes before every
     * declared rule, after the watchlist: its sentence says what kind of name it is, and it carries the catalog's records of the same words.
     */
    private static int strengthIndex(TrademarkRuleset ruleset, String ruleId) {
        boolean fame = ruleset.famousName() != null && ruleset.famousName().fame() != null;
        if (RuleIds.WATCHLIST_MATCH.equals(ruleId)) {
            return -2;
        }
        if (fame && RuleIds.FAMOUS_NAME.equals(ruleId)) {
            return -1;
        }
        return ruleset.matching().preferLongerMark() && exact(ruleId)
                ? Math.min(index(ruleset, RuleIds.CATALOG_EXACT), index(ruleset, RuleIds.CATALOG_PHRASE)) : index(ruleset, ruleId);
    }

    /** Give established HIGH candidates first claim on a span when the exact window grows. */
    private static boolean isExtendedHighPhrase(TrademarkRuleset.Matching matching, Candidate candidate) {
        return matching.preserveExistingHigh() && candidate.risk() == RiskLevel.HIGH
                && RuleIds.CATALOG_PHRASE.equals(candidate.ruleId())
                && candidate.tokenTo() - candidate.tokenFrom() + 1 > matching.maxNgramTokens();
    }

    /** Minus the words of an exact match, so that more words sort first; 0 for every other rule and ruleset. */
    private static int longer(TrademarkRuleset ruleset, Candidate candidate) {
        return ruleset.matching().preferLongerMark() && exact(candidate.ruleId()) ? candidate.tokenFrom() - candidate.tokenTo() - 1 : 0;
    }

    private static boolean exact(String ruleId) {
        return RuleIds.CATALOG_EXACT.equals(ruleId) || RuleIds.CATALOG_PHRASE.equals(ruleId);
    }

    /** The rule's place in the order: -1 for the watchlist rule, which no ruleset declares. */
    static int index(TrademarkRuleset ruleset, String ruleId) {
        return RuleIds.WATCHLIST_MATCH.equals(ruleId) ? -1 : ruleset.ruleIndex(ruleId);
    }

    private static String ruleId(TrademarkRuleset ruleset, int index) {
        return index < 0 ? RuleIds.WATCHLIST_MATCH : ruleset.ruleOrder().get(index);
    }
}
