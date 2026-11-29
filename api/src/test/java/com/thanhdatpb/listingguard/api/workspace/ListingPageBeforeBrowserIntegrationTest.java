package com.thanhdatpb.listingguard.api.workspace;

import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;

/** The detail page and the editor of the same listing with the unified page OFF: the "before" pictures of ADR-068. Off unless {@code LG_RUN_WORKSPACE_BROWSER=1}. */
@EnabledIfEnvironmentVariable(named = "LG_RUN_WORKSPACE_BROWSER", matches = "1")
class ListingPageBeforeBrowserIntegrationTest extends ListingPageBrowserBase {

    @TempDir Path files;

    @Test
    void capturesTheOldPages() throws Exception {
        capture(files, fixture(), "listingPageBefore");
    }
}
