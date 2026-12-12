package com.thanhdatpb.listingguard.api.app.overview;

import com.thanhdatpb.listingguard.api.console.workspace.BoardViews;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

/** The screen "Tổng quan" (ADR-074): every text already in the reader's language and every number already written. */
public final class OverviewViews {

    private OverviewViews() {
    }

    @Schema(name = "OverviewChoice")
    public record Choice(String value, String label) {
    }

    @Schema(name = "OverviewSeries")
    public record Series(String name, List<Long> values) {
    }

    /** A chart as its numbers: {@code lines} says it is drawn as lines, else as columns. */
    @Schema(name = "OverviewChart")
    public record Chart(String id, String title, boolean lines, List<String> categories, List<Series> series) {
    }

    @Schema(name = "OverviewBoard")
    public record Board(boolean portfolio, List<BoardViews.ProjectCard> cards, BoardViews.Table summary, List<BoardViews.Table> breakdown,
                        String peopleHidden, List<BoardViews.Figure> trademarkFigures, BoardViews.Table triggers,
                        List<BoardViews.Figure> accuracyFigures, BoardViews.Table reviewRules, BoardViews.Table ruleChanges, String templateText,
                        BoardViews.Table templates, List<Chart> charts, BoardViews.Table topRules, BoardViews.Table topMarks) {
    }

    /**
     * @param project {@code all} or the id of the one project shown
     * @param board   null when it could not be read: the screen says so and offers to try again
     */
    @Schema(name = "OverviewView")
    public record View(String title, String scopeName, String project, List<Choice> projects, int days, List<Choice> periods, String generated,
                       String updated, String partial, boolean empty, Board board) {
    }
}
