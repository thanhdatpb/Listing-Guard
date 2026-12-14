package com.thanhdatpb.listingguard.api.console;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.thanhdatpb.listingguard.api.ApiTestKeys;
import com.thanhdatpb.listingguard.api.TestcontainersConfig;
import com.thanhdatpb.listingguard.api.trademark.PilotCatalogTestConfig;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.RequestBuilder;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "listing-guard.console.enabled=true",
        "listing-guard.console.pilot=true",
        "listing-guard.console.default-locale=vi",
        "listing-guard.console.base-url=https://console.example.test",
        "listing-guard.console.auth-mode=cloudflare-access",
        "listing-guard.console.access-team-domain=https://example.cloudflareaccess.com",
        "listing-guard.console.access-aud=pilot-test",
        "listing-guard.console.access-allowed-domains=pilot.example.test",
        "listing-guard.console.access-auto-create=false",
        "listing-guard.phrase-screening.enabled=true",
        "listing-guard.trademark.ruleset=classpath:rulesets/trademark-risk-2026-12.yaml"
})
@ActiveProfiles("test")
@AutoConfigureMockMvc
@Import({TestcontainersConfig.class, PilotCatalogTestConfig.class})
class ConsolePhraseScreeningIntegrationTest {
    private static final String ASSERTION = "synthetic-admin-assertion";
    private static final String HEADER = "Cf-Access-Jwt-Assertion";
    private static final String CONSOLE = "/console/phrase-screening";
    private static final String EMAIL = "phrase-admin@pilot.example.test";

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired Clock clock;
    @MockitoBean CloudflareAccessJwtVerifier verifier;
    @LocalServerPort int port;
    private UUID client;
    private UUID account;

    @BeforeEach
    void admin() {
        client = jdbc.queryForObject("SELECT id FROM client WHERE name=?", UUID.class, ApiTestKeys.CLIENT_1);
        jdbc.update("INSERT INTO account(id, email, client_id, role) VALUES (?, ?, ?, 'ADMIN') ON CONFLICT (email) DO NOTHING",
                UUID.randomUUID(), EMAIL, client);
        account = jdbc.queryForObject("SELECT id FROM account WHERE email=?", UUID.class, EMAIL);
        when(verifier.verifyEmail(ASSERTION)).thenReturn(EMAIL);
        jdbc.update("DELETE FROM console_phrase_mapping WHERE account_id = ?", account);
        jdbc.update("DELETE FROM phrase_screening_run WHERE client_id = ?", client);
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "LG_RUN_PHRASE_BROWSER", matches = "1")
    void chromiumRunsTheRealConsoleWithSyntheticData() throws Exception {
        Path log = Files.createTempFile("phrase-console-browser", ".log");
        try {
            var browser = new ProcessBuilder("python3", "../scripts/test-console-phrase-screening.py")
                    .redirectErrorStream(true).redirectOutput(log.toFile());
            browser.environment().put("LG_PILOT_URL", "http://localhost:" + port);
            browser.environment().put("LG_PILOT_TEST_ASSERTION", ASSERTION);
            Process process = browser.start();
            if (!process.waitFor(90, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                throw new AssertionError("Phrase console browser test timed out");
            }
            assertThat(process.exitValue()).as(Files.readString(log)).isZero();
        } finally {
            Files.deleteIfExists(log);
        }
    }

    private String html(RequestBuilder request) throws Exception {
        return mvc.perform(request).andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString(StandardCharsets.UTF_8);
    }
}
