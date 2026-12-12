package com.thanhdatpb.listingguard.api.app.listings;

import com.thanhdatpb.listingguard.api.app.Coded;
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
 */
@Schema(name = "ListingPage")
public record ListingPageView(String id, String kind, String sku, String title, Header header, Risk risk, Gate gate, Head head, List<Column> columns,
                              List<Row> rows, List<Rule> rules, Can can, String focus, Links links, Marketplace marketplace) {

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

    /** Why the gate holds members back from "ready to export". {@code active} is false when the gate is off. */
    @Schema(name = "ListingPageGate")
    public record Gate(boolean active, List<GateLine> lines) {
    }

    @Schema(name = "ListingPageGateLine")
    public record GateLine(String id, String sku, List<String> reasons, boolean opened, String openedReason) {
    }

    /** How many children are in each state of the check; all zero for a listing that stands alone. */
    @Schema(name = "ListingPageHead")
    public record Head(int children, int ok, int watch, int fix, int unchecked) {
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
     * One row, a listing. {@code version} is the version the page was made from (a save sends it back). {@code rules} are the rules that found something in the
     * row, the ids of {@link Rule}. {@code cells} are in the order of the columns.
     */
    @Schema(name = "ListingPageRow")
    public record Row(String id, String sku, boolean parent, String title, Coded status, Risk risk, long version, boolean editable, boolean divergent,
                      boolean stale, boolean otherTemplate, boolean needsExport, int errors, int warnings, List<String> rules, List<Cell> cells,
                      boolean hasFindings) {
    }

    /**
     * One cell. {@code mark} is {@code severe}, {@code caution} or {@code note} when the checks found something in it, else null; {@code editable} says the
     * person may type into it (the row is theirs and the field is not one the template computes).
     */
    @Schema(name = "ListingPageCell")
    public record Cell(String name, String value, String mark, String markLabel, boolean editable) {
    }

    /** A line of the summary: what was found, in how many rows, and the field it is in. */
    @Schema(name = "ListingPageRule")
    public record Rule(String id, String severity, String levelLabel, String message, int rows, String field, boolean template) {
    }

    /** What the person may do on this page. */
    @Schema(name = "ListingPageCan")
    public record Can(boolean edit, boolean status, boolean owner, boolean openGate, boolean copy, boolean export, boolean check) {
    }

    /** Where the buttons lead: the list the person came from, and the pages that are not built yet. */
    @Schema(name = "ListingPageLinks")
    public record Links(String back, String classic, String export) {
    }

    /** The findings of one row, from its stored result. {@code stale} says the text changed since it was checked. */
    @Schema(name = "ListingFindings")
    public record Findings(Risk risk, String checkedAt, boolean stale, boolean trademarkRan, int total, List<FindingGroup> groups) {
    }

    /** The findings of one field: {@code column} is the key of the column that holds it, null when no column shows the field. */
    @Schema(name = "ListingFindingGroup")
    public record FindingGroup(String field, String label, String column, boolean template, List<Finding> findings) {
    }

    /** One finding. {@code start} and {@code end} are the place in the text of the cell, null for a finding with no place. */
    @Schema(name = "ListingFinding")
    public record Finding(String severity, String level, String message, String suggestion, String mark, String source, String rule, Integer start,
                          Integer end, boolean merged) {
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

    /** The changed columns of one row, by the key of the column. */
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
}
