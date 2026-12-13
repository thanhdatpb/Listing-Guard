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
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ListingStatus;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.TestPropertySource;

/**
 * What a person does with the children of a set in {@code /app-api/listings/{id}}: the Customize rows and copying one of them, the three steps of adding
 * children and the write, and stopping children (ADR-094, step 7d). The rules are the Console's, so the account is locked for a write and a count that is not the
 * one the person saw writes nothing. Every account, listing and text is synthetic.
 */
@TestPropertySource(properties = {"listing-guard.app.nav.enabled=true", "listing-guard.app.web.enabled=true", "listing-guard.console.mode=workspace"})
class AppListingVariationsIntegrationTest extends VariationsBase {

    private static final String PASTED = "Pink\nRed\n\npink\nPurple";

    @Autowired
    private ObjectMapper json;

    private static void nextRequest() {
        org.springframework.web.context.request.RequestContextHolder.resetRequestAttributes();
    }

    private MockHttpServletResponse read(ConsoleAccount who, Listing listing, String path) throws Exception {
        nextRequest();
        return mvc.perform(get("/app-api/listings/" + listing.id() + path).with(signedIn(userOf(who)))).andReturn().getResponse();
    }

    private JsonNode data(MockHttpServletResponse response) throws Exception {
        assertThat(response.getStatus()).as(response.getContentAsString(StandardCharsets.UTF_8)).isEqualTo(200);
        assertThat(response.getHeader("Cache-Control")).contains("no-store");
        return json.readTree(response.getContentAsString(StandardCharsets.UTF_8)).path("data");
    }

    private MockHttpServletResponse send(ConsoleAccount who, Listing listing, String path, Object body) throws Exception {
        nextRequest();
        return mvc.perform(post("/app-api/listings/" + listing.id() + path).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body))
                .with(signedIn(userOf(who))).with(csrf().asHeader())).andReturn().getResponse();
    }

    private static Map<String, Object> children(Listing sample, String column, String pasted, String title, boolean test, int confirm) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("sample", sample.id().toString());
        body.put("column", column);
        body.put("pasted", pasted);
        body.put("title", title);
        body.put("skus", Map.of());
        body.put("test", test);
        body.put("confirm", confirm);
        return body;
    }

    private static Map<String, Object> copy(Listing source, String to, List<Listing> targets, boolean apply) {
        return Map.of("source", source.id().toString(), "to", to, "targets", targets.stream().map(target -> target.id().toString()).toList(), "apply", apply);
    }

    private static JsonNode row(JsonNode page, String sku) {
        for (JsonNode row : page.path("rows")) {
            if (sku.equals(row.path("sku").asText())) {
                return row;
            }
        }
        throw new AssertionError("no row " + sku);
    }

    // ------------------------------------------------------------------ the page

    @Test
    void thePageSaysWhatThePersonMayDoWithTheChildrenAndMarksTheNewAndTheStopped() throws Exception {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon A");
        examplePatterns(w);
        List<Listing> family = family(w, shop, "ZB-SET", 3);
        settle(shop, ListingStatus.EXPORTED);
        JsonNode seller = data(read(w.seller(), family.get(0), ""));
        assertThat(seller.path("can").path("customize").asBoolean()).isTrue();
        assertThat(seller.path("can").path("add").asBoolean()).isTrue();
        assertThat(seller.path("can").path("stop").asBoolean()).isTrue();
        assertThat(seller.path("head").path("pending").asInt()).isZero();
        JsonNode reviewer = data(read(w.reviewer(), family.get(0), ""));
        assertThat(reviewer.path("can").path("add").asBoolean()).isFalse();
        assertThat(reviewer.path("can").path("stop").asBoolean()).isFalse();
        // a child that was stopped stays in the grid, marked, and the set has something to export
        assertThat(data(send(w.seller(), family.get(0), "/stop", Map.of("children", List.of(family.get(2).id().toString()), "to", "stop"))).path("outcome").asText())
                .isEqualTo("DONE");
        JsonNode after = data(read(w.seller(), family.get(0), ""));
        assertThat(row(after, "ZB-SET-02").path("stopped").asBoolean()).isTrue();
        assertThat(row(after, "ZB-SET-01").path("stopped").asBoolean()).isFalse();
        assertThat(after.path("head").path("pending").asInt()).isEqualTo(1);
        assertThat(after.path("links").path("changes").asText()).isNotBlank();
    }

    // ------------------------------------------------------------------ Customize

    @Test
    void theCustomizeRowsAreReadAndACopyAsksBeforeItWritesAndReplacesWhatWasThere() throws Exception {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon A");
        List<Listing> family = family(w, shop, "ZB-SET", 3);
        importCustom(w, shop, List.of(List.of("ZB-SET-01", "Front", "Your name"), List.of("ZB-SET-03", "Back", "Old text")));
        JsonNode view = data(read(w.seller(), family.get(0), "/customize"));
        assertThat(view.path("hasTemplate").asBoolean()).isTrue();
        assertThat(view.path("canApply").asBoolean()).isTrue();
        assertThat(view.path("customized").asInt()).isEqualTo(2);
        assertThat(row(view, "ZB-SET-01").path("has").asBoolean()).isTrue();
        assertThat(row(view, "ZB-SET-02").path("has").asBoolean()).isFalse();
        // the question: the two other children would get the row of the first, one of them has another row now
        JsonNode ask = data(send(w.seller(), family.get(0), "/customize", copy(family.get(1), "all", List.of(), false)));
        assertThat(ask.path("outcome").asText()).isEqualTo("CONFIRM");
        assertThat(ask.path("sku").asText()).isEqualTo("ZB-SET-01");
        assertThat(ask.path("targets").asInt()).isEqualTo(2);
        assertThat(ask.path("replaced").asInt()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM workspace_customization WHERE account_id = ?", Long.class, shop.id())).isEqualTo(2);
        JsonNode done = data(send(w.seller(), family.get(0), "/customize", copy(family.get(1), "all", List.of(), true)));
        assertThat(done.path("outcome").asText()).isEqualTo("DONE");
        assertThat(done.path("notice").asText()).contains("2 rows written");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM workspace_customization WHERE account_id = ?", Long.class, shop.id())).isEqualTo(3);
        assertThat(data(read(w.seller(), family.get(0), "/customize")).path("customized").asInt()).isEqualTo(3);
    }

    @Test
    void aCopyNeedsARowThatExistsAndSomethingToCopyItToAndAPersonWhoMayChangeIt() throws Exception {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon A");
        List<Listing> family = family(w, shop, "ZB-SET", 3);
        importCustom(w, shop, List.of(List.of("ZB-SET-01", "Front", "Your name")));
        assertThat(data(send(w.seller(), family.get(0), "/customize", copy(family.get(3), "all", List.of(), true))).path("outcome").asText()).isEqualTo("REJECTED");
        assertThat(data(send(w.seller(), family.get(0), "/customize", copy(family.get(1), "chosen", List.of(), true))).path("outcome").asText()).isEqualTo("REJECTED");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM workspace_customization WHERE account_id = ?", Long.class, shop.id())).isEqualTo(1);
        // a reader reads the rows and cannot copy; a person who does not see the project sees nothing
        assertThat(data(read(w.reviewer(), family.get(0), "/customize")).path("canApply").asBoolean()).isFalse();
        assertThat(send(w.reviewer(), family.get(0), "/customize", copy(family.get(1), "all", List.of(), true)).getStatus()).isEqualTo(403);
        assertThat(read(w.outsider(), family.get(0), "/customize").getStatus()).isEqualTo(404);
        assertThat(send(w.outsider(), family.get(0), "/customize", copy(family.get(1), "all", List.of(), true)).getStatus()).isEqualTo(404);
    }

    // ------------------------------------------------------------------ adding children

    @Test
    void theStepsCountTheLinesPreviewTheChildrenAndWriteOnlyWhatThePersonSaw() throws Exception {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon A");
        examplePatterns(w);
        List<Listing> family = family(w, shop, "ZB-SET", 2);
        settle(shop, ListingStatus.EXPORTED);
        // step 1: the children that can be copied, the one that is, and the columns that can tell the new children apart
        JsonNode one = data(read(w.seller(), family.get(0), "/children?sample=" + family.get(2).id()));
        assertThat(one.path("max").asInt()).isEqualTo(65);
        assertThat(one.path("have").asInt()).isEqualTo(2);
        assertThat(one.path("samples")).hasSize(2);
        assertThat(one.path("sample").path("id").asText()).isEqualTo(family.get(2).id().toString());
        assertThat(one.path("columns").toString()).contains("color_name");
        // step 2: the lines are counted, nothing is tested
        JsonNode two = data(send(w.seller(), family.get(0), "/children/plan", children(family.get(1), "color_name", PASTED, "{base} - {color}", false, 0)));
        assertThat(two.path("outcome").asText()).isEqualTo("PLAN");
        assertThat(two.path("counts").path("usable").asInt()).isEqualTo(2);
        assertThat(two.path("counts").path("existing").asInt()).isEqualTo(1);
        assertThat(two.path("counts").path("repeated").asInt()).isEqualTo(1);
        assertThat(two.path("counts").path("blank").asInt()).isEqualTo(1);
        // step 3: the SKUs of the pattern, the titles of the template and the test of each text; nothing is written
        JsonNode three = data(send(w.seller(), family.get(0), "/children/plan", children(family.get(1), "color_name", PASTED, "{base} - {color}", true, 0)));
        assertThat(three.path("canCreate").asBoolean()).isTrue();
        assertThat(three.path("patternSkus").asBoolean()).isTrue();
        assertThat(three.path("children")).hasSize(2);
        assertThat(three.path("children").get(0).path("sku").asText()).isEqualTo("ZB-SETN1");
        assertThat(three.path("children").get(0).path("title").asText()).isEqualTo("Plain mug - Pink");
        assertThat(three.path("children").get(0).path("check").asText()).isIn("OK", "NONE");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM workspace_listing WHERE account_id = ?", Long.class, shop.id())).isEqualTo(3);
        // a count that is not the one that was seen writes nothing
        JsonNode wrong = data(send(w.seller(), family.get(0), "/children", children(family.get(1), "color_name", PASTED, "{base} - {color}", false, 5)));
        assertThat(wrong.path("outcome").asText()).isEqualTo("REJECTED");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM workspace_listing WHERE account_id = ?", Long.class, shop.id())).isEqualTo(3);
        // the write, and the page then marks the new children
        JsonNode done = data(send(w.seller(), family.get(0), "/children", children(family.get(1), "color_name", PASTED, "{base} - {color}", false, 2)));
        assertThat(done.path("outcome").asText()).isEqualTo("DONE");
        assertThat(done.path("added").asInt()).isEqualTo(2);
        assertThat(done.path("focus").asText()).isNotBlank();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM workspace_listing WHERE account_id = ? AND added_at IS NOT NULL", Long.class, shop.id())).isEqualTo(2);
        JsonNode page = data(read(w.seller(), family.get(0), ""));
        assertThat(row(page, "ZB-SETN1").path("added").asBoolean()).isTrue();
        assertThat(page.path("head").path("pending").asInt()).isEqualTo(2);
    }

    @Test
    void aPlanWithoutAColumnSaysWhyAndCannotBeCreated() throws Exception {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon A");
        examplePatterns(w);
        List<Listing> family = family(w, shop, "ZB-SET", 2);
        JsonNode none = data(send(w.seller(), family.get(0), "/children/plan", children(family.get(1), "", PASTED, "", true, 0)));
        assertThat(none.path("canCreate").asBoolean()).isFalse();
        assertThat(none.path("problems")).isNotEmpty();
        JsonNode refused = data(send(w.seller(), family.get(0), "/children", children(family.get(1), "", PASTED, "", false, 2)));
        assertThat(refused.path("outcome").asText()).isEqualTo("REJECTED");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM workspace_listing WHERE account_id = ?", Long.class, shop.id())).isEqualTo(3);
    }

    @Test
    void aPersonWhoMayNotAddIsRefusedAndAPersonWhoDoesNotSeeTheSetFindsNothing() throws Exception {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon A");
        examplePatterns(w);
        List<Listing> family = family(w, shop, "ZB-SET", 2);
        Map<String, Object> body = children(family.get(1), "color_name", PASTED, "", false, 2);
        assertThat(read(w.reviewer(), family.get(0), "/children").getStatus()).isEqualTo(403);
        assertThat(send(w.reviewer(), family.get(0), "/children/plan", body).getStatus()).isEqualTo(403);
        assertThat(send(w.reviewer(), family.get(0), "/children", body).getStatus()).isEqualTo(403);
        assertThat(read(w.outsider(), family.get(0), "/children").getStatus()).isEqualTo(404);
        assertThat(send(w.outsider(), family.get(0), "/children", body).getStatus()).isEqualTo(404);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM workspace_listing WHERE account_id = ?", Long.class, shop.id())).isEqualTo(3);
    }

    // ------------------------------------------------------------------ stopping children

    @Test
    void stoppingNeedsAChoiceMarksOnlyTheChosenAndCanBeTakenBack() throws Exception {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon A");
        List<Listing> family = family(w, shop, "ZB-SET", 3);
        settle(shop, ListingStatus.EXPORTED);
        assertThat(data(send(w.seller(), family.get(0), "/stop", Map.of("children", List.of(), "to", "stop"))).path("outcome").asText()).isEqualTo("REJECTED");
        JsonNode stopped = data(send(w.seller(), family.get(0), "/stop", Map.of("children", List.of(family.get(2).id().toString()), "to", "stop")));
        assertThat(stopped.path("outcome").asText()).isEqualTo("DONE");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM workspace_listing WHERE account_id = ? AND discontinued_at IS NOT NULL", Long.class, shop.id())).isEqualTo(1);
        JsonNode back = data(send(w.seller(), family.get(0), "/stop", Map.of("children", List.of(family.get(2).id().toString()), "to", "resume")));
        assertThat(back.path("outcome").asText()).isEqualTo("DONE");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM workspace_listing WHERE account_id = ? AND discontinued_at IS NOT NULL", Long.class, shop.id())).isZero();
        assertThat(send(w.seller(), family.get(0), "/stop", Map.of("children", List.of(family.get(1).id().toString()), "to", "pause")).getStatus()).isEqualTo(400);
        assertThat(send(w.reviewer(), family.get(0), "/stop", Map.of("children", List.of(family.get(1).id().toString()), "to", "stop")).getStatus()).isEqualTo(403);
        assertThat(send(w.outsider(), family.get(0), "/stop", Map.of("children", List.of(family.get(1).id().toString()), "to", "stop")).getStatus()).isEqualTo(404);
    }
}
