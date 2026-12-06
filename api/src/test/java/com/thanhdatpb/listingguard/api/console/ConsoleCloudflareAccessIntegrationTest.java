package com.thanhdatpb.listingguard.api.console;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.thanhdatpb.listingguard.api.TestcontainersConfig;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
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
    void ownerStartsOnProjectOverviewWhenTheBoardIsUnavailable() throws Exception {
        jdbc.update("INSERT INTO client (name) VALUES (?)", "owner-landing");
        jdbc.update("""
                INSERT INTO account (email, role, client_id)
                SELECT ?, 'OWNER', id FROM client WHERE name = ?
                """, "owner-landing@example.test", "owner-landing");
        jdbc.update("""
                INSERT INTO workspace_project (client_id, name, code, enabled, created_at, updated_at)
                SELECT id, 'Owner overview sample', 'LANDING', TRUE, now(), now() FROM client WHERE name = ?
                """, "owner-landing");
        when(verifier.verifyEmail("owner-jwt")).thenReturn("owner-landing@example.test");

        var landing = mvc.perform(get("/console/").header("Cf-Access-Jwt-Assertion", "owner-jwt"))
                .andExpect(status().is3xxRedirection()).andReturn();
        assertThat(landing.getResponse().getRedirectedUrl()).isEqualTo("/console/projects");
        mvc.perform(get("/console/projects").header("Cf-Access-Jwt-Assertion", "owner-jwt"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Owner overview sample")));
    }

    @Test
    void verifiedAllowlistedIdentityCreatesAnAccountOnTheConfiguredDefaultClient() throws Exception {
        when(verifier.verifyEmail("signed-jwt")).thenReturn("staff@example.test");
        mvc.perform(get("/console/").header("Cf-Access-Jwt-Assertion", "signed-jwt"))
                .andExpect(status().isOk());
        assertThat(jdbc.queryForObject("SELECT c.name FROM account a JOIN client c ON c.id=a.client_id WHERE a.email=?",
                String.class, "staff@example.test")).isEqualTo("console-default");
        assertThat(jdbc.queryForObject("SELECT plan_code FROM client WHERE name=?", String.class, "console-default"))
                .isEqualTo("FREE");
    }

    @Test
    void rejectsUnallowlistedIdentityAndDoesNotTrustBareEmailHeader() throws Exception {
        when(verifier.verifyEmail("outsider-jwt")).thenReturn("outsider@outside.test");
        mvc.perform(get("/console").header("Cf-Access-Jwt-Assertion", "outsider-jwt"))
                .andExpect(status().is3xxRedirection());
        mvc.perform(get("/login").param("access", "denied")).andExpect(status().isForbidden());

        mvc.perform(get("/console/").header("Cf-Access-Authenticated-User-Email", "unverified@example.test"))
                .andExpect(status().is3xxRedirection());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM account WHERE email IN (?,?)", Integer.class,
                "outsider@outside.test", "unverified@example.test")).isZero();
    }

    @Test
    void theAccessOnlyCardHasOneButtonAndNoEmailForm() throws Exception {
        String html = mvc.perform(get("/login")).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();

        assertThat(html).contains("href=\"/console/\">Sign in with company Google</a>")
                .doesNotContain("name=\"email\"").doesNotContain("lg-auth__divider");
    }

    @Test
    void theRefusedPageNamesTheIdentityAndOffersTheWayOut() throws Exception {
        when(verifier.verifyEmail("outsider-jwt")).thenReturn("outsider@outside.test");
        var session = new org.springframework.mock.web.MockHttpSession();
        mvc.perform(get("/console/").session(session).header("Cf-Access-Jwt-Assertion", "outsider-jwt"))
                .andExpect(status().is3xxRedirection());

        String html = mvc.perform(get("/login").param("access", "denied").session(session)).andExpect(status().isForbidden())
                .andReturn().getResponse().getContentAsString();

        assertThat(html).contains("This email has no access yet").contains("outsider@outside.test")
                .contains("You signed in with company Google").contains("action=\"/logout\"");
    }

    @Test
    void theAccessSignInPageIsInTheLanguageOfThePage() throws Exception {
        String english = mvc.perform(get("/login")).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String vietnamese = mvc.perform(get("/login").cookie(new jakarta.servlet.http.Cookie(ConsoleLocaleResolver.COOKIE, "vi")))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String deniedEnglish = mvc.perform(get("/login").param("access", "denied")).andExpect(status().isForbidden()).andReturn()
                .getResponse().getContentAsString();
        String deniedVietnamese = mvc.perform(get("/login").param("access", "denied")
                        .cookie(new jakarta.servlet.http.Cookie(ConsoleLocaleResolver.COOKIE, "vi")))
                .andExpect(status().isForbidden()).andReturn().getResponse().getContentAsString();

        assertThat(english).contains("Sign in with company Google").contains("Use the work email").doesNotContain("??");
        assertThat(vietnamese).contains("Đăng nhập bằng Google công ty").contains("Dùng email công ty đã được Lead hoặc quản trị thêm vào project.")
                .doesNotContain("Sign in with").doesNotContain("??");
        // refused with nobody named: the card, which says so
        assertThat(deniedEnglish).contains("Cloudflare Access did not say who you are.").contains("Sign in with company Google");
        assertThat(deniedVietnamese).contains("Cloudflare Access chưa cho biết bạn là ai.");
    }
}
