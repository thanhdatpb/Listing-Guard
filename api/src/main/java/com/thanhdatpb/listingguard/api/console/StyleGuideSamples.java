package com.thanhdatpb.listingguard.api.console;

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
}
