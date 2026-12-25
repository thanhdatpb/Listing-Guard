package com.thanhdatpb.listingguard.trademark;

import static org.assertj.core.api.Assertions.assertThat;

import com.thanhdatpb.listingguard.trademark.catalog.CatalogMark;
import com.thanhdatpb.listingguard.trademark.catalog.InMemoryTrademarkCatalog;
import com.thanhdatpb.listingguard.trademark.catalog.TrademarkCatalog;
import com.thanhdatpb.listingguard.trademark.config.TrademarkRuleset;
import com.thanhdatpb.listingguard.trademark.config.TrademarkRulesetLoader;
import com.thanhdatpb.listingguard.trademark.watchlist.Watchlist;
import com.thanhdatpb.listingguard.trademark.watchlist.WatchlistEntry;
import com.thanhdatpb.listingguard.trademark.watchlist.WatchlistSettings;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * ADR-134: the classes of a listing from its category, the product noun of its title and the printed text; words many marks of a catalog hold; and a name of the
 * list of characters that is mostly ordinary English. The invented marks stand for brands.
 */
class ClassesAndCatalogWordsTest {

    private static final String SHIPPED = "rulesets/trademark-risk-2026-12j.yaml";
    private static final String BEFORE = "rulesets/trademark-risk-2026-12i.yaml";
    private static final ListingClasses APPAREL = new ListingClasses(List.of(25), ListingClasses.Source.PRODUCT_TYPE);

    private final TrademarkRuleset ruleset = TrademarkRulesetLoader.loadClasspath(SHIPPED);
    private final TrademarkRuleset before = TrademarkRulesetLoader.loadClasspath(BEFORE);

    private static CatalogMark mark(String name, Integer... classes) {
        return new CatalogMark(name, name.toUpperCase(Locale.ROOT), classes.length == 0 ? List.of(25) : List.of(classes), null, false);
    }

    /** The marks, and for each word of {@code common} as many marks of two words as it says. */
    private static TrademarkScanner scanner(TrademarkRuleset ruleset, List<CatalogMark> marks, Map<String, Integer> common) {
        List<CatalogMark> all = new ArrayList<>(marks);
        common.forEach((word, count) -> {
            for (int i = 0; i < count; i++) {
                all.add(mark(word + " qz" + i, 30));
            }
        });
        return new TrademarkScanner(ruleset, new InMemoryTrademarkCatalog("fictional-1", all));
    }

    private static TrademarkFinding only(TrademarkResult result) {
        assertThat(result.findings()).as("%s", result.findings()).hasSize(1);
        return result.findings().get(0);
    }

    private static ListingClasses classes(TrademarkRuleset ruleset, String marketplace, String productType, String category, String title, Set<Integer> project) {
        return ListingClasses.resolve(ruleset.noise(), marketplace, new ListingClasses.Product(productType, category, title), project).orElse(null);
    }

    // ------------------------------------------------------------------ classes

    @ParameterizedTest
    @CsvSource(delimiter = ';', value = {
            "Clothing > Gender-Neutral Adult Clothing > Tops & Tees > T-shirts; 25",
            "Unisex Kids' Clothing; 25",
            "Home & Living > Kitchen & Dining > Drink & Barware > Mugs; 21",
            "Home & Living / Home Decor / Wall Decor; 16,20",
            "Toys & Games > Toys > Stuffed Animals & Plushies; 28",
            "Accessories > Hats & Caps > Baseball Caps; 25",
            "Sweatshirt; 25"})
    void theCategoryOfAnEtsyListingGivesItsClassesByItsPathAndItsLastWord(String category, String expected) {
        ListingClasses found = classes(ruleset, "ETSY", null, category, "Zorvex", Set.of(9));

        assertThat(found.source()).isEqualTo(ListingClasses.Source.CATEGORY);
        assertThat(found.fingerprintValue()).isEqualTo(expected);
        assertThat(classes(before, "ETSY", null, category, "Zorvex", Set.of())).isNull();
    }

    @Test
    void theTitleNamesTheProductOnlyWhenNothingElseDoesAndItNamesOneKind() {
        ListingClasses mug = classes(ruleset, "AMAZON", null, null, "Funny Cat Coffee Mug", Set.of());
        assertThat(mug.source()).isEqualTo(ListingClasses.Source.TITLE_NOUN);
        assertThat(mug.classes()).containsExactly(21);
        assertThat(classes(ruleset, "ETSY", null, "Craft Supplies & Tools", "Dog Sweatshirts and Hoodie", Set.of()).classes()).containsExactly(25);
        assertThat(classes(ruleset, "AMAZON", null, null, "Cat Mug and Tee", Set.of())).isNull();
        assertThat(classes(ruleset, "AMAZON", null, null, "Cat Keychain Shirt", Set.of())).isNull();
        assertThat(classes(ruleset, "AMAZON", null, null, "Cat Keychain", Set.of())).isNull();
        assertThat(classes(ruleset, "AMAZON", null, null, "Zorvex", Set.of())).isNull();
        assertThat(classes(ruleset, "AMAZON", null, null, "Cat Mug", Set.of(16)).source()).isEqualTo(ListingClasses.Source.PROJECT_DEFAULT);
        assertThat(classes(ruleset, "ETSY", null, "Mugs", "Cat Shirt", Set.of(16)).source()).isEqualTo(ListingClasses.Source.CATEGORY);
        assertThat(classes(before, "AMAZON", null, null, "Funny Cat Coffee Mug", Set.of())).isNull();
    }

    @ParameterizedTest
    @CsvSource({"HOODIE,25", "tumbler,21", "ORNAMENT,28", "TOTE_BAG,18", "STICKER,16", "DOORMAT,27", "GARDEN_FLAG,24", "PHONE_CASE,9", "BABY_BODYSUIT,25"})
    void theAmazonTableHoldsTheGoodsOfPrintOnDemand(String productType, int expected) {
        ListingClasses found = classes(ruleset, "AMAZON", productType, null, "Zorvex", Set.of());

        assertThat(found.source()).isEqualTo(ListingClasses.Source.PRODUCT_TYPE);
        assertThat(found.classes()).containsExactly(expected);
    }

    @Test
    void theNoteSaysWhereTheClassesCameFrom() {
        TrademarkScanner scanner = scanner(ruleset, List.of(mark("zorvex", 30)), Map.of());

        Map.of(ListingClasses.Source.CATEGORY, "theo category của listing", ListingClasses.Source.TITLE_NOUN, "theo tên sản phẩm trong title",
                ListingClasses.Source.CHOSEN, "theo sản phẩm đã chọn").forEach((source, sentence) -> {
            TrademarkFinding finding = only(scanner.scan(TrademarkCheckInput.ofTitle("zorvex"), Watchlist.EMPTY, new ListingClasses(List.of(25), source)));
            assertThat(finding.risk()).isEqualTo(RiskLevel.MEDIUM);
            assertThat(finding.message()).contains(sentence).doesNotContain("{");
        });
    }

    @Test
    void thePrintedTextTakesTheClassesOnlyWithARulesetThatSaysSo() {
        List<CatalogMark> marks = List.of(mark("land of the free", 20));
        TrademarkCheckInput printed = TrademarkCheckInput.ofTitle("land of the free");

        assertThat(only(scanner(ruleset, marks, Map.of()).scanPrinted(printed, Watchlist.EMPTY, APPAREL, List.of())).risk()).isEqualTo(RiskLevel.LOW);
        assertThat(only(scanner(ruleset, marks, Map.of()).scanPrinted(printed, Watchlist.EMPTY)).risk()).isEqualTo(RiskLevel.HIGH);
        assertThat(only(scanner(before, marks, Map.of()).scanPrinted(printed, Watchlist.EMPTY, APPAREL, List.of())).risk()).isEqualTo(RiskLevel.HIGH);
    }

    // ------------------------------------------------------------------ words of the catalog

    private static TrademarkFinding pickleball(TrademarkScanner scanner, Watchlist watchlist) {
        return only(scanner.scan(TrademarkCheckInput.ofTitle("zzz pickleball"), watchlist, APPAREL));
    }

    @Test
    void aWordInFortyMarksOfSeveralWordsIsOrdinaryAndSaysWhy() {
        TrademarkFinding common = pickleball(scanner(ruleset, List.of(mark("pickleball")), Map.of("pickleball", 40)), Watchlist.EMPTY);
        assertThat(common.risk()).isEqualTo(RiskLevel.LOW);
        assertThat(common.evidence().riskAdjustments()).extracting(RiskAdjustment::reason).containsExactly(AdjustmentReason.ORDINARY_WORD);
        assertThat(common.message()).contains("ít nhất 40 nhãn hiệu").doesNotContain("{");

        assertThat(pickleball(scanner(ruleset, List.of(mark("pickleball")), Map.of("pickleball", 39)), Watchlist.EMPTY).risk()).isEqualTo(RiskLevel.HIGH);
        assertThat(pickleball(scanner(before, List.of(mark("pickleball")), Map.of("pickleball", 40)), Watchlist.EMPTY).risk()).isEqualTo(RiskLevel.HIGH);
    }

    @Test
    void thePrintedWordAloneIsWorthALook() {
        TrademarkScanner scanner = scanner(ruleset, List.of(mark("pickleball")), Map.of("pickleball", 40));

        assertThat(only(scanner.scanPrinted(TrademarkCheckInput.ofTitle("PICKLEBALL!"), Watchlist.EMPTY)).risk()).isEqualTo(RiskLevel.MEDIUM);
        assertThat(only(scanner.scanPrinted(TrademarkCheckInput.ofTitle("zzz pickleball"), Watchlist.EMPTY)).risk()).isEqualTo(RiskLevel.LOW);
    }

    /** A watched word, a word of a name of the lists and a protected word are never ordinary because the catalog holds them often. */
    @Test
    void aWatchedWordAListWordAndAProtectedWordKeepTheirLevel() {
        Watchlist watchlist = new Watchlist(WatchlistSettings.loadClasspath(WatchlistSettings.SHIPPED),
                List.of(new WatchlistEntry("e1", "Pickleball", List.of(), List.of(25), null, null)));
        assertThat(pickleball(scanner(ruleset, List.of(mark("pickleball")), Map.of("pickleball", 40)), watchlist).risk()).isEqualTo(RiskLevel.HIGH);

        TrademarkScanner scanner = scanner(ruleset, List.of(mark("skywalker"), mark("jaguar")), Map.of("skywalker", 40, "jaguar", 40));
        assertThat(only(scanner.scan(TrademarkCheckInput.ofTitle("zzz skywalker"), Watchlist.EMPTY, APPAREL)).risk()).isEqualTo(RiskLevel.HIGH);
        // jaguar is a protected word and an English word: "Nên xem", as before
        assertThat(only(scanner.scan(TrademarkCheckInput.ofTitle("zzz jaguar"), Watchlist.EMPTY, APPAREL)).risk()).isEqualTo(RiskLevel.MEDIUM);
    }

    @Test
    void aCatalogThatDidNotCountLeavesEveryWordAsItWas() {
        TrademarkScanner counted = scanner(ruleset, List.of(mark("pickleball")), Map.of("pickleball", 40));
        TrademarkScanner uncounted = new TrademarkScanner(ruleset, new Uncounted(counted.catalog()));

        assertThat(uncounted.catalogWordsMissing()).isTrue();
        assertThat(counted.catalogWordsMissing()).isFalse();
        assertThat(pickleball(uncounted, Watchlist.EMPTY).risk()).isEqualTo(RiskLevel.HIGH);
        assertThat(uncounted.fingerprint(Map.of()).value()).isNotEqualTo(counted.fingerprint(Map.of()).value());
    }

    /** The marks of a catalog without its counts, as a version imported before them. */
    private record Uncounted(TrademarkCatalog marks) implements TrademarkCatalog {
        @Override
        public String version() {
            return marks.version();
        }

        @Override
        public Map<String, CatalogMark> findExact(Collection<String> forms) {
            return marks.findExact(forms);
        }

        @Override
        public Map<String, List<CatalogMark>> fuzzyCandidates(Collection<String> forms, double threshold) {
            return marks.fuzzyCandidates(forms, threshold);
        }
    }

    // ------------------------------------------------------------------ one piece

    private final TrademarkScanner names = scanner(ruleset, List.of(), Map.of());

    private List<TrademarkFinding> famous(TrademarkCheckInput input) {
        return names.scan(input).findings();
    }

    @ParameterizedTest
    @ValueSource(strings = {"Mug arrives in one piece", "Arrives In One Piece", "Women One Piece Swimsuit", "ONE PIECE BATHING SUIT", "Baby One Piece Romper",
            "one piece shirt", "one-piece design"})
    void anOrdinaryOnePieceSaysNothing(String title) {
        assertThat(famous(TrademarkCheckInput.ofTitle(title))).as(title).isEmpty();
    }

    @Test
    void onePieceWrittenAsANameIsWorthALookAndWithACueIsTheCharacter() {
        for (String title : List.of("One Piece Shirt", "Retro ONE PIECE Poster")) {
            assertThat(famous(TrademarkCheckInput.ofTitle(title))).as(title).singleElement()
                    .satisfies(f -> assertThat(f.risk()).isEqualTo(RiskLevel.MEDIUM));
        }
        for (String title : List.of("one piece anime shirt", "one piece pirate tee", "Straw Hat one piece mug")) {
            assertThat(famous(TrademarkCheckInput.ofTitle(title))).as(title).anySatisfy(f -> assertThat(f.risk()).isEqualTo(RiskLevel.HIGH));
        }
        assertThat(names.scanPrinted(TrademarkCheckInput.ofTitle("ONE PIECE"), Watchlist.EMPTY).findings()).singleElement()
                .satisfies(f -> assertThat(f.risk()).isEqualTo(RiskLevel.MEDIUM));
        // the exact spelling counts in title, tags and printed text only
        assertThat(famous(new TrademarkCheckInput("Zorvex", List.of(), List.of(), "Our One Piece shirt", null, null, null, null))).isEmpty();
        assertThat(famous(new TrademarkCheckInput("Zorvex", List.of("One Piece"), "", null, null, null))).hasSize(1);
    }

    /** The ruleset served before said "Nên xem" for the same words. */
    @Test
    void theRulesetBeforeKeepsItsBehaviour() {
        assertThat(scanner(before, List.of(), Map.of()).scan(TrademarkCheckInput.ofTitle("Mug arrives in one piece")).findings()).singleElement()
                .satisfies(f -> assertThat(f.risk()).isEqualTo(RiskLevel.MEDIUM));
    }
}
