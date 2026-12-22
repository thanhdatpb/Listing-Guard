package com.thanhdatpb.listingguard.trademark;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.thanhdatpb.listingguard.trademark.catalog.CatalogMark;
import com.thanhdatpb.listingguard.trademark.catalog.InMemoryTrademarkCatalog;
import com.thanhdatpb.listingguard.trademark.config.RuleIds;
import com.thanhdatpb.listingguard.trademark.config.TrademarkRuleset;
import com.thanhdatpb.listingguard.trademark.config.TrademarkRulesetException;
import com.thanhdatpb.listingguard.trademark.config.TrademarkRulesetLoader;
import com.thanhdatpb.listingguard.trademark.scoring.FamousNames;
import com.thanhdatpb.listingguard.trademark.watchlist.Watchlist;
import com.thanhdatpb.listingguard.trademark.watchlist.WatchlistEntry;
import com.thanhdatpb.listingguard.trademark.watchlist.WatchlistSettings;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** The rule {@code famous_name} (ADR-115): names of the lists in the scanner's own jar, found with no catalog at all. */
class FamousNameTest {

    static final String SHIPPED = "rulesets/trademark-risk-2026-12f.yaml";
    static final String BEFORE = PrintedTextTest.SHIPPED;

    private static final TrademarkRuleset RULESET = TrademarkRulesetLoader.loadClasspath(SHIPPED);
    private static final TrademarkScanner SCANNER = TrademarkScanner.withoutCatalog(RULESET);

    private static TrademarkCheckInput title(String title) {
        return TrademarkCheckInput.ofTitle(title);
    }

    private static TrademarkCheckInput listing(String title, String searchTerms) {
        return new TrademarkCheckInput(title, List.of(), List.of(), null, null, null, searchTerms, null);
    }

    private static List<TrademarkFinding> famous(TrademarkResult result) {
        return result.findings().stream().filter(finding -> finding.ruleId().equals(RuleIds.FAMOUS_NAME)).toList();
    }

    private static List<TrademarkFinding> famous(String title) {
        return famous(SCANNER.scan(title(title)));
    }

    private static TrademarkFinding one(String title) {
        List<TrademarkFinding> findings = famous(title);
        assertThat(findings).as(title).hasSize(1);
        return findings.get(0);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            Darth Vader Dad Shirt                  | Darth Vader        | HIGH
            Funny Spiderman Birthday Tee           | Spider-Man         | HIGH
            Spider-Man Birthday Tee                | Spider-Man         | HIGH
            Dallas Cowboys Mom Hoodie              | Dallas Cowboys     | HIGH
            Super Bowl Party Shirt                 | Super Bowl         | HIGH
            Go for the Gold Track Shirt            | Go for the Gold    | MEDIUM
            Vintage Gucci Style Tee                | Gucci              | MEDIUM
            Taylor Swift Tour Shirt                | Taylor Swift       | MEDIUM
            """)
    void aNameOfAListHasTheLevelOfItsGroup(String title, String name, RiskLevel level) {
        TrademarkFinding finding = one(title);

        assertThat(finding.evidence().matchedMark()).isEqualTo(name);
        assertThat(finding.risk()).isEqualTo(level);
    }

    @Test
    void theFindingSaysItComesFromAListAndClaimsNoRegistration() {
        for (String title : List.of("Darth Vader Shirt", "Dallas Cowboys Shirt", "Super Bowl Shirt", "Gucci Shirt", "One Piece Swimsuit")) {
            TrademarkFinding finding = one(title);
            assertThat(finding.message()).contains("danh sách").contains("tên nổi tiếng").contains("không phải kết quả tra cứu đăng ký nhãn hiệu").doesNotContain("{");
            assertThat(finding.suggestion()).contains("không phải kết luận pháp lý").doesNotContain("{");
            assertThat(finding.evidence().sourceIds()).isEmpty();
        }
    }

    @Test
    void aPersonIsNamedAsAPersonAndNotAsATrademark() {
        assertThat(one("Taylor Swift Tour Shirt").message()).contains("tên một người thật nổi tiếng").contains("không phải tên nhãn hiệu").doesNotContain("trùng với nhãn hiệu");
    }

    /** Belle needs a cue: the franchise, the owner, another character of it, or a word that claims an owner next to the name. */
    @ParameterizedTest
    @ValueSource(strings = {"Belle and Cinderella Shirt", "Belle Shirt Disney", "Official Belle Shirt"})
    void aNameThatNeedsACueIsReportedWithIt(String title) {
        assertThat(famous(title)).anySatisfy(finding -> {
            assertThat(finding.evidence().matchedMark()).isEqualTo("Belle");
            assertThat(finding.risk()).isEqualTo(RiskLevel.HIGH);
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"Southern Belle Shirt", "Stay Wild Shirt", "Eagle Mountain Tee", "Giants of the Forest Tee", "Athletic Fit Tee", "Athletics Department Tee",
            "Belle of the Ball Shirt, printed for you by our small family shop and shipped as an official gift"})
    void theSameWordWithoutACueIsNotReported(String title) {
        assertThat(famous(title)).isEmpty();
    }

    @Test
    void theCueMayStandInAnotherFieldOfTheListing() {
        assertThat(famous(SCANNER.scan(listing("Giants Fan Shirt", "football gift for dad")))).anySatisfy(finding -> {
            assertThat(finding.evidence().matchedMark()).isEqualTo("New York Giants");
            assertThat(finding.risk()).isEqualTo(RiskLevel.HIGH);
            assertThat(finding.evidence().field()).isEqualTo("title");
        });
        assertThat(famous(SCANNER.scan(listing("Belle Shirt", "disney princess gift")))).anySatisfy(finding -> assertThat(finding.evidence().matchedMark()).isEqualTo("Belle"));
        assertThat(famous(SCANNER.scan(listing("Athletics Tee", "baseball gift")))).singleElement()
                .satisfies(finding -> assertThat(finding.evidence().matchedMark()).isEqualTo("Athletics"));
    }

    /** "football" does not turn the ordinary singular into a team: "eagle", "athletic fit". */
    @Test
    void anOrdinaryWordCountsOnlyAsTheListWritesIt() {
        assertThat(famous(SCANNER.scan(listing("Eagle Scout Shirt", "football gift")))).isEmpty();
        assertThat(famous(SCANNER.scan(listing("Athletic Fit Tee", "baseball gift")))).isEmpty();
    }

    @Test
    void aPhraseWithAnOrdinarySenseIsToReviewUntilTheFranchiseIsNamed() {
        assertThat(one("One Piece Swimsuit").risk()).isEqualTo(RiskLevel.MEDIUM);
        assertThat(famous("One Piece Luffy Shirt")).allSatisfy(finding -> assertThat(finding.risk()).isEqualTo(RiskLevel.HIGH)).hasSize(2);
    }

    /** One common word, a first name, a place, a holiday or a common phrase of the Wikidata snapshot. */
    @ParameterizedTest
    @ValueSource(strings = {"Apple Pie Baking Shirt", "Target Practice Shirt", "Halloween Party Shirt", "Alice in the Garden Shirt", "Best Big Brother Shirt",
            "Malibu Beach Shirt", "Mother Nature Shirt", "Leonardo Family Reunion Shirt"})
    void anOrdinaryLabelOfTheSnapshotIsNotReported(String title) {
        assertThat(famous(title)).isEmpty();
    }

    @Test
    void anAllowedEventTermIsNotReported() {
        assertThat(famous("Mardi Gras Party Shirt")).isEmpty();
        assertThat(famous("Sweet Sixteen Birthday Shirt")).isEmpty();
    }

    @Test
    void withNoCatalogTheResultStaysIncomplete() {
        TrademarkResult result = SCANNER.scan(title("Plain Cotton Shirt"));

        assertThat(result.findings()).isEmpty();
        assertThat(result.completeness()).isEqualTo(Completeness.INCOMPLETE);
    }

    @Test
    void printedTextIsReadTheSameWay() {
        assertThat(famous(SCANNER.scanPrinted(title("DARTH\nVADER"), Watchlist.EMPTY))).singleElement()
                .satisfies(finding -> assertThat(finding.risk()).isEqualTo(RiskLevel.HIGH));
        assertThat(famous(SCANNER.scanPrinted(title("BARBIE"), Watchlist.EMPTY))).singleElement()
                .satisfies(finding -> assertThat(finding.risk()).isEqualTo(RiskLevel.HIGH));
    }

    private static TrademarkScanner scanner(String... marks) {
        List<CatalogMark> catalog = new ArrayList<>();
        for (String mark : marks) {
            catalog.add(new CatalogMark(mark.toLowerCase(Locale.ROOT), mark, List.of(25), null, false));
        }
        return new TrademarkScanner(RULESET, new InMemoryTrademarkCatalog("fictional-1", catalog));
    }

    @Test
    void whenTheCatalogFindsTheSamePlaceOneFindingIsKeptAndItIsTheHigher() {
        assertThat(scanner("Gucci").scan(title("Gucci Style Tee")).findings()).singleElement().satisfies(finding -> {
            assertThat(finding.ruleId()).isEqualTo(RuleIds.CATALOG_EXACT);
            assertThat(finding.risk()).isEqualTo(RiskLevel.HIGH);
        });
        // at the same level the exact match of the catalog is kept: it has a source
        assertThat(scanner("Darth Vader").scan(title("Darth Vader Tee")).findings()).singleElement()
                .satisfies(finding -> assertThat(finding.ruleId()).isEqualTo(RuleIds.CATALOG_PHRASE));
        // a similar spelling of another mark is only to review
        assertThat(scanner("Darth Vadar").scan(title("Darth Vader Tee")).findings()).singleElement().satisfies(finding -> {
            assertThat(finding.ruleId()).isEqualTo(RuleIds.FAMOUS_NAME);
            assertThat(finding.risk()).isEqualTo(RiskLevel.HIGH);
        });
    }

    @Test
    void aWatchedNameKeepsTheFindingOfTheWatchlist() {
        Watchlist watchlist = new Watchlist(WatchlistSettings.loadClasspath(WatchlistSettings.SHIPPED),
                List.of(new WatchlistEntry("w", "Darth Vader", List.of(), List.of(), null, null)));

        assertThat(SCANNER.scan(title("Darth Vader Tee"), watchlist).findings()).singleElement()
                .satisfies(finding -> assertThat(finding.ruleId()).isEqualTo(RuleIds.WATCHLIST_MATCH));
    }

    @Test
    void anOlderRulesetHasNoSuchRule() {
        TrademarkRuleset before = TrademarkRulesetLoader.loadClasspath(BEFORE);

        assertThat(before.famousName()).isNull();
        assertThat(TrademarkScanner.withoutCatalog(before).scan(title("Darth Vader Gucci Dallas Cowboys")).findings()).isEmpty();
    }

    /** 12f is 12e plus the rule: with it taken out, every text gives the same findings. */
    @Test
    void theOtherRulesAreThoseOfTheVersionBefore() {
        List<CatalogMark> marks = List.of(new CatalogMark("zorvex", "Zorvex", List.of(25), null, false), new CatalogMark("love", "Love", List.of(25), null, false));
        TrademarkScanner now = new TrademarkScanner(RULESET, new InMemoryTrademarkCatalog("fictional-1", marks));
        TrademarkScanner before = new TrademarkScanner(TrademarkRulesetLoader.loadClasspath(BEFORE), new InMemoryTrademarkCatalog("fictional-1", marks));

        for (String text : List.of("Zorvex Tee", "Zorvx Tee", "I Love My Dog", "Texas Football Tee", "Black and White Tee")) {
            assertThat(now.scan(title(text)).findings()).as(text).isEqualTo(before.scan(title(text)).findings());
            assertThat(now.scanPrinted(title(text), Watchlist.EMPTY).findings()).as(text).isEqualTo(before.scanPrinted(title(text), Watchlist.EMPTY).findings());
        }
    }

    private static String yaml() {
        try (InputStream in = FamousNameTest.class.getResourceAsStream("/" + SHIPPED)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8).replace("\r\n", "\n");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Test
    void aRulesetNamesTheExactListsItWasWrittenFor() {
        String characters = FamousNames.sha256("characters.v1.json");
        assertThat(yaml()).contains(characters);

        assertThatThrownBy(() -> TrademarkRulesetLoader.parse(yaml().replace(characters, "0".repeat(64))))
                .isInstanceOf(TrademarkRulesetException.class).hasMessageContaining("characters.v1.json");
    }

    @Test
    void anUnknownKeyOrGroupIsRefused() {
        assertThatThrownBy(() -> TrademarkRulesetLoader.parse(yaml().replace("    owner_cue_words: 4\n", "    owner_cue_words: 4\n    more: 1\n")))
                .isInstanceOf(TrademarkRulesetException.class);
        assertThatThrownBy(() -> TrademarkRulesetLoader.parse(yaml().replace("      team_nickname:\n", "      nickname:\n")))
                .isInstanceOf(TrademarkRulesetException.class);
    }

    @Test
    void theHighestLevelOfTheRuleIsKnownToAProfile() {
        assertThat(RULESET.riskOf(RuleIds.FAMOUS_NAME)).isEqualTo(RiskLevel.HIGH);
        assertThat(RuleIds.OPTIONAL).containsExactly(RuleIds.FAMOUS_NAME);
        assertThat(RuleIds.ALL).doesNotContain(RuleIds.FAMOUS_NAME);
    }
}
