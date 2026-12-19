package com.thanhdatpb.listingguard.api.app.keywords;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.thanhdatpb.listingguard.api.app.Coded;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import java.util.UUID;

/**
 * The view models of the keyword check, the tab "Từ khóa" of "Kiểm nhanh" (ADR-086). The check itself is the phrase screening of ADR-055 and ADR-056; the
 * groups, the reasons and what each reader may do are worked out in Java, and the screen only draws them.
 */
public final class KeywordCheckView {

    private KeywordCheckView() {
    }

    @Schema(name = "KeywordCheckOption")
    public record Option(String code, String label) {
    }

    /**
     * What the form needs. {@code state} is {@code READY}, or why the check cannot run: {@code DISABLED} (the feature is off in this deployment) or
     * {@code NO_CATALOG} (no catalog and no watchlist to check against: every answer would be "unchecked", never "usable").
     */
    @Schema(name = "KeywordCheckContext")
    public record Context(String state, int maxPhrases, List<Option> productTypes, String productType, List<Option> marketplaces, String marketplace,
                          String runLink) {

        public Context {
            productTypes = List.copyOf(productTypes);
            marketplaces = List.copyOf(marketplaces);
        }
    }

    /** One phrase. A usable phrase carries only the words and the volume. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    @Schema(name = "KeywordCheckLine")
    public record Line(String phrase, @Schema(nullable = true) Long volume, @Schema(nullable = true) String match, @Schema(nullable = true) String reason,
                       @Schema(nullable = true) String url, @Schema(nullable = true) Integer finding, boolean unchecked, int row) {
    }

    /** {@code code} is {@code BLOCK} (Cần sửa ngay), {@code REVIEW} (Nên xem), {@code CLEAR} (Ổn) or {@code UNCHECKED} (Chưa kiểm). */
    @Schema(name = "KeywordCheckGroup")
    public record Group(String code, String label, int count, List<Line> rows) {

        public Group {
            rows = List.copyOf(rows);
        }
    }

    @Schema(name = "KeywordCheckSummary")
    public record Summary(int phrases, int duplicates, int dropped, int fuzzySkipped) {
    }

    /** {@code id} names the result for 59 minutes, for its sheets and the "Báo nhầm"; nothing else of it is kept. */
    @Schema(name = "KeywordCheckResult")
    public record Result(UUID id, String marketplace, @Schema(nullable = true) String catalogDate, boolean complete, String disclaimer, Summary summary,
                         List<Group> groups, String sheet, String report) {

        public Result {
            groups = List.copyOf(groups);
        }
    }

    /** What a "Báo nhầm" did. */
    @Schema(name = "KeywordCheckReported")
    public record Reported(boolean saved) {
    }

    /** The columns of a pasted or chosen table, and the ones the server would take as the phrase and the search volume ({@code -1}: none). Empty when the text is one phrase a line. */
    @Schema(name = "KeywordCheckColumns")
    public record Columns(List<Option> columns, int phrase, int volume) {

        public Columns {
            columns = List.copyOf(columns);
        }
    }

    /** A mark of the catalog behind a phrase. A dead mark is said to be dead and never raises a level. The catalog holds no filing or registration date. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    @Schema(name = "KeywordCheckMark")
    public record Mark(String mark, @Schema(nullable = true) String serial, @Schema(nullable = true) String owner, String classes, boolean live, String status,
                       @Schema(nullable = true) String url) {
    }

    /** One finding behind the level, in words, with the code of its rule. */
    @Schema(name = "KeywordCheckReason")
    public record Reason(String code, String text) {
    }

    /** A listing that uses the phrase, with its own current level. */
    @Schema(name = "KeywordCheckUse")
    public record Use(String id, String sku, String title, String account, String status, Coded level, String places, String href) {
    }

    /** The drawer of a phrase. {@code listings} is null when the workspace is not on. */
    @Schema(name = "KeywordCheckDetail")
    public record Detail(String phrase, Coded level, @Schema(nullable = true) String catalogDate, List<Mark> marks, List<Reason> reasons,
                         @Schema(nullable = true) List<Use> listings, boolean moreListings) {

        public Detail {
            marks = List.copyOf(marks);
            reasons = List.copyOf(reasons);
            listings = listings == null ? null : List.copyOf(listings);
        }
    }

    @Schema(name = "KeywordCheckPast")
    public record Past(String phrase, Coded level, String marketplace, @Schema(nullable = true) String catalogDate, @Schema(nullable = true) String checker,
                       String checkedAt) {
    }

    /** {@code retentionDays} is how long a past check is kept; 0: none is. */
    @Schema(name = "KeywordCheckPastPage")
    public record PastPage(List<Past> rows, long total, int page, int pages, int retentionDays) {

        public PastPage {
            rows = List.copyOf(rows);
        }
    }
}
