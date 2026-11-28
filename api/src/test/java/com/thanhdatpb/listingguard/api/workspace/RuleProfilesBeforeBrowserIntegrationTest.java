package com.thanhdatpb.listingguard.api.workspace;

import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;

/** The listing page with the rule profiles OFF, the "before" picture of ADR-067. Off unless {@code LG_RUN_WORKSPACE_BROWSER=1}. */
@EnabledIfEnvironmentVariable(named = "LG_RUN_WORKSPACE_BROWSER", matches = "1")
class RuleProfilesBeforeBrowserIntegrationTest extends RuleProfilesBrowserBase {

    @TempDir Path files;

    @Test
    void capturesTheListingPageWithoutProfiles() throws Exception {
        capture(files, "ruleProfileBefore");
    }
}
