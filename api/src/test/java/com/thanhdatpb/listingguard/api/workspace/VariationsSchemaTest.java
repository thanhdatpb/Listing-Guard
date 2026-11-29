package com.thanhdatpb.listingguard.api.workspace;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/** The shape of V67 (ADR-070) without a database: one new table of the workspace tied to its client, two nullable columns and two partial indexes, nothing taken away. */
class VariationsSchemaTest {

    private static String sql() throws IOException {
        return Files.readString(Path.of("src/main/resources/db/migration/V67__workspace_family_variations.sql"), StandardCharsets.UTF_8);
    }

    @Test
    void theMigrationAddsOneTableTwoNullableColumnsAndTwoPartialIndexesAndTakesNothingAway() throws IOException {
        String sql = sql().replaceAll("(?m)^--.*$", "");
        assertThat(sql).doesNotContainIgnoringCase("TRUNCATE").doesNotContainIgnoringCase("DELETE FROM").doesNotContainIgnoringCase("DROP TABLE").doesNotContainIgnoringCase("DROP COLUMN");
        Matcher tables = Pattern.compile("CREATE TABLE (\\w+)").matcher(sql);
        List<String> created = new ArrayList<>();
        while (tables.find()) {
            created.add(tables.group(1));
        }
        assertThat(created).containsExactly("workspace_sku_counter");
        assertThat(sql).contains("ALTER TABLE workspace_listing ADD COLUMN added_at TIMESTAMPTZ;").contains("ALTER TABLE workspace_listing ADD COLUMN discontinued_at TIMESTAMPTZ;");
        assertThat(sql.lines().filter(line -> line.startsWith("CREATE INDEX ix_workspace_listing_")).toList()).hasSize(2).allMatch(line -> line.contains(" WHERE deleted_at IS NULL AND "));
        // the counter is of a brand of a project of a client, and the database does not let it point at another client's project or at a brand of another project
        assertThat(sql).contains("FOREIGN KEY (project_id, client_id) REFERENCES workspace_project (id, client_id) ON DELETE CASCADE")
                .contains("FOREIGN KEY (brand_id, project_id) REFERENCES workspace_brand (id, project_id) ON DELETE CASCADE").contains("PRIMARY KEY (project_id, brand_id, period)");
        // `workspace purge` takes the counter before its brand and its project
        assertThat(WorkspaceDataCommands.TABLES).contains("workspace_sku_counter");
        assertThat(WorkspaceDataCommands.TABLES.indexOf("workspace_sku_counter")).isLessThan(WorkspaceDataCommands.TABLES.indexOf("workspace_brand"));
        assertThat(WorkspaceDataCommands.TABLES.indexOf("workspace_sku_counter")).isLessThan(WorkspaceDataCommands.TABLES.indexOf("workspace_project"));
        // numbers and times only: no column of the text of a listing
        assertThat(java.util.Arrays.asList(sql.toLowerCase(java.util.Locale.ROOT).split("\\W+"))).doesNotContain("title", "description", "snippet", "message", "suggestion");
    }

    @Test
    void theKindsOfASaveAreThoseOfV66PlusTheTwoThatThisChangeWrites() throws IOException {
        Matcher match = Pattern.compile("ck_workspace_family_save_kind CHECK \\(kind IN \\(([^)]*)\\)").matcher(sql());
        assertThat(match.find()).isTrue();
        assertThat(match.group(1).replace("'", "").replace(" ", "").split(",")).containsExactly("SAVE", "STATUS", "OWNER", "ADD", "STOP");
        // a kind has to fit the column
        assertThat(Files.readString(Path.of("src/main/resources/db/migration/V66__workspace_amazon_families.sql"))).contains("kind            VARCHAR(8)");
    }
}
