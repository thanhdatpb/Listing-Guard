package com.thanhdatpb.listingguard.api.console;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * The golden pages of the classic console are taken on one day and compared on any later one, so after {@link ConsoleClassicGoldenBase#sameWeek}
 * they must hold no day and no week: one that is left fails the comparison later, sometimes only when the next ISO week starts. This runs
 * without a database or Spring, so it fails on the day a golden file or the replacement changes, not weeks after.
 */
class ConsoleClassicGoldenDatesTest {

    /** The ways the console writes a day or a week: 2026-11-28, 2026-W48, 28/11/2026, 28/11 as the text of an element, Nov 28, 2026. */
    private static final Pattern DATE = Pattern.compile(
            "\\d{4}-\\d{2}-\\d{2}|\\d{4}-W\\d{2}|\\d{2}/\\d{2}/\\d{4}|>\\d{2}/\\d{2}<|\\b(?:Jan|Feb|Mar|Apr|May|Jun|Jul|Aug|Sep|Oct|Nov|Dec) \\d{1,2}, \\d{4}");

    @Test
    void noGoldenPageKeepsADayOrAWeekAfterTheReplacement() throws IOException {
        List<Path> pages;
        try (Stream<Path> files = Files.list(Path.of("src/test/resources/console-classic"))) {
            pages = files.sorted().toList();
        }
        assertThat(pages).isNotEmpty();
        for (Path page : pages) {
            String replaced = ConsoleClassicGoldenBase.sameWeek(Files.readString(page, StandardCharsets.UTF_8));
            assertThat(DATE.matcher(replaced).results().map(MatchResult::group).toList()).as(page.getFileName().toString()).isEmpty();
        }
    }

    @Test
    void theWeeksOfTheChartAreReplacedAndItsNumbersAreKept() {
        String chart = """
                <text class="lg-chart__label" text-anchor="end" x="38" y="16">2</text>
                <text class="lg-chart__value" text-anchor="middle" x="607" y="182">7</text>
                <text class="lg-chart__label" text-anchor="middle" x="607" y="206">%s</text>
                <th scope="row">%s</th><td>3</td><td>1</td>
                """;
        // the last week of the ISO year 2026, which has 53, and the first of 2027
        String earlier = ConsoleClassicGoldenBase.sameWeek(chart.formatted("28/12", "2026-W53"));
        String later = ConsoleClassicGoldenBase.sameWeek(chart.formatted("04/01", "2027-W01"));

        assertThat(later).isEqualTo(earlier)
                .contains("y=\"16\">2</text>", "y=\"182\">7</text>", "<td>3</td><td>1</td>");
    }
}
