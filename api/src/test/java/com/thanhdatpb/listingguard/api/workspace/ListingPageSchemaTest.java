package com.thanhdatpb.listingguard.api.workspace;

import static org.assertj.core.api.Assertions.assertThat;

import com.thanhdatpb.listingguard.api.feedback.FeedbackTarget;
import com.thanhdatpb.listingguard.api.feedback.FeedbackVerdict;
import com.thanhdatpb.listingguard.api.feedback.FindingFeedbackService;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditTypes.Level;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditTypes.Source;
import com.thanhdatpb.listingguard.api.workspace.audit.FindingFingerprints;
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

/** The shape of V65 (ADR-068) without a database: one new table of the workspace, tied to its listing, and every list of its checks is a list of the Java code. */
class ListingPageSchemaTest {

    private static String sql() throws IOException {
        return Files.readString(Path.of("src/main/resources/db/migration/V65__workspace_finding_feedback.sql"), StandardCharsets.UTF_8);
    }

    private static List<String> valuesOf(String sql, String constraint) {
        Matcher match = Pattern.compile(constraint + " CHECK \\(\\w+ IN \\(([^)]*)\\)").matcher(sql);
        assertThat(match.find()).as(constraint).isTrue();
        List<String> values = new ArrayList<>();
        Matcher each = Pattern.compile("'([A-Za-z_-]+)'").matcher(match.group(1));
        while (each.find()) {
            values.add(each.group(1));
        }
        return values;
    }

    @Test
    void theMigrationOnlyAddsOneTableOfTheWorkspaceThatIsTiedToItsListing() throws IOException {
        String sql = sql();
        assertThat(sql).doesNotContainIgnoringCase("TRUNCATE").doesNotContainIgnoringCase("DELETE FROM").doesNotContainIgnoringCase("DROP ").doesNotContainIgnoringCase("ALTER TABLE");
        Matcher tables = Pattern.compile("CREATE TABLE (\\w+)").matcher(sql);
        List<String> created = new ArrayList<>();
        while (tables.find()) {
            created.add(tables.group(1));
        }
        assertThat(created).containsExactly("workspace_finding_verdict");
        // the client, and the listing through the client: the database does not let a verdict point at another client's listing, and a deleted listing takes it along
        assertThat(sql).contains("client_id         UUID         NOT NULL,")
                .contains("FOREIGN KEY (listing_id, client_id) REFERENCES workspace_listing (id, client_id) ON DELETE CASCADE");
        // `workspace purge` takes the table before the listing it points at
        assertThat(WorkspaceDataCommands.TABLES).contains("workspace_finding_verdict");
        assertThat(WorkspaceDataCommands.TABLES.indexOf("workspace_finding_verdict")).isLessThan(WorkspaceDataCommands.TABLES.indexOf("workspace_listing"));
        // a verdict is one per person and finding, and the text of a listing is nowhere in the table
        assertThat(sql).contains("CREATE UNIQUE INDEX uq_workspace_finding_verdict")
                .contains("(client_id, listing_id, input_hash, pack_id, rule_id, finding_position, account_id)");
        assertThat(Arrays.asList(sql.toLowerCase(java.util.Locale.ROOT).split("\\W+"))).doesNotContain("title", "description", "snippet", "message", "suggestion", "value");
    }

    @Test
    void theChecksOfTheTableAreTheListsOfTheJavaCode() throws IOException {
        String sql = sql();
        assertThat(valuesOf(sql, "ck_workspace_finding_verdict_verdict")).containsExactlyElementsOf(Arrays.stream(FeedbackVerdict.values()).map(Enum::name).toList());
        // V116 (ADR-127) widens the list by the packs of the template and of the designs that were taken down, and by what is drawn on a picture, no finding of an audit
        String later = Files.readString(Path.of("src/main/resources/db/migration/V116__verdict_fingerprint.sql"), StandardCharsets.UTF_8);
        List<String> packs = new ArrayList<>(FeedbackTarget.WORKSPACE_PACKS);
        packs.add(FindingFingerprints.OBJECTS_PACK);
        assertThat(valuesOf(later, "ck_workspace_finding_verdict_pack")).containsExactlyElementsOf(packs).containsAll(valuesOf(sql, "ck_workspace_finding_verdict_pack"));
        assertThat(valuesOf(sql, "ck_workspace_finding_verdict_source")).containsExactlyElementsOf(Arrays.stream(Source.values()).map(Enum::name).toList());
        assertThat(valuesOf(sql, "ck_workspace_finding_verdict_level")).containsExactlyInAnyOrderElementsOf(Arrays.stream(Level.values()).map(Level::code).toList());
        // what a verdict is about is kept as a hash, and the key an older version writes by is not touched
        assertThat(later).contains("fingerprint CHAR(64)").contains("CHECK (fingerprint ~ '^[0-9a-f]{64}$')").doesNotContain("uq_workspace_finding_verdict")
                .doesNotContain("DROP TABLE").doesNotContain("DROP COLUMN").doesNotContain("DROP INDEX").doesNotContainIgnoringCase("TRUNCATE")
                .doesNotContainIgnoringCase("DELETE FROM").doesNotContainIgnoringCase("UPDATE ");
        // the note is the one of ADR-034
        assertThat(sql).contains("char_length(note) BETWEEN 1 AND " + FindingFeedbackService.MAX_NOTE_CHARS);
    }
}
