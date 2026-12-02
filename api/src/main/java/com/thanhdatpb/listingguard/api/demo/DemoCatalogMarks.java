package com.thanhdatpb.listingguard.api.demo;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.thanhdatpb.listingguard.api.trademark.TrademarkCatalogImporter;
import com.thanhdatpb.listingguard.api.trademark.TrademarkProperties;
import com.thanhdatpb.listingguard.api.trademark.TrademarkRulesets;
import com.thanhdatpb.listingguard.api.workspace.alerts.DemoMarks;
import com.thanhdatpb.listingguard.trademark.catalog.load.CatalogManifest;
import com.thanhdatpb.listingguard.trademark.catalog.load.NormalizationIdentity;
import com.thanhdatpb.listingguard.trademark.normalize.TextNormalizer;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Array;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Stream;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * {@code demo catalog add-mark} (ADR-077 §8): puts one invented "new mark" into the DEMO catalog of the marked demo workspace, as registered or applied
 * for, with the day its status changed. A catalog version is never changed, so this imports a new DEMO version (the marks of the served one and the new
 * one) and points the demo workspace at it; the running API sees the new version and audits again by itself. It touches no activation log and refuses
 * anything but the DEMO catalog of a marked demo workspace, so a real catalog cannot be written through it.
 */
@Component
@ConditionalOnProperty(prefix = "listing-guard.demo", name = "enabled", havingValue = "true")
public class DemoCatalogMarks {

    /** The DEMO catalog is a handful of invented words; a catalog of real size is never one. */
    private static final int MAX_ENTRIES = 1000;
    private static final String FILE = "DEMO-added-marks.jsonl";
    private static final List<Integer> CLASSES = List.of(25, 35);

    private record Entry(String normalized, String display, String status, List<Integer> classes, boolean commonWord, List<String> sourceIds) {
    }

    private record Served(UUID client, String version, String sourceName, int loaded) {
    }

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final TrademarkCatalogImporter catalogs;
    private final TrademarkRulesets rulesets;
    private final ObjectMapper mapper;
    private final Clock clock;

    public DemoCatalogMarks(JdbcTemplate jdbc, TransactionTemplate transactions, TrademarkCatalogImporter catalogs, TrademarkRulesets rulesets,
                            ObjectMapper mapper, Clock clock) {
        this.jdbc = jdbc;
        this.transactions = transactions;
        this.catalogs = catalogs;
        this.rulesets = rulesets;
        this.mapper = mapper;
        this.clock = clock;
    }

    /**
     * @param status     {@code registered} or {@code pending}
     * @param statusDate {@code yyyy-MM-dd}, or null for today
     * @return the DEMO catalog version the demo workspace now serves
     */
    public String add(String clientName, String mark, String status, String statusDate) {
        String word = mark == null ? "" : mark.strip();
        if (word.length() < 3 || word.length() > 80 || word.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("--mark needs an invented word of 3 to 80 characters.");
        }
        String state = status == null ? "" : status.strip().toUpperCase(Locale.ROOT);
        if (!state.equals("REGISTERED") && !state.equals("PENDING")) {
            throw new IllegalArgumentException("--status must be registered or pending.");
        }
        LocalDate today = LocalDate.ofInstant(clock.instant(), ZoneOffset.UTC);
        LocalDate day;
        try {
            day = statusDate == null ? today : LocalDate.parse(statusDate.strip());
        } catch (java.time.format.DateTimeParseException e) {
            throw new IllegalArgumentException("--status-date must be a day such as 2026-12-02.");
        }
        var ruleset = rulesets.ruleset();
        TextNormalizer normalizer = new TextNormalizer(ruleset.normalization());
        String normalized = normalizer.normalizeMark(word);
        if (normalized.isEmpty()) {
            throw new IllegalArgumentException("--mark has no letters or digits.");
        }
        return transactions.execute(tx -> {
            jdbc.execute("SELECT pg_advisory_xact_lock(201801, 55)");
            Served served = served(clientName);
            List<Entry> entries = new ArrayList<>(entries(served.version()));
            entries.removeIf(entry -> entry.normalized().equals(normalized));
            entries.add(new Entry(normalized, word, state, CLASSES, false, List.of(DemoMarks.sourceId(day, hash(normalized).substring(0, 12)))));
            Path directory = null;
            try {
                directory = Files.createTempDirectory("demo-catalog");
                String data = lines(entries);
                String label = "demo-added-" + hash(served.version() + "\n" + data).substring(0, 16);
                Files.createDirectories(directory.resolve("raw"));
                Files.writeString(directory.resolve("raw").resolve(FILE), data, StandardCharsets.UTF_8);
                Files.writeString(directory.resolve(CatalogManifest.FILE_NAME), manifest(label, hash(data), today, entries), StandardCharsets.UTF_8);
                var imported = catalogs.importCatalog(CatalogManifest.load(directory).entry(label), directory.resolve("raw"), normalizer,
                        NormalizationIdentity.of(ruleset));
                jdbc.update("UPDATE demo_workspace SET catalog_version_id = ? WHERE client_id = ?", imported.catalogVersionId(), served.client());
                return imported.catalog().version();
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            } finally {
                delete(directory);
            }
        });
    }

    /** The catalog of the marked demo workspace, refused unless it is a DEMO one. */
    private Served served(String clientName) {
        Served served = jdbc.query("SELECT c.id, v.version, v.source_name, v.records_loaded FROM client c JOIN demo_workspace d ON d.client_id = c.id "
                + "JOIN trademark_catalog_version v ON v.id = d.catalog_version_id WHERE c.name = ?", (rs, n) -> new Served(rs.getObject(1, UUID.class),
                rs.getString(2), rs.getString(3), rs.getInt(4)), clientName).stream().findFirst().orElseThrow(() -> new IllegalArgumentException(
                "There is no marked demo workspace; run demo seed first. A real catalog is never changed."));
        if (!TrademarkProperties.isDemo(served.version()) || !served.sourceName().startsWith("DEMO") || served.loaded() > MAX_ENTRIES) {
            throw new IllegalArgumentException("The workspace does not serve the DEMO catalog; a real catalog is never changed.");
        }
        return served;
    }

    private List<Entry> entries(String version) {
        return jdbc.query("SELECT e.normalized, e.display, e.status, e.nice_classes, e.common_word, e.source_ids FROM trademark_entry e "
                + "JOIN trademark_catalog_version v ON v.id = e.catalog_version_id WHERE v.version = ? ORDER BY e.normalized", (rs, n) -> {
            Array classes = rs.getArray(4);
            List<Integer> numbers = Arrays.stream((Object[]) classes.getArray()).map(value -> ((Number) value).intValue()).toList();
            return new Entry(rs.getString(1), rs.getString(2), rs.getString(3), numbers, rs.getBoolean(5), List.of((String[]) rs.getArray(6).getArray()));
        }, version);
    }

    private String lines(List<Entry> entries) {
        StringBuilder text = new StringBuilder();
        for (Entry entry : entries) {
            for (String sourceId : entry.sourceIds()) {
                ObjectNode line = mapper.createObjectNode();
                line.put("mark", entry.display());
                line.put("status", entry.status());
                var classes = line.putArray("nice_classes");
                entry.classes().forEach(classes::add);
                line.put("source_id", sourceId);
                if (entry.commonWord()) {
                    line.put("common_word", true);
                }
                text.append(line).append('\n');
            }
        }
        return text.toString();
    }

    private static String manifest(String label, String sha256, LocalDate day, List<Entry> entries) {
        Set<Integer> classes = new TreeSet<>();
        entries.forEach(entry -> classes.addAll(entry.classes()));
        return "catalogs:\n"
                + "  - version: " + label + "\n"
                + "    file: " + FILE + "\n"
                + "    format_version: jsonl-1\n"
                + "    source_name: DEMO catalog - fictional marks invented for this repository, not a trademark register\n"
                + "    url: not applicable - written by demo catalog add-mark\n"
                + "    license: DEMO data with no third-party source; for local tests and demonstrations only, never as real trademark data\n"
                + "    source_date: " + day + "\n"
                + "    sha256: " + sha256 + "\n"
                + "    filters:\n"
                + "      include_classes: " + classes + "\n"
                + "      include_status: [REGISTERED, PENDING]\n";
    }

    private static String hash(String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void delete(Path directory) {
        if (directory == null) {
            return;
        }
        try (Stream<Path> files = Files.walk(directory)) {
            files.sorted(Comparator.reverseOrder()).forEach(file -> file.toFile().delete());
        } catch (IOException e) {
            // a file left in the temporary folder holds invented words only
        }
    }
}
