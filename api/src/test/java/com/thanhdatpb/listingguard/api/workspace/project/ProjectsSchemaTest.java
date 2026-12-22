package com.thanhdatpb.listingguard.api.workspace.project;

import static org.assertj.core.api.Assertions.assertThat;

import com.thanhdatpb.listingguard.api.console.ConsoleRole;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.ProjectRole;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/**
 * The shape of V63 (ADR-066) without a database: it only adds (two nullable columns, new tables), its one DROP replaces the check of the console role, every new table
 * belongs to the workspace and carries the client, every child points to its parent through the client, and each check constraint equals its Java enum.
 */
class ProjectsSchemaTest {

    private static String sql() throws IOException {
        return Files.readString(Path.of("src/main/resources/db/migration/V63__workspace_projects_brands_roles.sql"), StandardCharsets.UTF_8);
    }

    private static List<String> values(String sql, String constraint) {
        Matcher matcher = Pattern.compile(constraint + " CHECK \\((?:role|value_type) IN \\(([^)]*)\\)").matcher(sql);
        assertThat(matcher.find()).as(constraint).isTrue();
        List<String> values = new ArrayList<>();
        Matcher each = Pattern.compile("'([A-Z_]+)'").matcher(matcher.group(1));
        while (each.find()) {
            values.add(each.group(1));
        }
        return values;
    }

    @Test
    void theMigrationOnlyAddsAndItsOneDropReplacesTheCheckOfTheConsoleRole() throws IOException {
        String sql = sql();
        assertThat(sql.lines().filter(line -> line.toUpperCase(java.util.Locale.ROOT).contains("DROP ")).toList()).containsExactly("ALTER TABLE account DROP CONSTRAINT ck_account_role;");
        assertThat(sql).doesNotContainIgnoringCase("TRUNCATE").doesNotContainIgnoringCase("DELETE FROM").doesNotContainIgnoringCase("DROP TABLE");
        Matcher alters = Pattern.compile("ALTER TABLE (\\w+) (ADD COLUMN|ADD CONSTRAINT|DROP CONSTRAINT)").matcher(sql);
        List<String> altered = new ArrayList<>();
        while (alters.find()) {
            altered.add(alters.group(1) + " " + alters.group(2));
        }
        assertThat(altered).containsExactly("account DROP CONSTRAINT", "account ADD CONSTRAINT", "workspace_account ADD COLUMN", "workspace_account ADD COLUMN",
                "workspace_account ADD CONSTRAINT", "workspace_account ADD CONSTRAINT");
        assertThat(sql).contains("ADD COLUMN project_id UUID;").contains("ADD COLUMN brand_id UUID;");
        assertThat(sql).contains("CHECK (role IN ('OWNER', 'ADMIN', 'MEMBER'))");
    }

    @Test
    void everyNewTableBelongsToTheWorkspaceCarriesTheClientAndPointsToItsParentThroughIt() throws IOException {
        String sql = sql();
        Matcher tables = Pattern.compile("CREATE TABLE (\\w+)").matcher(sql);
        List<String> created = new ArrayList<>();
        while (tables.find()) {
            created.add(tables.group(1));
        }
        assertThat(created).containsExactly("workspace_project", "workspace_project_setting", "workspace_brand", "workspace_project_member", "workspace_project_watchlist",
                "workspace_project_watchlist_entry", "workspace_project_pref", "workspace_listing_transfer");
        created.forEach(table -> {
            String body = sql.substring(sql.indexOf("CREATE TABLE " + table));
            body = body.substring(0, body.indexOf(");"));
            assertThat(body).as(table).contains("client_id");
        });
        assertThat(WorkspaceDataCommandsTables.tables()).containsAll(created);
        assertThat(sql).contains("REFERENCES workspace_project (id, client_id)").contains("REFERENCES workspace_brand (id, project_id)")
                .contains("UNIQUE (id, project_id)");
        // the account is deleted before the brand and the brand before the project, and the children of a watchlist before it
        List<String> order = WorkspaceDataCommandsTables.tables();
        assertThat(order.indexOf("workspace_account")).isLessThan(order.indexOf("workspace_brand"));
        assertThat(order.indexOf("workspace_brand")).isLessThan(order.indexOf("workspace_project"));
        assertThat(order.indexOf("workspace_project_member")).isLessThan(order.indexOf("workspace_project"));
        assertThat(order.indexOf("workspace_project_watchlist_entry")).isLessThan(order.indexOf("workspace_project_watchlist"));
    }

    @Test
    void everyCheckConstraintEqualsItsJavaEnum() throws IOException {
        String sql = sql();
        assertThat(values(sql, "ck_workspace_project_member_role")).containsExactly("SELLER", "REVIEWER", "LEAD");
        // V108 (ADR-111) widens the check with the designer: the last migration that writes it holds every role of the enum
        String designers = Files.readString(Path.of("src/main/resources/db/migration/V108__workspace_design_check.sql"), StandardCharsets.UTF_8);
        assertThat(values(designers, "ck_workspace_project_member_role")).containsExactlyElementsOf(Arrays.stream(ProjectRole.values()).map(Enum::name).toList());
        assertThat(values(sql, "ck_workspace_project_setting_type")).containsExactlyElementsOf(
                Arrays.stream(ProjectSettings.Type.values()).map(Enum::name).toList());
        assertThat(values(sql, "ck_account_role")).containsExactly("OWNER", "ADMIN", "MEMBER");
        String reviewer = Files.readString(Path.of("src/main/resources/db/migration/V107__trademark_reviewer_access.sql"), StandardCharsets.UTF_8);
        assertThat(values(reviewer, "ck_account_role")).containsExactlyElementsOf(Arrays.stream(ConsoleRole.values()).map(Enum::name).toList());
        assertThat(reviewer).contains("ADD COLUMN enabled boolean NOT NULL DEFAULT TRUE");
    }
}
