package com.thanhdatpb.listingguard.api.workspace.audit;

import static com.thanhdatpb.listingguard.api.console.ConsoleTestSupport.signedIn;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.thanhdatpb.listingguard.api.console.ConsoleAccount;
import com.thanhdatpb.listingguard.api.perf.CountingDataSourceConfig;
import com.thanhdatpb.listingguard.api.perf.QueryCounter;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.TestPropertySource;

/**
 * {@code /app-api/settings} for the SKU patterns and the rule profile of a project: who reads and who changes, what a refused pattern
 * leaves unsaved, the preview, the change of a level and the allowlist, within the budgets of a screen. Every person, address and mark is synthetic.
 */
@Import(CountingDataSourceConfig.class)
@TestPropertySource(properties = {"listing-guard.app.nav.enabled=true", "listing-guard.app.web.enabled=true", "listing-guard.console.mode=workspace"})
class AppSettingsRulesIntegrationTest extends VariationsBase {

    @Autowired
    private ObjectMapper json;

    /** The servlet test support keeps one request for a whole test: what a person holds in the projects is read again only in a new one. */
    private static void nextRequest() {
        org.springframework.web.context.request.RequestContextHolder.resetRequestAttributes();
    }

    private MockHttpServletResponse read(ConsoleAccount who, String path) throws Exception {
        nextRequest();
        // a path that is already encoded must not be encoded again
        return mvc.perform(get(java.net.URI.create(path)).with(signedIn(userOf(who)))).andReturn().getResponse();
    }

    private JsonNode data(ConsoleAccount who, String path) throws Exception {
        MockHttpServletResponse response = read(who, path);
        assertThat(response.getStatus()).as(path).isEqualTo(200);
        return json.readTree(response.getContentAsString(StandardCharsets.UTF_8)).path("data");
    }

    private MockHttpServletResponse act(ConsoleAccount who, String path, Map<String, String> values) throws Exception {
        nextRequest();
        MockHttpSession session = new MockHttpSession();
        MockHttpServletResponse nav = mvc.perform(get("/app-api/nav").session(session).with(signedIn(userOf(who)))).andReturn().getResponse();
        String token = json.readTree(nav.getContentAsString(StandardCharsets.UTF_8)).path("csrfToken").asText();
        assertThat(token).as("nav " + nav.getStatus() + " " + nav.getContentAsString(StandardCharsets.UTF_8)).isNotEmpty();
        nextRequest();
        return mvc.perform(post(path).session(session).with(signedIn(userOf(who))).header("X-XSRF-TOKEN", token).contentType("application/json")
                .content(json.writeValueAsString(Map.of("values", values)))).andReturn().getResponse();
    }

    private JsonNode done(ConsoleAccount who, String path, Map<String, String> values) throws Exception {
        MockHttpServletResponse response = act(who, path, values);
        assertThat(response.getStatus()).as(path + " " + response.getContentAsString(StandardCharsets.UTF_8)).isEqualTo(200);
        return json.readTree(response.getContentAsString(StandardCharsets.UTF_8)).path("data");
    }

    private static List<String> ids(JsonNode blocks) {
        List<String> ids = new java.util.ArrayList<>();
        blocks.forEach(block -> ids.add(block.path("id").asText()));
        return ids;
    }

    @Test
    void aSkuPatternWithAProblemIsNotSavedAGoodOneIsAndThePreviewKeepsWhatWasTyped() throws Exception {
        World w = world();
        String id = w.alpha().id().toString();
        JsonNode page = data(w.owner(), "/app-api/settings/sku-patterns?project=" + id);
        assertThat(ids(page.path("blocks"))).contains("patterns", "next", "tokens");
        JsonNode form = page.path("blocks").get(0).path("forms").get(0);
        assertThat(form.path("alt").asText()).isEqualTo("sku-patterns/preview");

        JsonNode refused = done(w.owner(), "/app-api/settings/sku-patterns/save", Map.of("project", id, "parent", "{BRAND}{MM}", "child", CHILD_PATTERN));
        assertThat(refused.path("status").asText()).isEqualTo("error");
        assertThat(projectStore.settings(w.client(), w.alpha().id())).doesNotContainKey("sku.parent-pattern");

        JsonNode preview = done(w.owner(), "/app-api/settings/sku-patterns/preview", Map.of("project", id, "parent", "{BRAND}{FOO}", "child", "", "brand", ""));
        assertThat(preview.path("next").asText()).startsWith("/app/projects/sku-patterns?project=" + id);
        JsonNode typed = data(w.owner(), "/app-api/settings/sku-patterns?project=" + id + "&parent=" + URLEncoder.encode("{BRAND}{FOO}", StandardCharsets.UTF_8) + "&child=");
        assertThat(typed.toString()).contains("{FOO}");
        assertThat(ids(typed.path("blocks"))).contains("problems");

        assertThat(done(w.owner(), "/app-api/settings/sku-patterns/save", Map.of("project", id, "parent", PARENT_PATTERN, "child", CHILD_PATTERN)).path("status")
                .asText()).isEqualTo("ok");
        assertThat(projectStore.settings(w.client(), w.alpha().id())).containsEntry("sku.parent-pattern", PARENT_PATTERN).containsEntry("sku.child-pattern", CHILD_PATTERN);

        JsonNode readOnly = data(w.seller(), "/app-api/settings/sku-patterns?project=" + id);
        assertThat(readOnly.path("blocks").get(0).path("forms").size()).isZero();
        assertThat(act(w.seller(), "/app-api/settings/sku-patterns/save", Map.of("project", id, "parent", PARENT_PATTERN, "child", CHILD_PATTERN)).getStatus())
                .isEqualTo(403);
        assertThat(read(w.seller(), "/app-api/settings/sku-patterns?project=" + w.beta().id()).getStatus()).isEqualTo(404);
    }

    @Test
    void aLeadRunsTheRuleProfileOfTheirOwnProjectAndASellerAndAnotherProjectAreRefused() throws Exception {
        World w = world();
        String id = w.alpha().id().toString();
        assertThat(read(w.seller(), "/app-api/settings/rules?project=" + id).getStatus()).isEqualTo(404);
        assertThat(read(w.lead(), "/app-api/settings/rules?project=" + w.beta().id()).getStatus()).isEqualTo(404);

        JsonNode page = data(w.lead(), "/app-api/settings/rules?project=" + id);
        assertThat(ids(page.path("blocks"))).contains("filter", "rules", "allow", "copy", "history");
        String firstRule = page.path("blocks").get(1).path("tables").get(0).path("rows").get(0).get(0).path("href").asText();
        assertThat(firstRule).startsWith("/app/projects/rules?project=" + id + "&rule=");

        JsonNode filtered = done(w.lead(), "/app-api/settings/rules/filter", Map.of("project", id, "market", "ETSY", "review", "false"));
        assertThat(filtered.path("next").asText()).isEqualTo("/app/projects/rules?project=" + id + "&market=ETSY");

        JsonNode edit = data(w.lead(), "/app-api" + firstRule.substring("/app".length()).replace("/projects/rules", "/settings/rules"));
        assertThat(ids(edit.path("blocks"))).contains("change");
        JsonNode form = edit.path("blocks").get(1).path("forms").get(0);
        assertThat(form.path("action").asText()).isEqualTo("rules/level");
        assertThat(done(w.lead(), "/app-api/settings/rules/level", Map.of("project", id, "rule", form.path("fields").get(1).path("value").asText(), "level", "INFO",
                "reason", "Seen in a week of listings")).path("status").asText()).isEqualTo("ok");
        assertThat(data(w.lead(), "/app-api/settings/rules?project=" + id).path("blocks").toString()).contains("Seen in a week of listings");

        assertThat(done(w.lead(), "/app-api/settings/rules/allow", Map.of("project", id, "mark", "Meadowlark", "reason", "Our own brand")).path("status").asText())
                .isEqualTo("ok");
        JsonNode allowed = data(w.lead(), "/app-api/settings/rules?project=" + id);
        assertThat(allowed.toString()).contains("Meadowlark").contains("rules/allow-remove");
        assertThat(act(w.seller(), "/app-api/settings/rules/allow", Map.of("project", id, "mark", "X", "reason", "Y")).getStatus()).isEqualTo(403);
        assertThat(act(w.lead(), "/app-api/settings/rules/allow", Map.of("project", w.beta().id().toString(), "mark", "X", "reason", "Y")).getStatus()).isEqualTo(404);
    }

    @Test
    void theNewScreensStayWithinTheBudgetOfStatementsAndSize() throws Exception {
        World w = world();
        String id = w.alpha().id().toString();
        for (String path : List.of("/app-api/settings/sku-patterns?project=" + id, "/app-api/settings/rules?project=" + id)) {
            nextRequest();
            var counted = QueryCounter.count(() -> mvc.perform(get(path).with(signedIn(userOf(w.owner())))).andReturn().getResponse());
            assertThat(counted.result().getStatus()).as(path).isEqualTo(200);
            assertThat(counted.count()).as(path + "\n" + counted.describe()).isLessThanOrEqualTo(15);
            assertThat(counted.result().getContentAsByteArray().length).as(path).isLessThan(150_000);
        }
    }
}
