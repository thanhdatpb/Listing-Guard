package com.thanhdatpb.listingguard.api.workspace.audit;

import static org.assertj.core.api.Assertions.assertThat;

import com.thanhdatpb.listingguard.image.ocr.ImageText;
import com.thanhdatpb.listingguard.image.ocr.OcrReading;
import com.thanhdatpb.listingguard.trademark.TrademarkCheckInput;
import com.thanhdatpb.listingguard.trademark.TrademarkResult;
import com.thanhdatpb.listingguard.trademark.TrademarkScanner;
import com.thanhdatpb.listingguard.trademark.catalog.CatalogMark;
import com.thanhdatpb.listingguard.trademark.catalog.InMemoryTrademarkCatalog;
import com.thanhdatpb.listingguard.trademark.config.TrademarkRulesetLoader;
import com.thanhdatpb.listingguard.trademark.watchlist.Watchlist;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * ADR-114: a mark printed over several lines, as the lines come back from the reading of a picture (text and boxes), through the same assembly the reading job
 * uses. Every mark is invented. The boxes are those of a design 1000 pixels wide.
 */
class PrintedMarkLinesTest {

    private static final String EIGHT = "Tavro Belmin Oskar Quen Ludo Farrow Minta Hesk";
    private static final int HEIGHT = 80;

    private static OcrReading.Line line(String text, int left, int top) {
        return new OcrReading.Line(text, 0.97, left, top, left + 40 * text.length(), top + HEIGHT);
    }

    private static OcrReading reading(List<OcrReading.Line> lines) {
        return new OcrReading(OcrReading.Status.DONE, "engine-1", lines, false);
    }

    private static List<String> marks(OcrReading reading, boolean columns, String... catalog) {
        List<CatalogMark> marks = new ArrayList<>();
        for (String name : catalog) {
            marks.add(new CatalogMark(name.toLowerCase(Locale.ROOT), name, List.of(25), null, false));
        }
        String text = ImageText.plain(ImageText.assemble(reading, columns).text());
        TrademarkResult result = new TrademarkScanner(TrademarkRulesetLoader.loadClasspath("rulesets/trademark-risk-2026-12e.yaml"),
                new InMemoryTrademarkCatalog("fictional-1", marks)).scanPrinted(new TrademarkCheckInput(null, List.of(), text, null, null, null), Watchlist.EMPTY);
        return result.findings().stream().map(finding -> finding.risk() + " " + finding.evidence().matchedMark()).toList();
    }

    /** The words of a mark of {@code words} words on {@code lines} lines under each other, centred, with a line of other text above and below. */
    private static OcrReading stacked(int words, int lines) {
        List<String> all = List.of(EIGHT.toUpperCase(Locale.ROOT).split(" ")).subList(0, words);
        List<OcrReading.Line> read = new ArrayList<>();
        read.add(line("EST 1987", 340, 40));
        for (int i = 0; i < lines; i++) {
            String text = String.join(" ", all.subList(i * words / lines, (i + 1) * words / lines));
            read.add(line(text, 500 - 20 * text.length(), 200 + i * 120));
        }
        read.add(line("PINE CREEK", 300, 200 + lines * 120 + 60));
        // the engine does not promise an order
        java.util.Collections.reverse(read);
        return reading(read);
    }

    @ParameterizedTest
    @CsvSource({"2,2", "3,3", "4,2", "4,4", "5,3", "5,5", "6,3", "8,4", "8,5"})
    void aMarkOverTwoToFiveLinesIsFoundWhole(int words, int lines) {
        String mark = String.join(" ", List.of(EIGHT.split(" ")).subList(0, words));

        for (boolean columns : new boolean[] {false, true}) {
            assertThat(marks(stacked(words, lines), columns, mark)).as("columns %s", columns).containsExactly("HIGH " + mark);
        }
    }

    /** Two columns at the same heights: line by line across both, the words of one mark are never next to each other. */
    private static OcrReading twoColumns(int leftShift) {
        return reading(List.of(line("GRAND OPENING DAY", 160, 20),
                line("TAVRO", 80, 200 + leftShift), line("RIDGE", 620, 200),
                line("BELMIN", 80, 320 + leftShift), line("TRAIL", 620, 320),
                line("OSKAR", 80, 440 + leftShift), line("LAKES", 620, 440),
                line("QUEN", 80, 560 + leftShift), line("CLUBS", 620, 560)));
    }

    @Test
    void aMarkDownOneOfTwoColumnsIsFoundOnlyWhenColumnsAreReadOneAfterTheOther() {
        for (int shift : new int[] {0, 50}) {
            assertThat(marks(twoColumns(shift), false, "Tavro Belmin Oskar Quen")).as("rows, shift %s", shift).isEmpty();
            assertThat(marks(twoColumns(shift), true, "Tavro Belmin Oskar Quen")).as("columns, shift %s", shift).containsExactly("HIGH Tavro Belmin Oskar Quen");
        }
        assertThat(marks(twoColumns(0), true, "Grand Opening Day")).containsExactly("HIGH Grand Opening Day");
    }

    @Test
    void wordsOfOneLineThatCameBackAsTwoBoxesStayOneLine() {
        // the gap between the boxes is a space, not a column
        OcrReading reading = reading(List.of(line("TAVRO", 200, 100), line("BELMIN", 430, 104), line("OSKAR", 200, 240), line("QUENNE", 430, 236)));

        for (boolean columns : new boolean[] {false, true}) {
            assertThat(marks(reading, columns, "Tavro Belmin")).as("columns %s", columns).containsExactly("HIGH Tavro Belmin");
        }
    }

    @Test
    void withoutTheSettingTheKeptTextIsWhatItWas() {
        assertThat(ImageText.assemble(twoColumns(0)).text()).isEqualTo("GRAND OPENING DAY\nTAVRO\nRIDGE\nBELMIN\nTRAIL\nOSKAR\nLAKES\nQUEN\nCLUBS");
        assertThat(ImageText.assemble(twoColumns(0), true).text()).isEqualTo("GRAND OPENING DAY\nTAVRO\nBELMIN\nOSKAR\nQUEN\nRIDGE\nTRAIL\nLAKES\nCLUBS");
    }

    @Test
    void oneOrdinaryWordOfADesignIsNotUrgent() {
        OcrReading design = reading(List.of(line("LOVE", 300, 100), line("MOM", 320, 220), line("ZORVEX", 260, 340)));

        assertThat(marks(design, false, "Love", "Mom", "Zorvex")).containsExactly("MEDIUM Love", "MEDIUM Mom", "HIGH Zorvex");
        assertThat(marks(design, false, "Love", "Mom", "Love Mom")).containsExactly("HIGH Love Mom");
    }
}
