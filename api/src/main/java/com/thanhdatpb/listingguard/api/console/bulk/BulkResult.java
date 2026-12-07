package com.thanhdatpb.listingguard.api.console.bulk;

import com.thanhdatpb.listingguard.api.check.CheckScope;
import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
import com.thanhdatpb.listingguard.api.feedback.FeedbackTarget;
import java.util.List;
import java.util.UUID;

/**
 * What the result page shows after a bulk run (ADR-029): one {@link Row} per input row, in the input's order, the counts of each
 * status, the notes that hold for the whole run and the two texts the seller takes away (the block to paste into a Sheet and the CSV
 * link). It is built for the response and never kept; every text in it is already in the language of the page (ADR-028).
 *
 * @param header     whether the input had a header row, which decides whether the pasted block starts with a header line
 * @param notes      what holds for the whole run (a check that did not run, a quota that ran out)
 * @param disclaimer the disclaimer of the active trademark ruleset, printed unchanged next to the table
 * @param sheetBlock two columns, status and summary, one line per input row, to paste into a Sheet
 * @param csvHref    a {@code data:} link to the same rows as a CSV file
 * @param scope      how much of each listing the rules covered (ADR-052); the pasted block and the CSV name it when it is not FULL
 * @param skippedFields the required fields no row of a content-scope table could be checked for, because the table has no column for
 *                   them, in ruleset order; empty for FULL
 */
public record BulkResult(String marketplace, boolean header, List<Row> rows, Counts counts, List<String> notes, String disclaimer,
                         String sheetBlock, String csvHref, CheckScope.Kind scope, List<String> skippedFields) {

    /** A result of the full check. */
    public BulkResult(String marketplace, boolean header, List<Row> rows, Counts counts, List<String> notes, String disclaimer,
                      String sheetBlock, String csvHref) {
        this(marketplace, header, rows, counts, notes, disclaimer, sheetBlock, csvHref, CheckScope.Kind.FULL, List.of());
    }

    public boolean content() {
        return scope == CheckScope.Kind.CONTENT;
    }

    /**
     * The statuses of a row. The first three judge the listing; the others say why it was not judged. {@code key} is the message of
     * the label, {@code css} the class of the badge and {@code group} what the filter buttons use.
     */
    public enum Status {
        OK("bulk.status.ok", "ok", "OK"),
        /** No rule found an error or warning in the fields the table has; the fields it has no column for were not checked (ADR-052). */
        OK_CONTENT("bulk.status.ok.content", "ok-content", "OK"),
        WARNING("bulk.status.warning", "warning", "WARNING"),
        ERROR("bulk.status.error", "error", "ERROR"),
        UNREADABLE("bulk.status.unreadable", "unreadable", "OTHER"),
        NOT_CHECKED("bulk.status.notchecked", "not-checked", "OTHER"),
        EMPTY("bulk.status.empty", "empty", "OTHER");

        private final String key;
        private final String css;
        private final String group;

        Status(String key, String css, String group) {
            this.key = key;
            this.css = css;
            this.group = group;
        }

        /** The label of this status in the language of the page. */
        public String label(ConsoleMessages messages) {
            return messages.get(key);
        }

        public String css() {
            return css;
        }

        /** What the filter buttons use: ERROR, WARNING, OK, or OTHER for every row that was not judged. */
        public String group() {
            return group;
        }
    }

    /**
     * @param index       the position among the data rows, from 1
     * @param line        the line of the text where the row starts (the header, when there is one, is line 1)
     * @param sku         the SKU the table gave the row, or null
     * @param statusLabel the label of the status, in the language of the page
     * @param findings    how many findings the row has, all checks together
     * @param main        the finding that decides the status, or null
     * @param summary     one line for the Sheet: the count and the main finding, and what did not run
     * @param rewriteListing the row's listing as standard listing JSON, only for a row with an ERROR or a trademark finding and not
     *                    over {@link #REWRITE_LISTING_MAX_CHARS}, else null (ADR-037). The page prints it only while the rewrite
     *                    feature is on; it is never stored and never reaches the CSV or the Sheet block.
     */
    public record Row(int index, int line, String sku, Status status, String statusLabel, int findings, Item main, String summary,
                      Detail detail, String rewriteListing) {

        /** A row with no listing to rewrite. */
        public Row(int index, int line, String sku, Status status, String statusLabel, int findings, Item main, String summary,
                   Detail detail) {
            this(index, line, sku, status, statusLabel, findings, main, summary, detail, null);
        }

        public boolean checked() {
            return status == Status.OK || status == Status.OK_CONTENT || status == Status.WARNING || status == Status.ERROR;
        }

        /** The finding the rewrite started from: the first ERROR of the rules, else the first trademark finding; null when none is stored. */
        public FeedbackTarget rewriteAnchor() {
            if (detail == null) {
                return null;
            }
            return java.util.stream.Stream.concat(
                            detail.rules().items().stream().filter(item -> "error".equals(item.level())),
                            detail.trademark().items().stream())
                    .map(Item::target).filter(java.util.Objects::nonNull).findFirst().orElse(null);
        }
    }

    /** The most characters of a row's listing JSON that the page carries for the rewrite button. */
    public static final int REWRITE_LISTING_MAX_CHARS = 16_000;

    /** How many rows have at least one trademark finding, whatever the status of the row (the summary pill of the page). */
    public long trademarkRows() {
        return rows.stream().filter(row -> row.detail() != null && !row.detail().trademark().items().isEmpty()).count();
    }

    /** The three checks of a row, and why a row could not be read. */
    public record Detail(Rules rules, Trademark trademark, Variation variation, String problem,
                         com.thanhdatpb.listingguard.api.console.ListingView listing) {

        /** A detail with no listing to show. */
        public Detail(Rules rules, Trademark trademark, Variation variation, String problem) {
            this(rules, trademark, variation, problem, null);
        }

        static Detail unread(String problem) {
            return new Detail(Rules.notRun(null), Trademark.notRun(null), Variation.none(), problem);
        }

        static Detail empty() {
            return new Detail(Rules.notRun(null), Trademark.notRun(null), Variation.none(), null);
        }

        /** The same detail with the listing as it was checked (ADR-041); the page prints it and nothing keeps it. */
        Detail withListing(com.thanhdatpb.listingguard.api.console.ListingView view) {
            return new Detail(rules, trademark, variation, problem, view);
        }
    }

    /**
     * @param ran            false when the listing rules did not run for this row ({@code note} says why)
     * @param readiness      READY, NOT_READY, PARTIAL (a content-scope run that left fields out, ADR-052) or INCOMPLETE, or null when
     *                       the rules did not run
     * @param readinessLabel the label of the readiness, in the language of the page; null when the rules did not run
     * @param score          the readiness score; null when there is none (never zero)
     * @param scope          the scope this row was checked under
     * @param skippedFields  the required fields the row was not checked for (ADR-052), in ruleset order; empty for FULL
     */
    public record Rules(boolean ran, String note, String readiness, String readinessLabel, Integer score, List<Item> items,
                        CheckScope.Kind scope, List<String> skippedFields, UUID checkId, boolean cached) {

        public Rules {
            skippedFields = List.copyOf(skippedFields);
        }

        public Rules(boolean ran, String note, String readiness, String readinessLabel, Integer score, List<Item> items,
                     CheckScope.Kind scope, List<String> skippedFields) {
            this(ran, note, readiness, readinessLabel, score, items, scope, skippedFields, null, false);
        }

        public Rules(boolean ran, String note, String readiness, String readinessLabel, Integer score, List<Item> items,
                     CheckScope.Kind scope, List<String> skippedFields, UUID checkId) {
            this(ran, note, readiness, readinessLabel, score, items, scope, skippedFields, checkId, false);
        }

        /** A row of the full check. */
        public Rules(boolean ran, String note, String readiness, String readinessLabel, Integer score, List<Item> items) {
            this(ran, note, readiness, readinessLabel, score, items, CheckScope.Kind.FULL, List.of(), null, false);
        }

        static Rules notRun(String note) {
            return new Rules(false, note, null, null, null, List.of());
        }

        public boolean content() {
            return scope == CheckScope.Kind.CONTENT;
        }
    }

    public enum Kind {
        /** the check ran and every rule did */
        RESULT,
        /** a rule could not run: what was found is kept, and the result is never read as clean */
        INCOMPLETE,
        /** the check did not run for this row ({@code note} says why) */
        NOT_RUN,
        /** variation only: the row belongs to no family */
        NONE
    }

    /** @param level the highest level found (LOW, MEDIUM or HIGH); null when none was established (never LOW for INCOMPLETE) */
    public record Trademark(Kind kind, String level, String note, List<Item> items, boolean cached) {

        public Trademark(Kind kind, String level, String note, List<Item> items) {
            this(kind, level, note, items, false);
        }

        static Trademark notRun(String note) {
            return new Trademark(Kind.NOT_RUN, null, note, List.of(), false);
        }
    }

    public record Variation(Kind kind, String note, List<Item> items, boolean cached) {

        public Variation(Kind kind, String note, List<Item> items) {
            this(kind, note, items, false);
        }

        static Variation none() {
            return new Variation(Kind.NONE, null, List.of(), false);
        }

        static Variation notRun(String note) {
            return new Variation(Kind.NOT_RUN, note, List.of(), false);
        }
    }

    /**
     * One finding. {@code level} is the CSS and sort key (error, warning, info; high, medium, low) and {@code levelLabel} what the
     * page prints. {@code detail} carries what the finding is about beyond its message (the catalog mark of a trademark finding).
     * {@code explanation} says what the rule checks in general, in the language of the page (null when there is none). {@code fix}
     * and {@code fixValue} are a verified suggestion of the rules, shown and never applied: {@code fixValue} is null for a fix that
     * removes the value. {@code target} is the address of the stored finding the feedback widget answers (ADR-034), null when the
     * finding is not stored. {@code value} (the value a rule finding is about) and {@code spanStart} and {@code spanEnd} (the span of a
     * trademark finding, -1 for none) only tell the page where to put the highlight in the listing (ADR-041); they are never printed
     * on their own.
     */
    public record Item(String level, String levelLabel, String ruleId, String field, String message, String suggestion, String detail,
                       String explanation, String fix, String fixValue, FeedbackTarget target, String value, int spanStart,
                       int spanEnd, boolean weakCalibrated) {

        public Item(String level, String levelLabel, String ruleId, String field, String message, String suggestion, String detail,
                    String explanation, String fix, String fixValue, FeedbackTarget target, String value, int spanStart, int spanEnd) {
            this(level, levelLabel, ruleId, field, message, suggestion, detail, explanation, fix, fixValue, target,
                    value, spanStart, spanEnd, false);
        }

        public Item(String level, String levelLabel, String ruleId, String field, String message, String suggestion, String detail,
                    String explanation, String fix, String fixValue, FeedbackTarget target) {
            this(level, levelLabel, ruleId, field, message, suggestion, detail, explanation, fix, fixValue, target, null, -1, -1);
        }

        public Item(String level, String levelLabel, String ruleId, String field, String message, String suggestion, String detail,
                    String explanation, String fix, String fixValue) {
            this(level, levelLabel, ruleId, field, message, suggestion, detail, explanation, fix, fixValue, null);
        }
    }

    /** Every stored finding of the result that the feedback widget can answer, in the order of the rows. */
    public List<FeedbackTarget> targets() {
        List<FeedbackTarget> targets = new java.util.ArrayList<>();
        for (Row row : rows) {
            java.util.stream.Stream.of(row.detail().rules().items(), row.detail().trademark().items(),
                            row.detail().variation().items())
                    .flatMap(List::stream).map(Item::target).filter(java.util.Objects::nonNull).forEach(targets::add);
        }
        return targets;
    }

    /** How many rows have each status. */
    public record Counts(int total, int ok, int warning, int error, int unreadable, int notChecked, int empty, int okContent) {

        /** The counts of a table checked in full: no row is {@code OK_CONTENT}. */
        public Counts(int total, int ok, int warning, int error, int unreadable, int notChecked, int empty) {
            this(total, ok, warning, error, unreadable, notChecked, empty, 0);
        }

        static Counts of(List<Row> rows) {
            return new Counts(rows.size(), count(rows, Status.OK), count(rows, Status.WARNING), count(rows, Status.ERROR),
                    count(rows, Status.UNREADABLE), count(rows, Status.NOT_CHECKED), count(rows, Status.EMPTY),
                    count(rows, Status.OK_CONTENT));
        }

        private static int count(List<Row> rows, Status status) {
            return (int) rows.stream().filter(row -> row.status() == status).count();
        }

        /** The rows that were judged. */
        public int judged() {
            return ok + okContent + warning + error;
        }

        public int others() {
            return unreadable + notChecked + empty;
        }
    }

    static BulkResult of(ConsoleMessages messages, String marketplace, boolean header, List<Row> rows, List<String> notes,
                         String disclaimer) {
        return of(messages, marketplace, header, rows, notes, disclaimer, CheckScope.Kind.FULL, List.of());
    }

    static BulkResult of(ConsoleMessages messages, String marketplace, boolean header, List<Row> rows, List<String> notes,
                         String disclaimer, CheckScope.Kind scope, List<String> skippedFields) {
        boolean content = scope == CheckScope.Kind.CONTENT;
        String csv = BulkExport.csv(messages, rows, content);
        return new BulkResult(marketplace, header, List.copyOf(rows), Counts.of(rows), List.copyOf(notes), disclaimer,
                BulkExport.sheetBlock(messages, rows, header, content), BulkExport.csvHref(csv), scope, skippedFields);
    }
}
