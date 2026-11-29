package com.thanhdatpb.listingguard.api.console.project;

import com.thanhdatpb.listingguard.api.console.ConsoleAccount;
import com.thanhdatpb.listingguard.api.console.ConsoleAccountRepository;
import com.thanhdatpb.listingguard.api.console.ConsoleDates;
import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
import com.thanhdatpb.listingguard.api.console.ConsoleUser;
import com.thanhdatpb.listingguard.api.console.FindingSources;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.profile.RuleCatalog;
import com.thanhdatpb.listingguard.api.workspace.profile.RuleEntry;
import com.thanhdatpb.listingguard.api.workspace.profile.RuleLevel;
import com.thanhdatpb.listingguard.api.workspace.profile.RuleProfileService;
import com.thanhdatpb.listingguard.api.workspace.profile.RuleProfileStore;
import com.thanhdatpb.listingguard.api.workspace.profile.RuleProfilesEnabled;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectAccess;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectAccess.Scope;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.Project;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.ProjectException;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectPermissions.Operation;
import jakarta.servlet.http.HttpServletResponse;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/**
 * "Hồ sơ rule" (ADR-067 §8): the level of every rule in one project, the allowlist of trademark marks and the history. A lead runs the page for their
 * own project, an OWNER for every project; a project the person may not see is a 404, one they see and may not manage is a 403. The page exists
 * only while the rule profiles are on. Every value is printed with {@code th:text}; every sentence is a VI/EN message.
 */
@Controller
@RequestMapping("/console/rule-profile")
@ConditionalOnProperty(prefix = "listing-guard.console", name = "enabled", havingValue = "true")
@RuleProfilesEnabled
public class ConsoleRuleProfileController {

    /** A choice of the level select: the code and its word. */
    public record Choice(String code, String label) {
    }

    /** One line of the table of rules. */
    public record RuleView(String key, String ruleId, String name, String market, String kind, String source, String base, String levelCode, String level,
                           String reason, String defaultNote, List<Choice> choices, boolean locked, long occurrences, String rate, boolean review) {
    }

    public record AllowView(UUID id, String mark, String reason, String by, String at, boolean active, String removedBy, String removedAt) {
    }

    public record EventView(String at, String by, String kind, String what, String change, String reason, int version) {
    }

    private final WorkspaceAccess access;
    private final ProjectAccess rules;
    private final RuleProfileService service;
    private final RuleCatalog catalog;
    private final ConsoleMessages messages;
    private final ConsoleAccountRepository people;
    private final FindingSources sources;

    public ConsoleRuleProfileController(WorkspaceAccess access, ProjectAccess rules, RuleProfileService service, RuleCatalog catalog, ConsoleMessages messages,
                                        ConsoleAccountRepository people, FindingSources sources) {
        this.access = access;
        this.rules = rules;
        this.service = service;
        this.catalog = catalog;
        this.messages = messages;
        this.people = people;
        this.sources = sources;
    }

    private Actor actor(ConsoleUser user) {
        return access.actor(user).orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN));
    }

    private Scope scope(Actor actor, String project) {
        try {
            return ManagedScope.of(rules, actor, project, Operation.MANAGE_RULE_PROFILE).orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN));
        } catch (ProjectException e) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
    }

    /** The project a change is for: exactly the one named, never another that the picker would fall back to (403 when the person may not manage it). */
    private UUID target(Actor actor, String project) {
        UUID id = scope(actor, project).selected();
        if (!id.toString().equalsIgnoreCase(project == null ? "" : project.strip())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        return id;
    }

    private String level(RuleLevel level) {
        return messages.get("rules.level." + level.code());
    }

    private String market(String market) {
        return RuleCatalog.ANY.equals(market) ? messages.get("rules.market.any") : market.charAt(0) + market.substring(1).toLowerCase(Locale.ROOT);
    }

    private String sourceOf(RuleEntry entry) {
        return switch (entry.kind()) {
            case INTERNAL -> messages.get("rules.source.internal");
            case TRADEMARK -> messages.get("rules.kind.trademark");
            case TEMPLATE -> messages.get("rules.source.template");
            case PLATFORM -> {
                String line = sources.listingRule(entry.marketplace(), entry.ruleId());
                // the column before says "Marketplace policy": here only where the number comes from
                yield line == null ? "—" : line;
            }
        };
    }

    @GetMapping
    public String page(@AuthenticationPrincipal ConsoleUser user, @RequestParam(name = "project", required = false) String project,
                       @RequestParam(name = "market", defaultValue = "") String market, @RequestParam(name = "review", defaultValue = "") String review,
                       Model model, HttpServletResponse response) {
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        Actor actor = actor(user);
        Scope scope = scope(actor, project);
        UUID projectId = scope.selected();
        RuleProfileService.Page data;
        try {
            data = service.page(actor, projectId);
        } catch (ProjectException e) {
            throw new ResponseStatusException("forbidden".equals(e.code()) ? HttpStatus.FORBIDDEN : HttpStatus.NOT_FOUND);
        }
        boolean onlyReview = "on".equals(review) || "true".equals(review);
        String wanted = market.strip().toUpperCase(Locale.ROOT);
        List<RuleView> shown = new ArrayList<>();
        List<RuleView> trademark = new ArrayList<>();
        for (RuleProfileService.Row row : data.rows()) {
            RuleEntry entry = row.entry();
            // a rule of no marketplace ruleset (the scanner's, the comparison of a clone) is shown under every filter
            if (!wanted.isEmpty() && !wanted.equals(entry.marketplace()) && !RuleCatalog.ANY.equals(entry.marketplace())) {
                continue;
            }
            if (onlyReview && !row.review()) {
                continue;
            }
            String name = messages.getOrDefault("rules.name." + entry.ruleId(), entry.ruleId());
            String rate = row.rate() == null ? messages.get("rules.rate.none")
                    : messages.get("rules.rate", String.valueOf(Math.round(row.rate() * 100)), String.valueOf(row.verdicts()))
                    // ADR-068 §5: how many of the verdicts were given on a finding in the workspace (only when there are)
                    + (row.fromWorkspace() > 0 ? messages.get("rules.rate.workspace", String.valueOf(row.fromWorkspace())) : "");
            if (entry.locked()) {
                trademark.add(new RuleView(entry.key(), entry.ruleId(), name, market(entry.marketplace()), messages.get("rules.kind.trademark"), sourceOf(entry),
                        messages.get("rules.level.scanner"), "", messages.get("rules.level.scanner"), null, messages.get("rules.locked.why"), List.of(), true,
                        row.occurrences(), rate, false));
                continue;
            }
            List<Choice> choices = new ArrayList<>();
            for (RuleLevel candidate : RuleLevel.values()) {
                if (entry.allows(candidate)) {
                    choices.add(new Choice(candidate.name(), level(candidate)));
                }
            }
            var effective = row.effective();
            String note = effective.defaultWhy() == null ? null : messages.get("rules.why." + effective.defaultWhy());
            shown.add(new RuleView(entry.key(), entry.ruleId(), name, market(entry.marketplace()),
                    messages.get(entry.kind() == RuleEntry.Kind.INTERNAL ? "rules.kind.internal"
                            : entry.kind() == RuleEntry.Kind.TEMPLATE ? "rules.kind.template" : "rules.kind.platform"), sourceOf(entry), level(entry.base()),
                    effective.level().name(), level(effective.level()), effective.reason(), note, choices, false, row.occurrences(), rate, row.review()));
        }
        Map<UUID, String> emails = emails(data);
        List<AllowView> allowed = new ArrayList<>();
        for (RuleProfileStore.AllowRow row : data.allowed()) {
            allowed.add(new AllowView(row.id(), row.markLabel(), row.reason(), emails.getOrDefault(row.createdBy(), "—"), ConsoleDates.dateTime(messages, row.createdAt()),
                    row.active(), row.removedBy() == null ? "" : emails.getOrDefault(row.removedBy(), "—"),
                    row.removedAt() == null ? "" : ConsoleDates.dateTime(messages, row.removedAt())));
        }
        List<EventView> events = new ArrayList<>();
        for (RuleProfileStore.EventRow row : data.events()) {
            String what = row.ruleKey() != null ? messages.getOrDefault("rules.name." + row.ruleKey().substring(row.ruleKey().lastIndexOf(':') + 1), row.ruleKey())
                    : row.markLabel() == null ? "" : row.markLabel();
            String change = row.from() != null && row.to() != null ? messages.get("rules.history.change", level(row.from()), level(row.to())) : "";
            events.add(new EventView(ConsoleDates.dateTime(messages, row.at()), emails.getOrDefault(row.by(), "—"),
                    messages.get("rules.event." + row.kind().name().toLowerCase(Locale.ROOT)), what, change, row.reason() == null ? "" : row.reason(), row.version()));
        }
        List<String[]> copySources = new ArrayList<>();
        for (Project candidate : scope.projects()) {
            if (!candidate.id().equals(projectId)) {
                copySources.add(new String[] {candidate.id().toString(), ProjectViews.label(messages, candidate)});
            }
        }
        ProjectViews.fill(model, scope, "/console/rule-profile", messages, false);
        model.addAttribute("projectId", projectId);
        model.addAttribute("projectName", scope.selectedProject().map(Project::name).orElse(""));
        model.addAttribute("version", data.version());
        model.addAttribute("rules", shown);
        model.addAttribute("trademark", trademark);
        model.addAttribute("allowed", allowed);
        model.addAttribute("events", events);
        model.addAttribute("copySources", copySources);
        model.addAttribute("market", wanted);
        model.addAttribute("onlyReview", onlyReview);
        model.addAttribute("occurrenceDays", data.occurrenceDays());
        model.addAttribute("feedbackDays", data.feedbackDays());
        model.addAttribute("threshold", Math.round(data.threshold() * 100));
        model.addAttribute("minVerdicts", data.minVerdicts());
        model.addAttribute("reasonMax", RuleProfileService.REASON_MAX);
        model.addAttribute("markMax", RuleProfileService.MARK_MAX);
        model.addAttribute("scopeKeep", Map.of());
        return "console/rule-profile";
    }

    private Map<UUID, String> emails(RuleProfileService.Page data) {
        List<UUID> ids = new ArrayList<>();
        data.allowed().forEach(row -> {
            ids.add(row.createdBy());
            ids.add(row.removedBy());
        });
        data.events().forEach(row -> ids.add(row.by()));
        Map<UUID, String> emails = new HashMap<>();
        people.findAllById(ids.stream().filter(java.util.Objects::nonNull).distinct().toList()).forEach((ConsoleAccount person) -> emails.put(person.getId(), person.getEmail()));
        return emails;
    }

    // ------------------------------------------------------------------ changes

    private String back(UUID project) {
        return "redirect:/console/rule-profile?project=" + project;
    }

    private String done(RedirectAttributes redirect, UUID project, Runnable action, String notice) {
        try {
            action.run();
            redirect.addFlashAttribute("notice", messages.get(notice));
        } catch (ProjectException e) {
            if ("not-found".equals(e.code()) || "forbidden".equals(e.code())) {
                throw new ResponseStatusException("forbidden".equals(e.code()) ? HttpStatus.FORBIDDEN : HttpStatus.NOT_FOUND);
            }
            redirect.addFlashAttribute("error", messages.get("project.error." + e.code()));
        }
        return back(project);
    }

    @PostMapping("/level")
    public String level(@AuthenticationPrincipal ConsoleUser user, @RequestParam String project, @RequestParam String rule, @RequestParam String level,
                        @RequestParam(defaultValue = "") String reason, RedirectAttributes redirect) {
        Actor actor = actor(user);
        UUID id = target(actor, project);
        return done(redirect, id, () -> service.setLevel(actor, id, rule, level, reason), "rules.saved");
    }

    @PostMapping("/allow")
    public String allow(@AuthenticationPrincipal ConsoleUser user, @RequestParam String project, @RequestParam String mark,
                        @RequestParam(defaultValue = "") String reason, RedirectAttributes redirect) {
        Actor actor = actor(user);
        UUID id = target(actor, project);
        return done(redirect, id, () -> service.addAllowed(actor, id, mark, reason), "rules.allow.added");
    }

    @PostMapping("/allow/remove")
    public String remove(@AuthenticationPrincipal ConsoleUser user, @RequestParam String project, @RequestParam UUID entry,
                         @RequestParam(defaultValue = "") String reason, RedirectAttributes redirect) {
        Actor actor = actor(user);
        UUID id = target(actor, project);
        return done(redirect, id, () -> service.removeAllowed(actor, id, entry, reason), "rules.allow.removed.notice");
    }

    @PostMapping("/copy")
    public String copy(@AuthenticationPrincipal ConsoleUser user, @RequestParam String project, @RequestParam UUID source,
                       @RequestParam(defaultValue = "") String reason, RedirectAttributes redirect) {
        Actor actor = actor(user);
        UUID id = target(actor, project);
        return done(redirect, id, () -> service.copyFrom(actor, id, source, reason), "rules.copied");
    }
}
