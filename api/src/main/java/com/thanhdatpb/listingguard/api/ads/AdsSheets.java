package com.thanhdatpb.listingguard.api.ads;

import com.thanhdatpb.listingguard.api.workspace.WorkspaceProperties;
import com.thanhdatpb.listingguard.workspace.sheets.*;
import java.util.*;
import org.springframework.stereotype.Component;
import static com.thanhdatpb.listingguard.api.ads.AdsModels.*;

/** Alias mapping applies to every input. No workbook, performance value or arbitrary input column leaves this boundary. */
@Component
@AdsEnabled
public class AdsSheets {
    public record Parsed(Template template, SheetGrid grid, int headerRow) {}
    private final AdsConfiguration config;
    private final SheetLimits limits;
    public AdsSheets(AdsConfiguration config, WorkspaceProperties properties) {
        this.config = config;
        this.limits = properties.exportLimits();
    }
    public Parsed parse(byte[] bytes, String sheet, int headerRow, Map<String, Set<String>> confirmed) {
        if (SheetReader.detect(bytes, limits) != SheetFormat.XLSX) { throw AdsFailure.invalid("xlsx-required"); }
        var grid = SheetReader.read(bytes, sheet, limits);
        if (headerRow < 1 || headerRow > grid.rowCount()) { throw AdsFailure.invalid("header-row"); }
        var headers = grid.row(headerRow);
        var columns = new LinkedHashMap<String, Integer>();
        for (var alias : config.aliases().entrySet()) {
            for (int c = 0; c < headers.size(); c++) {
                String header = headers.get(c).strip();
                if (alias.getValue().stream().anyMatch(header::equalsIgnoreCase)) {
                    if (columns.putIfAbsent(alias.getKey(), c) != null) { throw AdsFailure.invalid("ambiguous-column-" + alias.getKey()); }
                }
            }
        }
        String dialect = columns.containsKey("recordId") && !columns.containsKey("operation") ? "legacy" : "current";
        var report = SheetValidations.read(bytes, sheet, headerRow + 1, limits);
        var values = new LinkedHashMap<String, Set<String>>();
        columns.forEach((field, c) -> {
            if (report.allowed().containsKey(c)) { values.put(field, report.allowed().get(c)); }
        });
        if (confirmed != null) {
            for (var e : confirmed.entrySet()) {
                if (!Set.of("matchType", "biddingStrategy", "targeting", "state", "entity", "operation").contains(e.getKey())
                        || e.getValue() == null || e.getValue().isEmpty() || e.getValue().size() > SheetValidations.MAX_LIST
                        || e.getValue().stream().anyMatch(v -> v == null || v.isBlank() || v.length() > 200)) {
                    throw AdsFailure.invalid("valid-values");
                }
                // A declared Excel list is authoritative. Confirmation only fills an absent/unresolved list.
                values.putIfAbsent(e.getKey(), Set.copyOf(e.getValue()));
            }
        }
        return new Parsed(new Template(List.copyOf(headers), Map.copyOf(columns), Map.copyOf(values), dialect), grid, headerRow);
    }
    public void require(Template t, String... fields) {
        for (String field : fields) {
            if (!t.columns().containsKey(field)) { throw AdsFailure.invalid("missing-column-" + field); }
        }
    }
    public String cell(Template t, List<String> row, String field) {
        Integer col = t.columns().get(field);
        return col == null || col >= row.size() ? "" : row.get(col);
    }
    public List<Indexed> index(Parsed parsed) {
        Template t = parsed.template();
        require(t, "entity", "campaign", "state");
        var found = new ArrayList<Indexed>();
        var keys = new HashSet<String>();
        for (int n = parsed.headerRow() + 1; n <= parsed.grid().rowCount(); n++) {
            List<String> row = parsed.grid().row(n);
            if (row.stream().allMatch(String::isBlank)) { continue; }
            String product = cell(t, row, "product");
            if (!product.isBlank() && !config.value(t.dialect(), "SP").equalsIgnoreCase(product)) { continue; }
            String entityKey = config.key(t.dialect(), cell(t, row, "entity"));
            Entity entity;
            try { entity = entityKey.equals("NEGATIVE_KEYWORD") ? Entity.KEYWORD : Entity.valueOf(entityKey); }
            catch (IllegalArgumentException unsupported) { continue; }
            String idField = switch (entity) {
                case CAMPAIGN -> "campaignId";
                case AD_GROUP -> "adGroupId";
                case KEYWORD -> "keywordId";
                case PRODUCT_AD -> "productAdId";
            };
            String id = cell(t, row, t.dialect().equals("legacy") ? "recordId" : idField);
            if (id.isBlank()) { throw AdsFailure.invalid("index-id"); }
            var entry = new Indexed(entity, entityKey.equals("NEGATIVE_KEYWORD"), cell(t,row,"campaign"), cell(t,row,"adGroup"), cell(t,row,"keyword"),
                cell(t,row,"matchType"), cell(t,row,"sku"), cell(t,row,"campaignId"), cell(t,row,"adGroupId"), id, cell(t,row,"state"));
            if (entry.campaign().isBlank() || entity != Entity.CAMPAIGN && entry.adGroup().isBlank()
                    || entity == Entity.KEYWORD && (entry.keyword().isBlank() || entry.matchType().isBlank())
                    || entity == Entity.PRODUCT_AD && entry.sku().isBlank()) { throw AdsFailure.invalid("index-identity"); }
            if (!keys.add(identity(entry))) { throw AdsFailure.invalid("index-ambiguous"); }
            found.add(entry);
        }
        if (found.isEmpty()) { throw AdsFailure.invalid("index-empty"); }
        return List.copyOf(found);
    }
    public static String identity(Indexed i) {
        // Length-prefix components: names may contain any separator, and equality must be case sensitive.
        return key(i.entity().name(), Boolean.toString(i.negative()), i.campaign(), i.entity() == Entity.CAMPAIGN ? "" : i.adGroup(),
            i.entity() == Entity.KEYWORD ? i.keyword() : "", i.entity() == Entity.KEYWORD ? i.matchType() : "",
            i.entity() == Entity.PRODUCT_AD ? i.sku() : "");
    }
    public static String identity(Row r) {
        return identity(new Indexed(r.entity(), r.negative(), r.campaign(), r.adGroup(), r.keyword(), r.matchType(), r.sku(), "", "", "", ""));
    }
    public static String key(String... parts) {
        return Arrays.stream(parts).map(s -> s == null ? "0:" : s.length() + ":" + s).collect(java.util.stream.Collectors.joining());
    }
    public byte[] export(Template t, List<Row> rows, Map<String, Indexed> index) {
        var output = new ArrayList<List<SheetCell>>();
        for (Row row : rows) {
            Map<String, String> values = values(t, row, index);
            var cells = new ArrayList<>(Collections.nCopies(t.headers().size(), SheetCell.blank()));
            values.forEach((field,value) -> {
                Integer col = t.columns().get(field);
                if (col != null) { cells.set(col, SheetCell.text(value)); }
            });
            output.add(cells);
        }
        return SheetWriter.table(t.headers(), output, limits);
    }
    public Map<String, String> values(Template t, Row r, Map<String, Indexed> index) {
        var values = new LinkedHashMap<String, String>();
        String dialect = t.dialect();
        values.put("entity", config.value(dialect, r.negative() ? "NEGATIVE_KEYWORD" : r.entity().name()));
        values.put("product", config.value(dialect,"SP"));
        values.put("operation",config.value(dialect,r.operation().name()));
        values.put("campaign", r.campaign());
        values.put("adGroup", r.adGroup());
        if (r.operation() == Operation.UPDATE) {
            Indexed own = index.get(identity(r));
            if (own == null) { throw AdsFailure.invalid("update-id"); }
            if (dialect.equals("legacy")) { values.put("recordId", own.entityId()); }
            else {
                values.put("campaignId", r.entity() == Entity.CAMPAIGN ? own.entityId() : own.campaignId());
                if (r.entity() != Entity.CAMPAIGN) { values.put("adGroupId", r.entity() == Entity.AD_GROUP ? own.entityId() : own.adGroupId()); }
                if (r.entity() == Entity.KEYWORD) { values.put("keywordId", own.entityId()); }
                if (r.entity() == Entity.PRODUCT_AD) { values.put("productAdId", own.entityId()); }
            }
        } else {
            values.put("sku",r.sku());
            values.put("keyword",r.keyword());
            values.put("matchType",r.matchType());
            if (r.startDate() != null) { values.put("startDate", r.startDate().format(java.time.format.DateTimeFormatter.ofPattern(config.value(dialect,"DATE_PATTERN")))); }
            if (r.endDate() != null) { values.put("endDate", r.endDate().format(java.time.format.DateTimeFormatter.ofPattern(config.value(dialect,"DATE_PATTERN")))); }
            if (r.targeting() != null) { values.put("targeting",config.value(dialect,r.targeting().name())); }
            values.put("biddingStrategy",r.biddingStrategy());
        }
        if (r.state() != null) { values.put("state", config.value(dialect,r.state().name())); }
        if (r.bid() != null) { values.put(r.entity()==Entity.AD_GROUP && t.columns().containsKey("defaultBid") ? "defaultBid" : "bid",r.bid().toPlainString()); }
        if (r.budget() != null) { values.put("budget",r.budget().toPlainString()); }
        return values;
    }
    /** Unverified result format: only unique identity/ID matches are attached; row numbers alone are never trusted. */
    public List<ResultRow> results(Parsed p, List<Row> rows, Map<String, Indexed> index) {
        require(p.template(), "entity", "errorMessage");
        var result = new ArrayList<ResultRow>();
        Template t = p.template();
        for (int n = p.headerRow() + 1; n <= p.grid().rowCount(); n++) {
            var cells = p.grid().row(n);
            String product = cell(t,cells,"product");
            if (!product.isBlank() && !product.equalsIgnoreCase(config.value(t.dialect(),"SP"))) { continue; }
            String message = cell(t,cells,"errorMessage");
            String code = cell(t,cells,"errorCode");
            if (message.isBlank() && code.isBlank()) { continue; }
            String entity = config.key(t.dialect(),cell(t,cells,"entity"));
            List<Row> matches = rows.stream().filter(r -> (r.negative() ? "NEGATIVE_KEYWORD" : r.entity().name()).equals(entity))
                .filter(r -> resultMatches(t,cells,r,index)).toList();
            result.add(new ResultRow(n, matches.size() == 1 ? matches.getFirst().id() : null,
                bounded(code,200), bounded(message,2000), matches.size() == 1 ? "MATCHED" : matches.isEmpty() ? "UNMATCHED" : "AMBIGUOUS"));
        }
        return List.copyOf(result);
    }
    private boolean resultMatches(Template t, List<String> cells, Row r, Map<String, Indexed> index) {
        Indexed known = index.get(identity(r));
        String id = cell(t,cells, t.dialect().equals("legacy") ? "recordId" : switch(r.entity()) {
            case CAMPAIGN -> "campaignId"; case AD_GROUP -> "adGroupId"; case KEYWORD -> "keywordId"; case PRODUCT_AD -> "productAdId";
        });
        if (!id.isBlank() && known != null) { return id.equals(known.entityId()); }
        if (!Objects.equals(cell(t,cells,"campaign"),r.campaign())) { return false; }
        if (r.entity() != Entity.CAMPAIGN && !Objects.equals(cell(t,cells,"adGroup"),r.adGroup())) { return false; }
        return switch(r.entity()) {
            case CAMPAIGN, AD_GROUP -> true;
            case PRODUCT_AD -> Objects.equals(cell(t,cells,"sku"),r.sku());
            case KEYWORD -> Objects.equals(cell(t,cells,"keyword"),r.keyword()) && Objects.equals(cell(t,cells,"matchType"),r.matchType());
        };
    }
    private static String bounded(String value, int limit) { return value.length() <= limit ? value : value.substring(0,limit); }
}
