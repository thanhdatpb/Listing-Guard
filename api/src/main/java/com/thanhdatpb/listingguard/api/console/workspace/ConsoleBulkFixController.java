package com.thanhdatpb.listingguard.api.console.workspace;

import com.thanhdatpb.listingguard.api.console.ConsoleAccountRoles;
import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
import com.thanhdatpb.listingguard.api.console.ConsoleUser;
import com.thanhdatpb.listingguard.api.workspace.CellLocator;
import com.thanhdatpb.listingguard.api.workspace.ListingStatusService;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceListings;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Template;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.WorkspaceException;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTemplates;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ListingStatus;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditModels.NewFinding;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditModels.StoredFinding;
import com.thanhdatpb.listingguard.api.workspace.bulk.BulkModels;
import com.thanhdatpb.listingguard.api.workspace.bulk.BulkModels.Operation;
import com.thanhdatpb.listingguard.api.workspace.bulk.BulkModels.PlanRow;
import com.thanhdatpb.listingguard.api.workspace.bulk.BulkModels.RowStatus;
import com.thanhdatpb.listingguard.api.workspace.bulk.BulkRunStore;
import com.thanhdatpb.listingguard.api.workspace.bulk.BulkService;
import com.thanhdatpb.listingguard.api.workspace.bulk.PreviewJobs;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.Project;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueEnabled;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueModels.Kind;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueProperties;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueService;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueStore;
import com.thanhdatpb.listingguard.api.workspace.requirements.RequirementModels;
import com.thanhdatpb.listingguard.api.workspace.requirements.TemplateFinding;
import com.thanhdatpb.listingguard.api.workspace.requirements.TemplateRequirementService;
import com.thanhdatpb.listingguard.api.workspace.review.ReviewStore;
import com.thanhdatpb.listingguard.api.workspace.review.ReviewTransitions;
import jakarta.servlet.http.HttpServletResponse;
import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.ui.Model;
import org.springframework.web.server.ResponseStatusException;

/**
 * The bulk fix in three steps (ADR-073 §6): choose the operation (from a group of the queue, or from a selection of the list by family), look at what it would do
 * to each cell and each set, with the test of the new text, and take rows or sets out; apply. Then the page of the run: what was written and what was left alone,
 * the export of what changed where the sets may go, and the undo of the whole run. Nothing is written before "apply"; every page is {@code no-store}.
 */
@Service
@QueueEnabled
public class ConsoleBulkFixController {

    public static final int PAGE_ROWS = 50;
    private static final int SELECTION_MAX = 5_000;
    /** The keys of why a row of a preview is left as it is; any other reason is the code of a refusal. */
    private static final String ROW_REASONS = "bulk.fix.reason.";
    private static final Set<String> RULE_KINDS = Set.of("listing-rules");

    public record Choice(String value, String label, int count) {
    }

    /** What the first step offers. */
    public record Form(String projectId, String projectName, String kind, String key, String scope, String account, List<UUID> listings, int count,
                       boolean tooMany, List<Choice> accounts, List<String> columns, List<String> fillColumns, Map<String, List<String>> values, boolean suggestion,
                       String groupTitle, int limit) {
    }

    /** What a person filled in, kept when the step is shown again. */
    public record Values(String operation, String find, String replacement, boolean wholeWord, boolean ignoreCase, String where, List<String> columns,
                         String column, String value) {
    }

    public record Cell(String header, String before, String after) {
    }

    public record NewLine(String severity, String level, String message) {
    }

    public record Row(UUID listingId, String sku, String account, boolean parent, String unit, String result, String severity, String reason, boolean chosen,
                      boolean selectable, List<Cell> cells, List<NewLine> fresh, String href) {
    }

    /** The rows of one set on a page of the preview. */
    public record SetRows(String unit, String family, String account, String status, boolean chosen, boolean selectable, List<Row> rows) {
    }

    public record RunRow(String sku, String account, String href, String outcome, String severity, String detail, String undo) {
    }

    public record ExportLink(String label, String href) {
    }

    private final WorkspaceAccess access;
    private final QueueService queue;
    private final QueueStore store;
    private final QueueViews views;
    private final QueueProperties properties;
    private final PreviewJobs jobs;
    private final BulkService bulk;
    private final BulkRunStore runStore;
    private final WorkspaceListings listings;
    private final WorkspaceTemplates templates;
    private final CellLocator cells;
    private final ReviewTransitions transitions;
    private final ReviewStore reviews;
    private final ListingStatusService gate;
    private final WorkspaceAuditViews auditViews;
    private final ObjectProvider<TemplateRequirementService> requirements;
    private final ConsoleAccountRoles roles;
    private final ConsoleMessages messages;
    private final Clock clock;

    public ConsoleBulkFixController(WorkspaceAccess access, QueueService queue, QueueStore store, QueueViews views, QueueProperties properties, PreviewJobs jobs,
                                 BulkService bulk, BulkRunStore runStore, WorkspaceListings listings, WorkspaceTemplates templates, CellLocator cells,
                                 ReviewTransitions transitions, ReviewStore reviews, ListingStatusService gate, WorkspaceAuditViews auditViews,
                                 ObjectProvider<TemplateRequirementService> requirements, ConsoleAccountRoles roles, ConsoleMessages messages, Clock clock) {
        this.access = access;
        this.queue = queue;
        this.store = store;
        this.views = views;
        this.properties = properties;
        this.jobs = jobs;
        this.bulk = bulk;
        this.runStore = runStore;
        this.listings = listings;
        this.templates = templates;
        this.cells = cells;
        this.transitions = transitions;
        this.reviews = reviews;
        this.gate = gate;
        this.auditViews = auditViews;
        this.requirements = requirements;
        this.roles = roles;
        this.messages = messages;
        this.clock = clock;
    }

    private Actor actor(ConsoleUser user) {
        return access.actor(user).orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN));
    }

    private static void noStore(HttpServletResponse response) {
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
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
        return values == null ? List.of() : values.stream().map(ConsoleBulkFixController::uuid).filter(Objects::nonNull).distinct().toList();
    }

    private UUID project(Actor actor, String text) {
        UUID id = uuid(text);
        if (id == null || !access.projects().canView(actor, id)) {
            throw notFound();
        }
        return id;
    }

    public String projectName(Actor actor, UUID projectId) {
        return access.projects().visibleProjects(actor).stream().filter(p -> p.id().equals(projectId)).map(Project::name).findFirst().orElse("");
    }

    public String error(String code) {
        return messages.getOrDefault("workspace.error." + code, code);
    }

    private List<Map<String, String>> steps() {
        return List.of(Map.of("label", messages.get("bulk.step.choose")), Map.of("label", messages.get("bulk.step.preview")),
                Map.of("label", messages.get("bulk.step.apply")));
    }

    public Values defaults(Form form, Kind kind, String key, Actor actor, UUID project) {
        String find = "";
        if (kind == Kind.MARK) {
            find = queue.group(actor, project, kind, key, false).map(group -> {
                var entry = group.lead().watchlistEntry() == null ? null
                        : store.watchEntries(actor.clientId(), List.of(group.lead().watchlistEntry())).get(group.lead().watchlistEntry());
                return entry != null ? entry.mark() : group.lead().mark();
            }).orElse("");
        }
        String operation = kind == Kind.MARK ? Operation.DELETE.name() : !form.fillColumns().isEmpty() ? Operation.FILL.name()
                : form.suggestion() ? Operation.SUGGESTION.name() : Operation.REPLACE.name();
        return new Values(operation, find == null ? "" : find, "", true, true, "cells", List.of(),
                form.fillColumns().isEmpty() ? "" : form.fillColumns().get(0), "");
    }

    public Form groupForm(Actor actor, UUID project, Kind kind, String key, boolean own, UUID account) {
        List<QueueStore.HitListing> hits = queue.targets(actor, project, kind, key, own);
        Map<UUID, UUID> accountOf = new LinkedHashMap<>();
        hits.forEach(hit -> accountOf.put(hit.listingId(), hit.accountId()));
        Map<UUID, String> accountNames = access.accounts(actor).stream().collect(Collectors.toMap(SellerAccount::id, SellerAccount::name, (a, b) -> a));
        Map<UUID, Long> perAccount = accountOf.values().stream().collect(Collectors.groupingBy(id -> id, LinkedHashMap::new, Collectors.counting()));
        List<Choice> accounts = perAccount.entrySet().stream().map(e -> new Choice(e.getKey().toString(), accountNames.getOrDefault(e.getKey(), "—"),
                e.getValue().intValue())).toList();
        List<UUID> ids = accountOf.entrySet().stream().filter(e -> account == null || account.equals(e.getValue())).map(Map.Entry::getKey).toList();
        boolean tooMany = ids.size() > properties.previewMaxListings();
        Set<UUID> chosen = new LinkedHashSet<>(ids);
        List<String> fill = new ArrayList<>();
        for (QueueStore.HitListing hit : hits) {
            if (chosen.contains(hit.listingId())) {
                TemplateFinding.decode(hit.message()).filter(t -> TemplateFinding.REQUIRED_MISSING.equals(t.rule())).map(TemplateFinding::column)
                        .filter(column -> !fill.contains(column)).ifPresent(fill::add);
            }
        }
        Columns columns = columns(actor, ids, fill);
        String[] parts = key.split(":", 3);
        boolean suggestion = (kind == Kind.ERROR || kind == Kind.WARNING) && parts.length == 3 && RULE_KINDS.contains(parts[0]);
        Map<UUID, QueueStore.WatchEntry> entries = Map.of();
        String title = queue.group(actor, project, kind, key, own).map(group -> views.title(group,
                group.lead().watchlistEntry() == null ? entries : store.watchEntries(actor.clientId(), List.of(group.lead().watchlistEntry())),
                Map.of(project, projectName(actor, project)))).orElse(messages.get("queue.empty.title"));
        return new Form(project.toString(), projectName(actor, project), kind.name(), key, own ? "mine" : "all", account == null ? "" : account.toString(),
                List.of(), ids.size(), tooMany, accounts, columns.editable(), fill, columns.values(), suggestion, title, properties.previewMaxListings());
    }

    /** The listings of the chosen sets of the list; every set must be of one project. */
    public Form selectionForm(Actor actor, List<UUID> ids) {
        if (ids.size() > SELECTION_MAX) {
            throw new WorkspaceException("bulk.too_many");
        }
        Map<UUID, Listing> chosen = access.listings(actor, ids);
        if (chosen.isEmpty()) {
            throw new WorkspaceException(WorkspaceException.UNKNOWN_LISTING);
        }
        Set<UUID> members = new LinkedHashSet<>();
        Set<String> done = new java.util.HashSet<>();
        for (Listing listing : chosen.values()) {
            String key = listing.accountId() + "|" + (listing.parentSku() != null ? listing.parentSku() : listing.sku());
            if (done.add(key)) {
                transitions.unitOf(listing).ifPresent(unit -> unit.members().forEach(member -> members.add(member.id())));
            }
        }
        Set<UUID> projects = chosen.values().stream().map(l -> access.projects().projectOfAccount(actor, l.accountId())).collect(Collectors.toSet());
        if (projects.size() != 1 || projects.contains(null)) {
            throw new WorkspaceException("bulk.one_project");
        }
        UUID project = projects.iterator().next();
        List<UUID> all = List.copyOf(members);
        if (all.size() > properties.previewMaxListings()) {
            throw new WorkspaceException("bulk.too_many");
        }
        Columns columns = columns(actor, all, List.of());
        return new Form(project.toString(), projectName(actor, project), "", "", "all", "", all, all.size(), false, List.of(), columns.editable(),
                columns.fillable(), columns.values(), false, messages.get("bulk.selection.title", all.size()), properties.previewMaxListings());
    }

    private record Columns(List<String> editable, List<String> fillable, Map<String, List<String>> values) {
    }

    /** The columns the listings of a run may write, those a required column may be filled in, and the valid values the templates list for them. */
    private Columns columns(Actor actor, List<UUID> ids, List<String> fill) {
        Map<UUID, Listing> sample = access.listings(actor, ids.stream().limit(properties.previewMaxListings()).toList());
        Map<UUID, SellerAccount> accounts = access.accounts(actor).stream().collect(Collectors.toMap(SellerAccount::id, a -> a, (a, b) -> a));
        Map<UUID, Listing> perTemplate = new LinkedHashMap<>();
        sample.values().forEach(listing -> perTemplate.putIfAbsent(listing.templateId(), listing));
        Set<String> editable = new LinkedHashSet<>();
        Set<String> required = new LinkedHashSet<>();
        Map<String, Set<String>> values = new LinkedHashMap<>();
        TemplateRequirementService service = requirements.getIfAvailable();
        for (Listing listing : perTemplate.values()) {
            SellerAccount account = accounts.get(listing.accountId());
            Template template = templates.find(actor.clientId(), listing.templateId()).orElse(null);
            if (account == null || template == null) {
                continue;
            }
            editable.addAll(cells.editableHeaders(account.marketplace(), template, listing.data()));
            RequirementModels.Snapshot snapshot = service == null ? null : service.snapshot(actor.clientId(), template.id()).orElse(null);
            if (snapshot == null) {
                continue;
            }
            for (var column : template.columns()) {
                RequirementModels.Row row = snapshot.rows().get(column.key());
                if (row == null) {
                    continue;
                }
                String header = column.header() == null || column.header().isBlank() ? column.key() : column.header().strip();
                if (row.level() == com.thanhdatpb.listingguard.workspace.sheets.TemplateRequirements.Level.REQUIRED) {
                    required.add(header);
                }
                if (row.validValues() != null && (fill.isEmpty() || fill.contains(header))) {
                    values.computeIfAbsent(header, k -> new LinkedHashSet<>()).addAll(row.validValues());
                }
            }
        }
        Map<String, List<String>> listed = new LinkedHashMap<>();
        values.forEach((header, set) -> {
            if (set.size() <= 300) {
                listed.put(header, List.copyOf(set));
            }
        });
        return new Columns(List.copyOf(editable), required.stream().filter(editable::contains).toList(), listed);
    }

    private PreviewJobs.Job job(Actor actor, UUID token) {
        return jobs.find(actor, token).orElse(null);
    }

    public record ProgressText(String text, int done, int total) {
    }

    private ProgressText progress(PreviewJobs.Job job) {
        return new ProgressText(messages.get("bulk.progress", job.done(), job.total()), job.done(), Math.max(1, job.total()));
    }

    /** What stands above the button: the impact of the chosen rows, and the button that says how much it writes. */
    private void fillApply(Model model, PreviewJobs.Job job) {
        BulkModels.Plan plan = job.plan();
        BulkModels.Impact impact = BulkModels.Impact.of(plan, job.excluded(), properties.sampleRows());
        model.addAttribute("impact", impactView(plan, impact));
        model.addAttribute("applyRows", impact.rows());
        model.addAttribute("applyChildren", impact.children());
        model.addAttribute("applySets", impact.sets());
        model.addAttribute("applyLabel", impact.rows() == 0 ? messages.get("bulk.apply.nothing") : messages.get("bulk.apply", impact.children(), impact.sets()));
        model.addAttribute("applyConfirm", messages.get("bulk.apply.confirm", impact.rows(), impact.sets(), impact.setsBackToDraft(), impact.setsToApprove(),
                impact.rowsToExport()));
    }

    public QueueViews.ImpactView impactView(BulkModels.Plan plan, BulkModels.Impact impact) {
        List<QueueViews.Figure> figures = new ArrayList<>(List.of(views.figure("sets", impact.sets(), "note"), views.figure("rows", impact.rows(), "note"),
                views.figure("children", impact.children(), "note"), views.figure("clean", impact.clean(), "success"),
                views.figure("findings", impact.withFindings(), impact.withFindings() > 0 ? "caution" : "note"),
                views.figure("new_findings", impact.rowsWithNew(), impact.rowsWithNew() > 0 ? "severe" : "note"),
                views.figure("back", impact.setsBackToDraft(), impact.setsBackToDraft() > 0 ? "caution" : "note"),
                views.figure("approve", impact.setsToApprove(), impact.setsToApprove() > 0 ? "caution" : "note"),
                views.figure("export", impact.rowsToExport(), impact.rowsToExport() > 0 ? "caution" : "note")));
        if (impact.incomplete() > 0) {
            // beside the clean rows: no finding, and not every check could run
            figures.add(4, views.figure("incomplete", impact.incomplete(), "caution"));
        }
        List<String> notes = new ArrayList<>();
        if (impact.setsBackToDraft() > 0) {
            notes.add(messages.get("impact.note.back", impact.setsBackToDraft()));
        }
        if (impact.setsToApprove() > 0) {
            notes.add(messages.get("impact.note.approve", impact.setsToApprove()));
        }
        if (impact.rowsToExport() > 0) {
            notes.add(messages.get("impact.note.export", impact.rowsToExport()));
        }
        if (impact.excludedSets() > 0) {
            notes.add(messages.get("impact.note.forbidden", impact.excludedSets()));
        }
        if (impact.unchanged() > 0) {
            notes.add(messages.get("impact.note.unchanged", impact.unchanged()));
        }
        List<QueueViews.SampleRow> sample = impact.sample().stream().map(s -> new QueueViews.SampleRow(s.sku(), s.accountName(),
                "/console/workspace/families/" + s.listingId(), s.clean() ? messages.get("bulk.result.clean")
                        : s.incomplete() ? messages.get("bulk.result.incomplete") : messages.get("bulk.result.findings", s.remaining()),
                s.clean() ? "success" : "caution", s.cells().stream().map(c -> new QueueViews.CellView(c.header(), c.before(), c.after())).toList())).toList();
        return new QueueViews.ImpactView(messages.get("bulk.impact.headline", impact.children(), impact.sets()), figures,
                views.statusLines(impact.setsByExposure(), impact.rowsByExposure()), notes, sample);
    }

    public String operationText(BulkModels.Spec spec) {
        return switch (spec.operation()) {
            case REPLACE -> messages.get("bulk.operation.replace.text", spec.find(), spec.replacement());
            case DELETE -> messages.get("bulk.operation.delete.text", spec.find());
            case FILL -> messages.get("bulk.operation.fill.text", spec.column(), spec.replacement());
            case SUGGESTION -> messages.get("bulk.operation.suggestion.text", views.ruleName(spec.ruleId()));
        };
    }

    public Row row(PlanRow row, Set<UUID> excluded) {
        String result;
        String severity;
        if (row.status() == RowStatus.CHANGE) {
            result = row.clean() ? messages.get("bulk.result.clean")
                    : row.incomplete() ? messages.get("bulk.result.incomplete") : messages.get("bulk.result.findings", row.remaining());
            severity = row.clean() ? "success" : row.errors() > 0 ? "severe" : "caution";
        } else {
            result = messages.get("bulk.result." + row.status().name().toLowerCase(java.util.Locale.ROOT));
            severity = "note";
        }
        String reason = row.reason() == null ? null : row.reason().startsWith(ROW_REASONS) ? messages.get(row.reason()) : error(row.reason());
        List<NewLine> fresh = row.fresh().stream().map(this::newLine).toList();
        return new Row(row.listingId(), row.sku(), row.accountName(), row.parent(), row.unit(), result, severity, reason,
                row.changes() && !excluded.contains(row.listingId()), row.changes(),
                row.cells().stream().map(c -> new Cell(c.header(), c.before(), c.after())).toList(), fresh, "/console/workspace/families/" + row.listingId());
    }

    private NewLine newLine(NewFinding f) {
        StoredFinding stored = WorkspaceAuditViews.stored(0, f);
        String severity = f.level().weight() == 3 ? "severe" : "caution";
        return new NewLine(severity, messages.get("reaudit.level." + f.level().code()), auditViews.text(stored));
    }

    public record RunLine(UUID id, String at, String who, String operation, String status, int rows, int sets, String project) {
    }

    public static BulkModels.Spec spec(BulkRunStore.Run run) {
        return new BulkModels.Spec(Operation.valueOf(run.operation()), run.find(), run.replacement(), run.wholeWord(), run.ignoreCase(), List.of(), run.column(),
                run.ruleId());
    }

    public String status(BulkRunStore.Run run) {
        return messages.get(run.undone() ? "bulk.run.status.undone" : "bulk.run.status.applied");
    }

    public RunRow runRow(BulkRunStore.Row row) {
        String outcome;
        String severity;
        String detail;
        if (BulkRunStore.CHANGED.equals(row.outcome())) {
            boolean clean = "CLEAN".equals(row.result());
            boolean incomplete = "INCOMPLETE".equals(row.result()) && row.errors() + row.warnings() == 0;
            outcome = messages.get("bulk.run.changed");
            severity = clean ? "success" : row.errors() > 0 ? "severe" : "caution";
            detail = clean ? messages.get("bulk.result.clean")
                    : incomplete ? messages.get("bulk.result.incomplete") : messages.get("bulk.result.findings", row.errors() + row.warnings());
        } else {
            outcome = messages.get("bulk.run.skipped");
            severity = "note";
            detail = messages.get("bulk.skip." + row.skipReason().toLowerCase(java.util.Locale.ROOT));
        }
        return new RunRow(row.sku(), row.accountName(), row.deleted() ? null : "/console/workspace/families/" + row.listingId(), outcome, severity, detail,
                row.undoOutcome() == null ? null : messages.get("bulk.undo.outcome." + row.undoOutcome().toLowerCase(java.util.Locale.ROOT)));
    }

    public record Exports(List<ExportLink> links, List<String> notes, boolean auditPending) {
    }

    /**
     * The export of what the run changed (ADR-070 §6), for the sets that may go: every changed row passes the gate, and in a project that asks for a review is
     * approved as it is, else its set is ready, exported or live. A file is of one account, so one link for each account.
     */
    public Exports exports(Actor actor, BulkRunStore.Run run, List<BulkRunStore.Row> rows) {
        if (run.undone()) {
            return new Exports(List.of(), List.of(), false);
        }
        List<BulkRunStore.Row> changed = rows.stream().filter(r -> BulkRunStore.CHANGED.equals(r.outcome())).toList();
        Map<UUID, Listing> found = access.listings(actor, changed.stream().map(BulkRunStore.Row::listingId).toList());
        if (found.isEmpty()) {
            return new Exports(List.of(), List.of(), false);
        }
        Map<UUID, ListingStatusService.Verdict> verdicts = gate.verdictsOf(actor.clientId(), found.values());
        boolean review = queue.reviewRequired(actor, run.projectId());
        var approved = review ? reviews.states(actor.clientId(), found.keySet()) : Map.<UUID, com.thanhdatpb.listingguard.api.workspace.review.ReviewModels.RowState>of();
        Set<UUID> blocked = new LinkedHashSet<>();
        Set<UUID> unapproved = new LinkedHashSet<>();
        boolean pending = false;
        Map<UUID, UUID> accountOfSet = new LinkedHashMap<>();
        for (BulkRunStore.Row row : changed) {
            Listing listing = found.get(row.listingId());
            if (listing == null) {
                continue;
            }
            accountOfSet.putIfAbsent(row.rootId(), listing.accountId());
            ListingStatusService.Verdict verdict = verdicts.get(listing.id());
            if (verdict != null && ("STALE".equals(verdict.state()) || "NONE".equals(verdict.state()))) {
                pending = true;
                blocked.add(row.rootId());
            } else if (verdict == null || !verdict.mayGo()) {
                blocked.add(row.rootId());
            }
            if (review) {
                var state = approved.get(listing.id());
                if (state == null || !listing.contentHash().equals(state.approvedHash())) {
                    unapproved.add(row.rootId());
                }
            } else if (listing.status() == ListingStatus.DRAFT || listing.status() == ListingStatus.CHANGES_REQUESTED) {
                unapproved.add(row.rootId());
            }
        }
        Map<UUID, List<UUID>> perAccount = new LinkedHashMap<>();
        accountOfSet.forEach((set, account) -> {
            if (!blocked.contains(set) && !unapproved.contains(set)) {
                perAccount.computeIfAbsent(account, a -> new ArrayList<>()).add(set);
            }
        });
        Map<UUID, String> accountNames = access.accounts(actor).stream().collect(Collectors.toMap(SellerAccount::id, SellerAccount::name, (a, b) -> a));
        List<ExportLink> links = perAccount.entrySet().stream().map(e -> new ExportLink(messages.get("bulk.export.link", accountNames.getOrDefault(e.getKey(), "—"),
                e.getValue().size()), "/console/workspace/families/export?" + e.getValue().stream().map(id -> "member=" + id).collect(Collectors.joining("&")))).toList();
        List<String> notes = new ArrayList<>();
        if (pending) {
            notes.add(messages.get("bulk.export.pending"));
        }
        if (!unapproved.isEmpty()) {
            notes.add(messages.get(review ? "bulk.export.unapproved" : "bulk.export.draft", unapproved.size()));
        }
        long held = blocked.stream().filter(set -> !unapproved.contains(set)).count();
        if (held > 0 && !pending) {
            notes.add(messages.get("bulk.export.blocked", held));
        }
        return new Exports(links, notes, pending);
    }
}
