package com.thanhdatpb.listingguard.api.app;

import static com.thanhdatpb.listingguard.api.console.ConsoleTestSupport.signedIn;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.forwardedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.hamcrest.Matchers;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

/** The classic sign-in still works when the navigation flag is on but the React shell is off. */
@TestPropertySource(properties = "listing-guard.app.web.enabled=false")
class AppWebOffSignInIntegrationTest extends AppApiTestBase {

    @Test
    void rootUsesTheFallbackAndTheSignedInAppEndsAtThePausedPage() throws Exception {
        mvc.perform(get("/")).andExpect(status().isOk())
                .andExpect(content().string(Matchers.containsString("lg-auth")));
        var signedIn = signedIn(user("owner"));
        mvc.perform(get("/").with(signedIn)).andExpect(status().isFound()).andExpect(redirectedUrl("/console/"));
        mvc.perform(get("/app/").with(signedIn)).andExpect(forwardedUrl("/login/app-off"));
        mvc.perform(get("/login/app-off").with(signedIn)).andExpect(status().isServiceUnavailable())
                .andExpect(content().string(Matchers.containsString("action=\"/logout\"")));
    }
}
