package com.thanhdatpb.listingguard.hfconvert;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.thanhdatpb.listingguard.trademark.catalog.load.CatalogImport;
import com.thanhdatpb.listingguard.trademark.catalog.load.DataBundleManifest;
import java.io.BufferedOutputStream;
import java.io.BufferedWriter;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Collectors;

/**
 * Builds the immutable {@code listing-guard/data-bundle/v1} directory (ADR-092/093) from staged DuckDB tables and
 * optional Hugging Face Parquet tables ({@code statement}, {@code event}, {@code design_search}, {@code prior_mark},
 * {@code classification}, {@code owner}).
 */
final class HfBundleWriter {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final int BUFFER_CHARS = 64 * 1024;
    private static final int BUFFER_BYTES = 64 * 1024;

    private static final Set<String> DEFAULT_DISCLAIMER_CODES = Set.of("D0", "D1");
    private static final Set<String> DEFAULT_OPPOSITION_PREFIXES = Set.of("OP", "ETOP", "ETOF");
    private static final Set<String> DEFAULT_CANCEL_PREFIXES = Set.of("CAN", "PETC");

    record LookupSummary(
            Set<String> disclaimerCodes,
            Set<String> goodsCodes,
            Set<String> oppositionPrefixes,
            Set<String> cancellationPrefixes,
            Map<String, String> verificationStatus) {
    }

    private HfBundleWriter() {
    }

    static LookupSummary inspectLookups(HfDataset dataset) throws IOException {
        Map<String, String> verification = new TreeMap<>();
        verification.put("drawing_codes", checkDrawingLookup(dataset));
        Set<String> disclaimerCodes = new TreeSet<>(DEFAULT_DISCLAIMER_CODES);
        Set<String> goodsCodes = new TreeSet<>(Set.of("GS"));
        verification.put("statement_types", checkStatementTypes(dataset, disclaimerCodes, goodsCodes));
        Set<String> opPrefixes = new TreeSet<>(DEFAULT_OPPOSITION_PREFIXES);
        Set<String> canPrefixes = new TreeSet<>(DEFAULT_CANCEL_PREFIXES);
        verification.put("event_codes", checkEventCodes(dataset, opPrefixes, canPrefixes));
        return new LookupSummary(
                Set.copyOf(disclaimerCodes),
                Set.copyOf(goodsCodes),
                Set.copyOf(opPrefixes),
                Set.copyOf(canPrefixes),
                Map.copyOf(verification));
    }

    private static String checkDrawingLookup(HfDataset dataset) throws IOException {
        if (dataset instanceof HfDataset.Local local && local.has(HfDataset.DRAWING_LOOKUP)) {
            List<List<String>> rows = HfCatalogConverter.StatusLookup.csv(
                    Files.readString(local.dir().resolve(HfDataset.DRAWING_LOOKUP), StandardCharsets.UTF_8));
            if (rows.size() > 1) {
                return "lookup-verified";
            }
        }
        return "missing";
    }

    private static String checkStatementTypes(HfDataset dataset, Set<String> disclaimers, Set<String> goods)
            throws IOException {
        if (dataset instanceof HfDataset.Local local && local.has(HfDataset.STATEMENT_TYPE_LOOKUP)) {
            List<List<String>> rows = HfCatalogConverter.StatusLookup.csv(
                    Files.readString(local.dir().resolve(HfDataset.STATEMENT_TYPE_LOOKUP), StandardCharsets.UTF_8));
            if (rows.size() > 1) {
                List<String> header = rows.get(0);
                int codeIdx = firstMatchingColumn(header, List.of("code", "statement_type_cd", "type_cd"));
                int descIdx = firstMatchingColumn(header, List.of("description", "meaning", "name", "label"));
                if (codeIdx >= 0 && descIdx >= 0) {
                    for (List<String> row : rows.subList(1, rows.size())) {
                        if (row.size() <= Math.max(codeIdx, descIdx)) {
                            continue;
                        }
                        String code = row.get(codeIdx).strip();
                        String desc = row.get(descIdx).strip().toLowerCase(Locale.ROOT);
                        if (desc.contains("disclaimer")) {
                            disclaimers.add(code);
                        }
                        if (desc.contains("goods") || desc.contains("services")) {
                            goods.add(code);
                        }
                    }
                    return "lookup-verified";
                }
            }
        }
        return "dtd-default-unverified";
    }

    private static String checkEventCodes(HfDataset dataset, Set<String> opPrefixes, Set<String> canPrefixes)
            throws IOException {
        if (dataset instanceof HfDataset.Local local && local.has(HfDataset.EVENT_CODE_LOOKUP)) {
            List<List<String>> rows = HfCatalogConverter.StatusLookup.csv(
                    Files.readString(local.dir().resolve(HfDataset.EVENT_CODE_LOOKUP), StandardCharsets.UTF_8));
            if (rows.size() > 1) {
                List<String> header = rows.get(0);
                int codeIdx = firstMatchingColumn(header, List.of("code", "event_cd"));
                int descIdx = firstMatchingColumn(header, List.of("description", "meaning", "name", "label"));
                if (codeIdx >= 0 && descIdx >= 0) {
                    for (List<String> row : rows.subList(1, rows.size())) {
                        if (row.size() <= Math.max(codeIdx, descIdx)) {
                            continue;
                        }
                        String code = row.get(codeIdx).strip();
                        String desc = row.get(descIdx).strip().toLowerCase(Locale.ROOT);
                        if (desc.contains("opposition")) {
                            opPrefixes.add(code);
                        }
                        if (desc.contains("cancellation") || desc.contains("cancel")) {
                            canPrefixes.add(code);
                        }
                    }
                    return "lookup-verified";
                }
            }
        }
        return "dtd-default-unverified";
    }

    private static int firstMatchingColumn(List<String> header, List<String> candidates) {
        for (int i = 0; i < header.size(); i++) {
            String col = header.get(i).strip().toLowerCase(Locale.ROOT);
            if (candidates.contains(col)) {
                return i;
            }
        }
        return -1;
    }

    static Set<String> parquetColumns(Connection connection, List<HfDataset.ParquetFile> files) throws SQLException {
        if (files.isEmpty()) {
            return Set.of();
        }
        Set<String> cols = new LinkedHashSet<>();
        try (Statement st = connection.createStatement();
             ResultSet rs = st.executeQuery("DESCRIBE SELECT * FROM read_parquet("
                     + HfCatalogConverter.literal(files.getFirst().duckdbPath()) + ")")) {
            while (rs.next()) {
                cols.add(rs.getString(1).toLowerCase(Locale.ROOT));
            }
        }
        return cols;
    }

    static void validateColumns(String tableName, List<HfDataset.ParquetFile> files, Connection connection,
                                Set<String> required) throws SQLException {
        if (files.isEmpty()) {
            return;
        }
        for (HfDataset.ParquetFile file : files) {
            Set<String> actual = new LinkedHashSet<>();
            try (Statement st = connection.createStatement();
                 ResultSet rs = st.executeQuery("DESCRIBE SELECT * FROM read_parquet("
                         + HfCatalogConverter.literal(file.duckdbPath()) + ")")) {
                while (rs.next()) {
                    actual.add(rs.getString(1).toLowerCase(Locale.ROOT));
                }
            }
            if (!actual.containsAll(required)) {
                throw new HfConvertException("Schema mismatch in " + tableName + " file " + file.name()
                        + ": missing required columns " + required + ", found " + actual);
            }
        }
    }

    static void writeBundle(
            Connection connection,
            Path bundleDir,
            String bundleVersion,
            String catalogVersion,
            HfConversionReport.Source sourceMeta,
            HfConversionReport.Lineage lineage,
            List<HfDataset.ParquetFile> inputFiles,
            String dictionarySha256,
            String wordlistName,
            LookupSummary lookups,
            Map<String, String> registerVerification,
            List<HfDataset.ParquetFile> ownerFiles,
            HfOwnerColumns ownerConfig,
            List<HfDataset.ParquetFile> statementFiles,
            List<HfDataset.ParquetFile> eventFiles,
            List<HfDataset.ParquetFile> designFiles,
            List<HfDataset.ParquetFile> priorFiles,
            List<HfDataset.ParquetFile> classificationFiles) throws SQLException, IOException {

        Files.createDirectories(bundleDir);
        validateColumns(HfDataset.STATEMENT, statementFiles, connection,
                Set.of("serial_no", "statement_seq", "statement_type_cd", "statement_text", "file_dt_source", "file_name_source"));
        validateColumns(HfDataset.EVENT, eventFiles, connection,
                Set.of("serial_no", "event_seq", "event_cd", "event_type_cd", "file_dt_source", "file_name_source"));
        validateColumns(HfDataset.DESIGN_SEARCH, designFiles, connection,
                Set.of("serial_no", "design_search_cd", "file_dt_source", "file_name_source"));
        validateColumns(HfDataset.PRIOR_MARK, priorFiles, connection,
                Set.of("serial_no", "prior_no", "file_dt_source", "file_name_source"));
        validateColumns(HfDataset.CLASSIFICATION, classificationFiles, connection,
                Set.of("serial_no", "class_seq", "primary_cd", "file_dt_source", "file_name_source"));

        stageEnrichmentTables(connection, lookups, ownerFiles, ownerConfig, statementFiles, eventFiles,
                designFiles, priorFiles, classificationFiles);

        List<DataBundleManifest.BundleFile> manifestFiles = new ArrayList<>();
        manifestFiles.add(writeTextStats(connection, bundleDir));
        manifestFiles.add(writeOwners(connection, bundleDir));
        manifestFiles.add(writeOwnerStats(connection, bundleDir));
        manifestFiles.add(writeDisclaimers(connection, bundleDir, statementFiles, lookups));
        manifestFiles.add(writeGoods(connection, bundleDir, statementFiles, lookups));
        manifestFiles.add(writeSerialMeta(connection, bundleDir));

        Map<String, String> codeVerification = new TreeMap<>(lookups.verificationStatus());
        codeVerification.putAll(registerVerification);

        String combinedInputSha = computeCombinedSha(inputFiles);
        LocalDate retrieved = sourceMeta.sourceDate() != null
                ? LocalDate.parse(sourceMeta.sourceDate())
                : LocalDate.now(ZoneOffset.UTC);
        List<DataBundleManifest.Source> sources = new ArrayList<>();
        sources.add(new DataBundleManifest.Source(
                "uspto_hf",
                sourceMeta.sourceName(),
                sourceMeta.url(),
                lineage != null && lineage.buildId() != null ? lineage.buildId() : "local",
                sourceMeta.license(),
                retrieved,
                combinedInputSha));
        if (dictionarySha256 != null) {
            sources.add(new DataBundleManifest.Source(
                    "wordlist",
                    wordlistName != null ? wordlistName : "wordlist",
                    "local:" + (wordlistName != null ? wordlistName : "wordlist"),
                    dictionarySha256.substring(0, 12),
                    "see-wordlist-header",
                    retrieved,
                    dictionarySha256));
        }

        DataBundleManifest manifest = new DataBundleManifest(
                DataBundleManifest.FORMAT,
                bundleVersion,
                catalogVersion,
                Instant.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS),
                "none",
                sources,
                manifestFiles,
                codeVerification);
        Files.writeString(bundleDir.resolve(DataBundleManifest.MANIFEST_FILE), manifest.toYaml(), StandardCharsets.UTF_8);
    }

    private static void stageEnrichmentTables(
            Connection connection,
            LookupSummary lookups,
            List<HfDataset.ParquetFile> ownerFiles,
            HfOwnerColumns ownerConfig,
            List<HfDataset.ParquetFile> statementFiles,
            List<HfDataset.ParquetFile> eventFiles,
            List<HfDataset.ParquetFile> designFiles,
            List<HfDataset.ParquetFile> priorFiles,
            List<HfDataset.ParquetFile> classificationFiles) throws SQLException, IOException {

        try (Statement st = connection.createStatement()) {
            // 1. Per-serial normalized owner rows (supports empty when ownerFiles missing)
            if (ownerFiles.isEmpty()) {
                st.execute("CREATE TEMP TABLE bundle_owners (serial_no VARCHAR, owner_id VARCHAR, normalized_owner_name VARCHAR, raw_owner_name VARCHAR)");
            } else {
                HfOwnerColumns cfg = ownerConfig != null ? ownerConfig : HfOwnerColumns.load(null);
                String suffixPattern = "(?:^| )(?:" + String.join("|", cfg.suffixes())
                        + ")(?: (?:" + String.join("|", cfg.suffixes()) + "))*$";
                st.execute("""
                        CREATE TEMP TABLE bundle_owners AS
                        WITH latest_party AS (
                            SELECT c.serial AS serial_no, o.%s AS raw_name
                            FROM candidates c
                            JOIN classified l ON l.serial_no = c.serial
                            JOIN read_parquet(%s) o ON o.%s = c.serial
                              AND o.%s IS NOT DISTINCT FROM l.dt AND o.%s IS NOT DISTINCT FROM l.fn
                            WHERE regexp_full_match(trim(o.%s), '[0-9]{2}')
                              AND TRY_CAST(trim(o.%s) AS INTEGER) BETWEEN %d AND %d
                            QUALIFY TRY_CAST(trim(o.%s) AS INTEGER) = max(TRY_CAST(trim(o.%s) AS INTEGER))
                                OVER (PARTITION BY c.serial)
                        ), cleaned AS (
                            SELECT DISTINCT serial_no,
                                   trim(raw_name) AS raw_owner_name,
                                   coalesce(nullif(regexp_replace(trim(regexp_replace(upper(replace(raw_name, '.', '')),
                                       '[[:punct:][:space:]\\p{P}]+', ' ', 'g')), %s, ''), ''),
                                       upper(trim(raw_name))) AS normalized_owner_name
                            FROM latest_party
                            WHERE raw_name IS NOT NULL AND trim(raw_name) <> ''
                        )
                        SELECT serial_no, substr(sha256(normalized_owner_name), 1, 24) AS owner_id,
                               normalized_owner_name, raw_owner_name
                        FROM cleaned
                        """.formatted(
                        cfg.name(), parquetList(ownerFiles), cfg.serial(), cfg.date(), cfg.file(),
                        cfg.party(), cfg.party(), cfg.firstParty(), cfg.lastParty(), cfg.party(), cfg.party(),
                        HfCatalogConverter.literal(suffixPattern)));
            }

            // 2. Per-serial TTAB opposition / cancellation counts from event + case_file pending flags
            if (eventFiles.isEmpty()) {
                st.execute("""
                        CREATE TEMP TABLE bundle_event_counts AS
                        SELECT serial AS serial_no,
                               opposition_pend::INTEGER AS opposition_count,
                               cancel_pend::INTEGER AS cancellation_count
                        FROM candidates
                        """);
            } else {
                String opPred = prefixPredicate("upper(trim(e.event_cd))", lookups.oppositionPrefixes());
                String canPred = prefixPredicate("upper(trim(e.event_cd))", lookups.cancellationPrefixes());
                st.execute("""
                        CREATE TEMP TABLE bundle_event_counts AS
                        WITH ev AS (
                            SELECT e.serial_no,
                                   count(*) FILTER (WHERE (%s) OR (upper(trim(coalesce(e.event_type_cd, ''))) = 'T' AND (%s))) AS op_ev,
                                   count(*) FILTER (WHERE (%s) OR (upper(trim(coalesce(e.event_type_cd, ''))) = 'T' AND (%s))) AS can_ev
                            FROM candidates c
                            JOIN classified l ON l.serial_no = c.serial
                            JOIN read_parquet(%s) e ON e.serial_no = c.serial
                              AND e.file_dt_source IS NOT DISTINCT FROM l.dt AND e.file_name_source IS NOT DISTINCT FROM l.fn
                            GROUP BY e.serial_no
                        )
                        SELECT c.serial AS serial_no,
                               greatest(coalesce(ev.op_ev, 0), CASE WHEN c.opposition_pend THEN 1 ELSE 0 END) AS opposition_count,
                               greatest(coalesce(ev.can_ev, 0), CASE WHEN c.cancel_pend THEN 1 ELSE 0 END) AS cancellation_count
                        FROM candidates c LEFT JOIN ev ON ev.serial_no = c.serial
                        """.formatted(opPred, opPred, canPred, canPred, parquetList(eventFiles)));
            }

            // 3. Per-serial design_search, prior_mark, classification counts
            if (designFiles.isEmpty()) {
                st.execute("CREATE TEMP TABLE bundle_design_counts (serial_no VARCHAR, cnt BIGINT)");
            } else {
                st.execute("""
                        CREATE TEMP TABLE bundle_design_counts AS
                        SELECT d.serial_no, count(DISTINCT d.design_search_cd) AS cnt
                        FROM candidates c
                        JOIN classified l ON l.serial_no = c.serial
                        JOIN read_parquet(%s) d ON d.serial_no = c.serial
                          AND d.file_dt_source IS NOT DISTINCT FROM l.dt AND d.file_name_source IS NOT DISTINCT FROM l.fn
                        GROUP BY d.serial_no
                        """.formatted(parquetList(designFiles)));
            }

            if (priorFiles.isEmpty()) {
                st.execute("CREATE TEMP TABLE bundle_prior_counts (serial_no VARCHAR, cnt BIGINT)");
            } else {
                st.execute("""
                        CREATE TEMP TABLE bundle_prior_counts AS
                        SELECT p.serial_no, count(DISTINCT p.prior_no) AS cnt
                        FROM candidates c
                        JOIN classified l ON l.serial_no = c.serial
                        JOIN read_parquet(%s) p ON p.serial_no = c.serial
                          AND p.file_dt_source IS NOT DISTINCT FROM l.dt AND p.file_name_source IS NOT DISTINCT FROM l.fn
                        GROUP BY p.serial_no
                        """.formatted(parquetList(priorFiles)));
            }

            if (classificationFiles.isEmpty()) {
                st.execute("CREATE TEMP TABLE bundle_class_counts (serial_no VARCHAR, cnt BIGINT)");
            } else {
                st.execute("""
                        CREATE TEMP TABLE bundle_class_counts AS
                        SELECT cl.serial_no, count(DISTINCT cl.class_seq) AS cnt
                        FROM candidates c
                        JOIN classified l ON l.serial_no = c.serial
                        JOIN read_parquet(%s) cl ON cl.serial_no = c.serial
                          AND cl.file_dt_source IS NOT DISTINCT FROM l.dt AND cl.file_name_source IS NOT DISTINCT FROM l.fn
                        GROUP BY cl.serial_no
                        """.formatted(parquetList(classificationFiles)));
            }

            if (statementFiles.isEmpty()) {
                st.execute("CREATE TEMP TABLE bundle_statements (serial_no VARCHAR, statement_seq INTEGER, statement_type_cd VARCHAR, statement_text VARCHAR)");
            } else {
                st.execute("""
                        CREATE TEMP TABLE bundle_statements AS
                        SELECT s.serial_no, TRY_CAST(s.statement_seq AS INTEGER) AS statement_seq,
                               trim(s.statement_type_cd) AS statement_type_cd, trim(s.statement_text) AS statement_text
                        FROM candidates c
                        JOIN classified l ON l.serial_no = c.serial
                        JOIN read_parquet(%s) s ON s.serial_no = c.serial
                          AND s.file_dt_source IS NOT DISTINCT FROM l.dt AND s.file_name_source IS NOT DISTINCT FROM l.fn
                        WHERE s.statement_text IS NOT NULL AND trim(s.statement_text) <> ''
                        """.formatted(parquetList(statementFiles)));
            }
        }
    }

    private static DataBundleManifest.BundleFile writeTextStats(Connection connection, Path bundleDir)
            throws SQLException, IOException {
        return writeJsonl(bundleDir, DataBundleManifest.Role.TM_TEXT_STATS, "tm_text_stats.jsonl", writer -> {
            try (Statement st = connection.createStatement();
                 ResultSet rs = st.executeQuery("""
                         SELECT s.normalized, s.serial_count, s.owner_count, s.class_count,
                                s.dictionary_word, d.zipf, length(s.normalized) AS char_length,
                                s.word_count, s.tier, s.reason
                         FROM signals s
                         LEFT JOIN (SELECT word, max(zipf) AS zipf FROM dictionary GROUP BY word) d
                           ON d.word = s.normalized
                         ORDER BY s.normalized
                         """)) {
                long rows = 0;
                while (rs.next()) {
                    ObjectNode node = JSON.createObjectNode();
                    node.put("normalized", rs.getString("normalized"));
                    node.put("live_serial_count", rs.getLong("serial_count"));
                    Long owners = rs.getObject("owner_count", Long.class);
                    if (owners != null) {
                        node.put("distinct_owner_count", owners);
                    }
                    node.put("nice_class_count", rs.getInt("class_count"));
                    Boolean dict = rs.getObject("dictionary_word", Boolean.class);
                    if (dict != null) {
                        node.put("dictionary_word", dict);
                    }
                    Double zipf = rs.getObject("zipf", Double.class);
                    if (zipf != null) {
                        node.put("word_zipf", zipf);
                    }
                    node.put("char_length", rs.getInt("char_length"));
                    node.put("word_count", rs.getInt("word_count"));
                    node.put("distinctiveness_tier", rs.getString("tier"));
                    node.put("distinctiveness_reason", rs.getString("reason"));
                    writer.write(JSON.writeValueAsString(node));
                    writer.write('\n');
                    rows++;
                }
                return rows;
            }
        });
    }

    private static DataBundleManifest.BundleFile writeOwners(Connection connection, Path bundleDir)
            throws SQLException, IOException {
        return writeJsonl(bundleDir, DataBundleManifest.Role.TM_OWNER, "tm_owner.jsonl", writer -> {
            try (Statement st = connection.createStatement();
                 ResultSet rs = st.executeQuery("""
                         SELECT serial_no, owner_id, normalized_owner_name, raw_owner_name
                         FROM bundle_owners
                         ORDER BY serial_no, owner_id
                         """)) {
                long rows = 0;
                while (rs.next()) {
                    ObjectNode node = JSON.createObjectNode();
                    node.put("serial_no", rs.getString(1));
                    node.put("owner_id", rs.getString(2));
                    node.put("normalized_owner_name", rs.getString(3));
                    node.put("raw_owner_name", rs.getString(4));
                    writer.write(JSON.writeValueAsString(node));
                    writer.write('\n');
                    rows++;
                }
                return rows;
            }
        });
    }

    private static DataBundleManifest.BundleFile writeOwnerStats(Connection connection, Path bundleDir)
            throws SQLException, IOException {
        return writeJsonl(bundleDir, DataBundleManifest.Role.TM_OWNER_STATS, "tm_owner_stats.jsonl", writer -> {
            try (Statement st = connection.createStatement();
                 ResultSet rs = st.executeQuery("""
                         SELECT o.owner_id,
                                min(o.normalized_owner_name) AS normalized_owner_name,
                                count(DISTINCT o.serial_no) AS live_portfolio_size,
                                coalesce(sum(ec.opposition_count), 0) AS opposition_count,
                                coalesce(sum(ec.cancellation_count), 0) AS cancellation_count
                         FROM bundle_owners o
                         LEFT JOIN bundle_event_counts ec USING (serial_no)
                         GROUP BY o.owner_id
                         ORDER BY o.owner_id
                         """)) {
                long rows = 0;
                while (rs.next()) {
                    ObjectNode node = JSON.createObjectNode();
                    node.put("owner_id", rs.getString(1));
                    node.put("normalized_owner_name", rs.getString(2));
                    node.put("live_portfolio_size", rs.getLong(3));
                    node.put("opposition_count", rs.getLong(4));
                    node.put("cancellation_count", rs.getLong(5));
                    writer.write(JSON.writeValueAsString(node));
                    writer.write('\n');
                    rows++;
                }
                return rows;
            }
        });
    }

    private static DataBundleManifest.BundleFile writeDisclaimers(
            Connection connection, Path bundleDir, List<HfDataset.ParquetFile> statementFiles, LookupSummary lookups)
            throws SQLException, IOException {
        return writeJsonl(bundleDir, DataBundleManifest.Role.TM_DISCLAIMER, "tm_disclaimer.jsonl", writer -> {
            if (statementFiles.isEmpty()) {
                return 0L;
            }
            String inClause = lookups.disclaimerCodes().stream()
                    .map(HfCatalogConverter::literal).collect(Collectors.joining(", "));
            try (Statement st = connection.createStatement();
                 ResultSet rs = st.executeQuery("""
                         SELECT serial_no, statement_text
                         FROM bundle_statements
                         WHERE upper(statement_type_cd) IN (%s)
                         ORDER BY serial_no, coalesce(statement_seq, 0), statement_text
                         """.formatted(inClause))) {
                long rows = 0;
                while (rs.next()) {
                    ObjectNode node = JSON.createObjectNode();
                    node.put("serial_no", rs.getString(1));
                    node.put("disclaimed_text", rs.getString(2));
                    writer.write(JSON.writeValueAsString(node));
                    writer.write('\n');
                    rows++;
                }
                return rows;
            }
        });
    }

    private static DataBundleManifest.BundleFile writeGoods(
            Connection connection, Path bundleDir, List<HfDataset.ParquetFile> statementFiles, LookupSummary lookups)
            throws SQLException, IOException {
        return writeJsonl(bundleDir, DataBundleManifest.Role.TM_GOODS, "tm_goods.jsonl", writer -> {
            if (statementFiles.isEmpty()) {
                return 0L;
            }
            String goodsList = lookups.goodsCodes().stream()
                    .map(HfCatalogConverter::literal).collect(Collectors.joining(", "));
            String sql = """
                    WITH gs AS (
                        SELECT st.serial_no,
                               TRY_CAST(substr(st.statement_type_cd, 3, 3) AS INTEGER) AS nice_class,
                               st.statement_text AS goods_text,
                               c.classes AS candidate_classes
                        FROM bundle_statements st
                        JOIN candidates c ON c.serial = st.serial_no
                        WHERE regexp_full_match(upper(st.statement_type_cd), 'GS[0-9]{3}.*')
                        UNION ALL
                        SELECT st.serial_no,
                               CAST(nice AS INTEGER) AS nice_class,
                               st.statement_text AS goods_text,
                               c.classes AS candidate_classes
                        FROM bundle_statements st
                        JOIN candidates c ON c.serial = st.serial_no,
                             unnest(string_split(c.classes, ',')) AS cl(nice)
                        WHERE NOT regexp_full_match(upper(st.statement_type_cd), 'GS[0-9]{3}.*')
                          AND (upper(st.statement_type_cd) IN (%s) OR upper(st.statement_type_cd) LIKE 'GS%%')
                    ), scoped AS (
                        SELECT DISTINCT serial_no, nice_class, goods_text, sha256(goods_text) AS text_sha256
                        FROM gs
                        WHERE nice_class BETWEEN 1 AND 45
                          AND list_contains(string_split(candidate_classes, ','), CAST(nice_class AS VARCHAR))
                    )
                    SELECT serial_no, nice_class, text_sha256, goods_text
                    FROM scoped
                    ORDER BY serial_no, nice_class, text_sha256
                    """.formatted(goodsList);
            try (Statement st = connection.createStatement(); ResultSet rs = st.executeQuery(sql)) {
                long rows = 0;
                while (rs.next()) {
                    ObjectNode node = JSON.createObjectNode();
                    node.put("serial_no", rs.getString(1));
                    node.put("nice_class", rs.getInt(2));
                    node.put("text_sha256", rs.getString(3));
                    node.put("goods_text", rs.getString(4));
                    writer.write(JSON.writeValueAsString(node));
                    writer.write('\n');
                    rows++;
                }
                return rows;
            }
        });
    }

    private static DataBundleManifest.BundleFile writeSerialMeta(Connection connection, Path bundleDir)
            throws SQLException, IOException {
        return writeJsonl(bundleDir, DataBundleManifest.Role.TM_SERIAL_META, "tm_serial_meta.jsonl", writer -> {
            try (Statement st = connection.createStatement();
                 ResultSet rs = st.executeQuery("""
                         SELECT c.serial, c.normalized, c.drawing_code, c.register_type,
                                coalesce(d.cnt, 0) AS design_code_count,
                                coalesce(p.cnt, 0) AS prior_mark_count,
                                coalesce(cl.cnt, 0) AS classification_count,
                                coalesce(ec.opposition_count, 0) AS opposition_count,
                                coalesce(ec.cancellation_count, 0) AS cancellation_count
                         FROM candidates c
                         LEFT JOIN bundle_design_counts d ON d.serial_no = c.serial
                         LEFT JOIN bundle_prior_counts p ON p.serial_no = c.serial
                         LEFT JOIN bundle_class_counts cl ON cl.serial_no = c.serial
                         LEFT JOIN bundle_event_counts ec ON ec.serial_no = c.serial
                         ORDER BY c.serial
                         """)) {
                long rows = 0;
                while (rs.next()) {
                    ObjectNode node = JSON.createObjectNode();
                    node.put("serial_no", rs.getString("serial"));
                    node.put("normalized", rs.getString("normalized"));
                    Integer draw = rs.getObject("drawing_code", Integer.class);
                    if (draw != null) {
                        node.put("drawing_code", draw);
                    }
                    String reg = rs.getString("register_type");
                    if (reg != null) {
                        node.put("register", reg);
                    }
                    node.put("design_code_count", rs.getLong("design_code_count"));
                    node.put("prior_mark_count", rs.getLong("prior_mark_count"));
                    node.put("classification_count", rs.getLong("classification_count"));
                    node.put("opposition_count", rs.getLong("opposition_count"));
                    node.put("cancellation_count", rs.getLong("cancellation_count"));
                    writer.write(JSON.writeValueAsString(node));
                    writer.write('\n');
                    rows++;
                }
                return rows;
            }
        });
    }

    @FunctionalInterface
    private interface SqlRowWriter {
        long writeAll(Writer writer) throws SQLException, IOException;
    }

    private static DataBundleManifest.BundleFile writeJsonl(
            Path bundleDir, DataBundleManifest.Role role, String fileName, SqlRowWriter body)
            throws SQLException, IOException {
        Path file = bundleDir.resolve(fileName);
        MessageDigest digest = sha256Digest();
        long rows;
        try (OutputStream raw = new BufferedOutputStream(Files.newOutputStream(file), BUFFER_BYTES);
             DigestOutputStream digested = new DigestOutputStream(raw, digest);
             Writer writer = new BufferedWriter(new OutputStreamWriter(digested, StandardCharsets.UTF_8), BUFFER_CHARS)) {
            rows = body.writeAll(writer);
            writer.flush();
        }
        String sha = HexFormat.of().formatHex(digest.digest());
        return new DataBundleManifest.BundleFile(role, fileName, DataBundleManifest.FILE_FORMAT_JSONL_1, rows, sha);
    }

    private static String computeCombinedSha(List<HfDataset.ParquetFile> files) {
        MessageDigest digest = sha256Digest();
        files.stream()
                .map(f -> (f.name() + ":" + (f.sha256() != null ? f.sha256() : "remote") + "\n")
                        .getBytes(StandardCharsets.UTF_8))
                .forEach(digest::update);
        return HexFormat.of().formatHex(digest.digest());
    }

    private static String prefixPredicate(String expr, Set<String> prefixes) {
        return prefixes.stream()
                .map(p -> expr + " LIKE " + HfCatalogConverter.literal(p.toUpperCase(Locale.ROOT) + "%"))
                .collect(Collectors.joining(" OR "));
    }

    private static String parquetList(List<HfDataset.ParquetFile> files) {
        return files.stream()
                .map(f -> HfCatalogConverter.literal(f.duckdbPath()))
                .collect(Collectors.joining(", ", "[", "]"));
    }

    private static MessageDigest sha256Digest() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }
}
