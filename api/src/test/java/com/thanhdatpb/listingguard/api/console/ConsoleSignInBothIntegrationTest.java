package com.thanhdatpb.listingguard.api.console;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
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
    void theAccessButtonComesFirstAndTheEmailLinkIsTheSecondWay() throws Exception {
        String html = html(mvc.perform(get("/login")).andExpect(status().isOk()).andReturn());

        assertThat(html).contains("<a class=\"lg-btn lg-btn--primary lg-btn--block\" href=\"/console/\">Sign in with company email</a>")
                .contains("or get a link by email").contains("Send sign-in link").doesNotContain("autofocus")
                .doesNotContainPattern("<button type=\"submit\" class=\"[^\"]*lg-btn--primary");
        assertThat(html.indexOf("Sign in with company email")).isLessThan(html.indexOf("name=\"email\""));
    }

    @Test
    void theAccessButtonLeadsBackToThePageThatWasAskedForAndNowhereElse() throws Exception {
        assertThat(html(mvc.perform(get("/login").param("next", "/console/report?days=7")).andReturn()))
                .contains("href=\"/console/report?days=7\"");
        assertThat(html(mvc.perform(get("/login").param("next", "//evil.example")).andReturn()))
                .contains("href=\"/console/\"").doesNotContain("evil.example");
    }

    @Test
    void anIdentityWithoutAccessIsNamedAndCanSignOutOfBothSessions() throws Exception {
        when(verifier.verifyEmail("outsider-jwt")).thenReturn("outsider@outside.example.test");
        MockHttpSession session = new MockHttpSession();
        mvc.perform(get("/console/report").session(session).header("Cf-Access-Jwt-Assertion", "outsider-jwt")
                        .header(HttpHeaders.ACCEPT, "text/html"))
                .andExpect(status().is3xxRedirection()).andExpect(header().string("Location", "/login?access=denied"));

        String html = html(mvc.perform(get("/login").param("access", "denied").session(session))
                .andExpect(status().isForbidden()).andReturn());

        assertThat(html).contains("This email has no access yet").contains("outsider@outside.example.test")
                .contains("You confirmed your company email").contains("data-copy=\"outsider@outside.example.test\"")
                .contains("action=\"/logout\"").contains("name=\"_csrf\"").doesNotContain("name=\"email\"");
        mvc.perform(post("/logout").session(session).with(csrf())).andExpect(status().is3xxRedirection())
                .andExpect(header().string("Location", "/cdn-cgi/access/logout"));
    }

    @Test
    void aRefusalThatNamedNobodyShowsTheCard() throws Exception {
        String html = html(mvc.perform(get("/login").param("access", "denied")).andExpect(status().isForbidden()).andReturn());

        assertThat(html).contains("Sign in with company email").contains("name=\"email\"").doesNotContain("This email has no access yet");
    }

    private static String html(MvcResult result) throws Exception {
        return result.getResponse().getContentAsString(StandardCharsets.UTF_8);
    }
}
