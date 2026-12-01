package com.thanhdatpb.listingguard.api.console;

import com.thanhdatpb.listingguard.api.console.workspace.BoardViews;
import java.util.List;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * The invented data of the style guide (ADR-065): a few rows, a diff, a thread and two charts, with their words from the {@code sg.*} messages of the reader's language. Nothing
 * here comes from a client, and a SKU is a made-up code.
 */
@Component
@ConditionalOnProperty(prefix = "listing-guard.console", name = "enabled", havingValue = "true")
public class StyleGuideSamples {

    public record Tab(String label, String href, Long count) {
    }

    public record Step(String label) {
    }

    public record Option(String value, String label) {
    }

    public record Row(String sku, String title, String kind, String label, int length) {
    }

    public record Diff(String label, String before, String after, boolean changed) {
    }

    public record Comment(String author, String role, String at, String iso, String body) {
    }

    private final ConsoleMessages messages;

    public StyleGuideSamples(ConsoleMessages messages) {
        this.messages = messages;
    }

    public List<String[]> trail() {
        return List.of(new String[] {messages.get("sg.crumb.console"), "/console"}, new String[] {messages.get("sg.title"), null});
    }

    public List<Tab> tabs() {
        return List.of(new Tab(messages.get("sg.tab.all"), "/console/_components", 1284L), new Tab(messages.get("sg.tab.draft"), "/console/_components?tab=draft", 912L),
                new Tab(messages.get("sg.tab.ready"), "/console/_components?tab=ready", 372L));
    }

    public List<Step> steps() {
        return List.of(new Step(messages.get("sg.step.upload")), new Step(messages.get("sg.step.map")), new Step(messages.get("sg.step.review")));
    }

    public List<Option> scopeOptions() {
        return List.of(new Option("all", messages.get("sg.scope.all")), new Option("spring", messages.get("sg.scope.spring")),
                new Option("autumn", messages.get("sg.scope.autumn")));
    }

    public List<Row> rows() {
        return List.of(
                new Row("SG-0001", messages.get("sg.row.1"), "success", messages.get("sg.chip.success"), 64),
                new Row("SG-0002", messages.get("sg.row.2"), "warning", messages.get("sg.chip.warning"), 118),
                new Row("SG-0003", messages.get("sg.row.3"), "error", messages.get("sg.chip.error"), 142),
                new Row("SG-0004", messages.get("sg.row.4"), "info", messages.get("sg.chip.info"), 71),
                new Row("SG-0005", messages.get("sg.row.5"), "neutral", messages.get("sg.chip.neutral"), 55));
    }

    public List<Diff> diff() {
        return List.of(
                new Diff(messages.get("sg.diff.title"), messages.get("sg.diff.title.before"), messages.get("sg.diff.title.after"), true),
                new Diff(messages.get("sg.diff.brand"), messages.get("sg.diff.brand.value"), messages.get("sg.diff.brand.value"), false),
                new Diff(messages.get("sg.diff.bullet"), null, messages.get("sg.diff.bullet.after"), true));
    }

    /**
     * A panel of findings with invented text (ADR-068): a title with a finding that has a place and one that was joined with a second (the same words, said by a
     * clone comparison and a conflict rule), and a field with no input. It is a stored result, so it asks for feedback only where the page gives it an address (none here).
     */
    public com.thanhdatpb.listingguard.api.console.workspace.FindingsPanel findings() {
        var item = new java.util.function.Function<String[], com.thanhdatpb.listingguard.api.console.workspace.FindingsPanel.Item>() {
            @Override
            public com.thanhdatpb.listingguard.api.console.workspace.FindingsPanel.Item apply(String[] v) {
                return new com.thanhdatpb.listingguard.api.console.workspace.FindingsPanel.Item(Integer.parseInt(v[0]), v[1], v[2], messages.get("reaudit.level." + v[3]),
                        v[4], messages.get("sg.findings.message." + v[0]), v[5].isEmpty() ? null : messages.get("sg.findings.suggestion"), null, messages.get("workspace.audit.source.rule"),
                        v[6], null, null, false, null, null, null);
            }
        };
        var title = new com.thanhdatpb.listingguard.api.console.workspace.FindingsPanel.Group("title", messages.get("sg.findings.field.title"), "sg-title-input", false,
                List.of(new com.thanhdatpb.listingguard.api.console.workspace.FindingsPanel.Entry(List.of(item.apply(new String[] {"1", "error", "severe", "error", "", "1", "quantity_conflict"}),
                        item.apply(new String[] {"2", "warning", "caution", "warning", "", "", "clone_leftover_from_source"})), 8, 14)));
        var bullet = new com.thanhdatpb.listingguard.api.console.workspace.FindingsPanel.Group("bullet_points[0]", messages.get("sg.findings.field.bullet"), "sg-bullet-input", true,
                List.of(new com.thanhdatpb.listingguard.api.console.workspace.FindingsPanel.Entry(List.of(item.apply(new String[] {"3", "warning", "caution", "warning", "", "", "bullet_length"})), null, null)));
        return new com.thanhdatpb.listingguard.api.console.workspace.FindingsPanel(false, false, messages.get("sg.findings.checked"),
                new com.thanhdatpb.listingguard.api.console.workspace.WorkspaceAuditViews.StateView("warning", messages.get("workspace.audit.state.warning")), 1, 2, true,
                List.of(title, bullet), 3);
    }

    /** What a change would do, with invented figures and one invented row (ADR-073). */
    public com.thanhdatpb.listingguard.api.console.workspace.QueueViews.ImpactView impact() {
        return new com.thanhdatpb.listingguard.api.console.workspace.QueueViews.ImpactView(messages.get("sg.impact.headline"),
                List.of(new com.thanhdatpb.listingguard.api.console.workspace.QueueViews.Figure("clean", messages.get("impact.figure.clean"), "35", "success"),
                        new com.thanhdatpb.listingguard.api.console.workspace.QueueViews.Figure("findings", messages.get("impact.figure.findings"), "2", "caution"),
                        new com.thanhdatpb.listingguard.api.console.workspace.QueueViews.Figure("new_risk", messages.get("impact.figure.new_risk"), "1", "severe"),
                        new com.thanhdatpb.listingguard.api.console.workspace.QueueViews.Figure("sets", messages.get("impact.figure.sets"), "5", "note")),
                List.of(new com.thanhdatpb.listingguard.api.console.workspace.QueueViews.StatusLine(messages.get("sg.impact.status"), 5, 37)),
                List.of(messages.get("sg.impact.note")),
                List.of(new com.thanhdatpb.listingguard.api.console.workspace.QueueViews.SampleRow("SG-0001", messages.get("sg.impact.account"), null,
                        messages.get("sg.impact.result"), "success", List.of(new com.thanhdatpb.listingguard.api.console.workspace.QueueViews.CellView(
                                messages.get("sg.diff.title"), messages.get("sg.diff.title.before"), messages.get("sg.diff.title.after"))))));
    }

    /** Why a finding is what it is, with invented facts (ADR-073). */
    public com.thanhdatpb.listingguard.api.console.workspace.QueueViews.EvidenceView evidence() {
        var rule = new com.thanhdatpb.listingguard.api.console.workspace.QueueViews.Fact(messages.get("evidence.rule.id"), "quantity_conflict", null);
        var level = new com.thanhdatpb.listingguard.api.console.workspace.QueueViews.Fact(messages.get("evidence.rule.level"), messages.get("reaudit.level.warning"), null);
        return new com.thanhdatpb.listingguard.api.console.workspace.QueueViews.EvidenceView(messages.get("sg.impact.evidence.title"), null, null,
                messages.get("sg.findings.message.1"), List.of(rule, level), List.of(), List.of(), List.of(), messages.get("evidence.rate.none", 90), List.of());
    }

    /** A cell of the grid, as the gridCell component takes it (ADR-072). */
    public record Cell(String id, String name, String value, boolean changed, boolean editable, String mark, String markLabel, String markText) {
    }

    public record Note(String anchor, int open, String href, String text, String aria, String row, String column) {
    }

    public record GridSample(Cell cell, String label, Note note, String before) {
    }

    /** Four cells: one to type in, one with an error, one with an open comment, one that differs from the approved version. */
    public List<GridSample> cells() {
        return List.of(new GridSample(new Cell("sg-cell-1", "sample.title", messages.get("sg.cell.value"), false, true, null, null, null), messages.get("sg.cell.label"), null, null),
                new GridSample(new Cell("sg-cell-2", null, messages.get("sg.cell.value"), false, false, "severe", messages.get("workspace.family.mark.severe"),
                        messages.get("workspace.family.mark.severe.short")), messages.get("sg.cell.label"), null, null),
                new GridSample(new Cell("sg-cell-3", null, messages.get("sg.cell.value"), false, false, null, null, null), messages.get("sg.cell.label"),
                        new Note("sg-note-3", 2, "#sg-cell-3", "2", messages.get("sg.cell.note"), "sg", "title"), null),
                new GridSample(new Cell("sg-cell-4", null, messages.get("sg.cell.value"), false, false, null, null, null), messages.get("sg.cell.label"), null,
                        messages.get("sg.cell.before")));
    }

    public List<Comment> comments() {
        return List.of(
                new Comment(messages.get("sg.comment.author.1"), messages.get("sg.comment.role.1"), messages.get("sg.comment.at.1"), "2026-11-20T09:30:00Z", messages.get("sg.comment.body.1")),
                new Comment(messages.get("sg.comment.author.2"), null, messages.get("sg.comment.at.2"), "2026-11-20T10:05:00Z", messages.get("sg.comment.body.2")));
    }

    public ChartModel line() {
        return ChartModel.line(days(), List.of(new ChartModel.Input(messages.get("sg.series.checked"), List.of(12L, 18L, 9L, 24L, 31L, 27L, 35L)),
                new ChartModel.Input(messages.get("sg.series.held"), List.of(2L, 5L, 1L, 6L, 9L, 4L, 7L))));
    }

    public ChartModel columns() {
        return ChartModel.columns(days(), List.of(new ChartModel.Input(messages.get("sg.series.checked"), List.of(12L, 18L, 9L, 24L, 31L, 27L, 35L)),
                new ChartModel.Input(messages.get("sg.series.held"), List.of(2L, 5L, 1L, 6L, 9L, 4L, 7L))));
    }

    private List<String> days() {
        return List.of(messages.get("sg.day.1"), messages.get("sg.day.2"), messages.get("sg.day.3"), messages.get("sg.day.4"), messages.get("sg.day.5"),
                messages.get("sg.day.6"), messages.get("sg.day.7"));
    }

    /** A project of a portfolio with every state a figure has: a link, a flag of each severity, a note and a plain number. */
    BoardViews.ProjectCard boardCard() {
        return new BoardViews.ProjectCard(java.util.UUID.fromString("00000000-0000-0000-0000-000000000074"), messages.get("sg.board.project"), "#sg-board", true,
                false, List.of(new BoardViews.Block("stuck", messages.get("dash.block.stuck"), List.of(
                        new BoardViews.Figure("waiting", messages.get("dash.figure.waiting"), "7", "#sg-board", null, null),
                        new BoardViews.Figure("blocked", messages.get("dash.figure.blocked"), "3", "#sg-board", "severe", null),
                        new BoardViews.Figure("wait-oldest", messages.get("dash.figure.wait.oldest"), messages.get("dash.duration.days", 4, 2), null, "caution", null),
                        new BoardViews.Figure("export-sets", messages.get("dash.figure.export_sets"), "12", null, null,
                                messages.get("dash.figure.export.note", 9, 3, 140, 5))))));
    }

    BoardViews.Table boardTable() {
        return new BoardViews.Table("sg-board-table", messages.get("dash.by.account"), List.of(new BoardViews.Column(messages.get("dash.col.account"), false),
                new BoardViews.Column(messages.get("dash.col.sets"), true), new BoardViews.Column(messages.get("dash.accuracy.col.state"), false)),
                List.of(List.of(BoardViews.Cell.link("Amazon sample", "#sg-board"), BoardViews.Cell.number("1.284", "#sg-board"),
                        BoardViews.Cell.chip("warning", messages.get("dash.accuracy.state.review")))), messages.get("dash.empty.accounts"));
    }

    BoardViews.Table boardEmptyTable() {
        return new BoardViews.Table("sg-board-empty", messages.get("dash.by.brand"), boardTable().columns(), List.of(), messages.get("dash.empty.brands"));
    }
}
