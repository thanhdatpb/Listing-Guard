package com.thanhdatpb.listingguard.api.app.api;

import com.thanhdatpb.listingguard.api.app.AppNavEnabled;
import com.thanhdatpb.listingguard.api.app.Viewer;
import com.thanhdatpb.listingguard.api.app.files.ImportScreen;
import com.thanhdatpb.listingguard.api.app.files.ImportViews;
import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
import com.thanhdatpb.listingguard.api.console.ConsoleUser;
import com.thanhdatpb.listingguard.api.web.Problems;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.WorkspaceException;
import com.thanhdatpb.listingguard.workspace.sheets.SheetRejected;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.UUID;
import java.util.function.BiFunction;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * {@code /app-api/import}: the steps of an import for the screen "Nhập file" (ADR-094). With the flag of the screen off, or without the
 * workspace, every address answers 404. A refusal of the workspace or of the file reader is a 422 with its words.
 */
@RestController
@RequestMapping("/app-api/import")
@AppNavEnabled
class AppApiImportController {

    private final AppApiSupport support;
    private final ObjectProvider<ImportScreen> screens;
    private final ConsoleMessages messages;

    AppApiImportController(AppApiSupport support, ObjectProvider<ImportScreen> screens, ConsoleMessages messages) {
        this.support = support;
        this.screens = screens;
        this.messages = messages;
    }

    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<ImportViews.Start>> importStart(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                         @RequestParam(required = false) String mode,
                                                         @RequestParam(required = false) String project) {
        return step(user, request, mode, (screen, viewer) -> screen.start(viewer.actor(), mode, project));
    }

    @PostMapping(path = "/files", consumes = MediaType.MULTIPART_FORM_DATA_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<ImportViews.Stage>> importUpload(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                          @RequestParam(required = false) String mode, @RequestParam UUID account,
                                                          @RequestParam String kind,
                                                          @RequestParam(required = false) MultipartFile file,
                                                          @RequestParam(required = false) String text) throws IOException {
        boolean uploaded = file != null && !file.isEmpty();
        byte[] bytes = uploaded ? file.getBytes() : text == null || text.isBlank() ? null : text.getBytes(StandardCharsets.UTF_8);
        String name = uploaded ? file.getOriginalFilename() : null;
        return step(user, request, mode, (screen, viewer) -> screen.upload(viewer.actor(), mode, account, kind, name, bytes));
    }

    @PostMapping(path = "/sheet", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<ImportViews.Sheet>> importSheet(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                         @RequestBody ImportViews.Choice choice) {
        return step(user, request, choice.mode(), (screen, viewer) -> screen.sheet(viewer.actor(), choice));
    }

    @PostMapping(path = "/mapping", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<ImportViews.Mapping>> importMapping(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                             @RequestBody ImportViews.Choice choice) {
        return step(user, request, choice.mode(), (screen, viewer) -> screen.mapping(viewer.actor(), choice));
    }

    @PostMapping(path = "/preview", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<ImportViews.Plan>> importPreview(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                          @RequestBody ImportViews.Choice choice) {
        return step(user, request, null, (screen, viewer) -> screen.plan(viewer.actor(), choice));
    }

    @PostMapping(path = "/commit", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<ImportViews.Done>> importCommit(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                         @RequestBody ImportViews.Choice choice) {
        return step(user, request, null, (screen, viewer) -> screen.commit(viewer.actor(), choice));
    }

    @PostMapping(path = "/template", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<ImportViews.Done>> importTemplate(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                           @RequestBody ImportViews.Choice choice) {
        return step(user, request, "template", (screen, viewer) -> screen.saveTemplate(viewer.actor(), choice));
    }

    @DeleteMapping("/files/{stage}")
    ResponseEntity<Void> importCancel(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request, @PathVariable UUID stage) {
        step(user, request, null, (screen, viewer) -> {
            screen.cancel(viewer.actor(), stage);
            return stage;
        });
        return ResponseEntity.noContent().build();
    }

    private <T> ResponseEntity<AppResponse<T>> step(ConsoleUser user, HttpServletRequest request, String mode,
                                                    BiFunction<ImportScreen, Viewer, T> work) {
        ImportScreen screen = screens.getIfAvailable();
        if (screen == null || !screen.enabled()) {
            throw support.missing();
        }
        Viewer viewer = support.viewer(user, request);
        if (!screen.allowed(viewer.actor(), mode)) {
            throw support.forbidden("This account may not import.");
        }
        try {
            return support.ok(work.apply(screen, viewer), request);
        } catch (WorkspaceException e) {
            throw refused(e.code(), messages.get("workspace.error." + e.code()));
        } catch (SheetRejected e) {
            throw refused("sheet", messages.get("workspace.sheet." + e.reason().name().toLowerCase(Locale.ROOT)));
        }
    }

    private static ErrorResponseException refused(String code, String detail) {
        return new ErrorResponseException(HttpStatus.UNPROCESSABLE_ENTITY, Problems.of(HttpStatus.UNPROCESSABLE_ENTITY, code, detail), null);
    }
}
