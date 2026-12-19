package com.thanhdatpb.listingguard.api.ads;

import com.thanhdatpb.listingguard.api.ads.AdsModels.Product;
import com.fasterxml.jackson.core.type.TypeReference;
import com.thanhdatpb.listingguard.api.localcheck.LocalCheck;
import com.thanhdatpb.listingguard.workspace.sheets.SheetGrid;
import com.thanhdatpb.listingguard.workspace.sheets.SheetLimits;
import com.thanhdatpb.listingguard.workspace.sheets.SheetReader;
import com.thanhdatpb.listingguard.workspace.sheets.WorkbookInfo;
import java.io.IOException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/** Manual, local-only checks of real Sponsored Products files. See {@link LocalCheck} for what may be printed. */
class AdsLocalCheckTest {

    private static final List<String> LIST_FIELDS = List.of("entity", "operation", "state", "matchType", "biddingStrategy", "targeting");
    private static final List<String> ID_FIELDS = List.of("recordId", "campaignId", "adGroupId", "keywordId", "productAdId");
    private static final Pattern AMOUNT = Pattern.compile("\\d{1,7}(\\.\\d{1,4})?");

    @Test
    void inspectRealAdsTemplate() {
        LocalCheck.run("LISTING_GUARD_CHECK_ADS_TEMPLATE", bytes -> sheets(bytes, AdsLocalCheckTest::nothingMore));
    }

    @Test
    void inspectRealAdsDownload() {
        LocalCheck.run("LISTING_GUARD_CHECK_ADS_DOWNLOAD", bytes -> sheets(bytes, AdsLocalCheckTest::download));
    }

    @Test
    void inspectRealAdsResults() {
        LocalCheck.run("LISTING_GUARD_CHECK_ADS_RESULTS", bytes -> sheets(bytes, AdsLocalCheckTest::results));
    }

    @Test
    void inspectRealBidFile() {
        LocalCheck.run("LISTING_GUARD_CHECK_BID_FILE", AdsLocalCheckTest::bidFile);
    }

    private interface More {
        void print(AdsSheets.Parsed parsed);
    }

    /** Every sheet whose header row holds names of the alias file, each read as the application reads it. */
    private static void sheets(byte[] bytes, More more) {
        SheetLimits limits = LocalCheck.limits();
        AdsConfiguration config = AdsFixtures.config();
        AdsSheets reader = AdsFixtures.sheets();
        var known = config.aliases(Product.SP).values().stream().flatMap(List::stream).toList();
        WorkbookInfo info = SheetReader.inspect(bytes, limits);
        System.out.printf("format=%s sheets=%d%n", info.format(), info.sheets().size());
        for (int i = 0; i < info.sheets().size(); i++) {
            var sheet = info.sheets().get(i);
            int headerRow = LocalCheck.headerRow(sheet.preview().rows(), known, 3);
            if (headerRow == 0) {
                System.out.printf("sheet#%d: no header row%n", i + 1);
                continue;
            }
            SheetGrid grid = SheetReader.read(bytes, sheet.name(), limits);
            List<String> headers = grid.row(headerRow);
            System.out.printf("sheet#%d name=%s headerRow=%d dataRows=%d%n", i + 1, LocalCheck.safe(sheet.name()), headerRow,
                    grid.rows().stream().skip(headerRow).filter(r -> !r.stream().allMatch(String::isBlank)).count());
            System.out.println("headers=" + LocalCheck.safe(headers));
            try {
                var parsed = reader.parse(Product.SP,bytes, sheet.name(), headerRow, Map.of());
                roles(config, parsed.template());
                more.print(parsed);
            } catch (RuntimeException refused) {
                System.out.println("refused: " + LocalCheck.describe(refused));
            }
        }
    }

    private static void roles(AdsConfiguration config, AdsModels.Template template) {
        System.out.println("dialect=" + template.dialect());
        var mapped = new TreeMap<String, String>();
        template.columns().forEach((field, c) -> mapped.put(field, LocalCheck.safe(template.headers().get(c))));
        System.out.println("mapped=" + mapped);
        System.out.println("missing=" + config.aliases(Product.SP).keySet().stream().filter(f -> !template.columns().containsKey(f)).sorted().toList());
        var unmapped = new ArrayList<String>();
        for (int c = 0; c < template.headers().size(); c++) {
            if (!template.columns().containsValue(c)) {
                unmapped.add(template.headers().get(c));
            }
        }
        System.out.println("unmapped=" + LocalCheck.safe(unmapped));
        LIST_FIELDS.stream().filter(template.validValues()::containsKey)
                .forEach(f -> System.out.println("declaredList " + f + "=" + LocalCheck.words(template.validValues().get(f))));
    }

    private static void nothingMore(AdsSheets.Parsed parsed) {
        // a template has no rows to count: its lists are printed with the roles
    }

    private static void download(AdsSheets.Parsed parsed) {
        AdsSheets reader = AdsFixtures.sheets();
        AdsConfiguration config = AdsFixtures.config();
        var template = parsed.template();
        List<List<String>> rows = dataRows(parsed);
        for (String field : LIST_FIELDS) {
            if (!template.columns().containsKey(field)) {
                continue;
            }
            var used = rows.stream().map(r -> reader.cell(template, r, field)).toList();
            System.out.println("usedValues " + field + "=" + LocalCheck.words(used));
            if (!field.equals("matchType") && !field.equals("biddingStrategy")) {
                System.out.println("notInValueMap " + field + "=" + LocalCheck.words(used.stream()
                        .filter(v -> config.key(Product.SP,template.dialect(), v).isEmpty()).toList()));
            }
        }
        var kinds = new TreeMap<String, Integer>();
        var withId = new TreeMap<String, Integer>();
        for (var row : rows) {
            String kind = config.key(Product.SP,template.dialect(), reader.cell(template, row, "entity"));
            String label = kind.isEmpty() ? "UNRECOGNISED" : kind;
            kinds.merge(label, 1, Integer::sum);
            if (!ownId(reader, template, row, kind).isBlank()) {
                withId.merge(label, 1, Integer::sum);
            }
        }
        System.out.println("entityCounts=" + kinds + " withOwnId=" + withId);
        System.out.println("idColumns=" + ID_FIELDS.stream().filter(template.columns()::containsKey).toList());
        try {
            System.out.println("indexed=" + reader.index(parsed).size());
        } catch (RuntimeException refused) {
            System.out.println("indexRefused: " + LocalCheck.describe(refused));
        }
    }

    private static void results(AdsSheets.Parsed parsed) {
        AdsSheets reader = AdsFixtures.sheets();
        AdsConfiguration config = AdsFixtures.config();
        var template = parsed.template();
        System.out.println("errorColumns=" + List.of("errorCode", "errorMessage", "resultStatus").stream()
                .filter(template.columns()::containsKey).toList());
        int all = 0;
        int withError = 0;
        int byId = 0;
        int byName = 0;
        for (var row : dataRows(parsed)) {
            all++;
            if (reader.cell(template, row, "errorMessage").isBlank() && reader.cell(template, row, "errorCode").isBlank()) {
                continue;
            }
            withError++;
            String kind = config.key(Product.SP,template.dialect(), reader.cell(template, row, "entity"));
            if (!ownId(reader, template, row, kind).isBlank()) {
                byId++;
            }
            boolean named = present(reader, template, row, "campaign") && switch (kind) {
                case "CAMPAIGN" -> true;
                case "AD_GROUP" -> present(reader, template, row, "adGroup");
                case "PRODUCT_AD" -> present(reader, template, row, "adGroup", "sku");
                case "KEYWORD", "NEGATIVE_KEYWORD" -> present(reader, template, row, "adGroup", "keyword", "matchType");
                default -> false;
            };
            if (named) {
                byName++;
            }
        }
        System.out.printf("rows=%d rowsWithError=%d couldMatchById=%d couldMatchByName=%d%n", all, withError, byId, byName);
    }

    private static boolean present(AdsSheets reader, AdsModels.Template template, List<String> row, String... fields) {
        for (String field : fields) {
            if (reader.cell(template, row, field).isBlank()) {
                return false;
            }
        }
        return true;
    }

    /** The ID of the row's own kind; for a row of no known kind, none. */
    private static String ownId(AdsSheets reader, AdsModels.Template template, List<String> row, String kind) {
        if (template.dialect().equals("legacy")) {
            return reader.cell(template, row, "recordId");
        }
        String field = switch (kind) {
            case "CAMPAIGN" -> "campaignId";
            case "AD_GROUP" -> "adGroupId";
            case "KEYWORD", "NEGATIVE_KEYWORD" -> "keywordId";
            case "PRODUCT_AD" -> "productAdId";
            default -> null;
        };
        return field == null ? "" : reader.cell(template, row, field);
    }

    private static List<List<String>> dataRows(AdsSheets.Parsed parsed) {
        return parsed.grid().rows().stream().skip(parsed.headerRow()).filter(r -> !r.stream().allMatch(String::isBlank)).toList();
    }

    private static void bidFile(byte[] bytes) throws IOException {
        SheetLimits limits = LocalCheck.limits();
        Map<String, List<String>> aliases;
        try (var input = AdsLocalCheckTest.class.getResourceAsStream("/ads/bid-aliases.json")) {
            aliases = AdsFixtures.JSON.readValue(input, new TypeReference<>() {
            });
        }
        WorkbookInfo info = SheetReader.inspect(bytes, limits);
        var sheet = info.sheets().getFirst();
        int headerRow = LocalCheck.headerRow(sheet.preview().rows(), aliases.values().stream().flatMap(List::stream).toList(), 2);
        System.out.printf("format=%s sheets=%d headerRow=%d%n", info.format(), info.sheets().size(), headerRow);
        if (headerRow == 0) {
            return;
        }
        SheetGrid grid = SheetReader.read(bytes, sheet.name(), limits);
        List<String> headers = grid.row(headerRow);
        System.out.println("headers=" + LocalCheck.safe(headers));
        var columns = new TreeMap<String, Integer>();
        aliases.forEach((field, names) -> {
            for (int c = 0; c < headers.size(); c++) {
                if (names.stream().anyMatch(headers.get(c).strip()::equalsIgnoreCase)) {
                    columns.putIfAbsent(field, c);
                }
            }
        });
        System.out.println("found=" + columns.keySet() + " missing=" + aliases.keySet().stream().filter(f -> !columns.containsKey(f)).sorted().toList());
        int rows = 0;
        int problems = 0;
        int withComma = 0;
        for (int n = headerRow + 1; n <= grid.rowCount(); n++) {
            var cells = grid.row(n);
            if (cells.stream().allMatch(String::isBlank)) {
                continue;
            }
            rows++;
            for (String field : List.of("low", "suggested", "high")) {
                Integer column = columns.get(field);
                String value = column == null || column >= cells.size() ? "" : cells.get(column).replace("USD", "").replace("$", "").strip();
                if (value.isEmpty() || value.equals("-") || value.equals("—")) {
                    continue;
                }
                if (!AMOUNT.matcher(value).matches() || new BigDecimal(value).signum() <= 0) {
                    problems++;
                    withComma += value.contains(",") ? 1 : 0;
                }
            }
        }
        System.out.printf("rows=%d numberFormatProblems=%d ofWhichWithComma=%d%n", rows, problems, withComma);
        try {
            System.out.println("parsedKeywords=" + new AdsBids(AdsFixtures.JSON, LocalCheck.bounds()).parse(bytes, null, headerRow).size());
        } catch (RuntimeException refused) {
            System.out.println("refused: " + LocalCheck.describe(refused));
        }
    }
}
