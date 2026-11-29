package com.thanhdatpb.listingguard.api.workspace.profile;

import static org.assertj.core.api.Assertions.assertThat;

import com.thanhdatpb.listingguard.ruleengine.config.SourceStatus;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/** The default level and the highest level of a rule, for every kind, base level and source (ADR-067 §3); and the check API does not know the profiles. */
class RuleDefaultsTest {

    private static RuleDefaults.Defaults of(RuleEntry.Kind kind, RuleLevel base, SourceStatus status) {
        return RuleDefaults.of(kind, base, status);
    }

    @Test
    void onlyAPlatformRuleThatWasAnErrorAndHasAVerifiedSourceIsAnErrorByDefault() {
        for (SourceStatus status : SourceStatus.values()) {
            for (RuleLevel base : new RuleLevel[] {RuleLevel.ERROR, RuleLevel.WARNING, RuleLevel.INFO}) {
                RuleDefaults.Defaults platform = of(RuleEntry.Kind.PLATFORM, base, status);
                boolean mandatory = base == RuleLevel.ERROR && status == SourceStatus.VERIFIED;
                assertThat(platform.defaultLevel() == RuleLevel.ERROR).as("platform " + base + " " + status).isEqualTo(mandatory);
                assertThat(platform.maxLevel()).as("platform max " + status).isEqualTo(status == SourceStatus.VERIFIED ? RuleLevel.ERROR : RuleLevel.WARNING);
                RuleDefaults.Defaults internal = of(RuleEntry.Kind.INTERNAL, base, status);
                assertThat(internal.defaultLevel()).as("internal " + base).isNotEqualTo(RuleLevel.ERROR);
                assertThat(internal.maxLevel()).as("an internal rule is at most a warning").isEqualTo(RuleLevel.WARNING);
            }
        }
    }

    @Test
    void theDefaultNeverExceedsTheMaximumAndSaysWhyItIsNotTheBaseLevel() {
        for (RuleEntry.Kind kind : new RuleEntry.Kind[] {RuleEntry.Kind.PLATFORM, RuleEntry.Kind.INTERNAL}) {
            for (SourceStatus status : SourceStatus.values()) {
                for (RuleLevel base : new RuleLevel[] {RuleLevel.ERROR, RuleLevel.WARNING, RuleLevel.INFO}) {
                    RuleDefaults.Defaults d = of(kind, base, status);
                    assertThat(d.defaultLevel().atMost(d.maxLevel())).as(kind + " " + base + " " + status).isTrue();
                    assertThat(d.why() == null).as("a reason exactly when the default is not the base level").isEqualTo(d.defaultLevel() == base);
                }
            }
        }
        assertThat(of(RuleEntry.Kind.PLATFORM, RuleLevel.ERROR, SourceStatus.SECONDARY).why()).isEqualTo(RuleDefaults.WHY_SOURCE);
        assertThat(of(RuleEntry.Kind.INTERNAL, RuleLevel.ERROR, SourceStatus.UNVERIFIED).why()).isEqualTo(RuleDefaults.WHY_INTERNAL);
        assertThat(of(RuleEntry.Kind.PLATFORM, RuleLevel.INFO, SourceStatus.VERIFIED).defaultLevel()).isEqualTo(RuleLevel.OFF);
    }

    @Test
    void aTrademarkRuleHasNoLevelOfAProfileAtAll() {
        RuleDefaults.Defaults d = of(RuleEntry.Kind.TRADEMARK, null, null);
        assertThat(d.defaultLevel()).isNull();
        assertThat(d.maxLevel()).isNull();
        RuleEntry entry = new RuleEntry("trademark-risk:ANY:catalog_exact", "trademark-risk", "ANY", "catalog_exact", RuleEntry.Kind.TRADEMARK, null, null,
                java.util.List.of(), null, null, null);
        assertThat(entry.locked()).isTrue();
        for (RuleLevel level : RuleLevel.values()) {
            assertThat(entry.allows(level)).as("trademark " + level).isFalse();
        }
    }

    @Test
    void theCheckApiNeverReadsAProfile() throws IOException {
        // /api/v1/checks and its analysisVersion do not change (ADR-067): nothing under api/check names the profiles
        try (Stream<Path> paths = Files.walk(Path.of("src/main/java/com/thanhdatpb/listingguard/api/check"))) {
            for (Path source : paths.filter(path -> path.toString().endsWith(".java")).toList()) {
                assertThat(Files.readString(source, StandardCharsets.UTF_8)).as(source.toString()).doesNotContain("workspace.profile").doesNotContain("RuleProfile");
            }
        }
    }
}
