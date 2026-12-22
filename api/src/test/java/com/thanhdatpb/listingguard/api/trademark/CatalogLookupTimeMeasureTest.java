package com.thanhdatpb.listingguard.api.trademark;

import static org.assertj.core.api.Assertions.assertThat;

import com.thanhdatpb.listingguard.trademark.TrademarkCheckInput;
import com.thanhdatpb.listingguard.trademark.TrademarkFinding;
import com.thanhdatpb.listingguard.trademark.TrademarkScanner;
import com.thanhdatpb.listingguard.trademark.catalog.CatalogMark;
import com.thanhdatpb.listingguard.trademark.catalog.TrademarkCatalog;
import com.thanhdatpb.listingguard.trademark.config.TrademarkRulesetLoader;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.postgresql.PGConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * How long the exact lookup of a 2,000-word description takes on a table of a million invented marks, with grams of up to three words (2026-12c) and of up to
 * eight (2026-12e, ADR-114). The table has the columns and the indexes of V15; the marks have one to eight invented words.
 *
 * <p>Off unless {@code -Dtrademark.lookup.measure=true}. {@code -Dtrademark.lookup.measure.marks} (1000000). The result is written to
 * {@code target/trademark-lookup-measure.md}.
 */
@EnabledIfSystemProperty(named = "trademark.lookup.measure", matches = "true")
class CatalogLookupTimeMeasureTest {

    private static final int MARKS = Integer.getInteger("trademark.lookup.measure.marks", 1_000_000);
    private static final int RUNS = 40;
    private static final String CONSONANTS = "bdfgklmnprstvz";
    private static final String VOWELS = "aeiou";
    private static final String[] ORDINARY = {"soft", "cozy", "gift", "mug", "ceramic", "hoodie", "print", "vintage", "custom", "funny", "cat", "dog", "garden",
            "tea", "coffee", "plant", "poster", "sticker", "tote", "bag", "candle", "linen", "wool", "sunset", "forest", "river", "for", "the", "and", "with", "your"};

    private static String invented(Random random) {
        StringBuilder word = new StringBuilder();
        for (int i = 2 + random.nextInt(3); i > 0; i--) {
            word.append(CONSONANTS.charAt(random.nextInt(CONSONANTS.length()))).append(VOWELS.charAt(random.nextInt(VOWELS.length())));
        }
        return word.toString();
    }

    /** One to eight words, most marks one to three, as registers are. */
    private static String mark(Random random) {
        int words = random.nextInt(10) < 8 ? 1 + random.nextInt(3) : 4 + random.nextInt(5);
        List<String> parts = new ArrayList<>();
        for (int i = 0; i < words; i++) {
            parts.add(random.nextInt(4) == 0 ? ORDINARY[random.nextInt(ORDINARY.length)] : invented(random));
        }
        return String.join(" ", parts);
    }

    private static long percentile(long[] sorted, int percent) {
        return sorted[Math.min(sorted.length - 1, sorted.length * percent / 100)];
    }

    /** Counts what is asked and answers no fuzzy question: only the exact lookup is measured. */
    private static final class ExactOnly implements TrademarkCatalog {
        private final TrademarkCatalog catalog;
        private int asked;
        private long nanos;

        ExactOnly(TrademarkCatalog catalog) {
            this.catalog = catalog;
        }

        @Override
        public String version() {
            return catalog.version();
        }

        @Override
        public Map<String, CatalogMark> findExact(Collection<String> forms) {
            asked = forms.size();
            long start = System.nanoTime();
            Map<String, CatalogMark> found = catalog.findExact(forms);
            nanos = System.nanoTime() - start;
            return found;
        }

        @Override
        public Map<String, List<CatalogMark>> fuzzyCandidates(Collection<String> forms, double threshold) {
            return Map.of();
        }
    }

    @Test
    void measure() throws Exception {
        try (PostgreSQLContainer postgres = new PostgreSQLContainer(DockerImageName.parse("pgvector/pgvector:pg16").asCompatibleSubstituteFor("postgres"))) {
            postgres.start();
            DriverManagerDataSource source = new DriverManagerDataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
            Set<String> marks = new LinkedHashSet<>();
            Random random = new Random(20261222);
            while (marks.size() < MARKS) {
                marks.add(mark(random));
            }
            try (Connection connection = source.getConnection()) {
                connection.createStatement().execute("CREATE TABLE trademark_entry (id BIGSERIAL PRIMARY KEY, catalog_version_id BIGINT NOT NULL, "
                        + "normalized TEXT NOT NULL, display TEXT NOT NULL, nice_classes SMALLINT[] NOT NULL DEFAULT '{25}', status VARCHAR(16) NOT NULL DEFAULT "
                        + "'REGISTERED', common_word BOOLEAN NOT NULL DEFAULT FALSE, source_ids TEXT[] NOT NULL DEFAULT '{invented}', distinctiveness JSONB, "
                        + "drawing_code SMALLINT, register VARCHAR(16), CONSTRAINT uq_trademark_entry UNIQUE (catalog_version_id, normalized))");
                StringBuilder rows = new StringBuilder(MARKS * 40);
                marks.forEach(mark -> rows.append("1\t").append(mark).append('\t').append(mark).append('\n'));
                connection.unwrap(PGConnection.class).getCopyAPI().copyIn("COPY trademark_entry (catalog_version_id, normalized, display) FROM STDIN",
                        new StringReader(rows.toString()));
                connection.createStatement().execute("ANALYZE trademark_entry");
            }
            List<String> long4 = marks.stream().filter(mark -> mark.split(" ").length > 3).limit(20).toList();
            StringBuilder text = new StringBuilder();
            int words = 0;
            for (int i = 0; words < 2_000; i++) {
                // one of the long marks now and then, between ordinary and invented words
                String next = i % 90 == 45 && i / 90 < long4.size() ? long4.get(i / 90) : random.nextInt(3) == 0 ? invented(random) : ORDINARY[random.nextInt(ORDINARY.length)];
                text.append(next).append(' ');
                words += next.split(" ").length;
            }
            TrademarkCheckInput input = new TrademarkCheckInput(null, List.of(), text.toString(), null, null, null);

            StringBuilder report = new StringBuilder("| Ruleset | Marks | Words | Forms asked | Exact lookup p50 | p95 | Whole scan without fuzzy p50 | Marks of 4+ words found |\n"
                    + "| --- | --- | --- | --- | --- | --- | --- | --- |\n");
            try (Connection connection = source.getConnection()) {
                JdbcTemplate jdbc = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
                TransactionTemplate transactions = new TransactionTemplate(new JdbcTransactionManager(jdbc.getDataSource()));
                for (String ruleset : List.of("trademark-risk-2026-12c", "trademark-risk-2026-12e")) {
                    ExactOnly catalog = new ExactOnly(new PostgresTrademarkCatalog(jdbc, transactions, 1, "invented"));
                    TrademarkScanner scanner = new TrademarkScanner(TrademarkRulesetLoader.loadClasspath("rulesets/" + ruleset + ".yaml"), catalog);
                    long[] lookup = new long[RUNS];
                    long[] scan = new long[RUNS];
                    List<TrademarkFinding> findings = List.of();
                    for (int run = -10; run < RUNS; run++) {
                        long start = System.nanoTime();
                        findings = scanner.scan(input).findings();
                        if (run >= 0) {
                            scan[run] = System.nanoTime() - start;
                            lookup[run] = catalog.nanos;
                        }
                    }
                    Arrays.sort(lookup);
                    Arrays.sort(scan);
                    long found = findings.stream().filter(f -> f.evidence().matchedMark().split(" ").length > 3).count();
                    report.append(String.format(Locale.ROOT, "| %s | %d | %d | %d | %.1f ms | %.1f ms | %.1f ms | %d |%n", ruleset, MARKS, words, catalog.asked,
                            percentile(lookup, 50) / 1e6, percentile(lookup, 95) / 1e6, percentile(scan, 50) / 1e6, found));
                    if (ruleset.endsWith("12e")) {
                        assertThat(found).as("the long marks of the text are found").isGreaterThanOrEqualTo(long4.size());
                    } else {
                        assertThat(found).isZero();
                    }
                }
            }
            System.out.println(report);
            Files.createDirectories(Path.of("target"));
            Files.writeString(Path.of("target/trademark-lookup-measure.md"), report.toString(), StandardCharsets.UTF_8);
        }
    }
}
