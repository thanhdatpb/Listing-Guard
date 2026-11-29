package com.thanhdatpb.listingguard.api.workspace;

import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;

/**
 * The "before" pictures of ADR-069: the list and the detail page of a parent with the families OFF, on the same data as {@link FamilyBrowserIntegrationTest}.
 * Off unless {@code LG_RUN_WORKSPACE_BROWSER=1}.
 */
@EnabledIfEnvironmentVariable(named = "LG_RUN_WORKSPACE_BROWSER", matches = "1")
class FamilyBeforeBrowserIntegrationTest extends FamilyBrowserBase {

    @TempDir Path files;

    @Test
    void theListAndTheDetailPageOfAParentAsTheyWere() throws Exception {
        Family family = family();
        capture(files, manifest(family, "familiesBefore"));
    }
}
