package com.thanhdatpb.listingguard.api.workspace;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;

/**
 * ADR-071 in a real browser, with the template requirements ON: an owner reads the tab "Yêu cầu của template" of a template read in full, in part, with no definition sheet, with no file, never
 * read and with a file that cannot be read, filters its columns, marks one by hand in the drawer with a reason and finds the notice that says how many listings are audited again; a
 * seller reads the tab with no button of a change and works on a family whose template requires three columns (the mark on the header, the cell of an empty required column marked as an
 * error, the filter "only the rows that miss a required column", the list of valid values as a choice that still takes a pasted value and says at once that it is not in the list) and on a
 * listing of its own. Both themes, Vietnamese and a narrow window. The state the browser leaves is read from the database. Off unless {@code LG_RUN_WORKSPACE_BROWSER=1}.
 */
@EnabledIfEnvironmentVariable(named = "LG_RUN_WORKSPACE_BROWSER", matches = "1")
class TemplateRequirementsBrowserIntegrationTest extends TemplateRequirementsBrowserBase {

    @TempDir Path files;

    @Test
    void anOwnerReadsAndMarksTheRequirementsAndASellerSeesThemInTheGridAndOnTheListing() throws Exception {
        Family family = family();
        UUID client = family.fixture().client().getId();
        Map<String, Object> manifest = requirementsWorld(family);

        capture(files, manifest);

        UUID complete = UUID.fromString(((Map<String, String>) manifest.get("templates")).get("complete"));
        // the mark the browser made in the drawer is in the table with its reason, the history and the version that decides the audit
        assertThat(jdbc.queryForList("SELECT column_key || ':' || level || ':' || source || ':' || reason FROM workspace_template_requirement WHERE template_id = ? AND source = 'MANUAL'",
                String.class, complete)).hasSize(1).allMatch(row -> row.contains("MANUAL") && row.contains("Colour is needed in the title"));
        assertThat(jdbc.queryForObject("SELECT version FROM workspace_template_requirement_set WHERE template_id = ?", Integer.class, complete)).isEqualTo(2);
        assertThat(jdbc.queryForList("SELECT kind FROM workspace_template_requirement_event WHERE template_id = ? ORDER BY id", String.class, complete)).containsExactly("READ", "MANUAL");
        // nothing was written for a seller: only the owner's change moved a version
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM workspace_template_requirement_event WHERE client_id = ? AND kind = 'MANUAL'", Long.class, client)).isEqualTo(4);
    }
}
