package com.thanhdatpb.listingguard.api.console.workspace;

import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
import com.thanhdatpb.listingguard.api.console.ConsoleUser;
import com.thanhdatpb.listingguard.api.workspace.ListingEditor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.WorkspaceException;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyModels.Family;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyService;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyVariations;
import com.thanhdatpb.listingguard.api.workspace.family.VariationsEnabled;
import com.thanhdatpb.listingguard.api.workspace.page.DraftCheckLimiter;
import jakarta.servlet.http.HttpServletResponse;
import java.util.ArrayList;
import java.util.LinkedHashMap;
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
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/**
 * Adding children to a set that exists, and stopping a child (ADR-070 §3): the three steps of the drawer of the family page and the write. The steps are one address and
 * one form: what the person chose in the earlier steps travels as hidden fields, so the page is the same with and without a script (htmx only swaps the body of the drawer).
 * Every page is {@code no-store}: it shows listing text; every value is printed with {@code th:text}. A person who may not add children to the set gets a 403, a set of a
 * project the person does not see a 404.
 */
@Controller
@RequestMapping("/console/workspace/families/{id}")
@VariationsEnabled
public class ConsoleFamilyVariationsController {

    private static final String PAGE = "console/family-add-children";

    private final WorkspaceAccess access;
    private final FamilyVariations variations;
    private final FamilyService families;
    private final ConsoleMessages messages;

    public ConsoleFamilyVariationsController(WorkspaceAccess access, FamilyVariations variations, FamilyService families, ConsoleMessages messages) {
        this.access = access;
        this.variations = variations;
        this.families = families;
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

    private Family family(Actor actor, UUID id) {
        Family family = families.family(actor, id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        if (family.orphan() || !variations.mayAdd(actor, family)) {
            throw new ResponseStatusException(family.orphan() ? HttpStatus.NOT_FOUND : HttpStatus.FORBIDDEN);
        }
        return family;
    }

    private String view(String htmx) {
        return htmx != null ? PAGE + " :: addSteps" : PAGE;
    }

    /** The values of the form: what the person chose in the earlier steps, as the request names them. */
    private FamilyVariations.Request request(Family family, Map<String, String> params) {
        Map<Integer, String> skus = new LinkedHashMap<>();
        params.forEach((name, value) -> {
            if (name.startsWith("sku.") && value != null) {
                try {
                    skus.put(Integer.parseInt(name.substring(4)), value);
                } catch (NumberFormatException e) {
                    // a field that is not one of ours is ignored
                }
            }
        });
        UUID sample = uuid(params.get("sample"));
        return new FamilyVariations.Request(family.rootId(), sample != null ? sample : family.children().get(0).id(), params.getOrDefault("column", ""),
                params.getOrDefault("pasted", ""), params.getOrDefault("title", ""), skus);
    }

    private void fill(Model model, Actor actor, Family family, FamilyVariations.Request request, int step, FamilyVariations.Plan plan) {
        Listing sample = family.children().stream().filter(c -> c.id().equals(request.sampleId())).findFirst().orElse(family.children().get(0));
        model.addAttribute("step", step);
        model.addAttribute("rootId", family.rootId());
        model.addAttribute("parentSku", family.parentSku());
        model.addAttribute("samples", family.children().stream().map(c -> new String[] {c.id().toString(), c.sku()}).toList());
        model.addAttribute("sampleId", sample.id());
        model.addAttribute("sample", variations.summarize(actor, family, sample));
        model.addAttribute("columns", variations.columns(actor, family, sample));
        model.addAttribute("column", request.columnKey());
        model.addAttribute("pasted", request.pasted());
        model.addAttribute("titleTemplate", request.titleTemplate());
        Map<String, String> problemText = new LinkedHashMap<>();
        for (String code : FamilyVariations.PROBLEM_CODES) {
            problemText.put(code, messages.get("workspace.variations.problem." + code));
        }
        model.addAttribute("problemText", problemText);
        model.addAttribute("max", FamilyVariations.MAX_CHILDREN);
        model.addAttribute("have", family.children().size());
        model.addAttribute("plan", plan);
        model.addAttribute("steps", List.of(Map.of("label", messages.get("workspace.variations.step.sample")), Map.of("label", messages.get("workspace.variations.step.values")),
                Map.of("label", messages.get("workspace.variations.step.preview"))));
        model.addAttribute("stepLabel", messages.get("workspace.variations.steps.aria"));
        if (plan != null) {
            List<String> problems = new ArrayList<>();
            plan.problems().forEach(p -> problems.add(problem(p)));
            model.addAttribute("planProblems", problems);
            List<String> titleProblems = new ArrayList<>();
            plan.titleProblems().forEach(p -> titleProblems.add(messages.get("workspace.family.problem." + p.code(), p.name(), p.sku())));
            model.addAttribute("titleProblems", titleProblems);
        }
    }

    private String problem(String code) {
        String own = messages.getOrDefault("workspace.variations.error." + code, "");
        return own.isEmpty() ? new WorkspaceLabels(messages).error(code) : own;
    }

    // ------------------------------------------------------------------ the steps

    @GetMapping("/add-children")
    public String open(@AuthenticationPrincipal ConsoleUser user, @PathVariable UUID id, @RequestParam Map<String, String> params,
                       @RequestHeader(value = "HX-Request", required = false) String htmx, Model model, HttpServletResponse response) {
        noStore(response);
        Actor actor = actor(user);
        Family family = family(actor, id);
        fill(model, actor, family, request(family, params), 1, null);
        return view(htmx);
    }

    /**
     * {@code step} says what the person pressed: {@code sample} (step 1, a new sample chosen), {@code values} (step 2, the counts), {@code preview} (step 3: the SKUs and the
     * test of each child), {@code create} (the write). Nothing is written before {@code create}.
     */
    @PostMapping("/add-children")
    public String step(@AuthenticationPrincipal ConsoleUser user, @PathVariable UUID id, @RequestParam Map<String, String> params,
                       @RequestHeader(value = "HX-Request", required = false) String htmx, Model model, RedirectAttributes redirect, HttpServletResponse response) {
        noStore(response);
        Actor actor = actor(user);
        Family family = family(actor, id);
        FamilyVariations.Request request = request(family, params);
        String what = params.getOrDefault("step", "values");
        try {
            switch (what) {
                case "sample" -> {
                    fill(model, actor, family, request, 1, null);
                    return view(htmx);
                }
                case "values" -> {
                    FamilyVariations.Plan plan = variations.plan(actor, request, false);
                    fill(model, actor, family, request, 2, plan);
                    return view(htmx);
                }
                case "preview" -> {
                    FamilyVariations.Plan plan = variations.plan(actor, request, true);
                    fill(model, actor, family, request, plan.column() == null || plan.values().usable().isEmpty() ? 2 : 3, plan);
                    return view(htmx);
                }
                case "create" -> {
                    int confirmed = parse(params.get("confirm"));
                    FamilyVariations.Created created = variations.create(actor, request, confirmed);
                    String first = created.ids().isEmpty() ? "" : "?focus=" + created.ids().get(0) + "&added=" + created.ids().size();
                    redirect.addFlashAttribute("notice", messages.get(created.revertedToDraft() ? "workspace.variations.created.draft" : "workspace.variations.created",
                            created.created()));
                    String target = "/console/workspace/families/" + family.rootId() + first;
                    if (htmx != null) {
                        response.setHeader("HX-Redirect", target);
                        return "console/family-add-children :: redirect";
                    }
                    return "redirect:" + target;
                }
                default -> throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
            }
        } catch (DraftCheckLimiter.Limited limited) {
            response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
            model.addAttribute("error", messages.get("workspace.page.check.limited", limited.retryAfterSeconds()));
            fill(model, actor, family, request, 2, null);
            return view(htmx);
        } catch (ListingEditor.VersionConflict conflict) {
            response.setStatus(HttpStatus.CONFLICT.value());
            model.addAttribute("error", messages.get("workspace.variations.error.conflict"));
            fill(model, actor, families.family(actor, family.rootId()).orElse(family), request, 2, null);
            return view(htmx);
        } catch (WorkspaceException e) {
            if ("forbidden".equals(e.code())) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN);
            }
            response.setStatus(HttpStatus.UNPROCESSABLE_ENTITY.value());
            model.addAttribute("error", problem(e.code()));
            FamilyVariations.Plan plan = null;
            try {
                plan = variations.plan(actor, request, false);
            } catch (RuntimeException ignored) {
                // the page is shown without the plan
            }
            fill(model, actor, families.family(actor, family.rootId()).orElse(family), request, "create".equals(what) ? 3 : 2, plan);
            return view(htmx);
        }
    }

    private static int parse(String text) {
        try {
            return text == null ? -1 : Integer.parseInt(text.strip());
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    // ------------------------------------------------------------------ stopping children

    /** Stops (or takes back the stop of) the children that were chosen on the page of the set; {@code to} is {@code stop} or {@code resume}. */
    @PostMapping("/stop")
    public String stop(@AuthenticationPrincipal ConsoleUser user, @PathVariable UUID id, @RequestParam(required = false) List<String> child,
                       @RequestParam(defaultValue = "stop") String to, RedirectAttributes redirect, HttpServletResponse response) {
        noStore(response);
        Actor actor = actor(user);
        Family family = families.family(actor, id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        List<UUID> ids = new ArrayList<>();
        if (child != null) {
            child.forEach(text -> {
                UUID parsed = uuid(text);
                if (parsed != null) {
                    ids.add(parsed);
                }
            });
        }
        String back = "redirect:/console/workspace/families/" + family.rootId();
        if (ids.isEmpty()) {
            redirect.addFlashAttribute("error", messages.get("workspace.variations.stop.none"));
            return back;
        }
        try {
            boolean stopped = !"resume".equals(to);
            int changed = variations.stop(actor, family.rootId(), ids, stopped);
            redirect.addFlashAttribute("notice", messages.get(stopped ? "workspace.variations.stopped" : "workspace.variations.resumed", changed));
        } catch (ListingEditor.VersionConflict conflict) {
            redirect.addFlashAttribute("error", messages.get("workspace.variations.error.conflict"));
        } catch (WorkspaceException e) {
            if ("forbidden".equals(e.code())) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN);
            }
            redirect.addFlashAttribute("error", problem(e.code()));
        }
        return back;
    }
}
