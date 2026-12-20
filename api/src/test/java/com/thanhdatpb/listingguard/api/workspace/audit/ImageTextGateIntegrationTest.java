package com.thanhdatpb.listingguard.api.workspace.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.when;

import com.thanhdatpb.listingguard.api.workspace.ListingStatusService;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.api.workspace.assets.ImageTextReader;
import com.thanhdatpb.listingguard.api.workspace.assets.ListingAssets;
import com.thanhdatpb.listingguard.api.workspace.assets.ListingAssets.Asset;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectSettings;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectStore;
import com.thanhdatpb.listingguard.image.ocr.OcrReader;
import com.thanhdatpb.listingguard.image.sidecar.SidecarState;
import java.awt.Color;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/** ADR-104: the job reads a picture, the mark in it is a finding of the audit and holds the listing back. The reader is a fake; every mark is made up. */
@TestPropertySource(properties = {"listing-guard.workspace.assets.enabled=true", "listing-guard.ai.sidecar.base-url=http://127.0.0.1:9",
        "listing-guard.workspace.image-text.auto-start=false", "listing-guard.workspace.projects.enabled=true"})
class ImageTextGateIntegrationTest extends AuditIntegrationBase {

    private static final String FOLDER = ImageTextFixtures.folder();

    @DynamicPropertySource
    static void directory(DynamicPropertyRegistry registry) {
        registry.add("listing-guard.workspace.assets.directory", () -> FOLDER);
    }

    @Autowired
    ListingAssets assets;
    @Autowired
    ImageTextReader reader;
    @Autowired
    ListingStatusService statusService;
    @Autowired
    WorkspaceAccess access;
    @Autowired
    ProjectStore projects;
    @MockitoBean
    OcrReader ocr;
    @MockitoSpyBean
    AuditWorker background;

    @BeforeEach
    void aReadySidecar() {
        when(ocr.state()).thenReturn(SidecarState.READY);
    }

    private Listing aListing(Team team, String sku) {
        SellerAccount shop = etsyShop(team, "Shop " + sku);
        return insert(team, shop, etsyTemplate(team, shop), sku, fields("A made up mug", "A plain description.", "gift"), team.memberAccount().getId());
    }

    private Actor admin(Team team) {
        return access.actor(team.admin()).orElseThrow();
    }

    private ListingStatusService.Verdict verdict(Team team, Listing listing) {
        return statusService.verdicts(team.client().getId(), List.of(listing.id())).get(listing.id());
    }

    /** The database is shared, so the job may have pictures of other tests in front of this one. */
    private void readAll() {
        for (int i = 0; i < 100 && reader.readNext(); i++) {
            // one picture at a time
        }
    }

    private List<Map<String, Object>> pictureFindings(Listing listing) {
        return jdbc.queryForList("SELECT rule_id, level, field, mark, message, asset_id FROM workspace_listing_finding "
                + "WHERE listing_id = ? AND field = 'image_ocr' ORDER BY position", listing.id());
    }

    @Test
    void aMarkOnAPictureBlocksUntilThePictureIsGoneAndAnAdminMayOpenTheBlock() {
        Team team = team();
        serve("image", "quorra vale");
        watch(team, "Zorvex Quilt");
        Listing listing = aListing(team, "IT-1");
        Asset kept = assets.add(admin(team), listing.id(), ListingAssets.Kind.DESIGN, ImageTextFixtures.picture(Color.RED));
        audit();
        assertThat(pictureFindings(listing)).singleElement().satisfies(f -> assertThat(f.get("rule_id")).isEqualTo("image_text_unread"));
        assertThat(verdict(team, listing).mayGo()).as("an unread picture does not block").isTrue();

        // a stylised font: the space of the mark is lost
        when(ocr.read(any())).thenReturn(ImageTextFixtures.reading("ZORVEXQUILT"));
        readAll();
        audit();

        assertThat(pictureFindings(listing)).singleElement().satisfies(f -> {
            assertThat(f.get("level")).isEqualTo("high");
            assertThat(f.get("asset_id")).isEqualTo(kept.id());
            assertThat((String) f.get("message")).doesNotContain("description");
        });
        assertThat(verdict(team, listing).blocks()).contains(ListingStatusService.Block.ERROR, ListingStatusService.Block.HIGH);
        assertThat(statusService.markReady(access.actor(team.member()).orElseThrow(), List.of(listing.id()), false, null)).singleElement()
                .satisfies(o -> assertThat(o.result()).isNotEqualTo(ListingStatusService.Result.MOVED));
        assertThat(statusService.markReady(admin(team), List.of(listing.id()), true, "The mark is the seller's own")).singleElement()
                .satisfies(o -> assertThat(o.result()).isEqualTo(ListingStatusService.Result.MOVED_OPENED));

        assets.remove(admin(team), listing.id(), kept.id());
        audit();

        assertThat(pictureFindings(listing)).isEmpty();
        assertThat(verdict(team, listing).blocks()).isEmpty();
    }

    @Test
    void aCatalogMarkWrittenWithoutItsSpaceIsFoundAndAChangeMakesTheAuditOld() {
        Team team = team();
        serve("image", "quorra vale");
        Listing listing = aListing(team, "IT-2");
        audit();
        assertThat(verdict(team, listing).mayGo()).isTrue();

        assets.add(admin(team), listing.id(), ListingAssets.Kind.DESIGN, ImageTextFixtures.picture(Color.BLUE));
        when(ocr.read(any())).thenReturn(ImageTextFixtures.reading("QUORRAVALE"));
        readAll();
        audit();

        assertThat(pictureFindings(listing)).singleElement().satisfies(f -> assertThat((String) f.get("mark")).isEqualToIgnoringCase("quorra vale"));
        jdbc.update("UPDATE workspace_listing_audit SET readings_hash = NULL WHERE listing_id = ?", listing.id());
        assertThat(verdict(team, listing).blocks()).containsExactly(ListingStatusService.Block.UNCHECKED);
    }

    @Test
    void strictListingNeedsAnotherCompleteAuditAfterAnImageIsAdded() {
        doReturn(true).when(background).backgroundAvailable();
        Team team = team();
        var clientId = team.client().getId();
        var project = projects.createProject(clientId, "Strict pictures", "PICTURES", null);
        Listing listing = aListing(team, "IT-STRICT");
        jdbc.update("UPDATE workspace_account SET project_id = ? WHERE client_id = ? AND id = ?", project.id(), clientId, listing.accountId());
        projects.putSetting(clientId, project.id(), ProjectSettings.find(ProjectSettings.TRADEMARK_VERIFICATION).orElseThrow(),
                ProjectSettings.TrademarkVerification.REQUIRE_COMPLETE_CATALOG.name(), team.adminAccount().getId());
        serve("strict-picture", "Unrelatedfictionalmark");
        audit();
        assertThat(verdict(team, listing).mayGo()).isTrue();

        assets.add(admin(team), listing.id(), ListingAssets.Kind.DESIGN, ImageTextFixtures.picture(Color.GREEN));
        assertThat(verdict(team, listing).mandatoryBlock()).isTrue();
        audit();
        assertThat(verdict(team, listing).blocks()).contains(ListingStatusService.Block.TRADEMARK_UNVERIFIED);

        when(ocr.read(any())).thenReturn(ImageTextFixtures.reading("PLAIN FIXTURE TEXT"));
        readAll();
        audit();
        assertThat(verdict(team, listing).mayGo()).isTrue();
    }
}
