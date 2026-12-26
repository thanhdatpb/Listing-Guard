package com.thanhdatpb.listingguard.api.trademark;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Trademark noise reduction (ADR-082 §1).
 *
 * @param enabled false (default): the configured ruleset is served and everything is as it was. True: {@code ruleset} is
 *                served instead, and the application starts only when the common word list it names is stored
 * @param ruleset the ruleset with the section {@code noise_reduction}; {@code classpath:rulesets/trademark-risk-2026-12j.yaml} goes back to the one
 *                before a famous name is "Cần sửa ngay" whatever its words (ADR-138, ADR-139), {@code 12i} to the one before the classes of an Etsy
 *                category (ADR-134), {@code 12h} to the one before the levels by the words of a mark of ADR-130, {@code 12g} to the one before the cues
 *                from the whole listing of ADR-129, {@code 12f} to the one before the slogans and nicknames of ADR-122, {@code 12e} to the one before the
 *                well-known names of ADR-115, {@code 12c} to the one before the long marks and the printed text of ADR-114
 */
@ConfigurationProperties(prefix = "listing-guard.trademark.noise-reduction")
public record TrademarkNoiseProperties(
        @DefaultValue("false") boolean enabled,
        @DefaultValue(TrademarkNoiseProperties.RULESET) String ruleset) {

    public static final String RULESET = "classpath:rulesets/trademark-risk-2026-12l.yaml";

    public static final TrademarkNoiseProperties OFF = new TrademarkNoiseProperties(false, RULESET);
}
