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

/** The shape of V66 (ADR-069) without a database: two new tables of the workspace tied to their client, one nullable column, nothing taken away. */
class FamiliesSchemaTest {

    private static String sql() throws IOException {
        return Files.readString(Path.of("src/main/resources/db/migration/V66__workspace_amazon_families.sql"), StandardCharsets.UTF_8);
    }

    @Test
    void theMigrationOnlyAddsTwoTablesAndOneColumnAndTakesNothingAway() throws IOException {
        String sql = sql().replaceAll("(?m)^--.*$", "");
        assertThat(sql).doesNotContainIgnoringCase("TRUNCATE").doesNotContainIgnoringCase("DELETE FROM").doesNotContainIgnoringCase("DROP ");
        Matcher tables = Pattern.compile("CREATE TABLE (\\w+)").matcher(sql);
        List<String> created = new ArrayList<>();
        while (tables.find()) {
            created.add(tables.group(1));
        }
        assertThat(created).containsExactlyInAnyOrder("workspace_family_save", "workspace_family_pref");
        // the one change of an old table is a nullable column of the history, tied to its save
        assertThat(sql.lines().filter(line -> line.toUpperCase(java.util.Locale.ROOT).startsWith("ALTER TABLE")).toList())
                .containsExactly("ALTER TABLE workspace_listing_history ADD COLUMN family_save_id UUID;",
                        "ALTER TABLE workspace_listing_history ADD CONSTRAINT fk_workspace_history_family_save");
        // the client, and the account and the root listing through the client: the database does not let a save point at another client's listing
        assertThat(sql).contains("client_id       UUID         NOT NULL,")
                .contains("FOREIGN KEY (account_id, client_id) REFERENCES workspace_account (id, client_id)")
                .contains("FOREIGN KEY (root_listing_id, client_id) REFERENCES workspace_listing (id, client_id) ON DELETE CASCADE")
                .contains("ON DELETE SET NULL (family_save_id)");
        // `workspace purge` takes both tables, and the saves before the listings they point at
        assertThat(WorkspaceDataCommands.TABLES).contains("workspace_family_save", "workspace_family_pref");
        assertThat(WorkspaceDataCommands.TABLES.indexOf("workspace_family_save")).isLessThan(WorkspaceDataCommands.TABLES.indexOf("workspace_listing"));
        // a save holds counts and ids: no column of the text of a listing
        assertThat(java.util.Arrays.asList(sql.toLowerCase(java.util.Locale.ROOT).split("\\W+"))).doesNotContain("title", "description", "snippet", "message", "suggestion");
    }

    @Test
    void theKindsOfASaveAreTheOnesTheServiceWrites() throws IOException {
        Matcher match = Pattern.compile("ck_workspace_family_save_kind CHECK \\(kind IN \\(([^)]*)\\)").matcher(sql());
        assertThat(match.find()).isTrue();
        assertThat(match.group(1).replace("'", "").replace(" ", "").split(",")).containsExactly("SAVE", "STATUS", "OWNER");
    }
}
