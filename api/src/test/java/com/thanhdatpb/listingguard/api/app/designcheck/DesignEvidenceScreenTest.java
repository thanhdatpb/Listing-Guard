package com.thanhdatpb.listingguard.api.app.designcheck;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.thanhdatpb.listingguard.api.app.designcheck.DesignEvidenceView.ReadLine;
import com.thanhdatpb.listingguard.api.workspace.designcheck.DesignChecks.Check;
import com.thanhdatpb.listingguard.api.workspace.designcheck.DesignChecks.Version;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** What the design evidence (AI-MM02) says was analysed, over the versioned made-up cases of {@code eval/multimodal/v2}. */
class DesignEvidenceScreenTest {

    private static final Path CASES = Path.of("..", "eval", "multimodal", "v2", "cases.json");

    @Test
    void everyCaseNamesWhatWasNotAnalysed() throws IOException {
        for (JsonNode row : cases("evidence")) {
            String visual = row.path("visual").asText();
            Check check = check(row);
            List<String> gaps = DesignEvidenceScreen.gaps(check, row.path("current").asBoolean(true), visual, row.path("logos").asBoolean(false));
            String name = row.path("name").asText();
            assertThat(gaps).as(name).containsExactlyElementsOf(texts(row.path("gaps")));
            assertThat(DesignEvidenceScreen.state(check, gaps, visual)).as(name).isEqualTo(row.path("state").asText());
        }
    }

    @Test
    void aLineReadSeveralTimesIsOneObservation() throws IOException {
        for (JsonNode row : cases("lines")) {
            List<ReadLine> lines = DesignEvidenceScreen.lines(text(row, "kept"), text(row, "boxes"));
            List<String> found = lines.stream().map(line -> line.text() + "|" + line.unsure() + "|" + line.times() + "|" + line.regions().size()).toList();
            List<String> expected = new ArrayList<>();
            row.path("expected").forEach(line -> expected.add(line.path("text").asText() + "|" + line.path("unsure").asBoolean() + "|"
                    + line.path("times").asInt() + "|" + line.path("regions").asInt()));
            assertThat(found).as(row.path("name").asText()).isEqualTo(expected);
        }
    }

    private static Check check(JsonNode row) {
        boolean newest = row.path("newest").asBoolean(true);
        return new Check(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), "made up", null, "image/png", 1, 1, 1, "0",
                text(row, "status"), null, text(row, "kept"), null, text(row, "typed"), List.of(), List.of(), null, row.path("trademarkRan").asBoolean(true), false,
                new Version(UUID.randomUUID(), 1, newest), null, null, null, null);
    }

    private static JsonNode cases(String part) throws IOException {
        JsonNode cases = new ObjectMapper().readTree(CASES.toFile()).path(part);
        assertThat(cases.size()).as(part).isPositive();
        return cases;
    }

    private static String text(JsonNode row, String member) {
        return row.path(member).isTextual() ? row.path(member).asText() : null;
    }

    private static List<String> texts(JsonNode array) {
        List<String> texts = new ArrayList<>();
        array.forEach(value -> texts.add(value.asText()));
        return texts;
    }
}
