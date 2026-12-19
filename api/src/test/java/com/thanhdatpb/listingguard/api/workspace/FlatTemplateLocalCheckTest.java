package com.thanhdatpb.listingguard.api.workspace;

import com.thanhdatpb.listingguard.api.localcheck.LocalCheck;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Mapping;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Template;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.TemplateColumn;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.TemplateKind;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.Marketplace;
import com.thanhdatpb.listingguard.workspace.sheets.HeaderGuess;
import com.thanhdatpb.listingguard.workspace.sheets.SheetGrid;
import com.thanhdatpb.listingguard.workspace.sheets.SheetLimits;
import com.thanhdatpb.listingguard.workspace.sheets.SheetReader;
import com.thanhdatpb.listingguard.workspace.sheets.TemplateRequirements;
import com.thanhdatpb.listingguard.workspace.sheets.WorkbookInfo;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/** Manual, local-only check of a real flat template. See {@link LocalCheck} for what may be printed. */
class FlatTemplateLocalCheckTest {

    @Test
    void inspectRealFlatTemplate() {
        LocalCheck.run("LISTING_GUARD_CHECK_FLAT_TEMPLATE", FlatTemplateLocalCheckTest::inspect);
    }

    private static void inspect(byte[] bytes) {
        SheetLimits limits = LocalCheck.limits();
        WorkbookInfo info = SheetReader.inspect(bytes, limits);
        String sheet = info.sheets().stream().map(WorkbookInfo.SheetInfo::name).filter("Template"::equalsIgnoreCase).findFirst().orElse(null);
        if (sheet == null) {
            System.out.printf("sheets=%d; no sheet named Template%n", info.sheets().size());
            return;
        }
        SheetGrid grid = SheetReader.read(bytes, sheet, limits);
        HeaderGuess guess = HeaderGuess.of(grid);
        if (!guess.confident()) {
            System.out.printf("sheets=%d; no row of field names was found in Template%n", info.sheets().size());
            return;
        }
        List<String> names = grid.row(guess.fieldRow());
        int width = TemplateService.trimmedWidth(names);
        List<TemplateColumn> columns = WorkspaceTemplates.columnsOf(names, width);
        StandardTargets targets = StandardTargets.load();
        Map<String, String> mapping = new LinkedHashMap<>();
        columns.forEach(c -> targets.guess(Marketplace.AMAZON, c.header()).ifPresent(t -> mapping.put(c.key(), t.key())));
        List<List<String>> headerRows = new ArrayList<>();
        for (int r = 1; r < guess.firstDataRow(); r++) {
            headerRows.add(grid.row(r));
        }
        Template template = new Template(null, null, null, TemplateKind.AMAZON_BULK, 1, info.format().name(), "local-check", null, sheet,
                guess.fieldRow(), guess.firstDataRow(), headerRows, columns, new Mapping(mapping, Map.of(), Map.of()),
                WorkspaceTemplates.headerHash(columns), true, null);
        TemplateRequirements.Report report = TemplateRequirements.read(bytes, sheet, headerRows, guess.fieldRow(), guess.firstDataRow(), width,
                TemplateRequirements.Config.defaults(), limits);

        System.out.printf("layout=%s fieldRow=%d firstDataRow=%d columns=%d%n", info.format(), guess.fieldRow(), guess.firstDataRow(), columns.size());
        System.out.println("headers=" + LocalCheck.safe(columns.stream().map(TemplateColumn::header).toList()));
        columns.stream().filter(c -> mapping.containsKey(c.key()))
                .forEach(c -> System.out.println("role " + mapping.get(c.key()) + " <- " + LocalCheck.safe(c.header())));
        var coverage = report.coverage();
        System.out.printf("definitionSheet=%s definitionNames=%d withLevel=%d unknownLevel=%d unreadableLists=%d%n",
                coverage.definitionSheet() != null, coverage.definitionNames(), coverage.withLevel(), coverage.unknown(),
                coverage.unreadableLists().size());
        System.out.println("levelWords=" + report.requirements().stream()
                .collect(Collectors.groupingBy(r -> LocalCheck.safe(r.raw()), TreeMap::new, Collectors.counting())));

        String operation = WorkspaceExports.operationKey(template);
        if (operation == null) {
            System.out.println("operationColumn=missing candidates=" + LocalCheck.safe(columns.stream().map(TemplateColumn::header)
                    .filter(h -> h.toLowerCase(Locale.ROOT).matches(".*(update|action|operation|delete).*")).toList()));
        } else {
            TemplateColumn column = columns.stream().filter(c -> c.key().equals(operation)).findFirst().orElseThrow();
            var list = report.lists().get(column.index());
            List<String> values = list == null ? List.of() : list.values();
            System.out.println("operationColumn=" + LocalCheck.safe(column.header()) + " validValues=" + LocalCheck.safe(values));
            System.out.printf("partialUpdateValue=%s deleteValue=%s%n", values.stream().anyMatch(targets::isPartialUpdateValue),
                    values.stream().anyMatch(targets::isDeleteValue));
        }
        var always = ChangedCells.always(template, report, targets);
        System.out.println("writtenOnPartialUpdate=" + LocalCheck.safe(columns.stream().filter(c -> always.contains(c.key()))
                .map(TemplateColumn::header).toList()));
        var forDelete = report.requirements().stream().filter(r -> WorkspaceExports.requiredForDelete(r.raw()))
                .map(TemplateRequirements.Requirement::column).collect(Collectors.toSet());
        System.out.println("requiredForDelete=" + LocalCheck.safe(columns.stream().filter(c -> forDelete.contains(c.index()))
                .map(TemplateColumn::header).toList()));
    }
}
