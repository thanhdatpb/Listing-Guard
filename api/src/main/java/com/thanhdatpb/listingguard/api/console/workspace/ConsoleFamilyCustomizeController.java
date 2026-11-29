package com.thanhdatpb.listingguard.api.console.workspace;

import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
import com.thanhdatpb.listingguard.api.console.ConsoleUser;
import com.thanhdatpb.listingguard.api.console.workspace.ConsoleWorkspaceListingController.Tab;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.WorkspaceException;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyCustomize;
import com.thanhdatpb.listingguard.api.workspace.family.VariationsEnabled;
import jakarta.servlet.http.HttpServletResponse;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/**
 * The customize rows of a set (ADR-070 §6): what each child has, and "apply the customize of this row to the whole set" or to the children that were chosen, with a
 * confirmation that says how many rows it writes and how many it replaces. The export of these rows by scope is the dialog of the export with the kind {@code CUSTOM}.
 * A set of a project the person does not see is a 404; a person who may change none of its rows reads the page and cannot apply. Every page is {@code no-store}.
 */
@Controller
@RequestMapping("/console/workspace/families/{id}")
@VariationsEnabled
public class ConsoleFamilyCustomizeController {

    private final WorkspaceAccess access;
    private final FamilyCustomize customize;
    private final ConsoleMessages messages;

    public ConsoleFamilyCustomizeController(WorkspaceAccess access, FamilyCustomize customize, ConsoleMessages messages) {
        this.access = access;
        this.customize = customize;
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

    /** What the page of a confirmation says: which row is copied, to how many, and how many of those have a row that will be replaced. */
    public record Confirm(UUID source, String sourceSku, boolean all, List<UUID> targets, int replaced) {
    }

    private void fill(Model model, Actor actor, UUID rootId, FamilyCustomize.View view, Confirm confirm, String error) {
        String here = "/console/workspace/families/" + view.family().rootId();
        model.addAttribute("view", view);
        model.addAttribute("rootId", view.family().rootId());
        model.addAttribute("title", view.family().parentSku());
        model.addAttribute("canApply", customize.mayApply(actor, view.family()));
        model.addAttribute("confirm", confirm);
        model.addAttribute("error", error);
        model.addAttribute("trail", List.of(new String[] {messages.get("workspace.detail.back"), "/console/workspace"}, new String[] {view.family().parentSku(), here},
                new String[] {messages.get("workspace.customize.tab"), null}));
        model.addAttribute("pageTabs", List.of(new Tab(messages.get("workspace.page.tab.content"), here, null), new Tab(messages.get("workspace.page.tab.history"), here + "/history", null),
                new Tab(messages.get("workspace.customize.tab"), here + "/customize", null)));
        model.addAttribute("tabCurrent", here + "/customize");
        model.addAttribute("exportHref", "/console/workspace/families/export?member=" + view.family().rootId() + "&kind=CUSTOM");
    }

    @GetMapping("/customize")
    public String page(@AuthenticationPrincipal ConsoleUser user, @PathVariable UUID id, Model model, HttpServletResponse response) {
        noStore(response);
        Actor actor = actor(user);
        FamilyCustomize.View view = view(actor, id);
        fill(model, actor, id, view, null, null);
        return "console/family-customize";
    }

    private FamilyCustomize.View view(Actor actor, UUID id) {
        try {
            return customize.view(actor, id);
        } catch (WorkspaceException e) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
    }

    /** {@code step=confirm} (the default) says what would be written; {@code step=apply} writes it. */
    @PostMapping("/customize")
    public String apply(@AuthenticationPrincipal ConsoleUser user, @PathVariable UUID id, @RequestParam MultiValueMap<String, String> params, Model model,
                        RedirectAttributes redirect, HttpServletResponse response) {
        noStore(response);
        Actor actor = actor(user);
        FamilyCustomize.View view = view(actor, id);
        if (!customize.mayApply(actor, view.family())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        UUID source = uuid(params.getFirst("source"));
        boolean all = "all".equals(params.getFirst("to"));
        Set<UUID> chosen = new HashSet<>();
        params.getOrDefault("target", List.of()).forEach(text -> {
            UUID parsed = uuid(text);
            if (parsed != null) {
                chosen.add(parsed);
            }
        });
        FamilyCustomize.Row sourceRow = view.rows().stream().filter(r -> r.id().equals(source)).findFirst().orElse(null);
        if (sourceRow == null || !sourceRow.has()) {
            response.setStatus(HttpStatus.UNPROCESSABLE_ENTITY.value());
            fill(model, actor, id, view, null, messages.get("workspace.customize.error.source"));
            return "console/family-customize";
        }
        List<UUID> targets = new ArrayList<>();
        int replaced = 0;
        for (FamilyCustomize.Row row : view.rows()) {
            if (!row.id().equals(source) && !row.parent() && (all || chosen.contains(row.id()))) {
                targets.add(row.id());
                if (row.has()) {
                    replaced++;
                }
            }
        }
        if (targets.isEmpty()) {
            response.setStatus(HttpStatus.UNPROCESSABLE_ENTITY.value());
            fill(model, actor, id, view, null, messages.get("workspace.customize.error.none"));
            return "console/family-customize";
        }
        if (!"apply".equals(params.getFirst("step"))) {
            fill(model, actor, id, view, new Confirm(source, sourceRow.sku(), all, targets, replaced), null);
            return "console/family-customize";
        }
        try {
            FamilyCustomize.Applied done = customize.apply(actor, view.family().rootId(), source, all, new HashSet<>(targets));
            redirect.addFlashAttribute("notice", messages.get("workspace.customize.applied", done.written(), done.unchanged(), sourceRow.sku()));
        } catch (WorkspaceException e) {
            if ("forbidden".equals(e.code())) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN);
            }
            redirect.addFlashAttribute("error", messages.getOrDefault("workspace.customize.error." + e.code(), new WorkspaceLabels(messages).error(e.code())));
        }
        return "redirect:/console/workspace/families/" + view.family().rootId() + "/customize";
    }
}
