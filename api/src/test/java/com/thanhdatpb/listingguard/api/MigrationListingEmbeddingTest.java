package com.thanhdatpb.listingguard.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * V80 (ADR-082 §3.1) on a database that is at V79 and holds a listing: the migration only adds, the listing is as it was, the new columns are empty, the listing
 * is on the list of what still needs a vector, and the vector column and its index are the ones the ADR names. It runs in a database of its own, so it needs
 * either Docker (Testcontainers) or {@code LG_TEST_JDBC_URL} of a role that may create a database (the one of {@code scripts/test-db-local.sh} may).
 */
class MigrationListingEmbeddingTest {

    private static PostgreSQLContainer container;
    private static String url;
    private static String user;
    private static String password;
    private static String scratch;
    private static String adminUrl;

    @BeforeAll
    static void database() throws SQLException {
        String external = System.getenv("LG_TEST_JDBC_URL");
        if (external != null && !external.isBlank()) {
            user = System.getenv("LG_TEST_JDBC_USER");
            password = System.getenv("LG_TEST_JDBC_PASSWORD");
            adminUrl = external;
            scratch = "lg_mig_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
            try (Connection connection = DriverManager.getConnection(adminUrl, user, password); Statement statement = connection.createStatement()) {
                statement.execute("CREATE DATABASE " + scratch);
            } catch (SQLException e) {
                assumeTrue(false, "the role of LG_TEST_JDBC_URL may not create a database: " + e.getMessage());
            }
            url = external.substring(0, external.lastIndexOf('/') + 1) + scratch;
        } else {
            container = new PostgreSQLContainer(DockerImageName.parse("pgvector/pgvector:pg16").asCompatibleSubstituteFor("postgres"));
            container.start();
            url = container.getJdbcUrl();
            user = container.getUsername();
            password = container.getPassword();
        }
    }

    @AfterAll
    static void drop() throws SQLException {
        if (container != null) {
            container.stop();
        } else if (scratch != null) {
            try (Connection connection = DriverManager.getConnection(adminUrl, user, password); Statement statement = connection.createStatement()) {
                statement.execute("DROP DATABASE IF EXISTS " + scratch + " WITH (FORCE)");
            }
        }
    }

    private static Flyway flyway(String target) {
        return Flyway.configure().dataSource(url, user, password).locations("classpath:db/migration").target(target)
                .configuration(Map.of("flyway.postgresql.transactional.lock", "false")).load();
    }

    private static String one(Statement statement, String sql) throws SQLException {
        try (ResultSet rows = statement.executeQuery(sql)) {
            return rows.next() ? rows.getString(1) : null;
        }
    }

    @Test
    void aDatabaseAtV79GetsTheColumnsTheIndexesAndKeepsItsListings() throws Exception {
        flyway("79").migrate();
        UUID client = UUID.randomUUID();
        UUID shop = UUID.randomUUID();
        UUID template = UUID.randomUUID();
        UUID listing = UUID.randomUUID();
        try (Connection connection = DriverManager.getConnection(url, user, password); Statement statement = connection.createStatement()) {
            assertThat(one(statement, "SELECT max(version::int)::text FROM flyway_schema_history WHERE success")).isEqualTo("79");
            statement.executeUpdate("INSERT INTO client (id, name) VALUES ('" + client + "', 'before-v80')");
            statement.executeUpdate("INSERT INTO workspace_account (id, client_id, marketplace, name, default_export_format) VALUES ('" + shop + "', '" + client
                    + "', 'ETSY', 'Shop', 'XLSM')");
            statement.executeUpdate("INSERT INTO workspace_template (id, client_id, account_id, kind, version, source_format, field_row, first_data_row, header_rows, columns, mapping, "
                    + "header_hash) VALUES ('" + template + "', '" + client + "', '" + shop + "', 'ETSY_FIELDS', 1, 'BUILTIN', 1, 2, '[]', '[]', '{}', repeat('7', 64))");
            statement.executeUpdate("INSERT INTO workspace_listing (id, client_id, account_id, template_id, sku, role, title, data, fields, content_hash, status, source) VALUES ('"
                    + listing + "', '" + client + "', '" + shop + "', '" + template + "', 'OLD-1', 'STANDALONE', 'A title from before', '{}', '{\"title\":\"A title from before\"}', "
                    + "repeat('c', 64), 'DRAFT', 'IMPORT')");

            flyway("80").migrate();

            assertThat(one(statement, "SELECT max(version::int)::text FROM flyway_schema_history WHERE success")).isEqualTo("80");
            assertThat(one(statement, "SELECT format_type(atttypid, atttypmod) FROM pg_attribute WHERE attrelid = 'workspace_listing'::regclass AND attname = 'content_embedding'"))
                    .isEqualTo("vector(384)");
            for (String column : new String[]{"embedding_model", "embedding_input_hash", "embedding_source_hash", "embedded_at"}) {
                assertThat(one(statement, "SELECT is_nullable FROM information_schema.columns WHERE table_name = 'workspace_listing' AND column_name = '" + column + "'"))
                        .as(column).isEqualTo("YES");
            }
            // the listing is as it was, with nothing in the new columns, and it is on the list of what the job has to do
            assertThat(one(statement, "SELECT title || '|' || version FROM workspace_listing WHERE id = '" + listing + "'")).isEqualTo("A title from before|0");
            assertThat(one(statement, "SELECT count(*) FROM workspace_listing WHERE id = '" + listing + "' AND content_embedding IS NULL AND embedding_model IS NULL "
                    + "AND embedding_input_hash IS NULL AND embedding_source_hash IS NULL AND embedded_at IS NULL")).isEqualTo("1");
            assertThat(one(statement, "SELECT count(*) FROM workspace_listing WHERE deleted_at IS NULL AND embedding_source_hash IS DISTINCT FROM content_hash")).isEqualTo("1");

            String hnsw = one(statement, "SELECT indexdef FROM pg_indexes WHERE indexname = 'ix_workspace_listing_embedding'");
            assertThat(hnsw).contains("USING hnsw", "content_embedding vector_cosine_ops", "deleted_at IS NULL", "content_embedding IS NOT NULL");
            assertThat(one(statement, "SELECT indexdef FROM pg_indexes WHERE indexname = 'ix_workspace_listing_embedding_stale'")).contains("embedding_source_hash IS DISTINCT FROM content_hash");

            // 384 numbers are a vector, 383 are not
            String full = "[" + String.join(",", java.util.Collections.nCopies(384, "0.5")) + "]";
            statement.executeUpdate("UPDATE workspace_listing SET content_embedding = '" + full + "'::vector, embedding_source_hash = content_hash WHERE id = '" + listing + "'");
            assertThat(one(statement, "SELECT count(*) FROM workspace_listing WHERE deleted_at IS NULL AND embedding_source_hash IS DISTINCT FROM content_hash")).isEqualTo("0");
            String short383 = "[" + String.join(",", java.util.Collections.nCopies(383, "0.5")) + "]";
            assertThatThrownBy(() -> statement.executeUpdate("UPDATE workspace_listing SET content_embedding = '" + short383 + "'::vector WHERE id = '" + listing + "'"))
                    .isInstanceOf(SQLException.class).hasMessageContaining("dimensions");
        }
    }

    @Test
    void theMigrationsAreNumberedWithoutAClashAndV80IsThere() throws Exception {
        try (var files = java.nio.file.Files.list(java.nio.file.Path.of("src", "main", "resources", "db", "migration"))) {
            var versions = files.map(path -> path.getFileName().toString()).filter(name -> name.matches("V\\d+__.*\\.sql")).map(name -> Integer.parseInt(name.substring(1, name.indexOf("__"))))
                    .sorted().toList();
            assertThat(versions).doesNotHaveDuplicates();
            assertThat(versions).as("Flyway does not run outOfOrder: a new migration takes the largest number + 1").contains(79, 80).last(org.assertj.core.api.InstanceOfAssertFactories.INTEGER).isGreaterThanOrEqualTo(80);
        }
    }
}
