package com.thanhdatpb.listingguard.api.app.listings;

import com.thanhdatpb.listingguard.api.app.Coded;
import com.thanhdatpb.listingguard.api.app.Page;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

/**
 * The view model of the list of listings, {@code GET /app-api/listings} (ADR-085): everything the screen shows and decides from, in the words of the reader.
 * Which sets need attention, in which order, what each button leads to and what the person may do are decided here; the screen only draws them.
 *
 * @param project the project the list is about: an id, or {@code all}
 * @param tab     the tab shown: {@code ATTENTION}, {@code DRAFT}, {@code REVIEW}, {@code READY}, {@code LIVE} or {@code ALL}
 */
public record ListingIndexView(String project, Header header, Strip strip, String tab, List<StatusTab> tabs, Filters filters, List<Row> rows, Page page, Bulk bulk,
                               Links links, Empty empty, String group, List<Group> groups) {

    /** The sentence under the title. */
    public record Header(String subline) {
    }

    /** A link with the words it is read by. */
    public record StripLink(String label, String href) {
    }

    /** The strip above the list: a live listing that has a trademark to fix now. Null in the view when there is none. */
    public record Strip(String text, StripLink action) {
    }

    public record StatusTab(String code, String label, long count) {
    }

    public record Option(String code, String label) {
    }

    /**
     * The filters as they were applied (the saved ones when the request named none) with what each can be set to. {@code owner}: {@code me}, {@code all},
     * {@code none} or the id of a person; {@code issue}: {@code all} or a cause.
     */
    public record Filters(String q, String account, String owner, String issue, List<Option> accounts, List<Option> owners, List<Option> issues, String brand,
                          String store, List<Option> brands, List<Option> stores, List<Option> groups) {
    }

    /**
     * The subtotals of one account or one brand (ADR-096) under the filters and the tab: its listings (sets), and how many are to fix now, worth a look and not
     * checked. {@code filter} is the value of the filter of that account or brand, empty for the listings with no brand.
     */
    @Schema(name = "ListingIndexGroup")
    public record Group(String filter, String label, long listings, long fix, long watch, long unchecked) {
    }

    public record Account(String id, String name, String marketplace) {
    }

    /** {@code severity}: {@code NOW} (Cần sửa ngay), {@code FEEDBACK} (a reviewer wrote) or {@code WATCH} (Nên xem). */
    public record Issue(String code, String label, String severity) {
    }

    /** The button at the end of a row: {@code code} is {@code EDIT}, {@code FEEDBACK}, {@code FILL} or {@code EXPORT}. */
    public record Action(String code, String label, String href) {
    }

    /** A set: {@code id} is that of its parent (or of the listing that stands alone); {@code issue} is the worst cause, null when there is none. */
    public record Row(String id, String sku, String title, int variants, Account account, Issue issue, int moreIssues, Coded status, String updatedAt,
                      String updatedLabel, Action action, Coded level, boolean amazonError) {
    }

    /** What the person may do with the sets they choose; a button the person may not use is not here, one that needs something first still answers. */
    public record Bulk(boolean send, boolean assign, boolean export, boolean copy, boolean fix, List<Option> assignees, boolean recheck) {
    }

    /** Where the buttons lead. {@code sheet} answers the rows of the filter as text ({@code ?format=tsv} or {@code csv}); {@code export} takes {@code member=id}. */
    public record Links(String create, String importFile, String export, String sheet) {
    }

    /** Why there is no row: {@code FIRST_TIME} (nothing was ever imported), {@code FILTERED} (the filters hide everything) or {@code TAB}. */
    public record Empty(String code) {
    }
}
