package com.thanhdatpb.listingguard.api.workspace.duplicates;

import static com.thanhdatpb.listingguard.api.console.ConsoleTestSupport.signedIn;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.fasterxml.jackson.databind.JsonNode;
import com.thanhdatpb.listingguard.api.app.duplicates.DuplicatesScreen;
import com.thanhdatpb.listingguard.api.workspace.duplicates.DuplicateFinder.Basis;
import com.thanhdatpb.listingguard.api.workspace.duplicates.DuplicateFinder.Result;
import com.thanhdatpb.listingguard.api.workspace.duplicates.DuplicateFinder.State;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.context.request.RequestContextHolder;

/** No AI sidecar (ADR-081 §1.3): the search is on, there is no job and no vector, and nothing fails or claims that a listing has no duplicate. */
class DuplicateSidecarOffIntegrationTest extends DuplicateTestBase {

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("listing-guard.ai.sidecar.base-url", () -> "");
        registry.add("listing-guard.workspace.duplicates.enabled", () -> "true");
    }

    @Autowired
    DuplicateFinder finder;
    @Autowired
    ObjectProvider<DuplicateIndex> index;
    @Autowired
    ObjectProvider<DuplicateWorker> worker;
    @Autowired
    DuplicatesScreen screen;
    @Autowired
    MockMvc mvc;

    @Test
    void thereIsNoJobAndNoVectorAndTheNearCopiesOfATitleAreStillFound() throws Exception {
        assertThat(index.getIfAvailable()).isNull();
        assertThat(worker.getIfAvailable()).isNull();
        assertThat(screen.available()).isTrue();
        assertThat(screen.comparesContents()).isFalse();
        World w = world();
        UUID x = w.listing(w.alphaShop, "X", "Funny cat mug for coffee lovers");
        UUID y = w.listing(w.alphaShop, "Y", "Funny cat mug for coffee lovers!");
        w.listing(w.betaShop, "B", "Funny cat mug for coffee lovers");

        Result result = finder.find(w.actor(w.seller), x).orElseThrow();
        assertThat(result.state()).isEqualTo(State.NOT_ENABLED);
        assertThat(result.matches()).hasSize(1);
        assertThat(result.matches().get(0).listingId()).isEqualTo(y);
        assertThat(result.matches().get(0).basis()).isEqualTo(Basis.TITLE);
        assertThat(result.similarElsewhere()).as("a copy of the title in another project is said as a yes, nothing more").isTrue();

        RequestContextHolder.resetRequestAttributes();
        MvcResult answer = mvc.perform(get("/app-api/listings/" + x + "/duplicates").with(signedIn(w.seller))).andReturn();
        assertThat(answer.getResponse().getStatus()).isEqualTo(200);
        JsonNode data = json.readTree(answer.getResponse().getContentAsString(StandardCharsets.UTF_8)).get("data");
        assertThat(data.get("state").asText()).isEqualTo("NOT_ENABLED");
        assertThat(data.get("matches")).hasSize(1);
    }

    @Test
    void nothingIsWrittenToTheListingsAndTheFinderNeverAsksTheDatabaseForAVector() {
        World w = world();
        UUID x = w.listing(w.alphaShop, "X", "A title nobody else has");
        Result result = finder.find(w.actor(w.owner), x).orElseThrow();
        assertThat(result.state()).isEqualTo(State.NOT_ENABLED);
        assertThat(result.matches()).isEmpty();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM workspace_listing WHERE client_id = ? AND content_embedding IS NOT NULL", Integer.class, w.client)).isZero();
    }
}
