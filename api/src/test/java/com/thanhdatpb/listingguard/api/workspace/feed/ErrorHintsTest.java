package com.thanhdatpb.listingguard.api.workspace.feed;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ErrorHintsTest {

    private static final UUID PROJECT = UUID.randomUUID();

    private static ErrorHints.Hint hint(UUID project, String code, String contains, String text, int day) {
        return new ErrorHints.Hint(day, project, ErrorHints.Scope.FLAT_FILE_REPORT, code, contains, text, null, Instant.ofEpochSecond(day * 86400L));
    }

    @Test
    void theHintOfTheProjectThenTheNarrowerThenTheNewerWins() {
        List<ErrorHints.Hint> hints = List.of(hint(null, "E-1", null, "client", 5), hint(null, "E-1", "Image", "client image", 1),
                hint(PROJECT, "E-1", null, "project", 2), hint(PROJECT, "E-1", null, "project newer", 3), hint(UUID.randomUUID(), "E-1", null, "other", 9));

        assertThat(ErrorHints.pick(hints, PROJECT, "e-1", "no words")).isEqualTo("project newer");
        assertThat(ErrorHints.pick(hints, null, "E-1", "The IMAGE is too small")).isEqualTo("client image");
        assertThat(ErrorHints.pick(hints, null, "E-1", "something else")).isEqualTo("client");
        assertThat(ErrorHints.pick(hints, PROJECT, "E-2", "x")).isNull();
        assertThat(ErrorHints.pick(hints, PROJECT, null, "x")).isNull();
    }
}
