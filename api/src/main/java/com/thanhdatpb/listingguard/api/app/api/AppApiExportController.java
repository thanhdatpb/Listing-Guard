package com.thanhdatpb.listingguard.api.app.api;

import com.thanhdatpb.listingguard.api.app.AppNavEnabled;
import com.thanhdatpb.listingguard.api.app.Viewer;
import com.thanhdatpb.listingguard.api.app.files.ExportScreen;
import com.thanhdatpb.listingguard.api.app.files.ExportViews;
import com.thanhdatpb.listingguard.api.app.files.SetExportScreen;
import com.thanhdatpb.listingguard.api.console.ConsoleUser;
import com.thanhdatpb.listingguard.api.web.Problems;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.WorkspaceException;
import jakarta.servlet.http.HttpServletRequest;
import java.util.UUID;
import java.util.function.BiFunction;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code /app-api/export}: the screen "Xuất file" (ADR-094). With the flag of the screen off, or without the workspace, every address answers
 * 404, and so does an account the person may not see. A refusal of the export is a 422 with its words.
 */
@RestController
@RequestMapping("/app-api/export")
@AppNavEnabled
class AppApiExportController {

    private final AppApiSupport support;
    private final ObjectProvider<ExportScreen> screens;
    private final ObjectProvider<SetExportScreen> sets;

    AppApiExportController(AppApiSupport support, ObjectProvider<ExportScreen> screens, ObjectProvider<SetExportScreen> sets) {
        this.support = support;
        this.screens = screens;
        this.sets = sets;
    }

    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<ExportViews.Form>> exportForm(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                       @RequestParam(required = false) UUID account,
                                                       @RequestParam(required = false) String status) {
        return support.ok(run(user, request, (screen, viewer) -> screen.form(viewer.actor(), account, status).orElseThrow(support::missing)), request);
    }

    @PostMapping(path = "/preview", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<ExportViews.Plan>> exportPreview(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                          @RequestBody ExportViews.Choice choice) {
        return support.ok(run(user, request, (screen, viewer) -> screen.plan(viewer.actor(), choice).orElseThrow(support::missing)), request);
    }

    @PostMapping(path = "/file", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<byte[]> exportFile(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request, @RequestBody ExportViews.Choice choice) {
        ExportScreen.File file = run(user, request, (screen, viewer) -> screen.file(viewer.actor(), choice).orElseThrow(support::missing));
        return attachment(file);
    }

    @PostMapping(path = "/paste", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<ExportViews.Paste>> exportPaste(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                         @RequestBody ExportViews.Choice choice) {
        return support.ok(run(user, request, (screen, viewer) -> screen.paste(viewer.actor(), choice).orElseThrow(support::missing)), request);
    }

    @PostMapping(path = "/sets/preview", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<ExportViews.SetPlan>> exportSetsPreview(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                                 @RequestBody ExportViews.SetChoice choice) {
        return support.ok(runSets(user, request, (screen, viewer) -> screen.plan(viewer.actor(), choice).orElseThrow(support::missing)), request);
    }

    @PostMapping(path = "/sets/file", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<byte[]> exportSetsFile(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                          @RequestBody ExportViews.SetChoice choice) {
        return attachment(runSets(user, request, (screen, viewer) -> screen.file(viewer.actor(), choice).orElseThrow(support::missing)));
    }

    @PostMapping(path = "/sets/paste", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<ExportViews.Paste>> exportSetsPaste(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                             @RequestBody ExportViews.SetChoice choice) {
        return support.ok(runSets(user, request, (screen, viewer) -> screen.paste(viewer.actor(), choice).orElseThrow(support::missing)), request);
    }

    @GetMapping(path = "/changes", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<ExportViews.Changes>> exportChanges(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                             @RequestParam(required = false) String project,
                                                             @RequestParam(required = false) UUID account,
                                                             @RequestParam(required = false) String owner,
                                                             @RequestParam(defaultValue = "1") int page) {
        return support.ok(runSets(user, request,
                (screen, viewer) -> screen.changes(viewer.actor(), project, account, owner, page).orElseThrow(support::missing)), request);
    }

    @GetMapping(path = "/changes/{member}", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<ExportViews.Diff>> exportChangeDiff(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                             @PathVariable UUID member) {
        return support.ok(runSets(user, request, (screen, viewer) -> screen.diff(viewer.actor(), member).orElseThrow(support::missing)), request);
    }

    @GetMapping(path = "/posted", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<ExportViews.Posted>> exportPosted(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                           @RequestParam(required = false) UUID account,
                                                           @RequestParam(defaultValue = "1") int page) {
        return support.ok(run(user, request, (screen, viewer) -> screen.posted(viewer.actor(), account, page).orElseThrow(support::missing)), request);
    }

    @PostMapping(path = "/posted", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<ExportViews.Marked>> exportMarkPosted(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                               @RequestBody ExportViews.Mark mark) {
        return support.ok(run(user, request, (screen, viewer) -> screen.mark(viewer.actor(), mark).orElseThrow(support::missing)), request);
    }

    @GetMapping(path = "/templates/{id}/file")
    ResponseEntity<byte[]> exportTemplateFile(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request, @PathVariable UUID id) {
        return attachment(run(user, request, (screen, viewer) -> screen.templateFile(viewer.actor(), id).orElseThrow(support::missing)));
    }

    /** Nothing is kept: the bytes go in the answer, as an attachment the browser saves. */
    private static ResponseEntity<byte[]> attachment(ExportScreen.File file) {
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(file.contentType()))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(file.name()).build().toString())
                .header("X-Content-Type-Options", "nosniff").cacheControl(CacheControl.noStore()).body(file.bytes());
    }

    private <T> T runSets(ConsoleUser user, HttpServletRequest request, BiFunction<SetExportScreen, Viewer, T> work) {
        SetExportScreen screen = sets.getIfAvailable();
        if (screen == null) {
            throw support.missing();
        }
        return run(user, request, (export, viewer) -> work.apply(screen, viewer));
    }

    private <T> T run(ConsoleUser user, HttpServletRequest request, BiFunction<ExportScreen, Viewer, T> work) {
        ExportScreen screen = screens.getIfAvailable();
        if (screen == null || !screen.enabled()) {
            throw support.missing();
        }
        Viewer viewer = support.viewer(user, request);
        try {
            return work.apply(screen, viewer);
        } catch (WorkspaceException e) {
            throw new ErrorResponseException(HttpStatus.UNPROCESSABLE_ENTITY,
                    Problems.of(HttpStatus.UNPROCESSABLE_ENTITY, e.code(), screen.refusal(e.code())), null);
        }
    }
}
