package com.thanhdatpb.listingguard.trademark;

import static org.assertj.core.api.Assertions.assertThat;

import com.thanhdatpb.listingguard.trademark.normalize.TextNormalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/**
 * AI-DATA01: what a reviewer needs of the open labelled sets beyond the IDs and counts that GoldenHarnessTest checks. The must-catch set copies golden
 * rows and says the same of them, and a "Cần sửa ngay" label names a mark that the listing writes, so that it can be adjudicated from the row alone.
 * The sets are public and synthetic.
 */
class GoldenSetsIntegrityTest {

    private static final String MUST_CATCH = "must-catch.jsonl";

    private final TextNormalizer normalizer = new TextNormalizer(TestRulesets.shipped().normalization());

    private static List<GoldenSets.Row> golden() {
        return GoldenSets.OPEN.stream().filter(file -> !file.equals(MUST_CATCH)).flatMap(file -> GoldenSets.read(file).stream()).toList();
    }

    @Test
    void theMustCatchSetCopiesGoldenRowsAsTheyAre() {
        Map<String, GoldenSets.Row> byId = golden().stream().collect(Collectors.toMap(GoldenSets.Row::id, row -> row));
        for (GoldenSets.Row row : GoldenSets.read(MUST_CATCH)) {
            GoldenSets.Row source = byId.get(row.id());
            assertThat(source).as(row.id()).isNotNull();
            assertThat(List.of(row.listing(), row.imageText(), row.expected(), row.markText())).as(row.id())
                    .isEqualTo(List.of(source.listing(), source.imageText(), source.expected(), source.markText()));
        }
    }

    @Test
    void aFixNowLabelNamesAMarkThatTheListingWrites() {
        var unwritten = new ArrayList<String>();
        for (GoldenSets.Row row : golden()) {
            if (!row.expected().equals(GoldenSets.NOW)) {
                continue;
            }
            String mark = words(row.markText());
            List<String> texts = new ArrayList<>(row.texts());
            texts.add(row.imageText());
            if (mark.isBlank() || texts.stream().noneMatch(text -> words(text).contains(mark))) {
                unwritten.add(row.id() + " " + row.markText());
            }
        }
        assertThat(unwritten).isEmpty();
    }

    /** The words of a text as the scanner reads them, with a space around each, so that a mark matches whole words only. */
    private String words(String text) {
        List<String> tokens = normalizer.tokenTexts(text);
        return tokens.isEmpty() ? "" : " " + String.join(" ", tokens) + " ";
    }
}
