package com.thanhdatpb.listingguard.api.console.workspace;

import com.thanhdatpb.listingguard.api.console.ConsoleAccountRoles;
import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
import com.thanhdatpb.listingguard.api.console.ConsoleUser;
import com.thanhdatpb.listingguard.api.console.watchlist.WatchlistTable;
import com.thanhdatpb.listingguard.api.workspace.CellLocator;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceListings;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Template;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.WorkspaceException;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTemplates;
import com.thanhdatpb.listingguard.api.workspace.bulk.ChangeImpact;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectAccess;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.Project;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.ProjectRole;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectStore;
import com.thanhdatpb.listingguard.api.workspace.queue.EvidenceService;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueEnabled;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueModels.Exposure;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueModels.Group;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueModels.Kind;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueModels.Tier;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueModels.Unit;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueProperties;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueService;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueStore;
import jakarta.servlet.http.HttpServletResponse;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/**
 * The page "Việc cần làm" (ADR-073): the groups of work in the order of risk, each with why it is there, what changing it would touch, its sets, and for a lead
 * "give to…"; the evidence of a finding; and the figures of a watchlist entry or of a level of a rule before they are saved. A project a person may not see is a
 * 404. Every page is {@code no-store}; every value is printed with {@code th:text}.
 */
@Controller
@RequestMapping("/console/workspace")
@QueueEnabled
public class ConsoleQueueController {

    /** One set of an open group. */
    public record SetLine(UUID rootId, String sku, String title, String account, String owner, String status, String statusCode, int rows, String since,
                          String href) {
    }

    public record Choice(String value, String label) {
    }

    public record ChangeLine(String rule, String project, String from, String to, String reason, String who, String at, int falsePositives, boolean yours) {
    }

    private final WorkspaceAccess access;
    private final QueueService queue;
    private final QueueStore store;
    private final QueueViews views;
    private final QueueProperties properties;
    private final EvidenceService evidence;
    private final ChangeImpact impacts;
    private final WorkspaceAuditViews auditViews;
    private final WorkspaceListings listings;
    private final WorkspaceTemplates templates;
    private final CellLocator cells;
    private final ProjectStore projectStore;
    private final ConsoleAccountRoles roles;
    private final ConsoleMessages messages;

    public ConsoleQueueController(WorkspaceAccess access, QueueService queue, QueueStore store, QueueViews views, QueueProperties properties,
                                  EvidenceService evidence, ChangeImpact impacts, WorkspaceAuditViews auditViews, WorkspaceListings listings,
                                  WorkspaceTemplates templates, CellLocator cells, ProjectStore projectStore, ConsoleAccountRoles roles,
                                  ConsoleMessages messages) {
        this.access = access;
        this.queue = queue;
        this.store = store;
        this.views = views;
        this.properties = properties;
        this.evidence = evidence;
        this.impacts = impacts;
        this.auditViews = auditViews;
        this.listings = listings;
        this.templates = templates;
        this.cells = cells;
        this.projectStore = projectStore;
        this.roles = roles;
        this.messages = messages;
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

    private static Kind kind(String text) {
        Kind kind = Kind.parse(text);
        if (kind == null) {
            throw notFound();
        }
        return kind;
    }

    /** The project of a request, which the person must see. */
    private UUID project(Actor actor, String text) {
        UUID id = uuid(text);
        if (id == null || !access.projects().canView(actor, id)) {
            throw notFound();
        }
        return id;
    }

    /** What the person looks at: their own sets, unless they ask for the project's; a seller starts with their own. */
    private boolean own(Actor actor, String scope, Set<UUID> projects) {
        if ("mine".equals(scope)) {
            return true;
        }
        return !"all".equals(scope) && queue.startsWithOwn(actor, projects);
    }

    private Map<UUID, String> names(Actor actor) {
        return access.projects().visibleProjects(actor).stream().collect(Collectors.toMap(Project::id, Project::name, (a, b) -> a, LinkedHashMap::new));
    }

    // ------------------------------------------------------------------ the queue

    @GetMapping("/queue")
    public String page(@AuthenticationPrincipal ConsoleUser user, @RequestParam(name = "project", required = false) String requested,
                       @RequestParam(name = "scope", required = false) String scope, @RequestParam(name = "tier", required = false) String tierText,
                       @RequestParam(name = "page", defaultValue = "0") int page, Model model, HttpServletResponse response) {
        noStore(response);
        Actor actor = actor(user);
        ProjectAccess.Scope picked = access.scope(actor, requested).orElseThrow(ConsoleQueueController::notFound);
        Set<UUID> effective = picked.effective();
        boolean own = own(actor, scope, effective);
        Tier tier = Tier.parse(tierText);
        List<Group> groups = queue.groups(actor, effective, own);
        Map<Tier, Long> counts = new EnumMap<>(Tier.class);
        groups.forEach(group -> counts.merge(group.tier(), 1L, Long::sum));
        List<Group> shown = tier == null ? groups : groups.stream().filter(group -> group.tier() == tier).toList();
        int size = properties.pageSize();
        int pages = Math.max(1, (shown.size() + size - 1) / size);
        int at = Math.max(0, Math.min(page, pages - 1));
        List<Group> slice = shown.subList(at * size, Math.min(shown.size(), (at + 1) * size));

        Map<UUID, String> projects = names(actor);
        Map<UUID, QueueStore.WatchEntry> entries = store.watchEntries(actor.clientId(), slice.stream().map(g -> g.lead().watchlistEntry())
                .filter(Objects::nonNull).collect(Collectors.toSet()));
        Map<UUID, String> emails = roles.emails(actor.clientId());
        List<QueueViews.Card> cards = new ArrayList<>();
        int n = 0;
        for (Group group : slice) {
            cards.add(card(actor, group, own, "g" + (at * size + ++n), entries, emails, projects, picked.selected() == null));
        }

        String base = "/console/workspace/queue?project=" + (picked.selected() == null ? "all" : picked.selected()) + "&scope=" + (own ? "mine" : "all");
        List<Map<String, Object>> chips = new ArrayList<>();
        chips.add(chip("all", messages.get("queue.chip.all"), groups.size(), base, tier == null, "note"));
        for (Tier each : Tier.values()) {
            if (counts.containsKey(each)) {
                QueueViews.TierView view = views.tier(each);
                chips.add(chip(view.code(), view.label(), counts.get(each), base + "&tier=" + each.name(), tier == each, view.severity()));
            }
        }
        List<Map<String, Object>> scopes = new ArrayList<>();
        for (String value : List.of("mine", "all")) {
            Map<String, Object> tab = new LinkedHashMap<>();
            tab.put("label", messages.get("queue.scope." + value));
            tab.put("href", "/console/workspace/queue?project=" + (picked.selected() == null ? "all" : picked.selected()) + "&scope=" + value);
            tab.put("count", null);
            scopes.add(tab);
        }

        model.addAttribute("title", messages.get("queue.title"));
        model.addAttribute("cards", cards);
        model.addAttribute("chips", chips);
        model.addAttribute("total", groups.size());
        model.addAttribute("own", own);
        model.addAttribute("scopeTabs", scopes);
        model.addAttribute("scopeCurrent", scopes.get(own ? 0 : 1).get("href"));
        model.addAttribute("readOnlyScope", !own && effective.stream().allMatch(id -> queue.roleIn(actor, id) == ProjectRole.SELLER));
        model.addAttribute("reviewerOnly", effective.stream().allMatch(id -> queue.roleIn(actor, id) == ProjectRole.REVIEWER));
        model.addAttribute("page", at);
        model.addAttribute("pages", pages);
        model.addAttribute("pageBase", base + (tier == null ? "" : "&tier=" + tier.name()));
        model.addAttribute("shownText", messages.get("queue.pager.shown", slice.size(), shown.size()));
        model.addAttribute("pickerOptions", pickerOptions(picked, projects));
        model.addAttribute("pickerCurrent", picked.selected() == null ? "all" : picked.selected().toString());
        model.addAttribute("pickerLabel", picked.selected() == null ? messages.get("queue.project.all") : projects.getOrDefault(picked.selected(), ""));
        model.addAttribute("scopeKeep", Map.of("scope", own ? "mine" : "all"));
        var progress = queue.progress(actor, effective);
        model.addAttribute("progress", progress.map(this::progressView).orElse(null));
        model.addAttribute("progressQuery", "project=" + (picked.selected() == null ? "all" : picked.selected()));
        var updated = queue.lastAudited(actor, effective);
        model.addAttribute("updatedText", updated == null ? messages.get("queue.updated.never") : messages.get("queue.updated", views.date(updated)));
        model.addAttribute("changes", queue.ruleChanges(actor, effective).stream().map(change -> changeLine(change, emails, projects)).toList());
        model.addAttribute("changesHref", "/console/workspace/changes");
        model.addAttribute("startPage", queue.startsWithOwn(actor, effective) ? queue.startPage(actor) : null);
        return "console/workspace-queue";
    }

    private static Map<String, Object> chip(String code, String label, long count, String href, boolean current, String severity) {
        Map<String, Object> chip = new LinkedHashMap<>();
        chip.put("code", code);
        chip.put("label", label);
        chip.put("count", count);
        chip.put("href", href);
        chip.put("current", current);
        chip.put("severity", severity);
        return chip;
    }

    private List<Map<String, String>> pickerOptions(ProjectAccess.Scope picked, Map<UUID, String> projects) {
        if (projects.size() <= 1 && !picked.offersAll()) {
            return null;
        }
        List<Map<String, String>> options = new ArrayList<>();
        if (picked.offersAll() || projects.size() > 1) {
            options.add(Map.of("value", "all", "label", messages.get(picked.offersAll() ? "queue.project.all" : "queue.project.mine")));
        }
        projects.forEach((id, name) -> options.add(Map.of("value", id.toString(), "label", name)));
        return options;
    }

    private QueueViews.Card card(Actor actor, Group group, boolean own, String id, Map<UUID, QueueStore.WatchEntry> entries, Map<UUID, String> emails,
                                 Map<UUID, String> projects, boolean manyProjects) {
        boolean fixable = group.kind().fixable();
        return new QueueViews.Card(id, group.kind().name(), group.key(), group.projectId(), manyProjects ? projects.get(group.projectId()) : null,
                views.tier(group.tier()), views.title(group, entries, projects), views.sourceLine(group, entries, emails), views.owners(group, emails),
                views.age(group.score().ageDays()), views.statuses(group.exposure()), group.fresh(),
                group.fresh() ? messages.get("queue.card.fresh", group.freshRows()) : null, views.why(group), views.scoreText(group), group.sets(), group.children(),
                fixable, fixable && queue.mayFix(actor, group.projectId(), own), queue.mayAssign(actor, group.projectId()), fixable,
                fixable, QueueViews.query(group.projectId(), group.kind(), group.key(), own));
    }

    private ChangeLine changeLine(QueueStore.RuleChange change, Map<UUID, String> emails, Map<UUID, String> projects) {
        String[] parts = change.ruleKey().split(":", 3);
        return new ChangeLine(views.ruleName(parts.length == 3 ? parts[2] : change.ruleKey()), projects.getOrDefault(change.projectId(), "—"),
                level(change.from()), level(change.to()), change.reason(), change.by() == null ? "—" : emails.getOrDefault(change.by(), "—"),
                views.date(change.at()), change.falsePositives(), change.yours());
    }

    private String level(String level) {
        return level == null ? "—" : messages.getOrDefault("rules.level." + level.toLowerCase(java.util.Locale.ROOT), level);
    }

    /** What the banner of an audit at work says: why, how far, and the numbers of the bar. */
    public record ProgressView(String text, int done, int total) {
    }

    private ProgressView progressView(QueueService.Progress progress) {
        String reason = progress.reason().toLowerCase(java.util.Locale.ROOT);
        return new ProgressView(messages.get("queue.progress." + (Set.of("watchlist", "catalog", "ruleset").contains(reason) ? reason : "other"), progress.total(),
                progress.processed()), progress.processed(), Math.max(1, progress.total()));
    }

    /** The banner of the audit at work, asked for every few seconds; when nothing runs any more the page is read again. */
    @GetMapping("/queue/progress")
    public String progress(@AuthenticationPrincipal ConsoleUser user, @RequestParam(name = "project", required = false) String requested, Model model,
                           HttpServletResponse response) {
        noStore(response);
        Actor actor = actor(user);
        ProjectAccess.Scope picked = access.scope(actor, requested).orElseThrow(ConsoleQueueController::notFound);
        var progress = queue.progress(actor, picked.effective());
        if (progress.isEmpty()) {
            response.setHeader("HX-Refresh", "true");
        }
        model.addAttribute("progress", progress.map(this::progressView).orElse(null));
        model.addAttribute("progressQuery", "project=" + (picked.selected() == null ? "all" : picked.selected()));
        return "console/queue-fragments :: auditProgress";
    }

    // ------------------------------------------------------------------ the sets of a group

    @GetMapping("/queue/sets")
    public String sets(@AuthenticationPrincipal ConsoleUser user, @RequestParam("project") String projectText, @RequestParam("kind") String kindText,
                       @RequestParam("key") String key, @RequestParam(name = "scope", defaultValue = "all") String scope,
                       @RequestParam(name = "page", defaultValue = "0") int page, @RequestParam(name = "id", defaultValue = "g") String domId,
                       @RequestHeader(name = "HX-Request", required = false) String htmx, Model model, HttpServletResponse response) {
        noStore(response);
        Actor actor = actor(user);
        UUID project = project(actor, projectText);
        Kind kind = kind(kindText);
        boolean own = "mine".equals(scope);
        Group group = queue.group(actor, project, kind, key, own).orElse(null);
        List<Unit> units = group == null ? List.of() : group.units();
        int size = properties.pageSize();
        int pages = Math.max(1, (units.size() + size - 1) / size);
        int at = Math.max(0, Math.min(page, pages - 1));
        List<Unit> slice = units.subList(at * size, Math.min(units.size(), (at + 1) * size));
        Map<UUID, QueueStore.SetInfo> info = store.setInfo(actor.clientId(), slice.stream().map(Unit::rootId).toList());
        Map<UUID, String> emails = roles.emails(actor.clientId());
        List<SetLine> lines = slice.stream().map(unit -> new SetLine(unit.rootId(), unit.rootSku(), info.containsKey(unit.rootId())
                ? info.get(unit.rootId()).title() : null, unit.accountName(), unit.ownerId() == null ? null : emails.getOrDefault(unit.ownerId(), "—"),
                unit.status() == null ? "—" : messages.get("workspace.status." + unit.status().name().toLowerCase(java.util.Locale.ROOT)),
                unit.status() == null ? "draft" : unit.status().name().toLowerCase(java.util.Locale.ROOT), unit.rows(),
                unit.since() == null ? "—" : views.date(unit.since()), href(kind, unit))).toList();
        boolean assign = queue.mayAssign(actor, project) && group != null;
        model.addAttribute("domId", domId.matches("g\\d{1,4}") ? domId : "g");
        model.addAttribute("lines", lines);
        model.addAttribute("total", units.size());
        model.addAttribute("page", at);
        model.addAttribute("pages", pages);
        model.addAttribute("setsQuery", QueueViews.query(project, kind, key, own));
        model.addAttribute("mayAssign", assign);
        model.addAttribute("owners", assign ? candidates(actor, project, emails) : List.of());
        model.addAttribute("project", project);
        model.addAttribute("kind", kind.name());
        model.addAttribute("key", key);
        model.addAttribute("scope", own ? "mine" : "all");
        model.addAttribute("title", messages.get("queue.sets.title"));
        return htmx != null ? "console/queue-fragments :: sets" : "console/workspace-queue-sets";
    }

    private static String href(Kind kind, Unit unit) {
        return kind == Kind.WAITING ? "/console/workspace/review/" + unit.rootId() : "/console/workspace/families/" + unit.rootId();
    }

    /** The sellers and leads of the project, from one read of its members; the service asks again who may be responsible when the work is given. */
    private List<Choice> candidates(Actor actor, UUID project, Map<UUID, String> emails) {
        return projectStore.members(actor.clientId(), project).stream().filter(m -> m.role() == ProjectRole.SELLER || m.role() == ProjectRole.LEAD)
                .map(m -> new Choice(m.accountId().toString(), emails.getOrDefault(m.accountId(), "—"))).distinct().toList();
    }

    @PostMapping("/queue/assign")
    public String assign(@AuthenticationPrincipal ConsoleUser user, @RequestParam("project") String projectText, @RequestParam("kind") String kindText,
                         @RequestParam("key") String key, @RequestParam(name = "scope", defaultValue = "all") String scope,
                         @RequestParam(name = "root", required = false) List<String> roots, @RequestParam(name = "whole", defaultValue = "false") boolean whole,
                         @RequestParam(name = "owner", defaultValue = "") String owner, RedirectAttributes redirect) {
        Actor actor = actor(user);
        UUID project = project(actor, projectText);
        Kind kind = kind(kindText);
        if (!queue.mayAssign(actor, project)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        List<UUID> wanted = new ArrayList<>();
        if (whole) {
            queue.group(actor, project, kind, key, "mine".equals(scope)).ifPresent(group -> group.units().stream().map(Unit::rootId)
                    .collect(Collectors.toCollection(LinkedHashSet::new)).forEach(wanted::add));
        } else if (roots != null) {
            roots.stream().map(ConsoleQueueController::uuid).filter(Objects::nonNull).forEach(wanted::add);
        }
        String back = "redirect:/console/workspace/queue?project=" + project + "&scope=" + ("mine".equals(scope) ? "mine" : "all");
        try {
            QueueService.Assigned done = queue.assign(actor, project, wanted, uuid(owner));
            redirect.addFlashAttribute("notice", messages.get("queue.assign.done", done.sets(), done.rows()));
            if (!done.refused().isEmpty()) {
                redirect.addFlashAttribute("error", messages.get("queue.assign.refused", done.refused().size(), done.refused().stream()
                        .map(r -> r.sku().isEmpty() ? "?" : r.sku()).limit(5).collect(Collectors.joining(", "))));
            }
        } catch (WorkspaceException e) {
            if ("forbidden".equals(e.code())) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN);
            }
            redirect.addFlashAttribute("error", messages.get("workspace.error." + e.code()));
        }
        return back;
    }

    // ------------------------------------------------------------------ what changing a group would touch

    @GetMapping("/queue/impact")
    public String impact(@AuthenticationPrincipal ConsoleUser user, @RequestParam("project") String projectText, @RequestParam("kind") String kindText,
                         @RequestParam("key") String key, @RequestParam(name = "scope", defaultValue = "all") String scope,
                         @RequestHeader(name = "HX-Request", required = false) String htmx, Model model, HttpServletResponse response) {
        noStore(response);
        Actor actor = actor(user);
        UUID project = project(actor, projectText);
        Kind kind = kind(kindText);
        boolean own = "mine".equals(scope);
        Group group = queue.group(actor, project, kind, key, own).orElse(null);
        model.addAttribute("impact", group == null ? null : scopeImpact(actor, project, group, own));
        model.addAttribute("bulkHref", group != null && kind.fixable() && queue.mayFix(actor, project, own)
                ? "/console/workspace/queue/bulk?" + QueueViews.query(project, kind, key, own) : null);
        model.addAttribute("title", messages.get("queue.impact.title"));
        return htmx != null ? "console/queue-fragments :: impact" : "console/workspace-queue-impact";
    }

    /** The impact of the listings of a group before any operation is chosen: what is touched, what an edit would mean for the review and the exports. */
    private QueueViews.ImpactView scopeImpact(Actor actor, UUID project, Group group, boolean own) {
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
        List<QueueStore.HitListing> hits = queue.targets(actor, project, group.kind(), group.key(), own);
        Map<UUID, Set<String>> fields = new LinkedHashMap<>();
        hits.forEach(hit -> fields.computeIfAbsent(hit.listingId(), id -> new LinkedHashSet<>()).add(hit.field()));
        List<UUID> sampleIds = fields.keySet().stream().limit(properties.sampleRows()).toList();
        Map<UUID, Listing> found = access.listings(actor, sampleIds);
        Map<UUID, SellerAccount> accounts = new LinkedHashMap<>();
        access.accounts(actor).forEach(a -> accounts.put(a.id(), a));
        Map<UUID, Template> templateOf = new LinkedHashMap<>();
        List<QueueViews.SampleRow> sample = new ArrayList<>();
        for (UUID id : sampleIds) {
            Listing listing = found.get(id);
            SellerAccount account = listing == null ? null : accounts.get(listing.accountId());
            if (account == null) {
                continue;
            }
            Template template = templateOf.computeIfAbsent(listing.templateId(), t -> templates.find(actor.clientId(), t).orElse(null));
            List<QueueViews.CellView> shown = new ArrayList<>();
            for (String field : fields.get(id)) {
                if (field != null && template != null) {
                    cells.locate(account.marketplace(), template, listing.data(), field)
                            .forEach(cell -> shown.add(new QueueViews.CellView(cell.header(), cell.textIn(listing.data()), null)));
                }
            }
            sample.add(new QueueViews.SampleRow(listing.sku(), account.name(), "/console/workspace/families/" + listing.id(), null, "note",
                    shown.stream().distinct().toList()));
        }
        int exported = exportedRows(actor.clientId(), fields.keySet());
        List<QueueViews.Figure> figures = List.of(views.figure("sets", units.size(), "note"), views.figure("rows", fields.size(), "note"),
                views.figure("children", group.children(), "note"), views.figure("back", back, back > 0 ? "caution" : "note"),
                views.figure("approve", approve, approve > 0 ? "caution" : "note"), views.figure("export", exported, exported > 0 ? "caution" : "note"));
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
        return new QueueViews.ImpactView(messages.get("queue.impact.headline", group.children(), units.size()), figures, views.statusLines(sets, rows), notes, sample);
    }

    private int exportedRows(UUID clientId, Set<UUID> ids) {
        return (int) listings.marks(clientId, ids).values().stream().filter(mark -> mark.exportedHash() != null).count();
    }

    // ------------------------------------------------------------------ where the console opens, and the count of the menu

    @PostMapping("/queue/start-page")
    public String startPage(@AuthenticationPrincipal ConsoleUser user, @RequestParam("start") String start, RedirectAttributes redirect) {
        queue.chooseStartPage(actor(user), start);
        redirect.addFlashAttribute("notice", messages.get("queue.start.saved"));
        return "redirect:/console/workspace/queue";
    }

    /** The number of open groups of the person, as plain text; the menu asks for it after the page. */
    @GetMapping(path = "/queue/badge", produces = MediaType.TEXT_PLAIN_VALUE)
    @ResponseBody
    public ResponseEntity<String> badge(@AuthenticationPrincipal ConsoleUser user) {
        int count = access.actor(user).map(queue::openFor).orElse(0);
        return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "private, max-age=" + Math.max(0, properties.badgeTtl().toSeconds())).body(String.valueOf(count));
    }

    // ------------------------------------------------------------------ the evidence

    @GetMapping("/evidence")
    public String evidence(@AuthenticationPrincipal ConsoleUser user, @RequestParam(name = "listing", required = false) String listing,
                           @RequestParam(name = "position", required = false) Integer position, @RequestParam(name = "hash", required = false) String hash,
                           @RequestParam(name = "project", required = false) String projectText, @RequestParam(name = "kind", required = false) String kindText,
                           @RequestParam(name = "key", required = false) String key, @RequestHeader(name = "HX-Request", required = false) String htmx,
                           Model model, HttpServletResponse response) {
        noStore(response);
        Actor actor = actor(user);
        QueueViews.EvidenceView view = null;
        try {
            EvidenceService.Evidence found;
            if (listing != null) {
                UUID id = uuid(listing);
                if (id == null || position == null) {
                    throw notFound();
                }
                found = evidence.of(actor, id, position, hash);
            } else {
                found = evidence.ofGroup(actor, project(actor, projectText), kind(kindText), key);
            }
            String[] lines = auditViews.sourceAndLevel(actor.clientId(), found.finding(), found.marketplace(), found.projectId());
            String sentence = found.message() == null ? null : auditViews.text(found.finding());
            view = views.evidence(found, lines[0], lines[1], sentence, roles.emails(actor.clientId()));
        } catch (WorkspaceException e) {
            if (WorkspaceException.UNKNOWN_LISTING.equals(e.code())) {
                throw notFound();
            }
        }
        model.addAttribute("evidence", view);
        model.addAttribute("title", view == null ? messages.get("evidence.heading") : view.title());
        return htmx != null ? "console/queue-fragments :: evidence" : "console/workspace-evidence";
    }

    // ------------------------------------------------------------------ the figures of two changes that exist already

    @PostMapping("/queue/watchlist-impact")
    public String watchlistImpact(@AuthenticationPrincipal ConsoleUser user, @RequestParam("project") String projectText,
                                  @RequestParam(name = "account", required = false) String account, @RequestParam(name = "mark", defaultValue = "") String mark,
                                  @RequestParam(name = "aliases", defaultValue = "") String aliases,
                                  @RequestHeader(name = "HX-Request", required = false) String htmx, Model model, HttpServletResponse response) {
        noStore(response);
        Actor actor = actor(user);
        UUID project = project(actor, projectText);
        model.addAttribute("title", messages.get("impact.watch.title"));
        List<Choice> accounts = new ArrayList<>();
        try {
            ChangeImpact.WatchImpact found = impacts.watchlist(actor, project, uuid(account), mark, WatchlistTable.aliases(aliases));
            if (found.tooMany()) {
                access.accounts(actor).stream().filter(a -> project.equals(a.projectId())).forEach(a -> accounts.add(new Choice(a.id().toString(), a.name())));
            }
            model.addAttribute("impact", watchView(found));
            model.addAttribute("impactError", null);
        } catch (WorkspaceException e) {
            if (WorkspaceException.UNKNOWN_LISTING.equals(e.code())) {
                throw notFound();
            }
            if ("forbidden".equals(e.code())) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN);
            }
            model.addAttribute("impact", null);
            model.addAttribute("impactError", messages.get("workspace.error." + e.code()));
        }
        model.addAttribute("narrowAccounts", accounts);
        return htmx != null ? "console/queue-fragments :: changeImpact" : "console/workspace-queue-impact";
    }

    private QueueViews.ImpactView watchView(ChangeImpact.WatchImpact found) {
        if (found.alreadyListed()) {
            return new QueueViews.ImpactView(messages.get("impact.watch.listed", found.mark()), List.of(), List.of(), List.of(), List.of());
        }
        if (found.tooMany()) {
            return new QueueViews.ImpactView(messages.get("impact.watch.toomany", found.inProject(), properties.previewMaxListings()), List.of(), List.of(),
                    List.of(messages.get("impact.watch.narrow")), List.of());
        }
        List<QueueViews.Figure> figures = List.of(views.figure("new_risk", found.newRisk(), found.newRisk() > 0 ? "severe" : "note"),
                views.figure("never_audited", found.neverAudited(), "note"), views.figure("sets", found.sets(), "note"),
                views.figure("children", found.children(), "note"));
        List<String> notes = new ArrayList<>();
        notes.add(messages.get("impact.watch.note.read", found.inProject()));
        notes.add(messages.get("impact.watch.note.after"));
        List<QueueViews.SampleRow> sample = found.sample().stream().map(hit -> new QueueViews.SampleRow(hit.sku(), hit.accountName(),
                "/console/workspace/families/" + hit.listingId(), auditViews.fieldLabel(hit.field()), "caution", List.of())).toList();
        return new QueueViews.ImpactView(messages.get("impact.watch.headline", found.mark(), found.newRisk(), found.sets()), figures,
                views.statusLines(found.setsByExposure(), found.rowsByExposure()), notes, sample);
    }

    @PostMapping("/queue/rule-impact")
    public String ruleImpact(@AuthenticationPrincipal ConsoleUser user, @RequestParam("project") String projectText, @RequestParam("rule") String ruleKey,
                             @RequestParam("level") String level, @RequestHeader(name = "HX-Request", required = false) String htmx, Model model,
                             HttpServletResponse response) {
        noStore(response);
        Actor actor = actor(user);
        UUID project = project(actor, projectText);
        model.addAttribute("title", messages.get("impact.rule.title"));
        model.addAttribute("narrowAccounts", List.of());
        try {
            ChangeImpact.RuleImpact found = impacts.rule(actor, project, ruleKey, level);
            List<QueueViews.Figure> figures = List.of(views.figure("changing", found.changing(), found.changing() > 0 ? "caution" : "note"),
                    views.figure("listings", found.listings(), "note"), views.figure("sets", found.sets(), "note"),
                    views.figure("held", found.newlyHeld(), found.newlyHeld() > 0 ? "severe" : "note"), views.figure("released", found.released(), "note"));
            List<String> notes = new ArrayList<>();
            if (found.offNow()) {
                notes.add(messages.get("impact.rule.note.off"));
            }
            notes.add(messages.get("impact.rule.note.after"));
            model.addAttribute("impact", new QueueViews.ImpactView(messages.get("impact.rule.headline", views.ruleName(found.entry().ruleId()),
                    messages.get("rules.level." + found.from().code()), messages.get("rules.level." + found.to().code()), found.changing()), figures, List.of(),
                    notes, List.of()));
            model.addAttribute("impactError", null);
        } catch (WorkspaceException e) {
            if (WorkspaceException.UNKNOWN_LISTING.equals(e.code())) {
                throw notFound();
            }
            if ("forbidden".equals(e.code())) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN);
            }
            model.addAttribute("impact", null);
            model.addAttribute("impactError", messages.getOrDefault("project.error." + e.code(), messages.getOrDefault("workspace.error." + e.code(), e.code())));
        }
        return htmx != null ? "console/queue-fragments :: changeImpact" : "console/workspace-queue-impact";
    }
}
