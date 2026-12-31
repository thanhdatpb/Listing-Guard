package com.thanhdatpb.listingguard.trademark;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.thanhdatpb.listingguard.trademark.catalog.CatalogMark;
import com.thanhdatpb.listingguard.trademark.catalog.InMemoryTrademarkCatalog;
import com.thanhdatpb.listingguard.trademark.config.TrademarkRuleset;
import com.thanhdatpb.listingguard.trademark.normalize.TextNormalizer;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/**
 * The shipped ruleset against the synthetic evaluation set of {@code src/test/resources/eval/synthetic/} (its README says
 * what the labels are worth). Two things: a ratchet on the high-confidence records of the main set, and a measurement of
 * both files that is written to {@code target/synthetic-trademark-eval/} and never fails on its numbers. The committed
 * copy of that measurement is in {@code docs/eval/}.
 */
class SyntheticTrademarkEvalTest {

    private static final String DIR = "eval/synthetic/";
    private static final String MAIN = "amazon-us-pod-400.muse-v3.jsonl";
    private static final String PRECISION = "amazon-us-pod-300-precision.muse-v3.jsonl";
    private static final Path OUT = Path.of("target/synthetic-trademark-eval");

    private static final String NOW = "Cần sửa ngay";
    private static final String WATCH = "Nên xem";
    private static final String OK = "Ổn";
    private static final List<String> LEVELS = List.of(NOW, WATCH, OK);

    // The floors are what the scanner did on 2026-12-11. Raise one when the scanner improves; never lower one to pass.
    private static final int HIGH_CONFIDENCE_NOW = 166;
    private static final int FLOOR_NOW_NOT_OK = 139;
    // Measured 2026-12-31: a HIGH that turns MEDIUM is still reported but no longer blocks publication, so it has a floor of its own.
    private static final int FLOOR_NOW_STAYS_NOW = 117;
    private static final int HIGH_CONFIDENCE_OK = 18;
    private static final int FLOOR_OK_NOT_NOW = 5;

    /** The five title patterns of the generator: the title is the only place the design phrase of a record can be read. */
    private static final String PRODUCT = "(?:T-Shirt|Hoodie|Coffee Mug|Wall Art Poster|Insulated Tumbler|Phone Case)";
    private static final List<Pattern> TITLES = List.of(
            Pattern.compile("^" + PRODUCT + " with (.+) Design \\| .+$"),
            Pattern.compile("^.+? " + PRODUCT + " Featuring (.+)$"),
            Pattern.compile("^(.+) — " + PRODUCT + " for .+$"),
            Pattern.compile("^(.+) " + PRODUCT + " \\| .+$"),
            Pattern.compile("^Funny (.+) " + PRODUCT + " Gift$"));

    private final TrademarkRuleset ruleset = TestRulesets.shipped();
    private final TextNormalizer normalizer = new TextNormalizer(ruleset.normalization());

    private record Listing(String id, String title, List<String> bullets, String description, String searchTerms,
                           String brand, String expected, String caseType, String markText, String confidence) {

        TrademarkCheckInput input() {
            // the fields TrademarkCheckService.input gives the scanner for an Amazon listing
            return new TrademarkCheckInput(title, List.of(), bullets, description, brand, null, searchTerms, null);
        }
    }

    private record Outcome(Listing listing, String actual, List<TrademarkFinding> findings) {
    }

    @Test
    void highConfidenceRecordsDoNotFallBelowTheRecordedFloor() {
        List<Outcome> sure = scan(brandRegister(), read(MAIN)).stream()
                .filter(o -> o.listing().confidence().equals("high")).toList();
        List<Outcome> now = sure.stream().filter(o -> o.listing().expected().equals(NOW)).toList();
        List<Outcome> ok = sure.stream().filter(o -> o.listing().expected().equals(OK)).toList();
        assertThat(now).hasSize(HIGH_CONFIDENCE_NOW);
        assertThat(ok).hasSize(HIGH_CONFIDENCE_OK);

        List<String> missed = ids(now.stream().filter(o -> o.actual().equals(OK)).toList());
        List<String> alarmed = ids(ok.stream().filter(o -> o.actual().equals(NOW)).toList());

        assertThat(now.size() - missed.size()).as("'%s' records not reported as '%s'; missed: %s", NOW, OK, missed)
                .isGreaterThanOrEqualTo(FLOOR_NOW_NOT_OK);
        List<String> demoted = ids(now.stream().filter(o -> !o.actual().equals(NOW)).toList());
        assertThat(now.size() - demoted.size()).as("'%s' records still reported as '%s'; not: %s", NOW, NOW, demoted)
                .isGreaterThanOrEqualTo(FLOOR_NOW_STAYS_NOW);
        assertThat(ok.size() - alarmed.size()).as("'%s' records not reported as '%s'; alarmed: %s", OK, NOW, alarmed)
                .isGreaterThanOrEqualTo(FLOOR_OK_NOT_NOW);
    }

    @Test
    void writeTheEvaluationReport() throws IOException {
        List<Listing> main = read(MAIN);
        List<Listing> precision = read(PRECISION);
        Map<String, TrademarkScanner> registers = new LinkedHashMap<>();
        registers.put("demo", demoRegister());
        registers.put("brand", brandRegister());
        registers.put("phrase", phraseRegister(main, precision));

        StringBuilder report = new StringBuilder("# Fixture diagnostic trademark evaluation, ").append(ruleset.version()).append('\n');
        registers.forEach((name, scanner) -> {
            report.append("\n## Register: ").append(name).append('\n');
            section(report, "main (400)", scan(scanner, main));
            section(report, "precision (300)", scan(scanner, precision));
        });

        // a byte order mark, so that a spreadsheet reads the Vietnamese labels as UTF-8
        StringBuilder csv = new StringBuilder("﻿id,case_type,expected,actual,label_confidence,mark_text,scanner_evidence\n");
        List<Outcome> both = new ArrayList<>(scan(registers.get("brand"), main));
        both.addAll(scan(registers.get("brand"), precision));
        for (Outcome o : both) {
            if (!o.actual().equals(o.listing().expected())) {
                Listing l = o.listing();
                csv.append(row(l.id(), l.caseType(), l.expected(), o.actual(), l.confidence(), l.markText(), evidence(o)))
                        .append('\n');
            }
        }

        Files.createDirectories(OUT);
        Files.writeString(OUT.resolve("report.md"), report.toString(), StandardCharsets.UTF_8);
        Files.writeString(OUT.resolve("disagreements.csv"), csv.toString(), StandardCharsets.UTF_8);
    }

    /**
     * Whether one of the alerts is about what the label names: the matched words are part of {@code mark_text}, or hold it.
     * Without this, a record counts as found when an unrelated word of the listing raised an alert.
     */
    private boolean onLabelledText(Outcome outcome) {
        if (outcome.listing().markText() == null) {
            return false;
        }
        String label = " " + normalizer.normalizeMark(outcome.listing().markText()) + " ";
        return outcome.findings().stream().filter(f -> f.risk() != RiskLevel.LOW)
                .map(f -> " " + f.evidence().normalizedToken() + " ")
                .anyMatch(token -> label.contains(token) || token.contains(label));
    }

    private void section(StringBuilder out, String name, List<Outcome> outcomes) {
        out.append("\n### ").append(name).append("\n\nConfusion matrix (rows: label, columns: scanner)\n\n")
                .append("| expected \\ actual | ").append(String.join(" | ", LEVELS)).append(" | total |\n| --- | --: | --: | --: | --: |\n");
        for (String expected : LEVELS) {
            List<Outcome> labelled = outcomes.stream().filter(o -> o.listing().expected().equals(expected)).toList();
            out.append("| ").append(expected);
            for (String actual : LEVELS) {
                out.append(" | ").append(labelled.stream().filter(o -> o.actual().equals(actual)).count());
            }
            out.append(" | ").append(labelled.size()).append(" |\n");
        }

        out.append("\nRecall per case_type (records labelled other than Ổn)\n\n")
                .append("| case_type | flagged at all | flagged on the labelled text | Cần sửa ngay reported as Cần sửa ngay |\n")
                .append("| --- | --: | --: | --: |\n");
        byCaseType(outcomes).forEach((caseType, list) -> {
            List<Outcome> risky = list.stream().filter(o -> !o.listing().expected().equals(OK)).toList();
            List<Outcome> now = risky.stream().filter(o -> o.listing().expected().equals(NOW)).toList();
            if (!risky.isEmpty()) {
                out.append("| ").append(caseType)
                        .append(" | ").append(rate(risky.stream().filter(o -> !o.actual().equals(OK)).count(), risky.size()))
                        .append(" | ").append(rate(risky.stream().filter(this::onLabelledText).count(), risky.size()))
                        .append(" | ").append(rate(now.stream().filter(o -> o.actual().equals(NOW)).count(), now.size()))
                        .append(" |\n");
            }
        });

        List<Outcome> clean = outcomes.stream().filter(o -> o.listing().expected().equals(OK)).toList();
        out.append("\nFalse alerts on records labelled Ổn\n\n")
                .append("| case_type | by record: any alert | by record: Cần sửa ngay | by unique phrase: any alert |\n")
                .append("| --- | --: | --: | --: |\n");
        Map<String, List<Outcome>> cleanByCase = byCaseType(clean);
        cleanByCase.put("all", clean);
        cleanByCase.forEach((caseType, list) -> {
            List<Outcome> alerted = list.stream().filter(o -> !o.actual().equals(OK)).toList();
            out.append("| ").append(caseType)
                    .append(" | ").append(rate(alerted.size(), list.size()))
                    .append(" | ").append(rate(list.stream().filter(o -> o.actual().equals(NOW)).count(), list.size()))
                    .append(" | ").append(rate(phrases(alerted).size(), phrases(list).size())).append(" |\n");
        });

        Map<String, Integer> causes = new TreeMap<>();
        for (Outcome o : clean) {
            o.findings().stream().filter(f -> f.risk() != RiskLevel.LOW)
                    .map(f -> f.ruleId() + ": '" + f.evidence().normalizedToken() + "' ~ " + f.evidence().matchedMark())
                    .distinct().forEach(cause -> causes.merge(cause, 1, Integer::sum));
        }
        if (!causes.isEmpty()) {
            out.append("\nWhat raised them (records per match, ten most frequent)\n\n| match | records |\n| --- | --: |\n");
            causes.entrySet().stream().sorted(Map.Entry.<String, Integer>comparingByValue().reversed()).limit(10)
                    .forEach(e -> out.append("| ").append(e.getKey()).append(" | ").append(e.getValue()).append(" |\n"));
        }
    }

    private static Map<String, List<Outcome>> byCaseType(List<Outcome> outcomes) {
        return outcomes.stream()
                .collect(Collectors.groupingBy(o -> o.listing().caseType(), TreeMap::new, Collectors.toList()));
    }

    private static String rate(long part, long whole) {
        return whole == 0 ? "-" : String.format(Locale.ROOT, "%d/%d (%.0f%%)", part, whole, 100.0 * part / whole);
    }

    private static Set<String> phrases(List<Outcome> outcomes) {
        return outcomes.stream().map(o -> designPhrase(o.listing())).collect(Collectors.toSet());
    }

    private static String designPhrase(Listing listing) {
        for (Pattern pattern : TITLES) {
            Matcher matcher = pattern.matcher(listing.title());
            if (matcher.matches()) {
                return matcher.group(1);
            }
        }
        throw new IllegalStateException(listing.id() + ": no title pattern matches");
    }

    private static String evidence(Outcome outcome) {
        return outcome.findings().stream()
                .map(f -> f.risk() + " " + f.ruleId() + " in " + f.evidence().field() + ": '"
                        + f.evidence().normalizedToken() + "' ~ " + f.evidence().matchedMark())
                .distinct().collect(Collectors.joining("; "));
    }

    /** One CSV row, every cell quoted. */
    private static String row(String... cells) {
        return Arrays.stream(cells)
                .map(cell -> "\"" + (cell == null ? "" : cell.replace("\"", "\"\"")) + "\"")
                .collect(Collectors.joining(","));
    }

    private static List<String> ids(List<Outcome> outcomes) {
        return outcomes.stream().map(o -> o.listing().id()).sorted().toList();
    }

    private static List<Outcome> scan(TrademarkScanner scanner, List<Listing> listings) {
        // the scanner is safe to share and fuzzy matching in memory is slow; the order of the listings is kept
        return listings.parallelStream().map(listing -> {
            TrademarkResult result = scanner.scan(listing.input());
            assertThat(result.completeness()).as(listing.id()).isEqualTo(Completeness.COMPLETE);
            // the levels of the workspace: a HIGH finding is "fix now", a MEDIUM one "worth a look", a LOW one is left out
            String actual = switch (result.riskLevel()) {
                case HIGH -> NOW;
                case MEDIUM -> WATCH;
                case LOW -> OK;
                case UNKNOWN -> throw new IllegalStateException(listing.id() + ": the level is not determined");
            };
            return new Outcome(listing, actual, result.findings());
        }).toList();
    }

    /** The only catalog the repository ships: invented marks. */
    private TrademarkScanner demoRegister() throws IOException {
        List<String> marks = new ArrayList<>();
        ObjectMapper json = new ObjectMapper();
        for (String line : Files.readAllLines(Path.of("../catalogs/demo/raw/DEMO-fictional-marks.jsonl"), StandardCharsets.UTF_8)) {
            JsonNode node = json.readTree(line);
            if (!node.path("status").asText().equals("CANCELLED")) {
                marks.add(node.path("mark").asText());
            }
        }
        return register("demo", marks);
    }

    private TrademarkScanner brandRegister() {
        return register("synthetic-brand", brandMarks());
    }

    /** The brand register plus every mark_text of both files except the deliberate misspellings: an upper bound. */
    private TrademarkScanner phraseRegister(List<Listing> main, List<Listing> precision) {
        List<String> marks = new ArrayList<>(brandMarks());
        for (List<Listing> file : List.of(main, precision)) {
            file.stream().filter(l -> l.markText() != null && !l.caseType().equals("lookalike_spelling"))
                    .forEach(l -> marks.add(l.markText()));
        }
        return register("synthetic-phrase", marks);
    }

    /** One entry per normalized form: a mark with no Nice class, which no product type or noise rule ever lowers. */
    private TrademarkScanner register(String version, List<String> displayMarks) {
        Map<String, CatalogMark> marks = new LinkedHashMap<>();
        displayMarks.forEach(display -> {
            String normalized = normalizer.normalizeMark(display);
            marks.putIfAbsent(normalized, new CatalogMark(normalized, display));
        });
        return new TrademarkScanner(ruleset, new InMemoryTrademarkCatalog(version, new LinkedHashSet<>(marks.values())));
    }

    private static List<String> brandMarks() {
        return TestRulesets.text(DIR + "reference-register.txt").lines()
                .map(String::strip).filter(line -> !line.isEmpty() && !line.startsWith("#")).toList();
    }

    private static List<Listing> read(String file) {
        ObjectMapper json = new ObjectMapper();
        return TestRulesets.text(DIR + file).lines().filter(line -> !line.isBlank()).map(line -> {
            try {
                JsonNode n = json.readTree(line);
                List<String> bullets = new ArrayList<>();
                n.path("bullets").forEach(b -> bullets.add(b.asText()));
                return new Listing(n.path("id").asText(), n.path("title").asText(), bullets, n.path("description").asText(),
                        n.path("search_terms").asText(), n.path("brand").asText(), n.path("expected_level").asText(),
                        n.path("case_type").asText(), n.path("mark_text").isNull() ? null : n.path("mark_text").asText(),
                        n.path("label_confidence").asText());
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }).toList();
    }
}
