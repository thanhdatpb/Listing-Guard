package com.thanhdatpb.listingguard.api.workspace.feed;

import com.thanhdatpb.listingguard.workspace.sheets.SheetLimits;
import com.thanhdatpb.listingguard.workspace.sheets.SheetRejected;
import com.thanhdatpb.listingguard.workspace.sheets.TextEncoding;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FeedReportParserTest {
    private static final SheetLimits LIMITS = new SheetLimits(20 * 1024 * 1024, 10200, 1500, 0.01, 256 * 1024 * 1024, 64 * 1024 * 1024);
    private final FeedReportParser parser = new FeedReportParser();

    private byte[] file(String name) throws IOException {
        return Files.readAllBytes(Path.of("src/test/resources/feed-reports", name));
    }

    @Test void readsMessageRowsAndKeepsDuplicateSkus() throws IOException {
        var report = parser.parse(file("row-per-message.txt"), LIMITS);
        assertThat(report.layout()).isEqualTo(FeedReportParser.Layout.ROW_PER_MESSAGE);
        assertThat(report.rows()).hasSize(3);
        assertThat(report.rows().get(0).sku()).isEqualTo(report.rows().get(1).sku());
        assertThat(report.rows().get(2).sku()).isEqualTo("OUTSIDE-1");
    }

    @Test void readsXlsxAndReturnedTemplate() throws IOException {
        assertThat(parser.parse(file("row-per-message.xlsx"), LIMITS).rows()).hasSize(1);
        var returned = parser.parse(file("returned-template.xlsx"), LIMITS);
        assertThat(returned.layout()).isEqualTo(FeedReportParser.Layout.RETURNED_TEMPLATE);
        assertThat(returned.rows()).hasSize(1);
    }

    @Test void readsBomAndExplicitWindows1252() throws IOException {
        assertThat(parser.parse(file("utf8-bom.txt"), LIMITS).rows()).hasSize(1);
        assertThat(parser.parse(file("windows-1252.txt"), LIMITS, TextEncoding.WINDOWS_1252).rows().getFirst().message()).isEqualTo("Café issue");
    }

    @Test void rejectsEmptyAndUnknownWithHeaders() throws IOException {
        assertThatThrownBy(() -> parser.parse(file("empty.txt"), LIMITS)).isInstanceOf(SheetRejected.class);
        assertThatThrownBy(() -> parser.parse(file("unknown.txt"), LIMITS)).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("chưa đọc được report").hasMessageContaining("Identifier");
    }

    @Test void readsHyphenatedHeaderNamesAndErrorType() throws IOException {
        var report = parser.parse(file("hyphen-headers.txt"), LIMITS);
        assertThat(report.rows()).containsExactly(
                new FeedReportParser.Row("DEMO-1", FeedReportParser.Severity.ERROR, "E-1", "Invented error", null, null));
    }

    @Test void skipsASummaryAboveTheHeaderAndNeverReadsADataRowAsAHeader() throws IOException {
        var report = parser.parse(file("preamble.txt"), LIMITS);
        assertThat(report.headers()).contains("original-record-number", "error-message");
        // the second data row holds the words "sku" and "message"
        assertThat(report.rows()).extracting(FeedReportParser.Row::sku).containsExactly("DEMO-1", "sku");
        assertThat(report.rows()).extracting(FeedReportParser.Row::message).containsExactly("Invented error", "message");
    }

    @Test void keepsAMessageWithoutSkuAsAMessageAboutTheFile() throws IOException {
        var report = parser.parse(file("blank-sku.txt"), LIMITS);
        assertThat(report.rows()).extracting(FeedReportParser.Row::sku).containsExactly("DEMO-1");
        assertThat(report.fileMessages()).extracting(FeedReportParser.Row::sku, FeedReportParser.Row::message)
                .containsExactly(org.assertj.core.groups.Tuple.tuple("", "Invented file problem"));
    }

    @Test void keepsTheLabelOfAnUnknownLevelAndCountsTheRowAsAWarning() throws IOException {
        var row = parser.parse(file("unknown-severity.txt"), LIMITS).rows().getFirst();
        assertThat(row.severity()).isEqualTo(FeedReportParser.Severity.WARNING);
        assertThat(row.rawLevel()).isEqualTo("SEVERE-DEMO");
    }

    @Test void readsFiveThousandRowsWithinWorkspaceLimits() throws IOException {
        assertThat(parser.parse(file("five-thousand.txt"), LIMITS).rows()).hasSize(5000);
    }
}
