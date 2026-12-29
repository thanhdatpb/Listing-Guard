package com.thanhdatpb.listingguard.api.workspace.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.thanhdatpb.listingguard.api.check.CheckRequest;
import com.thanhdatpb.listingguard.api.trademark.AuditCatalogFixtures;
import com.thanhdatpb.listingguard.api.trademark.TrademarkCheckService;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.trademark.RiskLevel;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;

/** The candidate ruleset runs through the production auditor, including stored design evidence. */
@TestPropertySource(properties = {
        "listing-guard.trademark.ruleset=classpath:rulesets/trademark-risk-2026-12n.yaml",
        "listing-guard.workspace.assets.enabled=true",
        "listing-guard.workspace.image-text.auto-start=false"
})
class LongPhraseAuditIntegrationTest extends CatalogShadowFixtureBase {
    private static final String MARK = "Talven Qorvi Jexul Brena";
    private static final String ASSET_DIRECTORY = ImageTextFixtures.folder();
    @Autowired TrademarkCheckService trademarks;

    @DynamicPropertySource
    static void assetDirectory(DynamicPropertyRegistry registry) {
        registry.add("listing-guard.workspace.assets.directory", () -> ASSET_DIRECTORY);
    }

    @Test
    void fullReferenceFindsLongMarkEventAcrossSurfacesWithoutCarryingAuditsForward() throws Exception {
        World w = world();
        String old = AuditCatalogFixtures.registered("Varnolisk", "90000001");
        long comparison = pairWith(List.of(old), List.of(old, AuditCatalogFixtures.registered(MARK, "90000002")));
        listing(w, "title", "Gift " + MARK);
        var printed = listing(w, "printed", "Ivory cup");
        jdbc.update("UPDATE workspace_listing SET design_text = ? WHERE client_id = ? AND id = ?", MARK, w.client(), printed.id());
        var ocr = listing(w, "stored-ocr", "Ivory cup");
        addReading(w, ocr, 0, "DONE", MARK);
        addReading(w, ocr, 1, "DONE", "Gift " + MARK);
        var unread = listing(w, "unread-ocr", "Ivory cup");
        addReading(w, unread, 0, "INCOMPLETE", null);
        listing(w, "clean", "Ivory cup");
        insert(w.team(), w.shopB(), w.templateB(), "outside-project", fields(MARK, "Ivory gift", "gift"), w.sellerB().getId());
        Team other = team();
        var otherShop = etsyShop(other, "Long phrase outside tenant");
        insert(other, otherShop, etsyTemplate(other, otherShop), "outside-tenant", fields(MARK, "Ivory gift", "gift"), null);
        int before = count("workspace_listing_audit");

        var pair = request(comparison, w, "long-exact", 5);
        var result = shadow().run(pair);
        assertThat(result.state()).isEqualTo("COMPLETE");
        assertThat(result.reason()).isEqualTo("UNREVIEWED_SCANNER_FULL_SCOPE");
        assertThat(result.population()).isEqualTo(5);
        assertThat(result.candidates()).isEqualTo(result.processed()).isEqualTo(5);
        assertThat(result.scanReduction()).isZero();
        assertThat(result.incomplete()).isOne();
        assertThat(result.affected()).isEqualTo(3);
        assertThat(result.foundCandidates()).isEqualTo(3);
        assertThat(result.foundCritical()).isEqualTo(result.critical()).isGreaterThanOrEqualTo(3);
        assertThat(result.foundFindings()).isEqualTo(result.findings());
        assertThat(result.unexpectedFindings()).isZero();
        assertThat(result.proposedGate()).isEqualTo("NO_GO");
        assertThat(count("workspace_listing_audit")).isEqualTo(before);
        assertThatThrownBy(() -> shadow().status(new CatalogShadow.Request(comparison, other.client().getId(),
                w.shopA().id(), "long-exact", 5))).hasMessageContaining("selected tenant");
    }

    @Test
    void officialAuditRetainsTextSpansAndEachStoredDesignIdentity() {
        World w = world();
        serve("long-phrase-audit", MARK);
        var listing = listing(w, "printed-and-ocr", "Gift " + MARK);
        String text = "Printed " + MARK;
        String joined = MARK.replace(" ", "");
        jdbc.update("UPDATE workspace_listing SET design_text = ? WHERE client_id = ? AND id = ?", text, w.client(), listing.id());
        UUID first = addReading(w, listing, 0, "DONE", MARK);
        UUID second = addReading(w, listing, 1, "DONE", joined);
        audit();

        var findings = jdbc.queryForList("""
                SELECT field, level, span_start, span_end, asset_id FROM workspace_listing_finding
                WHERE client_id = ? AND listing_id = ? AND rule_id = 'catalog_phrase'
                """, w.client(), listing.id());
        assertThat(findings).hasSize(4).allSatisfy(row -> assertThat(row).containsEntry("level", "high"));
        assertThat(findings.stream().filter(row -> "image_ocr".equals(row.get("field"))))
                .extracting(row -> row.get("asset_id")).containsExactlyInAnyOrder(first, second);
        assertThat(findings.stream().filter(row -> second.equals(row.get("asset_id")))).singleElement()
                .satisfies(row -> assertThat(row).containsEntry("span_start", 0).containsEntry("span_end", joined.length()));
        assertThat(findings.stream().filter(row -> "design_text".equals(row.get("field")))).singleElement()
                .satisfies(row -> assertThat(row).containsEntry("span_start", "Printed ".length()).containsEntry("span_end", text.length()));
        assertThat(findings.stream().filter(row -> "title".equals(row.get("field")))).singleElement()
                .satisfies(row -> assertThat(row).containsEntry("span_start", "Gift ".length()).containsEntry("span_end", "Gift ".length() + MARK.length()));
    }

    @Test
    void theMarketplaceAdaptersKeepTheExactPhraseWithinEachListingField() {
        World w = world();
        serve("long-phrase-adapters", MARK);
        var amazon = mapper.createObjectNode().put("title", MARK).put("brand", MARK).put("description", MARK).put("search_terms", MARK);
        amazon.putArray("bullet_points").add(MARK);
        var etsy = mapper.createObjectNode().put("title", "Ivory cup").put("description", "Ceramic gift");
        etsy.putArray("tags").add(MARK);

        var amazonScan = trademarks.evaluate(w.client(), new CheckRequest("AMAZON", amazon));
        assertThat(amazonScan.riskLevel()).isEqualTo(RiskLevel.HIGH);
        assertThat(amazonScan.findings()).extracting(f -> f.evidence().field())
                .containsExactlyInAnyOrder("title", "brand", "description", "search_terms", "bullet_points[0]");
        assertThat(trademarks.evaluate(w.client(), new CheckRequest("ETSY", etsy)).findings())
                .singleElement().satisfies(f -> assertThat(f.evidence().field()).isEqualTo("tags[0]"));

        var split = mapper.createObjectNode().put("title", "Talven Qorvi").put("description", "Jexul Brena");
        assertThat(trademarks.evaluate(w.client(), new CheckRequest("AMAZON", split)).findings())
                .noneMatch(f -> f.risk() == RiskLevel.HIGH);
    }

    private UUID addReading(World w, Listing listing, int position, String status, String text) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO workspace_listing_asset (id, client_id, listing_id, kind, storage, object_key,
                    sha256, mime, bytes, width, height, position, ocr_status, ocr_text, created_at)
                VALUES (?, ?, ?, 'DESIGN', 'LOCAL', 'synthetic', ?, 'image/png', 1, 1, 1, ?, ?, ?, now())
                """, id, w.client(), listing.id(), "%064x".formatted(position + 1), position, status, text);
        return id;
    }
}
