package com.thanhdatpb.listingguard.api.workspace.audit;

import static com.thanhdatpb.listingguard.api.console.ConsoleTestSupport.signedIn;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.thanhdatpb.listingguard.api.console.ConsoleAccount;
import com.thanhdatpb.listingguard.api.perf.CountingDataSourceConfig;
import com.thanhdatpb.listingguard.api.perf.QueryCounter;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.TestPropertySource;

/**
 * {@code /app-api/listings/{id}}, the page "Sửa listing" read (ADR-094, step 7): a set and a listing that stands alone as one grid, the address of a child that
 * names its set, the words of the checks (never "Ổn" for what was not fully checked), the findings of one row read when it is opened, who may see it, and the
 * budget of a request. Every account, listing and text is synthetic.
 */
@Import(CountingDataSourceConfig.class)
@TestPropertySource(properties = {"listing-guard.app.nav.enabled=true", "listing-guard.app.web.enabled=true", "listing-guard.console.mode=workspace"})
class AppListingPageIntegrationTest extends FamilyBase {

    @Autowired
    private ObjectMapper json;

    private static void nextRequest() {
        org.springframework.web.context.request.RequestContextHolder.resetRequestAttributes();
    }

    private MockHttpServletResponse read(ConsoleAccount who, String path) throws Exception {
        nextRequest();
        return mvc.perform(get(path).with(signedIn(userOf(who)))).andReturn().getResponse();
    }

    private JsonNode data(ConsoleAccount who, String path) throws Exception {
        MockHttpServletResponse response = read(who, path);
        assertThat(response.getStatus()).as(path + " " + response.getContentAsString(StandardCharsets.UTF_8)).isEqualTo(200);
        assertThat(response.getHeader("Cache-Control")).contains("no-store");
        return json.readTree(response.getContentAsString(StandardCharsets.UTF_8)).path("data");
    }

    private static List<String> skus(JsonNode page) {
        List<String> found = new ArrayList<>();
        page.path("rows").forEach(row -> found.add(row.path("sku").asText()));
        return found;
    }

    private static List<String> columnKeys(JsonNode page) {
        List<String> found = new ArrayList<>();
        page.path("columns").forEach(column -> found.add(column.path("key").asText()));
        return found;
    }

    @Test
    void aSetIsOneGridTheParentFirstAndTheAddressOfAChildNamesItsSet() throws Exception {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon Alpha");
        List<Listing> set = family(w, shop, "MUG-P", 3);

        JsonNode page = data(w.seller(), "/app-api/listings/" + set.get(2).id());
        assertThat(page.path("kind").asText()).isEqualTo("SET");
        assertThat(page.path("id").asText()).isEqualTo(set.get(0).id().toString());
        assertThat(page.path("focus").asText()).isEqualTo(set.get(2).id().toString());
        assertThat(page.path("sku").asText()).isEqualTo("MUG-P");
        assertThat(skus(page)).containsExactly("MUG-P", "MUG-P-01", "MUG-P-02", "MUG-P-03");
        assertThat(page.path("rows").get(0).path("parent").asBoolean()).isTrue();
        assertThat(page.path("head").path("children").asInt()).isEqualTo(3);
        assertThat(page.path("header").path("account").asText()).isEqualTo("Amazon Alpha");
        assertThat(page.path("header").path("project").asText()).isEqualTo("Alpha");
        assertThat(page.path("links").path("back").asText()).isEqualTo("/app/listings");
        // a column for each field the seller edits across a set, and a cell of each row in the order of the columns
        assertThat(columnKeys(page)).contains("item_name", "bullet_point1", "standard_price", "color_name");
        for (JsonNode row : page.path("rows")) {
            assertThat(row.path("cells").size()).isEqualTo(page.path("columns").size());
            assertThat(row.path("cells").get(0).path("name").asText()).startsWith("v." + row.path("id").asText() + ".");
        }
        assertThat(page.path("can").path("edit").asBoolean()).isTrue();
        assertThat(page.path("can").path("owner").asBoolean()).isFalse();
        // the Copilot (AI-CP01) is off unless its flag is set: no button on the page and no address behind it
        assertThat(page.path("can").path("copilot").asBoolean()).isFalse();
        assertThat(read(w.seller(), "/app-api/listings/" + set.get(0).id() + "/copilot/" + set.get(0).id()).getStatus()).isEqualTo(404);
        // the page of a parent answers the same as the page of its child, without a focus
        JsonNode root = data(w.seller(), "/app-api/listings/" + set.get(0).id());
        assertThat(root.path("focus").isNull()).isTrue();
        assertThat(skus(root)).isEqualTo(skus(page));
    }

    @Test
    void aListingThatStandsAloneAndAnEtsyListingAreOneRowWithEveryField() throws Exception {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon Alpha");
        importRows(w, shop, List.of(parent("LONE-1")));
        Listing lone = bySku(w.team(), shop, "LONE-1");
        Listing etsy = etsyListing(w, w.seller(), w.alphaShop(), "ETSY-1", "Blue mug", "Plain.", "gift");

        JsonNode alone = data(w.lead(), "/app-api/listings/" + lone.id());
        assertThat(alone.path("kind").asText()).isEqualTo("SINGLE");
        assertThat(skus(alone)).containsExactly("LONE-1");
        assertThat(alone.path("head").path("children").asInt()).isZero();
        // a set keeps its grid short; a listing that stands alone shows every field it has
        JsonNode set = data(w.seller(), "/app-api/listings/" + family(w, shop, "SET-P", 1).get(0).id());
        assertThat(alone.path("columns").size()).isGreaterThan(set.path("columns").size());

        JsonNode other = data(w.seller(), "/app-api/listings/" + etsy.id());
        assertThat(other.path("kind").asText()).isEqualTo("SINGLE");
        assertThat(other.path("header").path("marketplace").asText()).isNotBlank();
        assertThat(columnKeys(other)).contains("title", "tags");
        assertThat(other.path("rows").get(0).path("cells").size()).isEqualTo(other.path("columns").size());
    }

    @Test
    void whoMayNotSeeAListingFindsNothingThere() throws Exception {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon Alpha");
        List<Listing> set = family(w, shop, "MUG-P", 2);
        Listing etsy = etsyListing(w, w.seller(), w.alphaShop(), "ETSY-1", "Blue mug", "Plain.", "gift");

        assertThat(read(w.outsider(), "/app-api/listings/" + set.get(0).id()).getStatus()).isEqualTo(404);
        assertThat(read(w.outsider(), "/app-api/listings/" + etsy.id()).getStatus()).isEqualTo(404);
        assertThat(read(w.seller(), "/app-api/listings/" + UUID.randomUUID()).getStatus()).isEqualTo(404);
        assertThat(read(w.outsider(), "/app-api/listings/" + set.get(0).id() + "/findings/" + set.get(0).id()).getStatus()).isEqualTo(404);
        // the reviewer reads and may not change
        JsonNode reviewed = data(w.reviewer(), "/app-api/listings/" + set.get(0).id());
        assertThat(reviewed.path("can").path("edit").asBoolean()).isFalse();
        for (JsonNode row : reviewed.path("rows")) {
            assertThat(row.path("editable").asBoolean()).isFalse();
        }
    }

    @Test
    void aSetNobodyCheckedIsNeverOkAndOnlyAFullCheckIs() throws Exception {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon Alpha");
        List<Listing> set = family(w, shop, "MUG-P", 2);
        jdbc.update("DELETE FROM workspace_listing_finding WHERE client_id = ?", w.client());
        jdbc.update("DELETE FROM workspace_listing_audit WHERE client_id = ?", w.client());
        String path = "/app-api/listings/" + set.get(0).id();

        JsonNode unchecked = data(w.seller(), path);
        assertThat(unchecked.path("risk").path("code").asText()).isEqualTo("NONE");
        for (JsonNode row : unchecked.path("rows")) {
            assertThat(row.path("risk").path("code").asText()).isEqualTo("NONE");
        }
        assertThat(unchecked.path("gate").path("lines").size()).isEqualTo(3);

        audit();
        jdbc.update("UPDATE workspace_listing_audit SET error_count = 0, warning_count = 0, state = 'CLEAN', trademark_reason = 'RAN' WHERE client_id = ?", w.client());
        JsonNode checked = data(w.seller(), path);
        assertThat(checked.path("risk").path("code").asText()).isEqualTo("OK");
        assertThat(checked.path("risk").path("label").asText()).isNotBlank();

        // one row not checked keeps the whole set from being "Ổn"
        jdbc.update("UPDATE workspace_listing_audit SET state = 'INCOMPLETE' WHERE listing_id = ?", set.get(1).id());
        assertThat(data(w.seller(), path).path("risk").path("code").asText()).isEqualTo("PARTIAL");
        jdbc.update("UPDATE workspace_listing_audit SET state = 'ERROR', error_count = 1 WHERE listing_id = ?", set.get(2).id());
        assertThat(data(w.seller(), path).path("risk").path("code").asText()).isEqualTo("FIX");
    }

    @Test
    void theFindingsOfARowAreReadWhenItIsOpenedAndTextThatChangedHasNone() throws Exception {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon Alpha");
        List<Listing> set = family(w, shop, "MUG-P", 2);
        audit();
        String base = "/app-api/listings/" + set.get(0).id() + "/findings/";

        JsonNode found = data(w.seller(), base + set.get(1).id());
        assertThat(found.path("stale").asBoolean()).isFalse();
        assertThat(found.path("checkedAt").asText()).isNotBlank();
        assertThat(found.path("total").asInt()).isEqualTo(countFindings(found));
        assertThat(found.path("risk").path("code").asText()).isIn("OK", "WATCH", "FIX", "PARTIAL");
        found.path("groups").forEach(group -> group.path("findings").forEach(finding -> {
            assertThat(finding.path("severity").asText()).isIn("severe", "caution", "note");
            assertThat(finding.path("message").asText()).isNotBlank();
        }));

        // the text changed after the check (the stored check is of other text): the answer says so, it is not an empty list that reads as nothing found
        Listing changed = fresh(set.get(1));
        jdbc.update("UPDATE workspace_listing_audit SET input_hash = repeat('0', 64) WHERE listing_id = ?", changed.id());
        JsonNode stale = data(w.seller(), base + changed.id());
        assertThat(stale.path("stale").asBoolean()).isTrue();
        assertThat(stale.path("risk").path("code").asText()).isEqualTo("NONE");
        assertThat(stale.path("groups").size()).isZero();
        // a row that is not in the set is not found
        assertThat(read(w.seller(), base + UUID.randomUUID()).getStatus()).isEqualTo(404);
    }

    @Test
    void whoMayChangeARowMarksItsNewRisksAsSeenAndTheOthersMayNot() throws Exception {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon Alpha");
        List<Listing> set = family(w, shop, "MUG-P", 2);
        audit();
        UUID row = set.get(1).id();
        String base = "/app-api/listings/" + set.get(0).id() + "/findings/" + row;
        jdbc.update("UPDATE workspace_listing_audit SET state = 'NEW_RISK', new_count = 1, error_count = 1 WHERE listing_id = ?", row);

        assertThat(data(w.seller(), base).path("newRisk").asBoolean()).isTrue();
        nextRequest();
        assertThat(mvc.perform(post(base + "/acknowledge").with(signedIn(userOf(w.reviewer()))).with(csrf().asHeader())).andReturn().getResponse().getStatus()).isEqualTo(403);
        nextRequest();
        assertThat(mvc.perform(post(base + "/acknowledge").with(signedIn(userOf(w.outsider()))).with(csrf().asHeader())).andReturn().getResponse().getStatus()).isEqualTo(404);
        nextRequest();
        MockHttpServletResponse done = mvc.perform(post(base + "/acknowledge").with(signedIn(userOf(w.seller()))).with(csrf().asHeader())).andReturn().getResponse();
        assertThat(done.getStatus()).isEqualTo(200);
        assertThat(json.readTree(done.getContentAsString(StandardCharsets.UTF_8)).path("data").path("outcome").asText()).isEqualTo("DONE");
        assertThat(data(w.seller(), base).path("newRisk").asBoolean()).isFalse();
        // nothing new is left to see: the second try says so
        nextRequest();
        MockHttpServletResponse again = mvc.perform(post(base + "/acknowledge").with(signedIn(userOf(w.seller()))).with(csrf().asHeader())).andReturn().getResponse();
        assertThat(json.readTree(again.getContentAsString(StandardCharsets.UTF_8)).path("data").path("outcome").asText()).isEqualTo("REJECTED");
    }

    private static int countFindings(JsonNode findings) {
        int count = 0;
        for (JsonNode group : findings.path("groups")) {
            count += group.path("findings").size();
        }
        return count;
    }

    @Test
    void theScreenStaysWithinTheBudgetOfStatementsAndSize() throws Exception {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon Alpha");
        List<Listing> set = family(w, shop, "MUG-P", 5);
        audit();
        nextRequest();
        var counted = QueryCounter.count(() -> mvc.perform(get("/app-api/listings/" + set.get(0).id()).with(signedIn(userOf(w.seller())))).andReturn().getResponse());
        assertThat(counted.result().getStatus()).isEqualTo(200);
        assertThat(counted.count()).as(counted.describe()).isLessThanOrEqualTo(15);
        assertThat(counted.result().getContentAsByteArray().length).isLessThan(150_000);
    }
}
