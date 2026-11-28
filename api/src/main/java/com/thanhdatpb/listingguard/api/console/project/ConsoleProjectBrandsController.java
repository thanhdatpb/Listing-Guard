package com.thanhdatpb.listingguard.api.console.project;

import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
import com.thanhdatpb.listingguard.api.console.ConsoleUser;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccounts;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectAccess;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectAccess.Scope;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.Brand;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.ProjectException;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectPermissions.Operation;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectService;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectStore;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectsEnabled;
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
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/**
 * The brands of a project (ADR-066): name and short code of each brand, the seller accounts that are attached to it, and the Amazon accounts that
 * still have none (an Amazon account has exactly one brand). A lead runs the page for their own project; an OWNER or an ADMIN for every project.
 */
@Controller
@RequestMapping("/console/project-brands")
@ConditionalOnProperty(prefix = "listing-guard.console", name = "enabled", havingValue = "true")
@ProjectsEnabled
public class ConsoleProjectBrandsController {

    public record BrandRow(UUID id, String name, String code, boolean enabled, List<String> accounts) {
    }

    public record LooseRow(UUID id, String name, String text) {
    }

    private final WorkspaceAccess access;
    private final ProjectAccess rules;
    private final ProjectService projects;
    private final WorkspaceAccounts accounts;
    private final ConsoleMessages messages;

    public ConsoleProjectBrandsController(WorkspaceAccess access, ProjectAccess rules, ProjectService projects, WorkspaceAccounts accounts,
                                          ConsoleMessages messages) {
        this.access = access;
        this.rules = rules;
        this.projects = projects;
        this.accounts = accounts;
        this.messages = messages;
    }

    private Actor actor(ConsoleUser user) {
        return access.actor(user).orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN));
    }

    private Scope scope(Actor actor, String project) {
        try {
            return ManagedScope.of(rules, actor, project, Operation.MANAGE_BRANDS).orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN));
        } catch (ProjectException e) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
    }

    @GetMapping
    public String page(@AuthenticationPrincipal ConsoleUser user, @RequestParam(name = "project", required = false) String project, Model model,
                       HttpServletResponse response) {
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        Actor actor = actor(user);
        Scope scope = scope(actor, project);
        ProjectViews.fill(model, scope, "/console/project-brands", messages, false);
        UUID projectId = scope.selected();
        List<SellerAccount> inProject = accounts.list(actor.clientId(), List.of(projectId));
        List<BrandRow> rows = new ArrayList<>();
        for (Brand brand : projects.brands(actor, projectId)) {
            rows.add(new BrandRow(brand.id(), brand.name(), brand.code(), brand.enabled(),
                    inProject.stream().filter(a -> brand.id().equals(a.brandId())).map(SellerAccount::name).toList()));
        }
        model.addAttribute("projectId", projectId);
        model.addAttribute("projectName", scope.selectedProject().map(p -> p.name()).orElse(""));
        model.addAttribute("brands", rows);
        model.addAttribute("loose", projects.accountsWithoutBrand(actor, projectId).stream().map(a -> new LooseRow(a.id(), a.name(), a.brand())).toList());
        model.addAttribute("choices", rows.stream().filter(BrandRow::enabled).map(b -> new String[] {b.id().toString(), b.name() + " (" + b.code() + ")"}).toList());
        model.addAttribute("nameMax", ProjectStore.NAME_MAX);
        model.addAttribute("codeMax", ProjectStore.CODE_MAX);
        model.addAttribute("scopeKeep", Map.of());
        return "console/project-brands";
    }

    private String back(UUID project) {
        return "redirect:/console/project-brands?project=" + project;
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

    @PostMapping("/create")
    public String create(@AuthenticationPrincipal ConsoleUser user, @RequestParam String project, @RequestParam String name,
                         @RequestParam(defaultValue = "") String code, RedirectAttributes redirect) {
        Actor actor = actor(user);
        UUID id = scope(actor, project).selected();
        return done(redirect, id, () -> projects.createBrand(actor, id, name, code), "project.brands.created");
    }

    @PostMapping("/update")
    public String update(@AuthenticationPrincipal ConsoleUser user, @RequestParam String project, @RequestParam UUID brand, @RequestParam String name,
                         @RequestParam String code, @RequestParam(defaultValue = "") String enabled, RedirectAttributes redirect) {
        Actor actor = actor(user);
        UUID id = scope(actor, project).selected();
        return done(redirect, id, () -> projects.updateBrand(actor, brand, name, code, "on".equals(enabled) || "true".equals(enabled)),
                "project.brands.saved");
    }

    /** Gives an Amazon account without a brand one of the project's brands. */
    @PostMapping("/assign")
    public String assign(@AuthenticationPrincipal ConsoleUser user, @RequestParam String project, @RequestParam UUID account, @RequestParam UUID brand,
                         RedirectAttributes redirect) {
        Actor actor = actor(user);
        UUID id = scope(actor, project).selected();
        return done(redirect, id, () -> projects.assignAccount(actor, account, id, brand), "project.brands.assigned");
    }
}
