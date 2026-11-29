package com.thanhdatpb.listingguard.api.workspace;

import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.test.context.TestPropertySource;

/**
 * The "before" picture of ADR-070: the page of a family that was posted with the families ON and the variations OFF. Off unless {@code LG_RUN_WORKSPACE_BROWSER=1}.
 */
@EnabledIfEnvironmentVariable(named = "LG_RUN_WORKSPACE_BROWSER", matches = "1")
@TestPropertySource(properties = {"listing-guard.workspace.families.enabled=true"})
class VariationsBeforeBrowserIntegrationTest extends FamilyBrowserBase {

    @TempDir Path files;

    @Test
    void thePageOfAPostedFamilyAsItWas() throws Exception {
        Family family = family();
        jdbc.update("UPDATE workspace_listing SET status = 'EXPORTED', exported_at = now() - interval '2 days', exported_hash = content_hash WHERE client_id = ?", family.fixture().client().getId());
        capture(files, manifest(family, "variationsBefore"));
    }
}
