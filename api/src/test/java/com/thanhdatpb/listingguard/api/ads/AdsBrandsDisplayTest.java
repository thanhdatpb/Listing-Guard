package com.thanhdatpb.listingguard.api.ads;

import static com.thanhdatpb.listingguard.api.ads.AdsFixtures.*;
import static com.thanhdatpb.listingguard.api.ads.AdsModels.*;
import static org.assertj.core.api.Assertions.*;

import com.thanhdatpb.listingguard.workspace.sheets.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;
import org.junit.jupiter.api.Test;

/** Sponsored Brands and Display (ADR-102) on synthetic templates: neither layout is verified against a file of the Ads console. */
class AdsBrandsDisplayTest {
    static final List<String> SB = List.of("Product", "Entity", "Operation", "Campaign ID", "Ad Group ID", "Keyword ID", "Product Targeting ID", "Ad ID",
            "Campaign Name", "Ad Group Name", "SKU", "Keyword Text", "Match Type", "Bid", "Budget Type", "Budget", "State", "Start Date", "End Date",
            "Ad Format", "Landing Page URL", "Brand Entity ID", "Brand Name", "Headline", "Logo Asset ID", "Custom Image Asset ID", "Video Asset ID",
            "Targeting Expression", "Spend");
    static final List<String> SD = List.of("Product", "Entity", "Operation", "Campaign ID", "Ad Group ID", "Targeting ID", "Ad ID", "Campaign Name",
            "Ad Group Name", "SKU", "Bid", "Ad Group Default Bid", "Budget", "State", "Start Date", "End Date", "Tactic", "Cost Type", "Bid Optimization",
            "Targeting Expression", "Audience ID");
    static final Map<String, Set<String>> SB_VALUES = Map.of("matchType", Set.of("Exact"), "budgetType", Set.of("Synthetic Daily"),
            "adFormat", Set.of("Synthetic Format"));
    static final Map<String, Set<String>> SD_VALUES = Map.of("tactic", Set.of("T00"), "costType", Set.of("cpx"), "bidOptimisation", Set.of("Synthetic Goal"));

    final AdsSheets sheets = sheets();
    final AdsValidator validator = new AdsValidator(sheets);

    static List<String> headers(Product product) { return product == Product.SB ? SB : SD; }

    static String sheet(Product product) { return product == Product.SB ? "Sponsored Brands" : "Sponsored Display"; }

    static byte[] file(Product product, List<String> headers, List<Map<String, String>> values) {
        return SheetWriter.table(headers, values.stream().map(row -> headers.stream().map(h -> SheetCell.text(row.get(h))).toList()).toList(),
                SheetLimits.defaults());
    }

    AdsSheets.Parsed parse(Product product, List<Map<String, String>> values) {
        // The writer names the sheet "Sponsored Products"; the sheet name is a choice of the person, not part of the layout.
        return sheets.parse(product, file(product, headers(product), values), "Sponsored Products", 1, product == Product.SB ? SB_VALUES : SD_VALUES);
    }

    static Policy policy() {
        var limits = new Limits("USD", BigDecimal.ONE, new BigDecimal("500"), new BigDecimal("0.10"), new BigDecimal("50"));
        var base = config().defaults();
        return new Policy("[desc]", 10, Level.WATCH, base.marketplaces(), base.roleMapping(), base.suggestedBidLevel(),
                Map.of("SB", Map.of("US", limits), "SD", Map.of("US", limits)));
    }

    static Row row(Entity entity, String sku, String keyword, String match, String bid, String budget, Map<String, String> extra) {
        boolean campaign = entity == Entity.CAMPAIGN;
        return new Row(UUID.randomUUID(), entity, Operation.CREATE, "Campaign", campaign ? null : "Group", sku, keyword, match, false,
                bid == null ? null : new BigDecimal(bid), budget == null ? null : new BigDecimal(budget), campaign ? LocalDate.of(2026, 1, 2) : null, null, null,
                null, State.PAUSED, extra);
    }

    static Map<String, String> brand(String url) {
        return Map.of("budgetType", "Synthetic Daily", "adFormat", "Synthetic Format", "brandEntityId", "BRAND-1", "brandName", "Invented brand",
                "headline", "Invented headline", "logoAssetId", "asset-logo", "landingPageUrl", url);
    }

    static List<Row> brandRows() {
        return List.of(row(Entity.CAMPAIGN, null, null, null, null, "5", brand("")), row(Entity.AD_GROUP, null, null, null, null, null, Map.of()),
                row(Entity.PRODUCT_AD, "SYNTH-SKU", null, null, null, null, Map.of()),
                row(Entity.KEYWORD, null, "invented mug", "Exact", "0.50", null, Map.of()),
                row(Entity.TARGET, null, null, null, "0.60", null, Map.of("targetingExpression", "category=\"0000\"")));
    }

    static List<Row> displayRows() {
        return List.of(row(Entity.CAMPAIGN, null, null, null, null, "5", Map.of("tactic", "T00", "costType", "cpx")),
                row(Entity.AD_GROUP, null, null, null, "0.50", null, Map.of("bidOptimisation", "Synthetic Goal")),
                row(Entity.PRODUCT_AD, "SYNTH-SKU", null, null, null, null, Map.of()),
                row(Entity.TARGET, null, null, null, "0.60", null, Map.of("targetingExpression", "asin=\"X\"")),
                row(Entity.TARGET, null, null, null, "0.70", null, Map.of("audienceId", "AUD-1")));
    }

    static Batch batch(Product product, List<Row> rows) {
        return new Batch(UUID.randomUUID(), UUID.randomUUID(), "Synthetic", "US", Status.DRAFT, 1, rows, null, null, null, product);
    }

    List<String> codes(Product product, List<Row> rows, Policy policy) {
        return validator.validate(batch(product, rows), parse(product, List.of()).template(), policy, Map.of()).findings().stream()
                .filter(finding -> finding.level() == Level.FIX).map(Finding::code).toList();
    }

    @Test
    void aCompletePlanOfEachProductPassesAndComesBackFromItsOwnFile() {
        for (Product product : List.of(Product.SB, Product.SD)) {
            List<Row> rows = product == Product.SB ? brandRows() : displayRows();
            assertThat(codes(product, rows, policy())).as(product.name()).isEmpty();
            Template template = parse(product, List.of()).template();
            var grid = SheetReader.read(sheets.export(product, template, rows, Map.of()), "Sponsored Products", SheetLimits.defaults());
            assertThat(grid.rowCount()).isEqualTo(rows.size() + 1);
            for (int n = 0; n < rows.size(); n++) {
                var cells = grid.row(n + 2);
                assertThat(sheets.cell(template, cells, "product")).isEqualTo(sheet(product));
                assertThat(sheets.cell(template, cells, "campaignId")).isEmpty();
                rows.get(n).extra().forEach((field, value) -> assertThat(sheets.cell(template, cells, field)).as(field).isEqualTo(value));
            }
        }
        var audience = sheets.values(Product.SD, parse(Product.SD, List.of()).template(), displayRows().get(4), Map.of());
        assertThat(audience.get("entity")).isEqualTo("Audience Targeting");
    }

    @Test
    void theSyntheticUatTemplatesDeclareEveryListAndExport() throws java.io.IOException {
        for (Product product : List.of(Product.SB, Product.SD)) {
            var bytes = java.nio.file.Files.readAllBytes(java.nio.file.Path.of("../docs/uat/fixtures/ads-" + product.name().toLowerCase(Locale.ROOT) + "-template.xlsx"));
            assertThat(sheets.preview(product, bytes, sheet(product), 1).missingLists()).as(product.name()).isEmpty();
            Template template = sheets.parse(product, bytes, sheet(product), 1, Map.of()).template();
            var rows = product == Product.SB ? brandRows() : displayRows();
            assertThat(sheets.export(product, template, rows, Map.of())).isNotEmpty();
        }
    }

    @Test
    void aProductWithoutConfiguredLimitsIsBlockedAndSponsoredProductsLimitsAreNotBorrowed() {
        assertThat(codes(Product.SB, brandRows(), config().defaults())).contains("marketplace-unconfigured");
        assertThat(codes(Product.SD, displayRows(), config().defaults())).contains("marketplace-unconfigured");
        var rows = List.of(row(Entity.CAMPAIGN, null, null, null, null, "501", brand("https://example.test/store")));
        assertThat(codes(Product.SB, rows, policy())).containsExactly("budget-range");
    }

    @Test
    void requiredFieldsListedValuesAndTargetsAreEnforced() {
        var bare = List.of(row(Entity.CAMPAIGN, null, null, null, null, "5", Map.of()));
        assertThat(codes(Product.SB, bare, policy())).containsExactlyInAnyOrder("field-required-budgetType", "field-required-adFormat",
                "field-required-brandEntityId", "landing-page");
        assertThat(codes(Product.SD, bare, policy())).containsExactlyInAnyOrder("field-required-tactic", "field-required-costType");

        var invented = List.of(row(Entity.CAMPAIGN, null, null, null, null, "5", Map.of("tactic", "T99", "costType", "cpx")));
        assertThat(codes(Product.SD, invented, policy())).containsOnly("template-value-tactic");

        var url = List.of(row(Entity.CAMPAIGN, null, null, null, null, "5", brand("http://example.test/store")));
        assertThat(codes(Product.SB, url, policy())).containsExactly("landing-url");

        var both = new ArrayList<>(displayRows());
        both.add(row(Entity.TARGET, null, null, null, "0.60", null, Map.of("targetingExpression", "x", "audienceId", "y")));
        assertThat(codes(Product.SD, both, policy())).contains("target-required");

        var keyword = new ArrayList<>(displayRows());
        keyword.add(row(Entity.KEYWORD, null, "invented mug", "Exact", "0.50", null, Map.of()));
        assertThat(codes(Product.SD, keyword, policy())).containsExactly("entity-product");
        assertThat(codes(Product.SB, List.of(displayRows().get(0)), policy())).containsExactly("field-product");
    }

    @Test
    void updatesUseTheIndexedIdsAndTheResultsFileFindsTheTarget() {
        var download = parse(Product.SD, List.of(
                Map.of("Product", "Sponsored Display", "Entity", "Audience Targeting", "Campaign Name", "Campaign", "Ad Group Name", "Group",
                        "Campaign ID", "1", "Ad Group ID", "2", "Targeting ID", "007", "Audience ID", "AUD-1", "State", "Enabled"),
                Map.of("Product", "Sponsored Display", "Entity", "Campaign", "Campaign Name", "Campaign", "Campaign ID", "1", "State", "Enabled"),
                Map.of("Product", "Sponsored Display", "Entity", "Ad Group", "Campaign Name", "Campaign", "Ad Group Name", "Group", "Campaign ID", "1",
                        "Ad Group ID", "2", "State", "Enabled"),
                // a row of another product in the same download is left alone
                Map.of("Product", "Sponsored Products", "Entity", "Campaign", "Campaign Name", "Other", "Campaign ID", "9", "State", "Enabled")));
        var index = new LinkedHashMap<String, Indexed>();
        sheets.index(download).forEach(entry -> index.put(AdsSheets.identity(entry), entry));
        assertThat(index).hasSize(3);

        Row audience = displayRows().get(4);
        Row update = new Row(audience.id(), Entity.TARGET, Operation.UPDATE, "Campaign", "Group", null, null, null, false, new BigDecimal("0.80"), null, null,
                null, null, null, null, Map.of("audienceId", "AUD-1"));
        var found = validator.validate(batch(Product.SD, List.of(update)), download.template(), policy(), index);
        assertThat(found.blocked()).as("%s", found.findings()).isFalse();
        var grid = SheetReader.read(sheets.export(Product.SD, download.template(), List.of(update), index), "Sponsored Products", SheetLimits.defaults());
        assertThat(sheets.cell(download.template(), grid.row(2), "targetId")).isEqualTo("007");
        assertThat(sheets.cell(download.template(), grid.row(2), "bid")).isEqualTo("0.80");
        assertThat(sheets.cell(download.template(), grid.row(2), "audienceId")).isEmpty();

        var headers = new ArrayList<>(SD);
        headers.add("Error Message");
        var results = sheets.parse(Product.SD, file(Product.SD, headers, List.of(Map.of("Entity", "Audience Targeting", "Targeting ID", "007",
                "Error Message", "Invented error"))), "Sponsored Products", 1, Map.of());
        assertThat(sheets.results(results, List.of(update), index)).singleElement().extracting(ResultRow::rowId).isEqualTo(update.id());
    }
}
