package com.thanhdatpb.listingguard.trademark;

import static org.assertj.core.api.Assertions.assertThat;

import com.thanhdatpb.listingguard.trademark.config.TrademarkRuleset;
import com.thanhdatpb.listingguard.trademark.watchlist.Watchlist;
import com.thanhdatpb.listingguard.trademark.watchlist.WatchlistEntry;
import com.thanhdatpb.listingguard.trademark.watchlist.WatchlistEntry.MatchKind;
import com.thanhdatpb.listingguard.trademark.watchlist.WatchlistSettings;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Safe contexts of a watchlist entry (FP-1, ADR-088): a match inside one is not reported. Every name is invented. */
class WatchlistSafeContextTest {

    private static final WatchlistSettings SETTINGS = WatchlistSettings.loadClasspath(WatchlistSettings.SHIPPED);

    private static final WatchlistEntry GARDEN = new WatchlistEntry("a-garden", "Garden", List.of(), List.of(30), null, null,
            List.of("garden party"), MatchKind.WORD_BOUNDARY);
    private static final WatchlistEntry COFFEE = new WatchlistEntry("b-coffee", "Coffee", List.of(), List.of(30), null, null,
            List.of("coffee lover"), MatchKind.SUBSTRING);
    private static final WatchlistEntry GARDEN_PARTY = new WatchlistEntry("c-party", "Garden Party", List.of(), List.of(30),
            null, null, List.of("garden party supplies"), MatchKind.WORD_BOUNDARY);
    private static final WatchlistEntry BRIM = new WatchlistEntry("d-brim", "Brimwick", List.of("Brim"), List.of(), null, null,
            List.of("brim hat"), MatchKind.WORD_BOUNDARY);
    private static final WatchlistEntry PLAIN = new WatchlistEntry("e-plain", "Zorvex", List.of(), List.of(25), null, null);

    private final TrademarkRuleset ruleset = TestRulesets.shipped();
    private final TrademarkScanner scanner = ScannerFixtures.scanner(ruleset);

    private List<TrademarkFinding> watchlistFindings(String title, WatchlistEntry... entries) {
        TrademarkResult result = scanner.scan(TrademarkCheckInput.ofTitle(title), new Watchlist(SETTINGS, List.of(entries)));
        return result.findings().stream().filter(f -> f.source() == FindingSource.WATCHLIST).toList();
    }

    @Test
    void aWordBoundaryMatchInsideItsPhraseIsNotReported() {
        assertThat(watchlistFindings("Garden party tee", GARDEN)).isEmpty();
        assertThat(watchlistFindings("My garden party tee", GARDEN)).isEmpty();
    }

    @Test
    void aWordBoundaryMatchOutsideItsPhraseIsReported() {
        assertThat(watchlistFindings("Garden tools tee", GARDEN)).singleElement()
                .satisfies(f -> assertThat(f.evidence().watchlist().entryId()).isEqualTo("a-garden"));
    }

    @Test
    void aPhraseMatchIsSkippedOnlyWhenItLiesInsideTheSafePhrase() {
        assertThat(watchlistFindings("Garden party supplies tee", GARDEN_PARTY)).isEmpty();
        assertThat(watchlistFindings("Garden party tee", GARDEN_PARTY)).singleElement()
                .satisfies(f -> assertThat(f.evidence().watchlist().entryId()).isEqualTo("c-party"));
    }

    @Test
    void aPartialOverlapIsNotInsideTheSafePhrase() {
        // the mark "garden party" overlaps the phrase "party supplies" on one word, but lies in neither
        WatchlistEntry entry = new WatchlistEntry("x", "Garden Party", List.of(), List.of(), null, null,
                List.of("party supplies"), MatchKind.WORD_BOUNDARY);
        TrademarkResult result = scanner.scan(TrademarkCheckInput.ofTitle("Garden party supplies"),
                new Watchlist(SETTINGS, List.of(entry)));

        assertThat(result.findings()).singleElement()
                .satisfies(f -> assertThat(f.source()).isEqualTo(FindingSource.WATCHLIST));
    }

    @Test
    void aSubstringMatchInsideItsPhraseIsNotReportedEvenGluedToAnotherWord() {
        assertThat(watchlistFindings("Coffee lover tee", COFFEE)).isEmpty();
        assertThat(watchlistFindings("Coffee loverboy tee", COFFEE)).isEmpty();
    }

    @Test
    void aSubstringMatchOutsideItsPhraseIsReported() {
        assertThat(watchlistFindings("Coffee house tee", COFFEE)).singleElement()
                .satisfies(f -> assertThat(f.evidence().watchlist().entryId()).isEqualTo("b-coffee"));
    }

    @Test
    void aPhraseElsewhereInTheFieldDoesNotExcuseAnotherMatch() {
        List<TrademarkFinding> findings = watchlistFindings("Coffee lover tee with coffee beans", COFFEE);

        assertThat(findings).singleElement()
                .satisfies(f -> assertThat(f.evidence().start()).isGreaterThan(20));
    }

    @Test
    void anAliasMatchInsideItsPhraseIsNotReported() {
        assertThat(watchlistFindings("Brim hat tee", BRIM)).isEmpty();
        assertThat(watchlistFindings("Brim tee", BRIM)).singleElement()
                .satisfies(f -> assertThat(f.evidence().watchlist().matchedAlias()).isEqualTo("Brim"));
    }

    @Test
    void anEntryWithoutSafeContextsIsUnaffected() {
        assertThat(watchlistFindings("Zorvex tee", PLAIN)).singleElement()
                .satisfies(f -> assertThat(f.evidence().watchlist().entryId()).isEqualTo("e-plain"));
    }

    @Test
    void safeContextsAndMatchTypeChangeTheFingerprint() {
        Watchlist without = new Watchlist(SETTINGS, List.of(new WatchlistEntry("a-garden", "Garden", List.of(),
                List.of(30), null, null)));
        Watchlist wordBoundary = new Watchlist(SETTINGS, List.of(GARDEN));
        Watchlist substring = new Watchlist(SETTINGS, List.of(new WatchlistEntry("a-garden", "Garden", List.of(),
                List.of(30), null, null, List.of("garden party"), MatchKind.SUBSTRING)));

        assertThat(Watchlist.MATCHER).isEqualTo("watchlist-2");
        assertThat(wordBoundary.contentHash()).isNotEqualTo(without.contentHash());
        assertThat(wordBoundary.contentHash()).isNotEqualTo(substring.contentHash());
    }
}
