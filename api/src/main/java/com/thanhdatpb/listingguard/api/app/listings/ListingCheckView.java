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

    @Schema(name = "QuickCheckListingRewriteRequest")
    public record RewriteRequest(UUID id, int row) {
    }

    /**
     * A finding the preview speaks of, from the checks run for the preview: {@code pack} is {@code listing-rules}, {@code trademark-risk}
     * or {@code variation}, {@code evidence} is the matched mark of a trademark finding.
     */
    @Schema(name = "QuickCheckListingOpenFinding")
    public record OpenFinding(String pack, String ruleId, String level, String field, String message,
                              @Schema(nullable = true) String evidence) {
    }

    /**
     * What a change does, by the checks run now: {@code verification} is {@code RECHECKED}, {@code TRADEMARK_NOT_CHECKED} when the
     * trademark check did not run to the end, or {@code VARIATIONS_NOT_CHECKED} when the title of a row of a variation family changes
     * (the variation check is not run again); {@code resolved} findings go away, {@code remaining} ones stay, and {@code newWords}
     * are the words the listing did not have.
     */
    @Schema(name = "QuickCheckListingPreview")
    public record Preview(String levelBefore, String levelAfter, ObjectNode before, ObjectNode after, boolean applicable,
                          String verification, List<OpenFinding> resolved, List<OpenFinding> remaining, List<String> newWords) {
        public Preview {
            resolved = List.copyOf(resolved);
            remaining = List.copyOf(remaining);
            newWords = List.copyOf(newWords);
        }
    }

    @Schema(name = "QuickCheckListingApplied")
    public record Applied(boolean applied, String levelBefore, String levelAfter, ObjectNode before, ObjectNode after) {
    }

    @Schema(name = "QuickCheckListingFixAllRequest")
    public record FixAllRequest(String marketplace, String productType, String data, java.util.Map<String, String> mapping) {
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

    @Schema(name = "QuickCheckListingColumn")
    public record MappingColumn(int index, String letter, String label, List<String> samples, String target) {
        public MappingColumn {
            samples = List.copyOf(samples);
        }
    }

    @Schema(name = "QuickCheckListingTarget")
    public record MappingTarget(String key, String label, boolean separable) {
    }

    @Schema(name = "QuickCheckListingSeparator")
    public record MappingSeparator(String key, String label) {
    }

    @Schema(name = "QuickCheckListingSeparatorChoice")
    public record MappingChoice(String target, String label, String separator) {
    }

    /** The mapping step of a table whose header names no listing field: its columns, what each can be, and the reasons a confirmed mapping cannot be run. */
    @Schema(name = "QuickCheckListingMapping")
    public record MappingStep(boolean header, int rows, List<MappingColumn> columns, List<MappingTarget> targets, List<MappingSeparator> separators,
                              List<MappingChoice> choices, List<String> problems) {
        public MappingStep {
            columns = List.copyOf(columns);
            targets = List.copyOf(targets);
            separators = List.copyOf(separators);
            choices = List.copyOf(choices);
            problems = List.copyOf(problems);
        }
    }

    static MappingStep mappingStep(com.thanhdatpb.listingguard.api.console.bulk.QuickCheckMapping.Step step) {
        return new MappingStep(step.header(), step.rows(),
                step.columns().stream().map(c -> new MappingColumn(c.index(), c.letter(), c.label(), c.samples(), c.target())).toList(),
                step.targets().stream().map(c -> new MappingTarget(c.key(), c.label(), c.separable())).toList(),
                step.separators().stream().map(c -> new MappingSeparator(c.key(), c.label())).toList(),
                step.choices().stream().map(c -> new MappingChoice(c.target(), c.label(), c.separator())).toList(), step.problems());
    }
}
