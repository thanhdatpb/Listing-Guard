package com.thanhdatpb.listingguard.api.workspace.audit;

import static org.assertj.core.api.Assertions.assertThat;

import com.thanhdatpb.listingguard.api.workspace.ListingStatusService;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.api.workspace.assets.ImageTextReader;
import com.thanhdatpb.listingguard.api.workspace.assets.ListingAssets;
import java.awt.Color;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;

/** ADR-104 with the pictures on and no AI sidecar: nothing is read, the listing says so and is not held back by it. */
@TestPropertySource(properties = {"listing-guard.workspace.assets.enabled=true"})
class ImageTextOffIntegrationTest extends AuditIntegrationBase {

    private static final String FOLDER = ImageTextFixtures.folder();

    @DynamicPropertySource
    static void directory(DynamicPropertyRegistry registry) {
        registry.add("listing-guard.workspace.assets.directory", () -> FOLDER);
    }

    @Autowired
    ListingAssets assets;
    @Autowired
    ListingStatusService statusService;
    @Autowired
    WorkspaceAccess access;
    @Autowired
    ObjectProvider<ImageTextReader> reader;

    @Test
    void anUnreadPictureIsANoteAndNoBlock() {
        Team team = team();
        serve("image-off", "quorra vale");
        SellerAccount shop = etsyShop(team, "Shop off");
        Listing listing = insert(team, shop, etsyTemplate(team, shop), "IT-3", fields("A made up mug", "A plain description.", "gift"),
                team.memberAccount().getId());
        assets.add(access.actor(team.admin()).orElseThrow(), listing.id(), ListingAssets.Kind.DESIGN, ImageTextFixtures.picture(Color.GREEN));
        audit();

        assertThat(reader.getIfAvailable()).isNull();
        assertThat(findingsOf(listing)).filteredOn(f -> "image_ocr".equals(f.get("field"))).singleElement()
                .satisfies(f -> assertThat(f.get("rule_id")).isEqualTo("image_text_unread"));
        assertThat(stateOf(listing)).isEqualTo("WARNING");
        assertThat(statusService.verdicts(team.client().getId(), List.of(listing.id())).get(listing.id()).mayGo()).isTrue();
    }
}
