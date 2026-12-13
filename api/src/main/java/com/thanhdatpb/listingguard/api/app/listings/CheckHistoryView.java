package com.thanhdatpb.listingguard.api.app.listings;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

/** JSON view models of "Kiểm nhanh · Lịch sử" (ADR-033): the stored checks of the client and the findings of one of them. No listing text is stored. */
public final class CheckHistoryView {

    private CheckHistoryView() {
    }

    @Schema(name = "CheckHistoryFilters")
    public record Filters(String period, String status, String marketplace, String checker, String sku, boolean active) {
    }

    /** One stored check; {@code when} is formatted for the viewer, {@code sku} is empty when the check had none. */
    @Schema(name = "CheckHistoryRow")
    public record Row(String pack, String id, String when, String checker, String marketplace, String sku, String status, int rows, long errors,
                      long trademarks, long feedbackGiven, long feedbackTotal) {
    }

    @Schema(name = "CheckHistoryPage")
    public record Page(List<Row> rows, long total, int page, int pages, long first, long last, List<String> checkers, Filters filters) {
        public Page {
            rows = List.copyOf(rows);
            checkers = List.copyOf(checkers);
        }
    }

    @Schema(name = "CheckHistoryFinding")
    public record Finding(String ruleId, String level, String field, String message, String suggestion, String value, String mark, String source) {
    }

    @Schema(name = "CheckHistoryResult")
    public record Result(String pack, String id, String marketplace, String status, List<Finding> findings) {
        public Result {
            findings = List.copyOf(findings);
        }
    }
}
