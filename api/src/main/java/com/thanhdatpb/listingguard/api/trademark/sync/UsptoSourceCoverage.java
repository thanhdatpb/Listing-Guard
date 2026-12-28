package com.thanhdatpb.listingguard.api.trademark.sync;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.thanhdatpb.listingguard.api.trademark.sync.UsptoSyncStore.SyncFile;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** Verifies the stored XML inputs against an independently reviewed source inventory. */
record UsptoSourceCoverage(String baseKind, String evidence, String sourceRevision, String baseThrough, String coveredThrough,
                           List<Artifact> backfile, List<Day> days) {

    static final String FILE_NAME = "source-coverage.json";
    private static final int MAX_BYTES = 256 * 1024;
    private static final ObjectMapper JSON = new ObjectMapper()
            .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

    record Artifact(String name, String sha256) {}
    record Day(String date, List<Artifact> files) {}

    static byte[] read(Path path) throws IOException {
        try (var input = Files.newInputStream(path)) {
            byte[] bytes = input.readNBytes(MAX_BYTES + 1);
            if (bytes.length > MAX_BYTES) {
                throw new IllegalArgumentException("Source coverage manifest exceeds 256 KiB.");
            }
            return bytes;
        }
    }

    static UsptoSourceCoverage verify(byte[] contents, LocalDate baseDate, List<SyncFile> base, List<SyncFile> dailies, LocalDate today) {
        UsptoSourceCoverage manifest;
        try {
            manifest = JSON.readValue(contents, UsptoSourceCoverage.class);
        } catch (IOException malformed) {
            throw new IllegalArgumentException("Source coverage manifest is not valid JSON for this schema.");
        }
        if (manifest == null || !"USPTO_BACKFILE".equals(manifest.baseKind())) {
            throw new IllegalArgumentException("Source coverage requires a USPTO backfile. Reconstructed bases are not eligible for XML sync.");
        }
        if (manifest.evidence() == null || manifest.evidence().isBlank()) {
            throw new IllegalArgumentException("Source coverage requires an independently reviewed evidence reference.");
        }
        if (manifest.sourceRevision() == null || !manifest.sourceRevision().matches("[A-Za-z0-9][A-Za-z0-9._-]{0,127}")) {
            throw new IllegalArgumentException("Source coverage requires a recorded source revision.");
        }
        manifest.verifyInputs(baseDate, base, dailies, today);
        return manifest;
    }

    /**
     * Proves prefix compatibility against another reviewed manifest. Each covered date, including an
     * explicitly empty day, extends the chain. Revision labels and operator notes do not affect the chain.
     */
    String prefixProof() {
        var prefixes = JSON.createObjectNode();
        String prefix = sha256("USPTO_BACKFILE/v1\n" + baseThrough + "\n" + artifactKeys(backfile));
        prefixes.put(baseThrough, prefix);
        for (Day day : days) {
            prefix = sha256(prefix + "\n" + day.date() + "\n" + artifactKeys(day.files()));
            prefixes.put(day.date(), prefix);
        }
        return prefixes.toString();
    }

    private static String artifactKeys(List<Artifact> files) {
        return files.stream().sorted(Comparator.comparing(Artifact::name))
                .map(file -> file.name() + " " + file.sha256()).collect(Collectors.joining("\n"));
    }

    static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private void verifyInputs(LocalDate baseDate, List<SyncFile> base, List<SyncFile> dailies, LocalDate today) {
        if (!baseDate.equals(date(baseThrough))) {
            throw new IllegalArgumentException("Source coverage base watermark does not match the stored backfile cutoff.");
        }
        LocalDate end = date(coveredThrough);
        long span = ChronoUnit.DAYS.between(baseDate, end);
        if (span < 0 || end.isAfter(today) || days == null || span != days.size()) {
            throw new IllegalArgumentException("Source coverage must account for every date through a compatible watermark.");
        }
        if (base.isEmpty()) {
            throw new IllegalArgumentException("Source coverage requires a non-empty backfile set.");
        }
        verifyFiles("backfile", backfile, base);

        Map<LocalDate, List<SyncFile>> byDay = dailies.stream().collect(Collectors.groupingBy(SyncFile::dataDate));
        LocalDate expected = baseDate;
        for (Day day : days) {
            expected = expected.plusDays(1);
            if (day == null || !expected.equals(date(day.date()))) {
                throw new IllegalArgumentException("Source coverage is missing or out of order for " + expected + ".");
            }
            verifyFiles("daily files for " + expected, day.files(), byDay.getOrDefault(expected, List.of()));
            byDay.remove(expected);
        }
        if (!byDay.isEmpty()) {
            throw new IllegalArgumentException("Stored daily files extend outside the reviewed source coverage watermark.");
        }
    }

    private static void verifyFiles(String scope, List<Artifact> expected, List<SyncFile> actual) {
        if (expected == null) {
            throw new IllegalArgumentException("Source coverage does not list the " + scope + ".");
        }
        Map<String, String> hashes = new HashMap<>();
        for (Artifact artifact : expected) {
            if (artifact == null || artifact.name() == null || artifact.sha256() == null
                    || !artifact.sha256().matches("[a-f0-9]{64}")
                    || hashes.putIfAbsent(artifact.name(), artifact.sha256()) != null) {
                throw new IllegalArgumentException("Invalid file evidence in source coverage for " + scope + ".");
            }
        }
        if (hashes.size() != actual.size()
                || actual.stream().anyMatch(file -> !file.sha256().equals(hashes.get(file.name())))) {
            throw new IllegalArgumentException("Stored files do not match the reviewed source coverage manifest for " + scope + ".");
        }
    }

    private static LocalDate date(String value) {
        if (value != null) {
            try {
                return LocalDate.parse(value);
            } catch (DateTimeParseException malformed) {
                // Report the field type without echoing untrusted manifest values.
            }
        }
        throw new IllegalArgumentException("Source coverage requires ISO calendar dates.");
    }
}
