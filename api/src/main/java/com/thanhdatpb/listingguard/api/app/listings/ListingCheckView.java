package com.thanhdatpb.listingguard.api.app.listings;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import java.util.UUID;

/** JSON view models for the Listing tab of Quick Check (ADR-087). */
public final class ListingCheckView {

    private ListingCheckView() {
    }

    @Schema(name = "QuickCheckListingOption")
    public record Option(String code, String label) {
    }

    @Schema(name = "QuickCheckListingContext")
    public record Context(List<Option> marketplaces, List<Option> productTypes, String marketplace, String productType,
                         int maxRows, boolean rewriteEnabled, int minutesPerFinding, String estimateFormula,
                         String scanLink, String sampleLink, String disclaimer, String disclaimerNote) {
        public Context {
            marketplaces = List.copyOf(marketplaces);
            productTypes = List.copyOf(productTypes);
        }
    }

    @Schema(name = "QuickCheckListingSample")
    public record Sample(String marketplace, String productType, String delimiter, int rows, String data) {
    }

    @Schema(name = "QuickCheckListingCounts")
    public record Counts(int total, int ready, int warning, int blocked, int unreadable) {
    }

    @Schema(name = "QuickCheckListingFinding")
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Finding(int position, String pack, String ruleId, String level, String field, int start, int end,
                         String message, String evidence, String explanation, String explanationUrl) {
    }

    @Schema(name = "QuickCheckListingFix")
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Fix(String code, String source, String field, String action, String before, String after,
                     String description) {
    }

    @Schema(name = "QuickCheckListingRow")
    public record Row(int index, int line, String level, List<Finding> findings, List<Fix> fixes) {
        public Row {
            findings = List.copyOf(findings);
            fixes = List.copyOf(fixes);
        }
    }

    @Schema(name = "QuickCheckListingEstimate")
    public record Estimate(int findings, int minutes, String formula) {
    }

    @Schema(name = "QuickCheckListingScan")
    public record Scan(UUID id, String marketplace, String productType, Counts counts, int cachedRows, Estimate estimate,
                       List<Row> rows, String reportLink) {
        public Scan {
            rows = List.copyOf(rows);
        }
    }

    @Schema(name = "QuickCheckListingFixRequest")
    public record FixRequest(UUID id, int row, String fixCode) {
    }

    @Schema(name = "QuickCheckListingPreview")
    public record Preview(String levelBefore, String levelAfter, ObjectNode before, ObjectNode after, boolean applicable) {
    }

    @Schema(name = "QuickCheckListingApplied")
    public record Applied(boolean applied, String levelBefore, String levelAfter, ObjectNode before, ObjectNode after) {
    }

    @Schema(name = "QuickCheckListingFixAllRequest")
    public record FixAllRequest(String marketplace, String productType, String data) {
    }

    @Schema(name = "QuickCheckListingFixAll")
    public record FixAll(int changed, List<Row> rows) {
        public FixAll {
            rows = List.copyOf(rows);
        }
    }

    @Schema(name = "QuickCheckListingExportRequest")
    public record ExportRequest(UUID id) {
    }

    @Schema(name = "QuickCheckListingReportRequest")
    public record ReportRequest(int position, String reason) {
    }

    @Schema(name = "QuickCheckListingReported")
    public record Reported(boolean saved) {
    }
}
