package com.thanhdatpb.listingguard.api.trademark;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.thanhdatpb.listingguard.api.TestcontainersConfig;
import com.thanhdatpb.listingguard.trademark.CanonicalInput;
import com.thanhdatpb.listingguard.trademark.Completeness;
import com.thanhdatpb.listingguard.trademark.RiskLevel;
import com.thanhdatpb.listingguard.trademark.TrademarkCheckInput;
import com.thanhdatpb.listingguard.trademark.TrademarkResult;
import com.thanhdatpb.listingguard.trademark.TrademarkScanner;
import com.thanhdatpb.listingguard.trademark.catalog.CatalogMark;
import com.thanhdatpb.listingguard.trademark.catalog.TrademarkCatalog;
import com.thanhdatpb.listingguard.trademark.config.TrademarkRuleset;
import com.thanhdatpb.listingguard.trademark.config.TrademarkRulesetLoader;
import com.thanhdatpb.listingguard.trademark.normalize.TextNormalizer;
import com.thanhdatpb.listingguard.trademark.rules.ScanContext;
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

    @Test
    void largeIndexedLookupPreservesMapContentsDuplicatesUnicodeAndOrder() {
        var fixture = snapshot(AuditCatalogFixtures.registered("Velmâr", "TMB-UNICODE") + "\n"
                + AuditCatalogFixtures.registered("Luvex", "TMB-OTHER") + "\n");
        var keys = IntStream.range(0, 2200).mapToObj(i -> "absent " + i)
                .collect(Collectors.toCollection(ArrayList::new));
        keys.addAll(List.of("velmar", "luvex", "velmar", "Luvex", "velmâr", "a\"b", "a\\b"));
        var original = fixture.catalog().findExactUsingArray(keys);
        var indexed = fixture.catalog().findExact(keys);
        assertThat(indexed).isEqualTo(original);
        assertThat(indexed.keySet()).containsExactly("luvex", "velmar");
    }

    @Test
    @EnabledIfSystemProperty(named = "tm.qa02.performance", matches = "true")
    void comparesBothExactPlansOnTheSame12nSnapshot() throws Exception {
        var fixture = fixture(4_000);
        var nearLimit = description(IntStream.range(0, 5_360)
                .mapToObj(i -> "v".repeat(44) + i + " ").collect(Collectors.joining()) + MARK);
        var work = List.of(
                new Work("near-body-limit", List.of(nearLimit), false),
                new Work("long-exact-heavy", List.of(description((MARK + " Luvex ").repeat(200))), false),
                new Work("etsy", List.of(new TrademarkCheckInput("Handmade bowl", List.of("ceramic", "housewarming"),
                        "A blue keepsake for the kitchen", null, null, null)), false));
        var samples = new ArrayList<Map<String, Object>>();
        for (var scenario : work) {
            var baseline = new ArrayList<Run>();
            var candidate = new ArrayList<Run>();
            for (int i = -5; i < 20; i++) {
                var first = scan(NEXT, fixture, scenario.inputs(), scenario.printed(), i % 2 == 0);
                var second = scan(NEXT, fixture, scenario.inputs(), scenario.printed(), i % 2 != 0);
                var a = i % 2 == 0 ? first : second;
                var b = i % 2 == 0 ? second : first;
                assertThat(b.results()).isEqualTo(a.results());
                assertThat(b.catalog().exact).isEqualTo(a.catalog().exact);
                assertThat(b.catalog().fuzzy).isEqualTo(a.catalog().fuzzy);
                assertThat(b.catalog().fuzzyQueries).isEqualTo(a.catalog().fuzzyQueries);
                if (i >= 0) {
                    baseline.add(a);
                    candidate.add(b);
                }
            }
            samples.add(Map.of("name", scenario.name(), "array", summary(baseline), "dispatch", summary(candidate)));
        }
        List<Map<String, Object>> steps = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            long start = System.nanoTime();
            var canonical = CanonicalInput.of(nearLimit);
            long canonicalNanos = System.nanoTime() - start;
            start = System.nanoTime();
            var context = ScanContext.create(NEXT, fixture.catalog(), new TextNormalizer(NEXT.normalization()), canonical);
            long tokens = System.nanoTime() - start;
            start = System.nanoTime();
            var exact = context.lookupForms(false).toList();
            long exactNanos = System.nanoTime() - start;
            start = System.nanoTime();
            int unique = new java.util.LinkedHashSet<>(exact).size();
            long dedup = System.nanoTime() - start;
            start = System.nanoTime();
            int fuzzy = context.lookupForms(true).toList().size();
            steps.add(Map.of("canonicalNanos", canonicalNanos, "tokenizationNanos", tokens, "exactGenerationNanos", exactNanos,
                    "exactDedupNanos", dedup, "fuzzyGenerationNanos", System.nanoTime() - start, "exactKeys", unique, "fuzzyForms", fuzzy));
        }
        new ObjectMapper().writerWithDefaultPrettyPrinter().writeValue(Path.of("target/tm-qa02-exact.json").toFile(),
                Map.of("server", jdbc.queryForObject("SHOW server_version", String.class), "java", System.getProperty("java.version"),
                        "catalogVersion", fixture.catalog().version(), "samplesPerPlan", 20, "workloads", samples, "independentStages", steps));
    }

    private static TrademarkCheckInput description(String text) {
        return new TrademarkCheckInput(null, List.of(), text, null, null, null);
    }

    private record Work(String name, List<TrademarkCheckInput> inputs, boolean printed) {}

    private record Run(MeasuredCatalog catalog, List<TrademarkResult> results, long scanNanos, long allocatedBytes) {}

    private static Run scan(TrademarkRuleset ruleset, Snapshot fixture, List<TrademarkCheckInput> inputs, boolean printed) {
        return scan(ruleset, fixture, inputs, printed, false);
    }

    private static Run scan(TrademarkRuleset ruleset, Snapshot fixture, List<TrademarkCheckInput> inputs, boolean printed,
                            boolean forceArray) {
        var catalog = new MeasuredCatalog(fixture.catalog(), forceArray);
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
        var measures = new java.util.LinkedHashMap<String, Object>();
        measures.put("exactKeys", first.exact.size());
        measures.put("fuzzyKeys", first.fuzzy.size());
        measures.put("exactSql", first.exactQueries);
        measures.put("fuzzySql", first.fuzzyQueries);
        measures.put("exactP50Ms", percentile(runs.stream().map(r -> r.catalog().exactNanos).sorted().toList(), 0.5) / 1e6);
        measures.put("exactP95Ms", percentile(runs.stream().map(r -> r.catalog().exactNanos).sorted().toList(), 0.95) / 1e6);
        measures.put("fuzzyP50Ms", percentile(runs.stream().map(r -> r.catalog().fuzzyNanos).sorted().toList(), 0.5) / 1e6);
        measures.put("fuzzyP95Ms", percentile(runs.stream().map(r -> r.catalog().fuzzyNanos).sorted().toList(), 0.95) / 1e6);
        measures.put("scanP50Ms", percentile(runs.stream().map(Run::scanNanos).sorted().toList(), 0.5) / 1e6);
        measures.put("scanP95Ms", percentile(runs.stream().map(Run::scanNanos).sorted().toList(), 0.95) / 1e6);
        measures.put("allocationP50Bytes", percentile(runs.stream().map(Run::allocatedBytes).sorted().toList(), 0.5));
        return measures;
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
        private long fuzzyNanos;
        private final boolean forceArray;

        private MeasuredCatalog(PostgresTrademarkCatalog delegate, boolean forceArray) {
            this.delegate = delegate;
            this.forceArray = forceArray;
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
            var result = forceArray ? delegate.findExactUsingArray(forms) : delegate.findExact(forms);
            exactNanos += System.nanoTime() - start;
            return result;
        }

        @Override
        public Map<String, List<CatalogMark>> fuzzyCandidates(Collection<String> forms, double candidateThreshold) {
            fuzzy.addAll(forms);
            threshold = candidateThreshold;
            fuzzyQueries += forms.isEmpty() ? 0 : 2;
            long start = System.nanoTime();
            var result = delegate.fuzzyCandidates(forms, candidateThreshold);
            fuzzyNanos += System.nanoTime() - start;
            return result;
        }
    }
}
