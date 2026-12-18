package com.thanhdatpb.listingguard.ruleengine.amazon;

import static com.thanhdatpb.listingguard.ruleengine.amazon.AiPersonDisclosure.Reason.AI_MEDIA_CHECK_PEOPLE;
import static com.thanhdatpb.listingguard.ruleengine.amazon.AiPersonDisclosure.Reason.AI_PERSON_TAG_MISSING;
import static com.thanhdatpb.listingguard.ruleengine.amazon.AiPersonDisclosure.Reason.AI_PERSON_TAG_UNEXPECTED;
import static org.assertj.core.api.Assertions.assertThat;

import com.thanhdatpb.listingguard.core.finding.Severity;
import com.thanhdatpb.listingguard.ruleengine.RuleEngine;
import com.thanhdatpb.listingguard.ruleengine.RuleRegistry;
import com.thanhdatpb.listingguard.ruleengine.config.RulesetConfig;
import com.thanhdatpb.listingguard.ruleengine.config.RulesetLoader;
import com.thanhdatpb.listingguard.ruleengine.config.SourceStatus;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class AiPersonDisclosureTest {

    private static final RulesetConfig CONFIG = RulesetLoader.loadClasspath("rulesets/amazon-2026-12e.yaml");

    private static Optional<AiPersonDisclosure.Verdict> judge(Boolean declared, boolean tag, boolean signal) {
        return AiPersonDisclosure.judge(CONFIG, declared, tag, signal);
    }

    @Test
    void theThreeLevels() {
        assertThat(judge(true, false, false)).contains(new AiPersonDisclosure.Verdict(AI_PERSON_TAG_MISSING, Severity.ERROR));
        assertThat(judge(true, false, true)).contains(new AiPersonDisclosure.Verdict(AI_PERSON_TAG_MISSING, Severity.ERROR));
        assertThat(judge(null, false, true)).contains(new AiPersonDisclosure.Verdict(AI_MEDIA_CHECK_PEOPLE, Severity.WARNING));
        assertThat(judge(false, true, false)).contains(new AiPersonDisclosure.Verdict(AI_PERSON_TAG_UNEXPECTED, Severity.WARNING));
    }

    @Test
    void nothingToSayOtherwise() {
        assertThat(judge(true, true, true)).isEmpty();
        assertThat(judge(null, true, true)).isEmpty();
        assertThat(judge(null, false, false)).isEmpty();
        assertThat(judge(false, false, true)).isEmpty();
    }

    @Test
    void theRulesetIsValidAndAddsOnlyTheThreeUnverifiedRules() {
        new RuleEngine(RuleRegistry.withDefaults()).validate(CONFIG);
        RulesetConfig old = RulesetLoader.loadClasspath("rulesets/amazon-2026-12d.yaml");

        assertThat(CONFIG.version()).isEqualTo("amazon-2026-12e");
        assertThat(CONFIG.rules()).hasSize(old.rules().size() + 3);
        old.rules().forEach((id, settings) -> assertThat(CONFIG.rule(id)).as(id).isEqualTo(settings));
        for (var reason : AiPersonDisclosure.Reason.values()) {
            assertThat(CONFIG.rule(reason.ruleId()).source().status()).isEqualTo(SourceStatus.UNVERIFIED);
        }
        assertThat(AiPersonDisclosure.keyword(CONFIG)).isEqualTo("contains-synthetic-performer");
    }
}
