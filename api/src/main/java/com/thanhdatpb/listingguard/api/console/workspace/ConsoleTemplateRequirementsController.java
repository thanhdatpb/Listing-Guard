package com.thanhdatpb.listingguard.api.console.workspace;

import com.thanhdatpb.listingguard.api.console.ConsoleAccountRoles;
import com.thanhdatpb.listingguard.api.console.ConsoleDates;
import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
import com.thanhdatpb.listingguard.api.console.ConsoleUser;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Template;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.TemplateColumn;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.WorkspaceException;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTemplates;
import com.thanhdatpb.listingguard.api.workspace.requirements.RequirementModels;
import com.thanhdatpb.listingguard.api.workspace.requirements.RequirementModels.Row;
import com.thanhdatpb.listingguard.api.workspace.requirements.RequirementModels.Snapshot;
import com.thanhdatpb.listingguard.api.workspace.requirements.RequirementModels.Status;
import com.thanhdatpb.listingguard.api.workspace.requirements.TemplateRequirementService;
import com.thanhdatpb.listingguard.api.workspace.requirements.TemplateRequirementsConsoleEnabled;
import com.thanhdatpb.listingguard.workspace.sheets.TemplateRequirements.Level;
import jakarta.servlet.http.HttpServletResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/**
 * The tab "Yêu cầu của template" of an Amazon template (ADR-071 §7): how much of the template file was read, what each column requires and where that comes from,
 * the lists of valid values, the marks made by hand, and the history. Everybody who sees the account reads it; a person who manages the account's templates (an
 * ADMIN, or a LEAD or OWNER with the projects on) reads the file again and marks a column. An account the person may not see is a 404, a template of another client
 * too; a person who sees it and may not manage it gets a 403 on a change. The page exists only while the requirements are on. Every value is printed with
 * {@code th:text}; every sentence is a VI/EN message.
 */
@Controller
@RequestMapping("/console/workspace/templates/{id}/requirements")
@TemplateRequirementsConsoleEnabled
public class ConsoleTemplateRequirementsController {

    /** The rows of the table on one page. */
    static final int PAGE_SIZE = 50;
    private static final int HISTORY = 20;
    private static final List<String> FILTERS = List.of("REQUIRED", "CONDITIONAL", "RECOMMENDED", "OPTIONAL", "UNCLEAR");

    /** One column of the table. {@code levelCode} is REQUIRED, CONDITIONAL, RECOMMENDED, OPTIONAL or NONE (the file does not say, or says a word that is not a level). */
    public record RowView(String key, int index, String letters, String header, String label, String levelCode, String levelLabel, String chip, String raw,
                          String sourceCode, String sourceLabel, int listSize, String listPreview, boolean parent, boolean manual, boolean needsConfirm, String reason,
                          String by, String listSource) {
    }

    /** What the bar says. */
    public record CoverageView(String state, String stateLabel, int total, int fromFile, int byHand, int unclear, int lists, String text, List<String> notes,
                               List<String> unmatchedNames, String definitionSheet, String readAt) {
    }

    /** A tab of the component {@code tabs}: its words, its address and, when it has one, a count. */
    public record Tab(String label, String href, Long count) {
    }

    public record EventView(String at, String by, String kind, String column, String change, String reason, int version) {
    }

    private final WorkspaceAccess access;
    private final WorkspaceTemplates templates;
    private final TemplateRequirementService service;
    private final ConsoleMessages messages;
    private final ConsoleAccountRoles roles;

    public ConsoleTemplateRequirementsController(WorkspaceAccess access, WorkspaceTemplates templates, TemplateRequirementService service, ConsoleMessages messages,
                                                 ConsoleAccountRoles roles) {
        this.access = access;
        this.templates = templates;
        this.service = service;
        this.messages = messages;
        this.roles = roles;
    }

    private Actor actor(ConsoleUser user) {
        return access.actor(user).orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN));
    }

    private Template template(Actor actor, UUID id) {
        Template template = templates.find(actor.clientId(), id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        if (!TemplateRequirementService.applies(template) || access.account(actor, template.accountId()).isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        return template;
    }

    // ------------------------------------------------------------------ the page

    @GetMapping
    public String page(@AuthenticationPrincipal ConsoleUser user, @PathVariable UUID id, @RequestParam(name = "level", defaultValue = "") String level,
                       @RequestParam(name = "page", defaultValue = "0") int page, Model model, HttpServletResponse response) {
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        Actor actor = actor(user);
        Template template = template(actor, id);
        SellerAccount account = access.account(actor, template.accountId()).orElseThrow();
        boolean manage = access.canManage(actor, account.id());
        Snapshot snapshot = service.fresh(actor.clientId(), id).orElse(null);
        Map<UUID, String> emails = roles.emails(actor.clientId());
        String filter = FILTERS.contains(level.strip().toUpperCase(Locale.ROOT)) ? level.strip().toUpperCase(Locale.ROOT) : "";

        List<RowView> all = new ArrayList<>();
        for (TemplateColumn column : template.columns()) {
            all.add(view(template, column, snapshot == null ? null : snapshot.row(column.key()), snapshot, emails));
        }
        List<RowView> matching = all.stream().filter(r -> filter.isEmpty() || (filter.equals("UNCLEAR") ? r.levelCode().equals("NONE") : r.levelCode().equals(filter))).toList();
        int pages = Math.max(1, (matching.size() + PAGE_SIZE - 1) / PAGE_SIZE);
        int current = Math.min(Math.max(0, page), pages - 1);
        List<RowView> shown = matching.subList(current * PAGE_SIZE, Math.min(matching.size(), (current + 1) * PAGE_SIZE));

        model.addAttribute("template", template);
        model.addAttribute("account", account);
        model.addAttribute("manage", manage);
        model.addAttribute("hasFile", template.hasFile());
        model.addAttribute("snapshot", snapshot);
        model.addAttribute("status", snapshot == null ? "NEVER" : snapshot.coverage().status().name());
        model.addAttribute("hasDefinition", snapshot != null && snapshot.coverage().hasDefinition());
        model.addAttribute("coverage", snapshot == null ? null : coverage(all, snapshot));
        model.addAttribute("rows", shown);
        model.addAttribute("matching", matching.size());
        model.addAttribute("total", all.size());
        model.addAttribute("pageNumber", current);
        model.addAttribute("pages", pages);
        model.addAttribute("filter", filter);
        model.addAttribute("filtered", !filter.isEmpty());
        model.addAttribute("pageSize", PAGE_SIZE);
        String base = "/console/workspace/templates/" + id + "/requirements";
        model.addAttribute("baseHref", base);
        model.addAttribute("prevHref", base + "?level=" + filter + "&page=" + (current - 1));
        model.addAttribute("nextHref", base + "?level=" + filter + "&page=" + (current + 1));
        model.addAttribute("shownText", messages.get("tplreq.shown", String.valueOf(shown.size()), String.valueOf(matching.size())));
        model.addAttribute("listings", service.listingCount(actor.clientId(), id));
        model.addAttribute("pending", all.stream().filter(RowView::needsConfirm).toList());
        model.addAttribute("pendingVersion", snapshot == null ? 0 : snapshot.rows().values().stream().filter(Row::needsConfirm).map(Row::carriedFrom)
                .filter(java.util.Objects::nonNull).findFirst().orElse(0));
        model.addAttribute("history", snapshot == null ? List.of() : events(actor, id, emails));
        model.addAttribute("reasonMax", TemplateRequirementService.REASON_MAX);
        model.addAttribute("levelChoices", List.of(new String[] {"REQUIRED", level(Level.REQUIRED)}, new String[] {"CONDITIONAL", level(Level.CONDITIONAL)},
                new String[] {"RECOMMENDED", level(Level.RECOMMENDED)}, new String[] {"OPTIONAL", level(Level.OPTIONAL)}));
        model.addAttribute("filterChoices", List.of(new String[] {"", messages.get("tplreq.filter.all")}, new String[] {"REQUIRED", level(Level.REQUIRED)},
                new String[] {"CONDITIONAL", level(Level.CONDITIONAL)}, new String[] {"RECOMMENDED", level(Level.RECOMMENDED)},
                new String[] {"OPTIONAL", level(Level.OPTIONAL)}, new String[] {"UNCLEAR", messages.get("tplreq.level.none")}));
        List<Tab> tabs = new ArrayList<>();
        tabs.add(new Tab(messages.get("tplreq.tab.columns"), "/console/workspace/accounts", null));
        tabs.add(new Tab(messages.get("tplreq.tab.requirements"), base, null));
        model.addAttribute("tabs", tabs);
        model.addAttribute("tabsCurrent", base);
        model.addAttribute("title", messages.get("tplreq.title"));
        model.addAttribute("templateName", template.sourceFileName() == null ? messages.get("tplreq.nofilename") : template.sourceFileName());
        return "console/workspace-template-requirements";
    }

    private String level(Level level) {
        return messages.get("tplreq.level." + level.name().toLowerCase(Locale.ROOT));
    }

    private RowView view(Template template, TemplateColumn column, Row row, Snapshot snapshot, Map<UUID, String> emails) {
        // the label is the cell above the field names, when the template has a row there
        String label = "";
        if (template.fieldRow() >= 2 && template.headerRows().size() >= template.fieldRow() - 1) {
            List<String> above = template.headerRows().get(template.fieldRow() - 2);
            label = column.index() < above.size() && above.get(column.index()) != null ? above.get(column.index()).strip() : "";
        }
        Level level = row == null ? null : row.level();
        boolean known = level != null && level != Level.UNKNOWN;
        String code = known ? level.name() : "NONE";
        String chip = !known ? "warning" : level == Level.REQUIRED || level == Level.CONDITIONAL ? "info" : "neutral";
        String source = row == null || level == null && !row.manual() ? "NONE" : row.manual() ? "MANUAL" : "READ";
        List<String> values = row == null || row.validValues() == null ? List.of() : row.validValues();
        String raw = row == null || row.rawText() == null ? "" : row.rawText();
        String by = row == null || !row.manual() || row.updatedBy() == null ? "" : emails.getOrDefault(row.updatedBy(), "—");
        return new RowView(column.key(), column.index(), WorkspaceTemplates.letters(column.index()), column.header() == null || column.header().isBlank() ? column.key() : column.header(),
                label, code, known ? level(level) : messages.get("tplreq.level.none"), chip, raw, source, messages.get("tplreq.source." + source.toLowerCase(Locale.ROOT)),
                values.size(), String.join(", ", values.stream().limit(5).toList()) + (values.size() > 5 ? ", …" : ""), row != null && row.appliesToParent(),
                row != null && row.manual(), row != null && row.needsConfirm(), row == null ? null : row.reason(), by,
                row == null || row.valuesSource() == null ? "" : messages.get("tplreq.list." + row.valuesSource().name().toLowerCase(Locale.ROOT),
                        row.valuesSheet() == null ? "—" : row.valuesSheet()));
    }

    private CoverageView coverage(List<RowView> all, Snapshot snapshot) {
        RequirementModels.Coverage c = snapshot.coverage();
        int total = all.size();
        int fromFile = (int) snapshot.rows().values().stream().filter(r -> r.fileLevel() != null && r.fileLevel() != Level.UNKNOWN).count();
        int byHand = (int) all.stream().filter(RowView::manual).count();
        int unclear = (int) all.stream().filter(r -> r.levelCode().equals("NONE")).count();
        List<String> notes = new ArrayList<>();
        for (String code : c.unreadableLists()) {
            int colon = code.indexOf(':');
            String kind = colon < 0 ? code : code.substring(0, colon);
            String arg = colon < 0 ? "" : code.substring(colon + 1);
            notes.add(messages.get("tplreq.unreadable." + kind.toLowerCase(Locale.ROOT), arg));
        }
        String state = c.status() != Status.READ ? "none" : unclear == 0 && notes.isEmpty() && total > 0 ? "complete" : "partial";
        String stateLabel = messages.get("tplreq.state." + state);
        String text = messages.get("tplreq.coverage.bar", String.valueOf(fromFile), String.valueOf(total), String.valueOf(unclear));
        return new CoverageView(state, stateLabel, total, fromFile, byHand, unclear, c.withList(), text, notes, c.unmatchedNames(), c.definitionSheet(),
                c.readAt() == null ? "" : ConsoleDates.dateTime(messages, c.readAt()));
    }

    private List<EventView> events(Actor actor, UUID templateId, Map<UUID, String> emails) {
        List<EventView> views = new ArrayList<>();
        for (RequirementModels.Event event : service.history(actor.clientId(), templateId, HISTORY)) {
            String change = event.from() != null || event.to() != null
                    ? messages.get("tplreq.history.change", event.from() == null ? "—" : level(event.from()), event.to() == null ? "—" : level(event.to())) : "";
            views.add(new EventView(ConsoleDates.dateTime(messages, event.at()), event.by() == null ? "" : emails.getOrDefault(event.by(), "—"),
                    messages.get("tplreq.event." + event.kind().toLowerCase(Locale.ROOT)), event.columnKey() == null ? "" : event.columnKey(), change,
                    event.reason() == null ? "" : event.reason(), event.version()));
        }
        return views;
    }

    // ------------------------------------------------------------------ changes

    private String back(UUID id, String level) {
        return "redirect:/console/workspace/templates/" + id + "/requirements" + (level == null || level.isBlank() ? "" : "?level=" + level.strip());
    }

    /** Runs a change: a refusal of the person (no right, no such template) is a 403 or a 404, a mistake in the form is a message back on the page. */
    private String done(RedirectAttributes redirect, UUID id, String level, java.util.function.Supplier<String> action) {
        try {
            redirect.addFlashAttribute("notice", action.get());
        } catch (WorkspaceException e) {
            if ("template.unknown".equals(e.code())) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND);
            }
            if ("forbidden".equals(e.code())) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN);
            }
            redirect.addFlashAttribute("error", messages.get("workspace.error." + e.code()));
        }
        return back(id, level);
    }

    private String outcome(String key, TemplateRequirementService.Outcome outcome, String... args) {
        String listings = String.valueOf(outcome.listings());
        List<String> all = new ArrayList<>(List.of(args));
        all.add(listings);
        return messages.get(key, all.toArray());
    }

    @PostMapping("/refresh")
    public String refresh(@AuthenticationPrincipal ConsoleUser user, @PathVariable UUID id, RedirectAttributes redirect) {
        Actor actor = actor(user);
        template(actor, id);
        return done(redirect, id, null, () -> outcome("tplreq.notice.refreshed", service.refresh(actor, id)));
    }

    @PostMapping("/mark")
    public String mark(@AuthenticationPrincipal ConsoleUser user, @PathVariable UUID id, @RequestParam String column, @RequestParam String level,
                       @RequestParam(name = "parent", defaultValue = "") String parent, @RequestParam(defaultValue = "") String reason,
                       @RequestParam(name = "filter", defaultValue = "") String filter, RedirectAttributes redirect) {
        Actor actor = actor(user);
        template(actor, id);
        Level chosen;
        try {
            chosen = Level.valueOf(level.strip().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            chosen = null;
        }
        Level finalLevel = chosen;
        return done(redirect, id, filter, () -> outcome("tplreq.notice.marked", service.mark(actor, id, column, finalLevel, "on".equals(parent) || "true".equals(parent), reason),
                column, finalLevel == null ? "" : level(finalLevel)));
    }

    @PostMapping("/clear")
    public String clear(@AuthenticationPrincipal ConsoleUser user, @PathVariable UUID id, @RequestParam String column, @RequestParam(defaultValue = "") String reason,
                        @RequestParam(name = "filter", defaultValue = "") String filter, RedirectAttributes redirect) {
        Actor actor = actor(user);
        template(actor, id);
        return done(redirect, id, filter, () -> outcome("tplreq.notice.cleared", service.clear(actor, id, column, reason), column));
    }

    @PostMapping("/confirm")
    public String confirm(@AuthenticationPrincipal ConsoleUser user, @PathVariable UUID id, RedirectAttributes redirect) {
        Actor actor = actor(user);
        template(actor, id);
        return done(redirect, id, null, () -> messages.get("tplreq.notice.confirmed", String.valueOf(service.confirm(actor, id, null))));
    }
}
