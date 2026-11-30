package com.thanhdatpb.listingguard.api.workspace;

import static org.assertj.core.api.Assertions.assertThat;

import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ListingRole;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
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
 * The demo of the work queue in a real browser (ADR-073), light, dark and 390 px: a new mark of the project's watchlist and the count of what it would flag, the
 * audit at work, the group of the new mark, what changing it would touch, the evidence, the bulk fix, its undo, the fix again, the review and the export of what
 * changed. The database is read after the flow. Synthetic data only.
 */
@TestPropertySource(properties = {"listing-guard.workspace.families.enabled=true", "listing-guard.workspace.families.variations.enabled=true",
        "listing-guard.workspace.queue.enabled=true"})
@EnabledIfEnvironmentVariable(named = "LG_RUN_WORKSPACE_BROWSER", matches = "1")
class QueueBrowserIntegrationTest extends VariationsBrowserBase {

    private static final String MARK = "Quorvane";

    @TempDir Path files;

    @Override
    boolean reviewAsked() {
        return true;
    }

    @Test
    void aNewMarkReachesTheQueueIsFixedInBulkUndoneFixedAgainApprovedAndExported() throws Exception {
        Family family = family();
        UUID client = family.fixture().client().getId();
        Map<String, Object> manifest = posted(family, "queue");
        // the family as the marketplace has it, with the invented mark nobody watches yet in the titles of its children
        for (var row : jdbc.queryForList("SELECT id, role, data::text AS data FROM workspace_listing WHERE client_id = ? AND parent_sku = 'MUG-P'", client)) {
            Map<String, String> data = mapper.readValue((String) row.get("data"), new com.fasterxml.jackson.core.type.TypeReference<LinkedHashMap<String, String>>() { });
            data.put("item_name", MARK + " " + data.get("item_name"));
            String hash = ListingContent.hash(data, ListingRole.valueOf((String) row.get("role")));
            jdbc.update("UPDATE workspace_listing SET data = ?::jsonb, fields = jsonb_set(fields, '{title}', to_jsonb(?::text)), title = ?, content_hash = ?, "
                    + "exported_hash = ? WHERE id = ?", mapper.writeValueAsString(data), data.get("item_name"), data.get("item_name"), hash, hash, row.get("id"));
        }
        jdbc.update("UPDATE workspace_listing SET discontinued_at = NULL WHERE client_id = ?", client);
        // the history has the version each listing is at, as an import writes it: it is what an undo restores
        jdbc.update("DELETE FROM workspace_listing_history WHERE client_id = ? AND listing_id IN (SELECT id FROM workspace_listing WHERE client_id = ? "
                + "AND (sku = 'MUG-P' OR parent_sku = 'MUG-P'))", client, client);
        jdbc.update("INSERT INTO workspace_listing_history (client_id, listing_id, version, change_kind, data, fields, status, owner_account_id, changed_at) "
                + "SELECT client_id, id, version, 'IMPORT', data, fields, status, owner_account_id, now() - interval '2 days' FROM workspace_listing "
                + "WHERE client_id = ? AND (sku = 'MUG-P' OR parent_sku = 'MUG-P')", client);
        Path go = files.resolve("go");
        manifest.put("mark", MARK);
        manifest.put("go", go.toString());
        manifest.put("pending", List.of());
        // the audits of the data as it is, before the mark is watched
        triggers.checkDrift();
        worker.drain();
        ScheduledExecutorService audits = Executors.newSingleThreadScheduledExecutor();
        audits.scheduleWithFixedDelay(() -> {
            try {
                if (Files.exists(go)) {
                    triggers.checkDrift();
                    worker.drain();
                }
            } catch (RuntimeException ignored) {
                // the next turn tries again
            }
        }, 500, 1000, TimeUnit.MILLISECONDS);
        try {
            capture(files, manifest);
        } finally {
            audits.shutdownNow();
        }

        // two runs: the first undone, the second kept; every child of the family lost the mark and is approved and exported as it is
        assertThat(jdbc.queryForList("SELECT status FROM workspace_bulk_run WHERE client_id = ? ORDER BY created_at", String.class, client))
                .containsExactly("UNDONE", "APPLIED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM workspace_listing WHERE client_id = ? AND parent_sku = 'MUG-P' AND title LIKE 'Plain Plain%'",
                Long.class, client)).isEqualTo(4);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM workspace_listing WHERE client_id = ? AND parent_sku = 'MUG-P' AND approved_hash = content_hash "
                + "AND exported_hash = content_hash", Long.class, client)).isEqualTo(4);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM workspace_listing_finding f JOIN workspace_listing l ON l.id = f.listing_id WHERE l.client_id = ? "
                + "AND lower(f.mark) = lower(?)", Long.class, client, MARK)).isZero();
    }
}
