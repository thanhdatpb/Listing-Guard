package com.thanhdatpb.listingguard.trademark.evalreal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.thanhdatpb.listingguard.trademark.TestRulesets;
import com.thanhdatpb.listingguard.trademark.normalize.TextNormalizer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/** {@link RealCatalogEval} against PostgreSQL 16 with synthetic catalog rows. Needs Docker. */
@Testcontainers
class RealCatalogEvalTest {

    private static final String READER = "lg_eval";
    private static final String READER_PASSWORD = "synthetic-reader";
    /** Invented marks that occur in no golden listing: if one shows up in the report, a row leaked. */
    private static final List<String> MARKS = List.of("Qzorvexa", "Kestrelune Maison", "Vrindolox", "Plimquatch Works");

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(
            DockerImageName.parse("pgvector/pgvector:pg16").asCompatibleSubstituteFor("postgres"));

    @BeforeAll
    static void createSyntheticCatalog() throws Exception {
        TextNormalizer normalizer = new TextNormalizer(TestRulesets.shipped().normalization());
        try (Connection connection = owner(); Statement statement = connection.createStatement()) {
            statement.execute("CREATE EXTENSION IF NOT EXISTS pg_trgm");
            statement.execute("CREATE TABLE trademark_catalog_version (id BIGINT PRIMARY KEY, version TEXT NOT NULL)");
            statement.execute("""
                    CREATE TABLE trademark_entry (
                        id BIGSERIAL PRIMARY KEY, catalog_version_id BIGINT NOT NULL, normalized TEXT NOT NULL,
                        display TEXT NOT NULL, nice_classes SMALLINT[] NOT NULL, status VARCHAR(16) NOT NULL,
                        common_word BOOLEAN NOT NULL DEFAULT FALSE, source_ids TEXT[] NOT NULL, distinctiveness JSONB,
                        drawing_code SMALLINT, register VARCHAR(16))""");
            statement.execute("INSERT INTO trademark_catalog_version VALUES (1, 'synthetic-v1'), (2, 'synthetic-empty')");
            try (PreparedStatement insert = connection.prepareStatement("INSERT INTO trademark_entry "
                    + "(catalog_version_id, normalized, display, nice_classes, status, source_ids) "
                    + "VALUES (1, ?, ?, '{25}', 'REGISTERED', '{synthetic}')")) {
                for (String mark : MARKS) {
                    insert.setString(1, normalizer.normalizeMark(mark));
                    insert.setString(2, mark);
                    insert.executeUpdate();
                }
            }
            statement.execute("CREATE ROLE " + READER + " LOGIN PASSWORD '" + READER_PASSWORD + "'");
            statement.execute("GRANT USAGE ON SCHEMA public TO " + READER);
            statement.execute("GRANT SELECT ON trademark_catalog_version, trademark_entry TO " + READER);
            statement.execute("ALTER ROLE " + READER + " SET default_transaction_read_only = on");
        }
    }

    @Test
    void writesDeterministicAggregateTablesAndNoCatalogRows(@TempDir Path dir) throws Exception {
        Path report = dir.resolve("report.md");

        RealCatalogEval.run(env("synthetic-v1"), report);

        String text = Files.readString(report, StandardCharsets.UTF_8);
        assertThat(text).contains("`synthetic-v1` (4 entries)", "| case_type | golden n | Fix now recall old | Step5 |",
                "| famous_mark_direct |", "| lookalike_spelling |", "| **all** |");
        assertThat(text).contains("/191 (", "REAL_CATALOG_AGGREGATE", "datasetSha256", "confusion",
                        "byProductType", "fixNowPrecision", "fixNowPredictedAsOk", "sha256", "maxEntries",
                        "384af6d4ed4d554c3a32a3dee9769545eb166792f73e7cc31d81a524ee52bf50")
                .doesNotContain(READER_PASSWORD, POSTGRES.getJdbcUrl());
        for (String mark : MARKS) {
            assertThat(text.toLowerCase()).doesNotContain(mark.toLowerCase());
        }
        assertThat(text).contains("parallelTrials", "changedDecisions", "| H1 |", "| H2 |", "| H3 |");
        RealCatalogEval.run(env("synthetic-v1"), report);
        assertThat(Files.readString(report, StandardCharsets.UTF_8)).isEqualTo(text);
        try (var files = Files.list(dir)) {
            assertThat(files).containsExactly(report);
        }
    }

    @Test
    void leavesTheCatalogUnchanged(@TempDir Path dir) throws Exception {
        RealCatalogEval.run(env("synthetic-v1"), dir.resolve("report.md"));

        try (Connection connection = owner(); Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery("SELECT count(*) FROM trademark_entry")) {
            rs.next();
            assertThat(rs.getInt(1)).isEqualTo(MARKS.size());
        }
    }

    @Test
    void refusesAUserThatCanWrite(@TempDir Path dir) {
        Map<String, String> env = Map.of("LG_EVAL_DB_URL", POSTGRES.getJdbcUrl(),
                "LG_EVAL_DB_USER", POSTGRES.getUsername(), "LG_EVAL_DB_PASSWORD", POSTGRES.getPassword());

        assertThatThrownBy(() -> RealCatalogEval.run(env, dir.resolve("report.md")))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("read-only user");
        assertThat(dir).isEmptyDirectory();
    }

    @Test
    void anUnknownCatalogVersionStopsTheRun(@TempDir Path dir) {
        assertThatThrownBy(() -> RealCatalogEval.run(env("no-such-version"), dir.resolve("report.md")))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("does not exist");
    }

    @Test
    void anEmptyCatalogVersionStopsTheRun(@TempDir Path dir) {
        assertThatThrownBy(() -> RealCatalogEval.run(env("synthetic-empty"), dir.resolve("report.md")))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("no entries");
    }

    @Test
    void catalogVersionMustBeExplicit(@TempDir Path dir) {
        Map<String, String> env = Map.of("LG_EVAL_DB_URL", POSTGRES.getJdbcUrl(), "LG_EVAL_DB_USER", READER,
                "LG_EVAL_DB_PASSWORD", READER_PASSWORD);

        assertThatThrownBy(() -> RealCatalogEval.run(env, dir.resolve("report.md")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("LG_EVAL_CATALOG_VERSION");
        assertThat(dir).isEmptyDirectory();
    }

    @Test
    void refusesCatalogsAboveTheConfiguredEntryBound(@TempDir Path dir) {
        Map<String, String> env = new java.util.HashMap<>(env("synthetic-v1"));
        env.put("LG_EVAL_MAX_ENTRIES", "3");

        assertThatThrownBy(() -> RealCatalogEval.run(env, dir.resolve("report.md")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("above LG_EVAL_MAX_ENTRIES=3");
        assertThat(dir).isEmptyDirectory();
    }

    private static Map<String, String> env(String version) {
        return Map.of("LG_EVAL_DB_URL", POSTGRES.getJdbcUrl(), "LG_EVAL_DB_USER", READER,
                "LG_EVAL_DB_PASSWORD", READER_PASSWORD, "LG_EVAL_CATALOG_VERSION", version);
    }

    private static Connection owner() throws Exception {
        return DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
    }
}
