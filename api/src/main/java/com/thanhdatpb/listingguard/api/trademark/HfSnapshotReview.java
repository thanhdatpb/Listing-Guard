package com.thanhdatpb.listingguard.api.trademark;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.thanhdatpb.listingguard.trademark.catalog.load.CatalogFormatException;
import com.thanhdatpb.listingguard.trademark.catalog.load.CatalogManifest;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.TreeSet;

/** Validates explicitly reviewed local HF inputs; this attests third-party scope only. */
record HfSnapshotReview(String format, String dataset, String revision, String watermark,
                        String coverageScopeSha256, String inventorySha256, String reportSha256) {
    static final String FORMAT = "listing-guard/hf-snapshot-review/v1";
    static final String DATASET = "illeatmyhat/uspto-trademarks";
    private static final String SOURCE_URL = "https://huggingface.co/datasets/" + DATASET;
    private static final String REPORT_FORMAT = "listing-guard/hf-convert-report/v1";
    private static final int MAX_BYTES = 2 * 1024 * 1024;
    private static final ObjectMapper JSON = new ObjectMapper()
            .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

    static CatalogSnapshotEvidence verify(Path raw, String reviewFile, CatalogManifest.Entry entry) {
        if (!"jsonl-2".equals(entry.formatVersion()) || entry.sources().size() != 1
                || !"uspto".equals(entry.sources().getFirst().key())) {
            throw refused("HF_CATALOG_FORMAT");
        }
        var source = entry.sources().getFirst();
        byte[] reviewBytes = read(raw, reviewFile);
        byte[] reportBytes = read(raw, source.file() + ".report.json");
        try {
            var review = JSON.readValue(reviewBytes, HfSnapshotReview.class);
            if (review == null) {
                throw refused("HF_REVIEW_INVALID");
            }
            return review.verify(entry, source, reportBytes, hash(reviewBytes));
        } catch (IOException e) {
            throw refused("HF_REVIEW_INVALID");
        }
    }

    private CatalogSnapshotEvidence verify(CatalogManifest.Entry entry, CatalogManifest.Source source,
                                           byte[] reportBytes, String reviewHash) throws IOException {
        if (!FORMAT.equals(format) || !DATASET.equals(dataset) || !matches(revision, "[0-9a-f]{40}")
                || !hashValue(coverageScopeSha256) || !hashValue(inventorySha256) || !hashValue(reportSha256)) {
            throw refused("HF_REVIEW_INVALID");
        }
        String pinnedUrl = SOURCE_URL + "/tree/" + revision;
        if (!pinnedUrl.equals(source.url()) || !reportSha256.equals(hash(reportBytes))) {
            throw refused("HF_REVIEW_INTEGRITY");
        }
        LocalDate date = date(watermark);
        var report = JSON.readTree(reportBytes);
        if (report == null || !report.isObject()) {
            throw refused("HF_REPORT_INCOMPLETE_OR_MISMATCH");
        }
        var lineage = report.path("dataset");
        var reportSource = report.path("source");
        String reportUrl = string(reportSource, "url");
        if (!REPORT_FORMAT.equals(string(report, "format")) || !"COMPLETE".equals(string(report, "completeness"))
                || !report.path("remote").isBoolean() || report.path("remote").asBoolean()
                || !report.path("problems").isArray() || !report.path("problems").isEmpty()
                || !number(report, "recordErrors", 0) || !source.sha256().equals(string(report, "outputSha256"))
                || !(SOURCE_URL.equals(reportUrl) || pinnedUrl.equals(reportUrl))) {
            throw refused("HF_REPORT_INCOMPLETE_OR_MISMATCH");
        }
        if (!date.equals(source.sourceDate()) || !watermark.equals(string(lineage, "dataCurrentThrough"))
                || !watermark.equals(string(reportSource, "source_date"))) {
            throw refused("HF_WATERMARK_MISMATCH");
        }
        LocalDate cutoff = date(string(lineage, "annualCutoff"));
        if (cutoff.isAfter(date) || string(lineage, "buildId") == null
                || !string(lineage, "buildId").matches("[A-Za-z0-9][A-Za-z0-9._-]{0,127}")) {
            throw refused("HF_LINEAGE_INCOMPLETE");
        }
        long written = report.path("recordsWritten").asLong(-1);
        if (!number(report, "recordsWritten", written) || written < 1 || written > Integer.MAX_VALUE
                || !inventorySha256.equals(inventory(report.path("files")))) {
            throw refused("HF_INVENTORY_OR_RECORD_COUNT");
        }
        String filtersHash = string(report, "filtersHash");
        String converterRuleset = string(report, "rulesetVersion");
        var minYear = report.path("minYear");
        if (!hashValue(filtersHash) || !matches(converterRuleset, "[A-Za-z0-9][A-Za-z0-9._-]{0,99}")
                || !(minYear.isNull() || minYear.isIntegralNumber())) {
            throw refused("HF_FILTER_EVIDENCE");
        }
        var distinctiveness = report.path("distinctiveness");
        String threshold = Objects.toString(string(distinctiveness, "thresholdsVersion"), "");
        String dictionary = Objects.toString(string(distinctiveness, "dictionarySha256"), "");
        if (!matches(threshold, "[A-Za-z0-9._-]{0,128}") || !(dictionary.isEmpty() || hashValue(dictionary))) {
            throw refused("HF_FILTER_EVIDENCE");
        }
        String scope = hash(String.join("\n", FORMAT, dataset, coverageScopeSha256, cutoff.toString(),
                entry.formatVersion(), entry.filtersJson(), filtersHash, converterRuleset, minYear.toString(), threshold, dictionary)
                .getBytes(StandardCharsets.UTF_8));
        var stored = JSON.createObjectNode()
                .put("dataset", dataset).put("projection_schema", 1).put("coverage_scope_sha256", coverageScopeSha256)
                .put("inventory_sha256", inventorySha256).put("report_sha256", reportSha256)
                .put("content_sha256", source.sha256()).put("annual_cutoff", cutoff.toString())
                .put("build_id", string(lineage, "buildId")).put("converter_ruleset", converterRuleset)
                .put("converter_filters_sha256", filtersHash);
        return new CatalogSnapshotEvidence(revision, date, reviewHash, scope, "{}", stored.toString(), written);
    }

    private static String inventory(JsonNode files) {
        if (!files.isArray() || files.size() > 8192) {
            throw refused("HF_INVENTORY_INVALID");
        }
        var paths = new HashSet<String>();
        var tables = new HashSet<String>();
        var rows = new TreeSet<String>();
        for (JsonNode file : files) {
            String table = string(file, "table");
            String name = string(file, "name");
            String sha = string(file, "sha256");
            long bytes = file.path("bytes").asLong(-1);
            if (!matches(table, "[a-z_]{1,64}") || !matches(name, "data/" + table + "/[A-Za-z0-9._-]{1,180}\\.parquet")
                    || !paths.add(name) || !hashValue(sha) || !number(file, "bytes", bytes) || bytes < 1) {
                throw refused("HF_INVENTORY_INVALID");
            }
            tables.add(table);
            rows.add(table + " " + name + " " + bytes + " " + sha);
        }
        if (!tables.containsAll(List.of("case_file", "intl_class"))) {
            throw refused("HF_INVENTORY_INVALID");
        }
        return hash(String.join("\n", rows).getBytes(StandardCharsets.UTF_8));
    }

    private static byte[] read(Path directory, String name) {
        if (!matches(name, "[A-Za-z0-9][A-Za-z0-9._-]{0,140}")) {
            throw refused("HF_REVIEW_FILE");
        }
        try {
            Path path = directory.toRealPath();
            Path file = path.resolve(name).toRealPath();
            if (!file.getParent().equals(path) || !Files.isRegularFile(file)) {
                throw refused("HF_REVIEW_FILE");
            }
            try (var input = Files.newInputStream(file)) {
                byte[] bytes = input.readNBytes(MAX_BYTES + 1);
                if (bytes.length > MAX_BYTES) {
                    throw refused("HF_REVIEW_FILE");
                }
                return bytes;
            }
        } catch (IOException e) {
            throw refused("HF_REVIEW_FILE");
        }
    }

    private static String string(JsonNode node, String field) {
        var value = node.path(field);
        return value.isTextual() ? value.textValue() : null;
    }

    private static boolean number(JsonNode node, String field, long expected) {
        var value = node.path(field);
        return value.isIntegralNumber() && value.canConvertToLong() && value.longValue() == expected;
    }

    private static LocalDate date(String value) {
        if (value == null) {
            throw refused("HF_WATERMARK_UNKNOWN");
        }
        try {
            return LocalDate.parse(value);
        } catch (DateTimeParseException e) {
            throw refused("HF_WATERMARK_UNKNOWN");
        }
    }

    private static boolean hashValue(String value) {
        return matches(value, "[0-9a-f]{64}");
    }

    private static boolean matches(String value, String pattern) {
        return value != null && value.matches(pattern);
    }

    private static String hash(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    static CatalogFormatException refused(String code) {
        return new CatalogFormatException("Reviewed HF snapshot rejected: " + code);
    }
}
