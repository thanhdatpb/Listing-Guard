package com.thanhdatpb.listingguard.api.console;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.thanhdatpb.listingguard.api.TestcontainersConfig;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/** The pages of the sign-in by e-mail link (UX-7): what they offer, the pause before another link, the used link and the way back. */
@SpringBootTest(properties = {
        "listing-guard.console.enabled=true",
        "listing-guard.console.base-url=https://console.example.test",
        "listing-guard.console.mail-from=noreply@example.test",
        "listing-guard.console.gmail-domains=@Studio.example.test",
        "spring.mail.host=mail.example.test"
})
@ActiveProfiles("test")
@AutoConfigureMockMvc
@Import(TestcontainersConfig.class)
class ConsoleSignInIntegrationTest {

    private static final Pattern SECONDS = Pattern.compile("<span data-resend-seconds=\"(\\d+)\"([^>]*)>");
    private static final Pattern BUTTON = Pattern.compile("<button[^>]*data-resend[^>]*>");
    private static final Pattern SCRIPT = Pattern.compile("<script([^>]*)>(.*?)</script>", Pattern.DOTALL);

    private static final String PASSWORD = "synthetic-password-1";

    @Autowired
    MockMvc mvc;
    @Autowired
    JdbcTemplate jdbc;
    @MockitoBean
    JavaMailSender mailSender;

    @BeforeEach
    void freshLimits() {
        jdbc.update("DELETE FROM console_login_rate_limit");
    }

    @Test
    void theCardAsksForTheEmailAndThePasswordAndNothingElse() throws Exception {
        String html = html(mvc.perform(get("/login")).andExpect(status().isOk()).andReturn());

        assertThat(html).contains("action=\"/login\"").contains("autocomplete=\"username\"").contains("type=\"password\"")
                .contains("autocomplete=\"current-password\"").contains("href=\"/login/forgot\"").contains("lg-btn--primary")
                .doesNotContain("sign-in link").doesNotContain("href=\"/console/\"").doesNotContain("lg-auth__divider")
                .doesNotContain("aria-invalid").doesNotContain("Sign in with");
    }

    @Test
    void thePasswordOfTheLinkSignsInAndAWrongOneDoesNot() throws Exception {
        String email = address("password");
        mvc.perform(post("/login/forgot").with(csrf()).param("email", email)).andExpect(status().isOk());
        String token = lastToken();
        // a refused password leaves the link unused
        assertThat(html(mvc.perform(post("/login/verify").with(csrf()).param("token", token)
                .param("password", "short").param("confirm", "short")).andReturn())).contains("at least 10 characters");
        assertThat(html(mvc.perform(post("/login/verify").with(csrf()).param("token", token)
                .param("password", PASSWORD).param("confirm", PASSWORD + "x")).andReturn())).contains("The two passwords differ.");
        mvc.perform(post("/login/verify").with(csrf()).param("token", token).param("password", PASSWORD).param("confirm", PASSWORD))
                .andExpect(status().is3xxRedirection());
        assertThat(jdbc.queryForObject("SELECT password_hash FROM account WHERE email = ?", String.class, email))
                .startsWith("$2").doesNotContain(PASSWORD);

        mvc.perform(post("/login").with(csrf()).param("email", email.toUpperCase(java.util.Locale.ROOT)).param("password", PASSWORD))
                .andExpect(status().is3xxRedirection());
        assertThat(html(mvc.perform(post("/login").with(csrf()).param("email", email).param("password", "another-password"))
                .andExpect(status().isOk()).andReturn())).contains("Email or password is incorrect.");
        assertThat(html(mvc.perform(post("/login").with(csrf()).param("email", unknown("nobody")).param("password", PASSWORD))
                .andExpect(status().isOk()).andReturn())).contains("Email or password is incorrect.");
    }

    @Test
    void wrongPasswordsAreLimitedAndTheRightOneThenWaitsToo() throws Exception {
        String email = address("limit");
        mvc.perform(post("/login/forgot").with(csrf()).param("email", email)).andExpect(status().isOk());
        mvc.perform(post("/login/verify").with(csrf()).param("token", lastToken()).param("password", PASSWORD)
                .param("confirm", PASSWORD)).andExpect(status().is3xxRedirection());
        for (int attempt = 0; attempt < 5; attempt++) {
            mvc.perform(post("/login").with(csrf()).param("email", email).param("password", "another-password"))
                    .andExpect(status().isOk());
        }

        assertThat(html(mvc.perform(post("/login").with(csrf()).param("email", email).param("password", PASSWORD))
                .andExpect(status().isOk()).andReturn())).contains("Too many attempts.");
    }

    @Test
    void aWrongAddressIsToldNextToItsField() throws Exception {
        String html = html(mvc.perform(post("/login/forgot").with(csrf()).param("email", "not an email")).andExpect(status().isOk()).andReturn());

        assertThat(html).contains("aria-invalid=\"true\"").contains("aria-describedby=\"email-error\"").contains("id=\"email-error\"")
                .contains("Enter a valid email address.").contains("value=\"not an email\"");
        verify(mailSender, never()).send(any(SimpleMailMessage.class));
    }

    @Test
    void thePauseBeforeAnotherLinkIsTheServersAndFollowsTheLimit() throws Exception {
        String email = address("countdown");
        for (int attempt = 1; attempt <= 4; attempt++) {
            String page = html(ask(email));
            Matcher pause = SECONDS.matcher(page);
            assertThat(pause.find()).isTrue();
            assertThat(pause.group(1)).as("attempt " + attempt).isEqualTo("60");
            assertThat(pause.group(2)).as("hidden until the script counts it").contains("hidden");
            assertThat(button(page)).doesNotContain("disabled").contains("aria-describedby=\"resend-note\"");
            assertThat(page).contains("at most 5 times in 15 minutes").contains("1:00").contains("id=\"resend-note\"");
        }
        for (int attempt = 5; attempt <= 6; attempt++) {
            String page = html(ask(email));
            Matcher pause = SECONDS.matcher(page);
            assertThat(pause.find()).isTrue();
            // nothing more until the window of the limit ends, and the page says so without a script
            assertThat(Long.parseLong(pause.group(1))).isBetween(1L, 900L);
            assertThat(pause.group(2)).doesNotContain("hidden");
            assertThat(button(page)).contains("disabled");
        }
        verify(mailSender, times(5)).send(any(SimpleMailMessage.class));
    }

    @Test
    void gmailIsOfferedOnlyForTheDomainsThatReadThere() throws Exception {
        assertThat(html(ask(address("lan").replace("@example.test", "@studio.example.test"))))
                .contains("href=\"https://mail.google.com/\"").contains("rel=\"noopener noreferrer\"").contains("Open Gmail");
        assertThat(html(ask(address("lan")))).doesNotContain("mail.google.com").contains("Use another email");
    }

    @Test
    void aUsedLinkAndAnExpiredLinkOfferANewOneToTheAddressTypedInThisBrowser() throws Exception {
        String email = address("used");
        MockHttpSession session = new MockHttpSession();
        mvc.perform(post("/login/forgot").session(session).with(csrf()).param("email", email)).andExpect(status().isOk());
        String token = lastToken();
        mvc.perform(post("/login/verify").session(new MockHttpSession()).with(csrf()).param("token", token).param("password", PASSWORD).param("confirm", PASSWORD))
                .andExpect(status().is3xxRedirection());

        for (MvcResult answer : List.of(
                mvc.perform(get("/login/verify").session(session).param("token", token)).andReturn(),
                mvc.perform(post("/login/verify").session(session).with(csrf()).param("token", token).param("password", PASSWORD).param("confirm", PASSWORD)).andReturn())) {
            assertThat(html(answer)).contains("This link has expired or been used").contains("Send a new link")
                    .contains("value=\"" + email + "\"").contains("action=\"/login/forgot\"");
        }
        // another browser is not told whose link it was
        assertThat(html(mvc.perform(get("/login/verify").param("token", token)).andReturn()))
                .contains("This link has expired or been used").doesNotContain(email);

        mvc.perform(post("/login/forgot").session(session).with(csrf()).param("email", email)).andExpect(status().isOk());
        String second = lastToken();
        jdbc.update("UPDATE login_token SET created_at = now() - interval '16 minutes', expires_at = now() - interval '1 second' "
                + "WHERE token_hash = ?", sha256(second));
        assertThat(html(mvc.perform(get("/login/verify").session(session).param("token", second)).andReturn()))
                .contains("This link has expired or been used");
    }

    @Test
    void signingInComesBackToThePageThatWasAskedFor() throws Exception {
        MvcResult asked = mvc.perform(get("/console/report?days=7").header(HttpHeaders.ACCEPT, "text/html"))
                .andExpect(status().is3xxRedirection()).andReturn();
        assertThat(asked.getResponse().getRedirectedUrl()).isEqualTo("/?next=%2Fconsole%2Freport%3Fdays%3D7");

        assertThat(signInFrom("/console/report?days=7")).isEqualTo("/console/report?days=7");
        assertThat(signInFrom("/app/work")).isEqualTo("/app/work");
        assertThat(signInFrom(null)).isEqualTo("/");
    }

    @Test
    void nextNeverLeadsOutside() throws Exception {
        for (String next : List.of("//evil.example", "https://evil.example/console", "javascript:alert(1)", "/\\evil.example",
                "/console/../../x", "/console/%2F%2Fevil.example")) {
            jdbc.update("DELETE FROM console_login_rate_limit");
            assertThat(signInFrom(next)).as(next).isEqualTo("/");
        }
    }

    @Test
    void everyPageOnTheWayInShowsTheLogoOnceAndRunsNoInlineScriptAndLittleScript() throws Exception {
        String email = address("logo");
        MockHttpSession session = new MockHttpSession();
        String card = html(mvc.perform(get("/login").session(session)).andReturn());
        String sent = html(mvc.perform(post("/login/forgot").session(session).with(csrf()).param("email", email)).andReturn());
        String valid = html(mvc.perform(get("/login/verify").param("token", lastToken())).andReturn());
        String unusable = html(mvc.perform(get("/login/verify").param("token", "not-a-token")).andReturn());

        for (String page : List.of(card, sent, valid, unusable)) {
            assertThat(count(page, "class=\"lg-auth__brand\"")).isEqualTo(1);
            assertThat(count(page, "class=\"lg-auth__icon lg-auth__icon--info\"")).isEqualTo(page.equals(sent) ? 1 : 0);
            assertThat(page).doesNotContain("style=\"").doesNotContain("onclick").doesNotContain("??");
            // light or dark follows the system: the card offers the language, no theme
            assertThat(page).doesNotContain("<select").doesNotContain("console-theme").doesNotContain("theme.js");
            long bytes = 0;
            Matcher script = SCRIPT.matcher(page);
            while (script.find()) {
                assertThat(script.group(2).strip()).as("no inline script").isEmpty();
                Matcher source = Pattern.compile("src=\"([^\"?]+)").matcher(script.group(1));
                assertThat(source.find()).isTrue();
                bytes += mvc.perform(get(source.group(1))).andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray().length;
            }
            assertThat(bytes).isPositive().isLessThanOrEqualTo(5 * 1024);
        }
    }

    /** Signs a new person in, starting at the sign-in page with {@code next}; the address the sign-in leads to. */
    private String signInFrom(String next) throws Exception {
        MockHttpSession session = new MockHttpSession();
        mvc.perform(next == null ? get("/login").session(session) : get("/login").param("next", next).session(session))
                .andExpect(status().isOk());
        mvc.perform(post("/login/forgot").session(session).with(csrf()).param("email", address("back"))).andExpect(status().isOk());
        return mvc.perform(post("/login/verify").session(session).with(csrf()).param("token", lastToken()).param("password", PASSWORD).param("confirm", PASSWORD))
                .andExpect(status().is3xxRedirection()).andReturn().getResponse().getRedirectedUrl();
    }

    private MvcResult ask(String email) throws Exception {
        return mvc.perform(post("/login/forgot").with(csrf()).param("email", email)).andExpect(status().isOk()).andReturn();
    }

    private String lastToken() {
        ArgumentCaptor<SimpleMailMessage> mail = ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(mailSender, atLeastOnce()).send(mail.capture());
        Matcher token = Pattern.compile("token=([A-Za-z0-9_-]{43})").matcher(mail.getValue().getText());
        assertThat(token.find()).isTrue();
        return token.group(1);
    }

    /** An address that has an account (ADR-108: a link is issued only to one). */
    private String address(String start) {
        return ConsoleTestAccounts.create(jdbc, start + "-" + UUID.randomUUID() + "@example.test");
    }

    private static String unknown(String start) {
        return start + "-" + UUID.randomUUID() + "@example.test";
    }

    private static String html(MvcResult result) throws Exception {
        return result.getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    private static String button(String page) {
        Matcher button = BUTTON.matcher(page);
        assertThat(button.find()).isTrue();
        return button.group();
    }

    private static int count(String text, String part) {
        return (text.length() - text.replace(part, "").length()) / part.length();
    }

    private static String sha256(String value) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
    }
}
