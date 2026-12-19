package com.thanhdatpb.listingguard.api.app.files;

import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
import com.thanhdatpb.listingguard.api.console.ConsoleMode;
import com.thanhdatpb.listingguard.api.workspace.ImportStages;
import com.thanhdatpb.listingguard.api.workspace.TrackingImportService;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.WorkspaceException;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceProperties;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTemplates;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ListingStatus;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.LiveStatus;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectAccess;
import com.thanhdatpb.listingguard.api.workspace.tracking.TrackingSheet;
import com.thanhdatpb.listingguard.api.workspace.tracking.TrackingSheet.Target;
import com.thanhdatpb.listingguard.api.workspace.tracking.TrackingStore;
import com.thanhdatpb.listingguard.workspace.sheets.SheetGrid;
import com.thanhdatpb.listingguard.workspace.sheets.SheetReader;
import com.thanhdatpb.listingguard.workspace.sheets.WorkbookInfo;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.stereotype.Service;

/** The steps of the import of a tracking sheet as view models; the rules are those of {@link TrackingImportService}. */
@Service
@ConditionalOnExpression("${listing-guard.console.enabled:false} && ${listing-guard.workspace.enabled:false}")
public class TrackingImportScreen {

    private static final int PREVIEW_COLUMNS = 20;
    private static final int PREVIEW_ROWS = 12;

    private final WorkspaceAccess access;
    private final ImportStages stages;
    private final TrackingImportService imports;
    private final TrackingStore store;
    private final ConsoleMessages messages;
    private final ConsoleMode consoleMode;
    private final WorkspaceProperties properties;

    TrackingImportScreen(WorkspaceAccess access, ImportStages stages, TrackingImportService imports, TrackingStore store,
                         ConsoleMessages messages, ConsoleMode consoleMode, WorkspaceProperties properties) {
        this.access = access;
        this.stages = stages;
        this.imports = imports;
        this.store = store;
        this.messages = messages;
        this.consoleMode = consoleMode;
        this.properties = properties;
    }

    public boolean allowed(Actor actor) {
        return consoleMode.mayImport(actor.role());
    }

    private UUID project(Actor actor, String requested) {
        Optional<ProjectAccess.Scope> scope = access.scope(actor, requested);
        return scope.map(ProjectAccess.Scope::selected).orElse(null);
    }

    public TrackingImportViews.Start start(Actor actor, String project) {
        var accounts = imports.accounts(actor, project(actor, project)).stream()
                .map(a -> new ImportViews.Option(a.id().toString(), a.name())).toList();
        return new TrackingImportViews.Start(accounts, properties.importMaxRows(),
                (properties.importMaxBytes().toBytes() + (1L << 20) - 1) >> 20);
    }

    /** The tracking fields of the set a listing is in; empty for a listing the person may not see. Reading needs no right to import. */
    public Optional<TrackingImportViews.Rows> rows(Actor actor, UUID listingId) {
        return access.listing(actor, listingId).map(listing -> new TrackingImportViews.Rows(store
                .family(actor.clientId(), listing.accountId(), listing.parentSku() == null ? listing.sku() : listing.parentSku()).stream()
                .map(row -> new TrackingImportViews.Row(row.listingId().toString(), row.sku(), row.fields().designRef(), row.fields().note(),
                        row.fields().postedOn() == null ? null : row.fields().postedOn().toString()))
                .toList()));
    }

    public ImportViews.Stage upload(Actor actor, String fileName, byte[] bytes) {
        if (bytes == null || bytes.length == 0) {
            throw new WorkspaceException("file.required");
        }
        SheetReader.inspect(bytes, properties.limits(false));
        return new ImportViews.Stage(stages.put(actor.clientId(), actor.accountId(), fileName, bytes));
    }

    public TrackingImportViews.Sheet sheet(Actor actor, TrackingImportViews.Choice choice) {
        ImportStages.Stage stage = stage(actor, choice);
        WorkbookInfo info = SheetReader.inspect(stage.bytes(), properties.limits(false));
        // without a choice: the first sheet whose headers name a SKU, else the first sheet
        WorkbookInfo.SheetInfo chosen = info.sheets().stream().filter(s -> s.name().equals(choice.sheet())).findFirst()
                .orElseGet(() -> info.sheets().stream().filter(s -> s.preview().row(TrackingSheet.headerRow(s.preview().rows())).stream()
                        .anyMatch(cell -> TrackingSheet.suggest(cell).filter(t -> t == Target.SKU).isPresent())).findFirst()
                        .orElse(info.sheets().get(0)));
        boolean given = choice.headerRow() != null && chosen.name().equals(choice.sheet());
        int headerRow = given ? choice.headerRow() : TrackingSheet.headerRow(chosen.preview().rows());
        if (headerRow < 1) {
            throw new WorkspaceException("params.invalid");
        }
        // the preview of the workbook holds its first rows only; a header further down needs the whole sheet
        SheetGrid grid = headerRow + 3 < SheetReader.PREVIEW_ROWS ? chosen.preview() : grid(stage, chosen.name());
        List<ImportViews.PreviewRow> preview = new ArrayList<>();
        for (int r = 1; r <= Math.min(Math.max(PREVIEW_ROWS, headerRow + 3), grid.rowCount()); r++) {
            List<String> cells = grid.row(r);
            preview.add(new ImportViews.PreviewRow(r, cells.subList(0, Math.min(cells.size(), PREVIEW_COLUMNS))));
        }
        Map<String, String> kept = store.maps(actor.clientId(), project(actor, choice.project())).columns();
        List<String> header = grid.row(headerRow);
        List<TrackingImportViews.Column> columns = new ArrayList<>();
        Set<String> claimed = new HashSet<>();
        for (int i = 0; i < header.size(); i++) {
            String name = header.get(i).strip();
            if (name.isEmpty()) {
                continue;
            }
            String saved = kept.get(TrackingSheet.key(name));
            String target = saved != null ? saved : TrackingSheet.suggest(name).map(Enum::name).orElse("");
            String origin = saved != null ? "remembered" : target.isEmpty() ? "none" : "guessed";
            if (!target.isEmpty() && !claimed.add(target)) {
                target = "";
                origin = "none";
            }
            columns.add(new TrackingImportViews.Column(i, WorkspaceTemplates.letters(i), name, target,
                    messages.get("workspace.origin." + origin)));
        }
        List<ImportViews.Option> targets = new ArrayList<>();
        targets.add(new ImportViews.Option("", messages.get("tracking.target.skip")));
        for (Target target : Target.values()) {
            targets.add(new ImportViews.Option(target.name(), messages.get("tracking.target." + lower(target.name()))));
        }
        return new TrackingImportViews.Sheet(stage.fileName(), info.sheets().stream().map(WorkbookInfo.SheetInfo::name).toList(),
                chosen.name(), headerRow, preview, columns, targets);
    }

    public TrackingImportViews.Values values(Actor actor, TrackingImportViews.Choice choice) {
        ImportStages.Stage stage = stage(actor, choice);
        var params = params(actor, choice);
        SheetGrid grid = grid(stage, choice.sheet());
        TrackingStore.Maps kept = store.maps(actor.clientId(), params.projectId());
        List<TrackingImportViews.ValueColumn> columns = new ArrayList<>();
        params.columns().forEach((index, target) -> {
            if (target != Target.STATUS && target != Target.LIVE_STATE) {
                return;
            }
            boolean status = target == Target.STATUS;
            Map<String, String> options = new LinkedHashMap<>();
            if (status) {
                ListingStatus.classic().forEach(s -> options.put(s.name(), messages.get("workspace.status." + lower(s.name()))));
            } else {
                for (LiveStatus s : LiveStatus.values()) {
                    options.put(s.name(), messages.get("workspace.marketplace.state." + lower(s.name())));
                }
            }
            Map<String, String> found = imports.distinct(grid, params.headerRow(), index);
            Map<String, String> saved = status ? kept.statuses() : kept.lives();
            List<TrackingImportViews.Value> values = found.entrySet().stream().limit(TrackingImportService.DISTINCT_VALUES)
                    .map(e -> new TrackingImportViews.Value(e.getKey(), e.getValue(),
                            saved.containsKey(e.getKey()) ? saved.get(e.getKey()) : same(options, e.getKey())))
                    .toList();
            List<ImportViews.Option> offered = new ArrayList<>();
            offered.add(new ImportViews.Option("", messages.get("tracking.value.skip")));
            options.forEach((code, label) -> offered.add(new ImportViews.Option(code, label)));
            columns.add(new TrackingImportViews.ValueColumn(target.name(), messages.get("tracking.target." + lower(target.name())),
                    values, offered, found.size() - values.size()));
        });
        return new TrackingImportViews.Values(columns);
    }

    /** A word of the sheet that is the word of an option is suggested as it; anything else starts as "skip". */
    private static String same(Map<String, String> options, String value) {
        return options.entrySet().stream()
                .filter(o -> TrackingImportService.valueKey(o.getKey()).equals(value) || TrackingImportService.valueKey(o.getValue()).equals(value))
                .map(Map.Entry::getKey).findFirst().orElse("");
    }

    public TrackingImportViews.Plan plan(Actor actor, TrackingImportViews.Choice choice) {
        ImportStages.Stage stage = stage(actor, choice);
        var params = params(actor, choice);
        SheetGrid grid = grid(stage, choice.sheet());
        var plan = imports.plan(actor, params, grid, SheetReader.merges(stage.bytes(), choice.sheet(), properties.limits(false)));
        return view(plan, grid, params);
    }

    public TrackingImportViews.Done commit(Actor actor, TrackingImportViews.Choice choice) {
        ImportStages.Stage stage = stage(actor, choice);
        var params = params(actor, choice);
        SheetGrid grid = grid(stage, choice.sheet());
        Map<String, String> columnMap = new LinkedHashMap<>();
        List<String> header = grid.row(params.headerRow());
        for (int i = 0; i < header.size(); i++) {
            String key = TrackingSheet.key(header.get(i));
            if (!key.isEmpty()) {
                Target target = params.columns().get(i);
                columnMap.put(key, target == null ? "" : target.name());
            }
        }
        var done = imports.commit(actor, params, grid, SheetReader.merges(stage.bytes(), choice.sheet(), properties.limits(false)), columnMap);
        stages.delete(actor.clientId(), stage.id());
        return new TrackingImportViews.Done(messages.get("tracking.done", done.created(), done.updated(), done.unchanged(), done.skipped()),
                view(done, grid, params));
    }

    public void cancel(Actor actor, UUID stage) {
        stages.get(actor.clientId(), actor.accountId(), stage).ifPresent(found -> stages.delete(actor.clientId(), found.id()));
    }

    private TrackingImportViews.Plan view(TrackingImportService.Plan plan, SheetGrid grid, TrackingImportService.Params params) {
        List<String> ignored = new ArrayList<>();
        List<String> header = grid.row(params.headerRow());
        for (int i = 0; i < header.size(); i++) {
            if (!header.get(i).isBlank() && !params.columns().containsKey(i)) {
                ignored.add(header.get(i).strip());
            }
        }
        return new TrackingImportViews.Plan(plan.rows(), plan.created(), plan.updated(), plan.unchanged(), plan.skipped(),
                plan.problems().stream().map(p -> new TrackingImportViews.Problem(p.line(), p.sku(),
                        messages.get("tracking.problem." + p.code()), p.skipped())).toList(),
                plan.moreProblems(), plan.unknownOwners(), ignored);
    }

    private ImportStages.Stage stage(Actor actor, TrackingImportViews.Choice choice) {
        return Optional.ofNullable(choice.stage()).flatMap(id -> stages.get(actor.clientId(), actor.accountId(), id))
                .orElseThrow(() -> new WorkspaceException("stage.expired"));
    }

    private SheetGrid grid(ImportStages.Stage stage, String sheet) {
        return SheetReader.read(stage.bytes(), sheet == null ? "" : sheet, properties.limits(false));
    }

    private TrackingImportService.Params params(Actor actor, TrackingImportViews.Choice choice) {
        Map<Integer, Target> columns = new LinkedHashMap<>();
        if (choice.columns() != null) {
            choice.columns().forEach((index, target) -> {
                if (index != null && index >= 0 && target != null && !target.isBlank()) {
                    columns.put(index, WorkspaceTypes.parse(Target.class, target)
                            .orElseThrow(() -> new WorkspaceException("mapping.target.unknown")));
                }
            });
        }
        return new TrackingImportService.Params(project(actor, choice.project()), choice.account(),
                choice.headerRow() == null ? 0 : choice.headerRow(), columns, clean(choice.statuses()), clean(choice.lives()),
                choice.updateContent());
    }

    private static Map<String, String> clean(Map<String, String> map) {
        Map<String, String> found = new LinkedHashMap<>();
        if (map != null) {
            map.forEach((key, value) -> {
                if (key != null) {
                    found.put(key, value == null ? "" : value);
                }
            });
        }
        return found;
    }

    private static String lower(String name) {
        return name.toLowerCase(Locale.ROOT);
    }
}
