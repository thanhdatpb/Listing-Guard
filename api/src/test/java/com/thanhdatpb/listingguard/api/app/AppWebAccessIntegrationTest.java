package com.thanhdatpb.listingguard.api.app;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.forwardedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.thanhdatpb.listingguard.api.console.CloudflareAccessJwtVerifier;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.web.context.request.RequestContextHolder;

@TestPropertySource(properties = {
        "listing-guard.app.web.enabled=true",
        "listing-guard.console.auth-mode=cloudflare-access",
        "listing-guard.console.access-team-domain=https://example.cloudflareaccess.com",
        "listing-guard.console.access-aud=synthetic-aud",
        "listing-guard.console.access-allowed-domains=example.test"
})
class AppWebAccessIntegrationTest extends AppApiTestBase {

    @MockitoBean
    CloudflareAccessJwtVerifier verifier;

    @Test
    void accessSignInAtAppEstablishesTheConsoleSession() throws Exception {
        when(verifier.verifyEmail("verified-owner")).thenReturn(user("owner").email());
        var session = new MockHttpSession();
        mvc.perform(get("/app/overview").session(session).header("Cf-Access-Jwt-Assertion", "verified-owner"))
                .andExpect(status().isOk()).andExpect(forwardedUrl("/app/index.html"));
        RequestContextHolder.resetRequestAttributes();
        mvc.perform(get("/app-api/nav").session(session)).andExpect(status().isOk())
                .andExpect(jsonPath("$.nav.viewer.clientRole.code").value("OWNER"));
    }

    @Test
    void disallowedAccessIdentityGoesToDenialPage() throws Exception {
        when(verifier.verifyEmail("other-identity")).thenReturn("outside@outside.test");
        mvc.perform(get("/app").header("Cf-Access-Jwt-Assertion", "other-identity"))
                .andExpect(redirectedUrl("/login?access=denied"));
    }

    @Test
    @org.junit.jupiter.api.condition.DisabledIfSystemProperty(named = "skip.web", matches = "true")
    void theRefusedIdentityIsNamedOnTheAppsPageWithStatus403() throws Exception {
        when(verifier.verifyEmail("other-identity")).thenReturn("outside@outside.test");
        var session = new MockHttpSession();
        mvc.perform(get("/app").session(session).header("Cf-Access-Jwt-Assertion", "other-identity"))
                .andExpect(redirectedUrl("/login?access=denied"));
        RequestContextHolder.resetRequestAttributes();
        mvc.perform(get("/login").session(session).param("access", "denied"))
                .andExpect(status().isForbidden())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.content()
                        .string(org.hamcrest.Matchers.allOf(org.hamcrest.Matchers.containsString("lg-sign-in"),
                                org.hamcrest.Matchers.containsString("&quot;REFUSED&quot;"),
                                org.hamcrest.Matchers.containsString("outside@outside.test"))));
    }
}
