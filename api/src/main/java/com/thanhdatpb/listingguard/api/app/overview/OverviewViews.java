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

    /** A part of the report: what it says, its numbers as figures, tables and charts. A part without a figure, a table or a chart is not sent. */
    @Schema(name = "OverviewReportSection")
    public record Section(String id, String title, String note, List<BoardViews.Figure> figures, List<BoardViews.Table> tables, List<Chart> charts) {
    }

    /**
     * The health report and the statistics of the verdicts for a period (ADR-018, ADR-034).
     *
     * @param error    why the period or the marketplace cannot be used, else null; the fields {@code from} and {@code to} then hold what was asked
     * @param coverage what the report can show of the period, in words; null when there is no report
     * @param sections empty when there is an error
     */
    @Schema(name = "OverviewReport")
    public record Report(String from, String to, String marketplace, List<Choice> marketplaces, String limit, String error, String period,
                         String coverage, boolean coverageComplete, String csv, List<Section> sections) {
    }
}
