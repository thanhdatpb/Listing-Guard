package com.thanhdatpb.listingguard.api.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.forwardedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.thanhdatpb.listingguard.api.console.CloudflareAccessJwtVerifier;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledIfSystemProperty;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.util.HtmlUtils;

/**
 * Both ways in, with an Access application that covers only {@code /console/*} (ADR-108): the button of the card always starts the Access
 * sign-in through the console root, and the person goes on from there to the page of {@code /app} they asked for, with no loop.
 */
@TestPropertySource(properties = {
        "listing-guard.app.web.enabled=true",
        "listing-guard.console.auth-mode=both",
        "listing-guard.console.access-team-domain=https://example.cloudflareaccess.com",
        "listing-guard.console.access-aud=synthetic-aud",
        "listing-guard.console.access-allowed-domains=example.test"
})
@DisabledIfSystemProperty(named = "skip.web", matches = "true")
class AppWebAccessForwardIntegrationTest extends AppApiTestBase {

    private static final Pattern VIEW = Pattern.compile("<meta name=\"lg-sign-in\" content=\"([^\"]*)\">");

    @MockitoBean
    CloudflareAccessJwtVerifier verifier;

    @Test
    void theButtonStartsAtTheConsoleRootAndTheRememberedAppPageFollowsTheSignIn() throws Exception {
        when(verifier.verifyEmail("verified-owner")).thenReturn(user("owner").email());
        MockHttpSession session = new MockHttpSession();

        // 1. nobody is signed in: the app asks the server, which answers that, and the app goes to the sign-in page with the page it wanted
        mvc.perform(get("/app-api/nav").session(session)).andExpect(status().isUnauthorized());
        RequestContextHolder.resetRequestAttributes();
        // 2. the card keeps the page, and its button points at the console root, not at that page
        JsonNode card = view(mvc.perform(get("/login").param("next", "/app/overview").session(session)).andExpect(status().isOk()).andReturn());
        assertThat(card.path("kind").asText()).isEqualTo("CARD");
        assertThat(card.path("access").path("href").asText()).isEqualTo("/console/");
        assertThat(card.path("form").path("action").asText()).isEqualTo("/login");
        assertThat(card.path("error").isNull()).isTrue();
        RequestContextHolder.resetRequestAttributes();
        // 3. Access answers at the console root, and the person is sent on to the page that was kept
        mvc.perform(get("/console/").session(session).header("Cf-Access-Jwt-Assertion", "verified-owner"))
                .andExpect(status().isFound()).andExpect(redirectedUrl("/app/overview"));
        RequestContextHolder.resetRequestAttributes();
        // 4. that page opens (no second round through the sign-in page), and the server knows who they are
        mvc.perform(get("/app/overview").session(session)).andExpect(status().isOk()).andExpect(forwardedUrl("/app/index.html"));
        RequestContextHolder.resetRequestAttributes();
        mvc.perform(get("/app-api/nav").session(session)).andExpect(status().isOk());
    }

    @Test
    void openingTheAppWithNoAssertionShowsTheCardWithNoError() throws Exception {
        MockHttpSession session = new MockHttpSession();
        mvc.perform(get("/app/overview").session(session).header("Accept", "text/html")).andExpect(status().isOk());
        RequestContextHolder.resetRequestAttributes();

        JsonNode card = view(mvc.perform(get("/login").param("access", "denied").session(session)).andExpect(status().isOk()).andReturn());

        assertThat(card.path("kind").asText()).isEqualTo("CARD");
        assertThat(card.path("error").isNull()).isTrue();
    }

    @Test
    void aNewPasswordSignsOutTheOtherSessionOfTheAccountAndKeepsTheOneThatSetIt() throws Exception {
        when(verifier.verifyEmail("verified-owner")).thenReturn(user("owner").email());
        MockHttpSession first = new MockHttpSession();
        mvc.perform(get("/console/").session(first).header("Cf-Access-Jwt-Assertion", "verified-owner")).andExpect(status().is3xxRedirection());
        RequestContextHolder.resetRequestAttributes();
        mvc.perform(get("/app-api/nav").session(first)).andExpect(status().isOk());
        RequestContextHolder.resetRequestAttributes();

        // the person sets a password by link, in a second browser
        jdbc.update("DELETE FROM console_login_rate_limit");
        mvc.perform(post("/login/forgot").with(csrf()).param("email", user("owner").email())).andExpect(status().isOk());
        var mail = org.mockito.ArgumentCaptor.forClass(org.springframework.mail.SimpleMailMessage.class);
        org.mockito.Mockito.verify(mailSender).send(mail.capture());
        String token = Pattern.compile("[?&]token=([A-Za-z0-9_-]{43})").matcher(mail.getValue().getText()).results().findFirst().orElseThrow().group(1);
        MockHttpSession second = (MockHttpSession) mvc.perform(post("/login/verify").with(csrf()).param("token", token)
                        .param("password", "synthetic-password-1").param("confirm", "synthetic-password-1"))
                .andExpect(status().is3xxRedirection()).andReturn().getRequest().getSession(false);
        RequestContextHolder.resetRequestAttributes();

        mvc.perform(get("/app-api/nav").session(second)).andExpect(status().isOk());
        RequestContextHolder.resetRequestAttributes();
        // the first browser is signed out: the app is told so, and a page goes to the sign-in page with nothing said about why
        mvc.perform(get("/app-api/nav").session(first)).andExpect(status().isUnauthorized());
    }

    private JsonNode view(MvcResult result) throws Exception {
        Matcher meta = VIEW.matcher(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
        assertThat(meta.find()).isTrue();
        return json.readTree(HtmlUtils.htmlUnescape(meta.group(1)));
    }
}
