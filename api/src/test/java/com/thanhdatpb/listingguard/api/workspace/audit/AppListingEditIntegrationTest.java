package com.thanhdatpb.listingguard.api.workspace.audit;

import static com.thanhdatpb.listingguard.api.console.ConsoleTestSupport.signedIn;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.thanhdatpb.listingguard.api.console.ConsoleAccount;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.TestPropertySource;

/**
 * What a person does on {@code /app-api/listings/{id}}: save what they typed (the version of the page, a conflict that is a list of cells and writes nothing, a set
 * that was ready going back to a draft), test it without saving, and save the marketplace state of a listing that stands alone (ADR-094, step 7b). Every account,
 * listing and text is synthetic.
 */
@TestPropertySource(properties = {"listing-guard.app.nav.enabled=true", "listing-guard.app.web.enabled=true", "listing-guard.console.mode=workspace",
        "listing-guard.workspace.listing-page.check-per-minute=3"})
class AppListingEditIntegrationTest extends FamilyBase {

    @Autowired
    private ObjectMapper json;

    private static void nextRequest() {
        org.springframework.web.context.request.RequestContextHolder.resetRequestAttributes();
    }

    private JsonNode page(ConsoleAccount who, Listing listing) throws Exception {
        nextRequest();
        MockHttpServletResponse response = mvc.perform(get("/app-api/listings/" + listing.id()).with(signedIn(userOf(who)))).andReturn().getResponse();
        assertThat(response.getStatus()).isEqualTo(200);
        return json.readTree(response.getContentAsString(StandardCharsets.UTF_8)).path("data");
    }

    private MockHttpServletResponse send(ConsoleAccount who, Listing listing, String action, Object body) throws Exception {
        nextRequest();
        return mvc.perform(post("/app-api/listings/" + listing.id() + "/" + action).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body))
                .with(signedIn(userOf(who))).with(csrf().asHeader())).andReturn().getResponse();
    }

    private JsonNode answer(ConsoleAccount who, Listing listing, String action, Object body) throws Exception {
        MockHttpServletResponse response = send(who, listing, action, body);
        assertThat(response.getStatus()).as(action + " " + response.getContentAsString(StandardCharsets.UTF_8)).isEqualTo(200);
        assertThat(response.getHeader("Cache-Control")).contains("no-store");
        return json.readTree(response.getContentAsString(StandardCharsets.UTF_8)).path("data");
    }

    private static Map<String, Object> edit(Listing row, long version, String column, String value) {
        return Map.of("rows", List.of(Map.of("id", row.id().toString(), "version", version, "values", Map.of(column, value))));
    }

    @Test
    void aSavedCellIsTheNewTextOfTheRowAndTheSameTextAgainChangesNothing() throws Exception {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon Alpha");
        List<Listing> set = family(w, shop, "MUG-P", 3);
        Listing child = set.get(1);

        JsonNode saved = answer(w.seller(), set.get(0), "save", edit(child, child.version(), "item_name", "A better mug name"));
        assertThat(saved.path("outcome").asText()).isEqualTo("SAVED");
        assertThat(saved.path("notice").asText()).isNotBlank();
        assertThat(fresh(child).title()).isEqualTo("A better mug name");
        assertThat(fresh(child).version()).isEqualTo(child.version() + 1);

        JsonNode again = answer(w.seller(), set.get(0), "save", edit(child, fresh(child).version(), "item_name", "A better mug name"));
        assertThat(again.path("outcome").asText()).isEqualTo("UNCHANGED");
        assertThat(fresh(child).version()).isEqualTo(child.version() + 1);

        JsonNode reread = page(w.seller(), set.get(0));
        JsonNode row = reread.path("rows").get(1);
        assertThat(row.path("version").asLong()).isEqualTo(child.version() + 1);
        assertThat(row.path("cells").toString()).contains("A better mug name");
    }

    @Test
    void aListingSomebodyElseSavedIsAConflictOfCellsAndNothingIsWritten() throws Exception {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon Alpha");
        List<Listing> set = family(w, shop, "MUG-P", 2);
        Listing child = set.get(1);
        long opened = child.version();

        // a second person saves the same listing after the page was opened
        Listing theirs = fresh(child);
        Map<String, String> posted = new java.util.LinkedHashMap<>(theirs.data());
        posted.put("item_name", "Their mug name");
        editor.save(actorOf(w.seller()), theirs.id(), theirs.version(), posted);

        JsonNode conflict = answer(w.seller(), set.get(0), "save", edit(child, opened, "item_name", "My mug name"));
        assertThat(conflict.path("outcome").asText()).isEqualTo("CONFLICT");
        JsonNode cell = conflict.path("conflict").get(0).path("cells").get(0);
        assertThat(conflict.path("conflict").get(0).path("id").asText()).isEqualTo(child.id().toString());
        assertThat(cell.path("yours").asText()).isEqualTo("My mug name");
        assertThat(cell.path("theirs").asText()).isEqualTo("Their mug name");
        assertThat(cell.path("yoursChanged").asBoolean()).isTrue();
        assertThat(cell.path("theirsChanged").asBoolean()).isTrue();
        assertThat(fresh(child).title()).isEqualTo("Their mug name");
    }

    @Test
    void aTestOfTypedTextWritesNothingAndSaysWhatTheChecksFound() throws Exception {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon Alpha");
        List<Listing> set = family(w, shop, "MUG-P", 2);
        audit();
        Listing child = fresh(set.get(1));
        int history = jdbc.queryForObject("SELECT count(*) FROM workspace_listing_history", Integer.class);

        JsonNode checked = answer(w.seller(), set.get(0), "check", edit(child, child.version(), "item_name", "Best mug ever, guaranteed cure"));
        assertThat(checked.path("outcome").asText()).isEqualTo("CHECKED");
        JsonNode row = checked.path("rows").get(0);
        assertThat(row.path("valid").asBoolean()).isTrue();
        assertThat(row.path("row").path("id").asText()).isEqualTo(child.id().toString());
        assertThat(row.path("row").path("cells").toString()).contains("Best mug ever, guaranteed cure");
        assertThat(row.path("findings").path("checkedAt").asText()).isNotBlank();
        assertThat(row.path("findings").path("stale").asBoolean()).isFalse();
        // nothing was written: the listing, its history and its stored check are as they were
        assertThat(fresh(child).version()).isEqualTo(child.version());
        assertThat(fresh(child).title()).isEqualTo(child.title());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM workspace_listing_history", Integer.class)).isEqualTo(history);

        // the text the listing already has is not a test
        JsonNode nothing = answer(w.seller(), set.get(0), "check", edit(child, child.version(), "item_name", child.data().get("item_name")));
        assertThat(nothing.path("outcome").asText()).isEqualTo("NOTHING");
    }

    @Test
    void tooManyTestsAreAnAnswerWithTheSecondsToWait() throws Exception {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon Alpha");
        List<Listing> set = family(w, shop, "MUG-P", 2);
        audit();
        Listing child = fresh(set.get(1));
        for (int i = 0; i < 3; i++) {
            assertThat(answer(w.seller(), set.get(0), "check", edit(child, child.version(), "item_name", "Try " + i)).path("outcome").asText()).isEqualTo("CHECKED");
        }
        JsonNode limited = answer(w.seller(), set.get(0), "check", edit(child, child.version(), "item_name", "Try again"));
        assertThat(limited.path("outcome").asText()).isEqualTo("LIMITED");
        assertThat(limited.path("retryAfter").asInt()).isPositive();
    }

    @Test
    void whoMayNotChangeANotFoundOrAForeignRowGetsNoAnswerOfTheWriting() throws Exception {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon Alpha");
        List<Listing> set = family(w, shop, "MUG-P", 2);
        Listing child = set.get(1);
        Map<String, Object> body = edit(child, child.version(), "item_name", "Nope");

        assertThat(send(w.outsider(), set.get(0), "save", body).getStatus()).isEqualTo(404);
        assertThat(send(w.outsider(), set.get(0), "check", body).getStatus()).isEqualTo(404);
        assertThat(send(w.reviewer(), set.get(0), "save", body).getStatus()).isEqualTo(403);
        assertThat(send(w.reviewer(), set.get(0), "check", body).getStatus()).isEqualTo(403);
        // a row that is not in the set is not a request this page could have made
        Map<String, Object> foreign = Map.of("rows", List.of(Map.of("id", java.util.UUID.randomUUID().toString(), "version", 1, "values", Map.of("item_name", "x"))));
        assertThat(send(w.seller(), set.get(0), "save", foreign).getStatus()).isEqualTo(400);
        assertThat(fresh(child).title()).isEqualTo(child.title());
    }

    @Test
    void aListingThatStandsAloneSavesItsFieldsAndItsMarketplaceState() throws Exception {
        World w = world();
        Listing etsy = etsyListing(w, w.seller(), w.alphaShop(), "ETSY-1", "Blue mug", "Plain.", "gift");

        JsonNode saved = answer(w.seller(), etsy, "save", edit(etsy, etsy.version(), "title", "Blue mug, hand made"));
        assertThat(saved.path("outcome").asText()).isEqualTo("SAVED");
        assertThat(fresh(etsy).title()).isEqualTo("Blue mug, hand made");

        JsonNode single = page(w.seller(), etsy);
        assertThat(single.path("kind").asText()).isEqualTo("SINGLE");
        assertThat(single.path("marketplace").path("liveStatuses").size()).isEqualTo(4);
        long version = single.path("rows").get(0).path("version").asLong();
        JsonNode market = answer(w.seller(), etsy, "marketplace", Map.of("version", version, "itemId", "1234567", "storeName", "Alpha Shop", "liveStatus", "LIVE"));
        assertThat(market.path("outcome").asText()).isEqualTo("SAVED");
        JsonNode again = page(w.seller(), etsy);
        assertThat(again.path("marketplace").path("itemId").asText()).isEqualTo("1234567");
        assertThat(again.path("marketplace").path("liveStatus").asText()).isEqualTo("LIVE");
        // the same version again is a conflict, nothing is overwritten
        JsonNode stale = answer(w.seller(), etsy, "marketplace", Map.of("version", version, "itemId", "7654321", "storeName", "Alpha Shop", "liveStatus", "LIVE"));
        assertThat(stale.path("outcome").asText()).isEqualTo("CONFLICT");
        assertThat(page(w.seller(), etsy).path("marketplace").path("itemId").asText()).isEqualTo("1234567");
    }

    @Test
    void aValueTooLongForASheetCellIsRefusedWithWordsAndNothingIsWritten() throws Exception {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon Alpha");
        List<Listing> set = family(w, shop, "MUG-P", 2);
        Listing child = set.get(1);

        JsonNode refused = answer(w.seller(), set.get(0), "save", edit(child, child.version(), "item_name", "x".repeat(40_000)));
        assertThat(refused.path("outcome").asText()).isEqualTo("REJECTED");
        assertThat(refused.path("notice").asText()).contains(child.sku());
        assertThat(fresh(child).version()).isEqualTo(child.version());
    }
}
