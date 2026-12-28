package com.thanhdatpb.listingguard.api.workspace.audit;

import static org.assertj.core.api.Assertions.assertThat;

import com.thanhdatpb.listingguard.trademark.normalize.NormalizationSettings;
import com.thanhdatpb.listingguard.trademark.normalize.TextNormalizer;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class ShadowCandidatesTest {
    private static final AuditStore.Pictures NO_PICTURES = new AuditStore.Pictures(null, List.of());
    private final TextNormalizer normalizer = new TextNormalizer(new NormalizationSettings(Map.of(), Map.of(), Map.of(), 1, Set.of()));
    private final ShadowCandidates hints = new ShadowCandidates(normalizer, List.of(
            new ShadowCandidates.Event("a", "90000001", "zelphira", "quartz loom"),
            new ShadowCandidates.Event("b", "90000002", "legacy name", null)));

    @Test
    void selectsBothSidesAndContinuesThroughPhrasesJoinedWordsAndTypos() {
        for (String title : List.of("Quartz Loom case", "QuartzLoom case", "quatrz loom", "zel phira", "legacy name")) {
            assertThat(hints.selects(List.of(title), null, NO_PICTURES)).as(title).isTrue();
        }
        assertThat(hints.selects(List.of("ivory mug"), null, NO_PICTURES)).isFalse();
        assertThat(hints.selects(List.of("xz"), "Quartz Loom", NO_PICTURES)).isTrue();
    }

    @Test
    void unreadPicturesWidenTheSetAndNeverBecomeNegativeEvidence() {
        var unread = new AuditStore.Pictures(null, List.of(new AuditStore.Picture(UUID.randomUUID(), "FAILED", null)));
        assertThat(hints.selects(List.of("ivory mug"), null, unread)).isTrue();
        var read = new AuditStore.Pictures("fixture", List.of(new AuditStore.Picture(UUID.randomUUID(), "DONE", "quartz loom")));
        assertThat(hints.selects(List.of("ivory mug"), null, read)).isTrue();
    }

    @Test
    void oversizedEventSetsFallBackToTheWholeScope() {
        var events = IntStream.rangeClosed(0, ShadowCandidates.MAX_EVENTS)
                .mapToObj(i -> new ShadowCandidates.Event(Integer.toString(i), Integer.toString(i), "spectrum", "light")).toList();
        var oversize = new ShadowCandidates(normalizer, events);
        assertThat(oversize.widened()).isTrue();
        assertThat(oversize.selects(List.of("unrelated"), null, NO_PICTURES)).isTrue();
    }
}
