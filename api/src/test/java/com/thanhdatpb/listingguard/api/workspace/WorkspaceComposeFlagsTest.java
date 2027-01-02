package com.thanhdatpb.listingguard.api.workspace;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/**
 * A variable that a Compose file does not name never reaches the container. Every switch of a part of the workspace that application.yml declares must therefore
 * be passed by both Compose files with the application's default (off) and be named in the example settings.
 */
class WorkspaceComposeFlagsTest {

    private static final Pattern DECLARED = Pattern.compile("[$][{](LISTING_GUARD_WORKSPACE_[A-Z_]*ENABLED):false[}]");

    private final Path root = Files.isDirectory(Path.of("deploy")) ? Path.of(".") : Path.of("..");

    @Test
    void bothComposeFilesPassEveryWorkspaceSwitchWithItsDefault() throws IOException {
        List<String> flags = flags();
        for (String file : List.of("docker-compose.yml", "docker-compose.prod.yml")) {
            String compose = read(file);
            for (String flag : flags) {
                assertThat(compose).as("%s passes %s", file, flag).contains("      " + flag + ": ${" + flag + ":-false}");
            }
        }
    }

    @Test
    void theExampleSettingsNameEveryWorkspaceSwitchAndTheDemoAndThePilotTurnThePartsOn() throws IOException {
        for (String flag : flags()) {
            assertThat(read("deploy/env.prod.example")).as(flag).contains(flag + "=");
            // the e-mails need SMTP, and the pictures (ADR-081) a folder and its backup: neither example turns them on, nor the design check
            // (ADR-111), which keeps its pictures there too, or its evidence (AI-MM01), nor the objects and logos looked for in pictures (ADR-112, ADR-118), nor
            // what was taken down (ADR-119), nor the Copilot (ADR-149), which is turned on nowhere until its answers have been judged
            if (!flag.endsWith("_EMAIL_ENABLED") && !flag.equals("LISTING_GUARD_WORKSPACE_ASSETS_ENABLED") && !flag.equals("LISTING_GUARD_WORKSPACE_COPILOT_ENABLED")
                    && !flag.equals("LISTING_GUARD_WORKSPACE_DESIGN_CHECK_ENABLED") && !flag.equals("LISTING_GUARD_WORKSPACE_DESIGN_CHECK_EVIDENCE_ENABLED")
                    && !flag.equals("LISTING_GUARD_WORKSPACE_DESIGN_OBJECTS_ENABLED")
                    && !flag.equals("LISTING_GUARD_WORKSPACE_LOGO_GALLERY_ENABLED") && !flag.equals("LISTING_GUARD_WORKSPACE_TAKEDOWNS_ENABLED")) {
                assertThat(read("deploy/env.demo-local.example").lines()).as("the demo turns on %s", flag).contains(flag + "=true");
                // the Workbench is shown in the demo only while parts of ADR-081 are missing (docs/workspace.md §28)
                if (!flag.equals("LISTING_GUARD_WORKSPACE_WORKBENCH_ENABLED")) {
                    assertThat(read("deploy/env.pilot.example").lines()).as("the pilot turns on %s", flag).contains(flag + "=true");
                }
            }
        }
    }

    private List<String> flags() throws IOException {
        List<String> flags = DECLARED.matcher(read("api/src/main/resources/application.yml")).results().map(r -> r.group(1)).distinct().toList();
        assertThat(flags).contains("LISTING_GUARD_WORKSPACE_PROJECTS_ENABLED", "LISTING_GUARD_WORKSPACE_QUEUE_ENABLED");
        return flags;
    }

    private String read(String file) throws IOException {
        return Files.readString(root.resolve(file)).replace("\r\n", "\n");
    }
}
