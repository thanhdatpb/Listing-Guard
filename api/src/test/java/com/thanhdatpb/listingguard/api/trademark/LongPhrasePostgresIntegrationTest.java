package com.thanhdatpb.listingguard.api.trademark;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.thanhdatpb.listingguard.api.TestcontainersConfig;
import com.thanhdatpb.listingguard.trademark.Completeness;
import com.thanhdatpb.listingguard.trademark.RiskLevel;
import com.thanhdatpb.listingguard.trademark.TrademarkCheckInput;
import com.thanhdatpb.listingguard.trademark.TrademarkResult;
import com.thanhdatpb.listingguard.trademark.TrademarkScanner;
import com.thanhdatpb.listingguard.trademark.catalog.CatalogMark;
import com.thanhdatpb.listingguard.trademark.catalog.TrademarkCatalog;
import com.thanhdatpb.listingguard.trademark.config.TrademarkRuleset;
import com.thanhdatpb.listingguard.trademark.config.TrademarkRulesetLoader;
import com.thanhdatpb.listingguard.trademark.watchlist.Watchlist;
import com.sun.management.ThreadMXBean;
import java.lang.management.ManagementFactory;
import java.nio.file.Path;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest
@Import(TestcontainersConfig.class)
class LongPhrasePostgresIntegrationTest {
    private static final String MARK = "Talven Qorvi Jexul Brena";
    private static final String KEY = "talven qorvi jexul brena";
    private static final TrademarkRuleset BASE = TrademarkRulesetLoader.loadClasspath("rulesets/trademark-risk-2026-11b.yaml");
    private static final TrademarkRuleset NEXT = TrademarkRulesetLoader.loadClasspath("rulesets/trademark-risk-2026-12n.yaml");

    @Autowired JdbcTemplate jdbc;
    @Autowired TransactionTemplate transactions;
    @Autowired TrademarkCatalogImporter importer;
    @TempDir Path directory;

    private record Snapshot(long id, PostgresTrademarkCatalog catalog) {}

    private Snapshot snapshot(String records) {
        String label = "long-exact-" + UUID.randomUUID().toString().substring(0, 8);
        var root = TrademarkFixtures.catalogsDir(directory.resolve(label), label, records, "[21, 25]", "[REGISTERED, PENDING]");
        var loaded = TrademarkFixtures.importCatalog(importer, root, label, BASE);
        var pg = new PostgresTrademarkCatalog(jdbc, transactions, loaded.catalogVersionId(), loaded.catalog().version());
        return new Snapshot(loaded.catalogVersionId(), pg);
    }

    private Snapshot fixture(int fillerRows) {
        return snapshot("""
                {"mark":"Talven Qorvi Jexul Brena","status":"REGISTERED","nice_classes":[21],"source_id":"TMOPT01A-003"}
                {"mark":"Talven Qorvi Jexul Brena","status":"PENDING","nice_classes":[25],"source_id":"TMB-DUP"}
                {"mark":"Penn State Nittany Lions","status":"REGISTERED","nice_classes":[25],"source_id":"TMB-GOLDEN-KEY"}
                {"mark":"Luvex","status":"REGISTERED","nice_classes":[25],"source_id":"TMB-FUZZY"}
                {"mark":"Zephyr Quince","status":"REGISTERED","nice_classes":[25],"source_id":"TMB-SPLIT"}
                """ + IntStream.range(0, fillerRows)
                .mapToObj(i -> AuditCatalogFixtures.registered("Varnolik " + i, "TMB-FILLER-" + i))
                .collect(Collectors.joining("\n")));
    }

    @Test
    void reproducesBothKeysWithDistinctMetadataAndSnapshotIsolation() {
        Snapshot fresh = fixture(0);
        Snapshot older = snapshot(AuditCatalogFixtures.registered("Luvex", "TMB-OLDER") + "\n");
        var marks = fresh.catalog().findExact(List.of(KEY, KEY, "missing"));
        assertThat(marks).containsOnlyKeys(KEY);
        assertThat(marks.get(KEY).sourceIds()).containsExactly("TMB-DUP", "TMOPT01A-003");
        assertThat(marks.get(KEY).niceClasses()).containsExactly(21, 25);
        assertThat(marks.get(KEY).status().name()).isEqualTo("REGISTERED");
        assertThat(marks.get(KEY).distinctiveness()).isNull();
        assertThat(marks.get(KEY).register()).isNull();
        assertThat(older.catalog().findExact(List.of(KEY))).isEmpty();

        for (String name : List.of(MARK, "Penn State Nittany Lions")) {
            var input = TrademarkCheckInput.ofTitle(name);
            var before = scan(BASE, fresh, List.of(input), false);
            var after = scan(NEXT, fresh, List.of(input), false);
            assertThat(before.results().getFirst().riskLevel()).isEqualTo(RiskLevel.LOW);
            assertThat(before.results().getFirst().findings()).isEmpty();
            assertThat(before.catalog().exact).hasSize(9);
            assertThat(after.catalog().exact).hasSize(10);
            assertThat(after.catalog().fuzzy).isEqualTo(before.catalog().fuzzy);
            assertThat(after.catalog().threshold).isEqualTo(before.catalog().threshold);
            assertThat(after.results().getFirst().findings()).singleElement().satisfies(finding -> {
                assertThat(finding.ruleId()).isEqualTo("catalog_phrase");
                assertThat(finding.risk()).isEqualTo(RiskLevel.HIGH);
                assertThat(finding.evidence().matchedMark()).isEqualTo(name);
            });
            assertThat(scan(NEXT, older, List.of(input), false).results().getFirst().findings()).isEmpty();
        }
    }

    @Test
    void fuzzyEditsAndJoinedFormsSendTheSameKeysAndReturnTheSameFindings() {
        Snapshot fixture = fixture(0);
        for (String form : List.of("Lunex", "Luvvex", "Luvx", "Luevx", "Lu vex", "ZephyrQuince", "Zephyr-Quince")) {
            var input = List.of(TrademarkCheckInput.ofTitle("gift " + form));
            var before = scan(BASE, fixture, input, false);
            var after = scan(NEXT, fixture, input, false);
            assertThat(after.catalog().fuzzy).isEqualTo(before.catalog().fuzzy);
            assertThat(after.catalog().fuzzyQueries).isEqualTo(before.catalog().fuzzyQueries);
            assertThat(after.results().getFirst().findings()).containsExactlyElementsOf(before.results().getFirst().findings());
            if (form.equals("Lunex")) {
                assertThat(after.results().getFirst().findings()).singleElement()
                        .satisfies(f -> assertThat(f.evidence().matchedMark()).isEqualTo("Luvex"));
            }
        }
    }

    @Test
    @EnabledIfSystemProperty(named = "tm.opt01b", matches = "true")
    void benchmarkSamePostgresSnapshot() throws Exception {
        Snapshot fixture = fixture(4_000);
        String large = IntStream.range(0, 5_360)
                .mapToObj(i -> "v".repeat(44) + i + " ").collect(Collectors.joining());
        var work = List.of(
                new Work("short", List.of(TrademarkCheckInput.ofTitle("Ivory gift")), false),
                new Work("amazon", List.of(new TrademarkCheckInput("Handmade garden mug", List.of(), List.of("Dishwasher safe", "Ceramic cup"),
                        "A practical keepsake with a soft finish", "Velqorin", null, "tea coffee gift", null)), false),
                new Work("long-description", List.of(description("handmade ceramic coffee cup with a comfortable handle ".repeat(200))), false),
                new Work("near-body-limit", List.of(description(large + MARK)), false),
                new Work("multi-field", List.of(new TrademarkCheckInput(MARK, List.of(MARK), List.of(MARK), MARK, MARK, null, MARK, null)), false),
                new Work("printed", List.of(description("Printed " + MARK)), true),
                new Work("multi-design", List.of(description(MARK), description("Lunex keepsake")), true),
                new Work("exact-heavy", List.of(description((MARK + " Luvex Zephyr Quince ").repeat(45))), false),
                new Work("fuzzy-heavy", List.of(description("Lunex Luvvex Luvx Luevx ZephyrQuince ".repeat(45))), false),
                new Work("common-word-heavy", List.of(description("blue cotton gift love mom best coffee cup handmade ".repeat(100))), false));
        List<Map<String, Object>> samples = new ArrayList<>();
        for (Work scenario : work) {
            var a = new ArrayList<Run>();
            var b = new ArrayList<Run>();
            for (int i = -5; i < 20; i++) {
                Run before;
                Run after;
                if (i % 2 == 0) {
                    before = scan(BASE, fixture, scenario.inputs(), scenario.printed());
                    after = scan(NEXT, fixture, scenario.inputs(), scenario.printed());
                } else {
                    after = scan(NEXT, fixture, scenario.inputs(), scenario.printed());
                    before = scan(BASE, fixture, scenario.inputs(), scenario.printed());
                }
                assertThat(after.catalog().fuzzy).isEqualTo(before.catalog().fuzzy);
                assertThat(after.catalog().fuzzyQueries).isEqualTo(before.catalog().fuzzyQueries);
                assertThat(after.catalog().exactQueries).isEqualTo(before.catalog().exactQueries);
                assertThat(after.results()).allSatisfy(result -> assertThat(result.completeness()).isEqualTo(Completeness.COMPLETE));
                if (i >= 0) {
                    a.add(before);
                    b.add(after);
                }
            }
            samples.add(Map.of("name", scenario.name(), "baseline", summary(a), "candidate", summary(b)));
        }
        List<String> plan = jdbc.query(con -> {
            var statement = con.prepareStatement("""
                    EXPLAIN (ANALYZE, BUFFERS, COSTS OFF)
                    SELECT normalized, display, nice_classes, status, common_word, source_ids, distinctiveness, drawing_code, register
                    FROM trademark_entry WHERE catalog_version_id = ? AND normalized = ANY (?) ORDER BY normalized COLLATE "C"
                    """);
            statement.setLong(1, fixture.id());
            statement.setArray(2, con.createArrayOf("text", new String[]{KEY, "absent"}));
            return statement;
        }, (ResultSet row, int index) -> row.getString(1));
        assertThat(String.join("\n", plan)).contains("Index", "normalized");
        new ObjectMapper().writerWithDefaultPrettyPrinter().writeValue(Path.of("target/tm-opt01b-postgres.json").toFile(),
                Map.of("server", jdbc.queryForObject("SHOW server_version", String.class), "java", System.getProperty("java.version"),
                        "marks", 4_004, "warmupPerTrack", 5, "samplesPerTrack", 20, "nearLimitTextBytes", large.length() + MARK.length(),
                        "catalogVersion", fixture.catalog().version(), "plan", plan, "workloads", samples));
    }

    private static TrademarkCheckInput description(String text) {
        return new TrademarkCheckInput(null, List.of(), text, null, null, null);
    }

    private record Work(String name, List<TrademarkCheckInput> inputs, boolean printed) {}

    private record Run(MeasuredCatalog catalog, List<TrademarkResult> results, long scanNanos, long allocatedBytes) {}

    private static Run scan(TrademarkRuleset ruleset, Snapshot fixture, List<TrademarkCheckInput> inputs, boolean printed) {
        var catalog = new MeasuredCatalog(fixture.catalog());
        var scanner = new TrademarkScanner(ruleset, catalog);
        var thread = (ThreadMXBean) ManagementFactory.getThreadMXBean();
        long bytes = thread.getCurrentThreadAllocatedBytes();
        long start = System.nanoTime();
        var results = inputs.stream().map(input -> printed ? scanner.scanPrinted(input, Watchlist.EMPTY) : scanner.scan(input)).toList();
        long elapsed = System.nanoTime() - start;
        return new Run(catalog, results, elapsed, bytes < 0 ? -1 : thread.getCurrentThreadAllocatedBytes() - bytes);
    }

    private static Map<String, Object> summary(List<Run> runs) {
        var first = runs.getFirst().catalog();
        return Map.of("exactKeys", first.exact.size(), "fuzzyKeys", first.fuzzy.size(), "exactSql", first.exactQueries,
                "fuzzySql", first.fuzzyQueries, "exactP50Ms", percentile(runs.stream().map(r -> r.catalog().exactNanos).sorted().toList(), 0.5) / 1e6,
                "exactP95Ms", percentile(runs.stream().map(r -> r.catalog().exactNanos).sorted().toList(), 0.95) / 1e6,
                "scanP50Ms", percentile(runs.stream().map(Run::scanNanos).sorted().toList(), 0.5) / 1e6,
                "scanP95Ms", percentile(runs.stream().map(Run::scanNanos).sorted().toList(), 0.95) / 1e6,
                "allocationP50Bytes", percentile(runs.stream().map(Run::allocatedBytes).sorted().toList(), 0.5));
    }

    private static long percentile(List<Long> sorted, double percentile) {
        return sorted.get((int) Math.ceil(percentile * sorted.size()) - 1);
    }

    private static final class MeasuredCatalog implements TrademarkCatalog {
        private final PostgresTrademarkCatalog delegate;
        private final List<String> exact = new ArrayList<>();
        private final List<String> fuzzy = new ArrayList<>();
        private int exactQueries;
        private int fuzzyQueries;
        private double threshold;
        private long exactNanos;

        private MeasuredCatalog(PostgresTrademarkCatalog delegate) {
            this.delegate = delegate;
        }

        @Override
        public String version() {
            return delegate.version();
        }

        @Override
        public Map<String, CatalogMark> findExact(Collection<String> forms) {
            assertThat(forms).doesNotHaveDuplicates();
            exact.addAll(forms);
            exactQueries += forms.isEmpty() ? 0 : 1;
            long start = System.nanoTime();
            var result = delegate.findExact(forms);
            exactNanos += System.nanoTime() - start;
            return result;
        }

        @Override
        public Map<String, List<CatalogMark>> fuzzyCandidates(Collection<String> forms, double candidateThreshold) {
            fuzzy.addAll(forms);
            threshold = candidateThreshold;
            fuzzyQueries += forms.isEmpty() ? 0 : 2;
            return delegate.fuzzyCandidates(forms, candidateThreshold);
        }
    }
}
