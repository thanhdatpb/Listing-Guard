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
    public record Parsed(Product product, Template template, SheetGrid grid, int headerRow) {}
    private final AdsConfiguration config;
    private final SheetLimits limits;
    public AdsSheets(AdsConfiguration config, WorkspaceProperties properties) {
        this.config = config;
        this.limits = properties.exportLimits();
    }
    public Parsed parse(Product product, byte[] bytes, String sheet, int headerRow, Map<String, Set<String>> confirmed) {
        if (SheetReader.detect(bytes, limits) != SheetFormat.XLSX) { throw AdsFailure.invalid("xlsx-required"); }
        var grid = SheetReader.read(bytes, sheet, limits);
        if (headerRow < 1 || headerRow > grid.rowCount()) { throw AdsFailure.invalid("header-row"); }
        var headers = grid.row(headerRow);
        var columns = new LinkedHashMap<String, Integer>();
        for (var alias : config.aliases(product).entrySet()) {
            for (int c = 0; c < headers.size(); c++) {
                String header = headers.get(c).strip();
                if (alias.getValue().stream().anyMatch(header::equalsIgnoreCase)) {
                    if (columns.putIfAbsent(alias.getKey(), c) != null) { throw AdsFailure.invalid("ambiguous-column-" + alias.getKey()); }
                }
            }
        }
        boolean legacy=columns.containsKey("legacyEntity") || columns.containsKey("recordId") && !columns.containsKey("operation");
        Integer legacyEntity=columns.remove("legacyEntity");
        if (legacyEntity!=null && columns.putIfAbsent("entity",legacyEntity)!=null) { throw AdsFailure.invalid("ambiguous-column-entity"); }
        String dialect=legacy ? "legacy" : "current";
        if (!config.knows(product, dialect)) { throw AdsFailure.invalid("dialect"); }
        var report = SheetValidations.read(bytes, sheet, headerRow + 1, limits);
        var values = new LinkedHashMap<String, Set<String>>();
        columns.forEach((field, c) -> {
            if (report.allowed().containsKey(c)) { values.put(field, report.allowed().get(c)); }
        });
        if (confirmed != null) {
            for (var e : confirmed.entrySet()) {
                if (!Set.of("matchType", "biddingStrategy", "targeting", "state", "entity", "operation", "budgetType", "adFormat", "tactic", "costType",
                            "bidOptimisation").contains(e.getKey())
                        || e.getValue() == null || e.getValue().isEmpty() || e.getValue().size() > SheetValidations.MAX_LIST
                        || e.getValue().stream().anyMatch(v -> v == null || v.isBlank() || v.length() > 200)) {
                    throw AdsFailure.invalid("valid-values");
                }
                // A declared Excel list is authoritative. Confirmation only fills an absent/unresolved list.
                values.putIfAbsent(e.getKey(), Set.copyOf(e.getValue()));
            }
        }
        return new Parsed(product, new Template(List.copyOf(headers), Map.copyOf(columns), Map.copyOf(values), dialect), grid, headerRow);
    }
    @io.swagger.v3.oas.annotations.media.Schema(name="AdsSpPreviewColumn")
    public record PreviewColumn(String header, @io.swagger.v3.oas.annotations.media.Schema(nullable=true) String field) {}
    /** The first rows of one sheet and how the chosen header row would be read. {@code problem} is a message key when it cannot be. */
    @io.swagger.v3.oas.annotations.media.Schema(name="AdsSpPreview")
    public record Preview(List<String> sheets, String sheet, int headerRow, List<List<String>> rows, List<PreviewColumn> columns,
                          List<String> missingLists, @io.swagger.v3.oas.annotations.media.Schema(nullable=true) String problem) {}
    /** Nothing is stored: a person reads this, then uploads the file with the sheet and header row they chose. */
    public Preview preview(Product product, byte[] bytes, String sheet, int headerRow) {
        if (SheetReader.detect(bytes, limits) != SheetFormat.XLSX) { throw AdsFailure.invalid("xlsx-required"); }
        var info = SheetReader.inspect(bytes, limits);
        var names = info.sheets().stream().map(WorkbookInfo.SheetInfo::name).toList();
        String usual = config.value(product, "current", "PRODUCT");
        String chosen = sheet != null && names.contains(sheet) ? sheet : names.contains(usual) ? usual : names.getFirst();
        var grid = info.sheets().get(names.indexOf(chosen)).preview();
        var rows = new ArrayList<List<String>>();
        for (int n = 1; n <= Math.min(10, grid.rowCount()); n++) { rows.add(grid.row(n)); }
        var columns = new ArrayList<PreviewColumn>();
        var missing = new ArrayList<String>();
        String problem = null;
        try {
            var template = parse(product, bytes, chosen, headerRow, Map.of()).template();
            var fields = new HashMap<Integer, String>();
            template.columns().forEach((field, column) -> fields.put(column, field));
            for (int c = 0; c < template.headers().size(); c++) { columns.add(new PreviewColumn(template.headers().get(c), fields.get(c))); }
            for (String list : AdsProducts.lists(product)) {
                if (template.columns().containsKey(list) && !template.validValues().containsKey(list)) { missing.add(list); }
            }
        } catch (AdsFailure failure) { problem = failure.getBody().getDetail(); }
        return new Preview(names, chosen, headerRow, List.copyOf(rows), List.copyOf(columns), List.copyOf(missing), problem);
    }

    public void require(Template t, String... fields) {
        for (String field : fields) {
            if (!t.columns().containsKey(field)) { throw AdsFailure.invalid("missing-column-" + field); }
        }
    }
    public String cell(Template t, List<String> row, String field) {
        Integer col = t.columns().get(field);
        String value=col == null || col >= row.size() ? "" : row.get(col);
        if (value.isBlank() && (field.equals("campaign") || field.equals("adGroup"))) {
            Integer informational=t.columns().get(field+"Info");
            if (informational!=null && informational<row.size()) { return row.get(informational); }
        }
        return value;
    }
    public List<Indexed> index(Parsed parsed) {
        Template t = parsed.template();
        require(t, "entity", "campaign", "state");
        var found = new ArrayList<Indexed>();
        var keys = new HashSet<String>();
        var ids = new HashSet<String>();
        for (int n = parsed.headerRow() + 1; n <= parsed.grid().rowCount(); n++) {
            List<String> row = parsed.grid().row(n);
            if (row.stream().allMatch(String::isBlank)) { continue; }
            String product = cell(t, row, "product");
            if (!product.isBlank() && !config.value(parsed.product(), t.dialect(), "PRODUCT").equalsIgnoreCase(product)) { continue; }
            String entityKey = config.key(parsed.product(), t.dialect(), cell(t, row, "entity"));
            if (product.isBlank() && !t.dialect().equals("legacy") && !entityKey.isEmpty()) { throw AdsFailure.invalid("index-product"); }
            Entity entity;
            try { entity = entityKey.equals("NEGATIVE_KEYWORD") ? Entity.KEYWORD : Entity.valueOf(entityKey); }
            catch (IllegalArgumentException unsupported) { continue; }
            String idField = switch (entity) {
                case CAMPAIGN -> "campaignId";
                case AD_GROUP -> "adGroupId";
                case KEYWORD -> "keywordId";
                case PRODUCT_AD -> "productAdId";
                case TARGET -> "targetId";
            };
            require(t,t.dialect().equals("legacy") ? "recordId" : idField);
            String id = cell(t, row, t.dialect().equals("legacy") ? "recordId" : idField);
            if (id.isBlank()) { throw AdsFailure.invalid("index-id"); }
            // A target is named by its expression or its audience: they take the two identity slots of a keyword.
            boolean target = entity == Entity.TARGET;
            var entry = new Indexed(entity, entityKey.equals("NEGATIVE_KEYWORD"), cell(t,row,"campaign"), cell(t,row,"adGroup"),
                cell(t,row,target ? "targetingExpression" : "keyword"), cell(t,row,target ? "audienceId" : "matchType"), cell(t,row,"sku"), cell(t,row,"campaignId"), cell(t,row,"adGroupId"), id, cell(t,row,"state"));
            if (entry.campaign().isBlank() || entity != Entity.CAMPAIGN && entry.adGroup().isBlank()
                    || entity == Entity.KEYWORD && (entry.keyword().isBlank() || entry.matchType().isBlank())
                    || entity == Entity.PRODUCT_AD && entry.sku().isBlank()
                    || target && entry.keyword().isBlank() && entry.matchType().isBlank()) { throw AdsFailure.invalid("index-identity"); }
            if (!ids.add(key(entity.name(),id)) || !keys.add(identity(entry))) { throw AdsFailure.invalid("index-ambiguous"); }
            found.add(entry);
        }
        if (found.isEmpty()) { throw AdsFailure.invalid("index-empty"); }
        validateIndex(found);
        return List.copyOf(found);
    }
    /** Also checks indexes saved by an older application version before they can supply Update IDs. */
    public static void validateIndex(Collection<Indexed> found) {
        Map<String,String> campaigns=new HashMap<>(), groups=new HashMap<>();
        Set<String> ids=new HashSet<>();
        for (Indexed entry:found) {
            if (!ids.add(key(entry.entity().name(),entry.entityId()))) { throw AdsFailure.invalid("index-ambiguous"); }
            consistent(campaigns,key(entry.campaign()),entry.campaignId());
            if (entry.entity()==Entity.CAMPAIGN) { consistent(campaigns,key(entry.campaign()),entry.entityId()); }
            if (entry.entity()!=Entity.CAMPAIGN) { consistent(groups,key(entry.campaign(),entry.adGroup()),entry.adGroupId()); }
            if (entry.entity()==Entity.AD_GROUP) { consistent(groups,key(entry.campaign(),entry.adGroup()),entry.entityId()); }
        }
    }
    private static void consistent(Map<String,String> known, String name, String id) {
        if (!id.isBlank()) {
            String existing=known.putIfAbsent(name,id);
            if (existing!=null && !existing.equals(id)) { throw AdsFailure.invalid("index-parent-id"); }
        }
    }
    public static String identity(Indexed i) {
        // Length-prefix components: names may contain any separator, and equality must be case sensitive.
        return key(i.entity().name(), Boolean.toString(i.negative()), i.campaign(), i.entity() == Entity.CAMPAIGN ? "" : i.adGroup(),
            i.entity() == Entity.KEYWORD || i.entity() == Entity.TARGET ? i.keyword() : "",
            i.entity() == Entity.KEYWORD || i.entity() == Entity.TARGET ? i.matchType() : "",
            i.entity() == Entity.PRODUCT_AD ? i.sku() : "");
    }
    public static String identity(Row r) {
        boolean target = r.entity() == Entity.TARGET;
        return identity(new Indexed(r.entity(), r.negative(), r.campaign(), r.adGroup(), target ? r.field("targetingExpression") : r.keyword(),
            target ? r.field("audienceId") : r.matchType(), r.sku(), "", "", "", ""));
    }
    public static String key(String... parts) {
        return Arrays.stream(parts).map(s -> s == null ? "0:" : s.length() + ":" + s).collect(java.util.stream.Collectors.joining());
    }
    public byte[] export(Product product, Template t, List<Row> rows, Map<String, Indexed> index) {
        var output = new ArrayList<List<SheetCell>>();
        for (Row row : rows) {
            Map<String, String> values = values(product, t, row, index);
            var cells = new ArrayList<>(Collections.nCopies(t.headers().size(), SheetCell.blank()));
            values.forEach((field,value) -> {
                Integer col = t.columns().get(field);
                if (col != null) { cells.set(col, SheetCell.text(value)); }
            });
            output.add(cells);
        }
        return SheetWriter.table(t.headers(), output, limits);
    }
    public Map<String, String> values(Product product, Template t, Row r, Map<String, Indexed> index) {
        var values = new LinkedHashMap<String, String>();
        String dialect = t.dialect();
        String kind = r.negative() ? "NEGATIVE_KEYWORD" : r.entity()==Entity.TARGET && !r.field("audienceId").isEmpty() ? "AUDIENCE_TARGET" : r.entity().name();
        values.put("entity", config.value(product, dialect, kind));
        values.put("product", config.value(product,dialect,"PRODUCT"));
        values.put("operation",config.value(product,dialect,r.operation().name()));
        values.put("campaign", r.campaign());
        values.put("adGroup", r.adGroup());
        // Old persisted maps may have treated an informational header as a writable name alias.
        for (String field:List.of("campaign","adGroup")) {
            Integer column=t.columns().get(field);
            String value=values.get(field);
            if (value!=null && !value.isEmpty() && column!=null
                    && config.aliases(product).getOrDefault(field+"Info",List.of()).stream()
                        .anyMatch(alias->alias.equalsIgnoreCase(t.headers().get(column).strip()))) {
                throw AdsFailure.invalid("missing-column-"+field);
            }
        }
        if (r.operation() == Operation.UPDATE) {
            Indexed own = index.get(identity(r));
            if (own == null) { throw AdsFailure.invalid("update-id"); }
            if (dialect.equals("legacy")) { values.put("recordId", own.entityId()); }
            else {
                values.put("campaignId", r.entity() == Entity.CAMPAIGN ? own.entityId() : own.campaignId());
                if (r.entity() != Entity.CAMPAIGN) { values.put("adGroupId", r.entity() == Entity.AD_GROUP ? own.entityId() : own.adGroupId()); }
                if (r.entity() == Entity.KEYWORD) { values.put("keywordId", own.entityId()); }
                if (r.entity() == Entity.PRODUCT_AD) { values.put("productAdId", own.entityId()); }
                if (r.entity() == Entity.TARGET) { values.put("targetId", own.entityId()); }
            }
        } else {
            values.put("sku",r.sku());
            values.put("keyword",r.keyword());
            values.put("matchType",r.matchType());
            if (r.startDate() != null) { values.put("startDate", r.startDate().format(java.time.format.DateTimeFormatter.ofPattern(config.value(product,dialect,"DATE_PATTERN")))); }
            if (r.endDate() != null) { values.put("endDate", r.endDate().format(java.time.format.DateTimeFormatter.ofPattern(config.value(product,dialect,"DATE_PATTERN")))); }
            if (r.targeting() != null) { values.put("targeting",config.value(product,dialect,r.targeting().name())); }
            values.put("biddingStrategy",r.biddingStrategy());
            values.putAll(r.extra());
        }
        if (r.state() != null) { values.put("state", config.value(product,dialect,r.state().name())); }
        if (r.bid() != null) { values.put(r.entity()==Entity.AD_GROUP && t.columns().containsKey("defaultBid") ? "defaultBid" : "bid",r.bid().toPlainString()); }
        if (r.budget() != null) { values.put("budget",r.budget().toPlainString()); }
        return values;
    }
    /** Unverified result format: only unique identity/ID matches are attached; row numbers alone are never trusted. */
    public List<ResultRow> results(Parsed p, List<Row> rows, Map<String, Indexed> index) {
        if (!p.template().columns().containsKey("errorMessage") && !p.template().columns().containsKey("errorCode")) {
            throw AdsFailure.invalid("result-errors-required");
        }
        var result = new ArrayList<ResultRow>();
        Template t = p.template();
        for (int n = p.headerRow() + 1; n <= p.grid().rowCount(); n++) {
            var cells = p.grid().row(n);
            String product = cell(t,cells,"product");
            if (!product.isBlank() && !product.equalsIgnoreCase(config.value(p.product(),t.dialect(),"PRODUCT"))) { continue; }
            String message = cell(t,cells,"errorMessage");
            String code = cell(t,cells,"errorCode");
            if (message.isBlank() && code.isBlank()) { continue; }
            String entity = cell(t,cells,"entity");
            List<Row> matches = rows.stream().filter(r -> resultKind(p.product(),t,cells,r,entity))
                .filter(r -> resultMatches(t,cells,r,index)).toList();
            result.add(new ResultRow(n, matches.size() == 1 ? matches.getFirst().id() : null,
                bounded(code,200), bounded(message,2000), matches.size() == 1 ? "MATCHED" : matches.isEmpty() ? "UNMATCHED" : "AMBIGUOUS"));
        }
        return List.copyOf(result);
    }
    private boolean resultKind(Product product,Template t,List<String> cells,Row row,String entity) {
        if (!entity.isBlank()) { return (row.negative() ? "NEGATIVE_KEYWORD" : row.entity().name()).equals(config.key(product,t.dialect(),entity)); }
        if (!cell(t,cells,"recordId").isBlank()) { return true; }
        // Prefer the most specific identity supplied. A parent ID alone must never attach to all its children.
        boolean keyword=!cell(t,cells,"keywordId").isBlank() || !cell(t,cells,"keyword").isBlank() || !cell(t,cells,"matchType").isBlank();
        boolean productAd=!cell(t,cells,"productAdId").isBlank() || !cell(t,cells,"sku").isBlank();
        boolean target=!cell(t,cells,"targetId").isBlank() || !cell(t,cells,"targetingExpression").isBlank() || !cell(t,cells,"audienceId").isBlank();
        if ((keyword ? 1 : 0) + (productAd ? 1 : 0) + (target ? 1 : 0) > 1) { return false; }
        if (target) { return row.entity()==Entity.TARGET; }
        if (keyword) { return row.entity()==Entity.KEYWORD; }
        if (productAd) { return row.entity()==Entity.PRODUCT_AD; }
        if (!cell(t,cells,"adGroupId").isBlank() || !cell(t,cells,"adGroup").isBlank()) { return row.entity()==Entity.AD_GROUP; }
        if (!cell(t,cells,"campaignId").isBlank() || !cell(t,cells,"campaign").isBlank()) { return row.entity()==Entity.CAMPAIGN; }
        return !cell(t,cells,"recordId").isBlank();
    }
    private static boolean conflicts(String supplied,String known) { return !supplied.isBlank() && !known.isBlank() && !supplied.equals(known); }
    private boolean resultMatches(Template t, List<String> cells, Row r, Map<String, Indexed> index) {
        Indexed known = index.get(identity(r));
        String id = cell(t,cells,t.columns().containsKey("recordId") ? "recordId" : switch(r.entity()) {
            case CAMPAIGN -> "campaignId"; case AD_GROUP -> "adGroupId"; case KEYWORD -> "keywordId"; case PRODUCT_AD -> "productAdId";
            case TARGET -> "targetId";
        });
        if (known!=null) {
            String campaignId=r.entity()==Entity.CAMPAIGN ? known.entityId() : known.campaignId();
            String groupId=r.entity()==Entity.AD_GROUP ? known.entityId() : known.adGroupId();
            if (conflicts(cell(t,cells,"campaignId"),campaignId) || conflicts(cell(t,cells,"adGroupId"),groupId)) { return false; }
            if (!id.isBlank()) { return id.equals(known.entityId()); }
        }
        if (!Objects.equals(cell(t,cells,"campaign"),r.campaign())) { return false; }
        if (r.entity() != Entity.CAMPAIGN && !Objects.equals(cell(t,cells,"adGroup"),r.adGroup())) { return false; }
        return switch(r.entity()) {
            case CAMPAIGN, AD_GROUP -> true;
            case PRODUCT_AD -> Objects.equals(cell(t,cells,"sku"),r.sku());
            case KEYWORD -> Objects.equals(cell(t,cells,"keyword"),r.keyword()) && Objects.equals(cell(t,cells,"matchType"),r.matchType());
            case TARGET -> cell(t,cells,"targetingExpression").equals(r.field("targetingExpression")) && cell(t,cells,"audienceId").equals(r.field("audienceId"));
        };
    }
    private static String bounded(String value, int limit) { return value.length() <= limit ? value : value.substring(0,limit); }
}
