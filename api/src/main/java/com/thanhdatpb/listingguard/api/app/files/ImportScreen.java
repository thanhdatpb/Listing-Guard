package com.thanhdatpb.listingguard.api.app.files;

import com.thanhdatpb.listingguard.api.app.web.AppWebRoutes;
import com.thanhdatpb.listingguard.api.ruleset.ActiveRulesets;
import com.thanhdatpb.listingguard.api.console.ConsoleAccountRoles;
import com.thanhdatpb.listingguard.api.console.ConsoleDates;
import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
import com.thanhdatpb.listingguard.api.console.ConsoleMode;
import com.thanhdatpb.listingguard.api.console.workspace.ReviewConsole;
import com.thanhdatpb.listingguard.api.workspace.ImportModels;
import com.thanhdatpb.listingguard.api.workspace.ImportStages;
import com.thanhdatpb.listingguard.api.workspace.ListingImportService;
import com.thanhdatpb.listingguard.api.workspace.StandardTargets;
import com.thanhdatpb.listingguard.api.workspace.TemplateService;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccounts;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.WorkspaceException;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceProperties;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTemplates;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ListingStatus;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.TemplateKind;
import com.thanhdatpb.listingguard.api.workspace.profile.RuleCatalog;
import com.thanhdatpb.listingguard.api.workspace.profile.RuleLevel;
import com.thanhdatpb.listingguard.api.workspace.profile.RuleProfiles;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectAccess;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectPermissions.Operation;
import com.thanhdatpb.listingguard.ruleengine.config.RuleSettings;
import com.thanhdatpb.listingguard.ruleengine.etsy.RequiredFieldsRule;
import com.thanhdatpb.listingguard.workspace.sheets.HeaderGuess;
import com.thanhdatpb.listingguard.workspace.sheets.SheetFormat;
import com.thanhdatpb.listingguard.workspace.sheets.SheetGrid;
import com.thanhdatpb.listingguard.workspace.sheets.SheetReader;
import com.thanhdatpb.listingguard.workspace.sheets.WorkbookInfo;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Service;

/**
 * The steps of an import as view models (ADR-059): upload, sheet, columns, preview, write. The rules are the ones of the workspace services;
 * this class holds what was in the Console's import controller and decides nothing the services do not. A file waits in
 * {@code workspace_import_stage} for its owner only; a refusal is a {@link WorkspaceException} or a {@code SheetRejected}.
 */
@Service
@ConditionalOnExpression("${listing-guard.console.enabled:false} && ${listing-guard.workspace.enabled:false}")
public class ImportScreen {

    static final int PREVIEW_COLUMNS = 12;
    static final int PREVIEW_ROWS = 12;
    private static final int ISSUES_SHOWN = 200;
    private static final String TEMPLATE = "template";

    private final WorkspaceAccess access;
    private final WorkspaceAccounts accounts;
    private final ImportStages stages;
    private final ListingImportService imports;
    private final TemplateService templates;
    private final ConsoleAccountRoles roles;
    private final ConsoleMessages messages;
    private final WorkspaceProperties properties;
    private final StandardTargets targets;
    private final ConsoleMode consoleMode;
    private final ObjectProvider<ReviewConsole> review;
    private final Environment environment;
    private final ActiveRulesets rulesets;
    private final ObjectProvider<RuleProfiles> profiles;

    ImportScreen(WorkspaceAccess access, WorkspaceAccounts accounts, ImportStages stages, ListingImportService imports,
                 TemplateService templates, ConsoleAccountRoles roles, ConsoleMessages messages, WorkspaceProperties properties,
                 StandardTargets targets, ConsoleMode consoleMode, ObjectProvider<ReviewConsole> review,
                 Environment environment, ActiveRulesets rulesets, ObjectProvider<RuleProfiles> profiles) {
        this.access = access;
        this.accounts = accounts;
        this.stages = stages;
        this.imports = imports;
        this.templates = templates;
        this.roles = roles;
        this.messages = messages;
        this.properties = properties;
        this.targets = targets;
        this.consoleMode = consoleMode;
        this.review = review;
        this.environment = environment;
        this.rulesets = rulesets;
        this.profiles = profiles;
    }

    private static boolean template(String mode) {
        return TEMPLATE.equals(mode);
    }

    private boolean managesTemplates(Actor actor) {
        return access.projects() == null ? access.canManage(actor) : access.canManageSomewhere(actor);
    }

    /** Whether this person may take a step at all: a role that imports, and for a template a role that manages accounts. */
    public boolean allowed(Actor actor, String mode) {
        return consoleMode.mayImport(actor.role()) && (!template(mode) || managesTemplates(actor));
    }

    public ImportViews.Start start(Actor actor, String mode, String project) {
        Optional<ProjectAccess.Scope> scope = access.scope(actor, project);
        var sellerAccounts = access.accounts(actor).stream().filter(SellerAccount::enabled)
                .filter(a -> scope.isEmpty() || scope.get().effective().contains(a.projectId()))
                .filter(a -> scope.isEmpty() || access.can(actor, template(mode) ? Operation.MANAGE_ACCOUNTS : Operation.IMPORT, a.id(), null))
                .map(a -> new ImportViews.Option(a.id().toString(), a.name())).toList();
        List<ImportViews.Option> kinds = new ArrayList<>();
        for (TemplateKind kind : TemplateKind.values()) {
            if (!template(mode) || kind != TemplateKind.ETSY_FIELDS) {
                kinds.add(new ImportViews.Option(kind.name(), kindLabel(kind)));
            }
        }
        // ADR-072: a file never says a row was approved; in a reviewed project a new row is a draft, or what the marketplace already has
        ReviewConsole reviews = review.getIfAvailable();
        List<ListingStatus> offered = reviews != null && reviews.anyRequired(actor)
                ? List.of(ListingStatus.DRAFT, ListingStatus.EXPORTED, ListingStatus.LIVE) : ListingStatus.classic();
        var statuses = offered.stream().map(s -> new ImportViews.Option(s.name(), messages.get("workspace.status." + lower(s)))).toList();
        List<ImportViews.Option> owners = new ArrayList<>();
        owners.add(new ImportViews.Option("", messages.get("workspace.owner.none")));
        roles.emails(actor.clientId()).forEach((id, email) -> owners.add(new ImportViews.Option(id.toString(), email)));
        return new ImportViews.Start(sellerAccounts, kinds, statuses, owners, actor.accountId().toString(), properties.importMaxRows(),
                (properties.importMaxBytes().toBytes() + (1L << 20) - 1) >> 20, managesTemplates(actor), access.canManageSomewhere(actor));
    }

    /** Keeps the file for the next steps; it is read once here, so that a file nobody can read is refused at once. */
    public ImportViews.Stage upload(Actor actor, String mode, UUID account, String kind, String fileName, byte[] bytes) {
        if (account == null || access.account(actor, account).isEmpty()) {
            throw new WorkspaceException("account.unknown");
        }
        if (access.projects() != null && !access.can(actor, template(mode) ? Operation.MANAGE_ACCOUNTS : Operation.IMPORT, account, null)) {
            throw new WorkspaceException("forbidden");
        }
        if (WorkspaceTypes.parse(TemplateKind.class, kind).isEmpty()) {
            throw new WorkspaceException("params.invalid");
        }
        if (bytes == null || bytes.length == 0) {
            throw new WorkspaceException("file.required");
        }
        SheetReader.inspect(bytes, properties.limits(template(mode)));
        return new ImportViews.Stage(stages.put(actor.clientId(), actor.accountId(), fileName, bytes));
    }

    public ImportViews.Sheet sheet(Actor actor, ImportViews.Choice choice) {
        ImportStages.Stage stage = stage(actor, choice);
        SellerAccount account = access.account(actor, choice.account()).orElseThrow(() -> new WorkspaceException("account.unknown"));
        WorkbookInfo info = SheetReader.inspect(stage.bytes(), properties.limits(template(choice.mode())));
        WorkbookInfo.SheetInfo chosen = info.sheets().stream().filter(s -> s.name().equals(choice.sheet())).findFirst()
                .orElseGet(() -> guessSheet(info));
        String sheet = chosen.name();
        HeaderGuess guess = HeaderGuess.of(chosen.preview());
        boolean rowGiven = choice.fieldRow() != null && sheet.equals(choice.sheet());
        int fieldRow = rowGiven ? choice.fieldRow() : guess.fieldRow();
        int firstDataRow = !rowGiven ? guess.firstDataRow() : choice.firstDataRow() != null ? choice.firstDataRow() : fieldRow + 1;
        if (fieldRow < 1) {
            throw new WorkspaceException("params.invalid");
        }
        SheetGrid grid = fieldRow <= SheetReader.PREVIEW_ROWS ? chosen.preview()
                : SheetReader.read(stage.bytes(), sheet, properties.limits(template(choice.mode())));
        List<String> header = grid.row(fieldRow);
        List<ImportViews.Column> columns = new ArrayList<>();
        int skuGuess = -1;
        for (int i = 0; i < header.size(); i++) {
            String name = header.get(i);
            if (name == null || name.isBlank()) {
                continue;
            }
            columns.add(new ImportViews.Column(i, WorkspaceTemplates.letters(i) + " — " + name));
            if (skuGuess < 0 && targets.guess(account.marketplace(), name).filter(t -> t.kind() == StandardTargets.Kind.SKU).isPresent()) {
                skuGuess = i;
            }
        }
        List<ImportViews.PreviewRow> preview = new ArrayList<>();
        for (int r = 1; r <= Math.min(PREVIEW_ROWS, Math.max(grid.rowCount(), 1)); r++) {
            List<String> cells = grid.row(r);
            preview.add(new ImportViews.PreviewRow(r, cells.subList(0, Math.min(cells.size(), PREVIEW_COLUMNS)).stream()
                    .map(cell -> cell == null ? "" : cell).toList()));
        }
        int width = preview.stream().mapToInt(r -> r.cells().size()).max().orElse(0);
        return new ImportViews.Sheet(stage.fileName(), info.sheets().stream().map(WorkbookInfo.SheetInfo::name).toList(), sheet, fieldRow,
                firstDataRow, !rowGiven, guess.confident(), info.macroProject(),
                IntStream.range(0, width).mapToObj(WorkspaceTemplates::letters).toList(), preview, columns,
                choice.skuColumn() != null ? choice.skuColumn() : skuGuess);
    }

    /** The sheet that looks most like a flat file: the one whose first rows hold the most field-like cells; the first sheet otherwise. */
    private static WorkbookInfo.SheetInfo guessSheet(WorkbookInfo info) {
        WorkbookInfo.SheetInfo best = info.sheets().get(0);
        int bestWidth = -1;
        for (WorkbookInfo.SheetInfo sheet : info.sheets()) {
            HeaderGuess guess = HeaderGuess.of(sheet.preview());
            int width = guess.confident() ? sheet.preview().row(guess.fieldRow()).size() : 0;
            if (width > bestWidth) {
                best = sheet;
                bestWidth = width;
            }
        }
        return best;
    }

    public ImportViews.Mapping mapping(Actor actor, ImportViews.Choice choice) {
        ImportStages.Stage stage = stage(actor, choice);
        ImportModels.Params base = params(choice, false);
        ImportModels.MappingView view = imports.mappingView(actor, base.accountId(), base.kind(), grid(stage, base.sheet(), choice.mode()),
                base.fieldRow());
        int skuColumn = choice.skuColumn() == null ? -1 : choice.skuColumn();
        List<ImportViews.MappingRow> rows = new ArrayList<>();
        for (ImportModels.MappingColumn column : view.columns()) {
            String target = column.target();
            String origin = column.origin();
            if (skuColumn >= 0 && "sku".equals(target) && column.index() != skuColumn) {
                target = "";
                origin = "none";
            }
            if (column.index() == skuColumn) {
                target = "sku";
                origin = "none".equals(origin) ? "chosen" : origin;
            }
            rows.add(new ImportViews.MappingRow(column.index(), WorkspaceTemplates.letters(column.index()), column.header(),
                    target == null ? "" : target, messages.get("workspace.origin." + origin)));
        }
        boolean readOnly = !access.canManage(actor, base.accountId()) && base.kind() != TemplateKind.ETSY_FIELDS;
        if (readOnly && view.current() == null) {
            throw new WorkspaceException("template.admin_required");
        }
        List<ImportViews.Option> options = new ArrayList<>();
        options.add(new ImportViews.Option("", messages.get("workspace.target.skip")));
        templates.allowedTargets(base.kind()).stream().filter(key -> !key.isEmpty())
                .forEach(key -> options.add(new ImportViews.Option(key, messages.get("workspace.target." + key))));
        List<ImportViews.Separator> separators = new ArrayList<>();
        if (base.kind() == TemplateKind.AMAZON_BULK || base.kind() == TemplateKind.ETSY_FIELDS) {
            var marketplace = accounts.find(actor.clientId(), base.accountId()).orElseThrow(() -> new WorkspaceException("account.unknown"))
                    .marketplace();
            for (StandardTargets.Target target : targets.of(marketplace)) {
                if (target.kind() == StandardTargets.Kind.LIST) {
                    String chosen = choice.separators() == null ? null : choice.separators().get(target.key());
                    if (chosen == null && view.current() != null) {
                        chosen = view.current().mapping().separators().get(target.key());
                    }
                    if (chosen == null) {
                        chosen = target.defaultSeparator() == null ? "" : target.defaultSeparator();
                    }
                    separators.add(new ImportViews.Separator(target.key(), messages.get("workspace.target." + target.key()), chosen));
                }
            }
        }
        List<ImportViews.Option> separatorOptions = new ArrayList<>();
        separatorOptions.add(new ImportViews.Option("", messages.get("workspace.separator.none")));
        targets.separatorKeys().forEach(key -> separatorOptions.add(new ImportViews.Option(key, messages.get("workspace.separator." + key))));
        return new ImportViews.Mapping(kindLabel(base.kind()), rows, options, separators, separatorOptions, readOnly, view.current() != null);
    }

    public ImportViews.Plan plan(Actor actor, ImportViews.Choice choice) {
        ImportStages.Stage stage = stage(actor, choice);
        ImportModels.Params params = params(choice, true);
        ImportModels.Plan plan = imports.plan(actor, params, grid(stage, params.sheet(), choice.mode()));
        Set<String> parents = new HashSet<>();
        plan.edited().forEach(e -> {
            if (e.parentSku() != null) {
                parents.add(e.parentSku());
            }
        });
        var edited = plan.edited().stream().map(e -> new ImportViews.Edited(e.line(), e.sku(),
                messages.get("workspace.change." + lower(e.kind())), ConsoleDates.dateTime(messages, e.at()), e.overwrite(),
                parents.contains(e.sku()))).toList();
        // ADR-066: rows whose own brand differs from the brand of the account; a warning, the rows are still written
        var warnings = issues(plan.warnings());
        // ADR-137: first among the notes, so it is read before the button that writes
        List<String> notes = new ArrayList<>();
        missingRequired(actor, params, plan).ifPresent(notes::add);
        notes.addAll(notes(params.kind(), plan));
        return new ImportViews.Plan(kindLabel(params.kind()),
                messages.get("workspace.template.action." + lower(plan.templateAction())), plan.counts().rows(), plan.counts().created(),
                plan.counts().updated(), plan.counts().unchanged(), plan.counts().errors(),
                plan.blocking() == null ? null : messages.get("workspace.error." + plan.blocking()), plan.canWrite(), issues(plan.issues()),
                Math.max(0, plan.issues().size() - ISSUES_SHOWN), warnings, Math.max(0, plan.warningCount() - warnings.size()), edited,
                notes);
    }

    /**
     * The required fields that no column holds (ADR-137): every listing written without one is "Cần sửa ngay" for it, so the preview names them and says
     * how many listings that is, before anything is written. It never blocks. Only Etsy: its template has a fixed list of fields, all of them checked. An
     * Amazon field without a column is left out of the check (ADR-052).
     */
    private Optional<String> missingRequired(Actor actor, ImportModels.Params params, ImportModels.Plan plan) {
        if (params.kind() != TemplateKind.ETSY_FIELDS) {
            return Optional.empty();
        }
        long written = plan.counts().created() + plan.counts().updated()
                + plan.edited().stream().filter(ImportModels.EditedRow::overwrite).count();
        SellerAccount account = access.account(actor, params.accountId()).orElseThrow(() -> new WorkspaceException("account.unknown"));
        String marketplace = account.marketplace().name();
        RuleSettings required = rulesets.get(marketplace).config().rule(RequiredFieldsRule.ID);
        if (written == 0 || !required.enabled()) {
            return Optional.empty();
        }
        // the level the listing will carry: the ruleset's, unless the project's rule profile says another (ADR-067)
        RuleLevel level = RuleLevel.of(required.severity());
        RuleProfiles ruleProfiles = account.projectId() == null ? null : profiles.getIfAvailable();
        if (ruleProfiles != null) {
            level = ruleProfiles.viewForDisplay(actor.clientId(), account.projectId())
                    .level(RuleCatalog.LISTING_PACK, marketplace, RequiredFieldsRule.ID).orElse(level);
        }
        Set<String> mapped = new HashSet<>(params.targets().values());
        String names = required.stringListParam("fields").stream().filter(field -> !mapped.contains(field))
                .map(field -> messages.get("workspace.target." + field)).collect(Collectors.joining(", "));
        return level != RuleLevel.ERROR || names.isEmpty() ? Optional.empty()
                : Optional.of(messages.get("workspace.preview.required.missing", names, String.valueOf(written)));
    }

    /** What else the preview says: cells left out, personalizations without a listing, field names that changed since the template. */
    private List<String> notes(TemplateKind kind, ImportModels.Plan plan) {
        List<String> notes = new ArrayList<>();
        if (plan.ignoredCells() > 0) {
            notes.add(messages.get("workspace.preview.ignored", String.valueOf(plan.ignoredCells())));
        }
        if (kind == TemplateKind.AMAZON_CUSTOM && plan.customizationsUnlinked() > 0) {
            notes.add(messages.get("workspace.preview.unlinked", String.valueOf(plan.customizationsUnlinked())));
        }
        if (!plan.headerAdded().isEmpty() || !plan.headerRemoved().isEmpty()) {
            notes.add(messages.get("workspace.preview.headerdiff"));
            if (!plan.headerAdded().isEmpty()) {
                notes.add(messages.get("workspace.preview.headeradded", String.join(", ", plan.headerAdded())));
            }
            if (!plan.headerRemoved().isEmpty()) {
                notes.add(messages.get("workspace.preview.headerremoved", String.join(", ", plan.headerRemoved())));
            }
        }
        return notes;
    }

    private List<ImportViews.Issue> issues(List<ImportModels.RowIssue> found) {
        return found.stream().limit(ISSUES_SHOWN)
                .map(i -> new ImportViews.Issue(i.line(), i.sku(), messages.get("workspace.issue." + i.code()))).toList();
    }

    public ImportViews.Done commit(Actor actor, ImportViews.Choice choice) {
        ImportStages.Stage stage = stage(actor, choice);
        ImportModels.Params params = params(choice, true);
        SheetGrid grid = grid(stage, params.sheet(), choice.mode());
        SheetFormat format = SheetReader.detect(stage.bytes(), properties.limits(false));
        ImportModels.Result result = imports.commit(actor, params, grid,
                new TemplateService.SourceFile(format, stage.fileName(), stage.bytes()), stage.id());
        String done = messages.get("workspace.import.done", result.counts().created(), result.counts().updated(),
                result.counts().unchanged(), result.counts().errors())
                + (result.keptEdited() > 0 ? " " + messages.get("workspace.import.kept", result.keptEdited()) : "");
        return new ImportViews.Done(done,
                result.conflicts() > 0 ? messages.get("workspace.import.conflicts", result.conflicts()) : null);
    }

    public ImportViews.Done saveTemplate(Actor actor, ImportViews.Choice choice) {
        ImportStages.Stage stage = stage(actor, choice);
        ImportModels.Params params = params(choice, true);
        SheetGrid grid = grid(stage, params.sheet(), TEMPLATE);
        SheetFormat format = SheetReader.detect(stage.bytes(), properties.limits(true));
        TemplateService.Created created = templates.createFromFile(actor, params.accountId(), params.kind(), grid, params.fieldRow(),
                params.firstDataRow(), new TemplateService.SourceFile(format, stage.fileName(), stage.bytes()), params.targets(),
                params.separators());
        stages.delete(actor.clientId(), stage.id());
        return new ImportViews.Done(messages.get(created.created() ? "workspace.template.saved" : "workspace.template.unchanged",
                created.template().version()), null);
    }

    /** Throws the file of this person away; another person's id is left alone. */
    public void cancel(Actor actor, UUID stage) {
        stages.get(actor.clientId(), actor.accountId(), stage).ifPresent(found -> stages.delete(actor.clientId(), found.id()));
    }

    private ImportStages.Stage stage(Actor actor, ImportViews.Choice choice) {
        return Optional.ofNullable(choice.stage()).flatMap(id -> stages.get(actor.clientId(), actor.accountId(), id))
                .orElseThrow(() -> new WorkspaceException("stage.expired"));
    }

    private SheetGrid grid(ImportStages.Stage stage, String sheet, String mode) {
        return SheetReader.read(stage.bytes(), sheet, properties.limits(template(mode)));
    }

    /** The choices as the services take them; {@code full} adds what each column is, the separators and the rows to overwrite. */
    private static ImportModels.Params params(ImportViews.Choice choice, boolean full) {
        TemplateKind kind = WorkspaceTypes.parse(TemplateKind.class, choice.kind())
                .orElseThrow(() -> new WorkspaceException("params.invalid"));
        int fieldRow = choice.fieldRow() == null ? 0 : choice.fieldRow();
        if (choice.account() == null || fieldRow < 1) {
            throw new WorkspaceException("params.invalid");
        }
        Map<Integer, String> columns = new LinkedHashMap<>();
        Map<String, String> separators = new LinkedHashMap<>();
        if (full && choice.columns() != null) {
            choice.columns().forEach((index, target) -> {
                if (index != null && target != null && !target.isBlank()) {
                    columns.put(index, target.strip());
                }
            });
        }
        if (full && choice.separators() != null) {
            choice.separators().forEach((target, key) -> {
                if (target != null && key != null && !key.isBlank()) {
                    separators.put(target, key.strip());
                }
            });
        }
        return new ImportModels.Params(choice.account(), kind, choice.owner(),
                WorkspaceTypes.parse(ListingStatus.class, choice.status()).orElse(ListingStatus.DRAFT),
                choice.sheet() == null ? "" : choice.sheet(), fieldRow,
                choice.firstDataRow() == null ? fieldRow + 1 : choice.firstDataRow(), columns, separators,
                full ? lines(choice.overwriteLines()) : Set.of(), full ? lines(choice.overwriteGroups()) : Set.of());
    }

    private static Set<Integer> lines(List<Integer> lines) {
        Set<Integer> found = new HashSet<>();
        if (lines != null) {
            lines.stream().filter(Objects::nonNull).forEach(found::add);
        }
        return found;
    }

    private String kindLabel(TemplateKind kind) {
        return messages.get("workspace.kind." + lower(kind));
    }

    private static String lower(Enum<?> value) {
        return value.name().toLowerCase(Locale.ROOT);
    }
}
