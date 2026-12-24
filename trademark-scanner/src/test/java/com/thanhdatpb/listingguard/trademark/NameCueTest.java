package com.thanhdatpb.listingguard.trademark;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.thanhdatpb.listingguard.trademark.config.RuleIds;
import com.thanhdatpb.listingguard.trademark.config.TrademarkRuleset;
import com.thanhdatpb.listingguard.trademark.config.TrademarkRulesetException;
import com.thanhdatpb.listingguard.trademark.config.TrademarkRulesetLoader;
import com.thanhdatpb.listingguard.trademark.watchlist.Watchlist;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * ADR-129, served with {@code trademark-risk-2026-12h}: the words that say whose name a character's or a team's is count anywhere in the listing or design, and the
 * second versions of two lists.
 */
class NameCueTest {

    static final String SHIPPED = "rulesets/trademark-risk-2026-12h.yaml";

    private static final TrademarkRuleset RULESET = TrademarkRulesetLoader.loadClasspath(SHIPPED);
    private static final TrademarkScanner SCANNER = TrademarkScanner.withoutCatalog(RULESET);
    private static final TrademarkScanner BEFORE = TrademarkScanner.withoutCatalog(TrademarkRulesetLoader.loadClasspath(PhraseListTest.SHIPPED));

    private static List<String> names(TrademarkResult result) {
        return result.findings().stream().filter(finding -> finding.ruleId().equals(RuleIds.FAMOUS_NAME))
                .map(finding -> finding.evidence().matchedMark() + " " + finding.risk()).toList();
    }

    /** The names in a text printed on a design, with another text of the same listing beside it. */
    private static List<String> printed(TrademarkScanner scanner, String text, String... beside) {
        return names(scanner.scanPrinted(TrademarkCheckInput.ofTitle(text), Watchlist.EMPTY, List.of(beside)));
    }

    /** The names in the title of a listing whose design has the typed text. */
    private static List<String> title(TrademarkScanner scanner, String title, String typed) {
        return names(scanner.scan(TrademarkCheckInput.ofTitle(title), Watchlist.EMPTY, null, scanner.cuesIn(typed)));
    }

    // ---- where a cue may stand

    /** A character with its franchise, its owner or another name of the franchise; a team with its sport, its league, its full name, or its city when it is no ordinary word. */
    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            BELLE       | Disney gift for her                   | Belle HIGH
            BELLE       | Princess mug, Cinderella and friends  | Belle HIGH
            Anna & Elsa | Frozen birthday shirt                 | Anna HIGH, Elsa HIGH
            ONE PIECE   | Luffy anime poster                    | One Piece HIGH
            GIANTS      | Football gift for dad                 | New York Giants HIGH
            GIANTS      | NFL Sunday tee                        | New York Giants HIGH
            GIANTS      | New York Giants fan mug               | New York Giants HIGH
            STEELERS    | Pittsburgh dad gift                   | Pittsburgh Steelers HIGH
            """)
    void aCueInAnotherTextOfTheListingCounts(String name, String beside, String expected) {
        String[] found = expected.split(", ");
        // the name on the design and the cue in a field, and the other way round
        assertThat(printed(SCANNER, name, "Plain cotton", beside)).as("printed").contains(found);
        assertThat(title(SCANNER, name + " mug", beside)).as("title").contains(found);

        assertThat(printed(BEFORE, name, "Plain cotton", beside)).as("12g, printed").doesNotContain(found);
        assertThat(title(BEFORE, name + " mug", beside)).as("12g, title").doesNotContain(found);
    }

    /** Neither the name itself, nor the city of an ordinary word, nor what counts next to a name only: a word that claims an owner, a cheer, two colours. */
    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            BELLE      | Belle mug, a gift for Belle            |
            BELLE      | Southern gift shop, official and licensed |
            SONIC      | Sonic tee with a sonic print           |
            GIANTS     | Giants tee, giants of the forest       |
            GIANTS     | New York skyline souvenir              |
            WILD       | Stay wild in Minnesota                 |
            EAGLES     | Champions gameday tee, green and black |
            EAGLE      | Football gift for dad                  |
            STEELERS   | Steelers mug, black and gold           | Pittsburgh Steelers MEDIUM
            ONE PIECE  | One piece swimsuit                     | One Piece MEDIUM
            """)
    void theNameItselfAndWeakWordsElsewhereAreNoCue(String name, String beside, String expected) {
        List<String> found = expected == null ? List.of() : List.of(expected);

        assertThat(printed(SCANNER, name, beside)).isEqualTo(found);
        assertThat(title(SCANNER, name + " mug", beside)).isEqualTo(found);
    }

    @Test
    void theCueIsReadInEveryOtherFieldToo() {
        TrademarkCheckInput listing = new TrademarkCheckInput("Belle mug", List.of("princess", "disney"), List.of(), "A plain mug.", null, null, null, null);
        assertThat(names(SCANNER.scan(listing))).containsExactly("Belle HIGH");
        assertThat(names(SCANNER.scan(new TrademarkCheckInput("Steelers mug", List.of(), List.of("For a dad in Pittsburgh"), null, null, null, null, null))))
                .containsExactly("Pittsburgh Steelers HIGH");
    }

    /** What a caller stores a result by: the cues in the text beside, not the text. A text without one leaves the check as it was. */
    @Test
    void onlyTheCuesOfTheTextBesideCount() {
        assertThat(SCANNER.cuesIn("Disney princess party for a FOOTBALL dad in Pittsburgh")).containsExactly("disney", "disney princess", "football", "pittsburgh");
        assertThat(SCANNER.cuesIn("Hello there, Belle")).isEmpty();
        assertThat(SCANNER.cuesIn("")).isEmpty();
        assertThat(SCANNER.cuesIn(null)).isEmpty();
        assertThat(BEFORE.cuesIn("Disney princess football")).as("a ruleset without the key asks for nothing").isEmpty();
    }

    /** The cues of a text decide what the whole text decides, on every labelled row that has both. */
    @Test
    void theCuesStandForTheWholeText() {
        List<GoldenSets.Row> rows = GoldenSets.OPEN.stream().flatMap(file -> GoldenSets.read(file).stream()).filter(row -> !row.imageText().isBlank()).toList();
        assertThat(rows).hasSizeGreaterThan(100);
        assertThat(rows).allSatisfy(row -> assertThat(SCANNER.scan(row.listing(), Watchlist.EMPTY, null, SCANNER.cuesIn(row.imageText())).findings()).as(row.id())
                .isEqualTo(SCANNER.scan(row.listing(), Watchlist.EMPTY, null, List.of(row.imageText())).findings()));
    }

    // ---- the lists

    static JsonNode json(String list) {
        try {
            return new ObjectMapper().readTree(TestRulesets.text("matching/" + list));
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static List<JsonNode> items(String list) {
        List<JsonNode> items = new ArrayList<>();
        json(list).path("items").forEach(items::add);
        return items;
    }

    /** The second version of a list is the first one with the changes ADR-129 names, so what the tests of the first say of an entry still holds. */
    @Test
    void theNewListsChangeWhatTheAdrNamesAndNothingElse() {
        List<JsonNode> characters = items("characters.v2.json");
        assertThat(characters).containsAll(items("characters.v1.json")).hasSize(items("characters.v1.json").size() + 1)
                .filteredOn(item -> item.path("name").asText().equals("Peter Parker")).singleElement()
                .satisfies(item -> assertThat(item.path("ambiguous_common_word").asBoolean()).isFalse());

        List<JsonNode> before = items("slogans-and-nicknames.v1.json");
        List<JsonNode> now = items("slogans-and-nicknames.v2.json");
        assertThat(now).extracting(item -> item.path("text").asText()).isEqualTo(before.stream().map(item -> item.path("text").asText()).toList());
        for (int i = 0; i < now.size(); i++) {
            String text = now.get(i).path("text").asText();
            ObjectNode entry = now.get(i).deepCopy();
            if (List.of("Barça", "War Eagle").contains(text)) {
                assertThat(entry.path("needs_cue").asBoolean()).as(text).isTrue();
                assertThat(entry.path("cues")).as(text).isNotEmpty();
                entry.put("needs_cue", false).putArray("cues");
            }
            if (List.of("Onesie", "Onesies").contains(text)) {
                assertThat(entry.remove("instead").asText()).isEqualTo("baby bodysuit");
            }
            assertThat(entry).as(text).isEqualTo(before.get(i));
        }
        assertThat(json("slogans-and-nicknames.v2.json").path("source").path("status").asText()).isEqualTo("unverified");
        assertThat(TestRulesets.text("matching/slogans-and-nicknames.v2.json")).doesNotContainPattern("[0-9]{7}");
    }

    /** "barca" is a boat in Spanish and accents do not count; a war eagle is also an eagle. */
    @ParameterizedTest
    @ValueSource(strings = {"Barca de pesca Shirt", "Paseo en barca por el lago", "Mi barca, mis reglas", "Barça Kids Tee", "Barca tour of Barcelona"})
    void aWordWithAnotherSenseIsToLookAt(String title) {
        assertThat(names(SCANNER.scan(TrademarkCheckInput.ofTitle(title)))).containsExactly("Barça MEDIUM");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            Great gift for fans of Barca   | Barça HIGH
            Barça fútbol Tee               | Barça HIGH
            Barca Soccer Dad               | Barça HIGH
            Barcelona Barça Tee            | Barça HIGH
            War Eagle Auburn Football Tee  | War Eagle HIGH
            Auburn War Eagle Mug           | War Eagle HIGH
            War Eagle Veteran Tee          | War Eagle MEDIUM
            War Eagle Tee in auburn red    | War Eagle MEDIUM
            Peter Parker Phone Case        | Peter Parker HIGH
            Venom and Peter Parker Tee     | Venom HIGH, Peter Parker HIGH
            """)
    void theChangedEntriesHaveTheirLevels(String title, String expected) {
        assertThat(names(SCANNER.scan(TrademarkCheckInput.ofTitle(title)))).containsExactlyInAnyOrder(expected.split(", "));
    }

    /** Every entry that needs a cue, alone and with each cue in the text beside it. */
    @Test
    void everyEntryIsRaisedByEachOfItsCuesInAnotherText() {
        for (JsonNode item : items("slogans-and-nicknames.v2.json")) {
            String text = item.path("text").asText();
            boolean needsCue = item.path("needs_cue").asBoolean();
            assertThat(title(SCANNER, "Funny " + text + " Tee", "Hello there")).as(text).contains(text + (needsCue ? " MEDIUM" : " HIGH"));
            for (JsonNode cue : item.path("cues")) {
                assertThat(title(SCANNER, "Funny " + text + " Tee", "gift, " + cue.asText())).as(text + " with " + cue.asText()).contains(text + " HIGH");
            }
        }
    }

    @Test
    void aOnesieIsToLookAtAndTheAdviceNamesTheKindOfProduct() {
        for (String title : List.of("Baby Onesie", "Newborn Onesies")) {
            assertThat(SCANNER.scan(TrademarkCheckInput.ofTitle(title)).findings()).singleElement().satisfies(finding -> {
                assertThat(finding.risk()).isEqualTo(RiskLevel.MEDIUM);
                assertThat(finding.suggestion()).contains("'baby bodysuit'").contains("không phải kết luận pháp lý").doesNotContain("{");
                assertThat(MessageWordingTest.forbiddenIn(finding.suggestion())).isEmpty();
            });
            assertThat(BEFORE.scan(TrademarkCheckInput.ofTitle(title)).findings()).singleElement()
                    .satisfies(finding -> assertThat(finding.suggestion()).doesNotContain("bodysuit"));
        }
        assertThat(SCANNER.scan(TrademarkCheckInput.ofTitle("Gerber Onesies Gift Set")).findings()).anySatisfy(finding -> {
            assertThat(finding.risk()).isEqualTo(RiskLevel.HIGH);
            assertThat(finding.suggestion()).contains("'baby bodysuit'");
        });
        assertThat(SCANNER.scan(TrademarkCheckInput.ofTitle("Big Mac Tee")).findings()).singleElement()
                .satisfies(finding -> assertThat(finding.suggestion()).doesNotContain("bodysuit").doesNotContain("{"));
    }

    // ---- the ruleset

    /** 12h is 12g with these changes: another text has the same findings. */
    @Test
    void theVersionBeforeFindsWhatItFound() {
        for (String title : List.of("Darth Vader Dad Tee", "Dallas Cowboys Hoodie", "Gucci Style Tee", "Southern Belle Tee", "Super Bowl Party Tee", "Plain Cotton Tee",
                "Just Do It Tee", "Who Dat Tee", "Belle Shirt Disney", "Giants football")) {
            assertThat(SCANNER.scan(TrademarkCheckInput.ofTitle(title)).findings()).as(title).isEqualTo(BEFORE.scan(TrademarkCheckInput.ofTitle(title)).findings());
        }
        assertThat(names(BEFORE.scan(TrademarkCheckInput.ofTitle("Barca de pesca")))).containsExactly("Barça HIGH");
    }

    private static String yaml() {
        return TestRulesets.text(SHIPPED).replace("\r\n", "\n");
    }

    @Test
    void aRulesetNamesOneVersionOfEachList() {
        String characters = Stream.of(yaml().split("\n")).filter(line -> line.strip().startsWith("characters.v2.json:")).findFirst().orElseThrow() + "\n";
        String older = Stream.of(TestRulesets.text(PhraseListTest.SHIPPED).replace("\r\n", "\n").split("\n")).filter(line -> line.strip().startsWith("characters.v1.json:"))
                .findFirst().orElseThrow() + "\n";

        assertThatThrownBy(() -> TrademarkRulesetLoader.parse(yaml().replace(characters, characters + older))).isInstanceOf(TrademarkRulesetException.class)
                .hasMessageContaining("one list");
        assertThatThrownBy(() -> TrademarkRulesetLoader.parse(yaml().replace(characters, ""))).isInstanceOf(TrademarkRulesetException.class);
        assertThatThrownBy(() -> TrademarkRulesetLoader.parse(yaml().replace("hãy viết '{instead}'", "hãy viết '{other}'"))).isInstanceOf(TrademarkRulesetException.class);
        // each version can be read with either list
        assertThat(TrademarkRulesetLoader.parse(yaml().replace(characters, older)).famousName().characters()).isEqualTo("characters.v1.json");
        assertThat(RULESET.famousName().allTexts()).isTrue();
        assertThat(TrademarkRulesetLoader.loadClasspath(PhraseListTest.SHIPPED).famousName().allTexts()).isFalse();
    }
}
