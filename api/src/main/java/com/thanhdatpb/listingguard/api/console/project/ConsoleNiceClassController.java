package com.thanhdatpb.listingguard.api.console.project;

import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
import com.thanhdatpb.listingguard.api.console.ConsoleUser;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.Project;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.ProjectException;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectService;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectsEnabled;
import jakarta.servlet.http.HttpServletResponse;
import java.util.List;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/**
 * The default Nice classes of a project (ADR-082 §1.2): the classes of its listings whose product type says nothing. Who may see the project reads the
 * page, its OWNER and its leads save (an ADMIN only as a lead of it); a project the person does not see is a 404. Exists only with noise reduction on.
 */
@Controller
@RequestMapping("/console/projects/{id}/nice-classes")
@ConditionalOnProperty(prefix = "listing-guard.console", name = "enabled", havingValue = "true")
@ProjectsEnabled
@NoiseReductionEnabled
public class ConsoleNiceClassController {

    /** Tells the page of a project and its rule profile to link here; the bean exists only where this page does. */
    @ControllerAdvice(assignableTypes = {ConsoleProjectController.class, ConsoleRuleProfileController.class})
    @NoiseReductionEnabled
    static class Link {
        @ModelAttribute("niceClassesPage")
        boolean niceClassesPage() {
            return true;
        }
    }

    private final WorkspaceAccess access;
    private final ProjectService projects;
    private final ConsoleMessages messages;

    public ConsoleNiceClassController(WorkspaceAccess access, ProjectService projects, ConsoleMessages messages) {
        this.access = access;
        this.projects = projects;
        this.messages = messages;
    }

    private Actor actor(ConsoleUser user) {
        return access.actor(user).orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN));
    }

    private Project project(Actor actor, UUID id) {
        return projects.project(actor, id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    @GetMapping
    public String page(@AuthenticationPrincipal ConsoleUser user, @PathVariable UUID id, Model model, HttpServletResponse response) {
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        Actor actor = actor(user);
        Project project = project(actor, id);
        model.addAttribute("project", project);
        model.addAttribute("classes", projects.defaultNiceClasses(actor, id));
        model.addAttribute("canSave", projects.maySetNiceClasses(actor, id));
        model.addAttribute("trail", List.of(new String[] {messages.get("project.heading"), "/console/projects"},
                new String[] {project.name(), null}, new String[] {messages.get("niceclass.title"), null}));
        return "console/project-nice-classes";
    }

    @PostMapping
    public String save(@AuthenticationPrincipal ConsoleUser user, @PathVariable UUID id, @RequestParam(defaultValue = "") String classes,
                       RedirectAttributes redirect) {
        Actor actor = actor(user);
        project(actor, id);
        try {
            projects.putDefaultNiceClasses(actor, id, classes);
            redirect.addFlashAttribute("notice", messages.get("niceclass.saved"));
        } catch (ProjectException e) {
            if ("forbidden".equals(e.code())) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN);
            }
            redirect.addFlashAttribute("error", messages.get("project.error." + e.code()));
        }
        return "redirect:/console/projects/" + id + "/nice-classes";
    }
}
