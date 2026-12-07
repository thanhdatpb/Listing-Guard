package com.thanhdatpb.listingguard.api.app;

import static com.thanhdatpb.listingguard.api.console.ConsoleTestSupport.signedIn;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

@TestPropertySource(properties = {
        "listing-guard.app.web.enabled=true",
        "listing-guard.app.quick-check.enabled=false"
})
class ListingCheckDisabledIntegrationTest extends AppApiTestBase {

    @Test
    void everyListingCheckAddressIsNotFoundWhenQuickCheckIsOff() throws Exception {
        mvc.perform(get("/app-api/check/listings").with(signedIn(user("seller"))))
                .andExpect(status().isNotFound());
        mvc.perform(get("/app-api/check/listings/sample").with(signedIn(user("seller"))))
                .andExpect(status().isNotFound());
    }
}
