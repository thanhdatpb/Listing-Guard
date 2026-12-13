package com.thanhdatpb.listingguard.api.app.listings;

import com.thanhdatpb.listingguard.api.app.Coded;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import java.util.Map;

/**
 * The view models of what a person does with the children of a set (ADR-094, step 7d): the Customize rows of the set and copying one to the others, adding
 * children in three steps (a child to copy, the column and its values, a preview) and stopping children. The words, the problems of a child and what the person
 * may do are decided on the server; the screens only draw them. Every listing and every text in them is the person's own.
 */
public final class ListingVariationsView {

    private ListingVariationsView() {
    }

    /** A column of a row and what it says: a header and a value. */
    @Schema(name = "ListingPair")
    public record Pair(String header, String value) {
    }

    /**
     * The Customize rows of a set. {@code canApply} says the person may change the rows of at least one child; {@code hasTemplate} is false when the account has
     * no Customize template and none of the set has a row.
     */
    @Schema(name = "ListingCustomize")
    public record Customize(String id, String sku, boolean hasTemplate, boolean canApply, int customized, List<CustomizeRow> rows) {
    }

    /** One member of the set: whether it has a Customize row and the first columns of it that have a value. */
    @Schema(name = "ListingCustomizeRow")
    public record CustomizeRow(String id, String sku, boolean parent, boolean has, List<Pair> cells) {
    }

    /**
     * Copy the row of {@code source} to every other child ({@code to} is {@code all}) or to the children in {@code targets} ({@code chosen}). {@code apply} is false
     * to ask what it would write, true to write it.
     */
    @Schema(name = "ListingCustomizeChange")
    public record CustomizeChange(String source, String to, List<String> targets, boolean apply) {
    }

    /**
     * What a copy said: {@code CONFIRM} (nothing written; {@code targets} rows would get it and {@code replaced} of them have a row now), {@code DONE} or
     * {@code REJECTED}. {@code sku} is the row that is copied.
     */
    @Schema(name = "ListingCustomizeAnswer")
    public record CustomizeAnswer(String outcome, String notice, String sku, int targets, int replaced) {
    }

    /** Step 1 of adding children: the children that can be the sample, the sample as the person reads it and the columns that can tell the new children apart. */
    @Schema(name = "ListingChildren")
    public record Children(String id, String sku, int have, int max, List<Coded> samples, Sample sample, List<ChildColumn> columns) {
    }

    @Schema(name = "ListingChildSample")
    public record Sample(String id, String sku, List<Pair> cells) {
    }

    @Schema(name = "ListingChildColumn")
    public record ChildColumn(String key, String header, String sampleValue) {
    }

    /**
     * What the person chose in the steps: the sample, the column, the pasted values (one on each line), the template of the title and the SKUs they typed over the
     * ones of the pattern (by the index of the child). {@code test} asks for the test of each child's text (step 3); {@code confirm} is how many children the person
     * saw in the preview, for the write.
     */
    @Schema(name = "ListingChildrenBody")
    public record ChildrenBody(String sample, String column, String pasted, String title, Map<String, String> skus, boolean test, int confirm) {
    }

    /**
     * Steps 2 and 3: what the pasted lines came to, the room left in the set, the problems of the request and of each child to be made. {@code outcome} is
     * {@code PLAN}, {@code LIMITED} (too many tests; {@code retryAfter} seconds) or {@code REJECTED}. {@code canCreate} is true when nothing in it is a problem.
     */
    @Schema(name = "ListingChildrenPlan")
    public record Plan(String outcome, String notice, Integer retryAfter, Counts counts, int have, int max, List<String> problems, List<String> titleProblems,
                       boolean patternSkus, boolean canCreate, List<NewChild> children) {
    }

    /** How many of the pasted lines can be added, are a child of the set already, repeat an earlier line or are empty. */
    @Schema(name = "ListingChildCounts")
    public record Counts(int usable, int existing, int repeated, int blank) {
    }

    /** A child to be made. {@code check} is {@code NONE} (not tested), {@code OK} (tested; {@code findings} says how many) or {@code INVALID} (cannot be tested). */
    @Schema(name = "ListingNewChild")
    public record NewChild(int index, String sku, String value, String title, boolean fromPattern, List<String> problems, String check, int findings) {
    }

    /** What the write said: {@code DONE} ({@code added} children; {@code focus} is the first), {@code CONFLICT} or {@code REJECTED}. */
    @Schema(name = "ListingChildrenAnswer")
    public record Created(String outcome, String notice, String focus, int added) {
    }

    /** The children to stop ({@code to} is {@code stop}) or to take the stop back of ({@code resume}). */
    @Schema(name = "ListingStopChange")
    public record StopChange(List<String> children, String to) {
    }
}
