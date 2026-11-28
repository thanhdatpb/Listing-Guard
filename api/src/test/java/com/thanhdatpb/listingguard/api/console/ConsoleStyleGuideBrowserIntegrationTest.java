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
 * The style guide of the component library in a real browser (ADR-065): the server starts on a random port with the flag on, and {@code scripts/capture-workspace-screens.py} runs in its
 * "components" form (Playwright): both languages, both themes, and the parts driven: the selection and its bar, the filter bar that keeps its state in the address, the dialog and the
 * drawer (focus in, Escape out, focus back), the toast, the keyboard shortcuts. Off unless {@code LG_RUN_WORKSPACE_BROWSER=1}; {@code LG_WORKSPACE_SCREENSHOTS} keeps the four PNG files,
 * {@code LG_CHROMIUM_PATH} names an installed Chromium, {@code LG_WORKSPACE_PYTHON} the Python command.
 */
@EnabledIfEnvironmentVariable(named = "LG_RUN_WORKSPACE_BROWSER", matches = "1")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "listing-guard.console.enabled=true",
        "listing-guard.console.style-guide.enabled=true",
        "listing-guard.console.default-locale=en",
        "listing-guard.console.cookie-secure=false",
        "listing-guard.console.base-url=http://localhost",
        "listing-guard.console.auth-mode=cloudflare-access",
        "listing-guard.console.access-team-domain=https://example.cloudflareaccess.com",
        "listing-guard.console.access-aud=components-test",
        "listing-guard.console.access-allowed-domains=example.test",
        "listing-guard.console.access-auto-create=false"
})
@ActiveProfiles({"test", "dev"})
@Import(TestcontainersConfig.class)
class ConsoleStyleGuideBrowserIntegrationTest {

    private static final String ASSERTION = "components-browser-fixture";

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
    void theStyleGuideIsDrivenInARealBrowserInBothLanguagesAndBothThemes() throws Exception {
        Client client = clients.createClient("cb" + UUID.randomUUID().toString().replace("-", "").substring(0, 20));
        String email = "components-" + UUID.randomUUID() + "@example.test";
        accounts.saveAndFlush(new ConsoleAccount(email, client.getId(), ConsoleRole.ADMIN));
        when(verifier.verifyEmail(ASSERTION)).thenReturn(email);

        Path manifest = Files.writeString(files.resolve("manifest.json"), mapper.writeValueAsString(Map.of("components", true)));
        Path script = Path.of("..", "scripts", "capture-workspace-screens.py").toAbsolutePath().normalize();
        String python = System.getenv().getOrDefault("LG_WORKSPACE_PYTHON", System.getProperty("os.name").startsWith("Windows") ? "python" : "python3");
        Path log = files.resolve("browser.log");
        ProcessBuilder command = new ProcessBuilder(python, script.toString(), manifest.toString()).redirectErrorStream(true).redirectOutput(log.toFile());
        command.environment().put("LG_WORKSPACE_URL", "http://localhost:" + port);
        command.environment().put("LG_WORKSPACE_TEST_ASSERTION", ASSERTION);
        String target = System.getenv("LG_WORKSPACE_SCREENSHOTS");
        if (target != null && !target.isBlank()) {
            command.environment().put("LG_WORKSPACE_SCREENSHOTS", script.getParent().getParent().resolve(target).normalize().toString());
        }
        Process child = command.start();
        if (!child.waitFor(300, TimeUnit.SECONDS)) {
            child.destroyForcibly();
            throw new AssertionError("Style guide Playwright timed out");
        }
        assertThat(child.exitValue()).as("Style guide Playwright%n%s", Files.readString(log)).isZero();
    }
}
