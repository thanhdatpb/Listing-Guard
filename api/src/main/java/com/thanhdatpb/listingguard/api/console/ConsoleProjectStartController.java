package com.thanhdatpb.listingguard.api.console;

import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectAccess;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectsEnabled;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.server.ResponseStatusException;

/**
 * "You are in n projects" (UX-7): asked once, right after signing in, of a person who never chose a project. The answer is the choice of the
 * project picker (ADR-066), so the next sign-in opens it without asking.
 */
@Controller
@ProjectsEnabled
@ConditionalOnProperty(prefix = "listing-guard.console", name = "enabled", havingValue = "true")
public class ConsoleProjectStartController {

    private final ProjectAccess projects;
    private final WorkspaceAccess workspace;
    private final SignInFrame frame;

    ConsoleProjectStartController(ProjectAccess projects, WorkspaceAccess workspace, SignInFrame frame) {
        this.projects = projects;
        this.workspace = workspace;
        this.frame = frame;
    }

    @GetMapping("/console/start")
    public String choose(@AuthenticationPrincipal ConsoleUser user, Model model) {
        var actor = actor(user);
        if (!projects.choosesFirst(actor)) {
            return "redirect:/console";
        }
        frame.addTo(model);
        model.addAttribute("projects", projects.visibleProjects(actor));
        return "console/project-start";
    }

    @PostMapping("/console/start")
    public String start(@AuthenticationPrincipal ConsoleUser user, @RequestParam("project") String project) {
        try {
            projects.scope(actor(user), project);
        } catch (ProjectModels.ProjectException e) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        return "redirect:/console";
    }

    private WorkspaceAccess.Actor actor(ConsoleUser user) {
        return workspace.actor(user).orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN));
    }
}
