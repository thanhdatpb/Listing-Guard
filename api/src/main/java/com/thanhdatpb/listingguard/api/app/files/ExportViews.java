package com.thanhdatpb.listingguard.api.app.files;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import java.util.UUID;

/** What the screen "Xuất file" of {@code /app} sends and gets (ADR-059, ADR-094). Every word is already in the language of the request. */
public final class ExportViews {

    private ExportViews() {
    }

    @Schema(name = "ExportOption")
    public record Option(String code, String label, boolean disabled) {
    }

    @Schema(name = "ExportLogRow")
    public record LogRow(String when, String format, String template, int listings, int blocked, String by) {
    }

    /** The original file of a template version, to download. */
    @Schema(name = "ExportTemplateFile")
    public record TemplateFile(String label, String href) {
    }

    /**
     * The first step: the account and the filter. {@code log} is the last exports of {@code account} and {@code templates} its template files
     * the person may take, both empty without an account. {@code sets} is whether sets are exported here too (ADR-069).
     */
    @Schema(name = "ExportForm")
    public record Form(List<Option> accounts, String account, List<Option> statuses, String status, List<Option> owners,
                       int maxListings, boolean escapeShown, List<LogRow> log, List<TemplateFile> templates, boolean sets) {
    }

    /**
     * What to export: the {@code listings} of a selection, or, with none, what {@code status}, {@code owner} ("none" for no owner) and
     * {@code query} match in {@code account}. {@code confirm} is the number the preview showed; the export stops when it no longer holds.
     */
    @Schema(name = "ExportChoice")
    public record Choice(UUID account, List<UUID> listings, String status, String owner, String query, String kind, String medium,
                         String encoding, UUID templateId, Boolean withHeader, Boolean checkValues, Boolean escape, Integer confirm) {
    }

    @Schema(name = "ExportCount")
    public record Count(String label, int value) {
    }

    @Schema(name = "ExportGroup")
    public record Group(String template, String source, int listings, int held, int untrademarked, String values) {
    }

    @Schema(name = "ExportWarning")
    public record Warning(String template, String header, int listings, String examples) {
    }

    @Schema(name = "ExportHeld")
    public record Held(UUID id, String sku, String title, String status, String why, List<String> blocks) {
    }

    /** What would be exported. Nothing has been made or marked. {@code held} is the first rows of the {@code heldTotal} held back. */
    @Schema(name = "ExportPlan")
    public record Plan(UUID account, int exportable, boolean canExport, List<String> notices, List<String> problems, List<Count> counts,
                       List<Group> groups, List<Warning> warnings, List<Held> held, int heldTotal, String kind, List<Option> kinds, String medium,
                       List<Option> media, List<String> mediumNotes, List<Option> versions, String templateId, String encoding,
                       List<Option> encodings, boolean withHeader, boolean checkValues, boolean escape) {
    }

    /** The text to paste into a spreadsheet. */
    @Schema(name = "ExportPaste")
    public record Paste(String text, List<String> notes) {
    }

    // ------------------------------------------------------------------ the export of sets (ADR-069)

    /**
     * The sets of these listings (any member names its set) and what to do with them. Without a {@code scope} the server takes what is not
     * exported yet, or the whole set when nothing changed. {@code confirm} is the number the preview showed.
     */
    @Schema(name = "ExportSetChoice")
    public record SetChoice(List<UUID> members, String scope, Boolean withParent, Boolean withStopped, String updateValue, String deleteValue,
                            String kind, String medium, String encoding, Boolean withHeader, Boolean checkValues, Boolean escape,
                            Integer confirm, Boolean changedCellsOnly) {
    }

    @Schema(name = "ExportScopeChoice")
    public record ScopeChoice(String code, String label, int rows) {
    }

    @Schema(name = "ExportSetRow")
    public record SetRow(UUID id, String sku, String title, String why, boolean parent) {
    }

    @Schema(name = "ExportSetRows")
    public record SetRows(UUID id, String parentSku, List<SetRow> rows) {
    }

    @Schema(name = "ExportSetHeld")
    public record SetHeld(UUID id, UUID set, String sku, String title, String why, List<String> blocks) {
    }

    /**
     * What the export of the sets would do. {@code sets} and {@code held} are the first rows of {@code rowTotal} and {@code heldTotal}: the
     * file has all of them.
     */
    @Schema(name = "ExportSetPlan")
    public record SetPlan(List<UUID> members, String account, int exportable, boolean canExport, List<String> notices, List<String> problems,
                          List<Count> counts, String scope, List<ScopeChoice> scopes, boolean withParent, boolean withStopped,
                          String updateValue, String deleteValue, boolean operationColumn, List<SetRows> sets, int rowTotal,
                          List<SetHeld> held, int heldTotal, String kind, List<Option> kinds, String medium, List<Option> media,
                          List<String> mediumNotes, String encoding, List<Option> encodings, boolean withHeader, boolean checkValues,
                          boolean escape, boolean escapeShown, @Schema(nullable = true) String partialValue, boolean changedCellsOnly) {
    }

    // ------------------------------------------------------------------ the changes that are not exported

    @Schema(name = "ExportChangeRow")
    public record ChangeRow(UUID id, UUID account, String accountName, String sku, String title, boolean exportable, boolean single,
                            int children, int added, int changed, int stopped, String status, String lastExport, String owner,
                            String review, boolean reviewPending) {
    }

    @Schema(name = "ExportChanges")
    public record Changes(List<Option> accounts, String account, List<Option> owners, String owner, List<ChangeRow> rows, int page,
                          int pages, long total) {
    }

    @Schema(name = "ExportDiffField")
    public record DiffField(String header, String before, String after) {
    }

    @Schema(name = "ExportDiffRow")
    public record DiffRow(UUID id, String sku, boolean parent, String kind, List<DiffField> fields) {
    }

    @Schema(name = "ExportDiff")
    public record Diff(List<DiffRow> rows) {
    }

    // ------------------------------------------------------------------ after the export

    /** A listing a person may mark: {@code action} is "POSTED" (Etsy, posted by hand), "LIVE" (on sale) or null (not theirs to mark). */
    @Schema(name = "ExportPostedRow")
    public record PostedRow(UUID id, String sku, String title, String status, String updated, String action) {
    }

    @Schema(name = "ExportPosted")
    public record Posted(List<Option> accounts, String account, List<PostedRow> rows, int page, int pages, long total, boolean sets) {
    }

    @Schema(name = "ExportMark")
    public record Mark(UUID listing, String action) {
    }

    @Schema(name = "ExportMarked")
    public record Marked(boolean done, String message) {
    }
}
