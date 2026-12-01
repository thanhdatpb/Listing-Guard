package com.thanhdatpb.listingguard.api.workspace;

import static org.assertj.core.api.Assertions.assertThat;

import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ListingRole;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.test.context.TestPropertySource;

/**
 * The boards (ADR-074) in a real browser, light, dark and 390 px: the portfolio and the board of a project, the period in the address, a number that opens its
 * list, the report on screen and on A4, the empty board and the sentence when an answer does not come. The application's own thread makes the counts. Synthetic
 * data only: the history of eleven weeks is written straight to the tables it is counted from.
 */
@TestPropertySource(properties = {"listing-guard.workspace.families.enabled=true", "listing-guard.workspace.families.variations.enabled=true",
        "listing-guard.workspace.queue.enabled=true", "listing-guard.workspace.dashboards.enabled=true",
        "listing-guard.workspace.dashboards.refresh-delay=500ms", "listing-guard.workspace.dashboards.reconcile-interval=2s"})
@EnabledIfEnvironmentVariable(named = "LG_RUN_WORKSPACE_BROWSER", matches = "1")
class DashboardBrowserIntegrationTest extends VariationsBrowserBase {

    private static final String MARK = "Quorvane";

    @TempDir Path files;

    @Override
    boolean reviewAsked() {
        return true;
    }

    @Test
    void theBoardsShowThePortfolioAProjectAndTheReport() throws Exception {
        Family family = family();
        UUID client = family.fixture().client().getId();
        UUID alpha = family.fixture().alpha().id();
        Map<String, Object> manifest = posted(family, "boards");
        for (var row : jdbc.queryForList("SELECT id, role, data::text AS data FROM workspace_listing WHERE client_id = ? AND sku IN ('MUG-P-02', 'MUG-P-03')", client)) {
            Map<String, String> data = mapper.readValue((String) row.get("data"), new com.fasterxml.jackson.core.type.TypeReference<LinkedHashMap<String, String>>() { });
            data.put("item_name", MARK + " " + data.get("item_name"));
            String hash = ListingContent.hash(data, ListingRole.valueOf((String) row.get("role")));
            jdbc.update("UPDATE workspace_listing SET data = ?::jsonb, fields = jsonb_set(fields, '{title}', to_jsonb(?::text)), title = ?, content_hash = ? WHERE id = ?",
                    mapper.writeValueAsString(data), data.get("item_name"), data.get("item_name"), hash, row.get("id"));
        }
        triggers.checkDrift();
        worker.drain();
        // the set waits for a reviewer since four days ago
        UUID account = jdbc.queryForObject("SELECT account_id FROM workspace_listing WHERE id = ?", UUID.class, family.parent());
        jdbc.update("UPDATE workspace_listing SET status = 'IN_REVIEW' WHERE client_id = ? AND (id = ? OR parent_sku = 'MUG-P')", client, family.parent());
        jdbc.update("INSERT INTO workspace_review (client_id, project_id, account_id, root_listing_id, from_status, submitted_by, submitted_at, rows_new, rows_changed) "
                + "VALUES (?, ?, ?, ?, 'DRAFT', ?, now() - interval '4 days', 1, 3)", client, alpha, account, family.parent(), family.fixture().seller().getId());
        history(client, alpha, account, family);
        manifest.put("pending", List.of());

        capture(files, manifest);

        // the application's thread counted what is there: the set that waits
        assertThat(jdbc.queryForObject("SELECT coalesce(sum(c.value), 0) FROM workspace_dashboard_count c JOIN workspace_dashboard_state s ON s.account_id = c.account_id "
                + "AND s.snapshot_day = c.day WHERE c.client_id = ? AND c.metric = 'sets' AND c.dim = 'IN_REVIEW'", Long.class, client)).isEqualTo(1);
    }

    /** Eleven weeks of reviews, exports, new risks, groups of work and verdicts, with invented counts. */
    private void history(UUID client, UUID alpha, UUID account, Family family) {
        UUID seller = family.fixture().seller().getId();
        for (int week = 1; week <= 11; week++) {
            for (int n = 0; n < 1 + week % 4; n++) {
                String outcome = n == 2 ? "CHANGES_REQUESTED" : "APPROVED";
                jdbc.update("INSERT INTO workspace_review (client_id, project_id, account_id, root_listing_id, from_status, submitted_by, submitted_at, rows_new, "
                        + "rows_changed, outcome, decided_at) VALUES (?, ?, ?, ?, 'DRAFT', ?, now() - (? * interval '7 days'), 1, 0, ?, "
                        + "now() - (? * interval '7 days') + (? * interval '1 hour'))", client, alpha, account, family.parent(), seller, week, outcome, week, 5 + n * 9);
            }
            jdbc.update("INSERT INTO workspace_export_log (client_id, account_id, template_kind, format, listing_count, exported_by, exported_at, set_count, export_scope) "
                    + "VALUES (?, ?, 'AMAZON_BULK', 'TXT', ?, ?, now() - (? * interval '7 days'), ?, ?)", client, account, 4 + week, seller, week, 1 + week % 5,
                    week % 3 == 0 ? "CHANGED" : "WHOLE");
            jdbc.update("INSERT INTO workspace_dashboard_group (client_id, project_id, kind, cause, tier, opened_at, resolved_at) VALUES (?, ?, 'ERROR', ?, 'ERROR', "
                    + "now() - (? * interval '7 days') - interval '3 days', now() - (? * interval '7 days'))", client, alpha, "synthetic-" + week, week, week);
            for (var child : family.children().subList(0, 1 + week % 3)) {
                jdbc.update("INSERT INTO workspace_dashboard_risk (client_id, project_id, account_id, listing_id, mark_key, mark, trigger_kind, trigger_version, "
                        + "opened_at, resolved_at, resolution) VALUES (?, ?, ?, ?, ?, 'Synthmark', 'CATALOG', ?, now() - (? * interval '7 days'), "
                        + "now() - (? * interval '7 days') + (? * interval '1 hour'), 'CLEAN')", client, alpha, account, child, "C:synthmark" + week,
                        "synthetic-2026-" + (week % 3 + 1), week, week, 6 + week);
            }
        }
        for (int i = 0; i < 12; i++) {
            jdbc.update("INSERT INTO workspace_finding_verdict (client_id, listing_id, account_id, input_hash, finding_position, pack_id, rule_id, marketplace, source, "
                    + "finding_level, analysis_version, verdict) VALUES (?, ?, ?, repeat('c', 64), ?, 'listing-rules', 'title_length', 'AMAZON', 'RULE', 'warning', "
                    + "repeat('d', 64), ?)", client, family.children().get(0), seller, i, i % 2 == 0 ? "FALSE_POSITIVE" : "CORRECT");
        }
    }
}
