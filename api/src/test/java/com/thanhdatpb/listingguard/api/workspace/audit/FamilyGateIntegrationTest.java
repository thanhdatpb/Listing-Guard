package com.thanhdatpb.listingguard.api.workspace.audit;

import static org.assertj.core.api.Assertions.assertThat;

import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ListingStatus;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;

/**
 * The gate of a whole family (ADR-069 §5): the family goes to "ready to export" only when every listing of it passes the gate of ADR-062/067 (or a reason that holds
 * for it), all of them move in one transaction, the screen names the listing that is held back and why, and the status of a family is the parent's.
 */
class FamilyGateIntegrationTest extends FamilyBase {

    private String path(List<Listing> family) {
        return "/console/workspace/families/" + family.get(0).id();
    }

    private List<String> statuses(List<Listing> family) {
        return family.stream().map(l -> fresh(l).status().name()).toList();
    }

    @Test
    void aFamilyNobodyHasCheckedIsHeldBackAndTheScreenNamesEveryListingAndWhy() throws Exception {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon Alpha");
        List<Listing> family = family(w, shop, "MUG-P", 2);
        jdbc.update("DELETE FROM workspace_listing_finding WHERE client_id = ?", w.client());
        jdbc.update("DELETE FROM workspace_listing_audit WHERE client_id = ?", w.client());
        String html = page(w.seller(), path(family) + "?lang=en");
        assertThat(html).contains("id=\"family-gate-list\"").contains("3 listing(s) held back").contains("Not checked (no result for this text)");
        for (Listing listing : family) {
            assertThat(html).contains("href=\"#row-" + listing.id() + "\"");
        }
        MvcResult result = send(w.seller(), path(family) + "/status", "to", "ready");
        assertThat(result.getResponse().getStatus()).isEqualTo(302);
        assertThat(result.getFlashMap().get("error").toString()).contains("3 listing(s) are held back");
        assertThat(statuses(family)).containsOnly("DRAFT");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM workspace_family_save WHERE client_id = ? AND kind = 'STATUS'", Long.class, w.client())).isZero();
    }

    @Test
    void aFamilyWhoseEveryListingPassesGoesReadyAsAWholeAndBackToADraftAsAWhole() throws Exception {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon Alpha");
        List<Listing> family = family(w, shop, "MUG-P", 3);
        audit();
        // the checks of the synthetic file may find things; the gate lets through what has no error and was checked, so make that so for the test
        jdbc.update("UPDATE workspace_listing_audit SET error_count = 0, state = 'CLEAN', trademark_reason = 'RAN' WHERE client_id = ?", w.client());
        String before = page(w.seller(), path(family) + "?lang=en");
        assertThat(before).contains("id=\"family-ready\"").contains("Nothing holds a listing of the family back");
        MvcResult ready = send(w.seller(), path(family) + "/status", "to", "ready");
        assertThat(ready.getFlashMap().get("notice").toString()).contains("The whole family is ready to export");
        assertThat(statuses(family)).containsOnly("READY_TO_EXPORT");
        assertThat(jdbc.queryForMap("SELECT kind, detail, changed FROM workspace_family_save WHERE client_id = ?", w.client()))
                .containsEntry("kind", "STATUS").containsEntry("detail", "READY_TO_EXPORT").containsEntry("changed", 4);
        String after = page(w.seller(), path(family) + "?lang=en");
        assertThat(after).contains("id=\"family-draft-button\"").doesNotContain("id=\"family-ready\"");
        // a ready family is not made ready again
        assertThat(send(w.seller(), path(family) + "/status", "to", "ready").getFlashMap().get("error").toString()).contains("not a draft");
        // and back
        MvcResult draft = send(w.seller(), path(family) + "/status", "to", "draft");
        assertThat(draft.getFlashMap().get("notice").toString()).contains("4 listing(s) moved");
        assertThat(statuses(family)).containsOnly("DRAFT");
    }

    @Test
    void oneListingThatTheGateHoldsBackHoldsBackTheFamilyUntilAReasonOpensItAndOnlyWhoMayOpensIt() throws Exception {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon Alpha");
        List<Listing> family = family(w, shop, "MUG-P", 3);
        watch(w.team(), "Zetamark");
        Listing bad = fresh(family.get(2));
        Map<String, String> typed = new LinkedHashMap<>(bad.data());
        typed.put("item_name", "Zetamark mug");
        editor.save(actorOf(w.seller()), bad.id(), bad.version(), typed);
        audit();
        jdbc.update("UPDATE workspace_listing_audit SET trademark_reason = 'RAN' WHERE client_id = ? AND error_count = 0", w.client());
        jdbc.update("UPDATE workspace_listing_audit SET state = 'CLEAN' WHERE client_id = ? AND error_count = 0", w.client());

        String html = page(w.seller(), path(family) + "?lang=en");
        assertThat(html).contains("1 listing(s) held back").contains("href=\"#row-" + bad.id() + "\"").contains("Has an error");
        // the other listings pass, and still the family does not move
        assertThat(send(w.seller(), path(family) + "/status", "to", "ready").getFlashMap().get("error")).isNotNull();
        assertThat(statuses(family)).containsOnly("DRAFT");
        // a seller may not open the block, whatever they write
        MvcResult seller = send(w.seller(), path(family) + "/status", "to", "ready", "open", "1", "reason", "I know");
        assertThat(seller.getFlashMap().get("error")).isNotNull();
        assertThat(statuses(family)).containsOnly("DRAFT");
        // the lead may, with a reason, and then every listing moves and the reason is kept for the listing it was needed for
        MvcResult lead = send(w.lead(), path(family) + "/status", "to", "ready", "open", "1", "reason", "The mark is ours");
        assertThat(lead.getFlashMap().get("notice").toString()).contains("after the block was opened");
        assertThat(statuses(family)).containsOnly("READY_TO_EXPORT");
        assertThat(jdbc.queryForList("SELECT listing_id FROM workspace_status_override WHERE client_id = ? AND reason = 'The mark is ours'", java.util.UUID.class, w.client()))
                .containsExactly(bad.id());
    }

    @Test
    void aFamilyIsNeverHalfReadyWhenAListingOfItCannotMoveForThePerson() throws Exception {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon Alpha");
        List<Listing> family = family(w, shop, "MUG-P", 3);
        audit();
        jdbc.update("UPDATE workspace_listing_audit SET error_count = 0, state = 'CLEAN', trademark_reason = 'RAN' WHERE client_id = ?", w.client());
        // a child that someone else is responsible for: the seller may not change it, so the family cannot move as a whole
        jdbc.update("UPDATE workspace_listing SET owner_account_id = ? WHERE id = ?", w.otherSeller().getId(), family.get(3).id());
        MvcResult result = send(w.seller(), path(family) + "/status", "to", "ready");
        assertThat(result.getFlashMap().get("error").toString()).contains("could not move as a whole").contains("MUG-P-03");
        assertThat(statuses(family)).containsOnly("DRAFT");
        // the page says the child is not the parent's
        assertThat(page(w.seller(), path(family) + "?lang=en")).contains("id=\"family-divergent\"").contains("1 child(ren) do not have the status or the person responsible of the parent");
    }

    @Test
    void aMemberOfAFamilyIsNeverMadeReadyAloneAndSendingOneToADraftSendsTheFamily() throws Exception {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon Alpha");
        List<Listing> family = family(w, shop, "MUG-P", 2);
        audit();
        jdbc.update("UPDATE workspace_listing_audit SET error_count = 0, state = 'CLEAN', trademark_reason = 'RAN' WHERE client_id = ?", w.client());
        // the bulk "ready" of the list by listing: a child is reported as part of a family and left alone
        MvcResult alone = send(w.seller(), "/console/workspace/status", "listing", family.get(1).id().toString(), "step", "apply");
        assertThat(alone.getResponse().getContentAsString()).contains("A member of a family");
        assertThat(statuses(family)).containsOnly("DRAFT");
        // an Etsy listing, which is no family, goes as it did
        Listing etsy = etsyListing(w, w.seller(), w.alphaShop(), "ETSY-1", "Blue mug", "Plain.", "gift");
        audit();
        assertThat(send(w.seller(), "/console/workspace/status", "listing", etsy.id().toString(), "step", "apply").getResponse().getContentAsString()).doesNotContain("A member of a family");
        // a family that is ready, one child sent back by the old route: the others follow
        jdbc.update("UPDATE workspace_listing SET status = 'READY_TO_EXPORT' WHERE client_id = ? AND account_id = ?", w.client(), shop.id());
        assertThat(send(w.seller(), "/console/workspace/listings/" + family.get(2).id() + "/draft").getResponse().getStatus()).isEqualTo(302);
        assertThat(statuses(family)).containsOnly("DRAFT");
        assertThat(ListingStatus.valueOf("DRAFT")).isNotNull();
    }
}
