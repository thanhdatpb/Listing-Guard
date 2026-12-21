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
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.TestPropertySource;

/** {@code /app-api/settings}: the projects, the people and the brands of a project, with the rules of the Console's own pages, within the budgets of a screen. */
@Import(CountingDataSourceConfig.class)
@TestPropertySource(properties = {"listing-guard.app.nav.enabled=true", "listing-guard.app.web.enabled=true", "listing-guard.console.mode=workspace"})
class AppSettingsIntegrationTest extends DashboardBase {

    @Autowired
    private ObjectMapper json;

    private MockHttpServletResponse read(ConsoleAccount who, String path) throws Exception {
        nextRequest();
        return mvc.perform(get(path).with(signedIn(userOf(who)))).andReturn().getResponse();
    }

    private JsonNode data(ConsoleAccount who, String path) throws Exception {
        MockHttpServletResponse response = read(who, path);
        assertThat(response.getStatus()).as(path).isEqualTo(200);
        return json.readTree(response.getContentAsString(StandardCharsets.UTF_8)).path("data");
    }

    private MockHttpServletResponse act(ConsoleAccount who, String path, Map<String, String> values) throws Exception {
        nextRequest();
        MockHttpSession session = new MockHttpSession();
        String token = json.readTree(mvc.perform(get("/app-api/nav").session(session).with(signedIn(userOf(who)))).andReturn().getResponse()
                .getContentAsString(StandardCharsets.UTF_8)).path("csrfToken").asText();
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
    void onlyAnOwnerAndAnAdminOpenTheProjectsAndAnUnknownOneIsNotFound() throws Exception {
        var w = world();
        for (ConsoleAccount other : List.of(w.lead(), w.seller(), w.reviewer(), w.outsider())) {
            assertThat(read(other, "/app-api/settings/projects").getStatus()).as(other.getEmail()).isEqualTo(404);
        }
        nextRequest();
        var counted = QueryCounter.count(() -> mvc.perform(get("/app-api/settings/projects?lang=en").with(signedIn(userOf(w.owner())))).andReturn().getResponse());
        assertThat(counted.count()).as(counted.describe()).isLessThanOrEqualTo(15);
        JsonNode list = json.readTree(counted.result().getContentAsString(StandardCharsets.UTF_8)).path("data");
        assertThat(ids(list.path("blocks"))).containsExactly("projects", "create", "catalog-operations");
        assertThat(list.path("blocks").get(2).toString()).contains("Currently served", "Unavailable", "Project alerts configured");
        assertThat(list.path("blocks").get(0).path("tables").get(0).path("rows").size()).isEqualTo(2);
        assertThat(list.toString()).contains("/app/projects?id=" + w.alpha().id(), "/app/projects/members?project=" + w.beta().id());

        JsonNode one = data(w.owner(), "/app-api/settings/projects/" + w.alpha().id());
        assertThat(one.path("title").asText()).isEqualTo(w.alpha().name());
        assertThat(ids(one.path("blocks"))).containsExactly("record", "settings");
        assertThat(read(w.owner(), "/app-api/settings/projects/" + java.util.UUID.randomUUID()).getStatus()).isEqualTo(404);
        assertThat(read(w.owner(), "/app-api/settings/projects/not-an-id").getStatus()).isEqualTo(404);
    }

    @Test
    void anOwnerCreatesAndChangesAProjectAndItsSettingsAndALeadMayNot() throws Exception {
        var w = world();
        JsonNode created = done(w.owner(), "/app-api/settings/projects/create", Map.of("name", "Gamma", "code", "GAM", "description", "Third"));
        assertThat(created.path("status").asText()).isEqualTo("ok");
        assertThat(created.path("next").asText()).startsWith("/app/projects?id=");
        String id = created.path("next").asText().substring("/app/projects?id=".length());
        assertThat(done(w.owner(), "/app-api/settings/projects/create", Map.of("name", "Gamma", "code", "GAM")).path("status").asText()).isEqualTo("error");

        assertThat(done(w.owner(), "/app-api/settings/projects/update", Map.of("id", id, "name", "Gamma two", "code", "GAM", "enabled", "true")).path("status")
                .asText()).isEqualTo("ok");
        assertThat(data(w.owner(), "/app-api/settings/projects/" + id).path("title").asText()).isEqualTo("Gamma two");
        assertThat(done(w.owner(), "/app-api/settings/projects/settings", Map.of("id", id)).path("status").asText()).isEqualTo("ok");

        assertThat(act(w.lead(), "/app-api/settings/projects/create", Map.of("name", "Delta")).getStatus()).isEqualTo(403);
        assertThat(act(w.lead(), "/app-api/settings/projects/update", Map.of("id", id, "name", "x", "code", "y")).getStatus()).isEqualTo(403);
    }

    @Test
    void aLeadRunsThePeopleAndTheBrandsOfTheirOwnProjectAndNoOtherAndASellerCannot() throws Exception {
        var w = world();
        assertThat(read(w.seller(), "/app-api/settings/members").getStatus()).isEqualTo(404);
        assertThat(read(w.seller(), "/app-api/settings/brands").getStatus()).isEqualTo(404);
        assertThat(read(w.lead(), "/app-api/settings/members?project=" + w.beta().id()).getStatus()).isEqualTo(404);

        JsonNode members = data(w.lead(), "/app-api/settings/members?project=" + w.alpha().id());
        assertThat(members.path("project").asText()).isEqualTo(w.alpha().id().toString());
        assertThat(members.toString()).contains(w.seller().getEmail());
        assertThat(ids(members.path("blocks"))).containsExactly("members", "add", "transfer");

        Map<String, String> add = Map.of("project", w.alpha().id().toString(), "email", w.outsider().getEmail(), "role", "SELLER");
        assertThat(done(w.lead(), "/app-api/settings/members/add", add).path("status").asText()).isEqualTo("ok");
        assertThat(data(w.lead(), "/app-api/settings/members?project=" + w.alpha().id()).toString()).contains(w.outsider().getEmail());
        assertThat(done(w.lead(), "/app-api/settings/members/role", Map.of("project", w.alpha().id().toString(), "account", w.outsider().getId().toString(),
                "role", "REVIEWER")).path("status").asText()).isEqualTo("ok");
        JsonNode preview = done(w.lead(), "/app-api/settings/members/preview", Map.of("project", w.alpha().id().toString(), "from", w.seller().getId().toString(),
                "to", w.otherSeller().getId().toString()));
        assertThat(preview.path("next").asText()).contains("/app/projects/members?project=" + w.alpha().id(), "from=" + w.seller().getId());
        assertThat(data(w.lead(), preview.path("next").asText().replace("/app/projects/members", "/app-api/settings/members")).toString())
                .contains("transfer-preview");
        assertThat(done(w.lead(), "/app-api/settings/members/remove", Map.of("project", w.alpha().id().toString(), "account", w.outsider().getId().toString()))
                .path("status").asText()).isEqualTo("ok");
        assertThat(act(w.lead(), "/app-api/settings/members/add", Map.of("project", w.beta().id().toString(), "email", w.outsider().getEmail(), "role", "SELLER"))
                .getStatus()).isEqualTo(404);
        assertThat(act(w.seller(), "/app-api/settings/members/add", add).getStatus()).isEqualTo(403);

        assertThat(data(w.lead(), "/app-api/settings/brands?project=" + w.alpha().id()).path("blocks").size()).isGreaterThanOrEqualTo(2);
        assertThat(done(w.lead(), "/app-api/settings/brands/create", Map.of("project", w.alpha().id().toString(), "name", "Zeta", "code", "ZET")).path("status")
                .asText()).isEqualTo("ok");
        JsonNode brands = data(w.lead(), "/app-api/settings/brands?project=" + w.alpha().id());
        assertThat(brands.toString()).contains("Zeta");
    }

    @Test
    void aScreenStaysWithinTheBudgetOfStatements() throws Exception {
        var w = world();
        for (String path : List.of("/app-api/settings/members?project=" + w.alpha().id(), "/app-api/settings/brands?project=" + w.alpha().id(),
                "/app-api/settings/projects/" + w.alpha().id())) {
            nextRequest();
            var counted = QueryCounter.count(() -> mvc.perform(get(path).with(signedIn(userOf(w.owner())))).andReturn().getResponse());
            assertThat(counted.result().getStatus()).as(path).isEqualTo(200);
            assertThat(counted.count()).as(path + "\n" + counted.describe()).isLessThanOrEqualTo(15);
            assertThat(counted.result().getContentAsByteArray().length).isLessThan(150_000);
        }
    }
}
