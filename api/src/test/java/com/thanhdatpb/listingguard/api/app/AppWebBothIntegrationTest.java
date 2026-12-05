package com.thanhdatpb.listingguard.api.app;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.forwardedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

@TestPropertySource(properties = "listing-guard.console.auth-mode=both")
class AppWebBothIntegrationTest extends AppWebAccessIntegrationTest {

    @Test
    void withoutAnAccessAssertionTheAppCanUseMagicLinkSignIn() throws Exception {
        mvc.perform(get("/app/listings")).andExpect(status().isOk()).andExpect(forwardedUrl("/app/index.html"));
        mvc.perform(get("/app-api/nav")).andExpect(status().isUnauthorized());
        mvc.perform(get("/login").param("next", "/app/listings")).andExpect(status().isOk());
    }
}
