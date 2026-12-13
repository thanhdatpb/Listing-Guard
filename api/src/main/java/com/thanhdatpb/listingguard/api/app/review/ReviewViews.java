package com.thanhdatpb.listingguard.api.app.review;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** What the screen "Duyệt" of {@code /app} sends and gets (ADR-072). Every word is already in the language of the request. */
public final class ReviewViews {

    private ReviewViews() {
    }

    @Schema(name = "ReviewOption")
    public record Option(String code, String label) {
    }

    /** A set that waits. {@code why} says why it cannot be approved together with others; null when it can. */
    @Schema(name = "ReviewLine")
    public record Line(UUID root, UUID round, String fingerprint, String sku, String title, String account, String marketplace, String brand,
                       int children, int fresh, int changed, int errors, int warnings, int comments, String age, String sentAt, String sentBy,
                       String why) {
    }

    @Schema(name = "ReviewQueue")
    public record Queue(List<Option> accounts, List<Option> brands, List<Option> sellers, String account, String brand, String seller,
                        List<Line> rows, int page, int pages, long total) {
    }

    @Schema(name = "ReviewBulkItem")
    public record BulkItem(UUID root, UUID round, String fingerprint) {
    }

    @Schema(name = "ReviewBulk")
    public record Bulk(List<BulkItem> items) {
    }

    /** What an action did, and what it left undone (null: nothing). */
    @Schema(name = "ReviewSaid")
    public record Said(String message, String problem) {
    }

    @Schema(name = "ReviewColumn")
    public record Column(String key, String header, boolean longText) {
    }

    /** A row of the list of rows beside the grid. */
    @Schema(name = "ReviewRowLine")
    public record RowLine(UUID id, String sku, boolean parent, String group, String groupLabel, int errors, int warnings, int comments) {
    }

    /** {@code before} is what the cell held when the row was approved, null when it did not change or there is nothing to compare. */
    @Schema(name = "ReviewCell")
    public record Cell(String value, String before, String mark, String markLabel) {
    }

    @Schema(name = "ReviewFinding")
    public record Finding(String severity, String level, String message, String column, String evidence) {
    }

    /** {@code hash} goes back with an approval: it is the content the reviewer saw. Null for a row that waits for no approval. */
    @Schema(name = "ReviewGridRow")
    public record GridRow(UUID id, String sku, boolean parent, String group, String groupLabel, String basis, String hash, List<Cell> cells,
                          List<Finding> findings) {
    }

    @Schema(name = "ReviewReply")
    public record Reply(UUID id, String author, String at, String body) {
    }

    /** A comment and its answers. {@code row} and {@code column} are the cell on this page it is about, null where the page shows none. */
    @Schema(name = "ReviewComment")
    public record Comment(UUID id, String place, String author, String at, String body, boolean resolved, String resolvedBy, UUID row,
                          String column, boolean mayAct, List<Reply> replies) {
    }

    /**
     * The page of one set. {@code grid} holds the rows from {@code from} that fit one answer; {@code next} is where the rest starts, null when
     * these are the last. {@code round} is null when the set does not wait.
     */
    @Schema(name = "ReviewSet")
    public record Set(UUID id, UUID project, String sku, String title, String account, String marketplace, String brand, String statusCode,
                      String status, UUID round, String sentBy, String sentAt, boolean own, boolean canOpenGate, List<String> blockedRows,
                      int unapproved, int fresh, int changed, long newComments, boolean allColumns, List<Column> columns, List<RowLine> rows,
                      List<GridRow> grid, Integer next, List<Comment> comments, List<Option> sentences, boolean canManageSentences,
                      UUID nextSet, String setHref) {
    }

    @Schema(name = "ReviewApproval")
    public record Approval(UUID round, Map<UUID, String> seen, Boolean open, String reason) {
    }

    @Schema(name = "ReviewSendBack")
    public record SendBack(UUID round, String note) {
    }

    /** {@code done} false: the gate holds the rows in {@code blockers} and nothing was written. {@code next} is the next set that waits. */
    @Schema(name = "ReviewDecision")
    public record Decision(boolean done, String message, List<String> blockers, UUID next) {
    }

    @Schema(name = "ReviewNewComment")
    public record NewComment(UUID listing, String column, String body, UUID replyTo) {
    }

    @Schema(name = "ReviewResolve")
    public record Resolve(boolean resolved) {
    }

    /** A sentence kept for comments: a new one without {@code id}, else changed or, with {@code delete}, removed. */
    @Schema(name = "ReviewSentence")
    public record Sentence(UUID id, String body, Boolean delete) {
    }

    @Schema(name = "ReviewNotice")
    public record Notice(long id, String text, String sku, String account, String href, String at, boolean unread) {
    }

    @Schema(name = "ReviewNotices")
    public record Notices(List<Notice> items, long unread, boolean email, boolean digest, boolean reviews) {
    }

    @Schema(name = "ReviewPreference")
    public record Preference(boolean email, boolean digest) {
    }

    /**
     * Where the review of a set stands, for the page of a listing of the person who sends it: the comments written about it with their answers, and the two things
     * the sender may do, take it back (while it waits) and send it again (after changes were asked for). {@code reviewHref} leads to the page of the reviewers, for a
     * person who reviews too.
     */
    @Schema(name = "ReviewPanel")
    public record Panel(UUID id, String statusCode, boolean waiting, boolean sentBack, int rowsNew, int rowsChanged, boolean canSend, boolean resend,
                        boolean canTakeBack, String reviewHref, String sentBy, String sentAt, List<Comment> comments, int open, boolean mayComment) {
        public Panel {
            comments = List.copyOf(comments);
        }
    }
}
