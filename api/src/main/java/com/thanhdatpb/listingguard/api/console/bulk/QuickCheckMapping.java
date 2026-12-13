package com.thanhdatpb.listingguard.api.console.bulk;

import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
import com.thanhdatpb.listingguard.api.console.editor.EditorMarketplace;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

/**
 * The column mapping step of the bulk check (ADR-029) for the quick check of the app: what every column of a table is, as a guess or as the account
 * remembers it, and the table read with the mapping the person confirmed. {@code ColumnMapping}, the targets and the table reader are the Console's and
 * stay in this package; this class is the one door through which the app reaches them, so the rules of mapping are not written twice.
 */
@Service
@ConditionalOnProperty(prefix = "listing-guard.console", name = "enabled", havingValue = "true")
public class QuickCheckMapping {

    private static final int SAMPLES = 3;
    private static final int SAMPLE_CHARS = 40;

    /** One column of the table: where it is, what it holds (a few cells) and the target chosen for it ({@code ""}: leave it out). */
    public record Column(int index, String letter, String label, List<String> samples, String target) {
    }

    /** What a column can be, and whether one column of this target may be cut into entries at a separator. */
    public record Target(String key, String label, boolean separable) {
    }

    public record Separator(String key, String label) {
    }

    /** The separator chosen for a list target. */
    public record Choice(String target, String label, String separator) {
    }

    public record Step(boolean header, int rows, List<Column> columns, List<Target> targets, List<Separator> separators, List<Choice> choices,
                       List<String> problems) {
        public Step {
            columns = List.copyOf(columns);
            targets = List.copyOf(targets);
            separators = List.copyOf(separators);
            choices = List.copyOf(choices);
            problems = List.copyOf(problems);
        }
    }

    /** The table read with a confirmed mapping, and why that mapping cannot be run (empty when it can). */
    public record Mapped(RowCheckService.Prepared prepared, List<String> problems) {
    }

    private final RowCheckService rows;
    private final BulkMappingStore store;
    private final ConsoleMessages messages;

    public QuickCheckMapping(RowCheckService rows, BulkMappingStore store, ConsoleMessages messages) {
        this.rows = rows;
        this.store = store;
        this.messages = messages;
    }

    /** The mapping step of {@code text}: the account's remembered mapping for the marketplace, else what each header names. */
    public Step step(String text, EditorMarketplace marketplace, UUID account) {
        BulkMappingStore.Stored stored = account == null ? null : store.find(account, marketplace.code()).orElse(null);
        RowCheckService.Prepared prepared = read(text, marketplace, stored);
        return view(prepared, marketplace, List.of());
    }

    /**
     * The table read with the mapping of {@code params} ({@code col.<i>} the target of column {@code i}, {@code sep.<key>} the separator of a list target).
     * An unknown target or separator is refused as a request nobody's form sends; a mapping that cannot be run is returned with its reasons and nothing is read.
     */
    public Mapped mapped(String text, EditorMarketplace marketplace, Map<String, String> params) {
        RowCheckService.Prepared prepared = read(text, marketplace, null);
        try {
            ColumnMapping mapping = ColumnMapping.fromParams(messages, marketplace, prepared.table().columns(), params);
            List<String> problems = mapping.problems(messages, marketplace, prepared.labels());
            return new Mapped(problems.isEmpty() ? rows.withMapping(prepared, mapping, marketplace) : prepared, problems);
        } catch (BulkTable.Refused e) {
            throw new RowCheckService.Refusal(e.status, "mapping");
        }
    }

    /** The step again, with the reasons a confirmed mapping was refused. */
    public Step again(RowCheckService.Prepared prepared, EditorMarketplace marketplace, List<String> problems) {
        return view(prepared, marketplace, problems);
    }

    private RowCheckService.Prepared read(String text, EditorMarketplace marketplace, BulkMappingStore.Stored stored) {
        try {
            return rows.prepare(text, marketplace, DelimitedText.detectDelimiter(text), BulkTable.HeaderMode.AUTO, Set.of(), stored);
        } catch (BulkTable.Refused e) {
            throw new RowCheckService.Refusal(e.status, e.status == 413 ? "size" : "invalid-table");
        }
    }

    private Step view(RowCheckService.Prepared prepared, EditorMarketplace marketplace, List<String> problems) {
        BulkTable.Prepared table = prepared.table();
        ColumnMapping mapping = prepared.mapping();
        List<Column> columns = new ArrayList<>();
        for (int i = 0; i < table.columns(); i++) {
            columns.add(new Column(i, BulkTable.letters(i), table.labels().get(i), samples(table, i), mapping.targetOf(i)));
        }
        List<Target> targets = new ArrayList<>();
        List<Choice> choices = new ArrayList<>();
        for (BulkTargets.Target target : BulkTargets.of(marketplace)) {
            targets.add(new Target(target.key(), target.label(messages), target.separable()));
            if (target.separable()) {
                choices.add(new Choice(target.key(), target.label(messages), mapping.separatorOf(target)));
            }
        }
        List<Separator> separators = BulkTargets.SEPARATORS.stream().map(item -> new Separator(item.key(), item.label(messages))).toList();
        long judgeable = table.rows().stream().filter(row -> !row.blank()).count();
        return new Step(table.header(), (int) judgeable, columns, targets, separators, choices, problems);
    }

    private static List<String> samples(BulkTable.Prepared table, int column) {
        List<String> samples = new ArrayList<>();
        for (DelimitedText.Row row : table.rows()) {
            if (samples.size() == SAMPLES) {
                break;
            }
            String cell = column < row.cells().size() ? row.cells().get(column).trim() : "";
            if (!cell.isEmpty()) {
                String line = BulkExport.oneLine(cell);
                samples.add(line.codePointCount(0, line.length()) <= SAMPLE_CHARS ? line
                        : line.substring(0, line.offsetByCodePoints(0, SAMPLE_CHARS)) + "…");
            }
        }
        return samples;
    }
}
