package com.thanhdatpb.listingguard.trademark;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.thanhdatpb.listingguard.trademark.catalog.CatalogMark;
import com.thanhdatpb.listingguard.trademark.catalog.InMemoryTrademarkCatalog;
import com.thanhdatpb.listingguard.trademark.config.PrintedText;
import com.thanhdatpb.listingguard.trademark.config.TrademarkRuleset;
import com.thanhdatpb.listingguard.trademark.config.TrademarkRulesetException;
import com.thanhdatpb.listingguard.trademark.config.TrademarkRulesetLoader;
import com.thanhdatpb.listingguard.trademark.watchlist.Watchlist;
import com.thanhdatpb.listingguard.trademark.watchlist.WatchlistEntry;
import com.thanhdatpb.listingguard.trademark.watchlist.WatchlistSettings;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * The section {@code printed_text} (ADR-114): one ordinary English word printed on a product is "Nên xem", not "Cần sửa ngay". The catalog holds ordinary words
 * as marks, as a register of a million marks does; the other names are invented or already on a list of the scanner.
 */
class PrintedTextTest {

    static final String SHIPPED = "rulesets/trademark-risk-2026-12e.yaml";
    static final String BEFORE = "rulesets/trademark-risk-2026-12c.yaml";

    private static final List<CatalogMark> MARKS = List.of(mark("Love"), mark("Mom"), mark("Beer"), mark("My"), mark("LA"), mark("Meadow"),
            mark("Zorvex"), mark("Love Mom"), mark("Barbie"), mark("Apple"), mark("Puma"), mark("Quillan Tarn Ever Bright"));

    private final TrademarkRuleset ruleset = TrademarkRulesetLoader.loadClasspath(SHIPPED);
    private final TrademarkScanner scanner = scanner(ruleset);

    private static CatalogMark mark(String name) {
        return new CatalogMark(name.toLowerCase(java.util.Locale.ROOT), name, List.of(25), null, false);
    }

    private static TrademarkScanner scanner(TrademarkRuleset ruleset) {
        return new TrademarkScanner(ruleset, new InMemoryTrademarkCatalog("fictional-1", MARKS));
    }

    private static TrademarkCheckInput text(String text) {
        return TrademarkCheckInput.ofTitle(text);
    }

    private TrademarkFinding printed(String text) {
        List<TrademarkFinding> findings = scanner.scanPrinted(text(text), Watchlist.EMPTY).findings();
        assertThat(findings).hasSize(1);
        return findings.get(0);
    }

    @ParameterizedTest
    @ValueSource(strings = {"LOVE", "mom", "Beer", "MY", "Meadow"})
    void oneOrdinaryWordIsNotUrgentAndSaysWhy(String word) {
        TrademarkFinding finding = printed(word);

        assertThat(finding.risk()).isEqualTo(RiskLevel.MEDIUM);
        assertThat(finding.evidence().riskAdjustments()).singleElement().satisfies(adjustment -> {
            assertThat(adjustment.reason()).isEqualTo(AdjustmentReason.COMMON_WORD);
            assertThat(adjustment.from()).isEqualTo(RiskLevel.HIGH);
            assertThat(adjustment.to()).isEqualTo(RiskLevel.MEDIUM);
        });
        assertThat(finding.message()).contains("từ tiếng Anh thông thường").contains("Nên xem").contains("Cần sửa ngay").doesNotContain("{");
    }

    @Test
    void theSameWordInAListingFieldKeepsItsLevel() {
        assertThat(scanner.scan(text("LOVE")).findings()).singleElement()
                .satisfies(finding -> assertThat(finding.risk()).isEqualTo(RiskLevel.HIGH));
    }

    /** An invented name, a name of the noise list's protected words, one of famous-marks.v1.txt, one of this section, and a short form that no list calls a word. */
    @ParameterizedTest
    @ValueSource(strings = {"ZORVEX", "APPLE", "PUMA", "BARBIE", "LA"})
    void aNameKeepsItsLevel(String name) {
        TrademarkFinding finding = printed(name);

        assertThat(finding.risk()).isEqualTo(RiskLevel.HIGH);
        assertThat(finding.evidence().riskAdjustments()).isEmpty();
    }

    @Test
    void aPhraseOfTwoWordsKeepsItsLevelAndWinsOverTheWordsInIt() {
        TrademarkFinding finding = printed("LOVE\nMOM");

        assertThat(finding.risk()).isEqualTo(RiskLevel.HIGH);
        assertThat(finding.evidence().matchedMark()).isEqualTo("Love Mom");
    }

    @Test
    void aWatchedWordKeepsItsLevel() {
        Watchlist watchlist = new Watchlist(WatchlistSettings.loadClasspath(WatchlistSettings.SHIPPED),
                List.of(new WatchlistEntry("w", "Meadow", List.of(), List.of(), null, null)));

        assertThat(scanner.scanPrinted(text("MEADOW"), watchlist).findings()).singleElement()
                .satisfies(finding -> assertThat(finding.risk()).isEqualTo(RiskLevel.HIGH));
    }

    @Test
    void aRulesetWithoutTheSectionScansPrintedTextLikeAnyText() {
        for (String older : List.of(BEFORE, NoiseReductionTest.SHIPPED, TestRulesets.SHIPPED)) {
            TrademarkRuleset before = TrademarkRulesetLoader.loadClasspath(older);
            assertThat(before.printed().declared()).isFalse();
            TrademarkScanner old = scanner(before);
            for (String text : List.of("LOVE", "LOVE\nMOM", "my meadow", "ZORVEX beer")) {
                assertThat(old.scanPrinted(text(text), Watchlist.EMPTY)).isEqualTo(old.scan(text(text)));
            }
        }
    }

    @Test
    void printedTextNamesNoProduct() {
        TrademarkCheckInput input = new TrademarkCheckInput("LOVE", List.of(), List.of(), null, null, null, null, null, "apparel");

        assertThatThrownBy(() -> scanner.scanPrinted(input, Watchlist.EMPTY)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void noNameOfTheListsIsOrdinary() {
        PrintedText printed = ruleset.printed();
        assertThat(lines("matching/famous-marks.v1.txt")).isNotEmpty().noneMatch(printed::isOrdinary);
        assertThat(printed.protectedWords()).isNotEmpty().noneMatch(printed::isOrdinary);
        assertThat(printed.isOrdinary("d")).isFalse();
        assertThat(printed.isOrdinary("fa")).isFalse();
        assertThat(printed.isOrdinary("yall")).as("slang is not on the list of ordinary English words").isFalse();
    }

    @Test
    void theSectionNamesTheListThisBuildHolds() {
        String text = TestRulesets.text(SHIPPED);
        assertThatThrownBy(() -> TrademarkRulesetLoader.parse(text.replace("word_list: common-words-sco-s60-v1", "word_list: another-list")))
                .isInstanceOf(TrademarkRulesetException.class).hasMessageContaining("word_list");
        assertThatThrownBy(() -> TrademarkRulesetLoader.parse(text.replaceFirst("word_list_sha256: 0d2b", "word_list_sha256: 0d2c")))
                .isInstanceOf(TrademarkRulesetException.class).hasMessageContaining("this build holds");
        assertThatThrownBy(() -> TrademarkRulesetLoader.parse(text.replace("  short_words:\n", "  short_words:\n    - love\n")))
                .isInstanceOf(TrademarkRulesetException.class).hasMessageContaining("min_letters");
        assertThatThrownBy(() -> TrademarkRulesetLoader.parse(text.replace("  min_letters: 3\n", "  min_letters: 3\n  extra: 1\n")))
                .isInstanceOf(TrademarkRulesetException.class).hasMessageContaining("extra");
    }

    private static Set<String> lines(String resource) {
        try (InputStream in = PrintedTextTest.class.getResourceAsStream("/" + resource)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8).lines().map(String::strip)
                    .filter(line -> !line.isEmpty() && !line.startsWith("#")).collect(java.util.stream.Collectors.toSet());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
