package com.thanhdatpb.listingguard.api.workspace.profile;

import com.thanhdatpb.listingguard.ruleengine.config.SourceStatus;

/**
 * The default level and the highest level of a rule (ADR-067 §3). Only a rule of the marketplace that was an ERROR in its ruleset and has a
 * {@code verified} source is an ERROR by default; a rule with a secondary or an unverified source and a rule of ours is at most a WARNING; an INFO
 * rule is off (the background audit never showed one).
 */
final class RuleDefaults {

    record Defaults(RuleLevel defaultLevel, RuleLevel maxLevel, String why) {
    }

    static final String WHY_SOURCE = "source";
    static final String WHY_INTERNAL = "internal";
    static final String WHY_INFO = "info";

    private RuleDefaults() {
    }

    static Defaults of(RuleEntry.Kind kind, RuleLevel base, SourceStatus status) {
        if (kind == RuleEntry.Kind.TRADEMARK) {
            return new Defaults(null, null, null);
        }
        boolean verifiedPlatform = kind == RuleEntry.Kind.PLATFORM && status == SourceStatus.VERIFIED;
        RuleLevel max = verifiedPlatform ? RuleLevel.ERROR : RuleLevel.WARNING;
        if (base == RuleLevel.INFO) {
            return new Defaults(RuleLevel.OFF, max, WHY_INFO);
        }
        if (base == RuleLevel.ERROR && !verifiedPlatform) {
            return new Defaults(RuleLevel.WARNING, max, kind == RuleEntry.Kind.INTERNAL ? WHY_INTERNAL : WHY_SOURCE);
        }
        return new Defaults(base, max, null);
    }
}
