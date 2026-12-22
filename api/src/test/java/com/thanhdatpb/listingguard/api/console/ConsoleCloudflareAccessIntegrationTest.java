package com.thanhdatpb.listingguard.api.console;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.thanhdatpb.listingguard.api.TestcontainersConfig;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest(properties = {
        "listing-guard.console.enabled=true",
        "listing-guard.console.mode=workspace",
        "listing-guard.workspace.enabled=true",
        "listing-guard.workspace.projects.enabled=true",
        "spring.servlet.multipart.max-file-size=25MB",
        "spring.servlet.multipart.max-request-size=60MB",
        "listing-guard.workspace.dashboards.enabled=true",
        "listing-guard.console.base-url=https://console.example.test",
        "listing-guard.console.auth-mode=cloudflare-access",
        "listing-guard.console.access-team-domain=https://example.cloudflareaccess.com",
        "listing-guard.console.access-aud=aud-123",
        "listing-guard.console.access-allowed-domains=example.test",
        "listing-guard.console.access-auto-create=true",
        "listing-guard.console.access-default-client-name=console-default"
})
@ActiveProfiles("test")
@AutoConfigureMockMvc
@Import(TestcontainersConfig.class)
class ConsoleCloudflareAccessIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @MockitoBean CloudflareAccessJwtVerifier verifier;

    @Test
    void rejectsUnallowlistedIdentityAndDoesNotTrustBareEmailHeader() throws Exception {
        when(verifier.verifyEmail("outsider-jwt")).thenReturn("outsider@outside.test");
        mvc.perform(get("/console").header("Cf-Access-Jwt-Assertion", "outsider-jwt"))
                .andExpect(status().is3xxRedirection());
        mvc.perform(get("/login").param("access", "denied")).andExpect(status().isOk());

        mvc.perform(get("/console/").header("Cf-Access-Authenticated-User-Email", "unverified@example.test"))
                .andExpect(status().is3xxRedirection());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM account WHERE email IN (?,?)", Integer.class,
                "outsider@outside.test", "unverified@example.test")).isZero();
    }

    @Test
    void theAccessOnlyCardHasOneButtonAndNoEmailForm() throws Exception {
        String html = mvc.perform(get("/login")).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();

        assertThat(html).contains("href=\"/console/\"")
                .doesNotContain("name=\"email\"").doesNotContain("lg-auth__divider");
    }

    @Test
    void theAccessSignInPageIsInTheLanguageOfThePage() throws Exception {
        String english = mvc.perform(get("/login")).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String vietnamese = mvc.perform(get("/login").cookie(new jakarta.servlet.http.Cookie(ConsoleLocaleResolver.COOKIE, "vi")))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        // an assertion that could not be verified is the one case that says so
        MockHttpSession expired = new MockHttpSession();
        mvc.perform(get("/console/").session(expired).header("Cf-Access-Jwt-Assertion", "expired-jwt")).andExpect(status().is3xxRedirection());
        String deniedEnglish = mvc.perform(get("/login").param("access", "denied").session(expired)).andExpect(status().isForbidden()).andReturn()
                .getResponse().getContentAsString();
        MockHttpSession expiredAgain = new MockHttpSession();
        mvc.perform(get("/console/").session(expiredAgain).header("Cf-Access-Jwt-Assertion", "expired-jwt")).andExpect(status().is3xxRedirection());
        String deniedVietnamese = mvc.perform(get("/login").param("access", "denied").session(expiredAgain)
                        .cookie(new jakarta.servlet.http.Cookie(ConsoleLocaleResolver.COOKIE, "vi")))
                .andExpect(status().isForbidden()).andReturn().getResponse().getContentAsString();

        assertThat(english).contains("Sign in with Google").contains("<h1 class=\"lg-auth__title\">Sign in</h1>").doesNotContain("??");
        assertThat(vietnamese).contains("Đăng nhập bằng Google").doesNotContain("Continue with").doesNotContain("??");
        assertThat(deniedEnglish).contains("Could not sign you in. Select the button to try again.").contains("Sign in with Google");
        assertThat(deniedVietnamese).contains("Chưa đăng nhập được. Bấm nút để thử lại.");
    }
}
