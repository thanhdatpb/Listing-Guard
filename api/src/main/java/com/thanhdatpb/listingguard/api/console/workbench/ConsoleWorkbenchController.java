package com.thanhdatpb.listingguard.api.console.workbench;

import com.thanhdatpb.listingguard.api.app.duplicates.WorkbenchDuplicates;
import com.thanhdatpb.listingguard.api.app.workbench.AuditPanelView;
import com.thanhdatpb.listingguard.api.app.workbench.SidebarView;
import com.thanhdatpb.listingguard.api.app.workbench.WorkbenchScreen;
import com.thanhdatpb.listingguard.api.app.workbench.WorkbenchView;
import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
import com.thanhdatpb.listingguard.api.console.ConsoleUser;
import com.thanhdatpb.listingguard.api.console.workspace.ConsoleWorkspaceEditorController.FieldView;
import com.thanhdatpb.listingguard.api.console.workspace.WorkbenchEditorParts;
import com.thanhdatpb.listingguard.api.workspace.ListingEditor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.WorkspaceException;
import com.thanhdatpb.listingguard.api.workspace.assets.ListingAssets;
import com.thanhdatpb.listingguard.api.workspace.page.DraftCheckLimiter;
import com.thanhdatpb.listingguard.api.workspace.page.DraftChecker;
import com.thanhdatpb.listingguard.api.workspace.workbench.WorkbenchEnabled;
import com.thanhdatpb.listingguard.image.upload.UploadedImage;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/**
 * The split-pane Workbench (ADR-081 §2.5): the page of a listing in three columns and the fragments htmx asks for. Everything it shows and does is
 * {@link WorkbenchScreen}'s: this class only reads the request, puts the records in the model and picks the status. Every answer is {@code no-store} (it shows
 * listing text) and a fragment names the listing it is about in {@value #LISTING_HEADER}, so that the page drops an answer that comes too late and treats an
 * answer without it (a sign-in page, an error) as a reason to load the whole page.
 */
@Controller
@RequestMapping("/console/workbench")
@WorkbenchEnabled
public class ConsoleWorkbenchController {

    static final String LISTING_HEADER = "X-Workbench-Listing";
    private static final String PAGE = "console/workbench/index";
    private static final String PANES = "console/workbench/switch-oob :: panes";

    /** A column whose stored text is not what the person typed, after a save that was refused because somebody else saved first. */
    public record Difference(String header, String theirs, String yours) {
    }

    private final WorkbenchScreen screen;
    private final WorkbenchEditorParts parts;
    private final ConsoleMessages messages;

    private final WorkbenchDuplicates duplicates;
    private final int assetLimit;

    public ConsoleWorkbenchController(WorkbenchScreen screen, WorkbenchEditorParts parts, ConsoleMessages messages, WorkbenchDuplicates duplicates,
                                      @org.springframework.beans.factory.annotation.Value("${listing-guard.workspace.assets.max-per-listing:20}") int assetLimit) {
        this.assetLimit = assetLimit;
        this.duplicates = duplicates;
        this.screen = screen;
        this.parts = parts;
        this.messages = messages;
    }

    private static void noStore(HttpServletResponse response) {
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
    }

    private static boolean htmx(String header) {
        return "true".equalsIgnoreCase(header);
    }

    @GetMapping("/{id}")
    public String page(@AuthenticationPrincipal ConsoleUser user, @PathVariable UUID id, @RequestParam Map<String, String> params, Model model,
                       HttpServletResponse response) {
        noStore(response);
        WorkbenchScreen.Opened opened = screen.open(user, id, params);
        fill(model, opened.top(), opened.can(), opened.editor(), opened.audit());
        sidebarModel(model, opened.sidebar(), id, params);
        return PAGE;
    }

    /** The middle and the right column of another listing, swapped in without loading the page; without a script it is the whole page. */
    @GetMapping("/{id}/panes")
    public String panes(@AuthenticationPrincipal ConsoleUser user, @PathVariable UUID id, @RequestParam Map<String, String> params, Model model,
                        @RequestHeader(name = "HX-Request", required = false) String htmx, HttpServletResponse response) {
        noStore(response);
        String address = "/console/workbench/" + id + WorkbenchScreen.listQuery(params);
        if (!htmx(htmx)) {
            return "redirect:" + address;
        }
        WorkbenchScreen.Panes panes = screen.panes(user, id, params);
        fill(model, panes.top(), panes.can(), panes.editor(), panes.audit());
        response.setHeader(LISTING_HEADER, id.toString());
        response.setHeader("HX-Push-Url", address);
        return PANES;
    }

    /** The tab "Trùng nội bộ" (ADR-082 §3.3), asked for when it is opened; without a script it is the page of the listing. */
    @GetMapping("/{id}/duplicates")
    public String duplicates(@AuthenticationPrincipal ConsoleUser user, @PathVariable UUID id, Model model,
                             @RequestHeader(name = "HX-Request", required = false) String htmx, HttpServletResponse response) {
        noStore(response);
        if (!htmx(htmx)) {
            return "redirect:/console/workbench/" + id;
        }
        model.addAttribute("tab", duplicates.of(user, id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND)));
        response.setHeader(LISTING_HEADER, id.toString());
        return "console/workbench/audit-panel :: duplicates";
    }

    /** The left column around one listing, for its search box. */
    @GetMapping("/sidebar")
    public String sidebar(@AuthenticationPrincipal ConsoleUser user, @RequestParam("listing") UUID listing, @RequestParam Map<String, String> params,
                          Model model, HttpServletResponse response) {
        noStore(response);
        Map<String, String> list = listParams(params);
        sidebarModel(model, screen.sidebar(user, listing, list), listing, list);
        response.setHeader(LISTING_HEADER, listing.toString());
        return "console/workbench/sku-sidebar :: skus";
    }

    /** What the checks say of the text in the inputs, which nothing has saved (ADR-081 §2.6). Writes nothing. */
    @PostMapping("/live-check")
    public String liveCheck(@AuthenticationPrincipal ConsoleUser user, @RequestParam("listing") UUID listing, @RequestParam Map<String, String> params,
                            Model model, HttpServletResponse response) {
        noStore(response);
        response.setHeader(LISTING_HEADER, listing.toString());
        WorkbenchScreen.Live live;
        try {
            live = screen.live(user, listing, DraftChecker.posted(params), signature(params));
        } catch (DraftCheckLimiter.Limited e) {
            response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
            response.setHeader(HttpHeaders.RETRY_AFTER, String.valueOf(e.retryAfterSeconds()));
            model.addAttribute("status", messages.get("wb.page.limited", e.retryAfterSeconds()));
            return "console/workbench/switch-oob :: limited";
        }
        model.addAttribute("audit", live.audit());
        model.addAttribute("marks", live.marks());
        model.addAttribute("fieldIds", params.keySet().stream().filter(name -> name.matches("fid\\.[A-Za-z0-9_-]{1,64}")).map(name -> name.substring(4)).toList());
        return "console/workbench/switch-oob :: live";
    }

    @PostMapping("/{id}/save")
    public String save(@AuthenticationPrincipal ConsoleUser user, @PathVariable UUID id, @RequestParam Map<String, String> params, Model model,
                       @RequestHeader(name = "HX-Request", required = false) String htmx, RedirectAttributes redirect, HttpServletResponse response) {
        noStore(response);
        response.setHeader(LISTING_HEADER, id.toString());
        // the form posts the listing and its fields; the list the person came from is in the address
        Map<String, String> query = listParams(params);
        Map<String, String> typed = DraftChecker.posted(params);
        try {
            ListingEditor.Saved saved = screen.save(user, id, version(params), typed);
            String notice = messages.get(!saved.changed() ? "workspace.edit.unchanged" : saved.readyReverted() ? "workspace.edit.saved.draft" : "workspace.edit.saved");
            if (!htmx(htmx)) {
                redirect.addFlashAttribute("notice", notice);
                return "redirect:/console/workbench/" + id + WorkbenchScreen.listQuery(query);
            }
            WorkbenchScreen.Panes panes = screen.panesAfter(user, id, query, Map.of());
            fill(model, panes.top(), panes.can(), panes.editor(), panes.audit());
            model.addAttribute("notice", notice);
            return PANES;
        } catch (ListingEditor.VersionConflict conflict) {
            response.setStatus(HttpStatus.CONFLICT.value());
            model.addAttribute("conflict", differences(screen.panesAfter(user, id, query, Map.of()), typed));
        } catch (WorkspaceException e) {
            if ("forbidden".equals(e.code())) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN);
            }
            response.setStatus(HttpStatus.UNPROCESSABLE_ENTITY.value());
            model.addAttribute("error", parts.error(e.code()));
        }
        // refused: the inputs keep what was typed
        WorkbenchScreen.Panes panes = screen.panesAfter(user, id, query, typed);
        fill(model, panes.top(), panes.can(), panes.editor(), panes.audit());
        model.addAttribute("kept", true);
        if (htmx(htmx)) {
            return PANES;
        }
        sidebarModel(model, screen.sidebar(user, id, query), id, query);
        return PAGE;
    }

    /**
     * Reading the text of a picture (ADR-082 §2): a new file is kept first, then read; or a stored one is read. Only the pictures and their findings are
     * answered, so the typed text of the page stays.
     */
    @PostMapping("/{id}/ocr")
    public String ocr(@AuthenticationPrincipal ConsoleUser user, @PathVariable UUID id, @RequestParam(name = "asset", required = false) UUID asset,
                      @RequestParam(name = "file", required = false) MultipartFile file, @RequestParam(name = "kind", defaultValue = "DESIGN") String kind,
                      Model model, @RequestHeader(name = "HX-Request", required = false) String htmx, HttpServletResponse response) {
        noStore(response);
        response.setHeader(LISTING_HEADER, id.toString());
        String problem = null;
        WorkbenchScreen.Pictures pictures = null;
        try {
            UUID chosen = asset;
            if (file != null && !file.isEmpty()) {
                // the size is asked before the bytes are read into memory
                if (file.getSize() > UploadedImage.MAX_BYTES) {
                    response.setStatus(HttpStatus.CONTENT_TOO_LARGE.value());
                    problem = messages.get("workspace.asset.error.too-large", Long.toString(UploadedImage.MAX_BYTES / (1024 * 1024)));
                    chosen = null;
                } else {
                    chosen = screen.addPicture(user, id, kind(kind), file.getBytes());
                }
            } else if (chosen == null) {
                response.setStatus(HttpStatus.UNPROCESSABLE_ENTITY.value());
                problem = messages.get("workspace.asset.error.empty");
            }
            if (problem == null) {
                pictures = screen.read(user, id, chosen);
            }
        } catch (IOException e) {
            response.setStatus(HttpStatus.UNPROCESSABLE_ENTITY.value());
            problem = messages.get("workspace.asset.error.empty");
        } catch (ListingAssets.AssetException e) {
            problem = refusal(e, response);
        } catch (WorkbenchScreen.OcrBusy e) {
            // a new picture is kept all the same: it is in the list below and can be read in a moment
            response.setStatus((e.ownLimit() ? HttpStatus.TOO_MANY_REQUESTS : HttpStatus.SERVICE_UNAVAILABLE).value());
            response.setHeader(HttpHeaders.RETRY_AFTER, String.valueOf(e.retryAfterSeconds()));
            problem = messages.get("wb.pic.busy", e.retryAfterSeconds());
        }
        if (!htmx(htmx)) {
            return "redirect:/console/workbench/" + id;
        }
        picturesModel(model, pictures == null ? screen.pictures(user, id) : pictures);
        model.addAttribute("pictureProblem", problem);
        return "console/workbench/switch-oob :: pictures";
    }

    /** The bytes of a picture of the listing, for the page's own image tags. */
    @GetMapping("/{id}/picture/{assetId}")
    public ResponseEntity<byte[]> picture(@AuthenticationPrincipal ConsoleUser user, @PathVariable UUID id, @PathVariable UUID assetId) {
        ListingAssets.Content content = screen.picture(user, id, assetId).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(content.mime()))
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .header("X-Content-Type-Options", "nosniff")
                .header(HttpHeaders.CONTENT_DISPOSITION, "inline")
                .header("Content-Security-Policy", "default-src 'none'; sandbox")
                .body(content.bytes());
    }

    private static ListingAssets.Kind kind(String kind) {
        try {
            return ListingAssets.Kind.valueOf(kind.strip().toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
    }

    private String refusal(ListingAssets.AssetException e, HttpServletResponse response) {
        String key = switch (e.reason()) {
            case NOT_FOUND -> throw new ResponseStatusException(HttpStatus.NOT_FOUND);
            case FORBIDDEN -> throw new ResponseStatusException(HttpStatus.FORBIDDEN);
            case NOT_A_PICTURE -> {
                response.setStatus(HttpStatus.UNSUPPORTED_MEDIA_TYPE.value());
                yield "unsupported";
            }
            case TOO_MANY -> {
                response.setStatus(HttpStatus.CONFLICT.value());
                yield "limit-reached";
            }
            case BUSY -> {
                response.setStatus(HttpStatus.SERVICE_UNAVAILABLE.value());
                response.setHeader(HttpHeaders.RETRY_AFTER, "5");
                yield "busy";
            }
        };
        return messages.get("workspace.asset.error." + key, Long.toString(UploadedImage.MAX_BYTES / (1024 * 1024)),
                Long.toString(UploadedImage.MAX_PIXELS / 1_000_000), Integer.toString(assetLimit));
    }

    private static void picturesModel(Model model, WorkbenchScreen.Pictures pictures) {
        model.addAttribute("ocr", pictures.ocr());
        model.addAttribute("pictureListing", pictures.listingId());
        model.addAttribute("canChangePictures", pictures.canChange());
        model.addAttribute("reading", pictures.reading());
    }

    private static List<Difference> differences(WorkbenchScreen.Panes stored, Map<String, String> typed) {
        List<Difference> rows = new ArrayList<>();
        for (FieldView field : WorkbenchEditorParts.fields(stored.editor().groups())) {
            String yours = typed.get(field.key());
            if (yours == null || field.readOnly()) {
                continue;
            }
            String normalized = yours.replace("\r\n", "\n");
            String theirs = field.value() == null ? "" : field.value().replace("\r\n", "\n");
            if (!normalized.equals(theirs)) {
                rows.add(new Difference(field.header().isBlank() ? field.key() : field.header(), theirs, normalized));
            }
        }
        return rows;
    }

    private void fill(Model model, WorkbenchView.Top top, WorkbenchView.Can can, WorkbenchView.Editor editor, AuditPanelView audit) {
        model.addAttribute("top", top);
        model.addAttribute("can", can);
        model.addAttribute("editor", editor);
        model.addAttribute("audit", audit);
        model.addAttribute("duplicatesOn", duplicates.available());
        model.addAttribute("marks", editor.marks());
        picturesModel(model, new WorkbenchScreen.Pictures(top.id(), can.readPictures(), audit.ocr(), null));
        model.addAttribute("fieldIds", WorkbenchEditorParts.fields(editor.groups()).stream().map(FieldView::id).toList());
    }

    private static void sidebarModel(Model model, SidebarView sidebar, UUID current, Map<String, String> params) {
        model.addAttribute("sidebar", sidebar);
        model.addAttribute("sidebarListing", current);
        Map<String, String> keep = listParams(params);
        keep.remove("q");
        model.addAttribute("keep", keep);
        model.addAttribute("search", params.getOrDefault("q", ""));
    }

    /** The parameters of the list the person came from, without anything of the form. */
    private static Map<String, String> listParams(Map<String, String> params) {
        Map<String, String> list = new LinkedHashMap<>();
        for (String name : List.of("account", "marketplace", "status", "owner", "check", "q", "project", "page", "nav")) {
            String value = params.get(name);
            if (value != null && !value.isBlank()) {
                list.put(name, value);
            }
        }
        return list;
    }

    private static String signature(Map<String, String> params) {
        String sig = params.getOrDefault("sig", "");
        return sig.matches(WorkbenchScreen.SIG_PATTERN) ? sig : "";
    }

    private static long version(Map<String, String> params) {
        try {
            return Long.parseLong(params.getOrDefault("version", "").strip());
        } catch (NumberFormatException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
    }
}
