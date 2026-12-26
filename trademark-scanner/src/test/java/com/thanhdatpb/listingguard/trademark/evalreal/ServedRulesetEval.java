package com.thanhdatpb.listingguard.trademark.evalreal;

import com.fasterxml.jackson.databind.JsonNode;
import com.thanhdatpb.listingguard.trademark.ListingClasses;
import com.thanhdatpb.listingguard.trademark.RiskLevel;
import com.thanhdatpb.listingguard.trademark.TrademarkCheckInput;
import com.thanhdatpb.listingguard.trademark.TrademarkFinding;
import com.thanhdatpb.listingguard.trademark.TrademarkResult;
import com.thanhdatpb.listingguard.trademark.TrademarkScanner;
import com.thanhdatpb.listingguard.trademark.catalog.CachedTrademarkCatalog;
import com.thanhdatpb.listingguard.trademark.catalog.CatalogMark;
import com.thanhdatpb.listingguard.trademark.catalog.TrademarkCatalog;
import com.thanhdatpb.listingguard.trademark.config.TrademarkRuleset;
import com.thanhdatpb.listingguard.trademark.config.TrademarkRulesetLoader;
import com.thanhdatpb.listingguard.trademark.watchlist.Watchlist;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Measures the served ruleset on the labelled sets against a real trademark catalog in PostgreSQL: the levels by label, the findings of a listing, the forms
 * sent to the similar search and the time of a listing. Each row is checked as the server checks a stored listing: its fields with the Nice classes of the
 * product its title names, and the text printed on the product as printed text. With a ruleset that reads the product of a title (ADR-134) those classes are
 * the server's own, from the title, and the printed text takes them too. The unseen set of ADR-134 is checked like that with its marketplace, product type or
 * category, and is counted by marketplace and label only. The open sets are the three labelled sets; must-catch is counted on its own.
 * The lists alone, without a catalog, are compared row by row with the ruleset served before.
 *
 * <p>The output holds totals only: no mark, serial or owner of the catalog, and no record of a held-out set. The connection is read-only and the tool refuses a
 * role that can write to the catalog. How to run it: {@code scripts/measure-trademark.sh} and {@code docs/matching/real-catalog-operator-runbook.md}.
 */
public final class ServedRulesetEval {

    static final String DEFAULT_RULESET = "rulesets/trademark-risk-2026-12l.yaml";
    /** The 200 famous names must not fall below what these said (ADR-144), apart from everyday titles, which the report lists. */
    private static final List<String> NAMES_COMPARED = List.of("rulesets/trademark-risk-2026-12k.yaml", "rulesets/trademark-risk-2026-12l.yaml");
    /** The ruleset served before: the report counts the rows the lists alone say less about than it did. */
    static final String BEFORE_RULESET = "rulesets/trademark-risk-2026-12i.yaml";

    private static final List<String> OPEN = List.of("amazon-us-pod-400.v4.jsonl", "amazon-us-pod-300-precision.v4.jsonl",
            "amazon-us-pod-hard-150.v1.1.jsonl", "must-catch.jsonl");
    private static final String MUST_CATCH = "must-catch.jsonl";
    /** Written before the lists of ADR-134 were changed; totals only, by marketplace and label. */
    private static final String UNSEEN = "unseen-pod-120.v1.jsonl";
    /** Totals only: a report never names one of their records, and nothing is chosen by looking at them. */
    private static final List<String> HELD_OUT = List.of("heldout-2026-12.v1.jsonl", "heldout-2027-01.v2.jsonl");
    /** Written before the lists of ADR-138 were changed: famous names, each alone as title and printed text of a shirt and of a mug; totals by kind. */
    private static final String NAMES = "famous-names-200.v1.jsonl";
    /** Written before the lists of ADR-138 were changed: made-up clean and risky listings; totals by marketplace and label. */
    private static final String FAME = "fame-pod-120.v1.jsonl";
    static final String NOW = "Cần sửa ngay";
    static final String WATCH = "Nên xem";
    static final String OK = "Ổn";
    static final List<String> LEVELS = List.of(NOW, WATCH, OK);
    private static final int DEFAULT_TIMED = 100;
    private static final int WARM_UP = 5;
    /** As the server keeps them (ADR-131). */
    private static final int CACHED_FORMS = 100_000;

    private ServedRulesetEval() {
    }

    public static void main(String[] args) throws Exception {
        if (args.length > 1) {
            System.err.println("usage: ServedRulesetEval [report.md]   (database: LG_EVAL_DB_URL, LG_EVAL_DB_USER, LG_EVAL_DB_PASSWORD, "
                    + "LG_EVAL_CATALOG_VERSION; optional LG_EVAL_RULESET, LG_EVAL_BEFORE_RULESET, LG_EVAL_COMMON_WORDS, LG_EVAL_TIMED, "
                    + "LG_EVAL_THROUGHPUT, LG_EVAL_CACHE)");
            System.exit(2);
        }
        String report = run(System.getenv());
        System.out.println(report);
        if (args.length == 1) {
            Files.writeString(Path.of(args[0]), report, StandardCharsets.UTF_8);
        }
    }

    static String run(Map<String, String> env) throws Exception {
        try (Connection connection = DriverManager.getConnection(required(env, "LG_EVAL_DB_URL"), required(env, "LG_EVAL_DB_USER"),
                required(env, "LG_EVAL_DB_PASSWORD"))) {
            connection.setReadOnly(true);
            connection.setAutoCommit(false);
            TrademarkRuleset ruleset = ruleset(env, connection);
            connection.rollback();
            connection.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
            RealCatalogEval.refuseWritableRole(connection);
            RealCatalogEval.setStatementTimeout(connection);
            RealCatalogEval.CatalogVersion version = RealCatalogEval.catalogVersion(connection, required(env, "LG_EVAL_CATALOG_VERSION"));
            long entries = count(connection, version.id());
            TrademarkCatalog database = new ReadOnlyJdbcCatalog(connection, version.id(), version.name());
            int minMarks = ruleset.ordinaryWords().commonInCatalogMinMarks();
            if (minMarks > 0 && database.commonMarkWords(minMarks).isEmpty()) {
                throw new IllegalStateException("the words of catalog version " + version.name() + " were not counted: run `admin catalog word-counts` first");
            }

            List<Row> open = rows(OPEN, ruleset);
            List<Row> heldOut = rows(HELD_OUT, ruleset);
            List<Row> unseen = labelledRows(ruleset, UNSEEN);
            List<Row> fame = labelledRows(ruleset, FAME);
            List<Row> names = nameRows(ruleset);

            progress("levels of " + (open.size() + heldOut.size()) + " listings");
            Counter counter = new Counter(new Memo(database));
            TrademarkScanner scanner = new TrademarkScanner(ruleset, counter);
            TrademarkScanner listsOnly = TrademarkScanner.withoutCatalog(ruleset);
            TrademarkScanner listsBefore = TrademarkScanner.withoutCatalog(TrademarkRulesetLoader.loadClasspath(
                    env.getOrDefault("LG_EVAL_BEFORE_RULESET", BEFORE_RULESET).replaceFirst("^classpath:", "")));
            int listsLower = 0;
            Map<String, Totals> byLabel = new LinkedHashMap<>();
            Totals clean = new Totals();
            Totals risky = new Totals();
            Totals mustCatch = new Totals();
            List<String> mustCatchAtOk = new ArrayList<>();
            Map<String, Integer> listsFlagged = new LinkedHashMap<>();
            Map<String, Integer> cleanByRule = new TreeMap<>();
            Map<String, Totals> byMarketplace = new LinkedHashMap<>();
            List<Integer> forms = new ArrayList<>();
            int done = 0;
            for (Row row : concat(open, heldOut)) {
                counter.reset();
                Outcome outcome = check(scanner, row);
                if (OPEN.contains(row.set())) {
                    forms.add(counter.similarForms());
                    boolean caught = row.set().equals(MUST_CATCH);
                    if (caught) {
                        mustCatch.add(outcome);
                        if (outcome.level().equals(OK)) {
                            mustCatchAtOk.add(row.id());
                        }
                    } else if (row.expected().equals(OK)) {
                        clean.add(outcome);
                        outcome.findings().forEach(finding -> cleanByRule.merge(finding.ruleId() + " " + finding.risk(), 1, Integer::sum));
                    } else if (row.expected().equals(NOW)) {
                        risky.add(outcome);
                    }
                    String lists = check(listsOnly, row).level();
                    if (!caught && !lists.equals(OK)) {
                        listsFlagged.merge(row.expected(), 1, Integer::sum);
                    }
                    if (LEVELS.indexOf(lists) > LEVELS.indexOf(check(listsBefore, row).level())) {
                        listsLower++;
                    }
                }
                byLabel.computeIfAbsent(row.set().replace(".jsonl", "") + " | " + row.expected(), key -> new Totals()).add(outcome);
                if (++done % 200 == 0) {
                    progress(done + " listings");
                }
            }
            for (Row row : unseen) {
                addByMarketplace(byMarketplace, row, check(scanner, row));
            }
            Map<String, Totals> fameTotals = new LinkedHashMap<>();
            int cleanOnlyByBrand = 0;
            for (Row row : fame) {
                Outcome outcome = check(scanner, row);
                addByMarketplace(fameTotals, row, outcome);
                // a brand field that is itself a live mark is counted apart: every HIGH finding of the row stands there
                if (row.expected().equals(OK) && outcome.level().equals(NOW) && outcome.findings().stream()
                        .filter(finding -> finding.risk() == RiskLevel.HIGH).allMatch(finding -> finding.evidence().field().startsWith("brand"))) {
                    cleanOnlyByBrand++;
                }
            }
            Map<String, Totals> nameTotals = new LinkedHashMap<>();
            Map<String, Totals> variants = new LinkedHashMap<>();
            for (String set : List.of("joined", "hashtag", "lines", "clean")) {
                String resource = switch (set) {
                    case "joined", "hashtag" -> "names";
                    default -> set;
                };
                try (var in = ServedRulesetEval.class.getResourceAsStream("/matching/adr141-" + resource + ".txt")) {
                    var totals = new Totals();
                    int id = 0;
                    for (String sample : new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8).lines().toList()) {
                        String joined = sample.replace(" ", "");
                        String title = switch (set) {
                            case "joined" -> joined.toLowerCase(Locale.ROOT) + " shirt";
                            case "clean" -> sample + " shirt";
                            default -> "Shirt";
                        };
                        String image = switch (set) {
                            case "hashtag" -> "#" + joined;
                            case "lines" -> sample;
                            default -> "";
                        };
                        ListingClasses classes = ListingClasses.resolve(ruleset.noise(), "AMAZON", new ListingClasses.Product("SHIRT", null, title),
                                Set.of()).orElse(null);
                        totals.add(check(scanner, new Row(set, String.valueOf(++id), resource, TrademarkCheckInput.ofTitle(title), image, List.of(title), classes)));
                    }
                    variants.put(set + " | all", totals);
                }
            }
            if (ruleset.famousName() != null && ruleset.famousName().variants() != null) {
                String path = env.getOrDefault("LG_EVAL_RULESET", DEFAULT_RULESET).replaceFirst("^classpath:", "");
                try (var in = ServedRulesetEval.class.getResourceAsStream("/" + path)) {
                    String yaml = new String(in.readAllBytes(), StandardCharsets.UTF_8);
                    for (int classes : List.of(1, 3)) {
                        var alternative = TrademarkRulesetLoader.parse(yaml.replace("title_min_classes: 2", "title_min_classes: " + classes))
                                .withCommonWords(ruleset.noise().words());
                        TrademarkScanner compare = new TrademarkScanner(alternative, counter);
                        var totals = new Totals();
                        try (var samples = ServedRulesetEval.class.getResourceAsStream("/matching/adr141-clean.txt")) {
                            for (String sample : new String(samples.readAllBytes(), StandardCharsets.UTF_8).lines().toList()) {
                                String title = sample + " shirt";
                                var product = ListingClasses.resolve(alternative.noise(), "AMAZON",
                                        new ListingClasses.Product("SHIRT", null, title), Set.of()).orElse(null);
                                totals.add(check(compare, new Row("clean", "", "clean", TrademarkCheckInput.ofTitle(title), "", List.of(title), product)));
                            }
                        }
                        variants.put("clean " + classes + " | all", totals);
                    }
                }
            }
            Map<String, String> levelOfName = new LinkedHashMap<>();
            for (Row row : names) {
                Outcome outcome = check(scanner, row);
                levelOfName.put(row.set() + " " + row.listing().title(), outcome.level());
                nameTotals.computeIfAbsent(row.set() + " | " + row.expected(), key -> new Totals()).add(outcome);
                nameTotals.computeIfAbsent(row.set() + " | all", key -> new Totals()).add(outcome);
            }
            StringBuilder fallen = new StringBuilder("\n## Famous names lower than before\n\n");
            for (String path : NAMES_COMPARED) {
                TrademarkRuleset before = TrademarkRulesetLoader.loadClasspath(path);
                TrademarkScanner compared = new TrademarkScanner(before.noise().declared() ? before.withCommonWords(ruleset.noise().words()) : before, counter);
                List<String> lower = new ArrayList<>();
                for (Row row : names) {
                    String then = check(compared, row).level();
                    String now = levelOfName.get(row.set() + " " + row.listing().title());
                    if (LEVELS.indexOf(now) > LEVELS.indexOf(then)) {
                        lower.add(row.set() + " " + row.listing().title() + ": " + then + " then " + now);
                    }
                }
                fallen.append("- against ").append(before.version()).append(": ").append(lower.size()).append(lower.isEmpty() ? "" : " (" + String.join("; ", lower) + ")")
                        .append('\n');
            }
            String realLength = RealLengthSets.report(ruleset, scanner);

            int timed = number(env, "LG_EVAL_TIMED", DEFAULT_TIMED);
            List<Long> millis = new ArrayList<>();
            if (timed > 0) {
                progress("timing " + timed + " listings with nothing cached");
                int step = Math.max(1, open.size() / timed);
                List<Row> sample = new ArrayList<>();
                for (int i = 0; i < open.size() && sample.size() < timed; i += step) {
                    sample.add(open.get(i));
                }
                TrademarkScanner warm = new TrademarkScanner(ruleset, database);
                sample.stream().limit(WARM_UP).forEach(row -> check(warm, row));
                for (Row row : sample) {
                    // a cache of its own for each listing: nothing of another listing is remembered
                    TrademarkScanner fresh = new TrademarkScanner(ruleset, served(database, env));
                    long start = System.nanoTime();
                    check(fresh, row);
                    millis.add((System.nanoTime() - start) / 1_000_000);
                }
            }

            List<Long> longMillis = new ArrayList<>();
            if (timed > 0) {
                List<Row> longRows = RealLengthSets.cleanRows(ruleset);
                int step = Math.max(1, longRows.size() / timed);
                for (int i = 0; i < longRows.size() && longMillis.size() < timed; i += step) {
                    TrademarkScanner fresh = new TrademarkScanner(ruleset, served(database, env));
                    long start = System.nanoTime();
                    check(fresh, longRows.get(i));
                    longMillis.add((System.nanoTime() - start) / 1_000_000);
                }
            }

            int throughput = number(env, "LG_EVAL_THROUGHPUT", 0);
            long throughputMillis = 0;
            if (throughput > 0) {
                progress("one run of " + throughput + " listings");
                TrademarkScanner one = new TrademarkScanner(ruleset, served(database, env));
                long start = System.nanoTime();
                for (int i = 0; i < throughput; i++) {
                    check(one, open.get(i % open.size()));
                    if ((i + 1) % 200 == 0) {
                        progress((i + 1) + " of " + throughput);
                    }
                }
                throughputMillis = (System.nanoTime() - start) / 1_000_000;
            }
            connection.rollback();

            return report(ruleset, version, entries, byLabel, clean, risky, mustCatch, mustCatchAtOk, listsFlagged, listsLower, open, cleanByRule, forms,
                    millis, throughput, throughputMillis)
                    + labelTable("## The unseen set (ADR-134), totals only", "Marketplace | Label", byMarketplace)
                    + labelTable("## The listings of ADR-138, totals only", "Marketplace | Label", fameTotals)
                    + "\n- clean rows at Cần sửa ngay only because of the brand field: " + cleanOnlyByBrand + "\n"
                    + labelTable("## The 200 famous names of ADR-138, alone as title and printed text", "Product | Kind", nameTotals)
                    + "\nEstimated variant map bytes " + new com.thanhdatpb.listingguard.trademark.scoring.FamousNames(
                            ruleset.famousName(), ruleset.normalization()).variantMapBytes() + "\n"
                    + labelTable("## ADR-141 independent samples", "Set | Kind", variants)
                    + fallen + realLength
                    + (longMillis.isEmpty() ? "" : "\n- " + longMillis.size() + " listings of real length checked one by one, nothing cached: p50 "
                            + percentile(longMillis, 50) + " ms, p95 " + percentile(longMillis, 95) + " ms\n");
        }
    }

    private static void addByMarketplace(Map<String, Totals> totals, Row row, Outcome outcome) {
        totals.computeIfAbsent(row.set() + " | " + row.expected(), key -> new Totals()).add(outcome);
        totals.computeIfAbsent("both | " + row.expected(), key -> new Totals()).add(outcome);
    }

    /** The catalog as the server reads it, or without the cache of the similar search when LG_EVAL_CACHE is false (how long the lookups themselves take). */
    private static TrademarkCatalog served(TrademarkCatalog database, Map<String, String> env) {
        return "false".equals(env.get("LG_EVAL_CACHE")) ? database : new CachedTrademarkCatalog(database, CACHED_FORMS);
    }

    private static String report(TrademarkRuleset ruleset, RealCatalogEval.CatalogVersion version, long entries, Map<String, Totals> byLabel, Totals clean,
                                 Totals risky, Totals mustCatch, List<String> mustCatchAtOk, Map<String, Integer> listsFlagged, int listsLower, List<Row> open,
                                 Map<String, Integer> cleanByRule, List<Integer> forms, List<Long> millis, int throughput, long throughputMillis) {
        StringBuilder out = new StringBuilder("# The served ruleset on the labelled sets, with a real catalog\n\n");
        out.append("- Ruleset: `").append(ruleset.version()).append("` (content SHA-256 ").append(ruleset.contentHash()).append(")\n");
        out.append("- Catalog: `").append(version.name()).append("`, ").append(entries).append(" marks\n\n");
        out.append("## Levels and findings by set and label\n\n");
        out.append("| Set | Label | Rows | Cần sửa ngay | Nên xem | Ổn | Findings a listing: HIGH / MEDIUM / LOW |\n|---|---|---:|---:|---:|---:|---|\n");
        byLabel.forEach((key, totals) -> out.append("| ").append(key).append(" | ").append(totals.row()).append(" |\n"));
        out.append("\n## The open sets together\n\n| Rows | Count | Cần sửa ngay | Nên xem | Ổn | Findings a listing: HIGH / MEDIUM / LOW |\n|---|---:|---:|---:|---:|---|\n");
        out.append("| labelled Ổn | ").append(clean.row()).append(" |\n");
        out.append("| labelled Cần sửa ngay | ").append(risky.row()).append(" |\n");
        out.append("| must-catch | ").append(mustCatch.row()).append(" |\n\n");
        out.append("- must-catch rows left at Ổn: ").append(mustCatchAtOk.size()).append(mustCatchAtOk.isEmpty() ? "" : " (" + String.join(", ", mustCatchAtOk) + ")")
                .append('\n');
        out.append("- Lists only, no catalog, open sets: ").append(listsFlagged.getOrDefault(OK, 0)).append(" of ").append(rowsLabelled(open, OK))
                .append(" clean rows flagged, ").append(listsFlagged.getOrDefault(NOW, 0)).append(" of ").append(rowsLabelled(open, NOW))
                .append(" rows labelled Cần sửa ngay flagged; rows (must-catch too) lower than with the ruleset before: ").append(listsLower).append("\n\n");
        out.append("## Findings of the rows labelled Ổn, by rule\n\n| Rule and risk | Findings |\n|---|---:|\n");
        cleanByRule.forEach((rule, findings) -> out.append("| ").append(rule).append(" | ").append(findings).append(" |\n"));
        out.append("\n## Time\n\n");
        out.append("- Forms sent to the similar search for a listing: mean ").append(mean(forms)).append(", p95 ").append(percentile(forms, 95)).append('\n');
        if (!millis.isEmpty()) {
            out.append("- ").append(millis.size()).append(" listings checked one by one, one thread, nothing cached: p50 ").append(percentile(millis, 50))
                    .append(" ms, p95 ").append(percentile(millis, 95)).append(" ms, mean ").append(mean(millis)).append(" ms\n");
        }
        if (throughput > 0) {
            out.append("- ").append(throughput).append(" listings in one run: ").append(throughputMillis / 1000).append(" s\n");
        }
        return out.toString();
    }

    private static String labelTable(String heading, String keys, Map<String, Totals> byKey) {
        StringBuilder out = new StringBuilder("\n").append(heading).append("\n\n");
        out.append("| ").append(keys).append(" | Rows | Cần sửa ngay | Nên xem | Ổn | Findings a listing: HIGH / MEDIUM / LOW |\n|---|---|---:|---:|---:|---:|---|\n");
        byKey.forEach((key, totals) -> out.append("| ").append(key).append(" | ").append(totals.row()).append(" |\n"));
        return out.toString();
    }

    static Outcome check(TrademarkScanner scanner, Row row) {
        TrademarkResult fields = scanner.scan(row.listing(), Watchlist.EMPTY, row.classes(), scanner.cuesIn(row.imageText()));
        List<TrademarkFinding> findings = new ArrayList<>(fields.findings());
        String level = level(scanner, fields);
        if (!row.imageText().isBlank()) {
            TrademarkResult printed = scanner.scanPrinted(TrademarkCheckInput.ofTitle(row.imageText()), Watchlist.EMPTY, row.classes(), row.texts());
            findings.addAll(printed.findings());
            String other = level(scanner, printed);
            level = LEVELS.indexOf(other) < LEVELS.indexOf(level) ? other : level;
        }
        return new Outcome(level, findings);
    }

    /** A scanner without a catalog never says Ổn of its own (the result is incomplete), so its UNKNOWN means that nothing was found. */
    private static String level(TrademarkScanner scanner, TrademarkResult result) {
        return switch (result.riskLevel()) {
            case HIGH -> NOW;
            case MEDIUM -> WATCH;
            case LOW -> OK;
            case UNKNOWN -> {
                if (scanner.hasCatalog()) {
                    throw new IllegalStateException("a scan did not complete: " + result.failedRuleIds());
                }
                yield OK;
            }
        };
    }

    record Outcome(String level, List<TrademarkFinding> findings) {
    }

    record Row(String set, String id, String expected, TrademarkCheckInput listing, String imageText, List<String> texts, ListingClasses classes) {
    }

    private static List<Row> rows(List<String> sets, TrademarkRuleset ruleset) throws IOException {
        List<Row> rows = new ArrayList<>();
        for (String set : sets) {
            for (JsonNode node : RealCatalogEval.readJsonl(set)) {
                String title = node.path("title").asText("");
                List<String> bullets = RealCatalogEval.bullets(node);
                String description = node.path("description").asText("");
                String searchTerms = node.path("search_terms").asText("");
                String brand = node.path("brand").asText("");
                List<String> texts = new ArrayList<>(bullets);
                texts.addAll(List.of(title, description, searchTerms, brand));
                ListingClasses classes = ruleset.noise().hints().titleNouns().isEmpty() ? classes(ruleset, title)
                        : ListingClasses.resolve(ruleset.noise(), "AMAZON", new ListingClasses.Product(null, null, title), Set.of()).orElse(null);
                rows.add(new Row(set, node.path("id").asText(), node.path("expected_level").asText(),
                        new TrademarkCheckInput(title, List.of(), bullets, description, brand, null, searchTerms, null),
                        node.path("image_text").asText(""), texts, classes));
            }
        }
        return rows;
    }

    /** Each name alone as the title and the printed text of a product, with that product's classes. */
    private static List<Row> nameRows(TrademarkRuleset ruleset) throws IOException {
        List<Row> rows = new ArrayList<>();
        for (String product : List.of("SHIRT", "MUG")) {
            for (JsonNode node : RealCatalogEval.readJsonl(NAMES)) {
                String name = node.path("name").asText();
                ListingClasses classes = ListingClasses.resolve(ruleset.noise(), "AMAZON", new ListingClasses.Product(product, null, name), Set.of())
                        .orElse(null);
                rows.add(new Row(product.toLowerCase(Locale.ROOT), node.path("id").asText(), node.path("kind").asText(),
                        new TrademarkCheckInput(name, List.of(), List.of(), "", "", null, "", null), name, List.of(name), classes));
            }
        }
        return rows;
    }

    /** A set as the server checks an imported listing: its classes by its marketplace, product type or category and title. */
    private static List<Row> labelledRows(TrademarkRuleset ruleset, String file) throws IOException {
        return RealCatalogEval.readJsonl(file).stream().map(node -> labelledRow(ruleset, node)).toList();
    }

    static Row labelledRow(TrademarkRuleset ruleset, JsonNode node) {
        String marketplace = node.path("marketplace").asText().toUpperCase(Locale.ROOT);
        String title = node.path("title").asText("");
        List<String> tags = strings(node.path("tags"));
        List<String> bullets = strings(node.path("bullets"));
        String description = node.path("description").asText("");
        String searchTerms = node.path("search_terms").asText("");
        String brand = node.path("brand").asText("");
        String category = node.path("category").asText(null);
        List<String> texts = new ArrayList<>(bullets);
        texts.addAll(tags);
        texts.addAll(List.of(title, description, searchTerms, brand));
        ListingClasses classes = ListingClasses.resolve(ruleset.noise(), marketplace,
                new ListingClasses.Product(node.path("product_type").asText(null), category, title), Set.of()).orElse(null);
        return new Row(marketplace.toLowerCase(Locale.ROOT), node.path("id").asText(), node.path("expected_level").asText(),
                new TrademarkCheckInput(title, tags, bullets, description, brand, null, searchTerms, category),
                node.path("image_text").asText(""), texts, classes);
    }

    private static List<String> strings(JsonNode array) {
        List<String> values = new ArrayList<>();
        array.forEach(value -> values.add(value.asText()));
        return values;
    }

    /** The Nice classes of the product the title names, as a template of a stored listing would give them; null when it names none. */
    private static ListingClasses classes(TrademarkRuleset ruleset, String title) {
        String guess = RealCatalogEval.productType(title.toLowerCase(Locale.ROOT));
        if (guess == null) {
            return null;
        }
        String type = switch (guess) {
            case "phone case" -> "phone_case";
            case "hoodie", "tshirt" -> "apparel";
            case "mug", "tumbler" -> "mug";
            case "poster" -> "poster";
            case "sticker" -> "sticker";
            default -> "bag";
        };
        Set<Integer> classes = ruleset.productClasses().classesOf(type);
        return classes == null || classes.isEmpty() ? null : new ListingClasses(List.copyOf(classes), ListingClasses.Source.PRODUCT_TYPE);
    }

    /** The served ruleset with the common words the noise reduction names: from the database, or from the file when the database holds none. */
    private static TrademarkRuleset ruleset(Map<String, String> env, Connection connection) throws IOException {
        TrademarkRuleset loaded = TrademarkRulesetLoader.loadClasspath(
                env.getOrDefault("LG_EVAL_RULESET", DEFAULT_RULESET).replaceFirst("^classpath:", ""));
        if (!loaded.noise().declared()) {
            return loaded;
        }
        Set<String> words = storedWords(connection, loaded.noise().listVersion());
        if (words.isEmpty()) {
            words = new LinkedHashSet<>(Files.readAllLines(Path.of(required(env, "LG_EVAL_COMMON_WORDS")), StandardCharsets.UTF_8));
        }
        // refuses any list but the one the ruleset names by its SHA-256
        return loaded.withCommonWords(words);
    }

    private static Set<String> storedWords(Connection connection, String listVersion) {
        Set<String> words = new LinkedHashSet<>();
        try (PreparedStatement statement = connection.prepareStatement("SELECT word FROM common_english_words WHERE list_version = ?")) {
            statement.setString(1, listVersion);
            try (ResultSet rs = statement.executeQuery()) {
                while (rs.next()) {
                    words.add(rs.getString(1));
                }
            }
        } catch (SQLException e) {
            progress("the word list cannot be read from the database (SQL state " + e.getSQLState() + "); reading the file");
            words.clear();
        }
        return words;
    }

    private static long count(Connection connection, long versionId) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("SELECT count(*) FROM trademark_entry WHERE catalog_version_id = ?")) {
            statement.setLong(1, versionId);
            try (ResultSet rs = statement.executeQuery()) {
                rs.next();
                return rs.getLong(1);
            }
        }
    }

    /** Answers of the similar search, kept for the whole run: the levels of the sets do not depend on them, and many listings ask the same words. */
    private static final class Memo implements TrademarkCatalog {
        private final TrademarkCatalog database;
        private final Map<String, List<CatalogMark>> similar = new HashMap<>();

        private Memo(TrademarkCatalog database) {
            this.database = database;
        }

        @Override
        public String version() {
            return database.version();
        }

        @Override
        public Optional<Set<String>> commonMarkWords(int minMarks) {
            return database.commonMarkWords(minMarks);
        }

        @Override
        public Map<String, CatalogMark> findExact(Collection<String> normalizedForms) {
            return database.findExact(normalizedForms);
        }

        @Override
        public Map<String, List<CatalogMark>> fuzzyCandidates(Collection<String> normalizedForms, double threshold) {
            Set<String> forms = new TreeSet<>(normalizedForms);
            List<String> unknown = forms.stream().filter(form -> !similar.containsKey(form)).toList();
            if (!unknown.isEmpty()) {
                Map<String, List<CatalogMark>> found = database.fuzzyCandidates(unknown, threshold);
                unknown.forEach(form -> similar.put(form, found.getOrDefault(form, List.of())));
            }
            Map<String, List<CatalogMark>> answers = new LinkedHashMap<>();
            forms.stream().filter(form -> !similar.get(form).isEmpty()).forEach(form -> answers.put(form, similar.get(form)));
            return answers;
        }
    }

    /** Counts the forms of one listing that are sent to the similar search. */
    private static final class Counter implements TrademarkCatalog {
        private final TrademarkCatalog catalog;
        private final Set<String> similar = new HashSet<>();

        private Counter(TrademarkCatalog catalog) {
            this.catalog = catalog;
        }

        void reset() {
            similar.clear();
        }

        int similarForms() {
            return similar.size();
        }

        @Override
        public String version() {
            return catalog.version();
        }

        @Override
        public Optional<Set<String>> commonMarkWords(int minMarks) {
            return catalog.commonMarkWords(minMarks);
        }

        @Override
        public Map<String, CatalogMark> findExact(Collection<String> normalizedForms) {
            return catalog.findExact(normalizedForms);
        }

        @Override
        public Map<String, List<CatalogMark>> fuzzyCandidates(Collection<String> normalizedForms, double threshold) {
            similar.addAll(normalizedForms);
            return catalog.fuzzyCandidates(normalizedForms, threshold);
        }
    }

    private static final class Totals {
        private final Map<String, Integer> levels = new HashMap<>();
        private final Map<RiskLevel, Integer> findings = new HashMap<>();
        private int rows;

        void add(Outcome outcome) {
            rows++;
            levels.merge(outcome.level(), 1, Integer::sum);
            outcome.findings().forEach(finding -> findings.merge(finding.risk(), 1, Integer::sum));
        }

        String row() {
            return rows + " | " + levels.getOrDefault(NOW, 0) + " | " + levels.getOrDefault(WATCH, 0) + " | " + levels.getOrDefault(OK, 0) + " | "
                    + perListing(RiskLevel.HIGH) + " / " + perListing(RiskLevel.MEDIUM) + " / " + perListing(RiskLevel.LOW);
        }

        private String perListing(RiskLevel risk) {
            return rows == 0 ? "n/a" : String.format(Locale.ROOT, "%.1f", (double) findings.getOrDefault(risk, 0) / rows);
        }
    }

    private static long rowsLabelled(List<Row> rows, String expected) {
        return rows.stream().filter(row -> !row.set().equals(MUST_CATCH) && row.expected().equals(expected)).count();
    }

    private static List<Row> concat(List<Row> first, List<Row> second) {
        List<Row> all = new ArrayList<>(first);
        all.addAll(second);
        return all;
    }

    private static long mean(List<? extends Number> values) {
        return Math.round(values.stream().mapToDouble(Number::doubleValue).average().orElse(0));
    }

    /** The nearest-rank percentile. */
    private static long percentile(List<? extends Number> values, int percent) {
        if (values.isEmpty()) {
            return 0;
        }
        List<Long> sorted = values.stream().map(Number::longValue).sorted().toList();
        int rank = (int) Math.ceil(percent / 100.0 * sorted.size());
        return sorted.get(Math.max(0, rank - 1));
    }

    private static int number(Map<String, String> env, String name, int fallback) {
        String value = env.get(name);
        return value == null || value.isBlank() ? fallback : Integer.parseInt(value.strip());
    }

    private static String required(Map<String, String> env, String name) {
        String value = env.get(name);
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("environment variable " + name + " is required");
        }
        return value;
    }

    private static void progress(String message) {
        System.err.println("[measure] " + message);
    }
}
