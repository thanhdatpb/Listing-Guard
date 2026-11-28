package com.thanhdatpb.listingguard.api.console.project;

import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectAccess.Scope;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.Project;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.ui.Model;

/**
 * What a page prints of the project picker (ADR-066): the entries of the switcher component, the one in use and its name. A page that works on
 * the workspace calls {@link #fill} with the {@link Scope} of the reader; while the projects are off nobody calls it, the model has no
 * {@code projectsOn} and the templates print nothing of it.
 */
public final class ProjectViews {

    public static final String SWITCHER_ID = "project-scope";

    private ProjectViews() {
    }

    /** The name of a project in a list: a project that is switched off says so. */
    public static String label(ConsoleMessages messages, Project project) {
        return project.enabled() ? project.name() : project.name() + " (" + messages.get("project.off") + ")";
    }

    /**
     * @param action the address the switcher goes to (its GET form puts {@code project=<id|all>} on it)
     */
    public static void fill(Model model, Scope scope, String action, ConsoleMessages messages) {
        fill(model, scope, action, messages, true);
    }

    /**
     * @param allowAll false for a page that works on one project at a time (the people, the brands): the picker then lists the projects only, and the
     *                 scope has one chosen
     */
    public static void fill(Model model, Scope scope, String action, ConsoleMessages messages, boolean allowAll) {
        List<Map<String, String>> options = new ArrayList<>();
        if (!allowAll) {
            // the projects alone
        } else if (scope.offersAll()) {
            options.add(option("all", messages.get("project.scope.all")));
        } else if (scope.projects().size() > 1) {
            // a person with several projects who is not an owner reads all of theirs until they choose one
            options.add(option("all", messages.get("project.scope.mine")));
        }
        scope.projects().forEach(project -> options.add(option(project.id().toString(), label(messages, project))));
        boolean choice = options.size() > 1;
        String current = scope.selected() == null ? "all" : scope.selected().toString();
        if (!allowAll && scope.selected() == null && !scope.projects().isEmpty()) {
            current = scope.projects().get(0).id().toString();
        }
        String currentLabel = scope.selectedProject().map(project -> label(messages, project))
                .orElse(messages.get(scope.offersAll() ? "project.scope.all" : "project.scope.mine"));
        model.addAttribute("projectsOn", true);
        model.addAttribute("projectScopeId", SWITCHER_ID);
        model.addAttribute("projectScopeAction", action);
        model.addAttribute("projectScopeCurrent", current);
        model.addAttribute("projectScopeLabel", currentLabel);
        model.addAttribute("projectScopeOptions", choice ? options : null);
        Map<String, String> names = new LinkedHashMap<>();
        scope.projects().forEach(project -> names.put(project.id().toString(), project.name()));
        model.addAttribute("projectNames", names);
    }

    private static Map<String, String> option(String value, String label) {
        Map<String, String> option = new LinkedHashMap<>();
        option.put("value", value);
        option.put("label", label);
        return option;
    }
}
