package com.thanhdatpb.listingguard.api.app.api;

import com.thanhdatpb.listingguard.api.app.AppNavEnabled;
import com.thanhdatpb.listingguard.api.app.Viewer;
import com.thanhdatpb.listingguard.api.app.listings.ListingPreviewScreen;
import com.thanhdatpb.listingguard.api.app.listings.ListingPreviewView;
import com.thanhdatpb.listingguard.api.console.ConsoleUser;
import jakarta.servlet.http.HttpServletRequest;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code /app-api/listings/{id}/preview}: the saved listing as its marketplace would draw it (ADR-121). {@code row} names a listing of the same set; without it the
 * listing of the address is drawn. A 404 while the preview is off, for a listing the person may not see and for a row of another set.
 */
@RestController
@RequestMapping("/app-api/listings")
@AppNavEnabled
class AppApiListingPreviewController {

    private final AppApiSupport support;
    private final ObjectProvider<ListingPreviewScreen> screens;

    AppApiListingPreviewController(AppApiSupport support, ObjectProvider<ListingPreviewScreen> screens) {
        this.support = support;
        this.screens = screens;
    }

    @GetMapping(path = "/{id}/preview", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<ListingPreviewView>> listingPreview(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request, @PathVariable UUID id,
                                                                   @RequestParam(required = false) UUID row) {
        ListingPreviewScreen screen = screens.getIfAvailable();
        if (screen == null) {
            throw support.missing();
        }
        Viewer viewer = support.viewer(user, request);
        return support.ok(screen.preview(viewer, id, row).orElseThrow(support::missing), request);
    }
}
