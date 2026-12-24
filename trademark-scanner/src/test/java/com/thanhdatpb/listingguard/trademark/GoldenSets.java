package com.thanhdatpb.listingguard.trademark;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.thanhdatpb.listingguard.trademark.catalog.CatalogMark;
import com.thanhdatpb.listingguard.trademark.catalog.InMemoryTrademarkCatalog;
import com.thanhdatpb.listingguard.trademark.catalog.TrademarkCatalog;
import com.thanhdatpb.listingguard.trademark.config.NoiseReduction;
import com.thanhdatpb.listingguard.trademark.config.TrademarkRuleset;
import com.thanhdatpb.listingguard.trademark.config.TrademarkRulesetLoader;
import com.thanhdatpb.listingguard.trademark.normalize.TextNormalizer;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The labelled sets of {@code /matching/} and the registers they are measured with, for the reports that compare two rulesets (ADR-114, ADR-115). The held-out
 * sets are read here too: a report names their totals only, never a record, and nothing is chosen by looking at them.
 */
final class GoldenSets {

    static final String NOW = "Cần sửa ngay";
    static final String WATCH = "Nên xem";
    static final String OK = "Ổn";
    static final List<String> LEVELS = List.of(NOW, WATCH, OK);

    static final String HARD = "amazon-us-pod-hard-150.v1.1.jsonl";
    /** The sets a report may name a record of. */
    static final List<String> OPEN = List.of("amazon-us-pod-400.v4.jsonl", "amazon-us-pod-300-precision.v4.jsonl", HARD, "must-catch.jsonl");
    /** Held out: totals only. */
    static final List<String> HELD_OUT = List.of("heldout-2026-12.v1.jsonl", "heldout-2027-01.v2.jsonl");

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final TextNormalizer NORMALIZER = new TextNormalizer(TestRulesets.shipped().normalization());

    private GoldenSets() {
    }

    record Row(String id, String title, List<String> bullets, String description, String searchTerms, String brand, String imageText, String expected,
               String caseType, String markText, String location) {

        TrademarkCheckInput listing() {
            return new TrademarkCheckInput(title, List.of(), bullets, description, brand, null, searchTerms, null);
        }

        /** The texts of the fields, as they stand beside the printed text of the same listing. */
        List<String> texts() {
            List<String> texts = new ArrayList<>(bullets);
            texts.addAll(List.of(title, description, searchTerms, brand));
            return texts;
        }

        TrademarkCheckInput printed() {
            return TrademarkCheckInput.ofTitle(imageText);
        }
    }

    static List<Row> read(String file) {
        return TestRulesets.text("matching/" + file).lines().filter(line -> !line.isBlank()).map(GoldenSets::row).toList();
    }

    private static Row row(String line) {
        try {
            JsonNode node = JSON.readTree(line);
            List<String> bullets = new ArrayList<>();
            node.path("bullets").forEach(bullet -> bullets.add(bullet.asText()));
            return new Row(node.path("id").asText(), node.path("title").asText(""), bullets, node.path("description").asText(""),
                    node.path("search_terms").asText(""), node.path("brand").asText(""), node.path("image_text").asText(""),
                    node.path("expected_level").asText(), node.path("case_type").asText(node.path("group").asText("")),
                    node.path("mark_text").asText(""), node.path("location").asText(""));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("a labelled set holds a line that is not JSON", e);
        }
    }

    /** The common words that are committed (SCOWL size 60). The list the noise reduction names is built on the server and is not in the repository. */
    static Set<String> ordinaryWords() {
        Set<String> words = new TreeSet<>();
        TestRulesets.text("matching/common-words-sco-s60-v1.txt").lines().map(String::strip).filter(word -> !word.isEmpty()).forEach(words::add);
        return words;
    }

    /** A shipped ruleset that reads the committed word list in place of the one of the server, so that two of them differ by their rules only. */
    static TrademarkRuleset ruleset(String resource) {
        Set<String> words = ordinaryWords();
        String text = TestRulesets.text(resource);
        String pinned = TrademarkRulesetLoader.parse(text).noise().listSha256();
        return TrademarkRulesetLoader.parse(text.replace(pinned, NoiseReduction.sha256Of(words))).withCommonWords(words);
    }

    /**
     * A register whose similar marks are looked up once per form: two rulesets that are compared ask the same forms, and a comparison with every mark is slow.
     * {@code similar} may hold fewer marks than {@code exact}.
     */
    private record Register(InMemoryTrademarkCatalog exact, InMemoryTrademarkCatalog similar, Map<String, List<CatalogMark>> known) implements TrademarkCatalog {

        @Override
        public String version() {
            return exact.version();
        }

        @Override
        public Map<String, CatalogMark> findExact(Collection<String> normalizedForms) {
            return exact.findExact(normalizedForms);
        }

        @Override
        public Map<String, List<CatalogMark>> fuzzyCandidates(Collection<String> normalizedForms, double threshold) {
            Map<String, List<CatalogMark>> found = new TreeMap<>();
            for (String form : normalizedForms) {
                List<CatalogMark> marks = known.computeIfAbsent(form + "|" + threshold,
                        key -> similar.fuzzyCandidates(List.of(form), threshold).getOrDefault(form, List.of()));
                if (!marks.isEmpty()) {
                    found.put(form, marks);
                }
            }
            return found;
        }
    }

    /**
     * The registers: well-known names only; the same with the marks the labels of the open sets name; and that with every ordinary word as a mark, which stands for
     * the catalog of a million live marks. The ordinary words are found by equality only: no ruleset compared here changes the similar spellings. No mark has a Nice
     * class, so no class rule lowers one.
     */
    static Map<String, TrademarkCatalog> registers() {
        List<String> brands = lines(TestRulesets.text("eval/synthetic/reference-register.txt"));
        List<String> labelled = new ArrayList<>(brands);
        for (String file : OPEN) {
            read(file).stream().filter(row -> !row.markText().isBlank() && !row.caseType().equals("lookalike_spelling")).forEach(row -> labelled.add(row.markText()));
        }
        List<String> crowded = new ArrayList<>(labelled);
        crowded.addAll(ordinaryWords());
        InMemoryTrademarkCatalog brand = register("brand", brands);
        InMemoryTrademarkCatalog phrase = register("phrase", labelled);
        Map<String, List<CatalogMark>> similar = new ConcurrentHashMap<>();
        Map<String, TrademarkCatalog> registers = new LinkedHashMap<>();
        registers.put("brand", new Register(brand, brand, new ConcurrentHashMap<>()));
        registers.put("phrase", new Register(phrase, phrase, similar));
        registers.put("crowded", new Register(register("crowded", crowded), phrase, similar));
        return registers;
    }

    private static List<String> lines(String text) {
        return text.lines().map(String::strip).filter(line -> !line.isEmpty() && !line.startsWith("#")).toList();
    }

    private static InMemoryTrademarkCatalog register(String version, List<String> names) {
        Map<String, CatalogMark> marks = new LinkedHashMap<>();
        for (String name : names) {
            String normalized = NORMALIZER.normalizeMark(name);
            if (!normalized.isEmpty()) {
                marks.putIfAbsent(normalized, new CatalogMark(normalized, name));
            }
        }
        return new InMemoryTrademarkCatalog(version, new LinkedHashSet<>(marks.values()));
    }

    static String level(TrademarkResult result) {
        return switch (result.riskLevel()) {
            case HIGH -> NOW;
            case MEDIUM -> WATCH;
            case LOW -> OK;
            case UNKNOWN -> throw new IllegalStateException("the scan is not complete");
        };
    }

    /** Whether {@code now} is a lower level than {@code before}. */
    static boolean lower(String now, String before) {
        return LEVELS.indexOf(now) > LEVELS.indexOf(before);
    }

    /** A row with its level before and after a change. */
    record Pair(Row row, String before, String after) {
    }

    /** The head of the table {@link #table} writes the rows of. */
    static final String TABLE_HEAD = "| Set | Text | Label | Rows | Before: now / watch / ok | After: now / watch / ok | Lower | Higher |\n"
            + "| --- | --- | --- | --- | --- | --- | --- | --- |\n";

    /** One line a label: how many rows of it have each level before and after, and how many moved. */
    static void table(StringBuilder report, String file, String text, List<Pair> pairs) {
        for (String label : LEVELS) {
            List<Pair> of = pairs.stream().filter(pair -> pair.row().expected().equals(label)).toList();
            if (of.isEmpty()) {
                continue;
            }
            report.append("| ").append(file.replace(".jsonl", "")).append(" | ").append(text).append(" | ").append(label).append(" | ").append(of.size());
            report.append(" | ").append(counts(of.stream().map(Pair::before).toList())).append(" | ").append(counts(of.stream().map(Pair::after).toList()));
            report.append(" | ").append(of.stream().filter(pair -> lower(pair.after(), pair.before())).count());
            report.append(" | ").append(of.stream().filter(pair -> lower(pair.before(), pair.after())).count()).append(" |\n");
        }
    }

    private static String counts(List<String> levels) {
        return String.join(" / ", LEVELS.stream().map(level -> String.valueOf(levels.stream().filter(level::equals).count())).toList());
    }
}
