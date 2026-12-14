package com.thanhdatpb.listingguard.api.app;

import static com.thanhdatpb.listingguard.api.console.ConsoleTestSupport.signedIn;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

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

}
