package com.thanhdatpb.listingguard.api.trademark;

import com.thanhdatpb.listingguard.trademark.FindingSource;
import com.thanhdatpb.listingguard.trademark.RiskLevel;
import com.thanhdatpb.listingguard.trademark.TrademarkFinding;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;

/** Workspace results have a separate cache identity. Positions are assigned after selection. */
public record AppEvidence(UUID listing, String scope, Predicate<String> allowed, Predicate<String> referenced,
                          Predicate<String> informational) {

    public static AppEvidence bulk() {
        return new AppEvidence(null, "bulk", mark -> false, mark -> false, reason -> true);
    }

    record Selection(List<TrademarkFinding> kept, Map<String, Integer> omitted) {}

    Selection select(List<TrademarkFinding> findings, int limit) {
        var kept = new ArrayList<TrademarkFinding>();
        var shown = new HashSet<String>();
        var omitted = new HashMap<String, Integer>();
        for (var finding : findings) {
            var evidence = finding.evidence();
            String mark = evidence.matchedMark();
            if (finding.risk() != RiskLevel.LOW || FindingSource.of(finding.ruleId()) != FindingSource.CATALOG || mark == null
                    || evidence.riskAdjustments().stream().anyMatch(a -> "catalog_weak_exact".equals(a.reason().code()))) {
                kept.add(finding);
                continue;
            }
            if (listing != null && (allowed.test(mark) || evidence.riskAdjustments().stream().noneMatch(a -> informational.test(a.reason().code())))) {
                continue;
            }
            if (referenced.test(mark) || shown.size() < limit && shown.add(mark.toLowerCase(Locale.ROOT))) {
                kept.add(finding);
            } else {
                omitted.merge(finding.ruleId(), 1, Integer::sum);
            }
        }
        return new Selection(kept, omitted);
    }
}
