package com.thanhdatpb.listingguard.api.app;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;

import com.thanhdatpb.listingguard.api.console.CloudflareAccessJwtVerifier;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

@TestPropertySource(properties = {
        "listing-guard.console.auth-mode=both",
        "listing-guard.console.access-team-domain=https://example.cloudflareaccess.com",
        "listing-guard.console.access-aud=aud-123",
        "listing-guard.console.access-allowed-domains=example.test"
})
class OwnerBothModesLandingIntegrationTest extends OwnerMagicLinkLandingIntegrationTest {

    @MockitoBean
    CloudflareAccessJwtVerifier verifier;

    @Test
    void ownerOpensThePortfolioAfterAccessSignInInBothMode() throws Exception {
        when(verifier.verifyEmail("owner-jwt")).thenReturn(user("owner").email());
        var landing = mvc.perform(get("/console/").header("Cf-Access-Jwt-Assertion", "owner-jwt"))
                .andExpect(redirectedUrl("/console/workspace/dashboard")).andReturn();

        assertOwnerPortfolio((MockHttpSession) landing.getRequest().getSession(false));
    }
}
