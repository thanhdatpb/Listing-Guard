package com.thanhdatpb.listingguard.api.workspace.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import com.thanhdatpb.listingguard.api.trademark.TrademarkNoiseProperties;
import com.thanhdatpb.listingguard.api.workspace.ListingEditor;
import com.thanhdatpb.listingguard.api.workspace.ListingStatusService;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.Marketplace;
import com.thanhdatpb.listingguard.api.workspace.assets.ImageTextReader;
import com.thanhdatpb.listingguard.api.workspace.assets.ListingAssets;
import com.thanhdatpb.listingguard.image.ocr.OcrReader;
import com.thanhdatpb.listingguard.image.sidecar.SidecarState;
import com.thanhdatpb.listingguard.trademark.config.NoiseReduction;
import com.thanhdatpb.listingguard.trademark.config.TrademarkRulesetLoader;
import java.awt.Color;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.DefaultResourceLoader;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * ADR-114 and ADR-130 in the workspace, with noise reduction on: one ordinary word that is the whole text printed on a design is "Nên xem" and blocks nothing, one
 * word among others is information, a phrase of ordinary words is "Nên xem" and a name still stands. The catalog is invented except for ordinary words, which stand
 * in it as they do in a register of a million marks. The reader is a fake.
 */
@TestPropertySource(properties = {"listing-guard.workspace.assets.enabled=true", "listing-guard.ai.sidecar.base-url=http://127.0.0.1:9",
        "listing-guard.workspace.image-text.auto-start=false", "listing-guard.trademark.noise-reduction.enabled=true"})
@Import(NoiseReductionAuditIntegrationTest.Words.class)
class PrintedTextAuditIntegrationTest extends AuditIntegrationBase {

    private static final String FOLDER = ImageTextFixtures.folder();
    private static final Set<String> WORDS = Set.of("garden", "meadow");

    /** The ruleset the switch serves, naming the invented list instead of the real one. */
    @DynamicPropertySource
    static void settings(DynamicPropertyRegistry registry) throws IOException {
        registry.add("listing-guard.workspace.assets.directory", () -> FOLDER);
        String shipped = new DefaultResourceLoader().getResource(TrademarkNoiseProperties.RULESET).getContentAsString(StandardCharsets.UTF_8);
        Path file = Files.createTempFile("printed-ruleset", ".yaml");
        Files.writeString(file, shipped.replace(TrademarkRulesetLoader.parse(shipped).noise().listSha256(), NoiseReduction.sha256Of(WORDS)));
        registry.add("listing-guard.trademark.noise-reduction.ruleset", () -> file.toUri().toString());
    }

    @Autowired
    ListingAssets assets;
    @Autowired
    ImageTextReader reader;
    @Autowired
    ListingEditor listingEditor;
    @Autowired
    ListingStatusService statusService;
    @Autowired
    WorkspaceAccess access;
    @Autowired
    ListingAuditor auditor;
    @Autowired
    AuditContexts contexts;
    @MockitoBean
    OcrReader ocr;

    @BeforeEach
    void aReadySidecar() {
        when(ocr.state()).thenReturn(SidecarState.READY);
    }

    private Listing aListing(Team team, String sku) {
        SellerAccount shop = etsyShop(team, "Shop " + sku);
        return insert(team, shop, etsyTemplate(team, shop), sku, fields("A made up jar", "A plain description.", "gift"), team.memberAccount().getId());
    }

    private void design(Team team, Listing listing, Color color, String... lines) {
        assets.add(access.actor(team.admin()).orElseThrow(), listing.id(), ListingAssets.Kind.DESIGN, ImageTextFixtures.picture(color));
        when(ocr.read(any())).thenReturn(ImageTextFixtures.reading(lines));
        for (int i = 0; i < 100 && reader.readNext(); i++) {
            // one picture at a time: the database is shared
        }
    }

    private Set<ListingStatusService.Block> blocks(Team team, Listing listing) {
        return Set.copyOf(statusService.verdicts(team.client().getId(), List.of(listing.id())).get(listing.id()).blocks());
    }

    private List<Map<String, Object>> findings(Listing listing, String field) {
        return jdbc.queryForList("SELECT level, lower(mark) AS mark, message FROM workspace_listing_finding WHERE listing_id = ? AND field = ? ORDER BY lower(mark)",
                listing.id(), field);
    }

    @Test
    void oneOrdinaryWordOnAPictureDoesNotHoldTheListingBackAndAPhraseStillDoes() {
        Team team = team();
        serve("printed", "love", "mom", "beer", "love mom", "quorra vale teld brin");
        Listing listing = aListing(team, "PT-1");
        design(team, listing, Color.RED, "LOVE");
        audit();

        assertThat(findings(listing, "image_ocr")).singleElement().satisfies(finding -> {
            assertThat(finding).containsEntry("level", "medium").containsEntry("mark", "love");
            assertThat((String) finding.get("message")).contains("toàn bộ chữ in trên sản phẩm").contains("chữ trên ảnh").doesNotContain("description");
        });
        assertThat(blocks(team, listing)).isEmpty();

        // ADR-130: among other words neither one is the whole text, so each is only information
        Listing two = aListing(team, "PT-4");
        design(team, two, Color.GREEN, "LOVE", "BEER");
        audit();

        assertThat(findings(two, "image_ocr")).hasSize(2).allSatisfy(finding -> assertThat(finding).containsEntry("level", "info"));
        assertThat(blocks(team, two)).isEmpty();

        // in the class of the invented marks, so that no level is lowered for the class (ADR-134)
        SellerAccount clothes = etsyShop(team, "Shop PT-2");
        Listing phrase = insert(team, clothes, etsyTemplate(team, clothes), "PT-2",
                fields("A made up jar", "A plain description.", "gift").put("category", "Clothing"), team.memberAccount().getId());
        design(team, phrase, Color.BLUE, "LOVE", "MOM", "QUORRA VALE", "TELD BRIN");
        audit();

        // a phrase of two ordinary words that carry meaning is "Nên xem"; a phrase with a word that is not ordinary stays as it was
        assertThat(findings(phrase, "image_ocr")).extracting(finding -> finding.get("level") + " " + finding.get("mark"))
                .containsExactly("medium love mom", "high quorra vale teld brin");
        assertThat(blocks(team, phrase)).contains(ListingStatusService.Block.HIGH);
    }

    @Test
    void theTextASellerTypesIsReadTheSameWayAndTheListingFieldsAreNot() {
        Team team = team();
        serve("printed", "love", "beer");
        SellerAccount shop = etsyShop(team, "Shop PT-3");
        Listing listing = insert(team, shop, etsyTemplate(team, shop), "PT-3", fields("Some beer jar", "A plain description.", "gift"), team.memberAccount().getId());
        // the editor rebuilds a listing from its columns, so they hold what the standard fields do
        jdbc.update("UPDATE workspace_listing SET data = ?::jsonb WHERE id = ?", "{\"sku\":\"PT-3\",\"title\":\"Some beer jar\","
                + "\"description\":\"A plain description.\",\"price\":\"19.99\",\"quantity\":\"5\",\"category\":\"Jars\","
                + "\"who_made\":\"i_did\",\"when_made\":\"made_to_order\"}", listing.id());
        listingEditor.save(access.actor(team.member()).orElseThrow(), listing.id(), listing.version(), Map.of(), "LOVE", null, true);
        audit();

        assertThat(findings(listing, "design_text")).singleElement().satisfies(finding -> {
            assertThat(finding).containsEntry("level", "medium").containsEntry("mark", "love");
            assertThat((String) finding.get("message")).contains("chữ in trên thiết kế");
        });
        // a field of the listing is not printed text: the same kind of word in the title is only information (ADR-130)
        assertThat(findings(listing, "title")).singleElement().satisfies(finding -> assertThat(finding).containsEntry("level", "info").containsEntry("mark", "beer"));
    }

    @Test
    void theCheckOfADesignFindsTheSame() {
        Team team = team();
        serve("printed", "love", "zorvex");
        ListingAuditor.Env env = auditor.designEnv(team.client().getId(), Marketplace.ETSY, contexts.of(team.client().getId(), "ETSY", null));

        ListingAuditor.DesignDraft word = auditor.checkDesign(env, null, UUID.randomUUID(), "DONE", "LOVE");
        ListingAuditor.DesignDraft name = auditor.checkDesign(env, "Zorvex", UUID.randomUUID(), "DONE", "LOVE");

        assertThat(word.complete()).isTrue();
        assertThat(word.findings()).singleElement().satisfies(finding -> assertThat(finding.level().code()).isEqualTo("medium"));
        assertThat(name.findings()).extracting(finding -> finding.level().code()).containsExactly("high", "medium");
    }

    @Test
    void researchAuditsEachStoredReadingAndReportsMissingDesignEvidence() {
        Team team = team();
        serve("printed-research", "Velqorin", "Keldavo");
        Listing listing = aListing(team, "TM-OPT01A");
        design(team, listing, Color.RED, "Velqorin");
        design(team, listing, Color.BLUE, "Keldavo");
        assets.add(access.actor(team.admin()).orElseThrow(), listing.id(), ListingAssets.Kind.DESIGN, ImageTextFixtures.picture(Color.GREEN));
        audit();

        List<Map<String, Object>> hits = jdbc.queryForList("""
                SELECT lower(mark) AS mark, asset_id FROM workspace_listing_finding
                WHERE listing_id = ? AND field = 'image_ocr' AND mark IS NOT NULL ORDER BY lower(mark)
                """, listing.id());
        assertThat(hits).extracting(row -> row.get("mark")).containsExactly("keldavo", "velqorin");
        assertThat(hits).extracting(row -> row.get("asset_id")).doesNotContainNull().doesNotHaveDuplicates();
        assertThat(findings(listing, "design_text")).isEmpty();

        ListingAuditor.Env env = auditor.designEnv(team.client().getId(), Marketplace.ETSY, contexts.of(team.client().getId(), "ETSY", null));
        assertThat(auditor.checkDesign(env, null, UUID.randomUUID(), null, null).complete()).isFalse();
        assertThat(auditor.checkDesign(env, null, UUID.randomUUID(), "INCOMPLETE", null).complete()).isFalse();
    }

    @Test
    void theDefaultOfTheSettingIsTheRulesetOfTheCode() throws IOException {
        String yaml = new DefaultResourceLoader().getResource("classpath:application.yml").getContentAsString(StandardCharsets.UTF_8);
        assertThat(yaml).contains("${LISTING_GUARD_TRADEMARK_NOISE_REDUCTION_RULESET:" + TrademarkNoiseProperties.RULESET + "}");
    }
}
