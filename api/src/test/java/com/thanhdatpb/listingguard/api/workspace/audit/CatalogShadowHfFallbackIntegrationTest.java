package com.thanhdatpb.listingguard.api.workspace.audit;

import static org.assertj.core.api.Assertions.assertThat;

import com.thanhdatpb.listingguard.api.trademark.AuditCatalogFixtures;
import com.thanhdatpb.listingguard.api.trademark.HfSnapshotFixtures;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

@TestPropertySource(properties = "listing-guard.trademark.ruleset=classpath:rulesets/trademark-risk-2026-11.yaml")
class CatalogShadowHfFallbackIntegrationTest extends CatalogShadowFixtureBase {
    @Test
    void hfCompatibilityDoesNotAllowNarrowingWithAnUnreviewedScanner() throws Exception {
        var w = world();
        listing(w, "plain", "Ivory mug");
        listing(w, "match", "Luvex mug");
        var stable = AuditCatalogFixtures.registered("Varnolisk", "90000001");
        var added = AuditCatalogFixtures.registered("Luvex", "90000002");
        var date = LocalDate.of(2026, 1, 1);
        var previous = HfSnapshotFixtures.write(directory, "a".repeat(40), date, HfSnapshotFixtures.COVERAGE,
                List.of(stable)).importWith(importer, trademarkRulesets);
        var candidate = HfSnapshotFixtures.write(directory, "b".repeat(40), date.plusDays(1), HfSnapshotFixtures.COVERAGE,
                List.of(stable, added)).importWith(importer, trademarkRulesets);
        var comparison = comparisons.compare(previous, candidate, 1);
        var result = shadow().run(request(comparison.id(), w, "unreviewed-hf-scanner", 1));
        assertThat(result.state()).isEqualTo("COMPLETE");
        assertThat(result.reason()).isEqualTo("UNREVIEWED_SCANNER_FULL_SCOPE");
        assertThat(result.candidates()).isEqualTo(result.population()).isEqualTo(2);
        assertThat(result.critical()).isPositive().isEqualTo(result.foundCritical());
    }
}
