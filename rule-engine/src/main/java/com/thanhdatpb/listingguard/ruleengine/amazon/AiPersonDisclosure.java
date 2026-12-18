package com.thanhdatpb.listingguard.ruleengine.amazon;

import com.thanhdatpb.listingguard.core.finding.Finding;
import com.thanhdatpb.listingguard.core.finding.Severity;
import com.thanhdatpb.listingguard.core.listing.Listing;
import com.thanhdatpb.listingguard.ruleengine.Rule;
import com.thanhdatpb.listingguard.ruleengine.config.RuleSettings;
import com.thanhdatpb.listingguard.ruleengine.config.RulesetConfig;
import java.util.List;
import java.util.Optional;

/**
 * Disclosure of AI-generated people in Amazon images. It judges facts about one image file (what the uploader declared and what the metadata says), never
 * pixels. Each outcome is a rule of the ruleset, which holds its severity and source. A listing has no image files, so as listing rules they find nothing;
 * they are optional, and only a ruleset that configures them has them.
 */
public final class AiPersonDisclosure {

    /** The outcomes; the id of a rule is the reason reported to the user. */
    public enum Reason {
        AI_PERSON_TAG_MISSING, AI_MEDIA_CHECK_PEOPLE, AI_PERSON_TAG_UNEXPECTED;

        public String ruleId() {
            return name().toLowerCase(java.util.Locale.ROOT);
        }
    }

    public record Verdict(Reason reason, Severity severity) {
    }

    private AiPersonDisclosure() {
    }

    /** The keyword the ruleset asks for. */
    public static String keyword(RulesetConfig config) {
        return config.rule(Reason.AI_PERSON_TAG_MISSING.ruleId()).stringParam("keyword");
    }

    /**
     * @param declared   what the uploader said: the image shows an AI-generated person; null when not declared
     * @param tagPresent the file's XMP keywords hold {@link #keyword}
     * @param aiSignal   the metadata names a trained-model source type or the file carries a C2PA manifest
     */
    public static Optional<Verdict> judge(RulesetConfig config, Boolean declared, boolean tagPresent, boolean aiSignal) {
        Reason reason = null;
        if (Boolean.TRUE.equals(declared) && !tagPresent) {
            reason = Reason.AI_PERSON_TAG_MISSING;
        } else if (declared == null && aiSignal && !tagPresent) {
            reason = Reason.AI_MEDIA_CHECK_PEOPLE;
        } else if (Boolean.FALSE.equals(declared) && tagPresent) {
            reason = Reason.AI_PERSON_TAG_UNEXPECTED;
        }
        if (reason == null) {
            return Optional.empty();
        }
        RuleSettings settings = config.rule(reason.ruleId());
        return settings.enabled() ? Optional.of(new Verdict(reason, settings.severity())) : Optional.empty();
    }

    static List<Rule> rules() {
        return java.util.Arrays.stream(Reason.values()).<Rule>map(ImageRule::new).toList();
    }

    private record ImageRule(Reason reason) implements Rule {

        @Override
        public String id() {
            return reason.ruleId();
        }

        @Override
        public boolean optional() {
            return true;
        }

        @Override
        public List<Finding> evaluate(Listing listing, RulesetConfig config) {
            return List.of();
        }

        @Override
        public void validate(RulesetConfig config) {
            config.rule(id());
            if (reason == Reason.AI_PERSON_TAG_MISSING) {
                keyword(config);
            }
        }
    }
}
