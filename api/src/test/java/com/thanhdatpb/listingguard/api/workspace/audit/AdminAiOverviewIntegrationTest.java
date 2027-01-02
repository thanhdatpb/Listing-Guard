package com.thanhdatpb.listingguard.api.workspace.audit;

import static com.thanhdatpb.listingguard.api.console.ConsoleTestSupport.signedIn;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.thanhdatpb.listingguard.api.perf.CountingDataSourceConfig;
import com.thanhdatpb.listingguard.api.perf.QueryCounter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;

/**
 * The AI block of the admin overview with AI on (AI-INT04), through HTTP: the viewer's company only, no key or address, and within
 * the screen's query budget. The route is a loopback address that nothing listens on; opening the page sends nothing.
 */
@Import(CountingDataSourceConfig.class)
@TestPropertySource(properties = {"listing-guard.app.nav.enabled=true", "listing-guard.app.web.enabled=true", "listing-guard.console.mode=workspace",
        "listing-guard.llm.enabled=true", "listing-guard.llm.providers[0].id=stub",
        "listing-guard.llm.providers[0].base-url=http://127.0.0.1:9/v1", "listing-guard.llm.providers[0].model=stub-model",
        "listing-guard.llm.providers[0].key=sk-test-only-admin-page-0000", "listing-guard.llm.providers[0].requests-per-minute=10",
        "listing-guard.llm.providers[0].requests-per-day=10"})
class AdminAiOverviewIntegrationTest extends DashboardBase {

    @Autowired
    private ObjectMapper json;

    @Test
    void anOwnerSeesTheRoutesAndTheCompanysOwnRequestsOnly() throws Exception {
        var w = world();
        attempt(w.client(), "stub", "TIMEOUT");
        attempt(jdbc.queryForObject("INSERT INTO client (name) VALUES (?) RETURNING id", UUID.class,
                "other-" + UUID.randomUUID().toString().substring(0, 8)), "otherco-route", "OK");

        nextRequest();
        var counted = QueryCounter.count(() -> mvc.perform(get("/app-api/settings/admin").with(signedIn(userOf(w.owner())))).andReturn()
                .getResponse());
        String body = counted.result().getContentAsString(StandardCharsets.UTF_8);

        assertThat(counted.result().getStatus()).isEqualTo(200);
        assertThat(counted.count()).as(counted.describe()).isLessThanOrEqualTo(15);
        assertThat(body).doesNotContain("sk-test-only", "127.0.0.1", "otherco-route");
        JsonNode ai = null;
        for (JsonNode block : json.readTree(body).path("data").path("blocks")) {
            ai = block.path("id").asText().equals("ai") ? block : ai;
        }
        assertThat(ai).as(body).isNotNull();
        assertThat(rows(ai.path("tables").get(0))).containsExactly(List.of("stub", "stub-model", "Available"));
        assertThat(rows(ai.path("tables").get(1))).singleElement().satisfies(row ->
                assertThat(row).startsWith("stub", "stub-model", "0", "1", "1", "0", "0"));
    }

    private void attempt(UUID client, String provider, String outcome) {
        jdbc.update("""
                INSERT INTO llm_attempt (usage_day, id, client_id, purpose, provider_id, route_position, estimated_input_tokens,
                                         max_output_tokens, outcome, elapsed_ms, model)
                VALUES ((statement_timestamp() AT TIME ZONE 'UTC')::date, ?, ?, 'listing-context', ?, 1, 10, 64, ?, 3000, ?)
                """, UUID.randomUUID(), client, provider, outcome, provider + ":stub-model");
    }

    private static List<List<String>> rows(JsonNode table) {
        List<List<String>> rows = new ArrayList<>();
        table.path("rows").forEach(row -> {
            List<String> cells = new ArrayList<>();
            row.forEach(cell -> cells.add(cell.path("text").asText()));
            rows.add(cells);
        });
        return rows;
    }
}
