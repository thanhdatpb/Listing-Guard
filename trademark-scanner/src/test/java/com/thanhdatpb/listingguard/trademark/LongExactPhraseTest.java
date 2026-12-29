package com.thanhdatpb.listingguard.trademark;

import static org.assertj.core.api.Assertions.assertThat;

import com.thanhdatpb.listingguard.trademark.catalog.CatalogMark;
import com.thanhdatpb.listingguard.trademark.catalog.InMemoryTrademarkCatalog;
import com.thanhdatpb.listingguard.trademark.config.TrademarkRuleset;
import com.thanhdatpb.listingguard.trademark.config.TrademarkRulesetLoader;
import com.thanhdatpb.listingguard.trademark.normalize.TextNormalizer;
import com.thanhdatpb.listingguard.trademark.watchlist.Watchlist;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class LongExactPhraseTest {
    static final String CANDIDATE = "rulesets/trademark-risk-2026-12n.yaml";
    private static final String MARK = "Talven Qorvi Jexul Brena";
    private static final TrademarkRuleset BASE = TestRulesets.shipped();
    private static final TrademarkRuleset NEXT = TrademarkRulesetLoader.loadClasspath(CANDIDATE);

    private static TrademarkScanner scanner(TrademarkRuleset ruleset, String... names) {
        var normalizer = new TextNormalizer(ruleset.normalization());
        var marks = Arrays.stream(names).map(name -> new CatalogMark(normalizer.normalizeMark(name), name)).toList();
        return new TrademarkScanner(ruleset, new InMemoryTrademarkCatalog("long-exact-fixture", marks));
    }

    @Test
    void publishedBaselineAndLookupConfigurationArePreserved() {
        assertThat(BASE.contentHash()).isEqualTo("5e2dbfc50b0f08f9a3382fd47ecd53b37c0ef3058231df146e83d4a79b496fe8");
        assertThat(BASE.matching().maxExactTokens()).isEqualTo(3);
        assertThat(BASE.matching().preserveExistingHigh()).isFalse();
        assertThat(NEXT.matching().maxExactTokens()).isEqualTo(4);
        assertThat(NEXT.matching().preserveExistingHigh()).isTrue();
        assertThat(NEXT.matching()).usingRecursiveComparison().ignoringFields("maxExactTokens", "preserveExistingHigh")
                .isEqualTo(BASE.matching());
        assertThat(NEXT.normalization()).isEqualTo(BASE.normalization());

        var input = TrademarkCheckInput.ofTitle(MARK);
        assertThat(scanner(BASE, MARK).scan(input).findings()).isEmpty();
        assertThat(scanner(NEXT, MARK).scan(input).riskLevel()).isEqualTo(RiskLevel.HIGH);
    }

    @ParameterizedTest
    @ValueSource(strings = {"Velqorin", "Velqorin Nulvek", "Velqorin Nulvek Sorqam", MARK, "Talven Qorvi Talven Brena"})
    void exactWindowMatchesCatalogKeysAndReconstructsSpan(String mark) {
        String prefix = "Gift for ";
        var result = scanner(NEXT, mark).scan(TrademarkCheckInput.ofTitle(prefix + mark + " collectors"));
        assertThat(result.findings()).singleElement().satisfies(finding -> {
            assertThat(finding.risk()).isEqualTo(RiskLevel.HIGH);
            assertThat(finding.evidence().matchedMark()).isEqualTo(mark);
            assertThat(finding.evidence().start()).isEqualTo(prefix.length());
            assertThat(finding.evidence().end()).isEqualTo(prefix.length() + mark.length());
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"TALVEN, QORVI / JEXUL: BRENA", "Talven-Qorvi-Jexul-Brena",
            "Ta\u0301lven Qorvi Jexul Br\u00e9na", "\uff34alven Qorvi Jexul Brena", "T\u0430lven Qorvi Jexul Brena"})
    void exactUsesExistingNormalizationAndOriginalOffsets(String surface) {
        var input = TrademarkCheckInput.ofTitle("Gift " + surface + " size");
        assertThat(scanner(NEXT, MARK).scan(input).findings()).singleElement().satisfies(finding -> {
            assertThat(finding.ruleId()).isEqualTo("catalog_phrase");
            assertThat(finding.evidence().start()).isEqualTo(5);
            assertThat(finding.evidence().end()).isEqualTo(CanonicalInput.canonical("Gift " + surface).length());
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"Talven Qorvi Jexul", "Qorvi Jexul Brena", "XTalven Qorvi Jexul Brena",
            "Talven Qorvi Jexul Brenax", "Talven Qorvi extra Jexul Brena", "Brena Qorvi Jexul Talven",
            "Talven Qorvi Jexul Brina", "TalvenQorvi Jexul Brena", "Tal ven Qorvi Jexul Brena",
            "Talven Qorvi Жexul Brena", "Handmade soft cotton gift"})
    void partialUncataloguedAndNoncontiguousFormsNeverBecomeExactHigh(String input) {
        assertThat(scanner(NEXT, MARK).scan(TrademarkCheckInput.ofTitle(input)).riskLevel()).isNotEqualTo(RiskLevel.HIGH);
    }

    @ParameterizedTest
    @ValueSource(strings = {"Talven Qorvi Jexul Brena Zelmun", "Talven Qorvi Jexul Brena Zelmun Velqorin Ralvek Tenvo"})
    void catalogKeysBeyondFourRemainOutsideTheExactContract(String mark) {
        assertThat(scanner(NEXT, mark).scan(TrademarkCheckInput.ofTitle(mark)).findings())
                .noneMatch(f -> f.evidence().matchType() == MatchType.PHRASE || f.risk() == RiskLevel.HIGH);
    }

    @Test
    void separateSurfacesKeepTheirOwnFindingsAndNeverFormACombinedPhrase() {
        var scanner = scanner(NEXT, MARK, "Zevra Nulvek Sorqam");
        var input = new TrademarkCheckInput(MARK, List.of(MARK), List.of(MARK), MARK, MARK, null, MARK, null);
        assertThat(scanner.scan(input).findings()).extracting(f -> f.evidence().field())
                .containsExactlyInAnyOrder("title", "tags[0]", "bullet_points[0]", "description", "brand", "search_terms");
        assertThat(scanner.scanPrinted(TrademarkCheckInput.ofTitle(MARK), Watchlist.EMPTY).riskLevel()).isEqualTo(RiskLevel.HIGH);
        var split = new TrademarkCheckInput("Talven Qorvi", List.of("Talven Qorvi", "Jexul Brena"),
                List.of("Talven Qorvi", "Jexul Brena"), "Jexul Brena", null, null, null, null);
        assertThat(scanner.scan(split).findings()).noneMatch(f -> f.risk() == RiskLevel.HIGH);
        assertThat(scanner.scan(TrademarkCheckInput.ofTitle(MARK + " plus Zevra Nulvek Sorqam")).findings())
                .extracting(f -> f.evidence().matchedMark()).containsExactly(MARK, "Zevra Nulvek Sorqam");
    }

    @Test
    void overlappingShortHighFindingsKeepTheirIdentityAndSpan() {
        var input = TrademarkCheckInput.ofTitle(MARK + " plus " + MARK);
        for (String shortMark : List.of("Talven", "Talven Qorvi Jexul", "Qorvi Jexul Brena")) {
            var original = scanner(BASE, shortMark, MARK).scan(input).findings();
            assertThat(original).hasSize(2).allSatisfy(f -> assertThat(f.risk()).isEqualTo(RiskLevel.HIGH));
            assertThat(scanner(NEXT, shortMark, MARK).scan(input).findings().stream().map(LongExactPhraseTest::identity))
                    .containsExactlyElementsOf(original.stream().map(LongExactPhraseTest::identity).toList());
        }
        assertThat(scanner(NEXT, MARK, "Qorvi Jexul Brena Zevra")
                .scan(TrademarkCheckInput.ofTitle(MARK + " Zevra")).findings())
                .extracting(f -> f.evidence().matchedMark()).containsExactly(MARK);
    }

    private static List<Object> identity(TrademarkFinding finding) {
        var evidence = finding.evidence();
        return List.of(finding.ruleId(), finding.risk(), evidence.field(), evidence.matchedMark(), evidence.start(), evidence.end());
    }

    @Test
    void emptyAndUnavailableCatalogsKeepTheirCompletenessContract() {
        var input = TrademarkCheckInput.ofTitle(MARK);
        var empty = scanner(NEXT).scan(input);
        assertThat(empty.completeness()).isEqualTo(Completeness.COMPLETE);
        assertThat(empty.findings()).isEmpty();
        var unavailable = TrademarkScanner.withoutCatalog(NEXT).scan(input);
        assertThat(unavailable.completeness()).isEqualTo(Completeness.INCOMPLETE);
        assertThat(unavailable.riskLevel()).isEqualTo(RiskLevel.UNKNOWN);
    }
}
