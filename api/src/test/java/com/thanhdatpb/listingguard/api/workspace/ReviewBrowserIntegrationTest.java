package com.thanhdatpb.listingguard.api.workspace;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.test.context.TestPropertySource;

/**
 * The review workflow in a real browser (ADR-072), light, dark and 390 px: the queue empty and with a set, the page of a set with the differences, the box of a cell
 * and the keys, the set sent back as its seller finds it, and the export dialog with a row nobody approved. The database is read after the flow.
 */
@TestPropertySource(properties = {"listing-guard.workspace.families.enabled=true", "listing-guard.workspace.families.variations.enabled=true"})
@EnabledIfEnvironmentVariable(named = "LG_RUN_WORKSPACE_BROWSER", matches = "1")
class ReviewBrowserIntegrationTest extends VariationsBrowserBase {

    @TempDir Path files;

    @Override
    boolean reviewAsked() {
        return true;
    }

    @Test
    void aSetIsSentSentBackFixedApprovedChangedAndHeldBackFromTheExport() throws Exception {
        Family family = family();
        UUID client = family.fixture().client().getId();
        Map<String, Object> manifest = manifest(family, "review");
        manifest.put("family", family.parent().toString());
        manifest.put("child", family.children().get(0).toString());
        // an Etsy listing of the same project, which the review covers on its own page
        manifest.put("listing", family.fixture().first().id().toString());
        // the rows of the family are written by hand with a placeholder hash: give each the hash of its text, as an import would
        for (var row : jdbc.queryForList("SELECT id, role, data::text AS data FROM workspace_listing WHERE client_id = ?", client)) {
            Map<String, String> data = mapper.readValue((String) row.get("data"), new com.fasterxml.jackson.core.type.TypeReference<java.util.LinkedHashMap<String, String>>() { });
            jdbc.update("UPDATE workspace_listing SET content_hash = ? WHERE id = ?", ListingContent.hash(data, WorkspaceTypes.ListingRole.valueOf((String) row.get("role"))), row.get("id"));
        }
        Runnable audit = () -> {
            try {
                triggers.checkDrift();
                worker.drain();
                jdbc.update("UPDATE workspace_listing_audit SET error_count = 0, warning_count = 0, new_count = 0, state = 'CLEAN', trademark_reason = 'RAN' WHERE client_id = ?", client);
            } catch (RuntimeException ignored) {
                // the next turn tries again
            }
        };
        audit.run();
        ScheduledExecutorService audits = Executors.newSingleThreadScheduledExecutor();
        audits.scheduleWithFixedDelay(audit, 500, 1000, TimeUnit.MILLISECONDS);
        try {
            capture(files, manifest);
        } finally {
            audits.shutdownNow();
        }
        // sent three times: sent back, approved, and the change after the approval waits in the last round
        assertThat(jdbc.queryForList("SELECT outcome FROM workspace_review WHERE client_id = ? ORDER BY submitted_at", String.class, client))
                .containsExactly("CHANGES_REQUESTED", "APPROVED", "PENDING");
        assertThat(jdbc.queryForList("SELECT DISTINCT status FROM workspace_listing WHERE client_id = ? AND account_id = (SELECT account_id FROM workspace_listing WHERE id = ?)",
                String.class, client, family.parent())).containsExactly("IN_REVIEW");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM workspace_listing WHERE client_id = ? AND approved_hash IS NOT NULL AND approved_hash <> content_hash", Long.class, client)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM workspace_review_comment WHERE client_id = ? AND column_key IS NOT NULL AND resolved_at IS NOT NULL", Long.class, client)).isEqualTo(1);
        // the file took the parent and the three children approved as they are; the child that changed was left out
        assertThat(jdbc.queryForObject("SELECT count(*) FROM workspace_listing WHERE client_id = ? AND exported_hash = content_hash AND approved_hash = content_hash", Long.class, client))
                .isEqualTo(4);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM workspace_listing WHERE client_id = ? AND exported_hash IS NOT NULL AND approved_hash IS DISTINCT FROM content_hash", Long.class,
                client)).isZero();
        // the sentence the reviewer kept is still there: the question was closed with Esc, not answered
        assertThat(jdbc.queryForObject("SELECT count(*) FROM workspace_review_template WHERE client_id = ?", Long.class, client)).isEqualTo(1);
    }
}
