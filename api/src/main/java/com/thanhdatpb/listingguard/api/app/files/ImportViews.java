package com.thanhdatpb.listingguard.api.app.files;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** What the screen "Nhập file" of {@code /app} sends and gets (ADR-059, ADR-094). Every word is already in the language of the request. */
public final class ImportViews {

    private ImportViews() {
    }

    @Schema(name = "ImportOption")
    public record Option(String code, String label) {
    }

    /** The first step: where the file goes. {@code canTemplate}: this person may keep a file as the template of an account;
     * {@code chooseOwner}: may name who is responsible for the new rows (else it is the person). */
    @Schema(name = "ImportStart")
    public record Start(List<Option> accounts, List<Option> kinds, List<Option> statuses, List<Option> owners, String me, int maxRows,
                        long maxMegabytes, boolean canTemplate, boolean chooseOwner) {
    }

    /** The choices of the steps, sent again with every step: the server keeps only the file. */
    @Schema(name = "ImportChoice")
    public record Choice(UUID stage, String mode, UUID account, String kind, UUID owner, String status, String sheet, Integer fieldRow,
                         Integer firstDataRow, Integer skuColumn, Map<Integer, String> columns, Map<String, String> separators,
                         List<Integer> overwriteLines, List<Integer> overwriteGroups) {
    }

    @Schema(name = "ImportStage")
    public record Stage(UUID stage) {
    }

    @Schema(name = "ImportPreviewRow")
    public record PreviewRow(int number, List<String> cells) {
    }

    @Schema(name = "ImportColumn")
    public record Column(int index, String label) {
    }

    /** The second step: the sheet, the row of field names and the column of the SKU, each with what the server guessed. */
    @Schema(name = "ImportSheet")
    public record Sheet(String fileName, List<String> sheets, String sheet, int fieldRow, int firstDataRow, boolean headerGuessed,
                        boolean guessConfident, boolean macro, List<String> letters, List<PreviewRow> preview, List<Column> columns,
                        int skuColumn) {
    }

    @Schema(name = "ImportMappingRow")
    public record MappingRow(int index, String letters, String header, String target, String origin) {
    }

    @Schema(name = "ImportSeparator")
    public record Separator(String target, String label, String chosen) {
    }

    /** The third step: what each column is. {@code readOnly}: the account's template decides and this person may not change it. */
    @Schema(name = "ImportMapping")
    public record Mapping(String kindLabel, List<MappingRow> rows, List<Option> targets, List<Separator> separators,
                          List<Option> separatorOptions, boolean readOnly, boolean hasTemplate) {
    }

    @Schema(name = "ImportIssue")
    public record Issue(int line, String sku, String text) {
    }

    /** A row of the file whose listing was changed in the workspace after its latest import (ADR-062 §8). */
    @Schema(name = "ImportEditedRow")
    public record Edited(int line, String sku, String change, String when, boolean overwrite, boolean parentOfOthers) {
    }

    /** The fourth step: what writing the file would do. Nothing has been written. */
    @Schema(name = "ImportPlan")
    public record Plan(String kindLabel, String templateAction, int rows, int created, int updated, int unchanged, int errors,
                       String blocking, boolean canWrite, List<Issue> issues, int moreIssues, List<Issue> warnings, int moreWarnings,
                       List<Edited> edited, List<String> notes) {
    }

    /** What was written; {@code warning} names rows that someone else changed meanwhile. */
    @Schema(name = "ImportDone")
    public record Done(String message, String warning) {
    }
}
