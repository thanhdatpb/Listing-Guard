package com.thanhdatpb.listingguard.api.app.listings;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import java.util.Map;

/**
 * The view models of the bulk fix (ADR-073 §6, ADR-094 step 7h): choose what to change, look at what it would do to each cell and each set, apply, and find the run
 * again to undo it. Every text that is a rule's (a result, a reason, the impact, a confirmation) is made on the server in the reader's language; the screens only
 * draw them. Nothing is written before the apply.
 */
public final class BulkFixView {

    private BulkFixView() {
    }

    /** A choice of the form with how many listings it has. */
    @Schema(name = "BulkFixChoice")
    public record Choice(String value, String label, int count) {
    }

    /** What the form offers when it is first shown, and what a person filled in when it is shown again. */
    @Schema(name = "BulkFixValues")
    public record Values(String operation, String find, String replacement, boolean wholeWord, boolean ignoreCase, String where, List<String> columns, String column,
                         String value) {
    }

    /**
     * The first step. {@code kind} and {@code key} are empty for a selection of the list ({@code listings} are then the members of the chosen sets);
     * {@code tooMany} says the group is larger than a preview may be and {@code accounts} lets the person narrow it. {@code fillColumns} are the columns a required
     * value may be put into, {@code values} the valid values the templates list for them, {@code suggestion} that the rule of the group has a fix to apply.
     * {@code problem} says why a selection cannot be fixed together (the sets are of two projects, there are too many).
     */
    @Schema(name = "BulkFixForm")
    public record Form(String project, String projectName, String kind, String key, String scope, String account, List<String> listings, int count, boolean tooMany,
                       int limit, String groupTitle, List<Choice> accounts, List<String> columns, List<String> fillColumns, Map<String, List<String>> values,
                       boolean suggestion, Values defaults, String problem) {
    }

    /** What the person chose; {@code listings} is the selection of the list (with it {@code kind} is empty). */
    @Schema(name = "BulkFixSelection")
    public record Selection(List<String> listings) {
    }

    /** The preview asked for: where the listings come from and the operation. */
    @Schema(name = "BulkFixPreviewBody")
    public record PreviewBody(String project, String kind, String key, String scope, String account, List<String> listings, String operation, String find,
                              String replacement, boolean wholeWord, boolean ignoreCase, String where, List<String> columns, String fillColumn, String value) {
    }

    /** {@code STARTED} (read {@code token}), {@code BUSY} (a preview of the person is still at work: {@code token}) or {@code REJECTED} ({@code notice} says why). */
    @Schema(name = "BulkFixStarted")
    public record Started(String outcome, String token, String notice) {
    }

    @Schema(name = "BulkFixProgress")
    public record Progress(String text, int done, int total) {
    }

    @Schema(name = "BulkFixCell")
    public record Cell(String header, String before, String after) {
    }

    @Schema(name = "BulkFixNewLine")
    public record NewLine(String severity, String level, String message) {
    }

    /** A row of the preview; {@code severity} is severe, caution, success or note. {@code chosen} says it would be written. */
    @Schema(name = "BulkFixRow")
    public record Row(String id, String sku, String account, boolean parent, String result, String severity, String reason, boolean chosen, boolean selectable,
                      List<Cell> cells, List<NewLine> fresh, String href) {
    }

    /** The rows of one set on the page of the preview. */
    @Schema(name = "BulkFixSet")
    public record SetRows(String unit, String family, String account, String status, boolean chosen, boolean selectable, List<Row> rows) {
    }

    @Schema(name = "BulkFixFigure")
    public record Figure(String code, String label, String value, String severity) {
    }

    @Schema(name = "BulkFixStatusLine")
    public record StatusLine(String label, int sets, int rows) {
    }

    @Schema(name = "BulkFixSample")
    public record Sample(String sku, String account, String href, String result, String severity, List<Cell> cells) {
    }

    /** What the chosen rows would do. */
    @Schema(name = "BulkFixImpact")
    public record Impact(String headline, List<Figure> figures, List<StatusLine> statuses, List<String> notes, List<Sample> sample) {
    }

    /** What a group would touch before any operation is chosen, and where the fix of it starts (null when the person may not fix). */
    @Schema(name = "BulkFixGroupImpact")
    public record GroupImpact(Impact impact, String fix) {
    }

    /** The button of the apply: how much it writes, and the sentence of its confirmation. */
    @Schema(name = "BulkFixApply")
    public record Apply(int rows, int children, int sets, String label, String confirm) {
    }

    /**
     * The second step. {@code state} is {@code GONE} (the preview is not kept any more), {@code RUNNING} ({@code progress}), {@code FAILED} ({@code failed} says why) or
     * {@code DONE}. {@code applied} is the run of this preview when it was applied already.
     */
    @Schema(name = "BulkFixPreview")
    public record Preview(String state, Progress progress, String failed, String applied, String operationText, String shownText, int page, int pages,
                          List<SetRows> sets, Impact impact, Apply apply) {
    }

    /** What the choice of rows did: the figures above the button again. */
    @Schema(name = "BulkFixSelectBody")
    public record SelectBody(List<String> shown, List<String> keep, String set, Boolean include) {
    }

    /** {@code DONE} (read {@code run}), {@code GONE}, or {@code REJECTED}. */
    @Schema(name = "BulkFixApplied")
    public record Applied(String outcome, String notice, String run) {
    }

    @Schema(name = "BulkFixRunLine")
    public record RunLine(String id, String at, String who, String operation, String status, int rows, int sets, String project) {
    }

    @Schema(name = "BulkFixRuns")
    public record Runs(List<RunLine> lines) {
    }

    @Schema(name = "BulkFixRunRow")
    public record RunRow(String sku, String account, String href, String outcome, String severity, String detail, String undo) {
    }

    @Schema(name = "BulkFixExport")
    public record Export(String label, String href) {
    }

    @Schema(name = "BulkFixSkipped")
    public record Skipped(String reason, long count) {
    }

    /**
     * The third step: what a run did, row by row, the export of what changed where its sets may go, and the undo of the whole run while its time lasts.
     * {@code auditPending} says some result is still being made, so the exports may grow when the page is read again.
     */
    @Schema(name = "BulkFixRun")
    public record Run(String id, String operationText, String projectName, String who, String at, String status, String undone, int rows, int sets, int clean,
                      int withFindings, int incomplete, int skipped, List<Skipped> skippedReasons, List<Export> exports, List<String> exportNotes,
                      boolean auditPending, boolean undoable, String undoUntil, String undoConfirm, String shownText, int page, int pages, List<RunRow> lines) {
    }
}
