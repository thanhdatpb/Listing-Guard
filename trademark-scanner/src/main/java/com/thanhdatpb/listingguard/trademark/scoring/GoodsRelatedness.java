package com.thanhdatpb.listingguard.trademark.scoring;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;

/**
 * Deterministic R1-R6 goods relatedness for the package-B scorer.
 *
 * <p>The catalog file is the source of product-to-class mappings and the class matrix. The rule
 * order is deliberately explicit: a product named by goods text, a famous mark, or a same-class
 * record cannot be weakened by a broad merch-group floor. Class 35 featuring text has its own
 * value so the scorer can explain that result separately from a direct goods-text hit.</p>
 */
public final class GoodsRelatedness {

    public static final String RESOURCE = "/matching/goods-relatedness.v1.json";
    public static final String NICE_RESOURCE = "/matching/nice-class-pod.v1.json";
    public static final double SAME_CLASS = 1.0;
    public static final double GOODS_TEXT = 1.0;
    public static final double FAMOUS_MARK = 1.0;
    public static final double CLASS_35_FEATURING = 0.85;
    public static final double MERCH_GROUP_FLOOR = 0.5;
    public static final double DEFAULT = 0.15;
    public static final Set<Integer> MERCH_GROUP = Set.of(9, 14, 16, 18, 21, 24, 25, 26, 28);

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Pattern FEATURING = Pattern.compile("\\bfeatur(?:e|es|ed|ing)\\b");

    private final Map<String, Set<Integer>> productClasses;
    private final Map<String, Set<String>> productTerms;
    private final Map<Integer, Map<Integer, Double>> matrix;

    public enum Rule {
        R1_SAME_CLASS,
        R2_GOODS_TEXT,
        R3_FAMOUS_MARK,
        R4_MERCH_GROUP,
        R5_CLASS_35_FEATURING,
        R6_DEFAULT
    }

    public record Result(double value, Rule rule) {
        public Result {
            if (value < 0.0 || value > 1.0) {
                throw new IllegalArgumentException("relatedness must be between 0 and 1");
            }
            if (rule == null) {
                throw new NullPointerException("rule");
            }
        }
    }

    /** Loads the immutable package-B catalog from the application classpath. */
    public GoodsRelatedness() {
        this(readResource(), readResource(NICE_RESOURCE));
    }

    /** Parses the catalog file; useful for deterministic fixture tests and import validation. */
    public GoodsRelatedness(String jsonText) {
        this(jsonText, readResource(NICE_RESOURCE));
    }

    private GoodsRelatedness(String goodsJson, String niceClassJson) {
        try {
            JsonNode goodsRoot = JSON.readTree(goodsJson);
            JsonNode niceRoot = JSON.readTree(niceClassJson);
            productClasses = parseNiceProductClasses(niceRoot.path("items"));
            productTerms = parseProductTerms(niceRoot.path("items"), productClasses.keySet());
            matrix = parseMatrix(goodsRoot.path("matrix"));
        } catch (IOException | RuntimeException e) {
            throw new IllegalArgumentException("Invalid goods-relatedness catalog", e);
        }
    }

    /** Nice classes for the supplied product type, using the catalog's case-insensitive keys and small POD aliases. */
    public Set<Integer> classesForProductType(String productType) {
        String key = canonicalProductType(productType);
        return productClasses.getOrDefault(key, Set.of());
    }

    /** The rule and weight used for a mark record. */
    public Result evaluate(String productType, Collection<Integer> markClasses, String goodsText, boolean famous) {
        Set<Integer> listingClasses = classesForProductType(productType);
        Set<Integer> classes = markClasses == null ? Set.of() : new LinkedHashSet<>(markClasses);
        String text = normalize(goodsText);

        if (!Collections.disjoint(listingClasses, classes)) {
            return new Result(SAME_CLASS, Rule.R1_SAME_CLASS);
        }
        if (famous) {
            return new Result(FAMOUS_MARK, Rule.R3_FAMOUS_MARK);
        }
        if (classes.contains(35) && featuringProduct(text, productType)) {
            return new Result(CLASS_35_FEATURING, Rule.R5_CLASS_35_FEATURING);
        }
        if (namesProduct(text, productType)) {
            return new Result(GOODS_TEXT, Rule.R2_GOODS_TEXT);
        }

        double merchValue = merchGroupValue(listingClasses, classes);
        if (merchValue > 0.0) {
            return new Result(merchValue, Rule.R4_MERCH_GROUP);
        }
        return new Result(DEFAULT, Rule.R6_DEFAULT);
    }

    public double relatedness(String productType, Collection<Integer> markClasses, String goodsText, boolean famous) {
        return evaluate(productType, markClasses, goodsText, famous).value();
    }

    /** Returns the canonical key used by the catalog, including the ruleset's common short names. */
    public String canonicalProductType(String productType) {
        String key = normalize(productType).replace('-', ' ');
        key = key.replaceAll("\\s+", " ").strip();
        if (key.equals("shirt") || key.equals("tee") || key.equals("tshirt") || key.equals("t shirt")) {
            return "tshirt";
        }
        if (key.equals("mug") || key.equals("coffee mug") || key.equals("cup")) {
            return "mug";
        }
        if (key.equals("phone case") || key.equals("phonecase") || key.equals("cell phone case")) {
            return "phone_case";
        }
        if (key.equals("tote bag") || key.equals("tote")) {
            return "tote_bag";
        }
        return switch (key) {
            case "t shirt", "t shirts" -> "tshirt";
            case "hoodie", "hoodies" -> "hoodie";
            case "poster", "posters" -> "poster";
            case "sticker", "stickers" -> "sticker";
            default -> key.replace(' ', '_');
        };
    }

    private double merchGroupValue(Set<Integer> listingClasses, Set<Integer> markClasses) {
        if (listingClasses.isEmpty()) {
            return 0.0;
        }
        double best = 0.0;
        for (int listingClass : listingClasses) {
            Map<Integer, Double> row = matrix.getOrDefault(listingClass, Map.of());
            for (int markClass : markClasses) {
                if (MERCH_GROUP.contains(markClass) && MERCH_GROUP.contains(listingClass)) {
                    best = Math.max(best, Math.max(MERCH_GROUP_FLOOR, row.getOrDefault(markClass, MERCH_GROUP_FLOOR)));
                }
            }
        }
        return best;
    }

    private boolean featuringProduct(String goodsText, String productType) {
        return FEATURING.matcher(goodsText).find() && namesProduct(goodsText, productType);
    }

    private boolean namesProduct(String goodsText, String productType) {
        if (goodsText.isBlank()) {
            return false;
        }
        String key = canonicalProductType(productType);
        Set<String> terms = productTerms.getOrDefault(key, Set.of());
        for (String term : terms) {
            if (wholePhrase(goodsText, term)) {
                return true;
            }
        }
        return false;
    }

    private static boolean wholePhrase(String text, String term) {
        String expression = "(?:^|\\s)" + Pattern.quote(term) + "(?:$|\\s)";
        return Pattern.compile(expression).matcher(text).find();
    }

    private static String normalize(String text) {
        if (text == null) {
            return "";
        }
        return text.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", " ").replaceAll("\\s+", " ").strip();
    }

    private static Map<String, Set<Integer>> parseNiceProductClasses(JsonNode items) {
        Map<String, Set<Integer>> result = new LinkedHashMap<>();
        for (JsonNode item : items) {
            String key = catalogKey(item.path("product_type").asText());
            Set<Integer> classes = new LinkedHashSet<>();
            item.path("primary_classes").forEach(value -> classes.add(parseClass(value.asText())));
            if (!classes.isEmpty()) {
                result.merge(key, Set.copyOf(classes), (left, right) -> {
                    Set<Integer> merged = new LinkedHashSet<>(left);
                    merged.addAll(right);
                    return Set.copyOf(merged);
                });
            }
        }
        return Map.copyOf(result);
    }

    private static Map<String, Set<String>> parseProductTerms(JsonNode items, Set<String> productTypes) {
        Map<String, Set<String>> result = new LinkedHashMap<>();
        for (JsonNode item : items) {
            String type = item.path("product_type").asText();
            String key = catalogKey(type);
            Set<String> terms = new LinkedHashSet<>();
            terms.addAll(defaultTerms(key, type));
            item.path("idm_examples").forEach(example -> terms.add(normalize(example.path("description").asText())));
            result.computeIfAbsent(key, ignored -> new LinkedHashSet<>()).addAll(terms);
        }
        // The compact product_types object is authoritative for the aliases used by the scorer.
        for (String key : productTypes) {
            result.computeIfAbsent(key, ignored -> new LinkedHashSet<>()).addAll(defaultTerms(key, key));
        }
        Map<String, Set<String>> immutable = new TreeMap<>();
        result.forEach((key, terms) -> immutable.put(key, Set.copyOf(terms)));
        return Map.copyOf(immutable);
    }

    private static Set<String> defaultTerms(String key, String displayType) {
        Set<String> terms = new LinkedHashSet<>();
        String normalized = normalize(displayType);
        if (!normalized.isBlank()) {
            terms.add(normalized);
        }
        switch (key) {
            case "tshirt" -> terms.addAll(List.of("t shirt", "t shirts", "t-shirt", "t-shirts", "shirt", "shirts", "tee", "tees", "clothing", "apparel"));
            case "hoodie" -> terms.addAll(List.of("hoodie", "hoodies", "hooded sweatshirt", "hooded sweatshirts"));
            case "mug" -> terms.addAll(List.of("mug", "mugs", "coffee mug", "coffee mugs"));
            case "poster" -> terms.addAll(List.of("poster", "posters", "wall art"));
            case "sticker" -> terms.addAll(List.of("sticker", "stickers"));
            case "phone_case" -> terms.addAll(List.of("phone case", "phone cases", "cell phone case", "cell phone cases"));
            case "tote_bag" -> terms.addAll(List.of("tote bag", "tote bags"));
            default -> { }
        }
        return terms.stream().map(GoodsRelatedness::normalize).filter(term -> !term.isBlank()).collect(java.util.stream.Collectors.toCollection(LinkedHashSet::new));
    }

    private static String catalogKey(String displayType) {
        String key = normalize(displayType);
        if (key.equals("t shirt")) {
            return "tshirt";
        }
        if (key.equals("ceramic mug")) {
            return "mug";
        }
        return key.replace(' ', '_');
    }

    private static Map<Integer, Map<Integer, Double>> parseMatrix(JsonNode node) {
        Map<Integer, Map<Integer, Double>> result = new LinkedHashMap<>();
        node.fields().forEachRemaining(row -> {
            int listingClass = parseClass(row.getKey());
            Map<Integer, Double> values = new LinkedHashMap<>();
            row.getValue().fields().forEachRemaining(cell -> {
                if (cell.getValue().isNumber()) {
                    values.put(parseClass(cell.getKey()), cell.getValue().doubleValue());
                }
            });
            result.put(listingClass, Map.copyOf(values));
        });
        return Map.copyOf(result);
    }

    private static int parseClass(String value) {
        return Integer.parseInt(value.replaceFirst("^0+(?!$)", ""));
    }

    private static String readResource() {
        return readResource(RESOURCE);
    }

    private static String readResource(String resource) {
        try (InputStream in = GoodsRelatedness.class.getResourceAsStream(resource)) {
            if (in == null) {
                throw new IllegalStateException("Missing goods-relatedness resource: " + resource);
            }
            return new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read " + resource, e);
        }
    }
}
