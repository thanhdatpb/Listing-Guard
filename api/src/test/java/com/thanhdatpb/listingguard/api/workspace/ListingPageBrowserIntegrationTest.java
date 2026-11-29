package com.thanhdatpb.listingguard.api.workspace;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.test.context.TestPropertySource;

/**
 * The unified listing page in a real browser, with the page ON (ADR-068): a seller edits, tests the unsaved text, saves with the keyboard, says "false positive" on a finding and moves to the next
 * listing, in a narrow and a wide window, in English and Vietnamese, in both themes. The state the browser leaves is read from the database. Off unless {@code LG_RUN_WORKSPACE_BROWSER=1}.
 */
@EnabledIfEnvironmentVariable(named = "LG_RUN_WORKSPACE_BROWSER", matches = "1")
@TestPropertySource(properties = {"listing-guard.workspace.listing-page.enabled=true"})
class ListingPageBrowserIntegrationTest extends ListingPageBrowserBase {

    @TempDir Path files;

    @Test
    void asellerWorksOnAListingInTheBrowser() throws Exception {
        Fixture fixture = fixture();
        long versionBefore = jdbc.queryForObject("SELECT version FROM workspace_listing WHERE id = ?", Long.class, fixture.first().id());
        capture(files, fixture, "listingPage");

        // the script typed a title with the watchlist's mark, tested it (nothing was written), and then saved it with the keyboard
        assertThat(jdbc.queryForObject("SELECT version FROM workspace_listing WHERE id = ?", Long.class, fixture.first().id())).isEqualTo(versionBefore + 1);
        assertThat(jdbc.queryForObject("SELECT title FROM workspace_listing WHERE id = ?", String.class, fixture.first().id())).isEqualTo("Zorvex travel mug");
        assertThat(jdbc.queryForList("SELECT change_kind FROM workspace_listing_history WHERE listing_id = ? ORDER BY id", String.class, fixture.first().id()))
                .containsExactly("NEW", "EDIT");
        // the test of the unsaved text left no check, no audit and no verdict of its own: the audit is the one of the save
        assertThat(jdbc.queryForObject("SELECT listing_version FROM workspace_listing_audit WHERE listing_id = ?", Long.class, fixture.first().id())).isEqualTo(versionBefore + 1);
        // the verdict the script gave on the finding of the saved text
        List<Map<String, Object>> verdicts = jdbc.queryForList("SELECT verdict, rule_id, source, account_id FROM workspace_finding_verdict WHERE listing_id = ?", fixture.first().id());
        assertThat(verdicts).hasSize(1);
        assertThat(verdicts.get(0)).containsEntry("verdict", "FALSE_POSITIVE").containsEntry("account_id", fixture.seller().getId());
        // the other listings were only read
        assertThat(jdbc.queryForObject("SELECT version FROM workspace_listing WHERE id = ?", Long.class, fixture.second().id())).isZero();
    }
}
