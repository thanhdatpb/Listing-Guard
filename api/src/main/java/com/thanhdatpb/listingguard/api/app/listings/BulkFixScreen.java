package com.thanhdatpb.listingguard.api.app.listings;

import com.thanhdatpb.listingguard.api.app.AppNavEnabled;
import com.thanhdatpb.listingguard.api.app.Viewer;
import com.thanhdatpb.listingguard.api.app.listings.BulkFixView.Apply;
import com.thanhdatpb.listingguard.api.app.listings.BulkFixView.Applied;
import com.thanhdatpb.listingguard.api.app.listings.BulkFixView.Cell;
import com.thanhdatpb.listingguard.api.app.listings.BulkFixView.Choice;
import com.thanhdatpb.listingguard.api.app.listings.BulkFixView.Export;
import com.thanhdatpb.listingguard.api.app.listings.BulkFixView.Figure;
import com.thanhdatpb.listingguard.api.app.listings.BulkFixView.Form;
import com.thanhdatpb.listingguard.api.app.listings.BulkFixView.Impact;
import com.thanhdatpb.listingguard.api.app.listings.BulkFixView.NewLine;
import com.thanhdatpb.listingguard.api.app.listings.BulkFixView.PreviewBody;
import com.thanhdatpb.listingguard.api.app.listings.BulkFixView.Progress;
import com.thanhdatpb.listingguard.api.app.listings.BulkFixView.Row;
import com.thanhdatpb.listingguard.api.app.listings.BulkFixView.Run;
import com.thanhdatpb.listingguard.api.app.listings.BulkFixView.RunLine;
import com.thanhdatpb.listingguard.api.app.listings.BulkFixView.RunRow;
import com.thanhdatpb.listingguard.api.app.listings.BulkFixView.Runs;
import com.thanhdatpb.listingguard.api.app.listings.BulkFixView.Sample;
import com.thanhdatpb.listingguard.api.app.listings.BulkFixView.SelectBody;
import com.thanhdatpb.listingguard.api.app.listings.BulkFixView.SetRows;
import com.thanhdatpb.listingguard.api.app.listings.BulkFixView.Skipped;
import com.thanhdatpb.listingguard.api.app.listings.BulkFixView.StatusLine;
import com.thanhdatpb.listingguard.api.app.listings.BulkFixView.Values;
import com.thanhdatpb.listingguard.api.console.ConsoleAccountRoles;
import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
import com.thanhdatpb.listingguard.api.console.workspace.ConsoleBulkFixController;
import com.thanhdatpb.listingguard.api.console.workspace.QueueViews;
import com.thanhdatpb.listingguard.api.workspace.CellLocator;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceListings;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Template;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTemplates;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueModels.Exposure;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueModels.Group;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueModels.Unit;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueStore;
import java.util.EnumMap;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.WorkspaceException;
import com.thanhdatpb.listingguard.api.workspace.bulk.BulkModels;
import com.thanhdatpb.listingguard.api.workspace.bulk.BulkModels.Operation;
import com.thanhdatpb.listingguard.api.workspace.bulk.BulkModels.PlanRow;
import com.thanhdatpb.listingguard.api.workspace.bulk.BulkRunStore;
import com.thanhdatpb.listingguard.api.workspace.bulk.BulkService;
import com.thanhdatpb.listingguard.api.workspace.bulk.PreviewJobs;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueEnabled;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueModels.Kind;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueProperties;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueService;
import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/**
 * The bulk fix of ADR-073 §6 in the app (ADR-094, step 7h): the three steps and the page of the runs. Every rule is the Console's, which this replaces: the group or
 * the selection, the operation, the preview of each cell with the test of the new text, the rows a person takes out, the apply that writes through the same
 * service as the editor, the export of what changed and the undo of a whole run. {@link ConsoleBulkFixController} still holds the assembly of those views until the
 * Console is gone (step 8); this service gives them the outcome-in-the-body shape of {@code /app-api}. A group or a preview a person may not see is a 404, a fix
 * they may not make a 403; what they can act on (a preview still at work, a refusal) is an answer.
 */
@Service
@org.springframework.boot.autoconfigure.condition.ConditionalOnExpression(AppNavEnabled.EXPRESSION + " && " + QueueEnabled.EXPRESSION)
public class BulkFixScreen {

    private static final int SELECTION_MAX = 5_000;

    private final WorkspaceAccess access;
    private final QueueService queue;
    private final QueueProperties properties;
    private final PreviewJobs jobs;
    private final BulkService bulk;
    private final BulkRunStore runStore;
    private final ConsoleBulkFixController console;
    private final QueueViews views;
    private final ConsoleAccountRoles roles;
    private final ConsoleMessages messages;
    private final Clock clock;
    private final WorkspaceTemplates templates;
    private final CellLocator cells;
    private final WorkspaceListings listings;

    BulkFixScreen(WorkspaceAccess access, QueueService queue, QueueProperties properties, PreviewJobs jobs, BulkService bulk, BulkRunStore runStore,
                  ConsoleBulkFixController console, QueueViews views, ConsoleAccountRoles roles, ConsoleMessages messages, Clock clock,
                  WorkspaceTemplates templates, CellLocator cells, WorkspaceListings listings) {
        this.access = access;
        this.queue = queue;
        this.properties = properties;
        this.jobs = jobs;
        this.bulk = bulk;
        this.runStore = runStore;
        this.console = console;
        this.views = views;
        this.roles = roles;
        this.messages = messages;
        this.clock = clock;
        this.templates = templates;
        this.cells = cells;
        this.listings = listings;
    }

    private static ResponseStatusException notFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND);
    }

    private static UUID uuid(String text) {
        try {
            return text == null || text.isBlank() ? null : UUID.fromString(text.strip());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static List<UUID> uuids(List<String> values) {
        return values == null ? List.of() : values.stream().map(BulkFixScreen::uuid).filter(Objects::nonNull).distinct().toList();
    }

    /** The address of a page of the Console is that of the page of the app. */
    private static String app(String href) {
        if (href == null) {
            return null;
        }
        return href.replace("/console/workspace/families/export", "/app/export/sets").replace("/console/workspace/families/", "/app/listings/");
    }

    private static String text(String value) {
        return value == null ? "" : value;
    }

    private UUID project(Actor actor, String text) {
        UUID id = uuid(text);
        if (id == null || !access.projects().canView(actor, id)) {
            throw notFound();
        }
        return id;
    }

    // ------------------------------------------------------------------ what a group would touch

    /** The impact of the listings of a group before any operation is chosen: what is touched, what an edit would mean for the review and the exports. */
    public Optional<BulkFixView.GroupImpact> impact(Viewer viewer, String projectText, String kindText, String key, String scope) {
        Actor actor = viewer.actor();
        UUID project = project(actor, projectText);
        Kind kind = Kind.parse(kindText);
        if (kind == null) {
            throw notFound();
        }
        boolean own = "mine".equals(scope);
        Group group = queue.group(actor, project, kind, text(key), own).orElse(null);
        if (group == null) {
            return Optional.empty();
        }
        Map<UUID, Unit> units = new LinkedHashMap<>();
        group.units().forEach(unit -> units.putIfAbsent(unit.rootId(), unit));
        Map<Exposure, Integer> sets = new EnumMap<>(Exposure.class);
        Map<Exposure, Integer> rows = new EnumMap<>(Exposure.class);
        boolean review = queue.reviewRequired(actor, project);
        int back = 0;
        int approve = 0;
        for (Unit unit : units.values()) {
            Exposure exposure = Exposure.of(unit.status());
            sets.merge(exposure, 1, Integer::sum);
            rows.merge(exposure, unit.rows(), Integer::sum);
            if (unit.status() != null) {
                switch (unit.status()) {
                    case IN_REVIEW -> back += review ? 1 : 0;
                    case READY_TO_EXPORT -> back += review ? 0 : 1;
                    case APPROVED, EXPORTED, LIVE -> approve += review ? 1 : 0;
                    default -> {
                    }
                }
            }
        }
        Map<UUID, Set<String>> fields = new LinkedHashMap<>();
        queue.targets(actor, project, kind, text(key), own).forEach(hit -> fields.computeIfAbsent(hit.listingId(), id -> new LinkedHashSet<>()).add(hit.field()));
        List<UUID> sampleIds = fields.keySet().stream().limit(properties.sampleRows()).toList();
        Map<UUID, Listing> found = access.listings(actor, sampleIds);
        Map<UUID, SellerAccount> accounts = new LinkedHashMap<>();
        access.accounts(actor).forEach(a -> accounts.put(a.id(), a));
        Map<UUID, Template> templateOf = new LinkedHashMap<>();
        List<Sample> sample = new ArrayList<>();
        for (UUID id : sampleIds) {
            Listing listing = found.get(id);
            SellerAccount account = listing == null ? null : accounts.get(listing.accountId());
            if (account == null) {
                continue;
            }
            Template template = templateOf.computeIfAbsent(listing.templateId(), t -> templates.find(actor.clientId(), t).orElse(null));
            List<Cell> shown = new ArrayList<>();
            for (String field : fields.get(id)) {
                if (field != null && template != null) {
                    cells.locate(account.marketplace(), template, listing.data(), field).forEach(cell -> shown.add(new Cell(cell.header(), cell.textIn(listing.data()), "")));
                }
            }
            sample.add(new Sample(listing.sku(), account.name(), "/app/listings/" + listing.id(), null, "note", shown.stream().distinct().toList()));
        }
        int exported = (int) listings.marks(actor.clientId(), fields.keySet()).values().stream().filter(mark -> mark.exportedHash() != null).count();
        List<Figure> figures = List.of(figure("sets", units.size(), "note"), figure("rows", fields.size(), "note"), figure("children", group.children(), "note"),
                figure("back", back, back > 0 ? "caution" : "note"), figure("approve", approve, approve > 0 ? "caution" : "note"),
                figure("export", exported, exported > 0 ? "caution" : "note"));
        List<String> notes = new ArrayList<>();
        notes.add(messages.get("queue.impact.note.scope"));
        if (back > 0) {
            notes.add(messages.get("impact.note.back", back));
        }
        if (approve > 0) {
            notes.add(messages.get("impact.note.approve", approve));
        }
        if (exported > 0) {
            notes.add(messages.get("impact.note.export", exported));
        }
        List<StatusLine> lines = views.statusLines(sets, rows).stream().map(s -> new StatusLine(s.label(), s.sets(), s.rows())).toList();
        String fix = kind.fixable() && queue.mayFix(actor, project, own)
                ? "/app/listings/bulk-fix?" + QueueViews.query(project, kind, text(key), own) : null;
        return Optional.of(new BulkFixView.GroupImpact(new Impact(messages.get("queue.impact.headline", group.children(), units.size()), figures, lines, notes, sample), fix));
    }

    private Figure figure(String code, long value, String severity) {
        QueueViews.Figure made = views.figure(code, value, severity);
        return new Figure(made.code(), made.label(), made.value(), made.severity());
    }

    // ------------------------------------------------------------------ step 1: choose

    private Form form(ConsoleBulkFixController.Form form, ConsoleBulkFixController.Values values, String problem) {
        return new Form(form.projectId(), form.projectName(), form.kind(), form.key(), form.scope(), form.account(), form.listings().stream().map(UUID::toString).toList(),
                form.count(), form.tooMany(), form.limit(), form.groupTitle(), form.accounts().stream().map(c -> new Choice(c.value(), c.label(), c.count())).toList(),
                form.columns(), form.fillColumns(), form.values(), form.suggestion(), new Values(values.operation(), values.find(), values.replacement(),
                        values.wholeWord(), values.ignoreCase(), values.where(), values.columns(), values.column(), values.value()), problem);
    }

    /** The first step for a group of the queue (the findings of a mark, a rule); a group the person may not see is a 404, one they may not fix a 403. */
    public Form group(Viewer viewer, String projectText, String kindText, String key, String scope, String accountText) {
        Actor actor = viewer.actor();
        UUID project = project(actor, projectText);
        Kind kind = Kind.parse(kindText);
        if (kind == null || !kind.fixable()) {
            throw notFound();
        }
        boolean own = "mine".equals(scope);
        if (!queue.mayFix(actor, project, own)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        ConsoleBulkFixController.Form found = console.groupForm(actor, project, kind, text(key), own, uuid(accountText));
        return form(found, console.defaults(found, kind, text(key), actor, project), null);
    }

    /** The first step for a selection of the list by family: the chosen sets, every member of each. */
    public Form selection(Viewer viewer, List<String> chosen) {
        Actor actor = viewer.actor();
        List<UUID> ids = uuids(chosen);
        if (ids.isEmpty()) {
            return new Form("", "", "", "", "all", "", List.of(), 0, false, properties.previewMaxListings(), "", List.of(), List.of(), List.of(), Map.of(), false,
                    new Values(Operation.REPLACE.name(), "", "", true, true, "columns", List.of(), "", ""), console.error(BulkModels.EMPTY));
        }
        try {
            ConsoleBulkFixController.Form found = console.selectionForm(actor, ids);
            return form(found, new ConsoleBulkFixController.Values(Operation.REPLACE.name(), "", "", true, true, "columns", List.of(), "", ""), null);
        } catch (WorkspaceException e) {
            if (WorkspaceException.UNKNOWN_LISTING.equals(e.code())) {
                throw notFound();
            }
            return new Form("", "", "", "", "all", "", List.of(), 0, false, properties.previewMaxListings(), "", List.of(), List.of(), List.of(), Map.of(), false,
                    new Values(Operation.REPLACE.name(), "", "", true, true, "columns", List.of(), "", ""), console.error(e.code()));
        }
    }

    // ------------------------------------------------------------------ step 2: preview

    /** Starts the preview; nothing is written. */
    public BulkFixView.Started preview(Viewer viewer, PreviewBody body) {
        if (body == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        Actor actor = viewer.actor();
        UUID project = project(actor, body.project());
        Kind kind = Kind.parse(body.kind());
        String key = text(body.key());
        boolean own = "mine".equals(body.scope());
        UUID account = uuid(body.account());
        if (kind != null && !queue.mayFix(actor, project, own)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        Operation operation = Operation.parse(text(body.operation()));
        List<String> columns = body.columns() == null ? List.of() : body.columns();
        List<BulkModels.Target> targets;
        if (kind != null) {
            if (!kind.fixable()) {
                throw notFound();
            }
            Map<UUID, Set<String>> fields = new LinkedHashMap<>();
            queue.targets(actor, project, kind, key, own).stream().filter(hit -> account == null || account.equals(hit.accountId()))
                    .forEach(hit -> fields.computeIfAbsent(hit.listingId(), id -> new LinkedHashSet<>()).add(Objects.toString(hit.field(), "")));
            targets = fields.entrySet().stream().map(e -> new BulkModels.Target(e.getKey(), e.getValue().stream().filter(f -> !f.isEmpty())
                    .collect(Collectors.toCollection(LinkedHashSet::new)))).toList();
        } else {
            ConsoleBulkFixController.Form found;
            try {
                found = console.selectionForm(actor, uuids(body.listings()));
            } catch (WorkspaceException e) {
                if (WorkspaceException.UNKNOWN_LISTING.equals(e.code())) {
                    throw notFound();
                }
                return new BulkFixView.Started("REJECTED", null, console.error(e.code()));
            }
            if (!project.toString().equals(found.projectId())) {
                throw notFound();
            }
            targets = found.listings().stream().map(id -> new BulkModels.Target(id, Set.of())).toList();
        }
        String[] parts = key.split(":", 3);
        boolean cells = !"columns".equals(body.where()) && kind != null;
        BulkModels.Spec spec = new BulkModels.Spec(operation, text(body.find()), operation == Operation.FILL ? text(body.value()) : text(body.replacement()),
                body.wholeWord(), body.ignoreCase(), cells ? List.of() : columns, operation == Operation.FILL ? body.fillColumn() : null,
                operation == Operation.SUGGESTION && parts.length == 3 ? parts[2] : null);
        try {
            PreviewJobs.Job job = jobs.start(actor, new BulkModels.Request(project, kind, kind == null ? null : key, targets, spec));
            return new BulkFixView.Started("STARTED", job.token().toString(), null);
        } catch (PreviewJobs.Busy busy) {
            return new BulkFixView.Started("BUSY", busy.token().toString(), console.error(BulkModels.BUSY));
        } catch (WorkspaceException e) {
            return new BulkFixView.Started("REJECTED", null, console.error(e.code()));
        }
    }

    private PreviewJobs.Job job(Actor actor, UUID token) {
        return token == null ? null : jobs.find(actor, token).orElse(null);
    }

    private Progress progress(PreviewJobs.Job job) {
        return new Progress(messages.get("bulk.progress", job.done(), job.total()), job.done(), Math.max(1, job.total()));
    }

    /** The preview, or how far it is, or why there is none. */
    public BulkFixView.Preview preview(Viewer viewer, UUID token, int page) {
        Actor actor = viewer.actor();
        PreviewJobs.Job job = job(actor, token);
        if (job == null) {
            return new BulkFixView.Preview("GONE", null, null, null, null, null, 0, 1, List.of(), null, null);
        }
        String applied = job.appliedRun() == null ? null : job.appliedRun().toString();
        if (job.state() == PreviewJobs.State.RUNNING) {
            return new BulkFixView.Preview("RUNNING", progress(job), null, applied, null, null, 0, 1, List.of(), null, null);
        }
        if (job.state() == PreviewJobs.State.FAILED) {
            return new BulkFixView.Preview("FAILED", null, console.error(job.error()), applied, null, null, 0, 1, List.of(), null, null);
        }
        BulkModels.Plan plan = job.plan();
        Set<UUID> excluded = job.excluded();
        int rowsPerPage = ConsoleBulkFixController.PAGE_ROWS;
        int pages = Math.max(1, (plan.rows().size() + rowsPerPage - 1) / rowsPerPage);
        int at = Math.max(0, Math.min(page, pages - 1));
        List<PlanRow> slice = plan.rows().subList(at * rowsPerPage, Math.min(plan.rows().size(), (at + 1) * rowsPerPage));
        Map<String, List<Row>> byUnit = new LinkedHashMap<>();
        Map<String, PlanRow> firstOfUnit = new LinkedHashMap<>();
        for (PlanRow row : slice) {
            firstOfUnit.putIfAbsent(row.unit(), row);
            byUnit.computeIfAbsent(row.unit(), k -> new ArrayList<>()).add(row(console.row(row, excluded)));
        }
        Set<String> unitsIn = plan.chosen(excluded).stream().map(PlanRow::unit).collect(Collectors.toSet());
        List<SetRows> sets = byUnit.entrySet().stream().map(e -> {
            PlanRow first = firstOfUnit.get(e.getKey());
            boolean selectable = plan.rows().stream().anyMatch(r -> r.unit().equals(e.getKey()) && r.changes());
            return new SetRows(e.getKey(), first.family(), first.accountName(), first.rootStatus() == null ? "—"
                    : messages.get("workspace.status." + first.rootStatus().name().toLowerCase(Locale.ROOT)), unitsIn.contains(e.getKey()), selectable, e.getValue());
        }).toList();
        BulkModels.Impact impact = BulkModels.Impact.of(plan, excluded, properties.sampleRows());
        Apply apply = new Apply(impact.rows(), impact.children(), impact.sets(),
                impact.rows() == 0 ? messages.get("bulk.apply.nothing") : messages.get("bulk.apply", impact.children(), impact.sets()),
                messages.get("bulk.apply.confirm", impact.rows(), impact.sets(), impact.setsBackToDraft(), impact.setsToApprove(), impact.rowsToExport()));
        return new BulkFixView.Preview("DONE", null, null, applied, console.operationText(plan.request().spec()),
                messages.get("bulk.pager.shown", slice.size(), plan.rows().size()), at, pages, sets, impact(console.impactView(plan, impact)), apply);
    }

    private static Row row(ConsoleBulkFixController.Row row) {
        return new Row(row.listingId().toString(), row.sku(), row.account(), row.parent(), row.result(), row.severity(), row.reason(), row.chosen(), row.selectable(),
                row.cells().stream().map(c -> new Cell(c.header(), c.before(), c.after())).toList(),
                row.fresh().stream().map(f -> new NewLine(f.severity(), f.level(), f.message())).toList(), app(row.href()));
    }

    private static Impact impact(QueueViews.ImpactView view) {
        return new Impact(view.headline(), view.figures().stream().map(f -> new Figure(f.code(), f.label(), f.value(), f.severity())).toList(),
                view.statuses().stream().map(s -> new StatusLine(s.label(), s.sets(), s.rows())).toList(), view.notes(),
                view.sample().stream().map(s -> new Sample(s.sku(), s.account(), app(s.href()), s.result(), s.severity(),
                        s.cells().stream().map(c -> new Cell(c.column(), c.before(), c.after())).toList())).toList());
    }

    /** Stops a preview that is at work, or forgets one that is made. */
    public void cancel(Viewer viewer, UUID token) {
        jobs.cancel(viewer.actor(), token);
    }

    /**
     * Keeps what a person chose: of the rows shown, those still checked, or a whole set taken out or put back. Empty for a preview that is not there (or not made).
     */
    public Optional<Boolean> select(Viewer viewer, UUID token, SelectBody body) {
        PreviewJobs.Job job = job(viewer.actor(), token);
        if (job == null || job.plan() == null || body == null) {
            return Optional.empty();
        }
        if (body.set() != null && body.include() != null) {
            job.plan().rows().stream().filter(r -> r.unit().equals(body.set()) && r.changes()).forEach(r -> {
                if (body.include()) {
                    job.excluded().remove(r.listingId());
                } else {
                    job.excluded().add(r.listingId());
                }
            });
        } else {
            Set<UUID> kept = new LinkedHashSet<>(uuids(body.keep()));
            for (UUID id : uuids(body.shown())) {
                if (kept.contains(id)) {
                    job.excluded().remove(id);
                } else {
                    job.excluded().add(id);
                }
            }
        }
        return Optional.of(Boolean.TRUE);
    }

    // ------------------------------------------------------------------ step 3: apply, the run, the undo

    public Applied apply(Viewer viewer, UUID token) {
        Actor actor = viewer.actor();
        PreviewJobs.Job job = job(actor, token);
        if (job == null) {
            return new Applied("GONE", console.error(BulkModels.GONE), null);
        }
        try {
            UUID run = bulk.apply(actor, job);
            BulkRunStore.Run done = bulk.run(actor, run);
            return new Applied("DONE", messages.get("bulk.applied.notice", done.rows(), done.sets(), done.skipped()), run.toString());
        } catch (WorkspaceException e) {
            if (BulkModels.APPLIED.equals(e.code()) && job.appliedRun() != null) {
                return new Applied("DONE", console.error(e.code()), job.appliedRun().toString());
            }
            if (WorkspaceException.UNKNOWN_LISTING.equals(e.code())) {
                throw notFound();
            }
            return new Applied("REJECTED", console.error(e.code()), null);
        }
    }

    /** The newest runs of the project asked for (else of every project the person sees). */
    public Runs runs(Viewer viewer, String requested) {
        Actor actor = viewer.actor();
        var picked = access.scope(actor, requested).orElseThrow(BulkFixScreen::notFound);
        Map<UUID, String> emails = roles.emails(actor.clientId());
        Map<UUID, String> projects = access.projects().visibleProjects(actor).stream()
                .collect(Collectors.toMap(p -> p.id(), p -> p.name(), (a, b) -> a));
        return new Runs(runStore.recent(actor.clientId(), picked.effective(), 50).stream().map(run -> new RunLine(run.id().toString(), views.date(run.createdAt()),
                run.createdBy() == null ? "—" : emails.getOrDefault(run.createdBy(), "—"), console.operationText(ConsoleBulkFixController.spec(run)), console.status(run),
                run.rows(), run.sets(), projects.getOrDefault(run.projectId(), "—"))).toList());
    }

    /** One run; empty for a run the person may not see. */
    public Optional<Run> run(Viewer viewer, UUID id, int page) {
        Actor actor = viewer.actor();
        BulkRunStore.Run run;
        try {
            run = bulk.run(actor, id);
        } catch (WorkspaceException e) {
            return Optional.empty();
        }
        List<BulkRunStore.Row> rows = runStore.rows(actor.clientId(), id);
        Map<UUID, String> emails = roles.emails(actor.clientId());
        int rowsPerPage = ConsoleBulkFixController.PAGE_ROWS;
        int pages = Math.max(1, (rows.size() + rowsPerPage - 1) / rowsPerPage);
        int at = Math.max(0, Math.min(page, pages - 1));
        List<RunRow> lines = rows.subList(at * rowsPerPage, Math.min(rows.size(), (at + 1) * rowsPerPage)).stream().map(console::runRow)
                .map(r -> new RunRow(r.sku(), r.account(), app(r.href()), r.outcome(), r.severity(), r.detail(), r.undo())).toList();
        List<Skipped> skipped = rows.stream().filter(r -> BulkRunStore.SKIPPED.equals(r.outcome()))
                .collect(Collectors.groupingBy(r -> messages.get("bulk.skip." + r.skipReason().toLowerCase(Locale.ROOT)), LinkedHashMap::new, Collectors.counting()))
                .entrySet().stream().map(e -> new Skipped(e.getKey(), e.getValue())).toList();
        ConsoleBulkFixController.Exports exports = console.exports(actor, run, rows);
        String undone = run.undone() ? messages.get("bulk.run.undone.line", run.undoneBy() == null ? "—" : emails.getOrDefault(run.undoneBy(), "—"),
                views.date(run.undoneAt()), run.restored(), rows.stream().filter(r -> r.undoOutcome() != null && !"RESTORED".equals(r.undoOutcome())).count()) : null;
        return Optional.of(new Run(run.id().toString(), console.operationText(ConsoleBulkFixController.spec(run)), console.projectName(actor, run.projectId()),
                run.createdBy() == null ? "—" : emails.getOrDefault(run.createdBy(), "—"), views.date(run.createdAt()), console.status(run), undone, run.rows(),
                run.sets(), run.clean(), run.withFindings(), Math.max(0, run.rows() - run.clean() - run.withFindings()), run.skipped(), skipped,
                exports.links().stream().map(l -> new Export(l.label(), app(l.href()))).toList(), exports.notes(), exports.auditPending(),
                bulk.undoable(run, clock.instant()) && bulk.mayUndo(actor, run), views.date(run.undoUntil()), messages.get("bulk.undo.confirm", run.rows()),
                messages.get("bulk.pager.shown", lines.size(), rows.size()), at, pages, lines));
    }

    /** Undoes a run; the answer is a notice, or the refusal. Empty for a run the person may not see. */
    public Optional<ListingPageView.Answer> undo(Viewer viewer, UUID id) {
        Actor actor = viewer.actor();
        try {
            BulkRunStore.Run done = bulk.undo(actor, id);
            return Optional.of(new ListingPageView.Answer("DONE", messages.get("bulk.undo.done", done.restored(), done.rows() - done.restored())));
        } catch (WorkspaceException e) {
            if (WorkspaceException.UNKNOWN_LISTING.equals(e.code())) {
                return Optional.empty();
            }
            if ("forbidden".equals(e.code())) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN);
            }
            return Optional.of(new ListingPageView.Answer("REJECTED", console.error(e.code())));
        }
    }
}
