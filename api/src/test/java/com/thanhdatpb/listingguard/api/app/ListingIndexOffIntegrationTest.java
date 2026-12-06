package com.thanhdatpb.listingguard.api.app;

import static com.thanhdatpb.listingguard.api.console.ConsoleTestSupport.signedIn;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

/** With {@code listing-guard.app.listings.enabled=false} the list of listings is the console's, as before (ADR-085): the address, the menu and the API say so. */
@TestPropertySource(properties = {"listing-guard.app.web.enabled=true", "listing-guard.app.listings.enabled=false"})
class ListingIndexOffIntegrationTest extends AppApiTestBase {

    @Test
    void theAddressOfTheScreenLeadsToTheConsolePage() throws Exception {
        mvc.perform(get("/app/listings").with(signedIn(user("seller")))).andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/console/workspace"));
    }

    @Test
    void theMenuPointsToTheConsoleAndTheApiIsAsIfItWereNeverThere() throws Exception {
        var frame = body(mvc.perform(get("/app-api/nav").with(signedIn(user("seller")))).andExpect(status().isOk()).andReturn());
        List<String> hrefs = new ArrayList<>();
        for (JsonNode group : frame.path("nav").path("groups")) {
            if (group.path("item").path("code").asText().equals("LISTINGS")) {
                group.path("tabs").forEach(tab -> hrefs.add(tab.path("href").asText()));
            }
        }
        assertThat(hrefs).isNotEmpty().allMatch(href -> href.startsWith("/console/"));
        mvc.perform(get("/app-api/listings").with(signedIn(user("seller")))).andExpect(status().isNotFound());
        mvc.perform(get("/app-api/listings/export").with(signedIn(user("seller")))).andExpect(status().isNotFound());
        // the old page is untouched
        mvc.perform(get("/console/workspace").with(signedIn(user("seller")))).andExpect(status().isOk());
    }
}
