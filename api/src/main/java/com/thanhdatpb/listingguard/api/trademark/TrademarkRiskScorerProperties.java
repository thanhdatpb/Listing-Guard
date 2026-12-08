package com.thanhdatpb.listingguard.api.trademark;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Trademark risk scorer v0 in shadow mode (ADR-092, PHASE-1 step 6).
 *
 * @param enabled false (default): the configured ruleset is served and everything is as it was; no score is
 *                computed and the fingerprint is byte-identical. True: {@code ruleset} is served instead, and
 *                every catalog finding carries its score, proposed level and top three reasons in evidence while
 *                the reported level stays unchanged
 * @param ruleset the ruleset with the section {@code risk_scorer}
 */
@ConfigurationProperties(prefix = "listing-guard.trademark.risk-scorer")
public record TrademarkRiskScorerProperties(
        @DefaultValue("false") boolean enabled,
        @DefaultValue(TrademarkRiskScorerProperties.RULESET) String ruleset) {

    public static final String RULESET = "classpath:rulesets/trademark-risk-2026-12d.yaml";

    public static final TrademarkRiskScorerProperties OFF = new TrademarkRiskScorerProperties(false, RULESET);
}
