package com.thanhdatpb.listingguard.api.console;

import static com.thanhdatpb.listingguard.api.ApiTestKeys.HEADER;
import static com.thanhdatpb.listingguard.api.ApiTestKeys.KEY_1;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.thanhdatpb.listingguard.api.TestcontainersConfig;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.util.UriComponentsBuilder;
import org.slf4j.LoggerFactory;

@SpringBootTest(properties = {
        "listing-guard.console.enabled=true",
        "listing-guard.console.base-url=https://console.example.test",
        "listing-guard.console.mail-from=noreply@example.test",
        "spring.mail.host=mail.example.test"
})
@ActiveProfiles("test")
@AutoConfigureMockMvc
@Import(TestcontainersConfig.class)
class ConsoleMagicLinkIntegrationTest {

    private static final String PASSWORD = "synthetic-password-1";

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    MagicLinkService magicLinks;

    @Autowired
    ConsoleLoginRetentionCleanup retentionCleanup;

    @Autowired
    Environment environment;

    @MockitoBean
    JavaMailSender mailSender;

    @Test
    void configuredConsoleDoesNotChangeApiKeyAuthentication() throws Exception {
        mvc.perform(get("/login"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("<h1 class=\"lg-auth__title\">Sign in</h1>")));

        mvc.perform(get("/api/v1/checks/" + UUID.randomUUID()))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/checks/" + UUID.randomUUID()).header(HEADER, KEY_1))
                .andExpect(status().isNotFound());
    }

    @Test
    void getVerifyIsReadOnlyAndUsesConfiguredBaseUrlThenPostRotatesSessionAndSignsIn() throws Exception {
        String email = "Console-" + UUID.randomUUID() + "@Example.test";
        ConsoleTestAccounts.create(jdbc, email);
        String token = requestLink(email, "spoofed.example.test");
        assertTokenIsStoredOnlyAsHash(token);

        mvc.perform(get("/login/verify")
                        .header("Host", "attacker.example")
                        .param("token", token))
                .andExpect(status().isOk())
                .andExpect(header().string("Referrer-Policy", "no-referrer"))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Set a new password")));
        assertThat(tokenConsumed(token)).isFalse();

        MvcResult loginPage = mvc.perform(get("/login")).andExpect(status().isOk()).andReturn();
        MockHttpSession session = (MockHttpSession) loginPage.getRequest().getSession(false);
        assertThat(session).isNotNull();
        assertThat(environment.getProperty("server.servlet.session.cookie.name")).isEqualTo("LISTINGGUARDSESSION");
        assertThat(environment.getProperty("server.servlet.session.cookie.http-only", Boolean.class)).isTrue();
        assertThat(environment.getProperty("server.servlet.session.cookie.secure", Boolean.class)).isTrue();
        assertThat(environment.getProperty("server.servlet.session.cookie.same-site")).isEqualTo("lax");
        assertThat(environment.getProperty("server.tomcat.accesslog.pattern"))
                .contains("%U").doesNotContain("%r");
        String sessionIdBefore = session.getId();

        mvc.perform(post("/login/verify").session(session).param("token", token))
                .andExpect(status().isForbidden());
        assertThat(tokenConsumed(token)).isFalse();

        MvcResult signedIn = mvc.perform(post("/login/verify").session(session).with(csrf()).param("token", token).param("password", PASSWORD).param("confirm", PASSWORD))
                .andExpect(status().is3xxRedirection())
                .andExpect(header().string("Location", "/console"))
                .andReturn();
        MockHttpSession authenticatedSession = (MockHttpSession) signedIn.getRequest().getSession(false);
        assertThat(authenticatedSession).isNotNull();
        assertThat(authenticatedSession.getId()).isNotEqualTo(sessionIdBefore);
        assertThat(tokenConsumed(token)).isTrue();

        String normalizedEmail = email.toLowerCase(java.util.Locale.ROOT);
        UUID clientId = jdbc.queryForObject("SELECT client_id FROM account WHERE email = ?", UUID.class, normalizedEmail);
        assertThat(jdbc.queryForObject("SELECT plan_code FROM client WHERE id = ?", String.class, clientId)).isEqualTo("FREE");
        assertThat(words(mvc.perform(post("/login/forgot").with(csrf()).param("email", email))
                .andExpect(status().isOk()).andReturn())).contains(sent(email));

        mvc.perform(post("/login/verify").session(authenticatedSession).with(csrf()).param("token", token).param("password", PASSWORD).param("confirm", PASSWORD))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("This link has expired or been used")));
        mvc.perform(post("/logout").session(authenticatedSession).with(csrf()))
                .andExpect(status().is3xxRedirection())
                .andExpect(header().string("Location", "/login?logout"));
        assertThat(authenticatedSession.isInvalid()).isTrue();
        mvc.perform(get("/console"))
                .andExpect(status().is3xxRedirection())
                .andExpect(header().string("Location", "/login"));
    }

    @Test
    void loginFormUsesTheSameConfirmationAndEnforcesFiveRequestsPerEmail() throws Exception {
        String email = ConsoleTestAccounts.create(jdbc, "limited-" + UUID.randomUUID() + "@example.test");
        for (int attempt = 0; attempt < 6; attempt++) {
            MvcResult answer = mvc.perform(post("/login/forgot").with(csrf())
                            .with(request -> {
                                request.setRemoteAddr("198.51.100.78");
                                return request;
                            })
                            .param("email", email))
                    .andExpect(status().isOk())
                    .andReturn();
            assertThat(words(answer)).contains(attempt < 5 ? sent(email) : "No further link was sent to " + email + " because the limit is reached.");
        }
        verify(mailSender, times(5)).send(any(SimpleMailMessage.class));
    }

    @Test
    void loginRateLimitUsesTheRemoteAddressRatherThanForwardedHeaders() throws Exception {
        for (int attempt = 0; attempt < 31; attempt++) {
            mvc.perform(post("/login/forgot")
                            .with(csrf())
                            .with(request -> {
                                request.setRemoteAddr("198.51.100.77");
                                return request;
                            })
                            .header("X-Forwarded-For", "192.0.2." + (attempt + 1))
                            .param("email", ConsoleTestAccounts.create(jdbc, "ip-" + UUID.randomUUID() + "@example.test")))
                    .andExpect(status().isOk());
        }
        verify(mailSender, times(30)).send(any(SimpleMailMessage.class));
    }

    @Test
    void simultaneousLinksForOneEmailSetOnePasswordAndMakeNoAccount() throws Exception {
        String email = ConsoleTestAccounts.create(jdbc, "concurrent-" + UUID.randomUUID() + "@example.test");
        int accountsBefore = jdbc.queryForObject("SELECT count(*) FROM account", Integer.class);
        int clientsBefore = jdbc.queryForObject("SELECT count(*) FROM client", Integer.class);
        for (int attempt = 0; attempt < 2; attempt++) {
            mvc.perform(post("/login/forgot").with(csrf()).param("email", email))
                    .andExpect(status().isOk());
        }

        var captor = org.mockito.ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(mailSender, times(2)).send(captor.capture());
        List<String> tokens = captor.getAllValues().stream().map(this::tokenFromMail).toList();
        assertThat(tokens).hasSize(2).doesNotHaveDuplicates();

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<Optional<ConsoleUser>> first = executor.submit(() -> {
                ready.countDown();
                start.await();
                return magicLinks.setPassword(tokens.get(0), PASSWORD);
            });
            Future<Optional<ConsoleUser>> second = executor.submit(() -> {
                ready.countDown();
                start.await();
                return magicLinks.setPassword(tokens.get(1), PASSWORD);
            });
            ready.await();
            start.countDown();
            // the use of one link ends the others of the address
            List<ConsoleUser> users = java.util.stream.Stream.of(first.get(), second.get()).flatMap(Optional::stream).toList();
            assertThat(users).hasSize(1);
            ConsoleUser firstUser = users.get(0);
            assertThat(users).extracting(ConsoleUser::clientId).containsOnly(firstUser.clientId());
            assertThat(jdbc.queryForObject("SELECT count(*) FROM account", Integer.class)).isEqualTo(accountsBefore);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM client", Integer.class)).isEqualTo(clientsBefore);
            assertThat(jdbc.queryForObject("SELECT plan_code FROM client WHERE id = ?",
                    String.class, firstUser.clientId())).isEqualTo("FREE");
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void existingAndNewEmailReceiveTheSameNeutralConfirmation() throws Exception {
        String email = ConsoleTestAccounts.create(jdbc, "enumeration-" + UUID.randomUUID() + "@example.test");
        MvcResult first = mvc.perform(post("/login/forgot").with(csrf()).param("email", email))
                .andExpect(status().isOk())
                .andReturn();

        var mailCaptor = org.mockito.ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(mailSender).send(mailCaptor.capture());
        ConsoleUser user = magicLinks.setPassword(tokenFromMail(mailCaptor.getValue()), PASSWORD).orElseThrow();
        assertThat(user.email()).isEqualTo(email);
        assertThat(words(first)).contains(sent(email));

        // one address now has an account and the other has none: the two pages differ in the address and nothing else
        String unknown = "enumeration-" + UUID.randomUUID() + "@example.test";
        // the same count of earlier requests for both, so that only the account differs
        jdbc.update("DELETE FROM console_login_rate_limit");
        String withoutAccount = neutral(mvc.perform(post("/login/forgot").with(csrf()).param("email", unknown))
                .andExpect(status().isOk()).andReturn(), unknown);
        jdbc.update("DELETE FROM console_login_rate_limit");
        String withAccount = neutral(mvc.perform(post("/login/forgot").with(csrf()).param("email", email))
                .andExpect(status().isOk()).andReturn(), email);
        assertThat(withAccount).isEqualTo(withoutAccount).contains("If</span> <strong>someone</strong>");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM account WHERE email = ?", Integer.class, unknown)).isZero();
        // ADR-108: the address without an account got no link and made no account, no client and no token
        verify(mailSender, times(2)).send(any(SimpleMailMessage.class));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM login_token WHERE email = ?", Integer.class, unknown)).isZero();
    }

    @Test
    void anAddressWithoutAnAccountGetsNoLinkAndMakesNothing() throws Exception {
        String unknown = "nobody-" + UUID.randomUUID() + "@example.test";
        int accounts = jdbc.queryForObject("SELECT count(*) FROM account", Integer.class);
        int clients = jdbc.queryForObject("SELECT count(*) FROM client", Integer.class);

        MvcResult answer = mvc.perform(post("/login/forgot").with(csrf()).param("email", unknown)).andExpect(status().isOk()).andReturn();

        assertThat(words(answer)).contains(sent(unknown)).doesNotContain("added");
        verify(mailSender, org.mockito.Mockito.never()).send(any(SimpleMailMessage.class));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM login_token WHERE email = ?", Integer.class, unknown)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM account", Integer.class)).isEqualTo(accounts);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM client", Integer.class)).isEqualTo(clients);
    }

    @Test
    void aTokenForAnAddressWithoutAnAccountIsRefusedAndMakesNothing() {
        String unknown = "orphan-" + UUID.randomUUID() + "@example.test";
        byte[] bytes = new byte[32];
        new java.security.SecureRandom().nextBytes(bytes);
        String token = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        jdbc.update("INSERT INTO login_token (token_hash, email, created_at, expires_at) VALUES (?, ?, now(), now() + interval '15 minutes')",
                sha256(token), unknown);
        int accounts = jdbc.queryForObject("SELECT count(*) FROM account", Integer.class);
        int clients = jdbc.queryForObject("SELECT count(*) FROM client", Integer.class);

        assertThat(magicLinks.isValid(token)).isFalse();
        assertThat(magicLinks.setPassword(token, PASSWORD)).isEmpty();

        assertThat(jdbc.queryForObject("SELECT count(*) FROM account", Integer.class)).isEqualTo(accounts);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM client", Integer.class)).isEqualTo(clients);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM account WHERE email = ?", Integer.class, unknown)).isZero();
    }

    @Test
    void aNewPasswordEndsTheOtherSessionsAndKeepsTheOneThatSetIt() throws Exception {
        String email = ConsoleTestAccounts.create(jdbc, "epoch-" + UUID.randomUUID() + "@example.test");
        MockHttpSession first = signInByLink(email);
        MockHttpSession second = signInByLink(email);

        // the second link set a newer password: its session is in, the first is signed out and sent to the sign-in page with no error text
        assertThat(jdbc.queryForObject("SELECT session_epoch FROM account WHERE email = ?", Integer.class, email)).isEqualTo(2);
        // a signed-in session is passed on to the app (ADR-094); a signed-out one is sent to the sign-in page
        MvcResult kept = mvc.perform(get("/console").session(second)).andReturn();
        assertThat(kept.getResponse().getRedirectedUrl()).isEqualTo("/app");
        MvcResult ended = mvc.perform(get("/console").session(first)).andExpect(status().is3xxRedirection())
                .andExpect(header().string("Location", "/login")).andReturn();
        assertThat(ended.getResponse().getContentAsString()).isEmpty();
        // and the card it lands on carries no error
        assertThat(words(mvc.perform(get("/login")).andExpect(status().isOk()).andReturn())).doesNotContain("Could not sign you in");

        // a sign-in by password starts under the epoch the password set
        MockHttpSession typed = (MockHttpSession) mvc.perform(post("/login").with(csrf()).param("email", email).param("password", PASSWORD))
                .andExpect(status().is3xxRedirection()).andReturn().getRequest().getSession(false);
        assertThat(mvc.perform(get("/console").session(typed)).andReturn().getResponse().getRedirectedUrl()).isEqualTo("/app");
    }

    private MockHttpSession signInByLink(String email) throws Exception {
        org.mockito.Mockito.clearInvocations(mailSender);
        jdbc.update("DELETE FROM console_login_rate_limit");
        mvc.perform(post("/login/forgot").with(csrf()).param("email", email)).andExpect(status().isOk());
        var captor = org.mockito.ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(mailSender).send(captor.capture());
        String token = tokenFromMail(captor.getValue());
        return (MockHttpSession) mvc.perform(post("/login/verify").with(csrf()).param("token", token).param("password", PASSWORD)
                        .param("confirm", PASSWORD))
                .andExpect(status().is3xxRedirection()).andReturn().getRequest().getSession(false);
    }

    private static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String sent(String email) {
        return "If " + email + " has an account, a link to set the password will arrive in a few minutes.";
    }

    /** What a reader of the page reads: no tags, single spaces. */
    private static String words(MvcResult answer) throws Exception {
        return answer.getResponse().getContentAsString(StandardCharsets.UTF_8).replaceAll("<[^>]+>", "").replaceAll("\\s+", " ");
    }

    /** The page without the address and the token of its form. */
    private static String neutral(MvcResult answer, String email) throws Exception {
        return answer.getResponse().getContentAsString(StandardCharsets.UTF_8).replace(email, "someone")
                .replaceAll("name=\"_csrf\" value=\"[^\"]*\"", "name=\"_csrf\"");
    }

    @Test
    void theFormKeepsTheAddressTheLinkWasAskedForAndTheMessageNamesIt() throws Exception {
        // UX-17 of PREVIEW-2: the field came back empty, so the person could not see which address the link went to; it keeps what was typed
        String email = "Kept-" + UUID.randomUUID() + "@Example.test";
        ConsoleTestAccounts.create(jdbc, email);

        MvcResult answer = mvc.perform(post("/login/forgot").with(csrf()).param("email", email))
                .andExpect(status().isOk())
                .andReturn();

        String html = answer.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(html).contains("value=\"" + email + "\"");
        assertThat(words(answer)).contains(sent(email));
        assertThat(answer.getResponse().getHeader("Cache-Control")).contains("no-store");
        verify(mailSender).send(any(SimpleMailMessage.class));
    }

    @Test
    void tokensAreNotWrittenToApplicationLogsOutsideDev() {
        Logger root = (Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        root.addAppender(appender);
        try {
            magicLinks.requestSignIn(ConsoleTestAccounts.create(jdbc, "no-log-" + UUID.randomUUID() + "@example.test"), "203.0.113.99");
            var mailCaptor = org.mockito.ArgumentCaptor.forClass(SimpleMailMessage.class);
            verify(mailSender).send(mailCaptor.capture());
            String token = tokenFromMail(mailCaptor.getValue());

            assertThat(appender.list)
                    .extracting(ILoggingEvent::getFormattedMessage)
                    .noneMatch(message -> message.contains(token));
        } finally {
            root.detachAppender(appender);
            appender.stop();
        }
    }

    @Test
    void tokenExpiresAfterFifteenMinutesAndCleanupRemovesExpiredTokenData() throws Exception {
        String token = requestLink(ConsoleTestAccounts.create(jdbc, "expires-" + UUID.randomUUID() + "@example.test"), "spoofed.example.test");
        String hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(token.getBytes(StandardCharsets.UTF_8)));
        Double lifetimeSeconds = jdbc.queryForObject(
                "SELECT EXTRACT(EPOCH FROM expires_at - created_at) FROM login_token WHERE token_hash = ?",
                Double.class, hash);
        assertThat(lifetimeSeconds).isEqualTo(Duration.ofMinutes(15).toSeconds());

        jdbc.update("UPDATE login_token SET created_at = now() - interval '16 minutes', "
                + "expires_at = now() - interval '1 second' WHERE token_hash = ?", hash);
        assertThat(magicLinks.isValid(token)).isFalse();
        assertThat(magicLinks.setPassword(token, PASSWORD)).isEmpty();
        retentionCleanup.runOnce();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM login_token WHERE token_hash = ?", Integer.class, hash))
                .isZero();
    }

    private String requestLink(String email, String hostHeader) throws Exception {
        mvc.perform(post("/login/forgot").with(csrf()).header("Host", hostHeader).param("email", email))
                .andExpect(status().isOk());
        var captor = org.mockito.ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(mailSender).send(captor.capture());
        String link = linkFromMail(captor.getValue());
        assertThat(link).doesNotContain(hostHeader);
        return UriComponentsBuilder.fromUriString(link).build().getQueryParams().getFirst("token");
    }

    private String tokenFromMail(SimpleMailMessage message) {
        return UriComponentsBuilder.fromUriString(linkFromMail(message)).build().getQueryParams().getFirst("token");
    }

    private String linkFromMail(SimpleMailMessage message) {
        return java.util.regex.Pattern.compile("(https://console\\.example\\.test/login/verify\\?token=[A-Za-z0-9_-]{43})")
                .matcher(message.getText()).results().map(result -> result.group()).findFirst().orElseThrow();
    }

    private void assertTokenIsStoredOnlyAsHash(String token) throws Exception {
        String hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(token.getBytes(StandardCharsets.UTF_8)));
        assertThat(jdbc.queryForObject("SELECT token_hash FROM login_token WHERE token_hash = ?", String.class, hash))
                .isEqualTo(hash);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM login_token WHERE token_hash = ?", Integer.class, token))
                .isZero();
    }

    private boolean tokenConsumed(String token) throws Exception {
        String hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(token.getBytes(StandardCharsets.UTF_8)));
        return jdbc.queryForObject("SELECT consumed_at IS NOT NULL FROM login_token WHERE token_hash = ?",
                Boolean.class, hash);
    }
}
