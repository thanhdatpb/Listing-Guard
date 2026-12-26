package com.thanhdatpb.listingguard.trademark;

import static org.assertj.core.api.Assertions.assertThat;

import com.thanhdatpb.listingguard.trademark.catalog.CatalogMark;
import com.thanhdatpb.listingguard.trademark.catalog.InMemoryTrademarkCatalog;
import com.thanhdatpb.listingguard.trademark.config.TrademarkRulesetLoader;
import com.thanhdatpb.listingguard.trademark.watchlist.Watchlist;
import com.thanhdatpb.listingguard.trademark.watchlist.WatchlistEntry;
import com.thanhdatpb.listingguard.trademark.watchlist.WatchlistSettings;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** ADR-144: the maker of a blank, a carrier, a payment, a marketplace and a device a thing fits, in ruleset 2026-12m. */
class SupplyNamesTest {

    private static final TrademarkScanner SCANNER = new TrademarkScanner(TrademarkRulesetLoader.loadClasspath("rulesets/trademark-risk-2026-12m.yaml"),
            new InMemoryTrademarkCatalog("fictional-1", Stream.of("gildan", "comfort colors", "usps", "tiktok", "samsung", "iphone")
                    .map(mark -> new CatalogMark(mark, mark.toUpperCase(Locale.ROOT), List.of(25), null, false)).toList()));

    private static TrademarkCheckInput listing(String title, String description, String brand) {
        return new TrademarkCheckInput(title, List.of(), List.of(), description, brand, null, "", null);
    }

    /** The findings of one mark, whatever rule made them. */
    private static List<TrademarkFinding> of(TrademarkResult result, String mark) {
        return result.findings().stream().filter(finding -> finding.evidence().matchedMark().equalsIgnoreCase(mark)).toList();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {"GILDAN|Printed on the Gildan 5000 unisex shirt.", "USPS|Shipped with USPS and tracked.",
            "TIKTOK|Follow our shop on TikTok."})
    void besideItsWordsTheNameIsInformationInASentence(String mark, String sentence) {
        assertThat(of(SCANNER.scan(listing("Plain Unisex Item", sentence, "")), mark)).isNotEmpty().allSatisfy(finding -> {
            assertThat(finding.risk()).isEqualTo(RiskLevel.LOW);
            assertThat(finding.evidence().riskAdjustments()).extracting(RiskAdjustment::reason).contains(AdjustmentReason.SUPPLY_NAME);
            assertThat(finding.message()).contains("đứng cạnh").doesNotContain("{");
        });
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {"GILDAN|We love Gildan.", "USPS|A nod to the USPS mascot.", "SAMSUNG|Our Samsung design."})
    void withoutItsWordsTheNameKeepsItsLevel(String mark, String sentence) {
        assertThat(of(SCANNER.scan(listing("Plain Unisex Item", sentence, "")), mark)).anyMatch(finding -> finding.risk() == RiskLevel.HIGH);
    }

    @Test
    void aMakerInATitleIsWorthALookAndACarrierThereIsNotLowered() {
        assertThat(of(SCANNER.scan(listing("Gildan 5000 Tee", "", "")), "GILDAN")).isNotEmpty()
                .allSatisfy(finding -> assertThat(finding.risk()).isEqualTo(RiskLevel.MEDIUM));
        assertThat(of(SCANNER.scan(listing("USPS Order Shirt", "", "")), "USPS")).anyMatch(finding -> finding.risk() == RiskLevel.HIGH);
    }

    @Test
    void aDeviceAThingFitsIsWorthALookAtMost() {
        var result = SCANNER.scan(listing("Slim Phone Case", "Compatible with iPhone 15 and Samsung Galaxy S24.", ""));
        assertThat(result.findings()).extracting(finding -> finding.evidence().matchedMark().toLowerCase(Locale.ROOT)).contains("samsung galaxy");
        assertThat(result.findings()).allMatch(finding -> finding.risk() != RiskLevel.HIGH);
    }

    @Test
    void theBrandThePrintedTextAndAWatchedMarkStayAsTheyAre() {
        assertThat(SCANNER.scan(listing("Plain Shirt", "", "Gildan")).findings())
                .allSatisfy(finding -> assertThat(finding.evidence().riskAdjustments()).extracting(RiskAdjustment::reason)
                        .doesNotContain(AdjustmentReason.SUPPLY_NAME));
        assertThat(SCANNER.scanPrinted(listing("Gildan shirt", "", ""), Watchlist.EMPTY).findings()).isNotEmpty()
                .allSatisfy(finding -> assertThat(finding.evidence().riskAdjustments()).extracting(RiskAdjustment::reason)
                        .doesNotContain(AdjustmentReason.SUPPLY_NAME));
        var watched = new Watchlist(WatchlistSettings.loadClasspath(WatchlistSettings.SHIPPED),
                List.of(new WatchlistEntry("e1", "Gildan", List.of(), List.of(25), null, null)));
        assertThat(of(SCANNER.scan(listing("Plain Shirt", "Printed on the Gildan 5000 shirt.", ""), watched), "Gildan"))
                .anyMatch(finding -> finding.risk() != RiskLevel.LOW);
    }
}
