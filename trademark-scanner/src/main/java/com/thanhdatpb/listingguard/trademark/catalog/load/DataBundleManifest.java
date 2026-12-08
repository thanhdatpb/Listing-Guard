package com.thanhdatpb.listingguard.trademark.catalog.load;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import com.fasterxml.jackson.dataformat.yaml.YAMLGenerator;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HexFormat;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Immutable data bundle manifest ({@code listing-guard/data-bundle/v1}, ADR-092/093).
 *
 * <p>Every source records URL, revision, license, retrieval date and SHA-256; every bundle file records its role,
 * format, row count and SHA-256. {@link #verifyFiles(Path)} verifies every file's SHA-256 and row count before any
 * database write happens.
 */
public record DataBundleManifest(
        String format,
        String version,
        String catalogVersion,
        Instant createdAt,
        String embeddingModelId,
        List<Source> sources,
        List<BundleFile> files,
        Map<String, String> codeVerification) {

    public static final String FORMAT = "listing-guard/data-bundle/v1";
    public static final String MANIFEST_FILE = "manifest.yaml";
    public static final String FILE_FORMAT_JSONL_1 = "jsonl-1";
    private static final int BUFFER_BYTES = 64 * 1024;
    private static final int MAX_VERSION_LEN = 64;

    private static final Set<String> TOP_KEYS = Set.of(
            "format", "version", "catalog_version", "created_at", "embedding_model_id",
            "sources", "files", "code_verification");
    private static final Set<String> SOURCE_KEYS = Set.of(
            "key", "name", "url", "revision", "license", "retrieved_at", "sha256");
    private static final Set<String> FILE_KEYS = Set.of("role", "path", "format", "rows", "sha256");

    private static final ObjectMapper YAML = new ObjectMapper(
            new YAMLFactory().disable(YAMLGenerator.Feature.WRITE_DOC_START_MARKER))
            .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    public enum Role {
        TM_TEXT_STATS("tm_text_stats"),
        TM_DISCLAIMER("tm_disclaimer"),
        TM_OWNER("tm_owner"),
        TM_OWNER_STATS("tm_owner_stats"),
        TM_GOODS("tm_goods"),
        TM_SERIAL_META("tm_serial_meta"),
        FAMOUS_ENTITY("famous_entity");

        private final String jsonValue;

        Role(String jsonValue) {
            this.jsonValue = jsonValue;
        }

        public String jsonValue() {
            return jsonValue;
        }

        public static Role fromJsonValue(String value) {
            for (Role role : values()) {
                if (role.jsonValue.equals(value)) {
                    return role;
                }
            }
            throw new CatalogFormatException("Unknown bundle file role '" + value + "'");
        }
    }

    public record Source(
            String key,
            String name,
            String url,
            String revision,
            String license,
            LocalDate retrievedAt,
            String sha256) {
    }

    public record BundleFile(
            Role role,
            String path,
            String format,
            long rows,
            String sha256) {
    }

    public DataBundleManifest {
        sources = List.copyOf(sources);
        files = List.copyOf(files);
        codeVerification = codeVerification == null ? Map.of() : Map.copyOf(codeVerification);
    }

    public BundleFile file(Role role) {
        return files.stream().filter(f -> f.role() == role).findFirst().orElse(null);
    }

    public String manifestSha256() {
        return CatalogImport.sha256(toYaml().getBytes(StandardCharsets.UTF_8));
    }

    public String toYaml() {
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("format", format);
        root.put("version", version);
        root.put("catalog_version", catalogVersion);
        root.put("created_at", createdAt.toString());
        root.put("embedding_model_id", embeddingModelId);
        List<Map<String, Object>> sourceList = new ArrayList<>();
        for (Source s : sources) {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("key", s.key());
            map.put("name", s.name());
            map.put("url", s.url());
            map.put("revision", s.revision());
            map.put("license", s.license());
            map.put("retrieved_at", s.retrievedAt().toString());
            map.put("sha256", s.sha256());
            sourceList.add(map);
        }
        root.put("sources", sourceList);
        List<Map<String, Object>> fileList = new ArrayList<>();
        for (BundleFile f : files) {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("role", f.role().jsonValue());
            map.put("path", f.path());
            map.put("format", f.format());
            map.put("rows", f.rows());
            map.put("sha256", f.sha256());
            fileList.add(map);
        }
        root.put("files", fileList);
        if (!codeVerification.isEmpty()) {
            root.put("code_verification", new TreeMap<>(codeVerification));
        }
        try {
            return YAML.writeValueAsString(root);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Cannot serialize data bundle manifest", e);
        }
    }

    public static DataBundleManifest load(Path bundleDir) {
        Path manifestPath = bundleDir.resolve(MANIFEST_FILE);
        if (!Files.isRegularFile(manifestPath)) {
            throw new CatalogFormatException("Bundle manifest not found at " + manifestPath);
        }
        try {
            return parse(Files.readString(manifestPath, StandardCharsets.UTF_8), manifestPath.toString());
        } catch (IOException e) {
            throw new CatalogFormatException("Cannot read bundle manifest " + manifestPath + ": " + e.getMessage());
        }
    }

    public static DataBundleManifest parse(String yamlContent, String sourceLabel) {
        JsonNode root;
        try {
            root = YAML.readTree(yamlContent);
        } catch (JsonProcessingException e) {
            throw new CatalogFormatException("Invalid bundle manifest YAML (" + sourceLabel + "): " + e.getOriginalMessage());
        }
        if (root == null || !root.isObject()) {
            throw new CatalogFormatException("Bundle manifest must be a YAML mapping (" + sourceLabel + ")");
        }
        rejectUnknownKeys(root, TOP_KEYS, sourceLabel);

        String format = requiredText(root, "format", sourceLabel);
        if (!FORMAT.equals(format)) {
            throw new CatalogFormatException("Bundle manifest format must be '" + FORMAT + "', got '" + format + "'");
        }
        String version = requiredText(root, "version", sourceLabel);
        if (!version.matches("[a-z0-9][a-z0-9._-]{0," + (MAX_VERSION_LEN - 1) + "}")) {
            throw new CatalogFormatException("Bundle version must match [a-z0-9][a-z0-9._-]{0,63}, got '" + version + "'");
        }
        String catalogVersion = requiredText(root, "catalog_version", sourceLabel);
        if (!catalogVersion.matches("[a-z0-9][a-z0-9._-]{0," + (MAX_VERSION_LEN - 1) + "}")) {
            throw new CatalogFormatException("Bundle catalog_version must match [a-z0-9][a-z0-9._-]{0,63}, got '" + catalogVersion + "'");
        }
        Instant createdAt = parseInstant(requiredText(root, "created_at", sourceLabel), sourceLabel);
        String embeddingModelId = requiredText(root, "embedding_model_id", sourceLabel);

        JsonNode sourcesNode = root.get("sources");
        if (sourcesNode == null || !sourcesNode.isArray() || sourcesNode.isEmpty()) {
            throw new CatalogFormatException("Bundle manifest requires non-empty 'sources' (" + sourceLabel + ")");
        }
        List<Source> sources = new ArrayList<>();
        for (int i = 0; i < sourcesNode.size(); i++) {
            JsonNode item = sourcesNode.get(i);
            String where = sourceLabel + " sources[" + i + "]";
            if (!item.isObject()) {
                throw new CatalogFormatException("Source entry must be an object in " + where);
            }
            rejectUnknownKeys(item, SOURCE_KEYS, where);
            String key = requiredText(item, "key", where);
            if (!key.matches("[a-z0-9][a-z0-9._-]{0,31}")) {
                throw new CatalogFormatException("Source key must match [a-z0-9][a-z0-9._-]{0,31}, got '" + key + "'");
            }
            if (sources.stream().anyMatch(other -> other.key().equals(key))) {
                throw new CatalogFormatException("Duplicate source key '" + key + "' in " + sourceLabel);
            }
            LocalDate retrievedAt = parseDate(requiredText(item, "retrieved_at", where), where);
            String sha = parseSha256(requiredText(item, "sha256", where), where);
            sources.add(new Source(
                    key,
                    requiredText(item, "name", where),
                    requiredText(item, "url", where),
                    requiredText(item, "revision", where),
                    requiredText(item, "license", where),
                    retrievedAt,
                    sha));
        }

        JsonNode filesNode = root.get("files");
        if (filesNode == null || !filesNode.isArray() || filesNode.isEmpty()) {
            throw new CatalogFormatException("Bundle manifest requires non-empty 'files' (" + sourceLabel + ")");
        }
        List<BundleFile> files = new ArrayList<>();
        Map<Role, String> seenRoles = new EnumMap<>(Role.class);
        for (int i = 0; i < filesNode.size(); i++) {
            JsonNode item = filesNode.get(i);
            String where = sourceLabel + " files[" + i + "]";
            if (!item.isObject()) {
                throw new CatalogFormatException("File entry must be an object in " + where);
            }
            rejectUnknownKeys(item, FILE_KEYS, where);
            Role role = Role.fromJsonValue(requiredText(item, "role", where));
            if (seenRoles.containsKey(role)) {
                throw new CatalogFormatException("Duplicate bundle file role '" + role.jsonValue() + "' in " + sourceLabel);
            }
            String path = validateRelativePath(requiredText(item, "path", where), where);
            if (files.stream().anyMatch(other -> other.path().equals(path))) {
                throw new CatalogFormatException("Duplicate bundle file path '" + path + "' in " + sourceLabel);
            }
            String fileFormat = requiredText(item, "format", where);
            if (!FILE_FORMAT_JSONL_1.equals(fileFormat)) {
                throw new CatalogFormatException("Unsupported file format '" + fileFormat + "' in " + where);
            }
            JsonNode rowsNode = item.get("rows");
            if (rowsNode == null || !rowsNode.isIntegralNumber() || !rowsNode.canConvertToLong() || rowsNode.longValue() < 0) {
                throw new CatalogFormatException("Field 'rows' must be a non-negative integer in " + where);
            }
            String sha = parseSha256(requiredText(item, "sha256", where), where);
            seenRoles.put(role, path);
            files.add(new BundleFile(role, path, fileFormat, rowsNode.longValue(), sha));
        }

        Map<String, String> codeVerification = new TreeMap<>();
        JsonNode verificationNode = root.get("code_verification");
        if (verificationNode != null && !verificationNode.isNull()) {
            if (!verificationNode.isObject()) {
                throw new CatalogFormatException("code_verification must be a mapping in " + sourceLabel);
            }
            for (Iterator<Map.Entry<String, JsonNode>> fields = verificationNode.fields(); fields.hasNext(); ) {
                Map.Entry<String, JsonNode> entry = fields.next();
                if (!entry.getValue().isTextual() || entry.getValue().asText().isBlank()) {
                    throw new CatalogFormatException("code_verification." + entry.getKey() + " must be a non-empty string");
                }
                codeVerification.put(entry.getKey(), entry.getValue().asText().trim());
            }
        }

        return new DataBundleManifest(format, version, catalogVersion, createdAt, embeddingModelId,
                sources, files, codeVerification);
    }

    /**
     * Verifies every file listed in this manifest: resolves cleanly under {@code bundleDir}, exists, matches SHA-256,
     * and matches the declared non-blank line count.
     */
    public void verifyFiles(Path bundleDir) {
        Path root = bundleDir.toAbsolutePath().normalize();
        for (BundleFile file : files) {
            Path resolved = resolvePath(root, file.path());
            if (!Files.isRegularFile(resolved)) {
                throw new CatalogFormatException("Bundle file missing for role " + file.role().jsonValue() + ": " + file.path());
            }
            FileStats stats = inspectJsonl(resolved, file.role().jsonValue());
            if (!file.sha256().equals(stats.sha256())) {
                throw new CatalogFormatException("Bundle file '" + file.path() + "' SHA-256 differs from manifest ("
                        + stats.sha256() + " vs expected " + file.sha256() + ")");
            }
            if (file.rows() != stats.rows()) {
                throw new CatalogFormatException("Bundle file '" + file.path() + "' row count differs from manifest ("
                        + stats.rows() + " vs expected " + file.rows() + ")");
            }
        }
    }

    public Path resolveFile(Path bundleDir, BundleFile file) {
        return resolvePath(bundleDir.toAbsolutePath().normalize(), file.path());
    }

    private static Path resolvePath(Path root, String relative) {
        Path resolved = root.resolve(relative).normalize();
        if (!resolved.startsWith(root) || resolved.equals(root)) {
            throw new CatalogFormatException("Bundle file path escapes bundle directory: " + relative);
        }
        return resolved;
    }

    private record FileStats(String sha256, long rows) {
    }

    private static FileStats inspectJsonl(Path file, String label) {
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
        long nonBlankRows = 0;
        try (InputStream raw = Files.newInputStream(file);
             DigestInputStream digested = new DigestInputStream(raw, digest);
             BufferedReader reader = new BufferedReader(
                     new java.io.InputStreamReader(digested, StandardCharsets.UTF_8.newDecoder()), BUFFER_BYTES)) {
            for (String line; (line = reader.readLine()) != null; ) {
                if (!line.isBlank()) {
                    nonBlankRows++;
                }
            }
            return new FileStats(HexFormat.of().formatHex(digest.digest()), nonBlankRows);
        } catch (IOException e) {
            throw new CatalogFormatException("Cannot read bundle file '" + label + "' at " + file + ": " + e.getMessage());
        }
    }

    private static void rejectUnknownKeys(JsonNode node, Set<String> allowed, String where) {
        for (Iterator<String> names = node.fieldNames(); names.hasNext(); ) {
            String name = names.next();
            if (!allowed.contains(name)) {
                throw new CatalogFormatException("Unknown key '" + name + "' in " + where);
            }
        }
    }

    private static String requiredText(JsonNode node, String key, String where) {
        JsonNode value = node.get(key);
        if (value == null || value.isNull() || !value.isValueNode() || value.asText().isBlank()) {
            throw new CatalogFormatException(where + " is missing required key '" + key + "'");
        }
        return value.asText().trim();
    }

    private static Instant parseInstant(String text, String where) {
        try {
            return Instant.parse(text);
        } catch (DateTimeParseException e) {
            throw new CatalogFormatException("created_at of " + where + " must be ISO-8601 UTC, got '" + text + "'");
        }
    }

    private static LocalDate parseDate(String text, String where) {
        try {
            return LocalDate.parse(text);
        } catch (DateTimeParseException e) {
            throw new CatalogFormatException("retrieved_at of " + where + " must be ISO date, got '" + text + "'");
        }
    }

    private static String parseSha256(String value, String where) {
        String lower = value.toLowerCase(Locale.ROOT);
        if (!lower.matches("[0-9a-f]{64}")) {
            throw new CatalogFormatException("sha256 of " + where + " must be 64 hex characters");
        }
        return lower;
    }

    private static String validateRelativePath(String path, String where) {
        if (path.startsWith("/") || path.contains("..") || path.contains("\\")
                || !path.matches("[A-Za-z0-9][A-Za-z0-9._/-]{0,127}")) {
            throw new CatalogFormatException("Invalid relative bundle path in " + where + ": '" + path + "'");
        }
        return path;
    }
}
