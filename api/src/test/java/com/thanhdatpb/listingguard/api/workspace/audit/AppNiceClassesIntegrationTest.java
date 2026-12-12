package com.thanhdatpb.listingguard.api.workspace.audit;

import static com.thanhdatpb.listingguard.api.console.ConsoleTestSupport.signedIn;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.thanhdatpb.listingguard.api.console.ConsoleAccount;
import com.thanhdatpb.listingguard.api.perf.CountingDataSourceConfig;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.TestPropertySource;

/** {@code /app-api/settings/nice-classes}: the default Nice classes of a project, read by who sees it and saved by who manages it (ADR-082 §1.2). */
@Import({CountingDataSourceConfig.class, NoiseReductionAuditIntegrationTest.Words.class})
@TestPropertySource(properties = {"listing-guard.app.nav.enabled=true", "listing-guard.app.web.enabled=true", "listing-guard.console.mode=workspace",
        "listing-guard.trademark.noise-reduction.enabled=true"})
class AppNiceClassesIntegrationTest extends ListingPageBase {

    /** The shipped ruleset, naming the invented list that {@code Words} holds. */
    @org.springframework.test.context.DynamicPropertySource
    static void noiseRuleset(org.springframework.test.context.DynamicPropertyRegistry registry) throws java.io.IOException {
        NoiseReductionAuditIntegrationTest.ruleset(registry);
    }

    @Autowired
    private ObjectMapper json;

    /** The servlet test support keeps one request for a whole test: what a person holds in the projects is read again only in a new one. */
    private static void nextRequest() {
        org.springframework.web.context.request.RequestContextHolder.resetRequestAttributes();
    }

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
    void theNiceClassesAreReadByWhoSeesTheProjectAndSavedByTheOnesWhoManageIt() throws Exception {
        var w = world();
        String id = w.alpha().id().toString();
        JsonNode page = data(w.lead(), "/app-api/settings/nice-classes?project=" + id);
        assertThat(ids(page.path("blocks"))).containsExactly("nice");
        assertThat(page.path("blocks").get(0).path("forms").size()).isEqualTo(1);
        assertThat(done(w.lead(), "/app-api/settings/nice-classes/save", Map.of("project", id, "classes", "25,16")).path("status").asText()).isEqualTo("ok");
        assertThat(data(w.lead(), "/app-api/settings/nice-classes?project=" + id).toString()).contains("16,25");

        JsonNode readOnly = data(w.seller(), "/app-api/settings/nice-classes?project=" + id);
        assertThat(readOnly.path("blocks").get(0).path("forms").size()).isZero();
        assertThat(act(w.seller(), "/app-api/settings/nice-classes/save", Map.of("project", id, "classes", "9")).getStatus()).isEqualTo(403);
        assertThat(read(w.seller(), "/app-api/settings/nice-classes?project=" + w.beta().id()).getStatus()).isEqualTo(404);
        assertThat(read(w.seller(), "/app-api/settings/nice-classes?project=not-an-id").getStatus()).isEqualTo(404);
    }
}
