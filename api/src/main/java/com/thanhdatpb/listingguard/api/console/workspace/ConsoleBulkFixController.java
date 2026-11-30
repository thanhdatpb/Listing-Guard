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
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/**
 * The bulk fix in three steps (ADR-073 §6): choose the operation (from a group of the queue, or from a selection of the list by family), look at what it would do
 * to each cell and each set, with the test of the new text, and take rows or sets out; apply. Then the page of the run: what was written and what was left alone,
 * the export of what changed where the sets may go, and the undo of the whole run. Nothing is written before "apply"; every page is {@code no-store}.
 */
@Controller
@RequestMapping("/console/workspace/queue")
@QueueEnabled
public class ConsoleBulkFixController {

    static final int PAGE_ROWS = 50;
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

    private String projectName(Actor actor, UUID projectId) {
        return access.projects().visibleProjects(actor).stream().filter(p -> p.id().equals(projectId)).map(Project::name).findFirst().orElse("");
    }

    private String error(String code) {
        return messages.getOrDefault("workspace.error." + code, code);
    }

    // ------------------------------------------------------------------ step 1: choose

    @GetMapping("/bulk")
    public String choose(@AuthenticationPrincipal ConsoleUser user, @RequestParam("project") String projectText, @RequestParam("kind") String kindText,
                         @RequestParam("key") String key, @RequestParam(name = "scope", defaultValue = "all") String scope,
                         @RequestParam(name = "account", required = false) String account, Model model, HttpServletResponse response) {
        noStore(response);
        Actor actor = actor(user);
        UUID project = project(actor, projectText);
        Kind kind = Kind.parse(kindText);
        if (kind == null || !kind.fixable()) {
            throw notFound();
        }
        boolean own = "mine".equals(scope);
        if (!queue.mayFix(actor, project, own)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        Form form = groupForm(actor, project, kind, key, own, uuid(account));
        return step1(model, form, defaults(form, kind, key, actor, project), null);
    }

    /** From a selection of the list by family: the chosen sets, every member of each. */
    @PostMapping("/bulk")
    public String chooseSelection(@AuthenticationPrincipal ConsoleUser user, @RequestParam(name = "listing", required = false) List<String> chosen, Model model,
                                  HttpServletResponse response, RedirectAttributes redirect) {
        noStore(response);
        Actor actor = actor(user);
        List<UUID> ids = uuids(chosen);
        if (ids.isEmpty()) {
            redirect.addFlashAttribute("error", error(BulkModels.EMPTY));
            return "redirect:/console/workspace";
        }
        try {
            Form form = selectionForm(actor, ids);
            return step1(model, form, new Values(Operation.REPLACE.name(), "", "", true, true, "columns", List.of(), "", ""), null);
        } catch (WorkspaceException e) {
            if (WorkspaceException.UNKNOWN_LISTING.equals(e.code())) {
                throw notFound();
            }
            redirect.addFlashAttribute("error", error(e.code()));
            return "redirect:/console/workspace";
        }
    }

    private String step1(Model model, Form form, Values values, String problem) {
        model.addAttribute("title", messages.get("bulk.fix.title"));
        model.addAttribute("form", form);
        model.addAttribute("values", values);
        model.addAttribute("problem", problem);
        model.addAttribute("steps", steps());
        return "console/workspace-bulk";
    }

    private List<Map<String, String>> steps() {
        return List.of(Map.of("label", messages.get("bulk.step.choose")), Map.of("label", messages.get("bulk.step.preview")),
                Map.of("label", messages.get("bulk.step.apply")));
    }

    private Values defaults(Form form, Kind kind, String key, Actor actor, UUID project) {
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

    private Form groupForm(Actor actor, UUID project, Kind kind, String key, boolean own, UUID account) {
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
    private Form selectionForm(Actor actor, List<UUID> ids) {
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

    // ------------------------------------------------------------------ step 2: preview

    @PostMapping("/bulk/preview")
    public String preview(@AuthenticationPrincipal ConsoleUser user, @RequestParam MultiValueMap<String, String> params, Model model,
                          HttpServletResponse response) {
        noStore(response);
        Actor actor = actor(user);
        UUID project = project(actor, params.getFirst("project"));
        Kind kind = Kind.parse(params.getFirst("kind"));
        String key = Objects.toString(params.getFirst("key"), "");
        boolean own = "mine".equals(params.getFirst("scope"));
        UUID account = uuid(params.getFirst("account"));
        List<UUID> selection = uuids(params.get("listing"));
        if (kind != null && !queue.mayFix(actor, project, own)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        Values values = new Values(Objects.toString(params.getFirst("operation"), ""), Objects.toString(params.getFirst("find"), ""),
                Objects.toString(params.getFirst("replacement"), ""), params.containsKey("wholeWord"), params.containsKey("ignoreCase"),
                Objects.toString(params.getFirst("where"), "cells"), params.getOrDefault("column", List.of()), Objects.toString(params.getFirst("fillColumn"), ""),
                Objects.toString(params.getFirst("value"), ""));
        Operation operation = Operation.parse(values.operation());
        List<BulkModels.Target> targets;
        Form form;
        if (kind != null) {
            if (!kind.fixable()) {
                throw notFound();
            }
            form = groupForm(actor, project, kind, key, own, account);
            Map<UUID, Set<String>> fields = new LinkedHashMap<>();
            queue.targets(actor, project, kind, key, own).stream().filter(hit -> account == null || account.equals(hit.accountId()))
                    .forEach(hit -> fields.computeIfAbsent(hit.listingId(), id -> new LinkedHashSet<>()).add(Objects.toString(hit.field(), "")));
            targets = fields.entrySet().stream().map(e -> new BulkModels.Target(e.getKey(), e.getValue().stream().filter(f -> !f.isEmpty())
                    .collect(Collectors.toCollection(LinkedHashSet::new)))).toList();
        } else {
            try {
                form = selectionForm(actor, selection);
            } catch (WorkspaceException e) {
                throw WorkspaceException.UNKNOWN_LISTING.equals(e.code()) ? notFound() : new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, e.code());
            }
            if (!project.toString().equals(form.projectId())) {
                throw notFound();
            }
            targets = form.listings().stream().map(id -> new BulkModels.Target(id, Set.of())).toList();
        }
        String[] parts = key.split(":", 3);
        BulkModels.Spec spec = new BulkModels.Spec(operation, values.find(),
                operation == Operation.FILL ? values.value() : values.replacement(), values.wholeWord(), values.ignoreCase(),
                "columns".equals(values.where()) || kind == null ? values.columns() : List.of(), operation == Operation.FILL ? values.column() : null,
                operation == Operation.SUGGESTION && parts.length == 3 ? parts[2] : null);
        try {
            PreviewJobs.Job job = jobs.start(actor, new BulkModels.Request(project, kind, kind == null ? null : key, targets, spec));
            return "redirect:/console/workspace/queue/bulk/" + job.token();
        } catch (PreviewJobs.Busy busy) {
            model.addAttribute("busyToken", busy.token());
            response.setStatus(HttpStatus.CONFLICT.value());
            return step1(model, form, values, error(BulkModels.BUSY));
        } catch (WorkspaceException e) {
            response.setStatus(HttpStatus.UNPROCESSABLE_ENTITY.value());
            return step1(model, form, values, error(e.code()));
        }
    }

    private PreviewJobs.Job job(Actor actor, UUID token) {
        return jobs.find(actor, token).orElse(null);
    }

    @GetMapping("/bulk/{token}")
    public String show(@AuthenticationPrincipal ConsoleUser user, @PathVariable UUID token, @RequestParam(name = "page", defaultValue = "0") int page,
                       Model model, HttpServletResponse response) {
        noStore(response);
        Actor actor = actor(user);
        PreviewJobs.Job job = job(actor, token);
        model.addAttribute("title", messages.get("bulk.fix.title"));
        model.addAttribute("steps", steps());
        model.addAttribute("token", token);
        if (job == null) {
            response.setStatus(HttpStatus.NOT_FOUND.value());
            model.addAttribute("gone", true);
            model.addAttribute("running", false);
            model.addAttribute("failed", null);
            model.addAttribute("preview", null);
            return "console/workspace-bulk-preview";
        }
        model.addAttribute("gone", false);
        model.addAttribute("running", job.state() == PreviewJobs.State.RUNNING);
        model.addAttribute("failed", job.state() == PreviewJobs.State.FAILED ? error(job.error()) : null);
        model.addAttribute("progress", progress(job));
        model.addAttribute("applied", job.appliedRun());
        model.addAttribute("preview", null);
        if (job.state() == PreviewJobs.State.DONE) {
            fillPreview(model, actor, job, page);
        }
        return "console/workspace-bulk-preview";
    }

    public record ProgressText(String text, int done, int total) {
    }

    private ProgressText progress(PreviewJobs.Job job) {
        return new ProgressText(messages.get("bulk.progress", job.done(), job.total()), job.done(), Math.max(1, job.total()));
    }

    @GetMapping("/bulk/{token}/progress")
    public String progress(@AuthenticationPrincipal ConsoleUser user, @PathVariable UUID token, Model model, HttpServletResponse response) {
        noStore(response);
        PreviewJobs.Job job = job(actor(user), token);
        if (job == null || job.state() != PreviewJobs.State.RUNNING) {
            // the page is read again: the plan, or why there is none
            response.setHeader("HX-Redirect", "/console/workspace/queue/bulk/" + token);
        }
        model.addAttribute("token", token);
        model.addAttribute("progress", job == null ? new ProgressText("", 1, 1) : progress(job));
        return "console/queue-fragments :: bulkProgress";
    }

    @PostMapping("/bulk/{token}/cancel")
    public String cancel(@AuthenticationPrincipal ConsoleUser user, @PathVariable UUID token, RedirectAttributes redirect) {
        jobs.cancel(actor(user), token);
        redirect.addFlashAttribute("notice", messages.get("bulk.cancelled"));
        return "redirect:/console/workspace/queue";
    }

    private void fillPreview(Model model, Actor actor, PreviewJobs.Job job, int page) {
        BulkModels.Plan plan = job.plan();
        Set<UUID> excluded = job.excluded();
        int pages = Math.max(1, (plan.rows().size() + PAGE_ROWS - 1) / PAGE_ROWS);
        int at = Math.max(0, Math.min(page, pages - 1));
        List<PlanRow> slice = plan.rows().subList(at * PAGE_ROWS, Math.min(plan.rows().size(), (at + 1) * PAGE_ROWS));
        Map<String, List<Row>> byUnit = new LinkedHashMap<>();
        Map<String, PlanRow> firstOfUnit = new LinkedHashMap<>();
        for (PlanRow row : slice) {
            firstOfUnit.putIfAbsent(row.unit(), row);
            byUnit.computeIfAbsent(row.unit(), k -> new ArrayList<>()).add(row(row, excluded));
        }
        Set<String> unitsIn = plan.chosen(excluded).stream().map(PlanRow::unit).collect(Collectors.toSet());
        List<SetRows> sets = byUnit.entrySet().stream().map(e -> {
            PlanRow first = firstOfUnit.get(e.getKey());
            boolean selectable = plan.rows().stream().anyMatch(r -> r.unit().equals(e.getKey()) && r.changes());
            return new SetRows(e.getKey(), first.family(), first.accountName(), first.rootStatus() == null ? "—"
                    : messages.get("workspace.status." + first.rootStatus().name().toLowerCase(java.util.Locale.ROOT)), unitsIn.contains(e.getKey()), selectable,
                    e.getValue());
        }).toList();
        model.addAttribute("preview", sets);
        model.addAttribute("page", at);
        model.addAttribute("pages", pages);
        model.addAttribute("shownText", messages.get("bulk.pager.shown", slice.size(), plan.rows().size()));
        model.addAttribute("operationText", operationText(plan.request().spec()));
        fillApply(model, job);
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

    private QueueViews.ImpactView impactView(BulkModels.Plan plan, BulkModels.Impact impact) {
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

    private String operationText(BulkModels.Spec spec) {
        return switch (spec.operation()) {
            case REPLACE -> messages.get("bulk.operation.replace.text", spec.find(), spec.replacement());
            case DELETE -> messages.get("bulk.operation.delete.text", spec.find());
            case FILL -> messages.get("bulk.operation.fill.text", spec.column(), spec.replacement());
            case SUGGESTION -> messages.get("bulk.operation.suggestion.text", views.ruleName(spec.ruleId()));
        };
    }

    private Row row(PlanRow row, Set<UUID> excluded) {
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

    /**
     * Keeps what a person chose: of the rows shown ({@code shown}), those still checked ({@code keep}); or a whole set taken out or put back ({@code set},
     * {@code include}). With htmx the answer is what stands above the button.
     */
    @PostMapping("/bulk/{token}/select")
    public String select(@AuthenticationPrincipal ConsoleUser user, @PathVariable UUID token, @RequestParam(name = "shown", required = false) List<String> shown,
                         @RequestParam(name = "keep", required = false) List<String> keep, @RequestParam(name = "set", required = false) String set,
                         @RequestParam(name = "include", required = false) Boolean include, @RequestParam(name = "page", defaultValue = "0") int page,
                         @RequestHeader(name = "HX-Request", required = false) String htmx, Model model, HttpServletResponse response) {
        noStore(response);
        Actor actor = actor(user);
        PreviewJobs.Job job = job(actor, token);
        if (job == null || job.plan() == null) {
            throw notFound();
        }
        if (set != null && include != null) {
            job.plan().rows().stream().filter(r -> r.unit().equals(set) && r.changes()).forEach(r -> {
                if (include) {
                    job.excluded().remove(r.listingId());
                } else {
                    job.excluded().add(r.listingId());
                }
            });
        } else {
            Set<UUID> kept = new LinkedHashSet<>(uuids(keep));
            for (UUID id : uuids(shown)) {
                if (kept.contains(id)) {
                    job.excluded().remove(id);
                } else {
                    job.excluded().add(id);
                }
            }
        }
        if (htmx != null && set == null) {
            model.addAttribute("token", token);
            fillApply(model, job);
            return "console/queue-fragments :: apply";
        }
        return "redirect:/console/workspace/queue/bulk/" + token + "?page=" + Math.max(0, page);
    }

    // ------------------------------------------------------------------ step 3: apply, the run, the undo

    @PostMapping("/bulk/{token}/apply")
    public String apply(@AuthenticationPrincipal ConsoleUser user, @PathVariable UUID token, RedirectAttributes redirect) {
        Actor actor = actor(user);
        PreviewJobs.Job job = job(actor, token);
        if (job == null) {
            redirect.addFlashAttribute("error", error(BulkModels.GONE));
            return "redirect:/console/workspace/queue";
        }
        try {
            UUID run = bulk.apply(actor, job);
            BulkRunStore.Run done = bulk.run(actor, run);
            redirect.addFlashAttribute("notice", messages.get("bulk.applied.notice", done.rows(), done.sets(), done.skipped()));
            return "redirect:/console/workspace/queue/runs/" + run;
        } catch (WorkspaceException e) {
            if (BulkModels.APPLIED.equals(e.code()) && job.appliedRun() != null) {
                return "redirect:/console/workspace/queue/runs/" + job.appliedRun();
            }
            if (WorkspaceException.UNKNOWN_LISTING.equals(e.code())) {
                throw notFound();
            }
            redirect.addFlashAttribute("error", error(e.code()));
            return "redirect:/console/workspace/queue/bulk/" + token;
        }
    }

    public record RunLine(UUID id, String at, String who, String operation, String status, int rows, int sets, String project) {
    }

    @GetMapping("/runs")
    public String runs(@AuthenticationPrincipal ConsoleUser user, @RequestParam(name = "project", required = false) String requested, Model model,
                       HttpServletResponse response) {
        noStore(response);
        Actor actor = actor(user);
        var picked = access.scope(actor, requested).orElseThrow(ConsoleBulkFixController::notFound);
        Map<UUID, String> emails = roles.emails(actor.clientId());
        Map<UUID, String> projects = access.projects().visibleProjects(actor).stream().collect(Collectors.toMap(Project::id, Project::name, (a, b) -> a));
        model.addAttribute("title", messages.get("bulk.runs.title"));
        model.addAttribute("lines", runStore.recent(actor.clientId(), picked.effective(), 50).stream().map(run -> new RunLine(run.id(), views.date(run.createdAt()),
                run.createdBy() == null ? "—" : emails.getOrDefault(run.createdBy(), "—"), operationText(spec(run)), status(run), run.rows(), run.sets(),
                projects.getOrDefault(run.projectId(), "—"))).toList());
        return "console/workspace-bulk-runs";
    }

    private static BulkModels.Spec spec(BulkRunStore.Run run) {
        return new BulkModels.Spec(Operation.valueOf(run.operation()), run.find(), run.replacement(), run.wholeWord(), run.ignoreCase(), List.of(), run.column(),
                run.ruleId());
    }

    private String status(BulkRunStore.Run run) {
        return messages.get(run.undone() ? "bulk.run.status.undone" : "bulk.run.status.applied");
    }

    @GetMapping("/runs/{id}")
    public String run(@AuthenticationPrincipal ConsoleUser user, @PathVariable UUID id, @RequestParam(name = "page", defaultValue = "0") int page,
                      Model model, HttpServletResponse response) {
        noStore(response);
        Actor actor = actor(user);
        BulkRunStore.Run run;
        try {
            run = bulk.run(actor, id);
        } catch (WorkspaceException e) {
            throw notFound();
        }
        List<BulkRunStore.Row> rows = runStore.rows(actor.clientId(), id);
        Map<UUID, String> emails = roles.emails(actor.clientId());
        // a run can be of thousands of rows: the page shows them a page at a time, and its figures and its exports are of all of them
        int pages = Math.max(1, (rows.size() + PAGE_ROWS - 1) / PAGE_ROWS);
        int at = Math.max(0, Math.min(page, pages - 1));
        List<RunRow> lines = rows.subList(at * PAGE_ROWS, Math.min(rows.size(), (at + 1) * PAGE_ROWS)).stream().map(this::runRow).toList();
        model.addAttribute("page", at);
        model.addAttribute("pages", pages);
        model.addAttribute("shownText", messages.get("bulk.pager.shown", lines.size(), rows.size()));
        Map<String, Long> skipped = rows.stream().filter(r -> BulkRunStore.SKIPPED.equals(r.outcome()))
                .collect(Collectors.groupingBy(r -> messages.get("bulk.skip." + r.skipReason().toLowerCase(java.util.Locale.ROOT)), LinkedHashMap::new,
                        Collectors.counting()));
        boolean undoable = bulk.undoable(run, clock.instant());
        model.addAttribute("title", messages.get("bulk.run.title"));
        model.addAttribute("steps", steps());
        model.addAttribute("run", run);
        model.addAttribute("operationText", operationText(spec(run)));
        model.addAttribute("projectName", projectName(actor, run.projectId()));
        model.addAttribute("who", run.createdBy() == null ? "—" : emails.getOrDefault(run.createdBy(), "—"));
        model.addAttribute("at", views.date(run.createdAt()));
        model.addAttribute("statusText", status(run));
        model.addAttribute("undone", run.undone() ? messages.get("bulk.run.undone.line", run.undoneBy() == null ? "—" : emails.getOrDefault(run.undoneBy(), "—"),
                views.date(run.undoneAt()), run.restored(), rows.stream().filter(r -> r.undoOutcome() != null && !"RESTORED".equals(r.undoOutcome())).count()) : null);
        model.addAttribute("lines", lines);
        model.addAttribute("skippedReasons", skipped);
        model.addAttribute("undoable", undoable && bulk.mayUndo(actor, run));
        model.addAttribute("undoUntil", views.date(run.undoUntil()));
        model.addAttribute("undoConfirm", messages.get("bulk.undo.confirm", run.rows()));
        Exports exports = exports(actor, run, rows);
        model.addAttribute("exports", exports.links());
        model.addAttribute("exportNotes", exports.notes());
        model.addAttribute("auditPending", exports.auditPending());
        return "console/workspace-bulk-run";
    }

    private RunRow runRow(BulkRunStore.Row row) {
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

    private record Exports(List<ExportLink> links, List<String> notes, boolean auditPending) {
    }

    /**
     * The export of what the run changed (ADR-070 §6), for the sets that may go: every changed row passes the gate, and in a project that asks for a review is
     * approved as it is, else its set is ready, exported or live. A file is of one account, so one link for each account.
     */
    private Exports exports(Actor actor, BulkRunStore.Run run, List<BulkRunStore.Row> rows) {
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

    @PostMapping("/runs/{id}/undo")
    public String undo(@AuthenticationPrincipal ConsoleUser user, @PathVariable UUID id, RedirectAttributes redirect) {
        Actor actor = actor(user);
        try {
            BulkRunStore.Run done = bulk.undo(actor, id);
            redirect.addFlashAttribute("notice", messages.get("bulk.undo.done", done.restored(), done.rows() - done.restored()));
        } catch (WorkspaceException e) {
            if (WorkspaceException.UNKNOWN_LISTING.equals(e.code())) {
                throw notFound();
            }
            if ("forbidden".equals(e.code())) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN);
            }
            redirect.addFlashAttribute("error", error(e.code()));
        }
        return "redirect:/console/workspace/queue/runs/" + id;
    }
}
