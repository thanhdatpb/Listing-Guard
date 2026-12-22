package com.thanhdatpb.listingguard.api.console;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.thanhdatpb.listingguard.api.TestcontainersConfig;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/** Both ways in (UX-7), with an Access application that asks by e-mail: the card, the way back, and the identity the console refuses. */
@SpringBootTest(properties = {
        "listing-guard.console.enabled=true",
        "listing-guard.console.base-url=https://console.example.test",
        "listing-guard.console.mail-from=noreply@example.test",
        "spring.mail.host=mail.example.test",
        "listing-guard.console.auth-mode=both",
        "listing-guard.console.access-team-domain=https://example.cloudflareaccess.com",
        "listing-guard.console.access-aud=aud-123",
        "listing-guard.console.access-allowed-domains=allowed.example.test",
        "listing-guard.console.access-provider=email"
})
@ActiveProfiles("test")
@AutoConfigureMockMvc
@Import(TestcontainersConfig.class)
class ConsoleSignInBothIntegrationTest {

    @Autowired
    MockMvc mvc;
    @MockitoBean
    CloudflareAccessJwtVerifier verifier;
    @MockitoBean
    JavaMailSender mailSender;

    @Test
    void rootIsThePublicSignInPageAndLogoutExpiresTheAccessCookie() throws Exception {
        mvc.perform(post("/logout").with(user("synthetic@example.test")).with(csrf()))
                .andExpect(status().is3xxRedirection())
                .andExpect(header().string("Location", "/?logout"))
                .andExpect(header().stringValues("Set-Cookie", org.hamcrest.Matchers.hasItem(containsString(
                        "CF_Authorization=; Path=/; Max-Age=0;"))));
    }

    @Test
    void thePasswordFormComesFirstAndTheAccessButtonIsTheSecondWay() throws Exception {
        String html = html(mvc.perform(get("/login")).andExpect(status().isOk()).andReturn());

        assertThat(html).contains("href=\"/console/\"", "Sign in with company email", "lg-auth__divider")
                .containsPattern("<button type=\"submit\" class=\"[^\"]*lg-btn--primary");
        assertThat(html.indexOf("name=\"email\"")).isLessThan(html.indexOf("lg-auth__divider"))
                .isLessThan(html.indexOf("Sign in with company email"));
    }

    @Test
    void theAccessButtonAlwaysStartsTheSignInThroughTheConsoleRoot() throws Exception {
        // ADR-108: the page that was asked for is kept in the session and the person is sent there after Access answers, so the button
        // never points at a page that an Access application may not cover
        assertThat(html(mvc.perform(get("/login").param("next", "/console/report?days=7")).andReturn()))
                .contains("href=\"/console/\"").doesNotContain("days=7");
        assertThat(html(mvc.perform(get("/login").param("next", "//evil.example")).andReturn()))
                .contains("href=\"/console/\"").doesNotContain("evil.example");
    }

    @Test
    void arrivingWithNoAssertionShowsTheCardWithNoErrorAndNoRefusal() throws Exception {
        MockHttpSession session = new MockHttpSession();
        mvc.perform(get("/console/report").session(session).header(HttpHeaders.ACCEPT, "text/html"))
                .andExpect(status().is3xxRedirection()).andExpect(header().string("Location", "/"));

        String html = html(mvc.perform(get("/login").session(session)).andExpect(status().isOk()).andReturn());

        assertThat(html).contains("name=\"email\"").doesNotContain("Could not sign you in").doesNotContain("lg-auth__error");
        // the old address of a refusal, opened by hand, says nothing either
        assertThat(html(mvc.perform(get("/login").param("access", "denied")).andExpect(status().isOk()).andReturn()))
                .doesNotContain("Could not sign you in");
    }

    @Test
    void anAssertionThatCannotBeVerifiedIsTheOnlyCaseThatShowsAnError() throws Exception {
        when(verifier.verifyEmail("expired-jwt")).thenReturn(null);
        MockHttpSession session = new MockHttpSession();
        mvc.perform(get("/console/report").session(session).header("Cf-Access-Jwt-Assertion", "expired-jwt")
                        .header(HttpHeaders.ACCEPT, "text/html"))
                .andExpect(status().is3xxRedirection()).andExpect(header().string("Location", "/?access=denied"));

        String html = html(mvc.perform(get("/login").param("access", "denied").session(session))
                .andExpect(status().isForbidden()).andReturn());
        assertThat(html).contains("Could not sign you in. Select the button to try again.").contains("name=\"email\"");
        // said once
        assertThat(html(mvc.perform(get("/login").param("access", "denied").session(session)).andExpect(status().isOk()).andReturn()))
                .doesNotContain("Could not sign you in");
    }

    @Test
    void anIdentityWithoutAccessIsNamedAndCanSignOutOfBothSessions() throws Exception {
        when(verifier.verifyEmail("outsider-jwt")).thenReturn("outsider@outside.example.test");
        MockHttpSession session = new MockHttpSession();
        mvc.perform(get("/console/report").session(session).header("Cf-Access-Jwt-Assertion", "outsider-jwt")
                        .header(HttpHeaders.ACCEPT, "text/html"))
                .andExpect(status().is3xxRedirection()).andExpect(header().string("Location", "/?access=denied"));

        String html = html(mvc.perform(get("/login").param("access", "denied").session(session))
                .andExpect(status().isForbidden()).andReturn());

        assertThat(html).contains("This email is not allowed yet").contains("outsider@outside.example.test")
                .contains("has not been given permission to use the system").contains("href=\"/logout\"")
                .doesNotContain("data-copy=").doesNotContain("name=\"email\"");
        mvc.perform(post("/logout").session(session).with(csrf())).andExpect(status().is3xxRedirection())
                .andExpect(header().string("Location", "/?logout"));
    }

    @Test
    void aRefusalThatNamedNobodyShowsTheCard() throws Exception {
        String html = html(mvc.perform(get("/login").param("access", "denied")).andExpect(status().isOk()).andReturn());

        assertThat(html).contains("Sign in with company email").contains("name=\"email\"").doesNotContain("This email is not allowed yet");
    }

    private static String html(MvcResult result) throws Exception {
        return result.getResponse().getContentAsString(StandardCharsets.UTF_8);
    }
}
