package com.thanhdatpb.listingguard.api.app.api;

import com.thanhdatpb.listingguard.api.app.AppNavEnabled;
import com.thanhdatpb.listingguard.api.app.Viewer;
import com.thanhdatpb.listingguard.api.app.listings.DesignScreen;
import com.thanhdatpb.listingguard.api.app.listings.DesignView;
import com.thanhdatpb.listingguard.api.console.ConsoleUser;
import jakarta.servlet.http.HttpServletRequest;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** The printed design of a listing (ADR-107): what it is, the statement that it has no text, and its confirmation. Internal like the rest of {@code /app-api}. */
@RestController
@RequestMapping("/app-api/listings")
@ConditionalOnExpression(AppNavEnabled.EXPRESSION)
class AppApiDesignController {

    private final AppApiSupport support;
    private final ObjectProvider<DesignScreen> screens;

    AppApiDesignController(AppApiSupport support, ObjectProvider<DesignScreen> screens) {
        this.support = support;
        this.screens = screens;
    }

    @GetMapping(path = "/{id}/design", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<DesignView.Design>> readDesign(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request, @PathVariable UUID id,
                                                              @RequestParam(name = "row", required = false) UUID row) {
        Viewer viewer = support.viewer(user, request);
        return support.ok(screen().read(viewer, id, row).orElseThrow(support::missing), request);
    }

    record NoText(boolean declared) {
    }

    @PostMapping(path = "/{id}/design/no-text", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<DesignView.Answer>> declareDesignNoText(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                                       @PathVariable UUID id, @RequestBody NoText statement) {
        Viewer viewer = support.viewer(user, request);
        return support.ok(screen().declareNoText(viewer, id, statement.declared()).orElseThrow(support::missing), request);
    }

    /** {@code identity} is the design the person looked at. */
    record Confirmation(String identity) {
    }

    @PostMapping(path = "/{id}/design/confirm", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<DesignView.Answer>> confirmDesign(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                                 @PathVariable UUID id, @RequestBody Confirmation confirmation) {
        Viewer viewer = support.viewer(user, request);
        return support.ok(screen().confirm(viewer, id, confirmation.identity()).orElseThrow(support::missing), request);
    }

    @PostMapping(path = "/{id}/design/revoke", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<DesignView.Answer>> revokeDesignConfirmation(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                                            @PathVariable UUID id) {
        Viewer viewer = support.viewer(user, request);
        return support.ok(screen().revoke(viewer, id).orElseThrow(support::missing), request);
    }

    private DesignScreen screen() {
        DesignScreen screen = screens.getIfAvailable();
        if (screen == null) {
            throw support.missing();
        }
        return screen;
    }
}
