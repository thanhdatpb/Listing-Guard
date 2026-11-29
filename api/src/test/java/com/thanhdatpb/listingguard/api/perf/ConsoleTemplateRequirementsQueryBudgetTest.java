package com.thanhdatpb.listingguard.api.perf;

import static org.assertj.core.api.Assertions.assertThat;

import com.thanhdatpb.listingguard.api.workspace.ListingStatusService;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceListings;
import com.thanhdatpb.listingguard.api.workspace.requirements.TemplateRequirementService;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MvcResult;

/**
 * The query budget of the page of a family with the template requirements ON (ADR-071 §8, ADR-065): the same two tests as {@link ConsoleFamilyQueryBudgetTest} run with the flag on (no
 * requirement for the template: the audit and the page only ask the cache), and one more with the requirements of the template stored (three columns required, two with a list): the
 * page stays in the budget and costs no statement more than the same page without them, because what it reads of the requirements comes from the cache and not from the table or the
 * file. A failure prints every statement.
 */
@TestPropertySource(properties = {"listing-guard.workspace.template-requirements.enabled=true"})
class ConsoleTemplateRequirementsQueryBudgetTest extends ConsoleFamilyQueryBudgetTest {

    @Autowired
    TemplateRequirementService requirements;
    @Autowired
    ListingStatusService gate;
    @Autowired
    WorkspaceListings listings;

    @Test
    void theRequirementsOfATemplateCostTheFamilyPageNoStatementAndTheRowsStayCurrent() throws Exception {
        World plain = world(65, true);
        World with = world(65, true);
        jdbc.update("INSERT INTO workspace_template_requirement_set (template_id, client_id, version, status, read_at, column_count, with_level, unmatched, unknown, with_list, updated_at) "
                + "VALUES (?, ?, 1, 'READ', now(), 14, 3, 11, 0, 2, now())", with.template(), with.client());
        for (String[] row : List.of(new String[] {"item_name", "REQUIRED", null}, new String[] {"color_name", "REQUIRED", "[\"Color 0\",\"Color 1\",\"Color 2\",\"Color 3\",\"Color 4\",\"Color 5\",\"Color 6\",\"Color 7\"]"},
                new String[] {"size_name", "REQUIRED", "[\"S0\",\"S1\",\"S2\",\"S3\",\"S4\"]"})) {
            jdbc.update("INSERT INTO workspace_template_requirement (template_id, client_id, column_key, column_index, level, source, raw_text, file_level, definition_sheet, valid_values, "
                    + "values_source, values_sheet, updated_at) VALUES (?, ?, ?, ?, ?, 'READ', 'Required', 'REQUIRED', 'Data Definitions', ?::jsonb, ?, ?, now())", with.template(), with.client(),
                    row[0], "item_name".equals(row[0]) ? 2 : "color_name".equals(row[0]) ? 12 : 13, row[1], row[2], row[2] == null ? null : "VALID_VALUES", row[2] == null ? null : "Valid Values");
        }
        // the audits the family had were made of the text alone: they are made again as the audit would, with the version of the requirements and the hash that holds the columns
        for (UUID id : jdbc.queryForList("SELECT id FROM workspace_listing WHERE template_id = ?", UUID.class, with.template())) {
            var listing = listings.find(with.client(), id).orElseThrow();
            jdbc.update("UPDATE workspace_listing_audit SET template_requirements_version = 1, input_hash = ? WHERE listing_id = ?", gate.inputHash(with.client(), listing), id);
        }

        QueryCounter.Counted<MvcResult> before = page(plain.owner(), "/console/workspace/families/" + plain.parent());
        QueryCounter.Counted<MvcResult> after = page(with.owner(), "/console/workspace/families/" + with.parent());

        assertThat(after.count()).as("the page with the requirements%n%s", after.describe()).isLessThanOrEqualTo(ConsoleQueryBudgetBase.BUDGET);
        assertThat(after.count()).as("what the page reads of the requirements comes from the cache%n%s", after.describe()).isLessThanOrEqualTo(before.count());
        String html = after.result().getResponse().getContentAsString();
        assertThat(html).contains("lg-fam-req").contains("datalist").contains("lg-fam-cell--severe").doesNotContain("workspace.family.stale");
        assertThat(before.result().getResponse().getContentAsString()).doesNotContain("lg-fam-req").doesNotContain("<datalist");
    }
}
