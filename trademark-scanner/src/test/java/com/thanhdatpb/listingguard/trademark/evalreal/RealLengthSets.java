package com.thanhdatpb.listingguard.trademark.evalreal;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.TextNode;
import com.thanhdatpb.listingguard.trademark.RiskLevel;
import com.thanhdatpb.listingguard.trademark.TrademarkFinding;
import com.thanhdatpb.listingguard.trademark.TrademarkScanner;
import com.thanhdatpb.listingguard.trademark.config.TrademarkRuleset;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * The gate sets of ADR-144, all made up for this project and written before a rule or a list of it changed: 200 clean listings of real length (each also
 * with one sentence that names the blank), 150 famous names each placed in the title, in a bullet point and in the tags of such a listing, and 300 usual Etsy
 * tags. For these sets alone the report names what holds them, so that the next word to read can be found: it stays in {@code target/measure} and is never
 * committed.
 */
final class RealLengthSets {

    private static final String CLEAN = "adr144-clean.v1.jsonl";
    private static final String NAMES = "adr144-names.v1.txt";
    private static final String TAGS = "adr144-tags.v1.txt";
    private static final String CARRIER = "Printed across the front: ";

    private RealLengthSets() {
    }

    static String report(TrademarkRuleset ruleset, TrademarkScanner scanner) throws IOException {
        List<JsonNode> clean = RealCatalogEval.readJsonl(CLEAN);
        StringBuilder out = new StringBuilder("\n## Listings of real length (ADR-144)\n\n");
        out.append("| Set | Rows | Cần sửa ngay | Nên xem | Ổn |\n|---|---:|---:|---:|---:|\n");

        Map<String, Integer> plain = new HashMap<>();
        Map<String, Integer> named = new HashMap<>();
        Map<String, Integer> holding = new HashMap<>();
        int worse = 0;
        for (JsonNode node : clean) {
            ServedRulesetEval.Outcome outcome = check(ruleset, scanner, node);
            plain.merge(outcome.level(), 1, Integer::sum);
            outcome.findings().stream().filter(finding -> finding.risk() != RiskLevel.LOW)
                    .map(finding -> finding.evidence().matchedMark().toUpperCase(Locale.ROOT) + " | " + base(finding.evidence().field()))
                    .distinct().forEach(mark -> holding.merge(mark, 1, Integer::sum));
            ObjectNode withBlank = node.deepCopy();
            withBlank.put("description", node.path("description").asText() + " " + node.path("blank").asText());
            String level = check(ruleset, scanner, withBlank).level();
            named.merge(level, 1, Integer::sum);
            if (ServedRulesetEval.LEVELS.indexOf(level) < ServedRulesetEval.LEVELS.indexOf(outcome.level())) {
                worse++;
            }
        }
        row(out, "clean", plain);
        row(out, "clean, with the blank named", named);

        List<String> names = lines(NAMES);
        List<JsonNode> amazon = clean.stream().filter(node -> node.path("marketplace").asText().equals("AMAZON")).toList();
        List<JsonNode> etsy = clean.stream().filter(node -> node.path("marketplace").asText().equals("ETSY")).toList();
        Map<String, Integer> inTitle = new HashMap<>();
        Map<String, Integer> inBullet = new HashMap<>();
        Map<String, Integer> inTags = new HashMap<>();
        List<String> low = new ArrayList<>();
        for (int i = 0; i < names.size(); i++) {
            String name = names.get(i);
            ObjectNode title = clean.get(i % clean.size()).deepCopy();
            String noun = title.path("kind").asText().equals("mug") ? " Mug, " : " Shirt, ";
            title.put("title", name + noun + title.path("title").asText());
            String level = at(check(ruleset, scanner, title), "title", 0, name.length());
            inTitle.merge(level, 1, Integer::sum);
            note(low, level, ServedRulesetEval.NOW, name, "title");

            ObjectNode bullet = amazon.get(i % amazon.size()).deepCopy();
            ((ArrayNode) bullet.get("bullets")).set(3, TextNode.valueOf(CARRIER + name + "."));
            level = at(check(ruleset, scanner, bullet), "bullet_points[3]", CARRIER.length(), CARRIER.length() + name.length());
            inBullet.merge(level, 1, Integer::sum);
            note(low, level, ServedRulesetEval.WATCH, name, "bullet");

            ObjectNode tags = etsy.get(i % etsy.size()).deepCopy();
            ((ArrayNode) tags.get("tags")).set(0, TextNode.valueOf(name.toLowerCase(Locale.ROOT)));
            level = at(check(ruleset, scanner, tags), "tags[0]", 0, name.length());
            inTags.merge(level, 1, Integer::sum);
            note(low, level, ServedRulesetEval.WATCH, name, "tags");
        }
        row(out, "names in the title", inTitle);
        row(out, "names in a bullet point", inBullet);
        row(out, "names in the tags", inTags);

        Map<String, Integer> tagLevels = new HashMap<>();
        Map<String, List<String>> heldTags = new LinkedHashMap<>();
        for (String tag : lines(TAGS)) {
            ObjectNode listing = JsonNodeFactory.instance.objectNode().put("marketplace", "ETSY").put("title", "Unisex Shirt").put("product_type", "SHIRT");
            listing.putArray("tags").add(tag);
            ServedRulesetEval.Outcome outcome = check(ruleset, scanner, listing);
            String level = at(outcome, "tags[0]", 0, tag.length());
            tagLevels.merge(level, 1, Integer::sum);
            if (!level.equals(ServedRulesetEval.OK)) {
                String marks = String.join(", ", outcome.findings().stream().filter(finding -> finding.risk() != RiskLevel.LOW
                        && finding.evidence().field().equals("tags[0]")).map(finding -> finding.evidence().matchedMark()).distinct().toList());
                heldTags.computeIfAbsent(level, key -> new ArrayList<>()).add(tag + " [" + marks + "]");
            }
        }
        row(out, "usual Etsy tags, each alone", tagLevels);

        out.append("\n- clean rows one level worse with the blank named: ").append(worse).append('\n');
        out.append("\n### The ten marks that hold the most clean listings\n\n| Mark | Field | Listings |\n|---|---|---:|\n");
        holding.entrySet().stream().sorted(Map.Entry.<String, Integer>comparingByValue(Comparator.reverseOrder()).thenComparing(Map.Entry.comparingByKey()))
                .limit(10).forEach(entry -> out.append("| ").append(entry.getKey()).append(" | ").append(entry.getValue()).append(" |\n"));
        out.append("\n### Names below the level asked of their place\n\n");
        low.forEach(line -> out.append("- ").append(line).append('\n'));
        out.append("\n### Tags held\n\n");
        new TreeMap<>(heldTags).forEach((level, tags) -> out.append("- ").append(level).append(": ").append(String.join("; ", tags)).append('\n'));
        return out.toString();
    }

    /** The clean listings of real length, to be timed one by one. */
    static List<ServedRulesetEval.Row> cleanRows(TrademarkRuleset ruleset) throws IOException {
        return RealCatalogEval.readJsonl(CLEAN).stream().map(node -> ServedRulesetEval.labelledRow(ruleset, node)).toList();
    }

    private static ServedRulesetEval.Outcome check(TrademarkRuleset ruleset, TrademarkScanner scanner, JsonNode node) {
        return ServedRulesetEval.check(scanner, ServedRulesetEval.labelledRow(ruleset, node));
    }

    /** What the seller reads about one span: the worst level of the findings that touch it. */
    private static String at(ServedRulesetEval.Outcome outcome, String field, int start, int end) {
        RiskLevel worst = RiskLevel.LOW;
        for (TrademarkFinding finding : outcome.findings()) {
            var evidence = finding.evidence();
            if (evidence.field().equals(field) && evidence.start() < end && evidence.end() > start
                    && finding.risk() != RiskLevel.LOW && worst != RiskLevel.HIGH) {
                worst = finding.risk();
            }
        }
        return worst == RiskLevel.HIGH ? ServedRulesetEval.NOW : worst == RiskLevel.MEDIUM ? ServedRulesetEval.WATCH : ServedRulesetEval.OK;
    }

    private static void note(List<String> low, String level, String atLeast, String name, String place) {
        if (ServedRulesetEval.LEVELS.indexOf(level) > ServedRulesetEval.LEVELS.indexOf(atLeast)) {
            low.add(name + " (" + place + "): " + level);
        }
    }

    private static void row(StringBuilder out, String set, Map<String, Integer> levels) {
        out.append("| ").append(set).append(" | ").append(levels.values().stream().mapToInt(Integer::intValue).sum());
        ServedRulesetEval.LEVELS.forEach(level -> out.append(" | ").append(levels.getOrDefault(level, 0)));
        out.append(" |\n");
    }

    private static String base(String field) {
        int index = field.indexOf('[');
        return index < 0 ? field : field.substring(0, index);
    }

    private static List<String> lines(String file) throws IOException {
        try (var in = RealLengthSets.class.getResourceAsStream("/matching/" + file)) {
            if (in == null) {
                throw new IllegalStateException("missing evaluation set on the classpath: " + file);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8).lines().map(String::strip)
                    .filter(line -> !line.isEmpty() && !line.startsWith("#")).toList();
        }
    }
}
