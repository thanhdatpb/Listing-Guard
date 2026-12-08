package com.thanhdatpb.listingguard.api.trademark;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.thanhdatpb.listingguard.trademark.catalog.load.CatalogFormatException;
import com.thanhdatpb.listingguard.trademark.catalog.load.DataBundleManifest;
import java.io.BufferedReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Date;
import java.sql.Timestamp;
import java.sql.Types;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Loads an immutable {@code listing-guard/data-bundle/v1} directory into PostgreSQL (ADR-092, ADR-093).
 *
 * <p>Verifies manifest syntax and every file's SHA-256 and line count before any database write. Streams JSONL files
 * in batches inside one transaction so bad rows leave nothing behind.
 */
@Component
public class DataBundleImporter {

    public enum Outcome { IMPORTED, ALREADY_IMPORTED }

    public record Result(
            Outcome outcome,
            long bundleId,
            DataBundleManifest manifest,
            Map<DataBundleManifest.Role, Long> rowsLoaded) {
    }

    private static final Logger log = LoggerFactory.getLogger(DataBundleImporter.class);
    private static final ObjectMapper JSON = new ObjectMapper().enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION);

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final TrademarkImportProperties properties;

    public DataBundleImporter(JdbcTemplate jdbc, TransactionTemplate transactions,
                              TrademarkImportProperties properties) {
        this.jdbc = jdbc;
        this.transactions = transactions;
        this.properties = properties;
    }

    public Result importBundle(Path bundleDir) {
        DataBundleManifest manifest = DataBundleManifest.load(bundleDir);
        manifest.verifyFiles(bundleDir);
        String manifestSha = manifest.manifestSha256();
        String verificationJson = toJson(manifest.codeVerification());
        Result result;
        try {
            result = transactions.execute(status -> importOrConfirm(bundleDir, manifest, manifestSha, verificationJson));
        } catch (DuplicateKeyException e) {
            result = transactions.execute(status -> importOrConfirm(bundleDir, manifest, manifestSha, verificationJson));
        }
        log.info("Trademark data bundle {} (catalog {}): {} ({} files)",
                manifest.version(), manifest.catalogVersion(), result.outcome(), manifest.files().size());
        return result;
    }

    private Result importOrConfirm(Path bundleDir, DataBundleManifest manifest, String manifestSha,
                                   String verificationJson) {
        List<Map<String, Object>> existing = jdbc.queryForList("""
                SELECT id, catalog_version, embedding_model_id, manifest_sha256
                FROM tm_data_bundle
                WHERE version = ?""", manifest.version());
        if (!existing.isEmpty()) {
            Map<String, Object> row = existing.get(0);
            if (!manifest.catalogVersion().equals(row.get("catalog_version"))
                    || !manifest.embeddingModelId().equals(row.get("embedding_model_id"))
                    || !manifestSha.equals(String.valueOf(row.get("manifest_sha256")).trim())) {
                throw new IllegalStateException("Data bundle version " + manifest.version()
                        + " exists with other content; bundle versions are immutable.");
            }
            return new Result(Outcome.ALREADY_IMPORTED, ((Number) row.get("id")).longValue(), manifest, Map.of());
        }

        long bundleId = jdbc.queryForObject("""
                INSERT INTO tm_data_bundle (version, catalog_version, created_at, embedding_model_id,
                                            manifest_sha256, code_verification)
                VALUES (?, ?, ?, ?, ?, ?::jsonb) RETURNING id""",
                Long.class,
                manifest.version(),
                manifest.catalogVersion(),
                Timestamp.from(manifest.createdAt()),
                manifest.embeddingModelId(),
                manifestSha,
                verificationJson);

        for (DataBundleManifest.Source source : manifest.sources()) {
            jdbc.update("""
                    INSERT INTO tm_data_bundle_source (bundle_id, source_key, name, url, revision,
                                                       license, retrieved_at, sha256)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?)""",
                    bundleId, source.key(), source.name(), source.url(), source.revision(),
                    source.license(), Date.valueOf(source.retrievedAt()), source.sha256());
        }

        Map<DataBundleManifest.Role, Long> loaded = new EnumMap<>(DataBundleManifest.Role.class);
        for (DataBundleManifest.BundleFile file : manifest.files()) {
            Path path = manifest.resolveFile(bundleDir, file);
            long count = loadFile(bundleId, file, path);
            loaded.put(file.role(), count);
        }
        return new Result(Outcome.IMPORTED, bundleId, manifest, Map.copyOf(loaded));
    }

    private long loadFile(long bundleId, DataBundleManifest.BundleFile file, Path path) {
        return switch (file.role()) {
            case TM_TEXT_STATS -> streamBatches(path, file.role().jsonValue(), batch -> insertTextStats(bundleId, batch));
            case TM_OWNER -> streamBatches(path, file.role().jsonValue(), batch -> insertOwners(bundleId, batch));
            case TM_OWNER_STATS -> streamBatches(path, file.role().jsonValue(), batch -> insertOwnerStats(bundleId, batch));
            case TM_DISCLAIMER -> streamBatches(path, file.role().jsonValue(), batch -> insertDisclaimers(bundleId, batch));
            case TM_GOODS -> streamBatches(path, file.role().jsonValue(), batch -> insertGoods(bundleId, batch));
            case TM_SERIAL_META -> streamBatches(path, file.role().jsonValue(), batch -> insertSerialMeta(bundleId, batch));
            case FAMOUS_ENTITY -> streamBatches(path, file.role().jsonValue(), batch -> insertFamousEntities(bundleId, batch));
        };
    }

    @FunctionalInterface
    private interface BatchConsumer {
        void accept(List<JsonNode> batch);
    }

    private long streamBatches(Path path, String role, BatchConsumer consumer) {
        int batchSize = Math.max(1, properties.batchSize());
        List<JsonNode> batch = new ArrayList<>(batchSize);
        long total = 0;
        try (BufferedReader reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
            long lineNo = 0;
            for (String line; (line = reader.readLine()) != null; ) {
                lineNo++;
                if (line.isBlank()) {
                    continue;
                }
                JsonNode node;
                try {
                    node = JSON.readTree(line);
                } catch (JsonProcessingException e) {
                    throw new CatalogFormatException(role + " line " + lineNo + ": invalid JSON");
                }
                if (node == null || !node.isObject()) {
                    throw new CatalogFormatException(role + " line " + lineNo + ": expected JSON object");
                }
                batch.add(node);
                total++;
                if (batch.size() >= batchSize) {
                    consumer.accept(batch);
                    batch.clear();
                }
            }
            if (!batch.isEmpty()) {
                consumer.accept(batch);
                batch.clear();
            }
            return total;
        } catch (IOException e) {
            throw new CatalogFormatException("Cannot read bundle file " + role + ": " + e.getMessage());
        }
    }

    private void insertTextStats(long bundleId, List<JsonNode> batch) {
        jdbc.batchUpdate("""
                INSERT INTO tm_text_stats (bundle_id, normalized, live_serial_count, distinct_owner_count,
                                           nice_class_count, dictionary_word, word_zipf, char_length,
                                           word_count, distinctiveness_tier, distinctiveness_reason)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""",
                batch, batch.size(), (ps, n) -> {
                    ps.setLong(1, bundleId);
                    ps.setString(2, reqText(n, "normalized"));
                    ps.setInt(3, reqInt(n, "live_serial_count"));
                    setNullableInt(ps, 4, optInt(n, "distinct_owner_count"));
                    ps.setInt(5, reqInt(n, "nice_class_count"));
                    setNullableBoolean(ps, 6, optBool(n, "dictionary_word"));
                    setNullableDouble(ps, 7, optDouble(n, "word_zipf"));
                    ps.setInt(8, reqInt(n, "char_length"));
                    ps.setInt(9, reqInt(n, "word_count"));
                    ps.setString(10, reqText(n, "distinctiveness_tier"));
                    ps.setString(11, reqText(n, "distinctiveness_reason"));
                });
    }

    private void insertOwners(long bundleId, List<JsonNode> batch) {
        jdbc.batchUpdate("""
                INSERT INTO tm_owner (bundle_id, serial_no, owner_id, normalized_owner_name, raw_owner_name)
                VALUES (?, ?, ?, ?, ?)""",
                batch, batch.size(), (ps, n) -> {
                    ps.setLong(1, bundleId);
                    ps.setString(2, reqText(n, "serial_no"));
                    ps.setString(3, reqText(n, "owner_id"));
                    ps.setString(4, reqText(n, "normalized_owner_name"));
                    ps.setString(5, reqText(n, "raw_owner_name"));
                });
    }

    private void insertOwnerStats(long bundleId, List<JsonNode> batch) {
        jdbc.batchUpdate("""
                INSERT INTO tm_owner_stats (bundle_id, owner_id, normalized_owner_name, live_portfolio_size,
                                            opposition_count, cancellation_count)
                VALUES (?, ?, ?, ?, ?, ?)""",
                batch, batch.size(), (ps, n) -> {
                    ps.setLong(1, bundleId);
                    ps.setString(2, reqText(n, "owner_id"));
                    ps.setString(3, reqText(n, "normalized_owner_name"));
                    ps.setInt(4, reqInt(n, "live_portfolio_size"));
                    ps.setInt(5, reqInt(n, "opposition_count"));
                    ps.setInt(6, reqInt(n, "cancellation_count"));
                });
    }

    private void insertDisclaimers(long bundleId, List<JsonNode> batch) {
        jdbc.batchUpdate("""
                INSERT INTO tm_disclaimer (bundle_id, serial_no, disclaimed_text)
                VALUES (?, ?, ?)""",
                batch, batch.size(), (ps, n) -> {
                    ps.setLong(1, bundleId);
                    ps.setString(2, reqText(n, "serial_no"));
                    ps.setString(3, reqText(n, "disclaimed_text"));
                });
    }

    private void insertGoods(long bundleId, List<JsonNode> batch) {
        jdbc.batchUpdate("""
                INSERT INTO tm_goods_text (text_sha256, goods_text)
                VALUES (?, ?)
                ON CONFLICT (text_sha256) DO NOTHING""",
                batch, batch.size(), (ps, n) -> {
                    ps.setString(1, reqText(n, "text_sha256"));
                    ps.setString(2, reqText(n, "goods_text"));
                });
        jdbc.batchUpdate("""
                INSERT INTO tm_goods (bundle_id, serial_no, nice_class, text_sha256)
                VALUES (?, ?, ?, ?)
                ON CONFLICT (bundle_id, serial_no, nice_class, text_sha256) DO NOTHING""",
                batch, batch.size(), (ps, n) -> {
                    ps.setLong(1, bundleId);
                    ps.setString(2, reqText(n, "serial_no"));
                    ps.setInt(3, reqInt(n, "nice_class"));
                    ps.setString(4, reqText(n, "text_sha256"));
                });
    }

    private void insertSerialMeta(long bundleId, List<JsonNode> batch) {
        jdbc.batchUpdate("""
                INSERT INTO tm_serial_meta (bundle_id, serial_no, normalized, drawing_code, register,
                                            design_code_count, prior_mark_count, classification_count,
                                            opposition_count, cancellation_count)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""",
                batch, batch.size(), (ps, n) -> {
                    ps.setLong(1, bundleId);
                    ps.setString(2, reqText(n, "serial_no"));
                    ps.setString(3, reqText(n, "normalized"));
                    setNullableInt(ps, 4, optInt(n, "drawing_code"));
                    String reg = optText(n, "register");
                    if (reg == null) {
                        ps.setNull(5, Types.VARCHAR);
                    } else {
                        ps.setString(5, reg);
                    }
                    ps.setInt(6, reqInt(n, "design_code_count"));
                    ps.setInt(7, reqInt(n, "prior_mark_count"));
                    ps.setInt(8, reqInt(n, "classification_count"));
                    ps.setInt(9, reqInt(n, "opposition_count"));
                    ps.setInt(10, reqInt(n, "cancellation_count"));
                });
    }

    private void insertFamousEntities(long bundleId, List<JsonNode> batch) {
        jdbc.batchUpdate("""
                INSERT INTO famous_entity (bundle_id, bundle_version, wikidata_id, label, normalized_label,
                                           aliases, normalized_aliases, kind)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)""",
                batch, batch.size(), (ps, n) -> {
                    ps.setLong(1, bundleId);
                    ps.setString(2, reqText(n, "bundle_version"));
                    ps.setString(3, reqText(n, "wikidata_id"));
                    ps.setString(4, reqText(n, "label"));
                    ps.setString(5, reqText(n, "normalized_label"));
                    ps.setArray(6, ps.getConnection().createArrayOf("text", textArray(n.get("aliases"))));
                    ps.setArray(7, ps.getConnection().createArrayOf("text", textArray(n.get("normalized_aliases"))));
                    ps.setString(8, reqText(n, "kind"));
                });
    }

    private static String[] textArray(JsonNode node) {
        if (node == null || !node.isArray() || node.isEmpty()) {
            return new String[0];
        }
        List<String> values = new ArrayList<>(node.size());
        for (JsonNode item : node) {
            if (item != null && item.isTextual() && !item.asText().isBlank()) {
                values.add(item.asText());
            }
        }
        return values.toArray(String[]::new);
    }

    private static String toJson(Map<String, String> map) {
        try {
            return JSON.writeValueAsString(map);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Cannot serialize code_verification", e);
        }
    }

    private static String reqText(JsonNode node, String key) {
        JsonNode value = node.get(key);
        if (value == null || !value.isTextual() || value.asText().isBlank()) {
            throw new CatalogFormatException("Bundle row missing required text field '" + key + "'");
        }
        return value.asText();
    }

    private static String optText(JsonNode node, String key) {
        JsonNode value = node.get(key);
        return value == null || value.isNull() ? null : value.asText();
    }

    private static int reqInt(JsonNode node, String key) {
        JsonNode value = node.get(key);
        if (value == null || !value.isIntegralNumber()) {
            throw new CatalogFormatException("Bundle row missing required integer field '" + key + "'");
        }
        return value.asInt();
    }

    private static Integer optInt(JsonNode node, String key) {
        JsonNode value = node.get(key);
        return value == null || value.isNull() ? null : value.asInt();
    }

    private static Boolean optBool(JsonNode node, String key) {
        JsonNode value = node.get(key);
        return value == null || value.isNull() ? null : value.asBoolean();
    }

    private static Double optDouble(JsonNode node, String key) {
        JsonNode value = node.get(key);
        return value == null || value.isNull() ? null : value.asDouble();
    }

    private static void setNullableInt(java.sql.PreparedStatement ps, int index, Integer value)
            throws java.sql.SQLException {
        if (value == null) {
            ps.setNull(index, Types.INTEGER);
        } else {
            ps.setInt(index, value);
        }
    }

    private static void setNullableBoolean(java.sql.PreparedStatement ps, int index, Boolean value)
            throws java.sql.SQLException {
        if (value == null) {
            ps.setNull(index, Types.BOOLEAN);
        } else {
            ps.setBoolean(index, value);
        }
    }

    private static void setNullableDouble(java.sql.PreparedStatement ps, int index, Double value)
            throws java.sql.SQLException {
        if (value == null) {
            ps.setNull(index, Types.DOUBLE);
        } else {
            ps.setDouble(index, value);
        }
    }
}
