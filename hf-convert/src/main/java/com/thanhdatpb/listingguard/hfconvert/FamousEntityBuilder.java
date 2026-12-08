package com.thanhdatpb.listingguard.hfconvert;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.thanhdatpb.listingguard.trademark.catalog.FamousEntity;
import com.thanhdatpb.listingguard.trademark.catalog.load.CatalogImport;
import com.thanhdatpb.listingguard.trademark.catalog.load.DataBundleManifest;
import com.thanhdatpb.listingguard.trademark.normalize.TextNormalizer;
import java.io.BufferedWriter;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Offline builder for the Wikidata CC0 famous-entity dataset (ADR-093 section 3).
 *
 * <p>Uses a pinned SPARQL query, filters out common words that would reintroduce FP noise (ADR-088), writes
 * {@code famous_entity.jsonl}, records a build report with filtered common words, and creates or updates
 * {@code manifest.yaml} ({@code listing-guard/data-bundle/v1}).
 */
public final class FamousEntityBuilder {

    public static final String WIKIDATA_SPARQL_ENDPOINT = "https://query.wikidata.org/sparql";
    public static final String WIKIDATA_LICENSE = "CC0-1.0 (Wikidata structured data)";
    public static final String WIKIDATA_TERMS_URL = "https://www.wikidata.org/wiki/Wikidata:Licensing";

    public static final String PINNED_SPARQL_QUERY = """
            SELECT ?item ?itemLabel ?kind (GROUP_CONCAT(DISTINCT ?alt; separator="|") AS ?aliases)
            WHERE {
              VALUES (?class ?kind) {
                (wd:Q431289 "BRAND")
                (wd:Q167270 "BRAND")
                (wd:Q95074 "CHARACTER")
                (wd:Q196600 "FRANCHISE")
                (wd:Q4438121 "SPORTS_TEAM")
              }
              ?item wdt:P31/wdt:P279* ?class .
              ?item wikibase:sitelinks ?links . FILTER(?links >= 15)
              OPTIONAL { ?item skos:altLabel ?alt . FILTER(LANG(?alt) = "en") }
              SERVICE wikibase:label { bd:serviceParam wikibase:language "en" . }
            }
            GROUP BY ?item ?itemLabel ?kind
            ORDER BY ?item
            """;

    public static final String QUERY_SHA256 = CatalogImport.sha256(PINNED_SPARQL_QUERY.getBytes(StandardCharsets.UTF_8));
    private static final ObjectMapper JSON = new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT);

    public record BuildReport(
            String bundleVersion,
            String catalogVersion,
            String dumpDate,
            String querySha256,
            String wordlistSha256,
            long inputBindings,
            long entitiesWritten,
            long commonWordsSkipped,
            List<String> filteredCommonWords,
            String outputFile,
            String outputSha256) {

        public String toJson() {
            try {
                return JSON.writeValueAsString(this);
            } catch (IOException e) {
                throw new IllegalStateException("Cannot serialize famous-entity build report", e);
            }
        }
    }

    private final TextNormalizer normalizer;

    public FamousEntityBuilder(TextNormalizer normalizer) {
        this.normalizer = normalizer;
    }

    public static String fetchSparqlJson(HttpClient client, URI endpoint) throws IOException, InterruptedException {
        String body = "query=" + URLEncoder.encode(PINNED_SPARQL_QUERY, StandardCharsets.UTF_8);
        HttpRequest request = HttpRequest.newBuilder(endpoint)
                .timeout(Duration.ofSeconds(60))
                .header("Accept", "application/sparql-results+json")
                .header("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
                .header("User-Agent", "ListingGuard-FamousEntityBuilder/1.0")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (response.statusCode() != 200) {
            throw new HfConvertException("Wikidata SPARQL returned HTTP " + response.statusCode());
        }
        return response.body();
    }

    public BuildReport buildFromSparqlJson(
            String sparqlJson,
            Path bundleDir,
            String bundleVersion,
            String catalogVersion,
            LocalDate dumpDate,
            Set<String> commonWords,
            String wordlistSha256) throws IOException {

        JsonNode root = JSON.readTree(sparqlJson);
        JsonNode bindings = root.path("results").path("bindings");
        if (!bindings.isArray()) {
            throw new HfConvertException("Invalid SPARQL JSON: missing results.bindings array");
        }

        Set<String> normalizedCommonWords = new TreeSet<>();
        if (commonWords != null) {
            for (String w : commonWords) {
                String n = normalizer.normalizeMark(w);
                if (!n.isEmpty()) {
                    normalizedCommonWords.add(n);
                }
            }
        }

        // Group bindings cleanly per QID so aliases/kinds across multiple bindings consolidate deterministically.
        Map<String, MutableEntity> byQid = new TreeMap<>();
        long inputCount = 0;
        for (JsonNode binding : bindings) {
            inputCount++;
            String qid = extractQid(binding.path("item").path("value").asText(""));
            String label = binding.path("itemLabel").path("value").asText("").strip();
            String kindText = binding.path("kind").path("value").asText("").strip();
            if (qid.isEmpty() || label.isEmpty() || label.equals(qid)) {
                continue;
            }
            FamousEntity.Kind kind = FamousEntity.Kind.valueOf(kindText.toUpperCase(Locale.ROOT));
            MutableEntity entity = byQid.computeIfAbsent(qid, id -> new MutableEntity(id, label, kind));
            String rawAliases = binding.path("aliases").path("value").asText("");
            if (!rawAliases.isBlank()) {
                for (String alias : rawAliases.split("\\|")) {
                    String trimmed = alias.strip();
                    if (!trimmed.isEmpty() && !trimmed.equals(label)) {
                        entity.aliases.add(trimmed);
                    }
                }
            }
        }

        Files.createDirectories(bundleDir);
        Path outFile = bundleDir.resolve("famous_entity.jsonl");
        Set<String> filteredCommon = new TreeSet<>();
        long written = 0;
        long skippedCommon = 0;

        try (BufferedWriter writer = Files.newBufferedWriter(outFile, StandardCharsets.UTF_8)) {
            for (MutableEntity entity : byQid.values()) {
                String normLabel = normalizer.normalizeMark(entity.label);
                if (normLabel.isEmpty()) {
                    continue;
                }
                if (normalizedCommonWords.contains(normLabel)) {
                    filteredCommon.add(normLabel);
                    skippedCommon++;
                    continue;
                }
                List<String> keptAliases = new ArrayList<>();
                List<String> keptNormAliases = new ArrayList<>();
                Set<String> seenNorm = new LinkedHashSet<>();
                seenNorm.add(normLabel);
                for (String alias : entity.aliases) {
                    String normAlias = normalizer.normalizeMark(alias);
                    if (normAlias.isEmpty()) {
                        continue;
                    }
                    if (normalizedCommonWords.contains(normAlias)) {
                        filteredCommon.add(normAlias);
                        continue;
                    }
                    if (seenNorm.add(normAlias)) {
                        keptAliases.add(alias);
                        keptNormAliases.add(normAlias);
                    }
                }

                ObjectNode row = JSON.createObjectNode();
                row.put("wikidata_id", entity.qid);
                row.put("label", entity.label);
                row.put("normalized_label", normLabel);
                ArrayNode aliasArray = row.putArray("aliases");
                keptAliases.forEach(aliasArray::add);
                ArrayNode normAliasArray = row.putArray("normalized_aliases");
                keptNormAliases.forEach(normAliasArray::add);
                row.put("kind", entity.kind.name());
                row.put("bundle_version", bundleVersion);
                writer.write(JSON.writeValueAsString(row).replace("\r", "").replace("\n", ""));
                writer.write('\n');
                written++;
            }
        }

        byte[] outputBytes = Files.readAllBytes(outFile);
        String outSha = CatalogImport.sha256(outputBytes);
        updateManifest(bundleDir, bundleVersion, catalogVersion, dumpDate, outSha, written, sparqlJson);

        BuildReport report = new BuildReport(
                bundleVersion,
                catalogVersion,
                dumpDate.toString(),
                QUERY_SHA256,
                wordlistSha256,
                inputCount,
                written,
                skippedCommon,
                List.copyOf(filteredCommon),
                "famous_entity.jsonl",
                outSha);
        Files.writeString(bundleDir.resolve("famous-entity.report.json"), report.toJson(), StandardCharsets.UTF_8);
        return report;
    }

    private static void updateManifest(
            Path bundleDir,
            String bundleVersion,
            String catalogVersion,
            LocalDate dumpDate,
            String outputSha,
            long rows,
            String sparqlJson) throws IOException {

        Path manifestPath = bundleDir.resolve(DataBundleManifest.MANIFEST_FILE);
        String sourceSha = CatalogImport.sha256(sparqlJson.getBytes(StandardCharsets.UTF_8));
        DataBundleManifest.Source wikidataSource = new DataBundleManifest.Source(
                "wikidata_cc0",
                "Wikidata famous entities (pinned SPARQL)",
                WIKIDATA_TERMS_URL,
                dumpDate + "-" + QUERY_SHA256.substring(0, 12),
                WIKIDATA_LICENSE,
                dumpDate,
                sourceSha);
        DataBundleManifest.BundleFile famousFile = new DataBundleManifest.BundleFile(
                DataBundleManifest.Role.FAMOUS_ENTITY,
                "famous_entity.jsonl",
                DataBundleManifest.FILE_FORMAT_JSONL_1,
                rows,
                outputSha);

        DataBundleManifest updated;
        if (Files.isRegularFile(manifestPath)) {
            DataBundleManifest existing = DataBundleManifest.load(bundleDir);
            Map<String, DataBundleManifest.Source> sources = new LinkedHashMap<>();
            existing.sources().forEach(s -> sources.put(s.key(), s));
            sources.put(wikidataSource.key(), wikidataSource);
            Map<DataBundleManifest.Role, DataBundleManifest.BundleFile> files = new LinkedHashMap<>();
            existing.files().forEach(f -> files.put(f.role(), f));
            files.put(famousFile.role(), famousFile);
            updated = new DataBundleManifest(
                    existing.format(),
                    existing.version(),
                    existing.catalogVersion(),
                    Instant.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS),
                    existing.embeddingModelId(),
                    List.copyOf(sources.values()),
                    List.copyOf(files.values()),
                    existing.codeVerification());
        } else {
            updated = new DataBundleManifest(
                    DataBundleManifest.FORMAT,
                    bundleVersion,
                    catalogVersion,
                    Instant.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS),
                    "none",
                    List.of(wikidataSource),
                    List.of(famousFile),
                    Map.of());
        }
        Files.writeString(manifestPath, updated.toYaml(), StandardCharsets.UTF_8);
    }

    private static String extractQid(String uri) {
        int slash = uri.lastIndexOf('/');
        String tail = slash >= 0 ? uri.substring(slash + 1) : uri;
        return tail.matches("Q[0-9]+") ? tail : "";
    }

    private static final class MutableEntity {
        final String qid;
        final String label;
        final FamousEntity.Kind kind;
        final Set<String> aliases = new TreeSet<>();

        MutableEntity(String qid, String label, FamousEntity.Kind kind) {
            this.qid = qid;
            this.label = label;
            this.kind = kind;
        }
    }
}
