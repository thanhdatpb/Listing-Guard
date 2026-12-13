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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.TestPropertySource;

/**
 * Making listings in {@code /app-api/listings} (ADR-094, step 7f): the form of a new listing and making it, and the clone with its preview. The rules are the
 * Console's, so a SKU that is taken or empty is a problem the person reads and nothing is written. Every account, listing and text is synthetic.
 */
@TestPropertySource(properties = {"listing-guard.app.nav.enabled=true", "listing-guard.app.web.enabled=true", "listing-guard.console.mode=workspace"})
class AppListingCreateIntegrationTest extends VariationsBase {

    @Autowired
    private ObjectMapper json;

    private static void nextRequest() {
        org.springframework.web.context.request.RequestContextHolder.resetRequestAttributes();
    }

    private MockHttpServletResponse read(ConsoleAccount who, String path) throws Exception {
        nextRequest();
        return mvc.perform(get("/app-api/listings" + path).with(signedIn(userOf(who)))).andReturn().getResponse();
    }

    private MockHttpServletResponse send(ConsoleAccount who, String path, Object body) throws Exception {
        nextRequest();
        return mvc.perform(post("/app-api/listings" + path).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body))
                .with(signedIn(userOf(who))).with(csrf().asHeader())).andReturn().getResponse();
    }

    private JsonNode data(MockHttpServletResponse response) throws Exception {
        assertThat(response.getStatus()).as(response.getContentAsString(StandardCharsets.UTF_8)).isEqualTo(200);
        assertThat(response.getHeader("Cache-Control")).contains("no-store");
        return json.readTree(response.getContentAsString(StandardCharsets.UTF_8)).path("data");
    }

    private static Map<String, Object> clone(Listing source, String prefix, boolean family) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("ids", List.of(source.id().toString()));
        body.put("target", "");
        body.put("family", family);
        body.put("custom", false);
        body.put("skuMode", "pattern");
        body.put("prefix", prefix);
        body.put("suffix", "");
        body.put("find", "");
        body.put("replace", "");
        body.put("numberFrom", "");
        body.put("numberWidth", "");
        body.put("manual", Map.of());
        body.put("map", Map.of());
        return body;
    }

    private static Map<String, String> typed(String sku, String title) {
        Map<String, String> values = new LinkedHashMap<>();
        values.put("sku", sku);
        values.put("title", title);
        values.put("description", "Plain.");
        values.put("tags", "gift");
        values.put("price", "19.99");
        values.put("quantity", "5");
        values.put("category", "Mugs");
        values.put("who_made", "i_did");
        values.put("when_made", "made_to_order");
        return values;
    }

    // ------------------------------------------------------------------ a new listing

    @Test
    void theFormListsTheAccountsThenTheColumnsOfTheTemplateOfOne() throws Exception {
        World w = world();
        JsonNode choose = data(read(w.seller(), "/new"));
        assertThat(choose.path("account").isNull()).isTrue();
        assertThat(choose.path("accounts").toString()).contains(w.alphaShop().name());
        JsonNode form = data(read(w.seller(), "/new?account=" + w.alphaShop().id()));
        assertThat(form.path("account").path("code").asText()).isEqualTo(w.alphaShop().id().toString());
        assertThat(form.path("problem").isNull()).isTrue();
        assertThat(form.path("fields").toString()).contains("\"key\":\"sku\"").contains("\"key\":\"title\"");
        // an account the person may not see is a 404, so is a made-up one
        assertThat(read(w.outsider(), "/new?account=" + w.alphaShop().id()).getStatus()).isEqualTo(404);
        assertThat(read(w.seller(), "/new?account=" + java.util.UUID.randomUUID()).getStatus()).isEqualTo(404);
        assertThat(read(w.seller(), "/new?account=nonsense").getStatus()).isEqualTo(404);
    }

    @Test
    void aListingIsMadeAsADraftTheSellerIsResponsibleForAndASkuThatIsTakenIsAnAnswer() throws Exception {
        World w = world();
        JsonNode made = data(send(w.seller(), "/new", Map.of("account", w.alphaShop().id().toString(), "values", typed("NEW-1", "A new mug"))));
        assertThat(made.path("outcome").asText()).isEqualTo("DONE");
        assertThat(made.path("open").asText()).isNotBlank();
        Long count = jdbc.queryForObject("SELECT COUNT(*) FROM workspace_listing WHERE account_id = ? AND sku = 'NEW-1'", Long.class, w.alphaShop().id());
        assertThat(count).isEqualTo(1);
        // the same SKU again, and an empty one: nothing more is written
        assertThat(data(send(w.seller(), "/new", Map.of("account", w.alphaShop().id().toString(), "values", typed("NEW-1", "Again")))).path("outcome").asText())
                .isEqualTo("REJECTED");
        JsonNode empty = data(send(w.seller(), "/new", Map.of("account", w.alphaShop().id().toString(), "values", typed("", "No sku"))));
        assertThat(empty.path("outcome").asText()).isEqualTo("REJECTED");
        assertThat(empty.path("notice").asText()).isNotBlank();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM workspace_listing WHERE account_id = ?", Long.class, w.alphaShop().id())).isEqualTo(1);
        assertThat(send(w.outsider(), "/new", Map.of("account", w.alphaShop().id().toString(), "values", typed("NEW-2", "x"))).getStatus()).isEqualTo(404);
        assertThat(send(w.reviewer(), "/new", Map.of("account", w.alphaShop().id().toString(), "values", typed("NEW-2", "x"))).getStatus()).isEqualTo(403);
    }

    // ------------------------------------------------------------------ clone

    @Test
    void aCloneIsPreviewedBeforeItIsWrittenAndAnOldSkuIsAProblem() throws Exception {
        World w = world();
        Listing etsy = etsyListing(w, w.seller(), w.alphaShop(), "ETSY-1", "Blue mug", "Plain.", "gift");
        // the same SKUs in the same account: the preview says so and cannot be written
        JsonNode same = data(send(w.seller(), "/clone/preview", clone(etsy, "", false)));
        assertThat(same.path("canWrite").asBoolean()).isFalse();
        assertThat(same.path("items").get(0).path("problems")).isNotEmpty();
        assertThat(same.path("sameAccount").asBoolean()).isTrue();
        assertThat(data(send(w.seller(), "/clone", clone(etsy, "", false))).path("outcome").asText()).isEqualTo("REJECTED");

        JsonNode fine = data(send(w.seller(), "/clone/preview", clone(etsy, "CP-", false)));
        assertThat(fine.path("canWrite").asBoolean()).isTrue();
        assertThat(fine.path("items").get(0).path("newSku").asText()).isEqualTo("CP-ETSY-1");
        assertThat(fine.path("targets").toString()).contains(w.alphaShop().name());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM workspace_listing WHERE account_id = ?", Long.class, w.alphaShop().id())).isEqualTo(1);

        JsonNode done = data(send(w.seller(), "/clone", clone(etsy, "CP-", false)));
        assertThat(done.path("outcome").asText()).isEqualTo("DONE");
        assertThat(done.path("count").asInt()).isEqualTo(1);
        assertThat(done.path("open").asText()).isNotBlank();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM workspace_listing WHERE account_id = ? AND sku = 'CP-ETSY-1'", Long.class, w.alphaShop().id())).isEqualTo(1);
    }

    @Test
    void theCloneOfASetBringsItsChildrenAndAListingThePersonMayNotSeeIsNotFound() throws Exception {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon A");
        List<Listing> set = family(w, shop, "ZB-SET", 3);
        JsonNode preview = data(send(w.seller(), "/clone/preview", clone(set.get(0), "CP-", true)));
        assertThat(preview.path("items")).hasSize(4);
        assertThat(preview.path("amazon").asBoolean()).isTrue();
        assertThat(preview.path("canWrite").asBoolean()).isTrue();
        JsonNode done = data(send(w.seller(), "/clone", clone(set.get(0), "CP-", true)));
        assertThat(done.path("outcome").asText()).isEqualTo("DONE");
        assertThat(done.path("count").asInt()).isEqualTo(4);
        // a clone of a whole family opens the family it made
        assertThat(done.path("open").asText()).isNotBlank();
        assertThat(send(w.outsider(), "/clone/preview", clone(set.get(0), "CP-", true)).getStatus()).isEqualTo(404);
        assertThat(send(w.seller(), "/clone/preview", Map.of("ids", List.of(), "family", false)).getStatus()).isEqualTo(400);
    }
}
