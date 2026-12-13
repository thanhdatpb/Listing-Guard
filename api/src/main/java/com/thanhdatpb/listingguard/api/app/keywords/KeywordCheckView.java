package com.thanhdatpb.listingguard.api.app.keywords;

import com.fasterxml.jackson.annotation.JsonInclude;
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
                       @Schema(nullable = true) String url, @Schema(nullable = true) Integer finding, boolean unchecked) {
    }

    /** {@code code} is {@code BLOCK} (Không dùng), {@code REVIEW} (Cần xem: also what could not be checked in full) or {@code CLEAR} (Dùng được). */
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
}
