package com.thanhdatpb.listingguard.trademark.rules;

import com.thanhdatpb.listingguard.trademark.AdjustmentReason;
import com.thanhdatpb.listingguard.trademark.RiskAdjustment;
import com.thanhdatpb.listingguard.trademark.RiskLevel;
import com.thanhdatpb.listingguard.trademark.config.RuleIds;
import com.thanhdatpb.listingguard.trademark.config.Templates;
import com.thanhdatpb.listingguard.trademark.normalize.NormalizedField;
import com.thanhdatpb.listingguard.trademark.scoring.Layout;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * A title is often a list of phrases, so words on two sides of a comma may only look like a name (ADR-144): a name of two or more words that crosses punctuation
 * is "Nên xem" at most, and a similar match across it is none. It reads the candidates of the rules, never the watched marks.
 */
public final class AcrossPunctuation {

    private AcrossPunctuation() {
    }

    /** @param note why such a finding is lower, with {@code {mark}} */
    public static List<Candidate> apply(ScanContext context, List<Candidate> candidates, String note) {
        Map<String, BitSet> breaks = new HashMap<>();
        for (NormalizedField field : context.fields()) {
            breaks.put(field.name(), Layout.breaks(field.text(), field.tokens(), context.printed()));
        }
        List<Candidate> result = new ArrayList<>(candidates.size());
        for (Candidate candidate : candidates) {
            BitSet field = breaks.get(candidate.field());
            int next = field == null ? -1 : field.nextSetBit(candidate.tokenFrom() + 1);
            String mark = candidate.mark() == null ? candidate.normalizedToken() : candidate.mark();
            if (next < 0 || next > candidate.tokenTo() || Layout.punctuated(mark)) {
                result.add(candidate);
                continue;
            }
            if (candidate.ruleId().equals(RuleIds.CATALOG_FUZZY)) {
                continue;
            }
            if (candidate.risk().ordinal() <= RiskLevel.MEDIUM.ordinal()) {
                result.add(candidate);
                continue;
            }
            List<RiskAdjustment> adjustments = new ArrayList<>(candidate.riskAdjustments());
            adjustments.add(new RiskAdjustment(AdjustmentReason.ACROSS_PUNCTUATION, adjustments.isEmpty() ? candidate.risk() : adjustments.get(0).from(),
                    RiskLevel.MEDIUM, Templates.fill(note, Map.of("mark", mark))));
            result.add(candidate.withAdjustment(RiskLevel.MEDIUM, adjustments));
        }
        return result;
    }
}
