package com.thanhdatpb.listingguard.trademark;

/**
 * Proposed risk level produced by the shadow scorer (ADR-092 section 3).
 *
 * <p>Includes {@link #INFO} for scores below {@code low_min}. In shadow mode this value is recorded in evidence
 * only and never changes {@link TrademarkFinding#risk()} or {@link TrademarkResult#riskLevel()}.
 */
public enum ProposedRiskLevel {
    INFO,
    LOW,
    MEDIUM,
    HIGH;

    public static ProposedRiskLevel fromRiskLevel(RiskLevel level) {
        if (level == null || !level.isDetermined()) {
            return HIGH;
        }
        return switch (level) {
            case LOW -> LOW;
            case MEDIUM -> MEDIUM;
            case HIGH -> HIGH;
            case UNKNOWN -> HIGH;
        };
    }

    public static ProposedRiskLevel min(ProposedRiskLevel a, ProposedRiskLevel b) {
        return a.ordinal() <= b.ordinal() ? a : b;
    }
}
