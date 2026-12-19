package com.thanhdatpb.listingguard.api.workspace.feed;

import com.thanhdatpb.listingguard.api.localcheck.LocalCheck;
import com.thanhdatpb.listingguard.workspace.sheets.SheetLimits;
import com.thanhdatpb.listingguard.workspace.sheets.SheetReader;
import com.thanhdatpb.listingguard.workspace.sheets.TextEncoding;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Properties;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

/** Manual, local-only check. Never prints a SKU or message. */
class FeedReportLocalCheckTest {
    private static final SheetLimits LIMITS = new SheetLimits(20 * 1024 * 1024, 10200, 1500, 0.01, 256 * 1024 * 1024, 64 * 1024 * 1024);

    @Test void inspectRealReportWithoutKeepingIt() {
        LocalCheck.run("LISTING_GUARD_REPORT_CHECK_FILE", FeedReportLocalCheckTest::inspect);
    }

    private static void inspect(byte[] bytes) throws IOException {
        String encodingName = System.getenv("LISTING_GUARD_REPORT_CHECK_ENCODING");
        TextEncoding encoding = encodingName == null ? null : TextEncoding.parse(encodingName)
                .orElseThrow(() -> new IllegalArgumentException("Unsupported encoding"));
        FeedReportParser.Report report;
        try {
            report = new FeedReportParser().parse(bytes, LIMITS, encoding);
        } catch (IllegalArgumentException refused) {
            // the parser's message quotes the widest row it saw, which can be a data row: it is not printed
            System.out.println("layout not recognised: " + LocalCheck.describe(refused));
            headerCandidates(bytes, encoding);
            return;
        }
        long errors = report.rows().stream().filter(row -> row.severity() == FeedReportParser.Severity.ERROR).count();
        long warnings = report.rows().stream().filter(row -> row.severity() == FeedReportParser.Severity.WARNING).count();
        long infos = report.rows().stream().filter(row -> row.severity() == FeedReportParser.Severity.INFO).count();
        long unknownLevels = report.rows().stream().filter(row -> row.rawLevel() != null).count();
        // rows with a SKU; the messages about the whole file are counted apart
        System.out.printf("layout=%s rows=%d errors=%d warnings=%d infos=%d unknownLevels=%d fileMessages=%d%n", report.layout(),
                report.rows().size(), errors, warnings, infos, unknownLevels, report.fileMessages().size());
        System.out.println("headers=" + LocalCheck.safe(report.headers()));
        roles(report.headers());
    }

    /** Of an unrecognised file: the header row of each sheet, found by the names that are already known. */
    private static void headerCandidates(byte[] bytes, TextEncoding encoding) throws IOException {
        if (encoding == TextEncoding.WINDOWS_1252 || encoding == TextEncoding.ISO_8859_1) {
            bytes = new String(bytes, encoding.charset()).getBytes(StandardCharsets.UTF_8);
        }
        var known = aliases().values().stream().flatMap(List::stream).toList();
        for (var sheet : SheetReader.inspect(bytes, LIMITS).sheets()) {
            var rows = SheetReader.read(bytes, sheet.name(), LIMITS).rows();
            for (var row : rows.subList(0, Math.min(200, rows.size()))) {
                if (row.stream().filter(cell -> known.contains(normal(cell))).count() >= 2) {
                    System.out.println("headerCandidate=" + LocalCheck.safe(row));
                    roles(row);
                    break;
                }
            }
        }
    }

    private static void roles(List<String> headers) throws IOException {
        var found = new TreeMap<String, String>();
        var all = aliases();
        all.forEach((role, names) -> headers.stream().filter(h -> names.contains(normal(h))).findFirst()
                .ifPresent(h -> found.put(role, LocalCheck.safe(h))));
        System.out.println("roles=" + found + " missing=" + all.keySet().stream().filter(r -> !found.containsKey(r)).toList());
    }

    private static TreeMap<String, List<String>> aliases() throws IOException {
        var source = new Properties();
        try (var stream = FeedReportParser.class.getResourceAsStream("/feed-report-header-aliases.properties")) {
            source.load(stream);
        }
        var result = new TreeMap<String, List<String>>();
        source.stringPropertyNames().forEach(key -> result.put(key,
                Arrays.stream(source.getProperty(key).split(",")).map(FeedReportLocalCheckTest::normal).toList()));
        return result;
    }

    private static String normal(String header) {
        return header.replace('\uFEFF', ' ').trim().toLowerCase(Locale.ROOT).replaceAll("[\\s_-]+", " ");
    }
}
