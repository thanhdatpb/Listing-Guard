package com.thanhdatpb.listingguard.api.workspace;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.test.context.TestPropertySource;

/**
 * The Amazon product families in a real browser, with the families ON (ADR-069): the list by family opened to its children, the grid of a family with a template of text previewed and
 * put in, a cell marked by the test of unsaved text, the summary by rule that filters the rows, a long cell in the drawer, the copy of a cell, Ctrl+S, Vietnamese and a narrow window,
 * in both themes. The state the browser leaves is read from the database. Off unless {@code LG_RUN_WORKSPACE_BROWSER=1}.
 */
@EnabledIfEnvironmentVariable(named = "LG_RUN_WORKSPACE_BROWSER", matches = "1")
@TestPropertySource(properties = {"listing-guard.workspace.families.enabled=true"})
class FamilyBrowserIntegrationTest extends FamilyBrowserBase {

    @TempDir Path files;

    @Test
    void aSellerWorksOnAFamilyInTheBrowser() throws Exception {
        Family family = family();
        capture(files, manifest(family, "families"));

        // the script put a template of text in the titles of the children and a mark into the second one, tested (nothing written), changed a description in the drawer and saved with the keyboard
        List<String> titles = jdbc.queryForList("SELECT title FROM workspace_listing WHERE client_id = ? AND parent_sku = 'MUG-P' ORDER BY sku", String.class, family.fixture().client().getId());
        assertThat(titles).containsExactly("Plain mug - Red S1", "Zorvex travel mug blue", "Plain mug - Green S1", "Plain mug - Black S1");
        assertThat(jdbc.queryForObject("SELECT description FROM (SELECT data->>'product_description' AS description, sku FROM workspace_listing WHERE client_id = ?) d WHERE sku = 'MUG-P-01'",
                String.class, family.fixture().client().getId())).isEqualTo("A new description written in the drawer.");
        // one save of the family, four listings written, the parent untouched
        assertThat(jdbc.queryForMap("SELECT kind, changed, unchanged FROM workspace_family_save WHERE client_id = ?", family.fixture().client().getId()))
                .containsEntry("kind", "SAVE").containsEntry("changed", 4).containsEntry("unchanged", 1);
        assertThat(jdbc.queryForObject("SELECT version FROM workspace_listing WHERE id = ?", Long.class, family.parent())).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM workspace_listing_history WHERE client_id = ? AND family_save_id IS NOT NULL", Long.class, family.fixture().client().getId())).isEqualTo(4);
        // the test of the unsaved text left nothing of its own
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM workspace_finding_verdict WHERE client_id = ?", Long.class, family.fixture().client().getId())).isZero();
    }
}
