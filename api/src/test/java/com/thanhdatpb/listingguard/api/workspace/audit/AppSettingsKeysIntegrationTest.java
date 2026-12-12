package com.thanhdatpb.listingguard.api.workspace.audit;

import static com.thanhdatpb.listingguard.api.console.ConsoleTestSupport.signedIn;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.thanhdatpb.listingguard.api.client.ClientProvisioning;
import com.thanhdatpb.listingguard.api.console.ConsoleAccount;
import com.thanhdatpb.listingguard.api.perf.CountingDataSourceConfig;
import com.thanhdatpb.listingguard.api.perf.QueryCounter;
import java.net.URI;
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
 * {@code /app-api/settings/keys}: the keys of the client and its plan, the secret shown once and only in the answer that made it, the limit, the label rules, the
 * revoke that asks first, and a key of another client that is simply not found. Every client, person and key is synthetic.
 */
@Import(CountingDataSourceConfig.class)
@TestPropertySource(properties = {"listing-guard.app.nav.enabled=true", "listing-guard.app.web.enabled=true", "listing-guard.console.mode=workspace",
        "listing-guard.plans.enabled=true"})
class AppSettingsKeysIntegrationTest extends ListingPageBase {

    @Autowired
    private ObjectMapper json;
    @Autowired
    private ClientProvisioning provisioning;

    private static void nextRequest() {
        org.springframework.web.context.request.RequestContextHolder.resetRequestAttributes();
    }

    private MockHttpServletResponse read(ConsoleAccount who, String path) throws Exception {
        nextRequest();
        return mvc.perform(get(URI.create(path)).with(signedIn(userOf(who)))).andReturn().getResponse();
    }

    private JsonNode page(ConsoleAccount who) throws Exception {
        MockHttpServletResponse response = read(who, "/app-api/settings/keys");
        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(response.getHeader("Cache-Control")).contains("no-store");
        return json.readTree(response.getContentAsString(StandardCharsets.UTF_8)).path("data");
    }

    private MockHttpServletResponse act(ConsoleAccount who, String action, Map<String, String> values) throws Exception {
        nextRequest();
        return mvc.perform(post("/app-api/settings/keys/" + action).with(signedIn(userOf(who))).with(csrf().asHeader()).contentType("application/json")
                .content(json.writeValueAsString(Map.of("values", values)))).andReturn().getResponse();
    }

    private JsonNode done(ConsoleAccount who, String action, Map<String, String> values) throws Exception {
        MockHttpServletResponse response = act(who, action, values);
        assertThat(response.getStatus()).as(action + " " + response.getContentAsString(StandardCharsets.UTF_8)).isEqualTo(200);
        assertThat(response.getHeader("Cache-Control")).contains("no-store");
        return json.readTree(response.getContentAsString(StandardCharsets.UTF_8)).path("data");
    }

    private static JsonNode block(JsonNode page, String id) {
        List<String> ids = new ArrayList<>();
        for (JsonNode block : page.path("blocks")) {
            if (id.equals(block.path("id").asText())) {
                return block;
            }
            ids.add(block.path("id").asText());
        }
        throw new AssertionError("no block " + id + " in " + ids);
    }

    private int activeKeys(UUID client) {
        return jdbc.queryForObject("SELECT count(*) FROM api_key WHERE client_id = ? AND revoked_at IS NULL", Integer.class, client);
    }

    @Test
    void aKeyIsMadeShownOnceListedByItsIdAndWorksOnTheApi() throws Exception {
        World w = world();
        JsonNode first = page(w.owner());
        assertThat(block(first, "keys").path("items").size()).isZero();
        assertThat(block(first, "create").path("forms").get(0).path("action").asText()).isEqualTo("keys/create");
        assertThat(first.path("tabs").toString()).contains("/app/projects/keys");

        JsonNode made = done(w.owner(), "create", Map.of("label", "  Export script  "));
        JsonNode issued = block(made, "issued");
        JsonNode secret = issued.path("forms").get(0).path("fields").get(0);
        assertThat(secret.path("type").asText()).isEqualTo("secret");
        String key = secret.path("value").asText();
        assertThat(key).isNotBlank();
        assertThat(issued.path("note").asText()).doesNotContain(key);

        // the list that is read again names the key by its id and label and never by its secret
        MockHttpServletResponse again = read(w.owner(), "/app-api/settings/keys");
        String body = again.getContentAsString(StandardCharsets.UTF_8);
        assertThat(body).doesNotContain(key).contains("Export script");
        assertThat(block(json.readTree(body).path("data"), "keys").path("items").size()).isEqualTo(1);
        assertThat(activeKeys(w.client())).isEqualTo(1);

        // the key is the key of the API: it opens the usage of the client
        nextRequest();
        assertThat(mvc.perform(get("/api/v1/usage").header("X-API-Key", key)).andReturn().getResponse().getStatus()).isEqualTo(200);
    }

    @Test
    void aLabelThatIsTooLongOrHoldsAControlCharacterMakesNothing() throws Exception {
        World w = world();
        assertThat(done(w.owner(), "create", Map.of("label", "x".repeat(ClientProvisioning.MAX_LABEL_LENGTH + 1))).path("status").asText()).isEqualTo("error");
        assertThat(done(w.owner(), "create", Map.of("label", "bad\u0007label")).path("error").asText()).isNotBlank();
        assertThat(activeKeys(w.client())).isZero();
    }

    @Test
    void theLimitStopsTheSixthKeyAndTheFormGoesAway() throws Exception {
        World w = world();
        for (int i = 0; i < 5; i++) {
            assertThat(done(w.lead(), "create", Map.of("label", "k" + i)).path("status").asText()).isEqualTo("ok");
        }
        JsonNode refused = done(w.lead(), "create", Map.of("label", "one more"));
        assertThat(refused.path("status").asText()).isEqualTo("error");
        assertThat(refused.path("error").asText()).contains("5");
        assertThat(activeKeys(w.client())).isEqualTo(5);
        JsonNode full = page(w.lead());
        assertThat(block(full, "create").path("forms").size()).isZero();
        assertThat(block(full, "keys").path("items").size()).isEqualTo(5);
    }

    @Test
    void aKeyIsRevokedAfterTheQuestionAndAKeyOfAnotherClientIsNotFound() throws Exception {
        World w = world();
        done(w.owner(), "create", Map.of("label", "old"));
        JsonNode item = block(page(w.owner()), "keys").path("items").get(0);
        JsonNode form = item.path("forms").get(0);
        assertThat(form.path("action").asText()).isEqualTo("keys/revoke");
        assertThat(form.path("confirm").asText()).isNotBlank();
        String id = form.path("fields").get(0).path("value").asText();

        assertThat(done(w.owner(), "revoke", Map.of("keyId", id)).path("status").asText()).isEqualTo("ok");
        assertThat(activeKeys(w.client())).isZero();
        assertThat(done(w.owner(), "revoke", Map.of("keyId", id)).path("notice").asText()).contains(id);
        assertThat(block(page(w.owner()), "keys").path("items").size()).isZero();

        String other = "synthetic-other-" + UUID.randomUUID().toString().substring(0, 8);
        provisioning.createClient(other);
        String foreign = provisioning.createKey(other, "theirs").keyId();
        assertThat(act(w.owner(), "revoke", Map.of("keyId", foreign)).getStatus()).isEqualTo(404);
        assertThat(act(w.owner(), "revoke", Map.of("keyId", "nope")).getStatus()).isEqualTo(404);
        assertThat(act(w.owner(), "nothing", Map.of()).getStatus()).isEqualTo(404);
    }

    @Test
    void thePlanAndTheMonthsUseAreOnThePage() throws Exception {
        World w = world();
        JsonNode plan = block(page(w.seller()), "plan");
        List<String> codes = new ArrayList<>();
        plan.path("figures").forEach(figure -> codes.add(figure.path("code").asText()));
        assertThat(codes).contains("plan", "used", "quota", "reset");
    }

    @Test
    void theScreenStaysWithinTheBudgetOfStatementsAndSize() throws Exception {
        World w = world();
        done(w.owner(), "create", Map.of("label", "budget"));
        nextRequest();
        var counted = QueryCounter.count(() -> mvc.perform(get("/app-api/settings/keys").with(signedIn(userOf(w.owner())))).andReturn().getResponse());
        assertThat(counted.result().getStatus()).isEqualTo(200);
        assertThat(counted.count()).as(counted.describe()).isLessThanOrEqualTo(15);
        assertThat(counted.result().getContentAsByteArray().length).isLessThan(150_000);
    }
}
