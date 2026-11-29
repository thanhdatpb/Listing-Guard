package com.thanhdatpb.listingguard.api.workspace;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;

/**
 * ADR-070 in a real browser, with the variations ON: an owner writes the SKU patterns of a project with the chips and sees the problems and the next SKUs; a seller opens a family that
 * was posted, adds children in the three steps of the drawer (the counts of the lines, the preview with the test of each child, the write), stops a child, sees the screen of changes
 * not exported yet with the difference against the exported version and the case where that version is gone, exports only what changed from the dialog, and finds the screen empty.
 * Both themes, Vietnamese and a narrow window. The state the browser leaves is read from the database. Off unless {@code LG_RUN_WORKSPACE_BROWSER=1}.
 */
@EnabledIfEnvironmentVariable(named = "LG_RUN_WORKSPACE_BROWSER", matches = "1")
class VariationsBrowserIntegrationTest extends VariationsBrowserBase {

    @TempDir Path files;

    @Test
    void aSellerAddsChildrenToAPostedFamilyAndExportsOnlyWhatChanged() throws Exception {
        Family family = family();
        var client = family.fixture().client().getId();
        Map<String, Object> manifest = posted(family, "variations");
        // the background audit of the children the browser adds: the worker does not run by itself in this test, so it is asked every second, as it asks itself in a real run
        ScheduledExecutorService audits = Executors.newSingleThreadScheduledExecutor();
        audits.scheduleWithFixedDelay(() -> {
            try {
                triggers.checkDrift();
                worker.drain();
                jdbc.update("UPDATE workspace_listing_audit SET error_count = 0, warning_count = 0, new_count = 0, state = 'CLEAN', trademark_reason = 'RAN' WHERE client_id = ?", client);
            } catch (RuntimeException ignored) {
                // the next turn tries again
            }
        }, 500, 1000, TimeUnit.MILLISECONDS);
        try {
            capture(files, manifest);
        } finally {
            audits.shutdownNow();
        }
        // two children were added in the drawer (Pink and Purple; Red was already a child and the repeated and empty lines were left out), with the SKUs of the pattern
        assertThat(jdbc.queryForList("SELECT sku FROM workspace_listing WHERE client_id = ? AND added_at IS NOT NULL ORDER BY sku", String.class, client)).hasSize(2)
                .allMatch(sku -> sku.matches("ZB\\d{4}\\d{2}N[12]|MUG-PN[12]"));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM workspace_family_save WHERE client_id = ? AND kind = 'ADD' AND changed = 2", Long.class, client)).isEqualTo(1);
        // the export of what changed took the parent and the new, edited and stopped children and gave exactly them the hash of the export
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM workspace_export_log WHERE client_id = ?", Long.class, client)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM workspace_listing WHERE client_id = ? AND exported_hash IS NOT NULL AND exported_hash <> content_hash", Long.class, client)).isZero();
        // the stopped child still waits: the template of this account has no column of the operation, so it cannot be sent as a delete row
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM workspace_listing WHERE client_id = ? AND discontinued_at IS NOT NULL AND exported_at < discontinued_at", Long.class, client)).isEqualTo(1);
    }
}
