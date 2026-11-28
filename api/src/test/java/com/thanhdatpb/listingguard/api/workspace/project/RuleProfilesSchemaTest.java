package com.thanhdatpb.listingguard.api.workspace.project;

import static org.assertj.core.api.Assertions.assertThat;

import com.thanhdatpb.listingguard.api.workspace.profile.RuleLevel;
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

/** The shape of V64 (ADR-067) without a database: it adds tables and one nullable column, its two statements on old objects only widen a check, every table is the workspace's. */
class RuleProfilesSchemaTest {

    private static String sql() throws IOException {
        return Files.readString(Path.of("src/main/resources/db/migration/V64__workspace_rule_profiles.sql"), StandardCharsets.UTF_8);
    }

    @Test
    void theMigrationAddsTablesAndOneColumnAndOnlyWidensTheCheckOfTheFindingLevel() throws IOException {
        String sql = sql();
        assertThat(sql).doesNotContainIgnoringCase("TRUNCATE").doesNotContainIgnoringCase("DELETE FROM").doesNotContainIgnoringCase("DROP TABLE");
        assertThat(sql.lines().filter(line -> line.toUpperCase(java.util.Locale.ROOT).contains("DROP ")).toList())
                .containsExactly("ALTER TABLE workspace_listing_finding DROP CONSTRAINT ck_workspace_listing_finding_level;");
        Matcher alters = Pattern.compile("ALTER TABLE (\\w+) (ADD COLUMN|ADD CONSTRAINT|DROP CONSTRAINT)").matcher(sql);
        List<String> altered = new ArrayList<>();
        while (alters.find()) {
            altered.add(alters.group(1) + " " + alters.group(2));
        }
        assertThat(altered).containsExactly("workspace_listing_audit ADD COLUMN", "workspace_listing_finding DROP CONSTRAINT", "workspace_listing_finding ADD CONSTRAINT");
        assertThat(sql).contains("ADD COLUMN rule_profile_version INTEGER;");
    }

    @Test
    void everyNewTableBelongsToTheWorkspaceCarriesTheClientAndPointsToItsProjectThroughIt() throws IOException {
        String sql = sql();
        Matcher tables = Pattern.compile("CREATE TABLE (\\w+)").matcher(sql);
        List<String> created = new ArrayList<>();
        while (tables.find()) {
            created.add(tables.group(1));
        }
        assertThat(created).containsExactly("workspace_rule_profile", "workspace_rule_level", "workspace_rule_allow", "workspace_rule_event");
        created.forEach(table -> {
            String body = sql.substring(sql.indexOf("CREATE TABLE " + table));
            body = body.substring(0, body.indexOf("\n);"));
            assertThat(body).as(table).contains("client_id").contains("REFERENCES workspace_project (id, client_id)");
        });
        assertThat(WorkspaceDataCommandsTables.tables()).containsAll(created);
    }

    @Test
    void theLevelsOfTheChecksAreTheJavaLevels() throws IOException {
        String sql = sql();
        List<String> expected = Arrays.stream(RuleLevel.values()).map(Enum::name).toList();
        for (String constraint : List.of("ck_workspace_rule_level_level", "ck_workspace_rule_event_from", "ck_workspace_rule_event_to")) {
            Matcher match = Pattern.compile(constraint + " CHECK \\((?:\\w+ IS NULL OR )?\\w+ IN \\(([^)]*)\\)").matcher(sql);
            assertThat(match.find()).as(constraint).isTrue();
            List<String> values = new ArrayList<>();
            Matcher each = Pattern.compile("'([A-Z_]+)'").matcher(match.group(1));
            while (each.find()) {
                values.add(each.group(1));
            }
            assertThat(values).as(constraint).containsExactlyElementsOf(expected);
        }
    }
}
