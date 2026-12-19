package com.thanhdatpb.listingguard.api.app.files;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** What the screen "Nhập sheet theo dõi" of {@code /app} sends and gets. Every word is already in the language of the request. */
public final class TrackingImportViews {

    private TrackingImportViews() {
    }

    /** The first step: {@code accounts} a row may belong to in the chosen project. */
    @Schema(name = "TrackingStart")
    public record Start(List<ImportViews.Option> accounts, int maxRows, long maxMegabytes) {
    }

    /**
     * The choices of the steps, sent again with every step: the server keeps only the file. {@code columns} gives a column (zero-based) its
     * target, {@code statuses} and {@code lives} give a value of the sheet what it means; an empty string is "skip".
     */
    @Schema(name = "TrackingChoice")
    public record Choice(UUID stage, String project, UUID account, String sheet, Integer headerRow, Map<Integer, String> columns,
                         Map<String, String> statuses, Map<String, String> lives, boolean updateContent) {
    }

    @Schema(name = "TrackingColumn")
    public record Column(int index, String letters, String header, String target, String origin) {
    }

    @Schema(name = "TrackingSheetStep")
    public record Sheet(String fileName, List<String> sheets, String sheet, int headerRow, List<ImportViews.PreviewRow> preview,
                        List<Column> columns, List<ImportViews.Option> targets) {
    }

    @Schema(name = "TrackingValue")
    public record Value(String key, String text, String choice) {
    }

    /** The different words of one column; {@code more} is how many beyond the list are left out and skipped. */
    @Schema(name = "TrackingValueColumn")
    public record ValueColumn(String target, String label, List<Value> values, List<ImportViews.Option> options, int more) {
    }

    @Schema(name = "TrackingValues")
    public record Values(List<ValueColumn> columns) {
    }

    @Schema(name = "TrackingProblem")
    public record Problem(int line, String sku, String text, boolean skipped) {
    }

    /** What writing would do, or did. {@code ignored} are the headers of the columns nothing is read from. */
    @Schema(name = "TrackingPlan")
    public record Plan(int rows, int created, int updated, int unchanged, int skipped, List<Problem> problems, int moreProblems,
                       List<String> unknownOwners, List<String> ignored) {
    }

    /** What the tracking sheet says about one row of a listing page; {@code postedOn} is an ISO date. */
    @Schema(name = "TrackingRow")
    public record Row(String rowId, String sku, String design, String note, String postedOn) {
    }

    @Schema(name = "TrackingRows")
    public record Rows(List<Row> rows) {
    }

    @Schema(name = "TrackingDone")
    public record Done(String message, Plan plan) {
    }
}
