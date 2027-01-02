package com.thanhdatpb.listingguard.trademark;

import com.thanhdatpb.listingguard.trademark.catalog.DistinctivenessSignals;

/**
 * One reason a catalog finding is reported lower than the level its rule assigns (ADR-009). The original level is never
 * hidden: {@code from} is always the level the rule assigned before any adjustment, and {@code to} is the level this
 * reason alone gives. When several reasons apply, each one is listed with the same {@code from}, and the finding's own
 * {@code risk} is the lowest {@code to}. The LLM descriptive advisory can record the existing level.
 *
 * @param reason why the level is lower
 * @param from   the level the rule assigned (LOW, MEDIUM or HIGH)
 * @param to     the level this reason gives, or the existing level for the LLM descriptive advisory
 * @param note   the ruleset's Vietnamese explanation, with the real values filled in
 */
public record RiskAdjustment(AdjustmentReason reason, RiskLevel from, RiskLevel to, String note,
                             DistinctivenessSignals distinctiveness, JudgeBasis judge) {
    public RiskAdjustment(AdjustmentReason reason, RiskLevel from, RiskLevel to, String note) {
        this(reason, from, to, note, null, null);
    }

    public RiskAdjustment(AdjustmentReason reason, RiskLevel from, RiskLevel to, String note,
                          DistinctivenessSignals distinctiveness) {
        this(reason, from, to, note, distinctiveness, null);
    }


    public RiskAdjustment {
        if (!from.isDetermined() || !to.isDetermined() || to.ordinal() > from.ordinal()
                || to == from && reason != AdjustmentReason.LLM_DESCRIPTIVE) {
            throw new IllegalArgumentException("An adjustment must lower a determined level: " + from + " to " + to);
        }
    }
}
