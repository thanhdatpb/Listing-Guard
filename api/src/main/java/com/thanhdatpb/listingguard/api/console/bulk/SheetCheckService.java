package com.thanhdatpb.listingguard.api.console.bulk;

import com.thanhdatpb.listingguard.api.check.CheckScope;
import com.thanhdatpb.listingguard.api.check.UnknownMarketplaceException;
import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
import com.thanhdatpb.listingguard.api.console.editor.EditorMarketplace;
import com.thanhdatpb.listingguard.api.ruleset.ActiveRulesets;
import com.thanhdatpb.listingguard.api.sheet.SheetCheckColumn;
import com.thanhdatpb.listingguard.api.sheet.SheetCheckFinding;
import com.thanhdatpb.listingguard.api.sheet.SheetCheckResult;
import com.thanhdatpb.listingguard.api.sheet.SheetCheckRow;
import com.thanhdatpb.listingguard.api.sheet.SheetRowLevel;
import com.thanhdatpb.listingguard.api.trademark.CatalogActivations;
import com.thanhdatpb.listingguard.api.trademark.TrademarkRulesets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.stereotype.Service;

/**
 * Checks a table of listings for the Google Sheets add-on (ADR-089). It calls the row-check service of ADR-087
 * ({@link RowCheckService}, the same service the bulk console page and the quick-check tab call), so the column
 * guessing, the checks, the cache identity, the plan packs and the quota are the bulk check's: a row that cannot be
 * read costs no quota, a row already checked is answered from the cache, and a run that runs out of quota keeps the
 * rows it already checked. Nothing here stores a listing: the rows live only in the call, as in the bulk check.
 *
 * <p>The request arrives as header names and cell values, so this service writes them as a TSV table (quoting a cell
 * that holds a tab, a line break or a quote, as a Sheet does) and lets the row-check service read it. The answer is
 * always in Vietnamese: the add-on's sellers read the result in the Sheet, and the rule messages of the rulesets are
 * Vietnamese already, so the run is done with the Vietnamese locale.
 */
@Service
@ConditionalOnProperty(prefix = "listing-guard.console", name = "enabled", havingValue = "true")
public class SheetCheckService {

    /** The longest flagged passage kept in an answer, so a long cell cannot bloat the response. */
    static final int MAX_TEXT_CHARS = 200;

    private final RowCheckService rowChecks;
    private final ActiveRulesets listingRules;
    private final TrademarkRulesets trademarkRulesets;
    private final CatalogActivations catalogActivations;

    public SheetCheckService(RowCheckService rowChecks, ActiveRulesets listingRules, TrademarkRulesets trademarkRulesets,
                             CatalogActivations catalogActivations) {
        this.rowChecks = rowChecks;
        this.listingRules = listingRules;
        this.trademarkRulesets = trademarkRulesets;
        this.catalogActivations = catalogActivations;
    }

    /**
     * @throws UnknownMarketplaceException for a marketplace the API does not know
     * @throws IllegalArgumentException    for a scope or mapping target the API does not know, or a mapping that cannot run
     * @throws RowCheckService.Refusal     when the table cannot be read or holds more rows than the deployment allows
     */
    public SheetCheckResult check(UUID clientId, String marketplaceCode, String scope, List<String> columns,
                                  List<List<String>> rows, Map<String, String> mapping, String productType) {
        EditorMarketplace marketplace = EditorMarketplace.parse(marketplaceCode)
                .orElseThrow(() -> new UnknownMarketplaceException(marketplaceCode, List.of("ETSY", "AMAZON")));
        CheckScope.Kind scopeKind = scopeKind(scope);
        if (productType != null && !productType.isBlank()) {
            // an undeclared product type is refused before anything is stored or counted, as in the trademark check
            trademarkRulesets.ruleset().productClasses().classesOf(productType.strip());
        }
        String text = toTsv(columns, rows);
        RowCheckService.Prepared prepared;
        try {
            prepared = rowChecks.prepare(text, marketplace, '\t', BulkTable.HeaderMode.YES);
        } catch (BulkTable.Refused e) {
            throw new RowCheckService.Refusal(e.status, e.status == 413 ? "size" : "invalid-table");
        }
        if (mapping != null && !mapping.isEmpty()) {
            prepared = rowChecks.withMapping(prepared, correctedMapping(marketplace, prepared, mapping), marketplace);
        }
        List<String> problems = rowChecks.mappingProblems(prepared, marketplace);
        if (!problems.isEmpty()) {
            throw new IllegalArgumentException(String.join(" ", problems));
        }
        CheckScope checkScope = scopeKind == CheckScope.Kind.CONTENT
                ? CheckScope.content(prepared.mapping().mappedFields(marketplace)) : CheckScope.FULL;
        Locale previous = LocaleContextHolder.getLocale();
        BulkResult result;
        try {
            LocaleContextHolder.setLocale(Locale.forLanguageTag("vi"));
            result = rowChecks.check(clientId, marketplace, prepared, checkScope, productType);
        } finally {
            LocaleContextHolder.setLocale(previous);
        }
        return toResult(marketplace, scopeKind, columns, prepared, result);
    }

    private static CheckScope.Kind scopeKind(String scope) {
        if (scope == null || scope.isBlank()) {
            return CheckScope.Kind.CONTENT;
        }
        return switch (scope.strip().toLowerCase(Locale.ROOT)) {
            case "content" -> CheckScope.Kind.CONTENT;
            case "full" -> CheckScope.Kind.FULL;
            default -> throw new IllegalArgumentException("Unknown scope: " + scope.strip());
        };
    }

    /** The mapping the seller corrected: a header name to a target, with every other column keeping its guess. */
    private ColumnMapping correctedMapping(EditorMarketplace marketplace, RowCheckService.Prepared prepared,
                                           Map<String, String> mapping) {
        List<String> targets = new ArrayList<>();
        for (int i = 0; i < prepared.labels().size(); i++) {
            String label = prepared.labels().get(i);
            String corrected = mapping.get(label);
            if (corrected == null) {
                targets.add(prepared.mapping().targetOf(i));
                continue;
            }
            String key = corrected.trim();
            if (BulkTargets.find(marketplace, key).isEmpty()) {
                throw new IllegalArgumentException("Unknown column target for '" + label + "': " + key);
            }
            targets.add(key);
        }
        return new ColumnMapping(targets, Map.of());
    }

    /** The table as TSV: a cell holding a tab, a line break or a quote is quoted, with quotes doubled. */
    static String toTsv(List<String> columns, List<List<String>> rows) {
        StringBuilder text = new StringBuilder();
        writeRow(text, columns);
        for (List<String> row : rows) {
            text.append('\n');
            writeRow(text, row == null ? List.of() : row);
        }
        return text.toString();
    }

    private static void writeRow(StringBuilder text, List<String> cells) {
        for (int i = 0; i < cells.size(); i++) {
            if (i > 0) {
                text.append('\t');
            }
            String cell = cells.get(i) == null ? "" : cells.get(i);
            if (cell.indexOf('\t') >= 0 || cell.indexOf('\n') >= 0 || cell.indexOf('\r') >= 0 || cell.indexOf('"') >= 0) {
                text.append('"').append(cell.replace("\"", "\"\"")).append('"');
            } else {
                text.append(cell);
            }
        }
    }

    private SheetCheckResult toResult(EditorMarketplace marketplace, CheckScope.Kind scopeKind, List<String> columns,
                                      RowCheckService.Prepared prepared, BulkResult result) {
        List<SheetCheckColumn> mapping = new ArrayList<>();
        for (int i = 0; i < columns.size(); i++) {
            String target = i < prepared.mapping().targets().size() ? prepared.mapping().targetOf(i) : BulkTargets.SKIP;
            mapping.add(new SheetCheckColumn(columns.get(i), target.isEmpty() ? null : target));
        }
        List<SheetCheckRow> rows = new ArrayList<>();
        for (BulkResult.Row row : result.rows()) {
            rows.add(toRow(row, prepared, columns));
        }
        var trademark = trademarkRulesets.ruleset();
        return new SheetCheckResult(marketplace.code(), scopeKind.name().toLowerCase(Locale.ROOT),
                listingRules.get(marketplace.code()).config().version(), trademark.version(),
                catalogActivations.current().map(CatalogActivations.Activation::catalogVersion).orElse(null),
                trademark.checkedAt(), result.disclaimer(), Instant.now(), List.copyOf(rows),
                List.copyOf(result.skippedFields()), List.copyOf(result.notes()), List.copyOf(mapping));
    }

    private SheetCheckRow toRow(BulkResult.Row row, RowCheckService.Prepared prepared, List<String> columns) {
        List<SheetCheckFinding> findings = new ArrayList<>();
        if (row.detail() != null) {
            Stream.of(row.detail().rules().items(), row.detail().trademark().items(), row.detail().variation().items())
                    .flatMap(List::stream)
                    .forEach(item -> findings.add(toFinding(item, row, prepared, columns)));
        }
        return new SheetCheckRow(row.index(), row.line(), row.sku(), levelOf(row.status()), row.summary(),
                List.copyOf(findings));
    }

    private static SheetRowLevel levelOf(BulkResult.Status status) {
        return switch (status) {
            case OK -> SheetRowLevel.OK;
            case OK_CONTENT -> SheetRowLevel.OK_CONTENT;
            case WARNING -> SheetRowLevel.WARNING;
            case ERROR -> SheetRowLevel.ERROR;
            case UNREADABLE -> SheetRowLevel.UNREADABLE;
            case NOT_CHECKED -> SheetRowLevel.NOT_CHECKED;
            case EMPTY -> SheetRowLevel.EMPTY;
        };
    }

    /** A finding with the column it points at and the flagged passage of that column's cell. */
    private SheetCheckFinding toFinding(BulkResult.Item item, BulkResult.Row row, RowCheckService.Prepared prepared,
                                        List<String> columns) {
        int columnIndex = columnOf(item.field(), prepared, row, item);
        String header = columnIndex < 0 ? null : columns.get(columnIndex);
        String cell = columnIndex < 0 || row.index() - 1 >= prepared.rows().size() ? null
                : cellOf(prepared.rows().get(row.index() - 1), columnIndex);
        return new SheetCheckFinding(item.ruleId(), item.level(), item.field(), header, passage(item, cell),
                item.message(), item.suggestion());
    }

    /**
     * The column of a finding: the first column whose target is the field the finding names (a tag rule names 'tags',
     * a title rule 'title'). When several columns share the target, the one whose cell holds the passage wins.
     */
    private int columnOf(String field, RowCheckService.Prepared prepared, BulkResult.Row row, BulkResult.Item item) {
        if (field == null || field.isBlank()) {
            return -1;
        }
        String base = field.split("[\\[.]", 2)[0];
        int first = -1;
        for (int i = 0; i < prepared.mapping().targets().size(); i++) {
            if (!base.equals(prepared.mapping().targetOf(i))) {
                continue;
            }
            if (first < 0) {
                first = i;
            }
            if (row.index() - 1 < prepared.rows().size()) {
                String cell = cellOf(prepared.rows().get(row.index() - 1), i);
                if (cell != null && item.value() != null && !item.value().isBlank() && cell.contains(item.value())) {
                    return i;
                }
            }
        }
        return first;
    }

    private static String cellOf(DelimitedText.Row row, int column) {
        return column < row.cells().size() ? row.cells().get(column) : null;
    }

    /**
     * The flagged passage: the value the rule is about, else the flagged span of the cell when it fits, else the cell
     * itself (a trademark span is into one value of a multi-value field, which no single cell holds on its own).
     */
    static String passage(BulkResult.Item item, String cell) {
        if (item.value() != null && !item.value().isBlank()) {
            return clip(item.value());
        }
        if (cell != null && !cell.isBlank()) {
            if (item.spanStart() >= 0 && item.spanEnd() > item.spanStart() && item.spanEnd() <= cell.length()) {
                return clip(cell.substring(item.spanStart(), item.spanEnd()));
            }
            return clip(cell);
        }
        return null;
    }

    private static String clip(String text) {
        return text.length() <= MAX_TEXT_CHARS ? text : text.substring(0, MAX_TEXT_CHARS);
    }
}
