package com.thanhdatpb.listingguard.trademark;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class Heldout2027IntegrityTest {
    private static final String RESOURCE = "/matching/heldout-2027-01.v2.jsonl";

    @Test
    void frozenFileHash() throws Exception {
        try (InputStream input = getClass().getResourceAsStream(RESOURCE)) {
            byte[] canonicalBytes = new String(input.readAllBytes(), StandardCharsets.UTF_8)
                    .replace("\r\n", "\n").getBytes(StandardCharsets.UTF_8);
            assertEquals("a49d13bb32103aeb4f7eebd1931251ef2220c8a9aa43215456220042096357f7",
                    HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(canonicalBytes)));
        }
    }

    @Test
    void neutralFieldsDoNotLeakLabels() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        Map<String, Map<String, Integer>> counts = new HashMap<>();
        Map<String, Set<String>> levels = new HashMap<>();
        try (InputStream input = getClass().getResourceAsStream(RESOURCE)) {
            for (String line : new String(input.readAllBytes(), StandardCharsets.UTF_8).split("\\R")) {
                if (line.isBlank()) continue;
                JsonNode row = mapper.readTree(line);
                for (String field : new String[]{"bullets", "description", "brand"}) {
                    String key = field + ":" + row.get(field).toString();
                    counts.computeIfAbsent(key, ignored -> new HashMap<>())
                            .merge(row.get("expected_level").asText(), 1, Integer::sum);
                    levels.computeIfAbsent(key, ignored -> new HashSet<>())
                            .add(row.get("expected_level").asText());
                }
            }
        }
        for (var entry : counts.entrySet()) {
            int total = entry.getValue().values().stream().mapToInt(Integer::intValue).sum();
            assertTrue(total <= 5 || levels.get(entry.getKey()).size() > 1, entry.getKey());
        }
    }

    @Test
    void corePhrasesAndProductsAreDistributed() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        Map<String, Set<String>> cores = new HashMap<>();
        Map<String, Map<String, Integer>> products = new HashMap<>();
        Map<String, Integer> phraseUse = new HashMap<>();
        try (InputStream input = getClass().getResourceAsStream(RESOURCE)) {
            for (String line : new String(input.readAllBytes(), StandardCharsets.UTF_8).split("\\R")) {
                if (line.isBlank()) continue;
                JsonNode row = mapper.readTree(line);
                String kind = row.get("case_type").asText();
                String core = row.get("core_phrase").asText();
                String product = row.get("product_type").asText();
                cores.computeIfAbsent(kind, ignored -> new HashSet<>()).add(core);
                phraseUse.merge(core, 1, Integer::sum);
                products.computeIfAbsent(kind, ignored -> new HashMap<>()).merge(product, 1, Integer::sum);
            }
        }
        for (String kind : cores.keySet()) {
            assertTrue(cores.get(kind).size() >= 10, kind + " distinct core phrases");
            Map<String, Integer> spread = products.get(kind);
            int total = spread.values().stream().mapToInt(Integer::intValue).sum();
            assertTrue(spread.size() >= 4, kind + " product types");
            assertTrue(spread.values().stream().allMatch(count -> count * 5 <= total * 2),
                    kind + " exceeds 40% on one product");
        }
        assertTrue(phraseUse.values().stream().allMatch(count -> count <= 2));
    }

    @Test
    void sameNormalizedPatternInCaseFamilyHasOneLabel() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        Map<String, String> labelsByPattern = new HashMap<>();
        try (InputStream input = getClass().getResourceAsStream(RESOURCE)) {
            for (String line : new String(input.readAllBytes(), StandardCharsets.UTF_8).split("\\R")) {
                if (line.isBlank()) continue;
                JsonNode row = mapper.readTree(line);
                String kind = row.get("case_type").asText();
                String family = kind.contains("nickname") ? "nickname" : kind;
                String core = row.get("core_phrase").asText().toLowerCase(java.util.Locale.ROOT);
                String product = row.get("product_type").asText().toLowerCase(java.util.Locale.ROOT);
                String listing = (row.get("title").asText() + "|" + row.get("image_text").asText()
                        + "|" + row.get("search_terms").asText()).toLowerCase(java.util.Locale.ROOT);
                String pattern = family + "|" + listing.replace(core, "<core>")
                        .replace(product, "").replaceAll("\\s+", " ").trim();
                String previous = labelsByPattern.putIfAbsent(pattern, row.get("expected_level").asText());
                assertTrue(previous == null || previous.equals(row.get("expected_level").asText()),
                        "Conflicting labels for " + pattern);
            }
        }
    }
}