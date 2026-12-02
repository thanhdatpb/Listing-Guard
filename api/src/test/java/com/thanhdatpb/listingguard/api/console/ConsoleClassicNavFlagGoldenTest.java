package com.thanhdatpb.listingguard.api.console;

import com.thanhdatpb.listingguard.api.TestcontainersConfig;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;

/**
 * The classic console never reads the flag of the app frame (ADR-080): with {@code listing-guard.app.nav.enabled=true} it still renders the golden files of
 * {@link ConsoleClassicWorkspaceGoldenTest}, byte for byte.
 */
@SpringBootTest(properties = {
        "listing-guard.app.nav.enabled=true",
        "listing-guard.console.enabled=true", "listing-guard.console.pilot=true", "listing-guard.console.role-home-enabled=true",
        "listing-guard.console.base-url=http://localhost", "listing-guard.phrase-screening.enabled=true",
        "listing-guard.workspace.enabled=true", "listing-guard.workspace.audit.enabled=true",
        "listing-guard.workspace.import-max-bytes=64KB", "listing-guard.workspace.max-template-bytes=64KB"
})
@ActiveProfiles("dev")
@AutoConfigureMockMvc
@Import(TestcontainersConfig.class)
class ConsoleClassicNavFlagGoldenTest extends ConsoleClassicGoldenBase {

    @Override
    String group() {
        return "workspace";
    }

    @Test
    void theFlagChangesNothingInTheClassicConsole() throws Exception {
        everyPage();
    }
}
