package com.thanhdatpb.listingguard.trademark.catalog;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.thanhdatpb.listingguard.trademark.normalize.TextNormalizer;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;

/** Immutable, provenance-carrying lookup for the packaged Wikidata CC0 snapshot. */
public final class FamousEntitySnapshot implements FamousEntityLookup {

    public static final String DEFAULT_RESOURCE = "matching/famous-entities.v2.jsonl.gz";
    private static final String SOURCE_PREFIX = "https://www.wikidata.org/wiki/";
    private static final Pattern WIKIDATA_ID = Pattern.compile("Q[1-9][0-9]*");
    private static final ObjectMapper JSON = new ObjectMapper();

    private final Map<String, List<FamousEntity>> byNormalizedForm;
    private final String version;
    private final String sha256;
    private final int entityCount;

    private FamousEntitySnapshot(
            Map<String, List<FamousEntity>> byNormalizedForm, String version, String sha256, int entityCount) {
        this.byNormalizedForm = Map.copyOf(byNormalizedForm);
        this.version = version;
        this.sha256 = sha256;
        this.entityCount = entityCount;
    }

    public static FamousEntitySnapshot loadClasspath(String resource, TextNormalizer normalizer) {
        Objects.requireNonNull(resource, "resource");
        InputStream input = FamousEntitySnapshot.class.getClassLoader().getResourceAsStream(resource);
        if (input == null) {
            throw new IllegalStateException("Bundled famous-entity snapshot is missing: " + resource);
        }
        try (input) {
            return load(input, normalizer);
        } catch (IOException e) {
            throw new IllegalStateException("Cannot read bundled famous-entity snapshot: " + resource, e);
        }
    }

    public static FamousEntitySnapshot load(InputStream input, TextNormalizer normalizer) throws IOException {
        Objects.requireNonNull(input, "input");
        Objects.requireNonNull(normalizer, "normalizer");
        byte[] content = input.readAllBytes();
        String text = new String(isGzip(content) ? gunzip(content) : content, StandardCharsets.UTF_8);
        Map<String, FamousEntity> byId = new LinkedHashMap<>();
        Map<String, LinkedHashMap<String, FamousEntity>> index = new LinkedHashMap<>();
        String snapshotVersion = null;
        int lineNumber = 0;
        for (String line : text.split("\\R")) {
            lineNumber++;
            if (line.isBlank()) {
                continue;
            }
            JsonNode row = JSON.readTree(line);
            String id = requiredText(row, "wikidata_id", lineNumber);
            if (!WIKIDATA_ID.matcher(id).matches()) {
                throw invalid(lineNumber, "invalid Wikidata QID");
            }
            String label = requiredText(row, "label", lineNumber);
            String kindText = requiredText(row, "kind", lineNumber);
            String sourceUrl = requiredText(row, "source_url", lineNumber);
            String retrievedDateText = requiredText(row, "retrieved_date", lineNumber);
            String version = requiredText(row, "snapshot_version", lineNumber);
            if (!sourceUrl.equals(SOURCE_PREFIX + id)) {
                throw invalid(lineNumber, "source_url does not match wikidata_id");
            }
            if (!"CC0-1.0".equals(requiredText(row, "license", lineNumber))) {
                throw invalid(lineNumber, "license is not CC0-1.0");
            }
            if (snapshotVersion == null) {
                snapshotVersion = version;
            } else if (!snapshotVersion.equals(version)) {
                throw invalid(lineNumber, "snapshot_version differs from earlier rows");
            }
            LocalDate retrievedDate;
            FamousEntity.Kind kind;
            try {
                retrievedDate = LocalDate.parse(retrievedDateText);
                kind = FamousEntity.Kind.valueOf(kindText);
            } catch (IllegalArgumentException e) {
                throw invalid(lineNumber, "invalid retrieved_date or kind", e);
            }
            String normalizedLabel = normalizer.normalizeMark(label);
            if (normalizedLabel.isEmpty()) {
                throw invalid(lineNumber, "label normalizes to an empty form");
            }
            List<String> aliases = readAliases(row, lineNumber);
            List<String> normalizedAliases = aliases.stream()
                    .map(normalizer::normalizeMark)
                    .filter(alias -> !alias.isEmpty() && !alias.equals(normalizedLabel))
                    .distinct()
                    .toList();
            // the finer kind of the list v3 (film, shop, drink); null in a list without it
            String type = row.path("type").isTextual() ? row.path("type").asText() : null;
            FamousEntity entity = new FamousEntity(id, label, normalizedLabel, aliases, normalizedAliases, kind,
                    version, sourceUrl, retrievedDate, type);
            if (byId.putIfAbsent(id, entity) != null) {
                throw invalid(lineNumber, "duplicate Wikidata QID " + id);
            }
            addToIndex(index, normalizedLabel, entity);
            normalizedAliases.forEach(alias -> addToIndex(index, alias, entity));
        }
        if (byId.isEmpty() || snapshotVersion == null) {
            throw new IOException("Wikidata snapshot has no entities");
        }
        Map<String, List<FamousEntity>> frozenIndex = new LinkedHashMap<>();
        index.forEach((form, entities) -> frozenIndex.put(form, List.copyOf(entities.values())));
        return new FamousEntitySnapshot(frozenIndex, snapshotVersion, sha256(content), byId.size());
    }

    private static boolean isGzip(byte[] content) {
        return content.length > 2 && content[0] == (byte) 0x1f && content[1] == (byte) 0x8b;
    }

    private static byte[] gunzip(byte[] content) throws IOException {
        try (InputStream in = new GZIPInputStream(new ByteArrayInputStream(content))) {
            return in.readAllBytes();
        }
    }

    public String version() {
        return version;
    }

    /** The labels of one word, or of one word after an article such as "the" (ADR-134). Aliases do not count: a rule that reads labels matches none. */
    public Set<String> singleWordLabels(Set<String> articles) {
        Set<String> words = new HashSet<>();
        byNormalizedForm.forEach((form, entities) -> {
            if (entities.stream().anyMatch(entity -> entity.normalizedLabel().equals(form))) {
                String[] tokens = form.split(" ");
                if (tokens.length == 1) {
                    words.add(tokens[0]);
                } else if (tokens.length == 2 && articles.contains(tokens[0])) {
                    words.add(tokens[1]);
                }
            }
        });
        return words;
    }

    public String sha256() {
        return sha256;
    }

    /** Only canonical labels qualify for alternate spellings. */
    public void forEachLabel(java.util.function.Consumer<String> accept) {
        byNormalizedForm.forEach((form, rows) -> {
            if (rows.stream().anyMatch(row -> row.normalizedLabel().equals(form))) {
                accept.accept(form);
            }
        });
    }

    public int entityCount() {
        return entityCount;
    }

    @Override
    public Map<String, List<FamousEntity>> findByNormalizedForms(Collection<String> normalizedForms) {
        Map<String, List<FamousEntity>> matches = new LinkedHashMap<>();
        if (normalizedForms == null || normalizedForms.isEmpty()) {
            return matches;
        }
        for (String form : new LinkedHashSet<>(normalizedForms)) {
            if (form == null || form.isEmpty()) {
                continue;
            }
            List<FamousEntity> entities = byNormalizedForm.get(form);
            if (entities != null) {
                matches.put(form, entities);
            }
        }
        return Map.copyOf(matches);
    }

    private static List<String> readAliases(JsonNode row, int lineNumber) throws IOException {
        JsonNode aliasesNode = row.path("aliases");
        if (!aliasesNode.isArray()) {
            throw invalid(lineNumber, "aliases must be an array");
        }
        List<String> aliases = new ArrayList<>();
        for (JsonNode aliasNode : aliasesNode) {
            if (!aliasNode.isTextual()) {
                throw invalid(lineNumber, "aliases must contain only strings");
            }
            String alias = aliasNode.asText().strip();
            if (!alias.isEmpty()) {
                aliases.add(alias);
            }
        }
        return List.copyOf(aliases);
    }

    private static String requiredText(JsonNode row, String field, int lineNumber) throws IOException {
        JsonNode value = row.path(field);
        if (!value.isTextual() || value.asText().isBlank()) {
            throw invalid(lineNumber, field + " is required");
        }
        return value.asText().strip();
    }

    private static void addToIndex(
            Map<String, LinkedHashMap<String, FamousEntity>> index, String form, FamousEntity entity) {
        index.computeIfAbsent(form, ignored -> new LinkedHashMap<>()).putIfAbsent(entity.wikidataId(), entity);
    }

    private static IOException invalid(int lineNumber, String message) {
        return new IOException("Invalid Wikidata snapshot row " + lineNumber + ": " + message);
    }

    private static IOException invalid(int lineNumber, String message, Exception cause) {
        return new IOException("Invalid Wikidata snapshot row " + lineNumber + ": " + message, cause);
    }

    private static String sha256(byte[] content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is unavailable", e);
        }
    }
}
