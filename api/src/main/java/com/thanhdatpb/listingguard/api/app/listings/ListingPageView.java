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
                              List<Row> rows, List<Rule> rules, Can can, String focus, Links links) {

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
     * column of the template that has none; {@code required} says the template requires it, with {@code requiredTip} saying where from.
     */
    @Schema(name = "ListingPageColumn")
    public record Column(String key, String label, String target, boolean multiline, boolean extra, boolean required, String requiredTip, List<String> options) {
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

    /** One cell. {@code mark} is {@code severe}, {@code caution} or {@code note} when the checks found something in it, else null. */
    @Schema(name = "ListingPageCell")
    public record Cell(String name, String value, String mark, String markLabel) {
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
}
