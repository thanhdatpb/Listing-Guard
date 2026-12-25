package com.thanhdatpb.listingguard.api.trademark;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.thanhdatpb.listingguard.api.TestcontainersConfig;
import com.thanhdatpb.listingguard.api.client.AdminCommands;
import com.thanhdatpb.listingguard.api.client.ClientProvisioning;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The word counts of a catalog version (ADR-134, V118): made at the import, or by {@code admin catalog word-counts} for a version that has none, and read by
 * the Postgres catalog. Every mark is invented.
 */
@SpringBootTest
@Import(TestcontainersConfig.class)
class CatalogWordCountsIntegrationTest {

    @Autowired
    ClientProvisioning provisioning;

    @Autowired
    CatalogAdminCommands catalog;

    @Autowired
    TrademarkCatalogImporter importer;

    @Autowired
    TrademarkRulesets rulesets;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    TransactionTemplate transactions;

    private final ByteArrayOutputStream captured = new ByteArrayOutputStream();

    private String run(String... args) {
        captured.reset();
        new AdminCommands(provisioning, catalog, new PrintStream(captured, true, StandardCharsets.UTF_8))
                .execute(new DefaultApplicationArguments(args));
        return captured.toString(StandardCharsets.UTF_8);
    }

    /** Twelve marks of several words hold "lantern", one of them twice; the one-word mark and a word of a single mark are not kept. */
    private String importMarks() {
        List<String> lines = new ArrayList<>();
        int source = 9000;
        for (String second : List.of("alpha", "bravo", "cedar", "delta", "ember", "fjord", "grove", "harbor", "inlet", "juniper", "knoll")) {
            lines.add(AuditCatalogFixtures.registered("lantern " + second, String.valueOf(source++)));
        }
        lines.add(AuditCatalogFixtures.registered("lantern lantern glow", String.valueOf(source++)));
        lines.add(AuditCatalogFixtures.registered("lantern", String.valueOf(source++)));
        lines.add(AuditCatalogFixtures.registered("zorvex meadow", String.valueOf(source)));
        return AuditCatalogFixtures.importCatalog(importer, rulesets, "words-" + UUID.randomUUID().toString().substring(0, 8),
                lines.toArray(String[]::new));
    }

    private long idOf(String version) {
        return jdbc.queryForObject("SELECT id FROM trademark_catalog_version WHERE version = ?", Long.class, version);
    }

    @Test
    void anImportCountsTheWordsOfMarksOfSeveralWords() {
        String version = importMarks();
        long id = idOf(version);

        assertThat(jdbc.queryForList("SELECT word || ':' || marks FROM trademark_catalog_word WHERE catalog_version_id = ?", String.class, id))
                .containsExactly("lantern:12");
        PostgresTrademarkCatalog stored = new PostgresTrademarkCatalog(jdbc, transactions, id, version);
        assertThat(stored.commonMarkWords(12)).contains(Set.of("lantern"));
        assertThat(stored.commonMarkWords(13)).as("counted, and no word reaches the limit").contains(Set.of());
    }

    @Test
    void theAdminCommandCountsAVersionThatHasNoCounts() {
        String version = importMarks();
        long id = idOf(version);
        // a version imported before V118 has no marker row
        jdbc.update("DELETE FROM trademark_catalog_word_count WHERE catalog_version_id = ?", id);
        PostgresTrademarkCatalog stored = new PostgresTrademarkCatalog(jdbc, transactions, id, version);
        assertThat(stored.commonMarkWords(10)).isEmpty();

        assertThat(run("catalog", "word-counts", version)).contains("Counted: " + version + " (1 words").contains("restart");
        assertThat(stored.commonMarkWords(10)).contains(Set.of("lantern"));
        assertThat(run("catalog", "word-counts", version)).contains("Already counted: " + version);
        assertThat(run("catalog", "word-counts")).contains("Already counted: " + version);
        assertThatThrownBy(() -> run("catalog", "word-counts", "no-such-version-0123456789ab"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("does not exist");
    }
}
