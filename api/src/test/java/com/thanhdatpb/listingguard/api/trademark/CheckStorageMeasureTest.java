package com.thanhdatpb.listingguard.api.trademark;

import static org.assertj.core.api.Assertions.assertThat;

import com.thanhdatpb.listingguard.api.TestcontainersConfig;
import com.thanhdatpb.listingguard.api.trademark.watchlist.WatchlistService;
import com.thanhdatpb.listingguard.trademark.AdjustmentReason;
import com.thanhdatpb.listingguard.trademark.Completeness;
import com.thanhdatpb.listingguard.trademark.Evidence;
import com.thanhdatpb.listingguard.trademark.MatchType;
import com.thanhdatpb.listingguard.trademark.RiskAdjustment;
import com.thanhdatpb.listingguard.trademark.RiskLevel;
import com.thanhdatpb.listingguard.trademark.TrademarkFinding;
import com.thanhdatpb.listingguard.trademark.TrademarkResult;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Storage only. Run on a fresh test container with -Dmeasure.checks=true. */
@SpringBootTest
@Import(TestcontainersConfig.class)
@EnabledIfSystemProperty(named = "measure.checks", matches = "true")
class CheckStorageMeasureTest {
    @Autowired PostgreSQLContainer postgres;
    @Autowired JdbcTemplate jdbc;
    @Autowired TransactionTemplate transactions;
    @Autowired TrademarkCheckStore store;

    @Test
    void fiveThousandInventedResults() throws Exception {
        UUID client = UUID.randomUUID();
        for (String schema : List.of("full_checks", "app_checks")) {
            boolean compact = schema.equals("app_checks");
            jdbc.execute("CREATE SCHEMA " + schema);
            for (String table : List.of("trademark_check", "trademark_check_finding")) {
                jdbc.execute("CREATE TABLE " + schema + "." + table + " (LIKE public." + table + " INCLUDING ALL)");
            }
            long start = System.nanoTime();
            for (int batch = 0; batch < 50; batch++) {
                int first = batch * 100;
                transactions.executeWithoutResult(tx -> {
                    jdbc.execute("SET LOCAL search_path TO " + schema);
                    for (int i = first; i < first + 100; i++) {
                        String hash = "%064x".formatted(i);
                        var identity = new TrademarkCheckStore.Identity(client, "ETSY", "trademark-risk", hash, 1L, "a".repeat(64));
                        store.insert(identity, 1L, result(hash), null, WatchlistService.Active.NONE, null, compact ? AppEvidence.bulk() : null, 10);
                    }
                });
            }
            double seconds = (System.nanoTime() - start) / 1e9;
            long rows = jdbc.queryForObject("SELECT count(*) FROM " + schema + ".trademark_check_finding", Long.class);
            assertThat(rows).isEqualTo(5000L * (compact ? 12 : 48));
            long bytes = jdbc.queryForObject("SELECT pg_total_relation_size('" + schema + ".trademark_check') + "
                    + "pg_total_relation_size('" + schema + ".trademark_check_finding')", Long.class);
            long dumpStart = System.nanoTime();
            var dump = postgres.execInContainer("pg_dump", "-U", postgres.getUsername(), "-Fc", "-n", schema, "-f", "/tmp/" + schema, postgres.getDatabaseName());
            double dumpSeconds = (System.nanoTime() - dumpStart) / 1e9;
            assertThat(dump.getExitCode()).isZero();
            String size = postgres.execInContainer("stat", "-c", "%s", "/tmp/" + schema).getStdout().strip();
            System.out.printf("CHECK_STORAGE %s rows=%d bytes=%d seconds=%.2f dumpBytes=%s dumpSeconds=%.2f%n", schema, rows, bytes, seconds, size, dumpSeconds);
        }
    }

    private static TrademarkResult result(String hash) {
        List<TrademarkFinding> findings = new ArrayList<>();
        for (int i = 0; i < 48; i++) {
            String word = "Invented" + i;
            RiskLevel risk = i == 0 ? RiskLevel.HIGH : i == 47 ? RiskLevel.MEDIUM : RiskLevel.LOW;
            List<RiskAdjustment> adjustments = risk == RiskLevel.LOW ? List.of(new RiskAdjustment(AdjustmentReason.ORDINARY_WORD,
                    RiskLevel.HIGH, RiskLevel.LOW, word + " is an ordinary word in a description.")) : List.of();
            Evidence evidence = new Evidence("description", i * 12, i * 12 + word.length(), word, word.toLowerCase(java.util.Locale.ROOT), word,
                    MatchType.EXACT, 1.0, "invented", "catalog_exact", false, List.of(), List.of("demo:" + i), adjustments, List.of());
            findings.add(new TrademarkFinding("catalog_exact", risk, "Reference mark in the description " + word,
                    "Check the meaning of " + word + " in the product description.", evidence));
        }
        return new TrademarkResult(hash, "invented", "invented", RiskLevel.HIGH, Completeness.COMPLETE, findings, List.of(), "Synthetic results");
    }
}
