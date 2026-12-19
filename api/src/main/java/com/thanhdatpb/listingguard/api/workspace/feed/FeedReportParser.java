package com.thanhdatpb.listingguard.api.workspace.feed;

import com.thanhdatpb.listingguard.workspace.sheets.SheetGrid;
import com.thanhdatpb.listingguard.workspace.sheets.SheetLimits;
import com.thanhdatpb.listingguard.workspace.sheets.SheetReader;
import com.thanhdatpb.listingguard.workspace.sheets.TextEncoding;
import java.nio.charset.StandardCharsets;

import java.io.IOException;
import java.io.InputStream;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;

/** Reads only recognized report layouts. The aliases, not column positions, define the contract. */
public final class FeedReportParser {
    public enum Layout { ROW_PER_MESSAGE, RETURNED_TEMPLATE }
    public enum Severity { ERROR, WARNING, INFO }
    /** {@code rawLevel} is null for a recognised level; otherwise the report's own label and {@code severity} is WARNING. */
    public record Row(String sku, Severity severity, String code, String message, String field, String rawLevel) { }
    /** {@code fileMessages} are rows with a message and no SKU: they are about the whole file, so their {@code sku} is empty. */
    public record Report(Layout layout, List<String> headers, List<Row> rows, List<Row> fileMessages) { }

    private final Map<String, Set<String>> aliases;

    public FeedReportParser() {
        Properties source = new Properties();
        try (InputStream stream = FeedReportParser.class.getResourceAsStream("/feed-report-header-aliases.properties")) {
            if (stream == null) throw new IllegalStateException("Missing report header aliases");
            source.load(stream);
        } catch (IOException e) {
            throw new IllegalStateException("Cannot load report header aliases", e);
        }
        aliases = new HashMap<>();
        for (String key : source.stringPropertyNames()) {
            Set<String> values = new HashSet<>();
            Arrays.stream(source.getProperty(key).split(",")).map(FeedReportParser::normal).forEach(values::add);
            aliases.put(key, Set.copyOf(values));
        }
    }

    public Report parse(byte[] bytes, SheetLimits limits) {
        return parse(bytes, limits, null);
    }

    /** An explicit text encoding is required for legacy single-byte files; it is never inferred. */
    public Report parse(byte[] bytes, SheetLimits limits, TextEncoding encoding) {
        if (encoding == TextEncoding.WINDOWS_1252 || encoding == TextEncoding.ISO_8859_1) {
            if (bytes.length > limits.maxBytes()) throw new IllegalArgumentException("Report vượt quá giới hạn kích thước");
            bytes = new String(bytes, encoding.charset()).getBytes(StandardCharsets.UTF_8);
        }
        var workbook = SheetReader.inspect(bytes, limits);
        Report found = null;
        List<String> observed = new ArrayList<>();
        for (var sheet : workbook.sheets()) {
            SheetGrid grid = SheetReader.read(bytes, sheet.name(), limits);
            int scan = Math.min(grid.rowCount(), 200);
            for (int line = 1; line <= scan; line++) {
                List<String> headers = grid.row(line);
                if (headers.stream().allMatch(String::isBlank)) continue;
                if (headers.size() > observed.size()) observed = headers;
                Map<String, Integer> columns = columns(headers);
                boolean common = columns.containsKey("sku") && columns.containsKey("message");
                boolean messageLayout = common && columns.containsKey("severity");
                boolean templateLayout = common && columns.containsKey("template_status");
                if (messageLayout == templateLayout) continue;
                if (found != null) throw unknown(headers);
                Layout layout = messageLayout ? Layout.ROW_PER_MESSAGE : Layout.RETURNED_TEMPLATE;
                List<Row> rows = new ArrayList<>();
                List<Row> fileMessages = new ArrayList<>();
                for (int dataLine = line + 1; dataLine <= grid.rowCount(); dataLine++) {
                    List<String> cells = grid.row(dataLine);
                    if (cells.stream().allMatch(String::isBlank)) continue;
                    String sku = cell(cells, columns, "sku").trim();
                    String message = cell(cells, columns, "message");
                    if (sku.length() > 255) throw new IllegalArgumentException("SKU trong report quá dài");
                    if (message.isBlank()) {
                        // A returned template can contain successful rows with no message.
                        if (layout == Layout.RETURNED_TEMPLATE) continue;
                        throw unknown(headers);
                    }
                    String level = cell(cells, columns, messageLayout ? "severity" : "template_status").trim();
                    Severity severity = severity(level);
                    (sku.isEmpty() ? fileMessages : rows).add(new Row(sku, severity == null ? Severity.WARNING : severity,
                            cap(blankToNull(cell(cells, columns, "code")), 255),
                            message.length() > 4000 ? message.substring(0, 4000) : message,
                            cap(blankToNull(cell(cells, columns, "field")), 255),
                            severity == null ? cap(level, 255) : null));
                    if (rows.size() + fileMessages.size() > limits.maxRows()) {
                        throw new IllegalArgumentException("Report vượt quá giới hạn số dòng");
                    }
                }
                found = new Report(layout, List.copyOf(headers), List.copyOf(rows), List.copyOf(fileMessages));
                break; // the rows under a header are data, never another header
            }
        }
        if (found == null) throw unknown(observed);
        return found;
    }

    private Map<String, Integer> columns(List<String> headers) {
        Map<String, Integer> result = new HashMap<>();
        for (int i = 0; i < headers.size(); i++) {
            String header = normal(headers.get(i));
            for (var entry : aliases.entrySet()) {
                if (entry.getValue().contains(header) && result.putIfAbsent(entry.getKey(), i) != null) throw unknown(headers);
            }
        }
        return result;
    }

    private static String cell(List<String> row, Map<String, Integer> columns, String key) {
        Integer index = columns.get(key);
        return index == null || index >= row.size() ? "" : row.get(index);
    }

    private static Severity severity(String value) {
        return switch (normal(value)) {
            case "error", "failed", "failure" -> Severity.ERROR;
            case "warning", "warn" -> Severity.WARNING;
            case "info", "information", "success" -> Severity.INFO;
            default -> null;
        };
    }

    private static String normal(String value) {
        return Normalizer.normalize(value.replace('\uFEFF', ' ').trim(), Normalizer.Form.NFKC).toLowerCase(Locale.ROOT).replaceAll("[\\s_-]+", " ");
    }

    private static String blankToNull(String value) { return value.isBlank() ? null : value; }

    private static String cap(String value, int length) { return value == null || value.length() <= length ? value : value.substring(0, length); }

    private static IllegalArgumentException unknown(List<String> headers) {
        return new IllegalArgumentException("chưa đọc được report; headers: " + String.join(", ", headers));
    }
}
