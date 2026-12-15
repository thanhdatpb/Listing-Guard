package com.thanhdatpb.listingguard.trademark.index;

import static org.assertj.core.api.Assertions.assertThat;

import com.thanhdatpb.listingguard.trademark.TestRulesets;
import com.thanhdatpb.listingguard.trademark.normalize.TextNormalizer;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;

/**
 * {@link JdbcIndexLoader} against a real PostgreSQL 16 with pgvector (ADR-095 Step 3): 400 synthetic
 * base marks up to import 1, then an import 2 delta with added, removed and changed marks. Needs
 * Docker (docs/testing.md lists it with the other tests that start their own container).
 */
@Testcontainers
class JdbcIndexLoaderTest {

    private static final int BASE_MARKS = 400;

    /** Three-letter syllables: every base mark is four syllables in two words, so no base token can
     * ever be "quill" and the delta texts stay unambiguous. */
    private static final String[] SYLLABLES = {
            "zor", "vex", "kel", "tra", "mon", "lis", "ora", "bel", "dun", "ric", "qua", "nim"
    };

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(
            DockerImageName.parse("pgvector/pgvector:pg16").asCompatibleSubstituteFor("postgres"));

    private static final TextNormalizer NORMALIZER =
            new TextNormalizer(TestRulesets.shipped().normalization());

    private static Connection connection;
    private static String[] baseTexts;
    private static FuzzyTrademarkIndex base;
    private static DeltaOverlay delta;

    @BeforeAll
    static void loadTheIndexFromTheDatabase() throws SQLException {
        connection = DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(),
                POSTGRES.getPassword());
        try (Statement st = connection.createStatement()) {
            st.execute("CREATE TABLE " + JdbcIndexLoader.MARK_TABLE
                    + " (record_id INT PRIMARY KEY, mark_text TEXT NOT NULL, import_id BIGINT NOT NULL)");
            st.execute("CREATE TABLE " + JdbcIndexLoader.TOMBSTONE_TABLE
                    + " (record_id INT PRIMARY KEY, import_id BIGINT NOT NULL)");
        }

        baseTexts = new String[BASE_MARKS + 1];
        for (int recordId = 1; recordId <= BASE_MARKS; recordId++) {
            baseTexts[recordId] = baseMarkText(recordId);
            insertMark(recordId, baseTexts[recordId], 1);
        }

        // import 2: two added marks, one removed mark, one changed mark (old tombstoned, new added)
        insertMark(401, "Quill Zorvex", 2);
        insertMark(402, "Quill Nimora", 2);
        insertTombstone(7, 2);
        insertTombstone(9, 2);
        insertMark(409, "Quill Bright", 2);

        base = JdbcIndexLoader.loadBase(connection, 1, NORMALIZER);
        delta = JdbcIndexLoader.loadDelta(connection, 1, NORMALIZER);
    }

    @AfterAll
    static void closeConnection() throws SQLException {
        if (connection != null) {
            connection.close();
        }
    }

    @Test
    void base_holds_every_mark_up_to_the_import_id() {
        assertThat(base.importId()).isEqualTo(1);
        assertThat(base.numRecords()).isEqualTo(BASE_MARKS);
        assertThat(base.numKeys()).isGreaterThan(BASE_MARKS);
        assertThat(base.exactLookup(baseTexts[1])).contains(1);
        assertThat(base.exactLookup(baseTexts[BASE_MARKS])).contains(BASE_MARKS);
        // marks of the later import are not in the base
        assertThat(base.exactLookup("quill zorvex")).isEmpty();
        assertThat(base.exactLookup("quill bright")).isEmpty();
    }

    @Test
    void base_text_goes_through_the_normalizer() {
        // "Quill Zorvex" was stored with capitals; the keys are the normalized tokens
        assertThat(base.numTokens()).isPositive();
        assertThat(delta.addedRecordIds("quill zorvex")).containsExactly(401);
        assertThat(delta.addedRecordIds("QUILL ZORVEX")).containsExactly(401);
    }

    @Test
    void added_marks_arrive_through_the_overlay() {
        assertThat(base.exactLookup("quill zorvex", delta)).containsExactly(401);
        assertThat(base.exactLookup("quill nimora", delta)).containsExactly(402);
        assertThat(base.exactLookup("quill", delta)).containsExactlyInAnyOrder(401, 402, 409);
    }

    @Test
    void removed_marks_are_tombstoned() {
        assertThat(base.exactLookup(baseTexts[7])).contains(7);
        assertThat(base.exactLookup(baseTexts[7], delta)).isEmpty();
        assertThat(delta.isTombstoned(7)).isTrue();
    }

    @Test
    void changed_marks_lose_the_old_text_and_gain_the_new() {
        assertThat(base.exactLookup(baseTexts[9])).contains(9);
        assertThat(base.exactLookup(baseTexts[9], delta)).isEmpty();
        assertThat(base.exactLookup("quill bright", delta)).containsExactly(409);
        assertThat(delta.isTombstoned(9)).isTrue();
        assertThat(delta.tombstoneCount()).isEqualTo(2);
    }

    @Test
    void fuzzy_lookup_sees_the_overlay_tokens() {
        int overlayTokenId = base.numTokens() + delta.addedTokens().indexOf("quill");
        assertThat(overlayTokenId).isGreaterThanOrEqualTo(base.numTokens());

        assertThat(base.fuzzyTokenLookup("quilll", delta)).contains(overlayTokenId);
        assertThat(base.tokenString(overlayTokenId, delta)).isEqualTo("quill");
        assertThat(base.postingsFor(overlayTokenId, delta)).containsExactlyInAnyOrder(401, 402, 409);
        assertThat(delta.importId()).isEqualTo(2);
    }

    @Test
    void delta_after_the_last_import_is_empty() throws SQLException {
        DeltaOverlay none = JdbcIndexLoader.loadDelta(connection, 2, NORMALIZER);
        assertThat(none.importId()).isEqualTo(2);
        assertThat(none.addedKeyCount()).isZero();
        assertThat(none.tombstoneCount()).isZero();
    }

    // helpers -----------------------------------------------------------

    private static String baseMarkText(int recordId) {
        // the first word is the record number in base 12, so every base phrase is unique
        int d0 = recordId % SYLLABLES.length;
        int d1 = (recordId / SYLLABLES.length) % SYLLABLES.length;
        int d2 = (recordId / (SYLLABLES.length * SYLLABLES.length)) % SYLLABLES.length;
        return SYLLABLES[d0] + SYLLABLES[d1] + SYLLABLES[d2]
                + " "
                + SYLLABLES[(recordId * 7) % SYLLABLES.length]
                + SYLLABLES[(recordId * 5) % SYLLABLES.length];
    }

    private static void insertMark(int recordId, String markText, long importId) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement(
                "INSERT INTO " + JdbcIndexLoader.MARK_TABLE
                        + " (record_id, mark_text, import_id) VALUES (?, ?, ?)")) {
            ps.setInt(1, recordId);
            ps.setString(2, markText);
            ps.setLong(3, importId);
            ps.executeUpdate();
        }
    }

    private static void insertTombstone(int recordId, long importId) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement(
                "INSERT INTO " + JdbcIndexLoader.TOMBSTONE_TABLE
                        + " (record_id, import_id) VALUES (?, ?)")) {
            ps.setInt(1, recordId);
            ps.setLong(2, importId);
            ps.executeUpdate();
        }
    }
}
