package com.thanhdatpb.listingguard.api.trademark.sync;

import static com.thanhdatpb.listingguard.api.trademark.sync.UsptoSyncTestFiles.caseFile;
import static com.thanhdatpb.listingguard.api.trademark.sync.UsptoSyncTestFiles.live;
import static com.thanhdatpb.listingguard.api.trademark.sync.UsptoSyncTestFiles.xml;
import static com.thanhdatpb.listingguard.api.trademark.sync.UsptoSyncTestFiles.zip;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.thanhdatpb.listingguard.api.trademark.UsptoConvertProperties;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;
import org.springframework.core.io.DefaultResourceLoader;

/**
 * {@code uspto odp-check} against the stand-in of the public ODP documentation (no real network, synthetic files): it lists
 * the latest files, downloads the smallest, checks it, reads it and counts the events of the watched classes, and it tells
 * what went wrong without the key.
 */
class UsptoOdpCheckRunnerTest {

    private static final String KEY = UsptoOdpFlowTest.KEY;
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-02T03:00:00Z"), ZoneOffset.UTC);

    @TempDir
    Path dir;

    private UsptoSyncProperties properties(UsptoOdpFlowTest.Odp odp, String key, String filesPointer) {
        Map<String, String> values = new HashMap<>(Map.of(
                "listing-guard.trademark.uspto.sync.download.enabled", "true",
                "listing-guard.trademark.uspto.sync.download.api-key", key,
                "listing-guard.trademark.uspto.sync.download.base-url", odp.apiUrl(),
                "listing-guard.trademark.uspto.sync.download.allowed-hosts", "127.0.0.1",
                "listing-guard.trademark.uspto.sync.download.min-interval", "0s",
                "listing-guard.trademark.uspto.sync.download.initial-backoff", "1ms",
                "listing-guard.trademark.uspto.sync.download.max-attempts", "2"));
        if (filesPointer != null) {
            values.put("listing-guard.trademark.uspto.sync.download.files-pointer", filesPointer);
        }
        return new Binder(new MapConfigurationPropertySource(values))
                .bindOrCreate("listing-guard.trademark.uspto.sync", UsptoSyncProperties.class);
    }

    private static UsptoConvertProperties convert() {
        return new UsptoConvertProperties(false, "classpath:uspto/uspto-status-map-2026-11.yaml",
                "classpath:uspto/uspto-convert-filters-2026-11.yaml", false, 1_000_000);
    }

    private String run(UsptoSyncProperties properties) throws IOException {
        ByteArrayOutputStream captured = new ByteArrayOutputStream();
        new UsptoOdpCheckRunner(properties, convert(), new DefaultResourceLoader(),
                new PrintStream(captured, true, StandardCharsets.UTF_8), CLOCK).check(dir.resolve("daily"));
        return captured.toString(StandardCharsets.UTF_8);
    }

    @Test
    void listsTheLatestFilesDownloadsTheSmallestAndCountsTheEvents() throws Exception {
        try (UsptoOdpFlowTest.Odp odp = new UsptoOdpFlowTest.Odp()) {
            // the smallest file: one granted registration and one new application in watched classes, one in a class nobody
            // watches, and a code the status map does not list
            odp.files.put("apc261130.zip", zip("apc261130.zip", xml(
                    caseFile("97000001", "20261130", "Zorvex", "4000", "700", "025"),
                    caseFile("97000002", "20261130", "Brask", "4000", "630", "009"),
                    caseFile("97000003", "20261130", "Quill", "4000", "700", "003"),
                    caseFile("97000004", "20261130", "Marlow", "4000", "999", "014"))));
            odp.files.put("apc261201.zip", zip("apc261201.zip", xml(live("97000011", "20261201", "Aaa"),
                    live("97000012", "20261201", "Bbb"), live("97000013", "20261201", "Ccc"),
                    live("97000014", "20261201", "Ddd"), live("97000015", "20261201", "Eee"),
                    live("97000016", "20261201", "Fff"), live("97000017", "20261201", "Ggg"),
                    live("97000018", "20261201", "Hhh"), live("97000019", "20261201", "Iii"))));

            String output = run(properties(odp, KEY, null));

            assertThat(output).contains("1. Listing OK: 2 file(s)").contains("apc261130.zip").contains("apc261201.zip");
            assertThat(output).contains("2. Download OK: apc261130.zip").contains("1 attempt(s)");
            assertThat(output).contains("3. Size matches the listing").contains("the listing gives no checksum");
            assertThat(output).contains("4. Read OK").contains("Records: 4, of them 3 in the classes");
            assertThat(output).containsPattern("registration granted \\(700\\)\\s+1")
                    .containsPattern("new application\\s+1").containsPattern("code the map does not list\\s+1");
            assertThat(output).contains("WARNING: codes the status map does not list").contains("999=1");
            assertThat(output).contains("ODP check passed").contains("Nothing was written to the database");
            assertThat(output).as("the key is never printed").doesNotContain(KEY);
            try (var files = Files.list(dir.resolve("daily"))) {
                assertThat(files.map(p -> p.getFileName().toString()).toList()).containsExactly("apc261130.zip");
            }
            assertThat(odp.storageKeyHeaders).containsOnly("null");
        }
    }

    @Test
    void withoutAKeyItRequestsNothingAndSaysWhy() throws Exception {
        try (UsptoOdpFlowTest.Odp odp = new UsptoOdpFlowTest.Odp()) {
            assertThatThrownBy(() -> run(properties(odp, "", null))).isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("LISTING_GUARD_USPTO_ODP_API_KEY is empty")
                    .hasMessageContaining("Nothing was requested");
            assertThat(odp.apiRequests).isEmpty();
        }
    }

    @Test
    void aRefusedKeyEndsWithTheReasonAndWithoutTheKey() throws Exception {
        try (UsptoOdpFlowTest.Odp odp = new UsptoOdpFlowTest.Odp()) {
            odp.files.put("apc261130.zip", zip("apc261130.zip", xml(live("97000001", "20261130", "Zorvex"))));
            odp.keyValid = false;

            assertThatThrownBy(() -> run(properties(odp, KEY, null))).isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("1. the listing failed (REFUSED)")
                    .hasMessageContaining("khoá ODP không hợp lệ hoặc hết hạn")
                    .satisfies(e -> assertThat(e.getMessage()).doesNotContain(KEY));
        }
    }

    @Test
    void aListingWithoutTheDocumentedFileListIsReported() throws Exception {
        try (UsptoOdpFlowTest.Odp odp = new UsptoOdpFlowTest.Odp()) {
            odp.files.put("apc261130.zip", zip("apc261130.zip", xml(live("97000001", "20261130", "Zorvex"))));

            assertThatThrownBy(() -> run(properties(odp, KEY, "/somewhere/else")))
                    .isInstanceOf(IllegalStateException.class).hasMessageContaining("has no file list at /somewhere/else");
        }
    }
}
