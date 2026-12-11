package com.thanhdatpb.listingguard.api.console.workspace;

import com.thanhdatpb.listingguard.api.console.ChartModel;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import java.util.UUID;

/** What the templates of the boards (ADR-074) are given: texts already in the reader's language, numbers already written, and the addresses a number opens. */
public final class BoardViews {

    private BoardViews() {
    }

    /**
     * One figure: its name, what it is now, the address of the list it counts (null: it opens nothing, or it is zero) and a word that says it needs a look
     * ({@code severity}: {@code severe}, {@code caution} or null) beside the shape that says the same. {@code code} names it for a test.
     */
    @Schema(name = "OverviewFigure")
    public record Figure(String code, String label, String value, String href, String severity, String note) {

        public static Figure of(String code, String label, String value) {
            return new Figure(code, label, value, null, null, null);
        }
    }

    /** The figures of a card under one heading. */
    @Schema(name = "OverviewBlock")
    public record Block(String code, String title, List<Figure> figures) {
    }

    /** One project of the portfolio. */
    @Schema(name = "OverviewCard")
    public record ProjectCard(UUID id, String name, String href, boolean noLead, boolean disabled, List<Block> blocks) {
    }

    /** A column of a table: its name, and whether it holds numbers (they sit to the right). */
    @Schema(name = "OverviewColumn")
    public record Column(String label, boolean number) {
    }

    /** A cell: its text, the address it opens or null, a status chip's kind or null (the text is then the chip's word). */
    @Schema(name = "OverviewCell")
    public record Cell(String text, String href, boolean number, String chip) {

        public static Cell text(String text) {
            return new Cell(text, null, false, null);
        }

        public static Cell link(String text, String href) {
            return new Cell(text, href, false, null);
        }

        public static Cell number(String text) {
            return new Cell(text, null, true, null);
        }

        public static Cell number(String text, String href) {
            return new Cell(text, href, true, null);
        }

        public static Cell chip(String kind, String text) {
            return new Cell(text, null, false, kind);
        }
    }

    /** A table of figures with a caption a screen reader hears, and the sentence it says when it has no row. The first cell of a row is its heading. */
    @Schema(name = "OverviewTable")
    public record Table(String id, String caption, List<Column> columns, List<List<Cell>> rows, String empty) {
    }

    /** One chart of the trend. */
    public record Chart(String id, String title, ChartModel model, boolean lines) {
    }

    /**
     * Everything a board shows, in the order it is read: where the work waits, the trademarks, how far the warnings can be believed, the templates, the trend and
     * what blocks. {@code cards} are the projects of a portfolio (one card on a project's board), {@code breakdown} the tables by brand, account and seller of a
     * project's board, {@code overview} one row for each project (the printed report).
     */
    public record Board(boolean portfolio, List<ProjectCard> cards, Table overview, List<Table> breakdown, String peopleHidden, List<Figure> trademarkFigures,
                        Table triggers, List<Figure> accuracyFigures, Table reviewRules, Table ruleChanges, String templateText, Table templates, List<Chart> charts,
                        Table topRules, Table topMarks) {
    }
}
