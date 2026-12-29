package com.thanhdatpb.listingguard.api.workspace.audit;

import static org.assertj.core.api.Assertions.assertThat;

import com.thanhdatpb.listingguard.trademark.config.TrademarkRuleset;
import com.thanhdatpb.listingguard.trademark.config.TrademarkRulesetLoader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class ShadowCandidatesTest {
    private static final AuditStore.Pictures NO_PICTURES = new AuditStore.Pictures(null, List.of());
    private final TrademarkRuleset ruleset = ruleset();
    private final ShadowCandidates hints = new ShadowCandidates(ruleset, false, List.of(
            new ShadowCandidates.Event("a", "90000001", "zelphira", "quartz loom"),
            new ShadowCandidates.Event("b", "90000002", "legacy name", null)));

    @Test
    void selectsBothSidesAndContinuesThroughPhrasesJoinedWordsAndTypos() {
        for (String title : List.of("Quartz Loom case", "QuartzLoom case", "quatrz loom", "zel phira", "legacy name")) {
            assertThat(select(hints, title, null, NO_PICTURES).selected()).as(title).isTrue();
        }
        assertThat(select(hints, "ivory mug", null, NO_PICTURES).selected()).isFalse();
        assertThat(select(hints, "xz", "Quartz Loom", NO_PICTURES).selected()).isTrue();
    }

    @Test
    void unreadPicturesWidenTheSetAndNeverBecomeNegativeEvidence() {
        var unread = new AuditStore.Pictures(null, List.of(new AuditStore.Picture(UUID.randomUUID(), "FAILED", null)));
        assertThat(select(hints, "ivory mug", null, unread).reason()).isEqualTo(ShadowCandidates.Reason.UNREAD_OCR);
        var read = new AuditStore.Pictures("fixture", List.of(new AuditStore.Picture(UUID.randomUUID(), "DONE", "quartz loom")));
        assertThat(select(hints, "ivory mug", null, read).reason()).isEqualTo(ShadowCandidates.Reason.OCR_RESTORATION);
    }

    @Test
    void oversizedEventSetsFallBackToTheWholeScope() {
        var events = IntStream.rangeClosed(0, ShadowCandidates.MAX_EVENTS)
                .mapToObj(i -> new ShadowCandidates.Event(Integer.toString(i), Integer.toString(i), "spectrum", "light")).toList();
        var oversize = new ShadowCandidates(ruleset, false, events);
        assertThat(select(oversize, "unrelated", null, NO_PICTURES).reason())
                .isEqualTo(ShadowCandidates.Reason.EVENT_LIMIT_FULL_SCOPE);
    }
    @Test
    void paddedPostgresShortlistCanAdmitAFuzzyFormWithNoInternalTrigramInCommon() {
        var changed = new ShadowCandidates(ruleset, false, List.of(
                new ShadowCandidates.Event("fuzzy", "90000007", null, "luvex"),
                new ShadowCandidates.Event("unrelated", "90000003", null, "talvorn")));
        assertThat(select(changed, "Lunex mug", null, NO_PICTURES).reason()).isEqualTo(ShadowCandidates.Reason.FUZZY);
        assertThat(select(changed, "Lunis orchard patch", null, NO_PICTURES).selected()).isFalse();
        assertThat(select(changed, "Ivory bowl", null, NO_PICTURES).selected()).isFalse();
    }

    @Test
    void unreviewedScorerConfigurationKeepsFullScope() {
        var unreviewed = new ShadowCandidates(ruleset, true, List.of());
        assertThat(select(unreviewed, "unrelated", null, NO_PICTURES).reason())
                .isEqualTo(ShadowCandidates.Reason.UNREVIEWED_SCANNER_FULL_SCOPE);
    }

    @Test
    void longExactNarrowingRequiresOptInAndExactRulesetWithNoScorer() throws IOException {
        try (var contents = ShadowCandidatesTest.class.getResourceAsStream("/rulesets/trademark-risk-2026-12n.yaml")) {
            String yaml = new String(contents.readAllBytes(), StandardCharsets.UTF_8);
            var candidate = TrademarkRulesetLoader.parse(yaml);
            var modified = TrademarkRulesetLoader.parse(yaml + "\n# same version, different fingerprint\n");
            assertThat(modified.version()).isEqualTo(candidate.version());
            assertThat(modified.contentHash()).isNotEqualTo(candidate.contentHash());
            var events = List.of(new ShadowCandidates.Event("add", "90000001", null, "marveil torsic velmin pralix"));
            var certified = new ShadowCandidates(candidate, false, events, true);
            assertThat(certified.scopeFallback()).isNull();
            assertThat(select(certified, "Marveil Torsic Velmin Pralix", null, NO_PICTURES).reason())
                    .isEqualTo(ShadowCandidates.Reason.COMPACT);
            assertThat(List.of(new ShadowCandidates(candidate, false, List.of()),
                    new ShadowCandidates(candidate, true, List.of(), true),
                    new ShadowCandidates(modified, false, List.of(), true)))
                    .extracting(ShadowCandidates::scopeFallback)
                    .containsOnly(ShadowCandidates.Reason.UNREVIEWED_SCANNER_FULL_SCOPE.name());
        }
    }

    private static ShadowCandidates.Selection select(ShadowCandidates selector, String title, String design, AuditStore.Pictures pictures) {
        return selector.select(List.of(new ShadowCandidates.Field("title", title)), design, pictures, false);
    }

    private static TrademarkRuleset ruleset() {
        try (var contents = ShadowCandidatesTest.class.getResourceAsStream("/rulesets/trademark-risk-2026-11b.yaml")) {
            return TrademarkRulesetLoader.parse(new String(contents.readAllBytes(), StandardCharsets.UTF_8));
        } catch (IOException failure) {
            throw new IllegalStateException(failure);
        }
    }
}
