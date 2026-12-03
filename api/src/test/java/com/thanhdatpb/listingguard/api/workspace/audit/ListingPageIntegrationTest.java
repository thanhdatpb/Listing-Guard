package com.thanhdatpb.listingguard.api.workspace.audit;

import static com.thanhdatpb.listingguard.api.console.ConsoleTestSupport.signedIn;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.thanhdatpb.listingguard.api.console.ConsoleAccount;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;

/**
 * The unified page of a listing (ADR-068) with the projects, the rule profiles and the page on: who sees what, the old edit address, saving, a conflict and the way
 * to the next listing of the list that was opened. Everything is read from the page and from the database at the end.
 */
class ListingPageIntegrationTest extends ListingPageBase {

    private String page(ConsoleAccount who, String path) throws Exception {
        MvcResult result = mvc.perform(get(path).with(signedIn(userOf(who)))).andReturn();
        assertThat(result.getResponse().getStatus()).as(path).isEqualTo(200);
        return result.getResponse().getContentAsString();
    }

    private int status(ConsoleAccount who, String path) throws Exception {
        return mvc.perform(get(path).with(signedIn(userOf(who)))).andReturn().getResponse().getStatus();
    }

    @Test
    void anEtsyListingIsReadAndEditedOnOnePageThatNamesItsProjectAccountAndBrand() throws Exception {
        World w = world();
        Listing listing = etsyListing(w, w.seller(), w.alphaShop(), "MUG-1", "Blue mug for mom", "A plain description.", "gift, mug");
        String html = page(w.seller(), "/console/workspace/listings/" + listing.id());
        assertThat(html).contains("id=\"listing-form\"").contains("id=\"listing-save\"").contains("name=\"v.title\"").contains("Blue mug for mom");
        assertThat(html).contains("Alpha").contains("Alpha Shop").contains("Zeta Brand");
        // the brand is a fact of the account, not a field of the form
        assertThat(html).doesNotContain("name=\"v.brand");
        assertThat(html).contains("id=\"findings-panel\"").contains("id=\"listing-gate\"");
        assertThat(html).doesNotContain("detail-edit");
        // the place kept for the review flow of a later change prints nothing today
        assertThat(html).doesNotContain("review-slot");
    }

    @Test
    void thePageSpeaksEnglishAndVietnameseAndBothHaveTheSameParts() throws Exception {
        World w = world();
        Listing listing = etsyListing(w, w.seller(), w.alphaShop(), "MUG-L", "Blue mug", "Plain.", "gift");
        String path = "/console/workspace/listings/" + listing.id();
        String english = page(w.seller(), path + "?lang=en");
        String vietnamese = page(w.seller(), path + "?lang=vi");
        assertThat(english).contains("lang=\"en\"").contains(">Save<").contains(">Test<").contains("Ready to export").contains("Findings");
        assertThat(vietnamese).contains("lang=\"vi\"").contains(">Lưu<").contains(">Kiểm thử<").contains("Sẵn sàng xuất").contains("Phát hiện");
        // the same ids and the same fields in both
        for (String part : new String[] {"id=\"listing-form\"", "id=\"listing-gate\"", "id=\"findings-panel\"", "id=\"listing-save\"", "id=\"listing-check\"", "name=\"v.title\"", "id=\"listing-aside\""}) {
            assertThat(english).as("English " + part).contains(part);
            assertThat(vietnamese).as("Vietnamese " + part).contains(part);
        }
        // no English sentence of the page is left in the Vietnamese one
        assertThat(vietnamese).doesNotContain("Edit the columns of the template here").doesNotContain("No previous listing");
    }

    @Test
    void theOldEditAddressGoesToThePageAndKeepsItsQuery() throws Exception {
        World w = world();
        Listing listing = etsyListing(w, w.seller(), w.alphaShop(), "MUG-2", "Red mug", "Plain.", "gift");
        MvcResult result = mvc.perform(get("/console/workspace/listings/" + listing.id() + "/edit?status=DRAFT&q=Red").with(signedIn(userOf(w.seller())))).andReturn();
        assertThat(result.getResponse().getStatus()).isEqualTo(302);
        assertThat(result.getResponse().getRedirectedUrl()).isEqualTo("/console/workspace/listings/" + listing.id() + "?status=DRAFT&q=Red");
    }

    @Test
    void whatEachRoleMayDoWithTheForm() throws Exception {
        World w = world();
        Listing mine = etsyListing(w, w.seller(), w.alphaShop(), "MUG-3", "Green mug", "Plain.", "gift");
        String path = "/console/workspace/listings/" + mine.id();
        // the person responsible, the lead and the owner of the client edit at once
        assertThat(page(w.seller(), path)).contains("id=\"listing-save\"").doesNotContain("id=\"edit-readonly\"");
        assertThat(page(w.lead(), path)).contains("id=\"listing-save\"");
        assertThat(page(w.owner(), path)).contains("id=\"listing-save\"");
        // another seller reads, and may clone it for themselves
        String other = page(w.otherSeller(), path);
        assertThat(other).contains("id=\"edit-readonly\"").contains("id=\"edit-clone-mine\"").doesNotContain("id=\"listing-save\"");
        // a reviewer only reads
        String reviewer = page(w.reviewer(), path);
        assertThat(reviewer).contains("id=\"edit-readonly\"").doesNotContain("id=\"edit-clone-mine\"").doesNotContain("id=\"listing-save\"").doesNotContain("id=\"listing-check\"");
        // a member of the client who is in no project does not find it
        assertThat(status(w.outsider(), path)).isEqualTo(404);
        // a project that is turned off is read only for everybody, the owner too
        projectStore.updateProject(w.client(), w.alpha().id(), "Alpha", "ALPHA", null, false);
        assertThat(page(w.owner(), path)).contains("id=\"edit-readonly\"").doesNotContain("id=\"listing-save\"");
        assertThat(page(w.seller(), path)).doesNotContain("id=\"listing-save\"");
    }

    @Test
    void aPersonWhoMayNotEditCannotSaveOrTest() throws Exception {
        World w = world();
        Listing mine = etsyListing(w, w.seller(), w.alphaShop(), "MUG-4", "Plain mug", "Plain.", "gift");
        String path = "/console/workspace/listings/" + mine.id();
        for (ConsoleAccount who : new ConsoleAccount[] {w.otherSeller(), w.reviewer()}) {
            assertThat(mvc.perform(post(path).with(signedIn(userOf(who))).with(csrf()).param("version", "0").param("v.title", "Changed")).andReturn()
                    .getResponse().getStatus()).as("save by " + who.getEmail()).isEqualTo(403);
            assertThat(mvc.perform(post(path + "/check").with(signedIn(userOf(who))).with(csrf()).param("v.title", "Changed")).andReturn()
                    .getResponse().getStatus()).as("test by " + who.getEmail()).isEqualTo(403);
        }
        assertThat(mvc.perform(post(path).with(signedIn(userOf(w.outsider()))).with(csrf()).param("version", "0").param("v.title", "Changed")).andReturn()
                .getResponse().getStatus()).isEqualTo(404);
        assertThat(jdbc.queryForObject("SELECT title FROM workspace_listing WHERE id = ?", String.class, mine.id())).isEqualTo("Plain mug");
    }

    @Test
    void savingWritesThroughTheEditorAndTheNoticeSurvivesTheRedirect() throws Exception {
        World w = world();
        Listing listing = etsyListing(w, w.seller(), w.alphaShop(), "MUG-5", "First title", "Plain.", "gift");
        MvcResult saved = mvc.perform(post("/console/workspace/listings/" + listing.id() + "?nav=1&status=DRAFT").with(signedIn(userOf(w.seller()))).with(csrf())
                .param("version", String.valueOf(listing.version())).param("v.title", "Second title")).andReturn();
        assertThat(saved.getResponse().getStatus()).isEqualTo(302);
        assertThat(saved.getResponse().getRedirectedUrl()).isEqualTo("/console/workspace/listings/" + listing.id() + "?status=DRAFT&nav=1");
        assertThat(jdbc.queryForObject("SELECT title FROM workspace_listing WHERE id = ?", String.class, listing.id())).isEqualTo("Second title");
        assertThat(jdbc.queryForObject("SELECT version FROM workspace_listing WHERE id = ?", Long.class, listing.id())).isEqualTo(listing.version() + 1);
        assertThat(jdbc.queryForList("SELECT change_kind FROM workspace_listing_history WHERE listing_id = ? ORDER BY id", String.class, listing.id())).endsWith("EDIT");
        // the audit of the new text exists at the end of the save (the editor's own event)
        assertThat(jdbc.queryForObject("SELECT listing_version FROM workspace_listing_audit WHERE listing_id = ?", Long.class, listing.id())).isEqualTo(listing.version() + 1);
    }

    @Test
    void aSaveOverAnotherPersonsSaveIsRefusedWithTheDifferencesAndKeepsWhatWasTyped() throws Exception {
        World w = world();
        Listing listing = etsyListing(w, w.seller(), w.alphaShop(), "MUG-6", "Opened title", "Plain.", "gift");
        // somebody else (the lead) saves after the seller opened the page
        editor.save(actorOf(w.lead()), listing.id(), listing.version(), java.util.Map.of("title", "Lead title"));
        MvcResult result = mvc.perform(post("/console/workspace/listings/" + listing.id()).with(signedIn(userOf(w.seller()))).with(csrf())
                .param("version", String.valueOf(listing.version())).param("v.title", "Seller title")).andReturn();
        assertThat(result.getResponse().getStatus()).isEqualTo(409);
        String html = result.getResponse().getContentAsString();
        assertThat(html).contains("id=\"edit-conflict\"").contains("Opened title").contains("Lead title").contains("Seller title");
        // nothing of the refused save was written
        assertThat(jdbc.queryForObject("SELECT title FROM workspace_listing WHERE id = ?", String.class, listing.id())).isEqualTo("Lead title");
    }

    @Test
    void theNextAndThePreviousListingFollowTheFilterAndTheOrderOfTheListThatWasOpened() throws Exception {
        World w = world();
        Listing a = etsyListing(w, w.seller(), w.alphaShop(), "AAA-1", "Alpha one", "Plain.", "gift");
        Listing b = etsyListing(w, w.seller(), w.alphaShop(), "BBB-2", "Bravo two", "Plain.", "gift");
        Listing c = etsyListing(w, w.seller(), w.alphaShop(), "CCC-3", "Charlie three", "Plain.", "gift");
        // a listing that does not match the filter is skipped
        jdbc.update("UPDATE workspace_listing SET status = 'READY_TO_EXPORT' WHERE id = ?", b.id());
        String html = page(w.seller(), "/console/workspace/listings/" + a.id() + "?status=DRAFT&nav=1");
        assertThat(html).contains("href=\"/console/workspace/listings/" + c.id() + "?status=DRAFT&amp;nav=1\"").doesNotContain("/console/workspace/listings/" + b.id());
        assertThat(html).contains("id=\"listing-next\"").doesNotContain("id=\"listing-prev\"");
        String middle = page(w.seller(), "/console/workspace/listings/" + c.id() + "?status=DRAFT&nav=1");
        assertThat(middle).contains("/console/workspace/listings/" + a.id() + "?status=DRAFT&amp;nav=1").contains("id=\"listing-prev\"").doesNotContain("id=\"listing-next\"");
        // without the filter the three are in a row
        String all = page(w.seller(), "/console/workspace/listings/" + b.id() + "?nav=1");
        assertThat(all).contains("/console/workspace/listings/" + a.id()).contains("/console/workspace/listings/" + c.id());
        // the way back is the list with the same filter
        assertThat(html).contains("href=\"/console/workspace?status=DRAFT\"");
        // a page opened without the list has no neighbours
        assertThat(page(w.seller(), "/console/workspace/listings/" + b.id())).doesNotContain("id=\"listing-next\"").doesNotContain("id=\"listing-prev\"");
        // the list gives its links the query
        String list = page(w.seller(), "/console/workspace?status=DRAFT");
        assertThat(list).contains("/console/workspace/listings/" + a.id() + "?status=DRAFT&amp;project=" + w.alpha().id() + "&amp;nav=1");
        // the project the list showed goes on the link, so the neighbours are those of that project
        String neighbours = page(w.seller(), "/console/workspace/listings/" + a.id() + "?status=DRAFT&project=" + w.alpha().id() + "&nav=1");
        assertThat(neighbours).contains("id=\"listing-next\"");
        assertThat(status(w.seller(), "/console/workspace/listings/" + a.id() + "?project=" + w.beta().id() + "&nav=1")).as("a project the person does not see").isEqualTo(404);
    }
    @Test
    void marketplaceMetadataHasTheListingEditPermissionsAndDoesNotChangeWorkflowStatus() throws Exception {
        World w = world();
        Listing listing = etsyListing(w, w.seller(), w.alphaShop(), "MUG-SYNC", "Mug", "Plain.", "gift");
        String path = "/console/workspace/listings/" + listing.id();
        assertThat(page(w.seller(), path)).contains("listing-marketplace-form").doesNotContain("listing-status-mismatch");

        assertThat(saveMarketplace(w.otherSeller(), path, "0", "LIVE")).isEqualTo(403);
        assertThat(saveMarketplace(w.outsider(), path, "0", "LIVE")).isEqualTo(404);
        assertThat(saveMarketplace(world().owner(), path, "0", "LIVE")).isEqualTo(404);
        assertThat(saveMarketplace(w.seller(), path, "0", "INVALID")).isEqualTo(400);
        assertThat(saveMarketplace(w.seller(), path, "0", "SUPPRESSED")).isEqualTo(302);
        assertThat(saveMarketplace(w.seller(), path, "0", "LIVE")).isEqualTo(409);

        Map<String, Object> state = jdbc.queryForMap("""
                SELECT marketplace_item_id, store_account_name, live_status, live_status_at, status, content_hash, version
                FROM workspace_listing WHERE client_id = ? AND id = ?
                """, w.client(), listing.id());
        assertThat(state).containsEntry("marketplace_item_id", "012345").containsEntry("store_account_name", "Sample store")
                .containsEntry("live_status", "SUPPRESSED").containsEntry("status", "DRAFT")
                .containsEntry("content_hash", listing.contentHash()).containsEntry("version", 1L);
        assertThat(state.get("live_status_at")).isNotNull();
        assertThat(page(w.seller(), path + "?lang=en")).contains("listing-status-mismatch", "Draft", "Suppressed", "Sample store");
        assertThat(page(w.reviewer(), path + "?lang=vi")).contains("listing-status-mismatch", "Bị ẩn").doesNotContain("listing-marketplace-form");

        assertThat(saveMarketplace(w.seller(), path, "1", "DRAFT")).isEqualTo(302);
        assertThat(page(w.seller(), path)).doesNotContain("listing-status-mismatch");
        assertThat(saveMarketplace(w.seller(), path, "2", "")).isEqualTo(302);
        assertThat(jdbc.queryForMap("SELECT live_status, live_status_at FROM workspace_listing WHERE client_id = ? AND id = ?",
                w.client(), listing.id())).containsEntry("live_status", null).containsEntry("live_status_at", null);
    }

    @Test
    void v78AllowsUnknownMarketplaceStateAndEnforcesTheLiveStatusEnum() {
        World w = world();
        Listing listing = etsyListing(w, w.seller(), w.alphaShop(), "MUG-V78", "Mug", "Plain.", "gift");
        assertThat(jdbc.queryForMap("""
                SELECT marketplace_item_id, store_account_name, live_status, live_status_at, status
                FROM workspace_listing WHERE client_id = ? AND id = ?
                """, w.client(), listing.id())).containsEntry("marketplace_item_id", null).containsEntry("store_account_name", null)
                .containsEntry("live_status", null).containsEntry("live_status_at", null).containsEntry("status", "DRAFT");
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> jdbc.update(
                "UPDATE workspace_listing SET live_status = 'READY_TO_EXPORT' WHERE client_id = ? AND id = ?", w.client(), listing.id()))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class)
                .hasMessageContaining("ck_workspace_listing_live_status");
    }

    private int saveMarketplace(ConsoleAccount who, String path, String version, String status) throws Exception {
        return mvc.perform(post(path + "/marketplace-state").with(signedIn(userOf(who))).with(csrf())
                .param("version", version).param("marketplaceItemId", " 012345 ").param("storeAccountName", " Sample store ")
                .param("liveStatus", status)).andReturn().getResponse().getStatus();
    }

}
