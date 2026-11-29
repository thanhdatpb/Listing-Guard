package com.thanhdatpb.listingguard.api.workspace.audit;

import static org.assertj.core.api.Assertions.assertThat;

import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyModels.FamilyConflict;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyModels.RowFailure;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyModels.RowInput;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;

/**
 * The save of a whole family (ADR-069 §3): one transaction under the lock of the account, a listing that does not change is not written, each listing that changes goes
 * through the editor (its version, its history, its event), two people saving the same family are told which cells collide, and the status of the family is the parent's.
 */
class FamilySaveIntegrationTest extends FamilyBase {

    private String grid(Listing listing, String key) {
        return "v." + listing.id() + "." + key;
    }

    private long saves(World w) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM workspace_family_save WHERE client_id = ?", Long.class, w.client());
    }

    @Test
    void aSaveWritesEveryListingThatChangedInOneSaveAndLeavesTheOthersAsTheyWere() throws Exception {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon Alpha");
        List<Listing> family = family(w, shop, "MUG-P", 4);
        String path = "/console/workspace/families/" + family.get(0).id();
        long[] versions = family.stream().mapToLong(l -> fresh(l).version()).toArray();
        long[] history = family.stream().mapToLong(this::historyRows).toArray();

        MvcResult result = send(w.seller(), path, join(versions(family), grid(family.get(1), "item_name"), "Plain mug - Red", grid(family.get(3), "item_name"), "Plain mug - Green",
                grid(family.get(2), "item_name"), fresh(family.get(2)).data().get("item_name")));
        assertThat(result.getResponse().getStatus()).isEqualTo(302);
        assertThat(result.getResponse().getRedirectedUrl()).startsWith(path);
        assertThat(result.getFlashMap().get("notice").toString()).contains("2 listing(s) written").contains("3 left as they were");

        // the end state in the database: two listings written once each, three untouched
        for (int i = 0; i < family.size(); i++) {
            boolean written = i == 1 || i == 3;
            assertThat(fresh(family.get(i)).version()).as(family.get(i).sku()).isEqualTo(versions[i] + (written ? 1 : 0));
            assertThat(historyRows(family.get(i))).as("history of " + family.get(i).sku()).isEqualTo(history[i] + (written ? 1 : 0));
        }
        assertThat(fresh(family.get(1)).title()).isEqualTo("Plain mug - Red");
        assertThat(fresh(family.get(3)).title()).isEqualTo("Plain mug - Green");
        assertThat(fresh(family.get(1)).data()).containsEntry("item_name", "Plain mug - Red");
        // one save, which the history of both says it belongs to
        Map<String, Object> save = jdbc.queryForMap("SELECT id, kind, changed, unchanged, parent_sku, saved_by FROM workspace_family_save WHERE client_id = ?", w.client());
        assertThat(save).containsEntry("kind", "SAVE").containsEntry("changed", 2).containsEntry("unchanged", 3).containsEntry("parent_sku", "MUG-P")
                .containsEntry("saved_by", w.seller().getId());
        assertThat(jdbc.queryForList("SELECT listing_id FROM workspace_listing_history WHERE family_save_id = ? ORDER BY listing_id", UUID.class, save.get("id")))
                .containsExactlyInAnyOrder(family.get(1).id(), family.get(3).id());
        // the audit hears of each listing that was written, and only of those: after it ran, its result is of the new text
        audit();
        for (int i : new int[] {1, 3}) {
            assertThat(jdbc.queryForObject("SELECT listing_version FROM workspace_listing_audit WHERE listing_id = ?", Long.class, family.get(i).id()))
                    .as("audit of " + family.get(i).sku()).isEqualTo(versions[i] + 1);
        }
    }

    @Test
    void aSaveThatChangesNothingWritesNothing() throws Exception {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon Alpha");
        List<Listing> family = family(w, shop, "MUG-P", 3);
        long[] versions = family.stream().mapToLong(l -> fresh(l).version()).toArray();
        long[] history = family.stream().mapToLong(this::historyRows).toArray();
        long before = saves(w);
        // the grid posts every cell: here they are what is stored, with the line breaks a browser sends
        List<String> cells = new java.util.ArrayList<>(versions(family));
        for (Listing listing : family) {
            cells.add(grid(listing, "item_name"));
            cells.add(fresh(listing).data().get("item_name"));
            cells.add(grid(listing, "product_description"));
            cells.add(fresh(listing).data().get("product_description").replace("\n", "\r\n"));
        }
        MvcResult result = send(w.seller(), "/console/workspace/families/" + family.get(0).id(), cells.toArray(String[]::new));
        assertThat(result.getResponse().getStatus()).isEqualTo(302);
        assertThat(result.getFlashMap().get("notice").toString()).contains("Nothing was changed");
        for (int i = 0; i < family.size(); i++) {
            assertThat(fresh(family.get(i)).version()).isEqualTo(versions[i]);
            assertThat(historyRows(family.get(i))).isEqualTo(history[i]);
        }
        assertThat(saves(w)).isEqualTo(before);
    }

    @Test
    void oneListingThatCannotBeSavedStopsTheWholeSaveAndNothingOfItIsWritten() throws Exception {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon Alpha");
        List<Listing> family = family(w, shop, "MUG-P", 3);
        long[] versions = family.stream().mapToLong(l -> fresh(l).version()).toArray();
        long before = saves(w);
        // the first child is fine; the second names a parent that is not there, which only the write itself finds out, after the first was written
        Map<String, String> good = Map.of("item_name", "Plain mug - Red");
        Map<String, String> bad = Map.of("item_name", "Plain mug - Blue", "parent_sku", "NOPE-P");
        List<RowInput> inputs = List.of(new RowInput(family.get(1).id(), versions[1], good), new RowInput(family.get(2).id(), versions[2], bad));
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> families.save(actorOf(w.seller()), family.get(0).id(), inputs)).isInstanceOfSatisfying(RowFailure.class,
                failure -> {
                    assertThat(failure.sku()).isEqualTo("MUG-P-02");
                    assertThat(failure.code()).isEqualTo("parent.missing");
                });
        for (int i = 0; i < family.size(); i++) {
            assertThat(fresh(family.get(i)).version()).as(family.get(i).sku()).isEqualTo(versions[i]);
        }
        assertThat(fresh(family.get(1)).title()).isEqualTo("Plain mug Red S1");
        assertThat(saves(w)).isEqualTo(before);
        // and in the page: a 422 that names the listing, with what the person typed still in the grid
        MvcResult result = send(w.seller(), "/console/workspace/families/" + family.get(0).id(), join(versions(family), grid(family.get(1), "item_name"), "Plain mug - Red",
                grid(family.get(2), "item_name"), "x".repeat(32_768)));
        assertThat(result.getResponse().getStatus()).isEqualTo(422);
        assertThat(result.getResponse().getContentAsString()).contains("MUG-P-02 cannot be saved").contains("Plain mug - Red");
        assertThat(fresh(family.get(1)).version()).isEqualTo(versions[1]);
    }

    @Test
    void twoPeopleSavingTheSameFamilyAreToldWhichCellsCollideAndNothingIsWritten() throws Exception {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon Alpha");
        List<Listing> family = family(w, shop, "MUG-P", 3);
        String path = "/console/workspace/families/" + family.get(0).id();
        String opened = page(w.seller(), path);
        List<String> pairs = versions(family);
        // while the page is open the lead changes the second child's title
        Listing second = fresh(family.get(2));
        Map<String, String> theirs = new LinkedHashMap<>(second.data());
        theirs.put("item_name", "Their title");
        editor.save(actorOf(w.lead()), second.id(), second.version(), theirs);

        // the seller saves the first and the second child
        long first = fresh(family.get(1)).version();
        MvcResult result = send(w.seller(), path, join(pairs, grid(family.get(1), "item_name"), "My first", grid(family.get(2), "item_name"), "My second"));
        assertThat(result.getResponse().getStatus()).isEqualTo(409);
        String html = result.getResponse().getContentAsString();
        assertThat(html).contains("id=\"family-conflict\"").contains("MUG-P-02").contains("Their title").contains("My second");
        // the first child, which nobody else touched, was not written either: it is all or nothing
        assertThat(fresh(family.get(1)).version()).isEqualTo(first);
        assertThat(fresh(family.get(1)).title()).isEqualTo("Plain mug Red S1");
        assertThat(fresh(family.get(2)).title()).isEqualTo("Their title");
        // what the person typed is still in the form, and the versions are the old ones, so a second try is refused until they reload
        assertThat(html).contains("My first").contains("name=\"ver." + family.get(2).id() + "\" value=\"" + second.version() + "\"");
        assertThat(opened).contains("name=\"ver." + family.get(2).id() + "\" value=\"" + second.version() + "\"");
        assertThat(send(w.seller(), path, join(pairs, grid(family.get(2), "item_name"), "My second")).getResponse().getStatus()).isEqualTo(409);
    }

    @Test
    void aListingThatSomeoneElseSavedAndThePersonDidNotTouchIsNotAConflictAndIsNotOverwritten() throws Exception {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon Alpha");
        List<Listing> family = family(w, shop, "MUG-P", 3);
        String path = "/console/workspace/families/" + family.get(0).id();
        List<String> pairs = versions(family);
        String basis = fresh(family.get(2)).data().get("item_name");
        Listing second = fresh(family.get(2));
        Map<String, String> theirs = new LinkedHashMap<>(second.data());
        theirs.put("item_name", "Their title");
        editor.save(actorOf(w.lead()), second.id(), second.version(), theirs);
        // the grid posts the second child's old title (the person did not touch it) and a new one for the first
        MvcResult result = send(w.seller(), path, join(pairs, grid(family.get(1), "item_name"), "My first", grid(family.get(2), "item_name"), basis));
        assertThat(result.getResponse().getStatus()).isEqualTo(302);
        assertThat(fresh(family.get(1)).title()).isEqualTo("My first");
        assertThat(fresh(family.get(2)).title()).isEqualTo("Their title");
        assertThat(fresh(family.get(2)).version()).isEqualTo(second.version() + 1);
    }

    @Test
    void theServiceListsEveryCollidingListingNotOnlyTheFirst() throws Exception {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon Alpha");
        List<Listing> family = family(w, shop, "MUG-P", 3);
        List<RowInput> inputs = new java.util.ArrayList<>();
        for (Listing child : family.subList(1, 4)) {
            Listing now = fresh(child);
            inputs.add(new RowInput(now.id(), now.version(), Map.of("item_name", "Mine " + child.sku())));
            Map<String, String> theirs = new LinkedHashMap<>(now.data());
            theirs.put("item_name", "Theirs " + child.sku());
            editor.save(actorOf(w.lead()), now.id(), now.version(), theirs);
        }
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> families.save(actorOf(w.seller()), family.get(0).id(), inputs)).isInstanceOfSatisfying(FamilyConflict.class,
                conflict -> assertThat(conflict.rows()).extracting(row -> row.sku()).containsExactly("MUG-P-01", "MUG-P-02", "MUG-P-03"));
    }

    @Test
    void aFamilyThatWasReadyIsADraftAgainAsAWholeWhenOneListingChanges() throws Exception {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon Alpha");
        List<Listing> family = family(w, shop, "MUG-P", 3);
        jdbc.update("UPDATE workspace_listing SET status = 'READY_TO_EXPORT' WHERE client_id = ? AND account_id = ?", w.client(), shop.id());
        MvcResult result = send(w.seller(), "/console/workspace/families/" + family.get(0).id(), join(versions(family), grid(family.get(2), "item_name"), "Changed"));
        assertThat(result.getResponse().getStatus()).isEqualTo(302);
        assertThat(result.getFlashMap().get("notice").toString()).contains("draft again");
        for (Listing listing : family) {
            assertThat(fresh(listing).status().name()).as(listing.sku()).isEqualTo("DRAFT");
        }
        assertThat(fresh(family.get(2)).title()).isEqualTo("Changed");
        // the other editor of a listing of a family keeps the same rule: a child saved on its own sends the family back
        jdbc.update("UPDATE workspace_listing SET status = 'READY_TO_EXPORT' WHERE client_id = ? AND account_id = ?", w.client(), shop.id());
        Listing child = fresh(family.get(1));
        Map<String, String> typed = new LinkedHashMap<>(child.data());
        typed.put("item_name", "Edited alone");
        editor.save(actorOf(w.seller()), child.id(), child.version(), typed);
        for (Listing listing : family) {
            assertThat(fresh(listing).status().name()).as(listing.sku()).isEqualTo("DRAFT");
        }
        // an exported family that is edited stays exported (it needs to be exported again): the status is not touched
        jdbc.update("UPDATE workspace_listing SET status = 'EXPORTED', exported_hash = content_hash WHERE client_id = ? AND account_id = ?", w.client(), shop.id());
        Listing exported = fresh(family.get(1));
        typed = new LinkedHashMap<>(exported.data());
        typed.put("item_name", "Edited after the export");
        editor.save(actorOf(w.seller()), exported.id(), exported.version(), typed);
        for (Listing listing : family) {
            assertThat(fresh(listing).status().name()).as(listing.sku()).isEqualTo("EXPORTED");
        }
    }

    @Test
    void theHistoryOfTheFamilyListsItsSavesAndWhatEachChangedInEachChild() throws Exception {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon Alpha");
        List<Listing> family = family(w, shop, "MUG-P", 3);
        String path = "/console/workspace/families/" + family.get(0).id();
        send(w.seller(), path, join(versions(family), grid(family.get(1), "item_name"), "First title", grid(family.get(3), "product_description"), "A new description"));
        send(w.seller(), path, join(versions(family), grid(family.get(2), "item_name"), "Second title"));
        UUID first = jdbc.queryForObject("SELECT id FROM workspace_family_save WHERE client_id = ? ORDER BY saved_at, id LIMIT 1", UUID.class, w.client());
        String list = page(w.seller(), path + "/history?lang=en");
        assertThat(list).contains("id=\"family-history-table\"").contains("/history/" + first);
        String detail = page(w.seller(), path + "/history/" + first + "?lang=en");
        assertThat(detail).contains("id=\"family-history-detail\"").contains("MUG-P-01").contains("MUG-P-03").contains("First title").contains("A new description")
                .contains("Plain mug Red S1").doesNotContain("MUG-P-02</code>");
        // another save of this client is not one of this family
        assertThat(status(w.seller(), path + "/history/" + UUID.randomUUID())).isEqualTo(404);
        assertThat(status(w.outsider(), path + "/history")).isEqualTo(404);
    }

    @Test
    void thePersonResponsibleIsOneForTheWholeFamilyAndOnlyWhoMayChangeItChangesIt() throws Exception {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon Alpha");
        List<Listing> family = family(w, shop, "MUG-P", 3);
        String path = "/console/workspace/families/" + family.get(0).id();
        assertThat(send(w.seller(), path + "/owner", "owner", w.otherSeller().getId().toString()).getResponse().getStatus()).isEqualTo(403);
        assertThat(send(w.outsider(), path + "/owner", "owner", w.otherSeller().getId().toString()).getResponse().getStatus()).isEqualTo(404);
        MvcResult result = send(w.lead(), path + "/owner", "owner", w.otherSeller().getId().toString());
        assertThat(result.getResponse().getStatus()).isEqualTo(302);
        for (Listing listing : family) {
            assertThat(fresh(listing).ownerAccountId()).as(listing.sku()).isEqualTo(w.otherSeller().getId());
        }
        assertThat(jdbc.queryForObject("SELECT changed FROM workspace_family_save WHERE client_id = ? AND kind = 'OWNER'", Integer.class, w.client())).isEqualTo(4);
        // a person who may not be responsible in the project is refused, and nobody changes
        MvcResult refused = send(w.lead(), path + "/owner", "owner", w.outsider().getId().toString());
        assertThat(refused.getFlashMap().get("error")).isNotNull();
        assertThat(fresh(family.get(2)).ownerAccountId()).isEqualTo(w.otherSeller().getId());
    }

    @Test
    void cloningAFamilyOpensTheNewFamily() throws Exception {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon Alpha");
        List<Listing> family = family(w, shop, "MUG-P", 3);
        MvcResult preview = send(w.seller(), "/console/workspace/clone/preview", "listing", family.get(0).id().toString(), "family", "1", "suffix", "-C");
        assertThat(preview.getResponse().getStatus()).isEqualTo(200);
        assertThat(preview.getResponse().getContentAsString()).contains("MUG-P-C").contains("MUG-P-01-C");
        MvcResult done = send(w.seller(), "/console/workspace/clone/commit", "listing", family.get(0).id().toString(), "family", "1", "suffix", "-C");
        assertThat(done.getResponse().getStatus()).isEqualTo(302);
        Listing clone = bySku(w.team(), shop, "MUG-P-C");
        assertThat(done.getResponse().getRedirectedUrl()).isEqualTo("/console/workspace/families/" + clone.id());
        String html = page(w.seller(), done.getResponse().getRedirectedUrl());
        assertThat(html).contains("MUG-P-01-C").contains("MUG-P-02-C").contains("MUG-P-03-C").contains("3 children");
        assertThat(bySku(w.team(), shop, "MUG-P-02-C").parentSku()).isEqualTo("MUG-P-C");
    }
}
