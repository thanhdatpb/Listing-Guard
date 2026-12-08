package com.thanhdatpb.listingguard.trademark.catalog.load;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DataBundleManifestTest {

    @TempDir
    Path dir;

    @Test
    void roundTripsAndVerifiesSha256AndRowCounts() throws Exception {
        String content = "{\"normalized\":\"zorvex\",\"live_serial_count\":1}\n";
        Path stats = dir.resolve("tm_text_stats.jsonl");
        Files.writeString(stats, content, StandardCharsets.UTF_8);
        String sha = CatalogImport.sha256(content.getBytes(StandardCharsets.UTF_8));

        DataBundleManifest manifest = new DataBundleManifest(
                DataBundleManifest.FORMAT,
                "bundle-2026-12",
                "uspto-hf-2026-10",
                Instant.parse("2026-12-08T10:00:00Z"),
                "none",
                List.of(new DataBundleManifest.Source(
                        "uspto_hf",
                        "illeatmyhat/uspto-trademarks",
                        "https://huggingface.co/datasets/illeatmyhat/uspto-trademarks",
                        "rev-1",
                        "CC0-1.0",
                        LocalDate.of(2026, 12, 8),
                        "a".repeat(64))),
                List.of(new DataBundleManifest.BundleFile(
                        DataBundleManifest.Role.TM_TEXT_STATS,
                        "tm_text_stats.jsonl",
                        DataBundleManifest.FILE_FORMAT_JSONL_1,
                        1L,
                        sha)),
                Map.of("drawing_codes", "lookup-verified"));

        Files.writeString(dir.resolve(DataBundleManifest.MANIFEST_FILE), manifest.toYaml(), StandardCharsets.UTF_8);

        DataBundleManifest loaded = DataBundleManifest.load(dir);
        loaded.verifyFiles(dir);
        assertThat(loaded.version()).isEqualTo("bundle-2026-12");
        assertThat(loaded.embeddingModelId()).isEqualTo("none");
        assertThat(loaded.codeVerification()).containsEntry("drawing_codes", "lookup-verified");
    }

    @Test
    void rejectsTamperedSha256RowMismatchAndUnknownKeys() throws Exception {
        String content = "{\"normalized\":\"zorvex\"}\n";
        Files.writeString(dir.resolve("tm_text_stats.jsonl"), content, StandardCharsets.UTF_8);
        String sha = CatalogImport.sha256(content.getBytes(StandardCharsets.UTF_8));

        DataBundleManifest manifest = new DataBundleManifest(
                DataBundleManifest.FORMAT,
                "bundle-2026-12",
                "uspto-hf-2026-10",
                Instant.parse("2026-12-08T10:00:00Z"),
                "none",
                List.of(new DataBundleManifest.Source(
                        "uspto_hf", "ds", "https://example.invalid/ds", "rev-1", "CC0-1.0",
                        LocalDate.of(2026, 12, 8), "b".repeat(64))),
                List.of(new DataBundleManifest.BundleFile(
                        DataBundleManifest.Role.TM_TEXT_STATS,
                        "tm_text_stats.jsonl",
                        DataBundleManifest.FILE_FORMAT_JSONL_1,
                        1L,
                        sha)),
                Map.of());
        Files.writeString(dir.resolve(DataBundleManifest.MANIFEST_FILE), manifest.toYaml(), StandardCharsets.UTF_8);

        Files.writeString(dir.resolve("tm_text_stats.jsonl"), "{\"normalized\":\"changed\"}\n", StandardCharsets.UTF_8);
        assertThatThrownBy(() -> DataBundleManifest.load(dir).verifyFiles(dir))
                .isInstanceOf(CatalogFormatException.class)
                .hasMessageContaining("SHA-256 differs");

        Files.writeString(dir.resolve("tm_text_stats.jsonl"), content + "{\"normalized\":\"extra\"}\n", StandardCharsets.UTF_8);
        assertThatThrownBy(() -> DataBundleManifest.load(dir).verifyFiles(dir))
                .isInstanceOf(CatalogFormatException.class)
                .hasMessageContaining("SHA-256 differs");

        String badYaml = manifest.toYaml() + "unexpected_key: value\n";
        assertThatThrownBy(() -> DataBundleManifest.parse(badYaml, "test"))
                .isInstanceOf(CatalogFormatException.class)
                .hasMessageContaining("Unknown key");
    }
}
