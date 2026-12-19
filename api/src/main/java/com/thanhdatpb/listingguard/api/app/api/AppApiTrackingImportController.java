package com.thanhdatpb.listingguard.api.app.api;

import com.thanhdatpb.listingguard.api.app.AppNavEnabled;
import com.thanhdatpb.listingguard.api.app.Viewer;
import com.thanhdatpb.listingguard.api.app.files.ImportViews;
import com.thanhdatpb.listingguard.api.app.files.TrackingImportScreen;
import com.thanhdatpb.listingguard.api.app.files.TrackingImportViews;
import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
import com.thanhdatpb.listingguard.api.console.ConsoleUser;
import com.thanhdatpb.listingguard.api.web.Problems;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.WorkspaceException;
import com.thanhdatpb.listingguard.workspace.sheets.SheetRejected;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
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

/** {@code /app-api/tracking-import}: the steps of the import of a listing tracking sheet. Refusals are answered as those of an import. */
@RestController
@RequestMapping("/app-api/tracking-import")
@AppNavEnabled
class AppApiTrackingImportController {

    private final AppApiSupport support;
    private final ObjectProvider<TrackingImportScreen> screens;
    private final ConsoleMessages messages;

    AppApiTrackingImportController(AppApiSupport support, ObjectProvider<TrackingImportScreen> screens, ConsoleMessages messages) {
        this.support = support;
        this.screens = screens;
        this.messages = messages;
    }

    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<TrackingImportViews.Start>> trackingStart(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                                         @RequestParam(required = false) String project) {
        return step(user, request, (screen, viewer) -> screen.start(viewer.actor(), project));
    }

    @GetMapping(path = "/listings/{id}", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<TrackingImportViews.Rows>> trackingRows(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                                       @PathVariable UUID id) {
        TrackingImportScreen screen = screens.getIfAvailable();
        if (screen == null) {
            throw support.missing();
        }
        return support.ok(screen.rows(support.viewer(user, request).actor(), id).orElseThrow(support::missing), request);
    }

    @PostMapping(path = "/files", consumes = MediaType.MULTIPART_FORM_DATA_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<ImportViews.Stage>> trackingUpload(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                                  @RequestParam MultipartFile file) throws IOException {
        byte[] bytes = file.getBytes();
        String name = file.getOriginalFilename();
        return step(user, request, (screen, viewer) -> screen.upload(viewer.actor(), name, bytes));
    }

    @PostMapping(path = "/sheet", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<TrackingImportViews.Sheet>> trackingSheet(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                                         @RequestBody TrackingImportViews.Choice choice) {
        return step(user, request, (screen, viewer) -> screen.sheet(viewer.actor(), choice));
    }

    @PostMapping(path = "/values", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<TrackingImportViews.Values>> trackingValues(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                                           @RequestBody TrackingImportViews.Choice choice) {
        return step(user, request, (screen, viewer) -> screen.values(viewer.actor(), choice));
    }

    @PostMapping(path = "/preview", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<TrackingImportViews.Plan>> trackingPreview(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                                          @RequestBody TrackingImportViews.Choice choice) {
        return step(user, request, (screen, viewer) -> screen.plan(viewer.actor(), choice));
    }

    @PostMapping(path = "/commit", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<TrackingImportViews.Done>> trackingCommit(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                                         @RequestBody TrackingImportViews.Choice choice) {
        return step(user, request, (screen, viewer) -> screen.commit(viewer.actor(), choice));
    }

    @DeleteMapping("/files/{stage}")
    ResponseEntity<Void> trackingCancel(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request, @PathVariable UUID stage) {
        step(user, request, (screen, viewer) -> {
            screen.cancel(viewer.actor(), stage);
            return stage;
        });
        return ResponseEntity.noContent().build();
    }

    private <T> ResponseEntity<AppResponse<T>> step(ConsoleUser user, HttpServletRequest request,
                                                    BiFunction<TrackingImportScreen, Viewer, T> work) {
        TrackingImportScreen screen = screens.getIfAvailable();
        if (screen == null) {
            throw support.missing();
        }
        Viewer viewer = support.viewer(user, request);
        if (!screen.allowed(viewer.actor())) {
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
