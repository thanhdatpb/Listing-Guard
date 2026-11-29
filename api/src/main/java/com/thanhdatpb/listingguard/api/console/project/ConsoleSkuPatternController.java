package com.thanhdatpb.listingguard.api.console.project;

import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
import com.thanhdatpb.listingguard.api.console.ConsoleUser;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.family.VariationsEnabled;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectAccess;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.Brand;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.Project;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.ProjectException;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectService;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectSettings;
import com.thanhdatpb.listingguard.api.workspace.sku.SkuPattern;
import com.thanhdatpb.listingguard.api.workspace.sku.SkuPatterns;
import jakarta.servlet.http.HttpServletResponse;
import java.util.ArrayList;
import java.util.List;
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
 * The SKU patterns of a project (ADR-070 §1): the pattern of a parent and of a child, the buttons that put a token in a field, what is wrong with a pattern right under
 * its field, the next three SKUs, and the explanation of each token. A person who may see the project reads it, one who manages it (an OWNER or an ADMIN) saves; a project
 * the person does not see is a 404. The preview is a fragment (htmx) and, without a script, the same page. Exists only while the variations are on.
 */
@Controller
@RequestMapping("/console/projects/{id}/sku-patterns")
@VariationsEnabled
public class ConsoleSkuPatternController {

    /** What the page says of one field: its text and the problems under it, already worded. */
    public record FieldView(String text, List<String> problems) {
    }

    /** The example patterns of the page: the ones of the example of the business (a brand, the month and year, the number of the set, an N and the number of the child). */
    static final String EXAMPLE_PARENT = "{BRAND}{MM}{YY}{SEQ:2}";
    static final String EXAMPLE_CHILD = "{PARENT}N{CHILD}";
    /** The tokens in the order of the chips and of the explanation. */
    static final List<String> TOKENS = List.of("{BRAND}", "{YYYY}", "{YY}", "{MM}", "{SEQ:2}", "{PARENT}", "{CHILD}");

    /** One line of the explanation of the tokens: the token, what it stands for and which pattern it is for. */
    public record TokenRow(String token, String meaning, String used) {
    }

    private final WorkspaceAccess access;
    private final ProjectAccess rules;
    private final ProjectService projects;
    private final SkuPatterns patterns;
    private final ConsoleMessages messages;

    public ConsoleSkuPatternController(WorkspaceAccess access, ProjectAccess rules, ProjectService projects, SkuPatterns patterns, ConsoleMessages messages) {
        this.access = access;
        this.rules = rules;
        this.projects = projects;
        this.patterns = patterns;
        this.messages = messages;
    }

    private Actor actor(ConsoleUser user) {
        return access.actor(user).orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN));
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

    private Project project(Actor actor, UUID id) {
        return projects.project(actor, id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    private String problem(SkuPattern.Problem problem) {
        String text = messages.get("sku.pattern.problem." + problem.code(), problem.detail());
        return text;
    }

    private FieldView view(String text, List<SkuPattern.Problem> problems) {
        return new FieldView(text, problems.stream().map(this::problem).toList());
    }

    private void fill(Model model, Actor actor, Project project, String parentText, String childText, UUID brandId) {
        List<Brand> brands = projects.brands(actor, project.id()).stream().filter(Brand::enabled).toList();
        UUID chosen = brandId != null && brands.stream().anyMatch(b -> b.id().equals(brandId)) ? brandId : brands.isEmpty() ? null : brands.get(0).id();
        SkuPatterns.Preview preview = patterns.preview(actor.clientId(), project.id(), parentText, childText, chosen);
        model.addAttribute("project", project);
        model.addAttribute("parent", view(parentText, preview.parentProblems()));
        model.addAttribute("child", view(childText, preview.childProblems()));
        model.addAttribute("preview", preview);
        model.addAttribute("brands", brands);
        model.addAttribute("brandId", chosen);
        model.addAttribute("canSave", rules.canManageProject(actor, project.id()));
        model.addAttribute("tokens", TOKENS);
        model.addAttribute("tokenRows", TOKENS.stream().map(t -> new TokenRow(t, messages.get("sku.pattern.token." + t.substring(1, t.length() - 1).split(":")[0].toLowerCase(java.util.Locale.ROOT)),
                messages.get(t.equals("{BRAND}") ? "sku.pattern.tokens.both" : t.equals("{PARENT}") || t.equals("{CHILD}") ? "sku.pattern.tokens.child" : "sku.pattern.tokens.parent"))).toList());
        model.addAttribute("monthLabel", String.format("%02d/%04d", preview.month().getMonthValue(), preview.month().getYear()));
        model.addAttribute("exampleParent", EXAMPLE_PARENT);
        model.addAttribute("exampleChild", EXAMPLE_CHILD);
        model.addAttribute("patternMax", SkuPattern.MAX_LENGTH);
        model.addAttribute("trail", List.of(new String[] {messages.get("project.heading"), "/console/projects"},
                new String[] {project.name(), "/console/projects/" + project.id()}, new String[] {messages.get("sku.pattern.title"), null}));
    }

    @GetMapping
    public String page(@AuthenticationPrincipal ConsoleUser user, @PathVariable UUID id, Model model, HttpServletResponse response) {
        noStore(response);
        Actor actor = actor(user);
        Project project = project(actor, id);
        Map<String, String> stored = projects.skuPatterns(actor, id);
        fill(model, actor, project, stored.get(ProjectSettings.SKU_PARENT_PATTERN), stored.get(ProjectSettings.SKU_CHILD_PATTERN), null);
        return "console/project-sku-patterns";
    }

    /** The preview alone (htmx, on each change of a field) or, without a script, the whole page again with what was typed. */
    @PostMapping("/preview")
    public String preview(@AuthenticationPrincipal ConsoleUser user, @PathVariable UUID id, @RequestParam(defaultValue = "") String parent,
                          @RequestParam(defaultValue = "") String child, @RequestParam(defaultValue = "") String brand,
                          @org.springframework.web.bind.annotation.RequestHeader(value = "HX-Request", required = false) String htmx, Model model,
                          HttpServletResponse response) {
        noStore(response);
        Actor actor = actor(user);
        Project project = project(actor, id);
        fill(model, actor, project, parent, child, uuid(brand));
        return htmx != null ? "console/project-sku-patterns :: feedback" : "console/project-sku-patterns";
    }

    @PostMapping
    public String save(@AuthenticationPrincipal ConsoleUser user, @PathVariable UUID id, @RequestParam(defaultValue = "") String parent,
                       @RequestParam(defaultValue = "") String child, @RequestParam(defaultValue = "") String brand, Model model, RedirectAttributes redirect,
                       HttpServletResponse response) {
        noStore(response);
        Actor actor = actor(user);
        Project project = project(actor, id);
        if (!rules.canManageProject(actor, id)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        SkuPatterns.Preview check = patterns.preview(actor.clientId(), id, parent, child, null);
        if (!check.parentProblems().isEmpty() || !check.childProblems().isEmpty()) {
            // nothing is saved while a pattern has a problem: the page is shown again with the text as it was typed and the problems under the fields
            response.setStatus(HttpStatus.UNPROCESSABLE_ENTITY.value());
            fill(model, actor, project, parent, child, uuid(brand));
            return "console/project-sku-patterns";
        }
        try {
            projects.putSetting(actor, id, ProjectSettings.SKU_PARENT_PATTERN, parent.strip());
            projects.putSetting(actor, id, ProjectSettings.SKU_CHILD_PATTERN, child.strip());
            redirect.addFlashAttribute("notice", messages.get("sku.pattern.saved"));
        } catch (ProjectException e) {
            if ("not-found".equals(e.code())) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND);
            }
            redirect.addFlashAttribute("error", messages.get("project.error." + e.code()));
        }
        return "redirect:/console/projects/" + id + "/sku-patterns";
    }
}
