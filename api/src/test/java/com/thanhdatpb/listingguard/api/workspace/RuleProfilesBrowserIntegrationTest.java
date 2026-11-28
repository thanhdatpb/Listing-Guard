package com.thanhdatpb.listingguard.api.workspace;

import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.test.context.TestPropertySource;

/** The rule profile page and the source of a finding in a real browser, with the profiles ON (ADR-067); the "after" pictures. Off unless {@code LG_RUN_WORKSPACE_BROWSER=1}. */
@EnabledIfEnvironmentVariable(named = "LG_RUN_WORKSPACE_BROWSER", matches = "1")
@TestPropertySource(properties = "listing-guard.workspace.rule-profiles.enabled=true")
class RuleProfilesBrowserIntegrationTest extends RuleProfilesBrowserBase {

    @TempDir Path files;

    @Test
    void capturesTheRuleProfilePage() throws Exception {
        capture(files, "ruleProfile");
    }
}
