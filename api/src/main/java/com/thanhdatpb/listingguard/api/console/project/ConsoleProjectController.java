package com.thanhdatpb.listingguard.api.console.project;

import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
import com.thanhdatpb.listingguard.api.console.ConsoleUser;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectAccess;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.Project;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.ProjectException;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectService;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectSettings;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectStore;
import jakarta.servlet.http.HttpServletResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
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
 * The projects of the client (ADR-066): the list, a new project, one project's record and its settings. It is the page of an OWNER and of an ADMIN;
 * a project that the reader may not see is a 404, and anything a person may not do is a 403. The controller exists only while the projects are on.
 * Every value is printed with {@code th:text}; every sentence is a VI/EN message.
 */
@Controller
@RequestMapping("/console/projects")
@ConditionalOnProperty(prefix = "listing-guard.console", name = "enabled", havingValue = "true")
@com.thanhdatpb.listingguard.api.workspace.project.ProjectsEnabled
public class ConsoleProjectController {

    /** A line of the list. */
    public record Row(UUID id, String name, String code, String description, boolean enabled, long accounts, long brands, long members) {
    }

    /** One setting of a project, with the value it has now and the choices of an ENUM (value and label). */
    public record SettingRow(String key, String type, String value, String label, String hint, List<String[]> options) {
    }

    private final WorkspaceAccess access;
    private final ProjectAccess rules;
    private final ProjectService projects;
    private final ProjectStore store;
    private final ConsoleMessages messages;

    /** Whether the review (ADR-072) exists: only then does the page offer to switch it off for a project. */
    private boolean reviewExists;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setReview(org.springframework.beans.factory.ObjectProvider<com.thanhdatpb.listingguard.api.workspace.review.ReviewTransitions> review) {
        this.reviewExists = review.getIfAvailable() != null;
    }

    /** Whether the dashboards (ADR-074) exist: only then does the page offer to hide the figures of each person. */
    private boolean boardsExist;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setBoards(org.springframework.beans.factory.ObjectProvider<com.thanhdatpb.listingguard.api.workspace.dashboard.DashboardReader> boards) {
        this.boardsExist = boards.getIfAvailable() != null;
    }

    private List<ProjectSettings.Definition> shownSettings() {
        List<ProjectSettings.Definition> shown = new ArrayList<>();
        if (reviewExists) {
            shown.add(ProjectSettings.REVIEW_REQUIRED_DEFINITION);
        }
        shown.addAll(ProjectSettings.all());
        if (boardsExist) {
            shown.add(ProjectSettings.DASHBOARD_PEOPLE_DEFINITION);
        }
        return shown;
    }

    public ConsoleProjectController(WorkspaceAccess access, ProjectAccess rules, ProjectService projects, ProjectStore store, ConsoleMessages messages) {
        this.access = access;
        this.rules = rules;
        this.projects = projects;
        this.store = store;
        this.messages = messages;
    }

    /** Set only while the SKU patterns are on (ADR-070): the page of a project then links to the page of its patterns. */
    private org.springframework.beans.factory.ObjectProvider<com.thanhdatpb.listingguard.api.workspace.sku.SkuPatterns> skuPatterns;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setSkuPatterns(org.springframework.beans.factory.ObjectProvider<com.thanhdatpb.listingguard.api.workspace.sku.SkuPatterns> skuPatterns) {
        this.skuPatterns = skuPatterns;
    }

    private Actor actor(ConsoleUser user) {
        Actor actor = access.actor(user).orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN));
        if (!ProjectService.mayCreate(actor)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        return actor;
    }

    private static void noStore(HttpServletResponse response) {
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
    }

    private static UUID uuid(String text) {
        try {
            return text == null || text.isBlank() ? null : UUID.fromString(text.strip());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    // ------------------------------------------------------------------ the list

    @GetMapping
    public String list(@AuthenticationPrincipal ConsoleUser user, Model model, HttpServletResponse response) {
        noStore(response);
        Actor actor = actor(user);
        Map<UUID, ProjectStore.Summary> summaries = store.summaries(actor.clientId());
        List<Row> rows = new ArrayList<>();
        for (Project project : rules.visibleProjects(actor)) {
            ProjectStore.Summary summary = summaries.getOrDefault(project.id(), new ProjectStore.Summary(0, 0, 0));
            rows.add(new Row(project.id(), project.name(), project.code(), project.description(), project.enabled(), summary.accounts(), summary.brands(),
                    summary.members()));
        }
        model.addAttribute("rows", rows);
        model.addAttribute("nameMax", ProjectStore.NAME_MAX);
        model.addAttribute("codeMax", ProjectStore.CODE_MAX);
        return "console/project-list";
    }

    @PostMapping
    public String create(@AuthenticationPrincipal ConsoleUser user, @RequestParam String name, @RequestParam(defaultValue = "") String code,
                         @RequestParam(defaultValue = "") String description, RedirectAttributes redirect) {
        Actor actor = actor(user);
        try {
            Project created = projects.createProject(actor, name, code, description);
            redirect.addFlashAttribute("notice", messages.get("project.created"));
            return "redirect:/console/projects/" + created.id();
        } catch (ProjectException e) {
            redirect.addFlashAttribute("error", messages.get("project.error." + e.code()));
            return "redirect:/console/projects";
        }
    }

    // ------------------------------------------------------------------ one project

    @GetMapping("/{id}")
    public String detail(@AuthenticationPrincipal ConsoleUser user, @PathVariable UUID id, Model model, HttpServletResponse response) {
        noStore(response);
        Actor actor = actor(user);
        Project project = projects.project(actor, id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        Map<String, String> values = projects.settings(actor, id);
        List<SettingRow> settings = new ArrayList<>();
        for (ProjectSettings.Definition definition : shownSettings()) {
            List<String[]> options = new ArrayList<>();
            definition.allowed().forEach(option -> options.add(new String[] {option, messages.get("project.setting." + definition.key() + "." + option)}));
            settings.add(new SettingRow(definition.key(), definition.type().name(), values.getOrDefault(definition.key(), definition.defaultValue()),
                    messages.get("project.setting." + definition.key()), messages.get("project.setting." + definition.key() + ".hint"), options));
        }
        ProjectStore.Summary summary = store.summaries(actor.clientId()).getOrDefault(id, new ProjectStore.Summary(0, 0, 0));
        model.addAttribute("trail", List.of(new String[] {messages.get("project.heading"), "/console/projects"}, new String[] {project.name(), null}));
        model.addAttribute("project", project);
        model.addAttribute("summary", summary);
        model.addAttribute("settings", settings);
        model.addAttribute("nameMax", ProjectStore.NAME_MAX);
        model.addAttribute("codeMax", ProjectStore.CODE_MAX);
        model.addAttribute("descriptionMax", ProjectStore.DESCRIPTION_MAX);
        if (skuPatterns != null && skuPatterns.getIfAvailable() != null) {
            model.addAttribute("skuPatternsHref", "/console/projects/" + id + "/sku-patterns");
        }
        return "console/project-detail";
    }

    @PostMapping("/{id}")
    public String update(@AuthenticationPrincipal ConsoleUser user, @PathVariable UUID id, @RequestParam String name, @RequestParam String code,
                         @RequestParam(defaultValue = "") String description, @RequestParam(defaultValue = "") String enabled, RedirectAttributes redirect) {
        Actor actor = actor(user);
        try {
            projects.updateProject(actor, id, name, code, description, "on".equals(enabled) || "true".equals(enabled));
            redirect.addFlashAttribute("notice", messages.get("project.saved"));
        } catch (ProjectException e) {
            if ("not-found".equals(e.code())) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND);
            }
            redirect.addFlashAttribute("error", messages.get("project.error." + e.code()));
        }
        return "redirect:/console/projects/" + id;
    }

    @PostMapping("/{id}/settings")
    public String settings(@AuthenticationPrincipal ConsoleUser user, @PathVariable UUID id, @RequestParam Map<String, String> params,
                           RedirectAttributes redirect) {
        Actor actor = actor(user);
        try {
            for (ProjectSettings.Definition definition : shownSettings()) {
                // a checkbox that is off is not sent: a BOOLEAN is always read, the other types only when they were sent
                if (params.containsKey(definition.key()) || definition.type() == ProjectSettings.Type.BOOLEAN) {
                    projects.putSetting(actor, id, definition.key(), params.getOrDefault(definition.key(), "false"));
                }
            }
            redirect.addFlashAttribute("notice", messages.get("project.settings.saved"));
        } catch (ProjectException e) {
            if ("not-found".equals(e.code())) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND);
            }
            redirect.addFlashAttribute("error", messages.get("project.error." + e.code()));
        }
        return "redirect:/console/projects/" + id;
    }
}
