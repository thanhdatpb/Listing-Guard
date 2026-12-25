package com.thanhdatpb.listingguard.api.workspace.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.thanhdatpb.listingguard.api.check.CheckRequest;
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
 * ADR-115, ADR-122 and ADR-129 in the workspace, with noise reduction on and no catalog served in the whole class: the names, slogans and nicknames of the scanner's own lists
 * are found in the listing fields, in the text of a design and in the check of a design, and the allowlist of a project applies to them. The reader is a fake.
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
        // an everyday word that is also a famous name: to look at, and it holds nothing back (ADR-138)
        Listing everyday = inAlpha(w, "FN-8", "Frozen treats mug", "LIVE");
        audit();

        assertThat(names(character)).containsExactly("title high Darth Vader");
        assertThat(blocks(w, character)).contains(ListingStatusService.Block.HIGH);
        assertThat(names(person)).containsExactly("title high Taylor Swift");
        assertThat(blocks(w, person)).contains(ListingStatusService.Block.HIGH);
        assertThat(names(everyday)).containsExactly("title medium Frozen");
        assertThat(blocks(w, everyday)).doesNotContain(ListingStatusService.Block.HIGH);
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
                .containsExactly("design_text high Elvis Presley", "image_ocr high Dallas Cowboys");
        assertThat(draft.findings()).extracting(AuditModels.NewFinding::message).allSatisfy(message -> assertThat(message).contains("tên").doesNotContain("description"));
        // with no catalog a design is never "Ổn"
        assertThat(draft.complete()).isFalse();
    }

    /** ADR-122: a phrase people also say in ordinary English blocks nothing until its owner is named, here in another field of the same listing. */
    @Test
    void aSloganIsToFixAndAnOrdinaryPhraseIsToLookAt() {
        World w = world();
        Listing slogan = inAlpha(w, "SN-1", "Just Do It mug", "LIVE");
        Listing phrase = inAlpha(w, "SN-2", "Who dat mug", "LIVE");
        Listing named = inAlpha(w, "SN-3", "Who dat mug for a football fan", "LIVE");
        audit();

        assertThat(names(slogan)).containsExactly("title high Just Do It");
        assertThat(blocks(w, slogan)).contains(ListingStatusService.Block.HIGH);
        assertThat(names(phrase)).containsExactly("title medium Who Dat");
        assertThat(blocks(w, phrase)).doesNotContain(ListingStatusService.Block.HIGH);
        assertThat(names(named)).containsExactly("title high Who Dat");
    }

    @Test
    void theAllowlistAppliesToASloganInTheListingAndOnThePicture() {
        World w = world();
        profiles.addAllowed(actorOf(w.leadA()), w.alpha().id(), "Dub Nation", "synthetic: a licence of this project");
        Listing allowed = inAlpha(w, "SN-4", "Dub Nation mug", "LIVE");
        Listing other = listing(w.team(), w.shopB(), w.templateB(), "SN-5", "Dub Nation mug", w.sellerB().getId(), "LIVE");
        for (Listing listing : List.of(allowed, other)) {
            assets.add(actorOf(w.owner()), listing.id(), ListingAssets.Kind.DESIGN, ImageTextFixtures.picture(Color.BLUE));
        }
        when(ocr.read(any())).thenReturn(ImageTextFixtures.reading("DUB", "NATION"));
        for (int i = 0; i < 100 && reader.readNext(); i++) {
            // one picture at a time: the database is shared
        }
        audit();

        assertThat(names(allowed)).isEmpty();
        assertThat(names(other)).containsExactly("image_ocr high Dub Nation", "title high Dub Nation");
    }

    @Test
    void aPhrasePrintedOnADesignHasTheSameLevels() {
        World w = world();
        ListingAuditor.Env env = auditor.designEnv(w.client(), Marketplace.ETSY, contexts.of(w.client(), "ETSY", null));

        assertThat(auditor.checkDesign(env, "Chillin with my peeps", UUID.randomUUID(), "DONE", "GOT\nMILK").findings())
                .extracting(finding -> finding.field() + " " + finding.level().code() + " " + finding.mark()).containsExactly("image_ocr high Got Milk", "design_text medium Peeps");
        // the typed text and the text read on the picture belong to one design: the cue may stand in either
        assertThat(auditor.checkDesign(env, "Chillin with my peeps", UUID.randomUUID(), "DONE", "MARSHMALLOW").findings())
                .extracting(finding -> finding.field() + " " + finding.level().code() + " " + finding.mark()).containsExactly("design_text high Peeps");
    }

    /** The word that says whose phrase it is stands in the title, the phrase on the picture: one listing. */
    @Test
    void aCueInTheListingCountsForAPhraseOnItsPicture() {
        World w = world();
        Listing named = inAlpha(w, "SN-6", "Mug for a football fan", "LIVE");
        Listing plain = inAlpha(w, "SN-7", "Mug for a coffee fan", "LIVE");
        for (Listing listing : List.of(named, plain)) {
            assets.add(actorOf(w.owner()), listing.id(), ListingAssets.Kind.DESIGN, ImageTextFixtures.picture(Color.GREEN));
        }
        when(ocr.read(any())).thenReturn(ImageTextFixtures.reading("WHO", "DAT"));
        for (int i = 0; i < 100 && reader.readNext(); i++) {
            // one picture at a time: the database is shared
        }
        audit();

        assertThat(names(named)).containsExactly("image_ocr high Who Dat");
        assertThat(names(plain)).containsExactly("image_ocr medium Who Dat");
    }

    /** One listing is one place to look for the owner of a phrase: its other pictures count as its fields do. */
    @Test
    void aCueOnAPictureCountsForTheTypedTextAndForAnotherPicture() {
        World w = world();
        Listing listing = inAlpha(w, "SN-8", "Plain ceramic mug", "LIVE");
        jdbc.update("UPDATE workspace_listing SET design_text = 'Chillin with my peeps' WHERE id = ?", listing.id());
        for (List<String> lines : List.of(List.of("WHO", "DAT"), List.of("MARSHMALLOW", "FOOTBALL"))) {
            boolean cue = lines.contains("FOOTBALL");
            assets.add(actorOf(w.owner()), listing.id(), ListingAssets.Kind.DESIGN, ImageTextFixtures.picture(cue ? Color.PINK : Color.CYAN));
            when(ocr.read(any())).thenReturn(ImageTextFixtures.reading(lines.toArray(String[]::new)));
            for (int i = 0; i < 100 && reader.readNext(); i++) {
                // one picture at a time: the database is shared
            }
            audit();
            String level = cue ? "high" : "medium";
            assertThat(names(listing)).containsExactly("design_text " + level + " Peeps", "image_ocr " + level + " Who Dat");
        }
    }

    private void type(Listing listing, String text) {
        jdbc.update("UPDATE workspace_listing SET design_text = ? WHERE id = ?", text, listing.id());
    }

    /** ADR-129: a character or a team in one text of the listing, what says whose name it is in another one, whichever of the two is the typed text. */
    @Test
    void aCueAnywhereInTheListingCountsForACharacterAndATeam() {
        World w = world();
        Listing characterTyped = inAlpha(w, "NC-1", "Disney birthday mug", "LIVE");
        type(characterTyped, "BELLE");
        Listing cueTyped = inAlpha(w, "NC-2", "Belle birthday mug", "LIVE");
        type(cueTyped, "DISNEY PRINCESS PARTY");
        Listing nameOnly = inAlpha(w, "NC-3", "Belle birthday mug", "LIVE");
        type(nameOnly, "BELLE");
        Listing teamTyped = inAlpha(w, "NC-4", "Mug for a football dad", "LIVE");
        type(teamTyped, "GIANTS");
        Listing sportTyped = inAlpha(w, "NC-5", "Giants mug for dad", "LIVE");
        type(sportTyped, "FOOTBALL SEASON");
        audit();

        // the owner is a well-known name too, and to fix
        assertThat(names(characterTyped)).contains("design_text high Belle").allMatch(name -> name.endsWith("Belle") || name.endsWith("Disney"));
        assertThat(names(cueTyped)).contains("title high Belle");
        assertThat(blocks(w, cueTyped)).contains(ListingStatusService.Block.HIGH);
        assertThat(names(nameOnly)).isEmpty();
        assertThat(names(teamTyped)).containsExactly("design_text high New York Giants");
        assertThat(names(sportTyped)).containsExactly("title high New York Giants");
    }

    /** The typed text is part of what a check of the fields is only as far as it can change it: the words of the lists, never the text. */
    @Test
    void theAnalysisOfTheFieldsChangesWithTheCuesOfTheTypedTextOnly() {
        World w = world();
        CheckRequest fields = new CheckRequest("ETSY", JsonNodeFactory.instance.objectNode().put("title", "Belle birthday mug"));
        var none = trademarks.checkListing(w.client(), w.alpha().id(), fields, Set.of(), null);
        var plain = trademarks.checkListing(w.client(), w.alpha().id(), fields, Set.of(), "Best grandma ever, says Belle");
        var disney = trademarks.checkListing(w.client(), w.alpha().id(), fields, Set.of(), "Disney princess party");
        var reworded = trademarks.checkListing(w.client(), w.alpha().id(), fields, Set.of(), "A DISNEY PRINCESS turns six");

        assertThat(none.findings()).isEmpty();
        assertThat(plain.analysisVersion()).isEqualTo(none.analysisVersion());
        assertThat(disney.analysisVersion()).isNotEqualTo(none.analysisVersion());
        assertThat(disney.findings()).singleElement().satisfies(finding -> assertThat(finding.mark()).isEqualTo("Belle"));
        assertThat(reworded.analysisVersion()).isEqualTo(disney.analysisVersion());
        assertThat(trademarks.evaluateListing(w.client(), w.alpha().id(), fields, Set.of(), "Disney princess party").findings()).hasSize(1);
        assertThat(trademarks.evaluateListing(w.client(), w.alpha().id(), fields, Set.of(), "Best grandma ever").findings()).isEmpty();
    }

    /** The typed text and the text read on the picture belong to one design. */
    @Test
    void aCueAnywhereOnADesignCountsForACharacterAndATeam() {
        World w = world();
        ListingAuditor.Env env = auditor.designEnv(w.client(), Marketplace.ETSY, contexts.of(w.client(), "ETSY", null));

        assertThat(auditor.checkDesign(env, "Belle", UUID.randomUUID(), "DONE", "DISNEY\nPRINCESS").findings())
                .extracting(finding -> finding.field() + " " + finding.level().code() + " " + finding.mark()).contains("design_text high Belle");
        assertThat(auditor.checkDesign(env, "Football Sunday", UUID.randomUUID(), "DONE", "GIANTS").findings())
                .extracting(finding -> finding.field() + " " + finding.level().code() + " " + finding.mark()).containsExactly("image_ocr high New York Giants");
        assertThat(auditor.checkDesign(env, "Belle", UUID.randomUUID(), "DONE", "BELLE").findings()).isEmpty();
    }

    /** ADR-129: "barca" is a boat in Spanish, so the word alone no longer holds a listing back. */
    @Test
    void aWordWithAnotherSenseDoesNotHoldTheListingBack() {
        World w = world();
        Listing boat = inAlpha(w, "NC-6", "Taza paseo en barca", "LIVE");
        Listing club = inAlpha(w, "NC-7", "Barca soccer mug", "LIVE");
        audit();

        assertThat(names(boat)).containsExactly("title medium Barça");
        assertThat(blocks(w, boat)).doesNotContain(ListingStatusService.Block.HIGH);
        assertThat(names(club)).containsExactly("title high Barça");
        assertThat(blocks(w, club)).contains(ListingStatusService.Block.HIGH);
    }

    @Test
    void theProfileOfAProjectShowsTheRule() {
        assertThat(ruleCatalog.find("trademark-risk", "ANY", "famous_name")).isPresent();
    }
}
