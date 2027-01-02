package com.thanhdatpb.listingguard.api.app.listings;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.thanhdatpb.listingguard.api.app.Coded;
import com.thanhdatpb.listingguard.api.app.uspto.UsptoCheckView;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

/**
 * The view model of the page of one listing or one set, {@code GET /app-api/listings/{id}} (ADR-094, step 7): what a person reads and edits on "Sửa listing".
 * A set (an Amazon parent and its children) and a listing that stands alone are the same shape: a grid with a row each and a column for each field. A set
 * shows the columns a seller edits across it, a listing that stands alone shows every field it has, so the screen draws the one row of a single listing as
 * a list of fields. The words, the marks of the checks and what the person may do are decided here; the screen only draws them.
 *
 * @param id    the id of the set's parent, or of the listing that stands alone: the address of the page, whichever member was asked for
 * @param kind  {@code SET} or {@code SINGLE}
 * @param focus the row to scroll to when the address named a child, else null
 * @param owners the people the listing may be given to (empty when the person may not change who is responsible)
 * @param choices the columns of the template a person may show in the grid of a set (empty for a listing that stands alone: it shows every field)
 */
@Schema(name = "ListingPage")
public record ListingPageView(String id, String kind, String sku, String title, Header header, Risk risk, Gate gate, Head head, List<Column> columns,
                              List<Row> rows, Can can, String focus, Links links, Marketplace marketplace, List<Coded> owners,
                              List<ColumnChoice> choices,
                              @Schema(nullable = true) String titleColumn) {

    /** The line under the title: where the listing is, who is responsible and when it changed last. */
    @Schema(name = "ListingPageHeader")
    public record Header(String account, String marketplace, String project, String brand, Coded status, String owner, String ownerId, String updatedLabel,
                         String lastChange, boolean divergent) {
    }

    /**
     * What the checks say of the whole page, in the three words of the product and two more for what was not fully checked: {@code FIX} (Cần sửa ngay),
     * {@code WATCH} (Nên xem), {@code OK} (Ổn), {@code PARTIAL} (Chưa kiểm đủ) and {@code NONE} (Chưa kiểm). {@code OK} is only ever a result of a full check.
     */
    @Schema(name = "ListingPageRisk")
    public record Risk(String code, String label) {
    }

    /**
     * Why the gate holds members back from "ready to export". {@code active} is false when the gate is off; {@code reasonMax} is the most characters of the
     * reason an administrator gives to open it.
     */
    @Schema(name = "ListingPageGate")
    public record Gate(boolean active, List<GateLine> lines, int reasonMax) {
    }

    @Schema(name = "ListingPageGateLine")
    public record GateLine(String id, String sku, List<String> reasons, boolean opened, String openedReason) {
    }

    /** How many children are in each state of the check; all zero for a listing that stands alone. */
    @Schema(name = "ListingPageHead")
    public record Head(int children, int ok, int watch, int fix, int unchecked, int pending) {
    }

    /**
     * A column. {@code key} is what the cells are named by; {@code target} is the field of the product it is ({@code title}, {@code bullet_points}), empty for a
     * column of the template that has none; {@code required} says the template requires it, with {@code requiredTip} saying where from. {@code mode} is how a
     * counter counts the text, {@code chars} (code points) or {@code bytes} (UTF-8, the search terms), and {@code limit} the most the ruleset allows: both
     * null for a column with no counter.
     */
    @Schema(name = "ListingPageColumn")
    public record Column(String key, String label, String target, boolean multiline, boolean extra, boolean required, String requiredTip, List<String> options,
                         String mode, Integer limit) {
    }

    /**
     * One row, a listing. {@code version} is the version the page was made from (a save sends it back). {@code cells} are in the order of the columns.
     * {@code added} is a child nobody exported yet, in a set that was exported, and {@code stopped} a child that was stopped (it stays in the set; nothing is
     * deleted). {@code designText} is the text printed on the product (ADR-105), empty when there is none. {@code name} is what tells a child from the others when
     * its columns say so ("Red / M"), else empty.
     */
    @Schema(name = "ListingPageRow")
    public record Row(String id, String sku, boolean parent, String title, Coded status, Risk risk, long version, boolean editable, boolean divergent,
                      boolean stale, boolean otherTemplate, boolean needsExport, int errors, int warnings, List<Cell> cells,
                      boolean hasFindings, boolean added, boolean stopped, String designText, String name) {

        Row marked(boolean added, boolean stopped) {
            return new Row(id, sku, parent, title, status, risk, version, editable, divergent, stale, otherTemplate, needsExport, errors, warnings, cells,
                    hasFindings, added, stopped, designText, name);
        }

        Row named(String name) {
            return new Row(id, sku, parent, title, status, risk, version, editable, divergent, stale, otherTemplate, needsExport, errors, warnings, cells,
                    hasFindings, added, stopped, designText, name);
        }
    }

    /**
     * One cell. {@code mark} is {@code severe}, {@code caution} or {@code note} when the checks found something in it, else null; {@code editable} says the
     * person may type into it (the row is theirs and the field is not one the template computes).
     */
    @Schema(name = "ListingPageCell")
    public record Cell(String name, String value, String mark, String markLabel, boolean editable) {
    }

    /**
     * What the person may do on this page. {@code status}: they may move it between a draft and ready to export; not for a draft in a project that reviews, which
     * is sent for review instead (ADR-072). {@code images}: the pictures of listings are kept, so the way to them is shown. {@code delete}: the person may delete
     * this listing (one that stands alone). {@code preview}: the tab "Xem trước" is on (ADR-121). {@code copilot}: the Copilot of a row may be asked (ADR-149).
     */
    @Schema(name = "ListingPageCan")
    public record Can(boolean edit, boolean status, boolean owner, boolean openGate, boolean copy, boolean export, boolean check, boolean customize, boolean add,
                      boolean stop, boolean images, boolean delete, boolean preview, boolean copilot) {
    }

    /** Where the buttons lead: the list the person came from, and the pages that are not built yet. */
    @Schema(name = "ListingPageLinks")
    public record Links(String back, String export, String changes) {
    }

    /**
     * The findings of one row, from its stored result. {@code stale} says the text changed since it was checked. {@code classes} says which Nice classes the
     * listing is checked with and where they came from (ADR-134), null when none are determined or nothing was checked.
     */
    @Schema(name = "ListingFindings")
    public record Findings(Risk risk, String checkedAt, boolean stale, boolean trademarkRan, int total, List<FindingGroup> groups, boolean newRisk,
                           @Schema(nullable = true) String classes) {

        Findings withClasses(String line) {
            return new Findings(risk, checkedAt, stale, trademarkRan, total, groups, newRisk, line);
        }
    }

    /** The findings of one field: {@code column} is the key of the column that holds it, null when no column shows the field. */
    @Schema(name = "ListingFindingGroup")
    public record FindingGroup(String field, String label, String column, boolean template, List<Finding> findings) {
    }

    /**
     * One finding. {@code start} and {@code end} are the place in the text of the cell, null for a finding with no place. {@code uspto} is what is known at the
     * USPTO of the filing a stored finding names (ADR-113); it is left out of any other finding, and while people may not check it again.
     */
    @Schema(name = "ListingFinding")
    public record Finding(String severity, String level, String message, String suggestion, String mark, String source, String rule, Integer start,
                          Integer end, boolean merged, @Schema(nullable = true) String image,
                          @JsonInclude(JsonInclude.Include.NON_NULL) @Schema(nullable = true) UsptoCheckView.Check uspto) {
    }

    /**
     * What the marketplace says of a listing that stands alone: the item id and the store it is on and whether it is live. A listing of a set has none. The
     * person saves it with the version of the row, as a save of the content is.
     */
    @Schema(name = "ListingPageMarketplace")
    public record Marketplace(String itemId, String storeName, String liveStatus, List<Coded> liveStatuses) {
    }

    /** What a person typed into the grid, sent to save or to test: the rows they changed, each with the version the page was made from. */
    @Schema(name = "ListingEdit")
    public record Edit(List<EditRow> rows) {
    }

    /** The changed columns of one row, by the key of the column; the text printed on the product (ADR-105) is under {@code @design}. */
    @Schema(name = "ListingEditRow")
    public record EditRow(String id, long version, java.util.Map<String, String> values) {
    }

    /**
     * What a save did: {@code SAVED}, {@code UNCHANGED} (nothing differed), {@code CONFLICT} (somebody saved a listing the person changed; nothing was written and
     * {@code conflict} says which cells) or {@code REJECTED} (what was typed cannot be a listing; {@code notice} says why).
     */
    @Schema(name = "ListingSaveAnswer")
    public record Saved(String outcome, String notice, List<ConflictRow> conflict) {
    }

    /** The cells of one row that two people changed. */
    @Schema(name = "ListingConflictRow")
    public record ConflictRow(String id, String sku, List<ConflictCell> cells) {
    }

    /** What a cell was when the page was opened ({@code base}, null when it is not known any more), what the person typed and what is stored now. */
    @Schema(name = "ListingConflictCell")
    public record ConflictCell(String key, String label, String base, String yours, String theirs, boolean yoursChanged, boolean theirsChanged) {
    }

    /**
     * What a test of the typed text said, nothing written: {@code CHECKED} with the rows that were tested, {@code NOTHING} when no row differs from what is
     * stored, {@code LIMITED} when the person tested too often ({@code retryAfter} seconds) or {@code REJECTED}.
     */
    @Schema(name = "ListingCheckAnswer")
    public record Checked(String outcome, String notice, Integer retryAfter, List<CheckedRow> rows) {
    }

    /** One tested row: the row as the page would draw it with the typed text (its risk, its marks), its findings, and why it could not be tested if it could not. */
    @Schema(name = "ListingCheckedRow")
    public record CheckedRow(Row row, Findings findings, boolean valid, String error) {
    }

    /** The marketplace state of a listing that stands alone, typed. */
    @Schema(name = "ListingMarketplaceEdit")
    public record MarketplaceEdit(long version, String itemId, String storeName, String liveStatus) {
    }

    /** A column the person may show in the grid of a set. {@code fixed} is a column every grid shows, which cannot be left out. */
    @Schema(name = "ListingColumnChoice")
    public record ColumnChoice(String key, String label, String target, boolean shown, boolean fixed) {
    }

    /** Ready to export ({@code READY}) or back to a draft ({@code DRAFT}); {@code open} and {@code reason} are an administrator opening what the gate holds back. */
    @Schema(name = "ListingStatusChange")
    public record StatusChange(String to, boolean open, String reason) {
    }

    /** Delete the listing that stands alone, which the person saw at {@code version}. */
    @Schema(name = "ListingDeleteChange")
    public record DeleteChange(long version) {
    }

    /** Who is responsible: the id of a person, empty for nobody. {@code version} is the version of the listing that stands alone the page was made from. */
    @Schema(name = "ListingOwnerChange")
    public record OwnerChange(String owner, long version) {
    }

    /** The columns the person wants in the grid of the set, besides the ones every grid has. */
    @Schema(name = "ListingColumnsChange")
    public record ColumnsChange(List<String> columns) {
    }

    /**
     * What a change of status, of the person responsible or of the columns did: {@code DONE}, {@code BLOCKED} (the gate holds something back; nothing was
     * written), {@code CONFLICT} (somebody saved meanwhile) or {@code REJECTED}; {@code notice} says it in words.
     */
    @Schema(name = "ListingAnswer")
    public record Answer(String outcome, String notice) {
    }

    /**
     * An operation on a column of the grid: {@code common} puts {@code value} into the column of every child, {@code cell} copies the cell of the row {@code row}
     * into the family and {@code pattern} fills the children from {@code template} ({@code {base} - {color}}). {@code edit} is what was typed, so that the preview
     * is of the text the grid shows. {@code replace} puts {@code value} in the place of the phrase {@code cause} names (ADR-125) in every text it was found in and
     * {@code fill} puts it into the rows that miss the column the cause names; they have no {@code column}.
     */
    @Schema(name = "ListingOperation")
    public record Operation(String op, @Schema(nullable = true) String column, String value, String template, String row, Edit edit, @Schema(nullable = true) String cause) {
    }

    /**
     * What an operation would do, nothing changed: {@code PREVIEW} with the cells it changes and the rows it could not fill, or {@code REJECTED}. {@code limit} is
     * how many changes the person is shown one by one (they are all in the answer, and all of them are put in the grid).
     */
    @Schema(name = "ListingOperationAnswer")
    public record Operated(String outcome, String notice, List<OperationChange> changes, List<OperationProblem> problems, int limit) {
    }

    @Schema(name = "ListingOperationChange")
    public record OperationChange(String row, String sku, String column, String before, String after) {
    }

    @Schema(name = "ListingOperationProblem")
    public record OperationProblem(String sku, String text) {
    }
}
