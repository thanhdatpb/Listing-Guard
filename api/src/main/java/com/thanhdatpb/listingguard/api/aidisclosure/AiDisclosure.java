package com.thanhdatpb.listingguard.api.aidisclosure;

import com.thanhdatpb.listingguard.image.provenance.AiProvenance;
import com.thanhdatpb.listingguard.image.provenance.AiProvenanceReader;
import com.thanhdatpb.listingguard.ruleengine.amazon.AiPersonDisclosure;
import com.thanhdatpb.listingguard.ruleengine.config.RulesetConfig;
import com.thanhdatpb.listingguard.ruleengine.config.RulesetLoader;
import java.util.Locale;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * The disclosure of AI-generated people in images of Amazon US: the facts of a file and the judgement of the ruleset named by
 * {@code listing-guard.ai-disclosure.ruleset} (amazon-2026-12e). The default ruleset of the listing checks is a different setting.
 */
@Component
public class AiDisclosure {

    /** What a file's metadata said; {@code tagPresent} is about the keyword of the ruleset. */
    public record Facts(boolean tagPresent, String digitalSourceType, boolean c2paPresent) {

        boolean aiSignal() {
            return c2paPresent || new AiProvenance(java.util.List.of(), digitalSourceType, false).declaresAiSource();
        }
    }

    /** One outcome: the reason code, ERROR or WARNING, and the status of the source behind the rule. */
    public record Result(String reason, String severity, String sourceStatus, String rulesetVersion) {
    }

    private final RulesetConfig config;

    public AiDisclosure(@Value("${listing-guard.ai-disclosure.ruleset:classpath:rulesets/amazon-2026-12e.yaml}") String location) {
        this.config = RulesetLoader.loadClasspath(location.replaceFirst("^classpath:", ""));
        AiPersonDisclosure.keyword(config);
    }

    public Facts read(byte[] bytes) {
        return facts(AiProvenanceReader.read(bytes));
    }

    public Facts facts(AiProvenance provenance) {
        return new Facts(provenance.hasKeyword(AiPersonDisclosure.keyword(config)), provenance.digitalSourceType(), provenance.c2paPresent());
    }

    public Optional<Result> judge(Boolean declared, Facts facts) {
        return AiPersonDisclosure.judge(config, declared, facts.tagPresent(), facts.aiSignal())
                .map(verdict -> new Result(verdict.reason().ruleId(), verdict.severity().name(),
                        config.rule(verdict.reason().ruleId()).source().status().name().toLowerCase(Locale.ROOT), config.version()));
    }
}
