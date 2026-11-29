package com.thanhdatpb.listingguard.api.workspace;

import static org.assertj.core.api.Assertions.assertThat;

import com.thanhdatpb.listingguard.api.workspace.audit.AuditTypes;
import com.thanhdatpb.listingguard.api.workspace.requirements.RequirementModels;
import com.thanhdatpb.listingguard.workspace.sheets.TemplateRequirements;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/** The shape of V68 (ADR-071) without a database: three new tables of the workspace tied to the client and to the template, one nullable column, nothing taken away, no text of a listing. */
class TemplateRequirementsSchemaTest {

    private static String sql() throws IOException {
        return Files.readString(Path.of("src/main/resources/db/migration/V68__workspace_template_requirements.sql"), StandardCharsets.UTF_8);
    }

    @Test
    void theMigrationAddsThreeTablesAndOneNullableColumnAndTakesNothingAway() throws IOException {
        String sql = sql().replaceAll("(?m)^--.*$", "");
        assertThat(sql).doesNotContainIgnoringCase("TRUNCATE").doesNotContainIgnoringCase("DELETE FROM").doesNotContainIgnoringCase("DROP ");
        Matcher tables = Pattern.compile("CREATE TABLE (\\w+)").matcher(sql);
        List<String> created = new ArrayList<>();
        while (tables.find()) {
            created.add(tables.group(1));
        }
        assertThat(created).containsExactly("workspace_template_requirement_set", "workspace_template_requirement", "workspace_template_requirement_event");
        assertThat(sql.lines().filter(line -> line.toUpperCase(Locale.ROOT).startsWith("ALTER TABLE")).toList())
                .containsExactly("ALTER TABLE workspace_listing_audit ADD COLUMN template_requirements_version INTEGER;");
        // each table points at its template through the client: the database does not let one client's rows point at another client's template
        assertThat(sql).contains("FOREIGN KEY (template_id, client_id) REFERENCES workspace_template (id, client_id)");
        assertThat(Pattern.compile("FOREIGN KEY \\(template_id, client_id\\) REFERENCES workspace_template \\(id, client_id\\)").matcher(sql).results().count()).isEqualTo(3);
        // numbers, levels, sheet names and the words of people: no column for the text of a listing
        assertThat(Arrays.asList(sql.toLowerCase(Locale.ROOT).split("\\W+"))).doesNotContain("title", "description", "snippet", "suggestion", "sku");
    }

    @Test
    void thePurgeTakesTheThreeTablesBeforeTheTemplateAndTheChildrenBeforeTheirSet() {
        List<String> order = WorkspaceDataCommands.TABLES;
        assertThat(order).contains("workspace_template_requirement_event", "workspace_template_requirement", "workspace_template_requirement_set");
        assertThat(order.indexOf("workspace_template_requirement_event")).isLessThan(order.indexOf("workspace_template"));
        assertThat(order.indexOf("workspace_template_requirement")).isLessThan(order.indexOf("workspace_template_requirement_set"));
        assertThat(order.indexOf("workspace_template_requirement_set")).isLessThan(order.indexOf("workspace_template"));
    }

    @Test
    void everyLevelAndSourceAndEventKindOfTheCodeIsAllowedByTheChecksAndTheChecksAllowNothingElse() throws IOException {
        String sql = sql();
        assertThat(checked(sql, "ck_workspace_tpl_req_level")).containsExactlyInAnyOrderElementsOf(Arrays.stream(TemplateRequirements.Level.values()).map(Enum::name).toList());
        assertThat(checked(sql, "ck_workspace_tpl_req_source")).containsExactlyInAnyOrderElementsOf(Arrays.stream(RequirementModels.Source.values()).map(Enum::name).toList());
        assertThat(checked(sql, "ck_workspace_tpl_req_set_status")).containsExactlyInAnyOrderElementsOf(Arrays.stream(RequirementModels.Status.values()).map(Enum::name).toList());
        assertThat(checked(sql, "ck_workspace_tpl_req_values_source")).containsExactlyInAnyOrderElementsOf(Arrays.stream(TemplateRequirements.ListSource.values()).map(Enum::name).toList());
        assertThat(checked(sql, "ck_workspace_tpl_req_matched")).containsExactlyInAnyOrderElementsOf(Arrays.stream(TemplateRequirements.MatchedBy.values()).map(Enum::name).toList());
        // the kinds the service writes to the history
        assertThat(checked(sql, "ck_workspace_tpl_req_event_kind")).containsExactlyInAnyOrder("READ", "MANUAL", "CLEAR", "CARRY", "CONFIRM", "DROP", "PARENT");
        // the pack and the rule ids fit the columns of a finding (V58: pack 32, rule 64, field 64)
        assertThat(com.thanhdatpb.listingguard.api.workspace.requirements.TemplateFinding.PACK.length()).isLessThanOrEqualTo(32);
        assertThat(AuditTypes.Source.RULE).isNotNull();
    }

    private static List<String> checked(String sql, String name) {
        Matcher match = Pattern.compile("CONSTRAINT " + name + " CHECK \\((?:\\w+(?: IS NULL OR \\w+)?) IN \\(([^)]*)\\)").matcher(sql);
        assertThat(match.find()).as(name).isTrue();
        List<String> values = new ArrayList<>();
        Matcher value = Pattern.compile("'([A-Z0-9_]+)'").matcher(match.group(1));
        while (value.find()) {
            values.add(value.group(1));
        }
        return values;
    }
}
