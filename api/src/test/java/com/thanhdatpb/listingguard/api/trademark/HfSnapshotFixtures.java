package com.thanhdatpb.listingguard.api.trademark;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.thanhdatpb.listingguard.trademark.catalog.MarkStatus;
import com.thanhdatpb.listingguard.trademark.catalog.load.CatalogManifest;
import com.thanhdatpb.listingguard.trademark.catalog.load.NormalizationIdentity;
import com.thanhdatpb.listingguard.trademark.normalize.TextNormalizer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.UUID;

public final class HfSnapshotFixtures {
    private static final ObjectMapper JSON = new ObjectMapper();
    public static final String COVERAGE = "c".repeat(64);
    private static final String URL = "https://huggingface.co/datasets/" + HfSnapshotReview.DATASET;

    private HfSnapshotFixtures() {}

    public record Fileset(Path raw, String review, CatalogManifest.Entry entry) {
        public CatalogSnapshotEvidence evidence() {
            return HfSnapshotReview.verify(raw, review, entry);
        }

        public String importWith(TrademarkCatalogImporter importer, TrademarkRulesets rulesets) {
            return importer.importReviewedSnapshot(entry, raw, new TextNormalizer(rulesets.ruleset().normalization()),
                    NormalizationIdentity.of(rulesets.ruleset()), evidence(), () -> {}, 60).catalog().version();
        }
    }

    public static Fileset write(Path dir, String revision, LocalDate watermark, String coverage, List<String> records) throws Exception {
        String label = "hf-fixture-" + UUID.randomUUID().toString().substring(0, 8);
        String file = label + ".jsonl";
        byte[] content = bytes(String.join("\n", records) + "\n");
        Files.write(dir.resolve(file), content);
        var report = JSON.createObjectNode().put("format", "listing-guard/hf-convert-report/v1").put("remote", false)
                .put("completeness", "COMPLETE").put("outputSha256", sha(content)).put("recordErrors", 0)
                .put("recordsWritten", records.size()).put("filtersHash", "f".repeat(64))
                .put("rulesetVersion", "trademark-risk-2026-11b").putNull("minYear");
        report.putArray("problems");
        report.putObject("dataset").put("buildId", "synthetic-" + watermark)
                .put("dataCurrentThrough", watermark.toString()).put("annualCutoff", "2025-12-31");
        report.putObject("source").put("url", URL).put("source_date", watermark.toString());
        var files = report.putArray("files");
        var inventory = new java.util.ArrayList<String>();
        for (String table : List.of("case_file", "intl_class")) {
            String name = "data/" + table + "/fixture.parquet";
            String checksum = sha(bytes(revision + ":" + table));
            files.addObject().put("table", table).put("name", name).put("sha256", checksum).put("bytes", 100);
            inventory.add(table + " " + name + " 100 " + checksum);
        }
        byte[] reportBytes = JSON.writeValueAsBytes(report);
        Files.write(dir.resolve(file + ".report.json"), reportBytes);
        var review = new HfSnapshotReview(HfSnapshotReview.FORMAT, HfSnapshotReview.DATASET, revision, watermark.toString(),
                coverage, sha(bytes(String.join("\n", inventory))), sha(reportBytes));
        String reviewFile = label + ".review.json";
        JSON.writeValue(dir.resolve(reviewFile).toFile(), review);
        var source = new CatalogManifest.Source("uspto", file, "synthetic HF test", URL + "/tree/" + revision,
                "synthetic fixture", watermark, sha(content));
        return new Fileset(dir, reviewFile, new CatalogManifest.Entry(label, "jsonl-2", List.of(source), Set.of(21, 25),
                Set.of(MarkStatus.REGISTERED, MarkStatus.PENDING)));
    }

    private static byte[] bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    private static String sha(byte[] content) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
    }
}
