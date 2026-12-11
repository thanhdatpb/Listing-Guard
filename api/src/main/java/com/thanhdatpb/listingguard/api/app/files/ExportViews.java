package com.thanhdatpb.listingguard.api.app.files;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import java.util.UUID;

/** What the screen "Xuất file" of {@code /app} sends and gets (ADR-059, ADR-094). Every word is already in the language of the request. */
public final class ExportViews {

    private ExportViews() {
    }

    @Schema(name = "ExportOption")
    public record Option(String code, String label, boolean disabled) {
    }

    @Schema(name = "ExportLogRow")
    public record LogRow(String when, String format, String template, int listings, int blocked, String by) {
    }

    /** The first step: the account and the filter. {@code log} is the last exports of {@code account}, empty without one. */
    @Schema(name = "ExportForm")
    public record Form(List<Option> accounts, String account, List<Option> statuses, String status, List<Option> owners,
                       int maxListings, boolean escapeShown, List<LogRow> log) {
    }

    /**
     * What to export: the {@code listings} of a selection, or, with none, what {@code status}, {@code owner} ("none" for no owner) and
     * {@code query} match in {@code account}. {@code confirm} is the number the preview showed; the export stops when it no longer holds.
     */
    @Schema(name = "ExportChoice")
    public record Choice(UUID account, List<UUID> listings, String status, String owner, String query, String kind, String medium,
                         String encoding, UUID templateId, Boolean withHeader, Boolean checkValues, Boolean escape, Integer confirm) {
    }

    @Schema(name = "ExportCount")
    public record Count(String label, int value) {
    }

    @Schema(name = "ExportGroup")
    public record Group(String template, String source, int listings, int held, int untrademarked, String values) {
    }

    @Schema(name = "ExportWarning")
    public record Warning(String template, String header, int listings, String examples) {
    }

    @Schema(name = "ExportHeld")
    public record Held(UUID id, String sku, String title, String status, String why, List<String> blocks) {
    }

    /** What would be exported. Nothing has been made or marked. */
    @Schema(name = "ExportPlan")
    public record Plan(UUID account, int exportable, boolean canExport, List<String> notices, List<String> problems, List<Count> counts,
                       List<Group> groups, List<Warning> warnings, List<Held> held, String kind, List<Option> kinds, String medium,
                       List<Option> media, List<String> mediumNotes, List<Option> versions, String templateId, String encoding,
                       List<Option> encodings, boolean withHeader, boolean checkValues, boolean escape) {
    }

    /** The text to paste into a spreadsheet. */
    @Schema(name = "ExportPaste")
    public record Paste(String text, List<String> notes) {
    }
}
