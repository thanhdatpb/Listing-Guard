package com.thanhdatpb.listingguard.api.console;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.thanhdatpb.listingguard.api.TestcontainersConfig;
import com.thanhdatpb.listingguard.api.client.Client;
import com.thanhdatpb.listingguard.api.client.ClientProvisioning;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * The lockup of the console in a real browser (UX-16 of PREVIEW-2): exactly one lockup image is drawn on the sign-in page, on the page of a sign-in link and in the
 * sidebar of a signed-in page, loaded and in the file of the theme in force, with a light and with a dark system and for each choice of the theme picker (System,
 * Light, Dark); on paper the sign-in pages show the cobalt file. The server starts on a random port with both ways of signing in (the sign-in page shows its e-mail
 * form) and {@code scripts/capture-workspace-screens.py} runs in its "logo" form (Playwright). Off unless {@code LG_RUN_WORKSPACE_BROWSER=1};
 * {@code LG_CHROMIUM_PATH} names an installed Chromium, {@code LG_WORKSPACE_PYTHON} the Python command.
 */
@EnabledIfEnvironmentVariable(named = "LG_RUN_WORKSPACE_BROWSER", matches = "1")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "listing-guard.console.enabled=true",
        "listing-guard.console.default-locale=en",
        "listing-guard.console.cookie-secure=false",
        "listing-guard.console.base-url=http://localhost",
        "listing-guard.console.auth-mode=both",
        "listing-guard.console.access-team-domain=https://example.cloudflareaccess.com",
        "listing-guard.console.access-aud=logo-test",
        "listing-guard.console.access-allowed-domains=example.test",
        "listing-guard.console.access-auto-create=false"
})
@ActiveProfiles({"test", "dev"})
@Import(TestcontainersConfig.class)
class ConsoleLogoBrowserIntegrationTest {

    private static final String ASSERTION = "logo-browser-fixture";

    @LocalServerPort
    int port;
    @TempDir
    Path files;
    @MockitoBean
    CloudflareAccessJwtVerifier verifier;
    @Autowired
    ClientProvisioning clients;
    @Autowired
    ConsoleAccountRepository accounts;
    @Autowired
    ObjectMapper mapper;

    @Test
    void oneLockupIsDrawnInTheFileOfTheThemeInForceOnTheSignInPagesAndInTheSidebar() throws Exception {
        Client client = clients.createClient("lb" + UUID.randomUUID().toString().replace("-", "").substring(0, 20));
        String email = "logo-" + UUID.randomUUID() + "@example.test";
        accounts.saveAndFlush(new ConsoleAccount(email, client.getId(), ConsoleRole.ADMIN));
        when(verifier.verifyEmail(ASSERTION)).thenReturn(email);

        Path manifest = Files.writeString(files.resolve("manifest.json"), mapper.writeValueAsString(Map.of("logo", true)));
        Path script = Path.of("..", "scripts", "capture-workspace-screens.py").toAbsolutePath().normalize();
        String python = System.getenv().getOrDefault("LG_WORKSPACE_PYTHON", System.getProperty("os.name").startsWith("Windows") ? "python" : "python3");
        Path log = files.resolve("browser.log");
        ProcessBuilder command = new ProcessBuilder(python, script.toString(), manifest.toString()).redirectErrorStream(true).redirectOutput(log.toFile());
        command.environment().put("LG_WORKSPACE_URL", "http://localhost:" + port);
        command.environment().put("LG_WORKSPACE_TEST_ASSERTION", ASSERTION);
        Process child = command.start();
        if (!child.waitFor(300, TimeUnit.SECONDS)) {
            child.destroyForcibly();
            throw new AssertionError("Lockup Playwright timed out");
        }
        assertThat(child.exitValue()).as("Lockup Playwright%n%s", Files.readString(log)).isZero();
    }
}
