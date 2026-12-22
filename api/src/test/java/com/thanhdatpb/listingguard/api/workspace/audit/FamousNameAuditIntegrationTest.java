package com.thanhdatpb.listingguard.api.workspace.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import com.thanhdatpb.listingguard.api.trademark.TrademarkCheckService;
import com.thanhdatpb.listingguard.api.trademark.TrademarkNoiseProperties;
import com.thanhdatpb.listingguard.api.workspace.ListingStatusService;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.Marketplace;
import com.thanhdatpb.listingguard.api.workspace.assets.ImageTextReader;
import com.thanhdatpb.listingguard.api.workspace.assets.ListingAssets;
import com.thanhdatpb.listingguard.api.workspace.profile.RuleCatalog;
import com.thanhdatpb.listingguard.api.workspace.profile.RuleProfileService;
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
 * ADR-115 in the workspace, with noise reduction on and no catalog served in the whole class: the names of the scanner's own lists are found in the listing fields, in
 * the text of a design and in the check of a design, and the allowlist of a project applies to them. The reader is a fake.
 */
@TestPropertySource(properties = {"listing-guard.workspace.assets.enabled=true", "listing-guard.ai.sidecar.base-url=http://127.0.0.1:9",
        "listing-guard.workspace.image-text.auto-start=false", "listing-guard.workspace.rule-profiles.enabled=true",
        "listing-guard.trademark.noise-reduction.enabled=true"})
@Import(NoiseReductionAuditIntegrationTest.Words.class)
class FamousNameAuditIntegrationTest extends ProjectAlertsBase {

    private static final String FOLDER = ImageTextFixtures.folder();

    @DynamicPropertySource
    static void settings(DynamicPropertyRegistry registry) throws IOException {
        registry.add("listing-guard.workspace.assets.directory", () -> FOLDER);
        String shipped = new DefaultResourceLoader().getResource(TrademarkNoiseProperties.RULESET).getContentAsString(StandardCharsets.UTF_8);
        Path file = Files.createTempFile("famous-ruleset", ".yaml");
        Files.writeString(file, shipped.replace(TrademarkRulesetLoader.parse(shipped).noise().listSha256(), NoiseReduction.sha256Of(Set.of("garden", "meadow"))));
        registry.add("listing-guard.trademark.noise-reduction.ruleset", () -> file.toUri().toString());
    }

    @Autowired
    ListingAssets assets;
    @Autowired
    ImageTextReader reader;
    @Autowired
    ListingStatusService statusService;
    @Autowired
    ListingAuditor auditor;
    @Autowired
    AuditContexts contexts;
    @Autowired
    RuleProfileService profiles;
    @Autowired
    RuleCatalog ruleCatalog;
    @Autowired
    TrademarkCheckService trademarks;
    @MockitoBean
    OcrReader ocr;

    @BeforeEach
    void aReadySidecarAndNoCatalog() {
        when(ocr.state()).thenReturn(SidecarState.READY);
        assertThat(runtime.ready()).isFalse();
    }

    private List<String> names(Listing listing) {
        return jdbc.queryForList("SELECT field || ' ' || level || ' ' || mark FROM workspace_listing_finding WHERE listing_id = ? AND rule_id = 'famous_name' "
                + "ORDER BY field, mark", String.class, listing.id());
    }

    private Set<ListingStatusService.Block> blocks(World w, Listing listing) {
        return Set.copyOf(statusService.verdicts(w.client(), List.of(listing.id())).get(listing.id()).blocks());
    }

    @Test
    void aNameIsFoundWithoutACatalogAndHoldsTheListingBackOnlyWhenItIsToFix() {
        World w = world();
        Listing character = inAlpha(w, "FN-1", "Darth Vader mug for dad", "LIVE");
        Listing person = inAlpha(w, "FN-2", "Taylor Swift tour mug", "LIVE");
        Listing plain = inAlpha(w, "FN-3", "Plain ceramic mug", "LIVE");
        audit();

        assertThat(names(character)).containsExactly("title high Darth Vader");
        assertThat(blocks(w, character)).contains(ListingStatusService.Block.HIGH);
        assertThat(names(person)).containsExactly("title medium Taylor Swift");
        assertThat(blocks(w, person)).doesNotContain(ListingStatusService.Block.HIGH);
        assertThat(names(plain)).isEmpty();
        assertThat(jdbc.queryForList("SELECT serial FROM workspace_listing_finding WHERE listing_id = ? AND rule_id = 'famous_name'", String.class, character.id()))
                .containsOnlyNulls();
        // no catalog was asked, and the listing says so
        assertThat(jdbc.queryForObject("SELECT trademark_reason FROM workspace_listing_audit WHERE listing_id = ?", String.class, plain.id())).isEqualTo("WATCHLIST_ONLY");
        assertThat(stateOf(plain)).isEqualTo("INCOMPLETE");
        assertThat(trademarks.available(w.client())).isTrue();
    }

    @Test
    void theAllowlistOfTheProjectApplies() {
        World w = world();
        profiles.addAllowed(actorOf(w.leadA()), w.alpha().id(), "Darth Vader", "synthetic: a licence of this project");
        Listing allowed = inAlpha(w, "FN-4", "Darth Vader mug for dad", "LIVE");
        Listing other = listing(w.team(), w.shopB(), w.templateB(), "FN-5", "Darth Vader mug for dad", w.sellerB().getId(), "LIVE");
        audit();

        assertThat(names(allowed)).isEmpty();
        assertThat(names(other)).containsExactly("title high Darth Vader");
    }

    @Test
    void aDesignIsReadTheSameWay() {
        World w = world();
        Listing listing = inAlpha(w, "FN-6", "Plain ceramic mug", "LIVE");
        assets.add(actorOf(w.owner()), listing.id(), ListingAssets.Kind.DESIGN, ImageTextFixtures.picture(Color.RED));
        when(ocr.read(any())).thenReturn(ImageTextFixtures.reading("BABY", "YODA"));
        for (int i = 0; i < 100 && reader.readNext(); i++) {
            // one picture at a time: the database is shared
        }
        audit();
        assertThat(names(listing)).containsExactly("image_ocr high Baby Yoda");

        ListingAuditor.Env env = auditor.designEnv(w.client(), Marketplace.ETSY, contexts.of(w.client(), "ETSY", null));
        ListingAuditor.DesignDraft draft = auditor.checkDesign(env, "Elvis Presley", UUID.randomUUID(), "DONE", "DALLAS\nCOWBOYS");
        assertThat(draft.findings()).extracting(finding -> finding.field() + " " + finding.level().code() + " " + finding.mark())
                .containsExactly("image_ocr high Dallas Cowboys", "design_text medium Elvis Presley");
        assertThat(draft.findings()).extracting(AuditModels.NewFinding::message).allSatisfy(message -> assertThat(message).contains("tên").doesNotContain("description"));
        // with no catalog a design is never "Ổn"
        assertThat(draft.complete()).isFalse();
    }

    @Test
    void theProfileOfAProjectShowsTheRule() {
        assertThat(ruleCatalog.find("trademark-risk", "ANY", "famous_name")).isPresent();
    }
}
