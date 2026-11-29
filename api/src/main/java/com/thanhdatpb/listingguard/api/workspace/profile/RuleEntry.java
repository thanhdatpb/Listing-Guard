package com.thanhdatpb.listingguard.api.workspace.profile;

import com.thanhdatpb.listingguard.ruleengine.config.SourceStatus;
import java.util.List;

/**
 * One rule of the catalog a project's profile has a level for (ADR-067 §2). {@code base}, {@code defaultLevel} and {@code maxLevel} are null for a
 * {@link Kind#TRADEMARK} rule: the scanner's own level is never read from a profile.
 *
 * @param key          {@code pack:marketplace:ruleId}
 * @param marketplace  ETSY, AMAZON, or ANY for a rule of no marketplace ruleset
 * @param base         the severity of the active ruleset (the level before the project's rules)
 * @param status       how well the rule's source is backed; null for a trademark rule
 * @param defaultWhy   why the default is not the base level (a message tail), null when it is the base level
 */
public record RuleEntry(String key, String pack, String marketplace, String ruleId, Kind kind, RuleLevel base, SourceStatus status, List<String> urls,
                        RuleLevel defaultLevel, RuleLevel maxLevel, String defaultWhy) {

    public enum Kind {
        /** a rule of a marketplace ruleset with a source */
        PLATFORM,
        /** a quality rule of Listing Guard (ADR-039), not the marketplace's policy */
        INTERNAL,
        /** a rule of the trademark scanner: its level is the scanner's */
        TRADEMARK,
        /** a rule made from the account's own Amazon template (ADR-071): its source is the template file, taken as verified */
        TEMPLATE
    }

    public boolean locked() {
        return kind == Kind.TRADEMARK;
    }

    public boolean allows(RuleLevel level) {
        return !locked() && level.atMost(maxLevel);
    }
}
