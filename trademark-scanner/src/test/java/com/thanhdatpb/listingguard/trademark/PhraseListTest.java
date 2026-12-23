package com.thanhdatpb.listingguard.trademark;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.thanhdatpb.listingguard.trademark.catalog.CatalogMark;
import com.thanhdatpb.listingguard.trademark.catalog.InMemoryTrademarkCatalog;
import com.thanhdatpb.listingguard.trademark.config.FamousNameSettings;
import com.thanhdatpb.listingguard.trademark.config.RuleIds;
import com.thanhdatpb.listingguard.trademark.config.TrademarkRuleset;
import com.thanhdatpb.listingguard.trademark.config.TrademarkRulesetException;
import com.thanhdatpb.listingguard.trademark.config.TrademarkRulesetLoader;
import com.thanhdatpb.listingguard.trademark.normalize.TextNormalizer;
import com.thanhdatpb.listingguard.trademark.scoring.FamousNames;
import com.thanhdatpb.listingguard.trademark.watchlist.Watchlist;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** The list of slogans, product names, fan names and catchphrases of the rule {@code famous_name} (ADR-122), served with {@code trademark-risk-2026-12g}. */
class PhraseListTest {

    static final String SHIPPED = "rulesets/trademark-risk-2026-12g.yaml";

    private static final TrademarkRuleset RULESET = TrademarkRulesetLoader.loadClasspath(SHIPPED);
    private static final TrademarkScanner SCANNER = TrademarkScanner.withoutCatalog(RULESET);
    private static final TextNormalizer NORMALIZER = new TextNormalizer(RULESET.normalization());

    private record Entry(String text, String owner, String group, boolean needsCue, List<String> cues) {
    }

    private static JsonNode json(String list) {
        try {
            return new ObjectMapper().readTree(TestRulesets.text("matching/" + list));
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static List<Entry> entries() {
        return StreamSupport.stream(json(FamousNameSettings.PHRASES).path("items").spliterator(), false).map(item -> {
            List<String> cues = new ArrayList<>();
            item.path("cues").forEach(cue -> cues.add(cue.asText()));
            return new Entry(item.path("text").asText(), item.path("owner").asText(), item.path("group").asText(), item.path("needs_cue").asBoolean(), cues);
        }).toList();
    }

    private static List<TrademarkFinding> famous(TrademarkResult result) {
        return result.findings().stream().filter(finding -> finding.ruleId().equals(RuleIds.FAMOUS_NAME)).toList();
    }

    private static List<TrademarkFinding> famous(String title) {
        return famous(SCANNER.scan(TrademarkCheckInput.ofTitle(title)));
    }

    private static List<TrademarkFinding> famous(String title, String searchTerms) {
        return famous(SCANNER.scan(new TrademarkCheckInput(title, List.of(), List.of(), null, null, null, searchTerms, null)));
    }

    // ---- the list itself

    @Test
    void everyEntryIsUnverifiedAndSaysWhoseItIs() {
        JsonNode list = json(FamousNameSettings.PHRASES);

        assertThat(list.path("source").path("status").asText()).isEqualTo("unverified");
        assertThat(list.path("items").size()).isBetween(130, 180);
        for (JsonNode item : list.path("items")) {
            assertThat(item.fieldNames()).toIterable().containsExactly("text", "owner", "group", "needs_cue", "cues", "source");
            assertThat(item.path("source").path("status").asText()).as(item.path("text").asText()).isEqualTo("unverified");
            assertThat(item.path("owner").asText()).as(item.path("text").asText()).isNotBlank();
            assertThat(item.path("group").asText()).isIn("slogan", "product", "fan_name", "catchphrase");
        }
    }

    /** A serial number has eight digits; being on the list says nothing about a register. */
    @Test
    void noEntryHoldsASerialNumberOrClaimsARegistration() {
        assertThat(TestRulesets.text("matching/" + FamousNameSettings.PHRASES)).doesNotContainPattern("[0-9]{7}");
        for (Entry entry : entries()) {
            assertThat(entry.text() + " " + entry.owner() + " " + entry.cues()).doesNotContainPattern("(?i)regist|serial|trademark|uspto|[®™]");
        }
    }

    @Test
    void noTextIsListedTwiceOrOnAnotherListOfReviewedNames() {
        Set<String> known = new HashSet<>();
        json("characters.v1.json").path("items").forEach(item -> known.add(NORMALIZER.normalizeMark(item.path("name").asText())));
        json("us-sports-teams.v1.json").path("teams").forEach(team -> {
            known.add(NORMALIZER.normalizeMark(team.path("full_name").asText()));
            known.add(NORMALIZER.normalizeMark(team.path("nickname").asText()));
        });
        json("event-terms.v1.json").findValuesAsText("term").forEach(term -> known.add(NORMALIZER.normalizeMark(term)));

        for (Entry entry : entries()) {
            assertThat(known.add(NORMALIZER.normalizeMark(entry.text()))).as(entry.text()).isTrue();
        }
    }

    @Test
    void anEntryHasCuesOnlyWhenItNeedsOne() {
        assertThat(entries()).filteredOn(entry -> !entry.needsCue()).allSatisfy(entry -> assertThat(entry.cues()).as(entry.text()).isEmpty());
    }

    // ---- the levels

    /** Every entry by itself, and every entry that needs a cue with its owner and with each of its cues in another field. */
    @Test
    void everyEntryHasItsLevelAloneAndWithEachOfItsCues() {
        for (Entry entry : entries()) {
            assertThat(famous("Funny " + entry.text() + " Tee")).as(entry.text()).anySatisfy(finding -> {
                assertThat(finding.evidence().matchedMark()).isEqualTo(entry.text());
                assertThat(finding.risk()).isEqualTo(entry.needsCue() ? RiskLevel.MEDIUM : RiskLevel.HIGH);
                assertThat(finding.message()).contains(entry.text()).contains(entry.owner());
            });
            if (entry.needsCue()) {
                List<String> cues = new ArrayList<>(entry.cues());
                cues.add(entry.owner());
                for (String cue : cues) {
                    assertThat(famous("Funny " + entry.text() + " Tee", "gift, " + cue + ", retro")).as(entry.text() + " with " + cue)
                            .anySatisfy(finding -> {
                                assertThat(finding.evidence().matchedMark()).isEqualTo(entry.text());
                                assertThat(finding.risk()).isEqualTo(RiskLevel.HIGH);
                            });
                }
            }
        }
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            JUST DO IT Running Tee              | Just Do It              | HIGH
            Big Mac Lover Tee                   | Big Mac                 | HIGH
            Gotta Catch 'Em All Birthday Tee    | Gotta Catch 'Em All     | HIGH
            Iron Throne Bathroom Sign           | Iron Throne             | HIGH
            Man United Dad Mug                  | Man United              | HIGH
            Barça Kids Tee                      | Barça                   | HIGH
            Dub Nation Hoodie                   | Dub Nation              | HIGH
            Platform 9¾ Door Sign               | Platform 9¾             | HIGH
            Playdoh Teacher Tee                 | Play-Doh                | HIGH
            Happiest Place on Earth Sign        | The Happiest Place on Earth | MEDIUM
            Life Is Good Camping Tee            | Life Is Good            | MEDIUM
            Peeps Before Creeps Easter Tee      | Peeps                   | MEDIUM
            Gerber Daisy Baby Onesie            | Onesie                  | MEDIUM
            Go Mavs High School Tee             | Mavs                    | MEDIUM
            """)
    void aPhraseHasTheLevelOfItsEntry(String title, String text, RiskLevel level) {
        assertThat(famous(title)).singleElement().satisfies(finding -> {
            assertThat(finding.evidence().matchedMark()).isEqualTo(text);
            assertThat(finding.risk()).isEqualTo(level);
        });
    }

    /** What raises a phrase is its owner, its sport or a cue of its entry: not a word that claims any owner, and not a city. */
    @ParameterizedTest
    @ValueSource(strings = {"official licensed logo", "new orleans", "fan gift for dad", "soccer"})
    void anotherWordIsNoCue(String searchTerms) {
        assertThat(famous("Who Dat Tee", searchTerms)).singleElement().satisfies(finding -> assertThat(finding.risk()).isEqualTo(RiskLevel.MEDIUM));
    }

    @ParameterizedTest
    @ValueSource(strings = {"saints", "football season", "NFL", "New Orleans Saints"})
    void theOwnerOrTheSportIsACue(String searchTerms) {
        assertThat(famous("Who Dat Tee", searchTerms)).anySatisfy(finding -> {
            assertThat(finding.evidence().matchedMark()).isEqualTo("Who Dat");
            assertThat(finding.risk()).isEqualTo(RiskLevel.HIGH);
        });
    }

    /** The owner written out may hold the phrase, and so may a cue that says it with its brand or its city: it is one place, and it names the owner. */
    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            The Life is Good Company Camping Tee | Life Is Good
            Think Different Apple Design Tee     | Think Different
            Cleveland Cavs Dad Tee               | Cavs
            Dallas Mavs Dad Tee                  | Mavs
            Gerber Onesies Gift Set              | Onesies
            """)
    void aCueMayHoldThePhrase(String title, String text) {
        assertThat(famous(title)).anySatisfy(finding -> {
            assertThat(finding.evidence().matchedMark()).isEqualTo(text);
            assertThat(finding.risk()).isEqualTo(RiskLevel.HIGH);
        });
    }

    /** A common word that is also the name of a brand says nothing by itself: an apple for a teacher, a daisy, a colour, a kind of seam. */
    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            Think Different Teacher Tee          | cute apple and pencil
            Baby Onesie Floral Newborn Gift      | gerber daisy
            Be All You Can Be Teacher Tee        | black, navy, army green
            Ohana Means Family Reunion Tee       | hawaii, double stitch hem
            We're Gonna Need a Bigger Boat Tee   | bass fishing dad
            You'll Never Walk Alone Memorial     | designed in liverpool
            """)
    void anOrdinaryWordIsNoCue(String title, String searchTerms) {
        assertThat(famous(title, searchTerms)).singleElement().satisfies(finding -> assertThat(finding.risk()).isEqualTo(RiskLevel.MEDIUM));
    }

    @Test
    void aPhraseSaysThatItComesFromAListAndThatItMayMeanSomethingElse() {
        for (String title : List.of("Just Do It Tee", "Big Mac Tee", "Dub Nation Tee", "Iron Throne Tee", "Dilly Dilly Tee")) {
            TrademarkFinding finding = famous(title).get(0);
            assertThat(finding.message()).contains("danh sách tên nổi tiếng").contains("không phải kết quả tra cứu đăng ký nhãn hiệu").doesNotContain("{");
            assertThat(finding.suggestion()).contains("không phải kết luận pháp lý").doesNotContain("{");
            assertThat(finding.evidence().sourceIds()).isEmpty();
        }
        assertThat(famous("Dilly Dilly Tee").get(0).message()).contains("cũng có nghĩa thông thường").contains("Bud Light");
    }

    @ParameterizedTest
    @ValueSource(strings = {"Just Do What You Love Tee", "Big Mack Truck Tee", "Iron Sharpens Iron Tee", "Coco and Cocoa Tee", "Raider of the Lost Socks Tee", "Force of Nature Tee",
            "It Is Winter Tee", "Milk Got Spilled Tee"})
    void aSimilarTextIsNotReported(String title) {
        assertThat(famous(title)).isEmpty();
    }

    // ---- where it is read, and what is kept

    @Test
    void printedTextOverSeveralLinesIsReadTheSameWay() {
        assertThat(famous(SCANNER.scanPrinted(TrademarkCheckInput.ofTitle("JUST\nDO\nIT"), Watchlist.EMPTY))).singleElement()
                .satisfies(finding -> assertThat(finding.risk()).isEqualTo(RiskLevel.HIGH));
        assertThat(famous(SCANNER.scanPrinted(TrademarkCheckInput.ofTitle("CHILLIN WITH\nMY PEEPS"), Watchlist.EMPTY))).singleElement()
                .satisfies(finding -> assertThat(finding.risk()).isEqualTo(RiskLevel.MEDIUM));
    }

    @Test
    void onePlaceHasOneFindingAndItIsTheHigher() {
        // "Coke" alone is to look at; inside "Share a Coke" it is part of the slogan
        assertThat(famous("Share a Coke Tee")).singleElement().satisfies(finding -> assertThat(finding.evidence().matchedMark()).isEqualTo("Share a Coke"));
        assertThat(famous("Hook Em Horns Tee")).singleElement().satisfies(finding -> assertThat(finding.evidence().matchedMark()).isEqualTo("Hook 'Em Horns"));
        // the snapshot also has Big Mac, as "Nên xem"
        assertThat(famous("Big Mac Tee")).singleElement().satisfies(finding -> assertThat(finding.risk()).isEqualTo(RiskLevel.HIGH));
        TrademarkScanner scanner = new TrademarkScanner(RULESET, new InMemoryTrademarkCatalog("fictional-1", List.of(new CatalogMark("dilly dilly", "Dilly Dilly", List.of(25), null, false),
                new CatalogMark("just do it", "Just Do It", List.of(25), null, false))));
        for (String title : List.of("Dilly Dilly Tee", "Just Do It Tee")) {
            // the exact match of the catalog has a source and is never lower
            assertThat(scanner.scan(TrademarkCheckInput.ofTitle(title)).findings()).singleElement().satisfies(finding -> {
                assertThat(finding.ruleId()).isEqualTo(RuleIds.CATALOG_PHRASE);
                assertThat(finding.risk()).isEqualTo(RiskLevel.HIGH);
            });
        }
    }

    // ---- the ruleset

    /** 12g is 12f plus the list: a text without a phrase of it has the same findings, and 12f finds no phrase. */
    @Test
    void theVersionBeforeFindsWhatItFound() {
        TrademarkScanner before = TrademarkScanner.withoutCatalog(TrademarkRulesetLoader.loadClasspath(FamousNameTest.SHIPPED));

        for (String title : List.of("Darth Vader Dad Tee", "Dallas Cowboys Hoodie", "Gucci Style Tee", "Southern Belle Tee", "Super Bowl Party Tee", "Plain Cotton Tee")) {
            assertThat(SCANNER.scan(TrademarkCheckInput.ofTitle(title)).findings()).as(title).isEqualTo(before.scan(TrademarkCheckInput.ofTitle(title)).findings());
        }
        assertThat(before.scan(TrademarkCheckInput.ofTitle("Just Do It Dub Nation Iron Throne Tee")).findings()).isEmpty();
    }

    private static String yaml() {
        return TestRulesets.text(SHIPPED).replace("\r\n", "\n");
    }

    @Test
    void theListAndItsGroupsAreNamedTogether() {
        String sha = FamousNames.sha256(FamousNameSettings.PHRASES);
        String line = "      " + FamousNameSettings.PHRASES + ": " + sha + "\n";
        assertThat(yaml()).contains(line);

        assertThatThrownBy(() -> TrademarkRulesetLoader.parse(yaml().replace(sha, "0".repeat(64)))).isInstanceOf(TrademarkRulesetException.class)
                .hasMessageContaining(FamousNameSettings.PHRASES);
        // the groups without the list, and the list without a group
        assertThatThrownBy(() -> TrademarkRulesetLoader.parse(yaml().replace(line, ""))).isInstanceOf(TrademarkRulesetException.class);
        assertThatThrownBy(() -> TrademarkRulesetLoader.parse(yaml().replace("      fan_name:\n", "      nickname:\n"))).isInstanceOf(TrademarkRulesetException.class);
        assertThat(RULESET.famousName().phrases()).isTrue();
        assertThat(TrademarkRulesetLoader.loadClasspath(FamousNameTest.SHIPPED).famousName().phrases()).isFalse();
    }
}
