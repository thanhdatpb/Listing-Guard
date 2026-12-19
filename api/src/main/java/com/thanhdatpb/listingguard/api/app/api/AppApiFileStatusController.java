package com.thanhdatpb.listingguard.api.app.api;

import com.thanhdatpb.listingguard.api.app.AppNavEnabled;
import com.thanhdatpb.listingguard.api.app.files.FileStatusScreen;
import com.thanhdatpb.listingguard.api.console.ConsoleUser;
import jakarta.servlet.http.HttpServletRequest;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** {@code /app-api/export/files}: the state of each produced file of the accounts the person sees. */
@RestController
@AppNavEnabled
class AppApiFileStatusController {

    private final AppApiSupport support;
    private final ObjectProvider<FileStatusScreen> screens;

    AppApiFileStatusController(AppApiSupport support, ObjectProvider<FileStatusScreen> screens) {
        this.support = support;
        this.screens = screens;
    }

    @GetMapping(path = "/app-api/export/files", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<FileStatusScreen.Page>> producedFiles(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                                     @RequestParam(required = false) UUID account,
                                                                     @RequestParam(required = false) FileStatusScreen.FileKind kind,
                                                                     @RequestParam(required = false) FileStatusScreen.FileState status) {
        FileStatusScreen screen = screens.getIfAvailable();
        if (screen == null) {
            throw support.missing();
        }
        return support.ok(screen.page(support.viewer(user, request).actor(), account, kind, status), request);
    }
}
