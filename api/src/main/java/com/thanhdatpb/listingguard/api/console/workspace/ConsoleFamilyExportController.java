package com.thanhdatpb.listingguard.api.console.workspace;

import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
import com.thanhdatpb.listingguard.api.console.ConsoleMode;
import com.thanhdatpb.listingguard.api.console.ConsoleUser;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceExports;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceExports.Kind;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceExports.Medium;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.WorkspaceException;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes;
import com.thanhdatpb.listingguard.api.workspace.family.ExportDownloads;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyExports;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyExports.Options;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyExports.Scope;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyModels.Family;
import com.thanhdatpb.listingguard.api.workspace.family.VariationsEnabled;
import com.thanhdatpb.listingguard.workspace.sheets.SheetRejected;
import com.thanhdatpb.listingguard.workspace.sheets.TextEncoding;
import jakarta.servlet.http.HttpServletResponse;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.server.ResponseStatusException;

/**
 * The export of whole sets by scope (ADR-070 §4): the dialog of the page of a set and of the screen of changes (one or several sets of one account), the preview for the
 * options chosen, the export itself, and the file again for a few minutes. The dialog is the same page with and without a script: a choice that changes the rows is a
 * request for the preview (htmx swaps the body of the dialog); the export is a plain form that answers with a file, or, when asked for JSON, with where to fetch it. The gate,
 * the files and the log are {@link WorkspaceExports}'; the rows are {@link FamilyExports}'. A set of a project the person does not see is a 404; every page is
 * {@code no-store}.
 */
@Controller
@RequestMapping("/console/workspace/families/export")
@VariationsEnabled
public class ConsoleFamilyExportController {

    private static final String PAGE = "console/family-export";

    /** A row of the dialog: the listing, its set, why it goes, and the address of its row on the page of the set. */
    public record RowView(UUID id, String sku, String title, String why, String whyLabel, String href, boolean parent) {
    }

    /** The rows of one set. */
    public record SetView(String parentSku, String href, List<RowView> rows) {
    }

    /** A row that is held back: what it is and why, with the address of its row. */
    public record HeldView(UUID id, String sku, String title, String reason, List<String> blocks, String href, String sendHref) {
    }

    /** One radio: the value, the words and how many rows. */
    public record ScopeChoice(String code, String label, int rows, boolean checked) {
    }

    public record Choice(String code, String label, boolean disabled) {
    }

    private final WorkspaceAccess access;
    private final FamilyExports familyExports;
    private final ExportDownloads downloads;
    private final ConsoleMessages messages;
    private final ConsoleMode consoleMode;

    public ConsoleFamilyExportController(WorkspaceAccess access, FamilyExports familyExports, ExportDownloads downloads, ConsoleMessages messages, ConsoleMode consoleMode) {
        this.access = access;
        this.familyExports = familyExports;
        this.downloads = downloads;
        this.messages = messages;
        this.consoleMode = consoleMode;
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

    private static List<UUID> members(MultiValueMap<String, String> params) {
        List<UUID> ids = new ArrayList<>();
        params.getOrDefault("member", List.of()).forEach(text -> {
            UUID id = uuid(text);
            if (id != null && !ids.contains(id)) {
                ids.add(id);
            }
        });
        return ids;
    }

    /** What the form says. A form that was not shown yet (the first GET) has no {@code shown} and takes the defaults of the dialog. */
    private Options options(MultiValueMap<String, String> params) {
        boolean shown = params.containsKey("shown");
        Scope scope = WorkspaceTypes.parse(Scope.class, params.getFirst("scope")).orElse(null);
        Kind kind = "CUSTOM".equalsIgnoreCase(params.getFirst("kind")) ? Kind.CUSTOM : Kind.BULK;
        Medium medium = WorkspaceTypes.parse(Medium.class, params.getFirst("medium")).orElse(null);
        TextEncoding encoding = TextEncoding.parse(params.getFirst("encoding")).orElse(null);
        boolean escape = params.containsKey("escapeShown") ? params.containsKey("escape") : consoleMode.workspace();
        return new Options(scope, shown ? params.containsKey("withParent") : true, shown && params.containsKey("withStopped"), params.getFirst("updateValue"),
                params.getFirst("deleteValue"), kind, medium, encoding, params.containsKey("withHeader"), escape, params.containsKey("checkValues"), null);
    }

    // ------------------------------------------------------------------ the dialog

    @GetMapping
    public String dialog(@AuthenticationPrincipal ConsoleUser user, @RequestParam MultiValueMap<String, String> params,
                         @RequestHeader(value = "HX-Request", required = false) String htmx, Model model, HttpServletResponse response) {
        noStore(response);
        return render(user, params, htmx, model, response, null, false);
    }

    private String render(ConsoleUser user, MultiValueMap<String, String> params, String htmx, Model model, HttpServletResponse response, String error, boolean keepScope) {
        Actor actor = actor(user);
        List<UUID> ids = members(params);
        if (ids.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        Options options = options(params);
        FamilyExports.Plan plan;
        try {
            if (options.scope() == null || params.getFirst("scope") == null) {
                // the first look: what is not exported yet when there is something, else the whole set (planned again only in that second case)
                options = options.with(Scope.CHANGED);
                plan = familyExports.plan(actor, ids, options);
                if (plan.counts().get(Scope.CHANGED) == 0) {
                    options = options.with(Scope.WHOLE);
                    plan = familyExports.plan(actor, ids, options);
                }
            } else {
                plan = familyExports.plan(actor, ids, options);
            }
        } catch (WorkspaceException e) {
            if (e.code().endsWith(".unknown")) {
                // a set the person does not see: a 404, like any page of it
                throw new ResponseStatusException(HttpStatus.NOT_FOUND);
            }
            response.setStatus(HttpStatus.UNPROCESSABLE_ENTITY.value());
            model.addAttribute("fatal", new WorkspaceLabels(messages).error(e.code()));
            model.addAttribute("members", ids);
            return htmx != null ? PAGE + " :: exportDialog" : PAGE;
        }
        fill(model, actor, ids, options, plan, error);
        return htmx != null ? PAGE + " :: exportDialog" : PAGE;
    }

    private void fill(Model model, Actor actor, List<UUID> ids, Options options, FamilyExports.Plan plan, String error) {
        WorkspaceLabels labels = new WorkspaceLabels(messages);
        model.addAttribute("members", plan.families().stream().map(Family::rootId).toList());
        model.addAttribute("options", options);
        model.addAttribute("plan", plan);
        model.addAttribute("account", plan.account());
        model.addAttribute("error", error);
        model.addAttribute("scopes", List.of(scope(Scope.WHOLE, "whole", plan, options), scope(Scope.CHANGED, "changed", plan, options),
                scope(Scope.FINDINGS, "findings", plan, options)));
        List<SetView> sets = new ArrayList<>();
        Map<String, List<RowView>> byFamily = new LinkedHashMap<>();
        for (FamilyExports.Row row : plan.rows()) {
            String label = messages.get("workspace.fexport.why." + row.why().name().toLowerCase(Locale.ROOT));
            byFamily.computeIfAbsent(row.familyKey(), k -> new ArrayList<>()).add(new RowView(row.id(), row.sku(), row.title(), row.why().name().toLowerCase(Locale.ROOT), label,
                    "/console/workspace/families/" + row.rootId() + "#row-" + row.id(), row.parent()));
        }
        for (Family family : plan.families()) {
            List<RowView> rows = byFamily.get(family.parentSku());
            if (rows != null) {
                sets.add(new SetView(family.parentSku(), "/console/workspace/families/" + family.rootId(), rows));
            }
        }
        model.addAttribute("sets", sets);
        List<HeldView> held = new ArrayList<>();
        WorkspaceExports.Preview preview = plan.preview();
        if (preview != null) {
            for (WorkspaceExports.Held h : preview.held()) {
                UUID root = plan.rootOf().get(h.id());
                held.add(new HeldView(h.id(), h.sku(), h.title(), messages.get("workspace.export.held." + h.why()), h.blocks().stream().map(labels::block).toList(),
                        root == null ? null : "/console/workspace/families/" + root + "#row-" + h.id(), "not_approved".equals(h.why()) && plan.rootOf().get(h.id()) != null ? "/console/workspace/families/" + plan.rootOf().get(h.id()) + "#family-review" : null));
            }
            model.addAttribute("problems", preview.problems().stream().map(p -> messages.get("workspace.export.problem." + p)).toList());
            boolean noExcel = "nofile".equals(preview.excelProblem());
            model.addAttribute("media", List.of(new Choice("EXCEL", messages.get("workspace.export.medium.excel"), noExcel),
                    new Choice("TXT", messages.get("workspace.export.medium.txt"), false), new Choice("CLIPBOARD", messages.get("workspace.export.medium.clipboard"), false)));
            model.addAttribute("medium", preview.medium().name());
            List<Choice> encodings = new ArrayList<>();
            for (TextEncoding e : TextEncoding.values()) {
                encodings.add(new Choice(e.code(), messages.get("workspace.export.encoding." + e.name().toLowerCase(Locale.ROOT)), false));
            }
            model.addAttribute("encodings", encodings);
            model.addAttribute("encoding", preview.encoding().code());
            model.addAttribute("exportable", preview.exportable());
            model.addAttribute("untrademarked", preview.untrademarked());
            model.addAttribute("uncatalogued", preview.uncatalogued());
            model.addAttribute("opened", preview.opened());
            model.addAttribute("missingCustom", preview.missingCustom());
            model.addAttribute("gateOn", preview.gateActive());
            model.addAttribute("auditOn", preview.auditActive());
        } else {
            model.addAttribute("problems", plan.problems().stream().map(p -> messages.get("workspace.export.problem." + p)).toList());
            model.addAttribute("media", List.of());
            model.addAttribute("exportable", 0);
        }
        model.addAttribute("held", held);
        model.addAttribute("canExport", plan.canExport() && actorMay(actor, plan));
        model.addAttribute("operationColumn", plan.operationColumn());
        model.addAttribute("workspaceMode", consoleMode.workspace());
    }

    private boolean actorMay(Actor actor, FamilyExports.Plan plan) {
        return familyExports.mayExport(actor, plan.account().id(), null) || plan.preview() != null && plan.preview().exportable() > 0;
    }

    private ScopeChoice scope(Scope scope, String key, FamilyExports.Plan plan, Options options) {
        return new ScopeChoice(scope.name(), messages.get("workspace.fexport.scope." + key), plan.counts().getOrDefault(scope, 0), options.scope() == scope);
    }

    // ------------------------------------------------------------------ the preview and the export

    /**
     * {@code step=preview} (the default) shows the rows of the options; {@code step=export} makes the file. A request that wants JSON ({@code Accept: application/json}) is
     * answered with where the file is; any other gets the file, or the page of what was done.
     */
    @PostMapping
    public Object post(@AuthenticationPrincipal ConsoleUser user, @RequestParam MultiValueMap<String, String> params,
                       @RequestHeader(value = "HX-Request", required = false) String htmx, @RequestHeader(value = "Accept", required = false) String accept, Model model,
                       HttpServletResponse response) {
        noStore(response);
        if (!"export".equals(params.getFirst("step"))) {
            return render(user, params, htmx, model, response, null, true);
        }
        Actor actor = actor(user);
        List<UUID> ids = members(params);
        if (ids.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        Options options = options(params);
        int confirmed = -1;
        try {
            confirmed = Integer.parseInt(params.getFirst("confirm") == null ? "" : params.getFirst("confirm").strip());
        } catch (NumberFormatException e) {
            // an unreadable count never matches: the export stops and the dialog is shown again
        }
        try {
            WorkspaceExports.Result result = familyExports.export(actor, ids, options, confirmed);
            FamilyExports.Plan after = null;
            String account = "";
            try {
                after = familyExports.plan(actor, ids, options.with(Scope.WHOLE));
                account = after.account().name();
            } catch (RuntimeException ignored) {
                // the name is only for the page of what was done
            }
            ExportDownloads.Kept kept = new ExportDownloads.Kept(actor.clientId(), actor.accountId(), result.downloadName(), result.contentType(), result.bytes(), result.clipboard(),
                    result.exported(), result.held(), result.untrademarked(), result.uncatalogued(), result.warnings(), result.replacedCells(), result.conflicts(),
                    options.kind() == Kind.CUSTOM, account, null);
            String token = downloads.keep(actor, kept);
            boolean json = accept != null && accept.contains("application/json");
            if (token != null) {
                if (json) {
                    return ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON).header(HttpHeaders.CACHE_CONTROL, "no-store")
                            .body(Map.of("rows", result.exported(), "held", result.held(), "token", token, "clipboard", result.clipboard() != null,
                                    "download", "/console/workspace/families/export/download/" + token, "done", "/console/workspace/families/export/done/" + token));
                }
                return "redirect:/console/workspace/families/export/done/" + token;
            }
            if (result.clipboard() != null) {
                model.addAttribute("kept", kept);
                model.addAttribute("token", null);
                return "console/family-export-done";
            }
            return attachment(result.contentType(), result.downloadName(), result.bytes(), result.exported());
        } catch (WorkspaceException e) {
            response.setStatus(HttpStatus.UNPROCESSABLE_ENTITY.value());
            String error = e.code().startsWith("export.sheet.") ? sheet(e.code()) : new WorkspaceLabels(messages).error(e.code());
            if (e.code().equals("forbidden")) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN);
            }
            return render(user, params, htmx, model, response, error, true);
        }
    }

    private String sheet(String code) {
        try {
            return new WorkspaceLabels(messages).sheetProblem(SheetRejected.Reason.valueOf(code.substring("export.sheet.".length()).toUpperCase(Locale.ROOT)));
        } catch (IllegalArgumentException e) {
            return new WorkspaceLabels(messages).error("export.blocked");
        }
    }

    private static ResponseEntity<byte[]> attachment(String contentType, String name, byte[] bytes, int rows) {
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(contentType))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(name).build().toString()).header(HttpHeaders.CACHE_CONTROL, "no-store")
                .header("X-LG-Rows", Integer.toString(rows)).body(bytes);
    }

    // ------------------------------------------------------------------ what was done, and the file again

    @GetMapping("/done/{token}")
    public String done(@AuthenticationPrincipal ConsoleUser user, @PathVariable String token, Model model, HttpServletResponse response) {
        noStore(response);
        ExportDownloads.Kept kept = downloads.get(actor(user), token).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        model.addAttribute("kept", kept);
        model.addAttribute("token", token);
        return "console/family-export-done";
    }

    @GetMapping("/download/{token}")
    public ResponseEntity<byte[]> download(@AuthenticationPrincipal ConsoleUser user, @PathVariable String token) {
        ExportDownloads.Kept kept = downloads.get(actor(user), token).filter(k -> k.bytes() != null).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        return attachment(kept.contentType(), kept.name(), kept.bytes(), kept.rows());
    }
}
