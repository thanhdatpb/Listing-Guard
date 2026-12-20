package com.thanhdatpb.listingguard.api.workspace.audit;

import static org.assertj.core.api.Assertions.assertThat;

import com.thanhdatpb.listingguard.api.workspace.ListingCloner;
import com.thanhdatpb.listingguard.api.workspace.ListingEditor;
import com.thanhdatpb.listingguard.api.workspace.ListingHistory;
import com.thanhdatpb.listingguard.api.workspace.ListingStatusService;
import com.thanhdatpb.listingguard.api.workspace.SkuPlan;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** ADR-105: the text printed on the product is checked like the other text, holds the listing back and travels with it. Every mark is made up. */
class DesignTextIntegrationTest extends AuditIntegrationBase {

    @Autowired
    ListingEditor editor;
    @Autowired
    ListingHistory history;
    @Autowired
    ListingCloner cloner;
    @Autowired
    ListingStatusService statusService;
    @Autowired
    WorkspaceAccess access;

    private Listing aListing(Team team, String sku) {
        SellerAccount shop = etsyShop(team, "Shop " + sku);
        Listing inserted = insert(team, shop, etsyTemplate(team, shop), sku, fields("A made up mug", "A plain description.", "gift"),
                team.memberAccount().getId());
        // the editor rebuilds a listing from its columns, so they hold what the standard fields do
        jdbc.update("UPDATE workspace_listing SET data = ?::jsonb WHERE id = ?", "{\"sku\":\"" + sku + "\",\"title\":\"A made up mug\","
                + "\"description\":\"A plain description.\",\"price\":\"19.99\",\"quantity\":\"5\",\"category\":\"Mugs\","
                + "\"who_made\":\"i_did\",\"when_made\":\"made_to_order\"}", inserted.id());
        return reload(team, inserted);
    }

    private Actor admin(Team team) {
        return access.actor(team.admin()).orElseThrow();
    }

    private Actor member(Team team) {
        return access.actor(team.member()).orElseThrow();
    }

    private Listing reload(Team team, Listing listing) {
        return listings.find(team.client().getId(), listing.id()).orElseThrow();
    }

    private Listing type(Team team, Listing listing, String designText) {
        editor.save(member(team), listing.id(), reload(team, listing).version(), Map.of(), designText, null, true);
        return reload(team, listing);
    }

    private ListingStatusService.Verdict verdict(Team team, Listing listing) {
        return statusService.verdicts(team.client().getId(), List.of(listing.id())).get(listing.id());
    }

    private List<Map<String, Object>> designFindings(Listing listing) {
        return jdbc.queryForList("SELECT level, mark, message, span_start, span_end FROM workspace_listing_finding "
                + "WHERE listing_id = ? AND field = 'design_text' ORDER BY position", listing.id());
    }

    @Test
    void aMarkInThePrintedTextIsFoundBlocksAndAnAdminMayOpenTheBlock() {
        Team team = team();
        serve("design", "quorra vale");
        watch(team, "Zorvex Quilt");
        Listing listing = aListing(team, "DT-1");
        audit();
        assertThat(verdict(team, listing).mayGo()).isTrue();

        Listing typed = type(team, listing, "Zorvex Quilt\nsince forever");
        assertThat(typed.designText()).isEqualTo("Zorvex Quilt\nsince forever");
        assertThat(typed.contentHash()).isNotEqualTo(listing.contentHash());
        audit();

        assertThat(designFindings(listing)).isNotEmpty().first().satisfies(f -> {
            assertThat(f.get("level")).isEqualTo("high");
            assertThat((String) f.get("mark")).isEqualToIgnoringCase("Zorvex Quilt");
            assertThat(f.get("span_start")).isNotNull();
            assertThat((String) f.get("message")).contains("chữ in trên thiết kế");
        });
        assertThat(verdict(team, typed).blocks()).contains(ListingStatusService.Block.ERROR, ListingStatusService.Block.HIGH);
        assertThat(statusService.markReady(member(team), List.of(listing.id()), false, null)).singleElement()
                .satisfies(o -> assertThat(o.result()).isNotEqualTo(ListingStatusService.Result.MOVED));
        assertThat(statusService.markReady(admin(team), List.of(listing.id()), true, "The mark is the seller's own")).singleElement()
                .satisfies(o -> assertThat(o.result()).isEqualTo(ListingStatusService.Result.MOVED_OPENED));

        // a catalog mark, without a watchlist entry
        type(team, listing, "QUORRA VALE");
        audit();
        assertThat(designFindings(listing)).isNotEmpty()
                .allSatisfy(f -> assertThat((String) f.get("mark")).isEqualToIgnoringCase("quorra vale"));

        type(team, listing, "");
        audit();
        assertThat(reload(team, listing).designText()).isNull();
        assertThat(designFindings(listing)).isEmpty();
    }

    @Test
    void thePrintedTextComesBackWithAnEarlierVersionAndGoesWithAClone() {
        Team team = team();
        Listing listing = aListing(team, "DT-2");
        Listing first = type(team, listing, "first print");
        Listing second = type(team, listing, "second print");
        // a save that does not send the text keeps it
        editor.save(member(team), listing.id(), second.version(), Map.of());
        assertThat(reload(team, listing).designText()).isEqualTo("second print");

        history.restore(member(team), listing.id(), first.version(), second.version());
        Listing restored = reload(team, listing);
        assertThat(restored.designText()).isEqualTo("first print");
        assertThat(restored.contentHash()).isEqualTo(first.contentHash());

        Listing copy = cloner.clone(member(team), new ListingCloner.Request(restored.accountId(), List.of(restored.id()), false,
                new SkuPlan(SkuPlan.Mode.PATTERN, "", "-C", "", "", null, 0, Map.of()), Map.of(), false)).get(0);
        assertThat(reload(team, copy).designText()).isEqualTo("first print");
    }
}
