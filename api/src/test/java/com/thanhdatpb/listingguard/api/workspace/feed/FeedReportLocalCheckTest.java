package com.thanhdatpb.listingguard.api.workspace.feed;

import com.thanhdatpb.listingguard.workspace.sheets.SheetLimits;
import com.thanhdatpb.listingguard.workspace.sheets.TextEncoding;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** Manual, local-only check. Never prints a SKU or message. */
class FeedReportLocalCheckTest {
    @Test void inspectRealReportWithoutKeepingIt() throws Exception {
        String named = System.getenv("LISTING_GUARD_REPORT_CHECK_FILE");
        assumeTrue(named != null && !named.isBlank());
        Path file = Path.of(named).toRealPath();
        assumeTrue(!file.startsWith(Path.of("..").toAbsolutePath().toRealPath()), "Use a file outside the repository");
        String encodingName = System.getenv("LISTING_GUARD_REPORT_CHECK_ENCODING");
        TextEncoding encoding = encodingName == null ? null : TextEncoding.parse(encodingName)
                .orElseThrow(() -> new IllegalArgumentException("Unsupported encoding"));
        var report = new FeedReportParser().parse(Files.readAllBytes(file),
                new SheetLimits(20 * 1024 * 1024, 10200, 1500, 0.01, 256 * 1024 * 1024, 64 * 1024 * 1024), encoding);
        long errors = report.rows().stream().filter(row -> row.severity() == FeedReportParser.Severity.ERROR).count();
        long warnings = report.rows().stream().filter(row -> row.severity() == FeedReportParser.Severity.WARNING).count();
        long unknownLevels = report.rows().stream().filter(row -> row.rawLevel() != null).count();
        // rows with a SKU; the messages about the whole file are counted apart
        System.out.printf("layout=%s rows=%d errors=%d warnings=%d unknownLevels=%d fileMessages=%d headers=%s%n", report.layout(),
                report.rows().size(), errors, warnings, unknownLevels, report.fileMessages().size(), report.headers());
    }
}
