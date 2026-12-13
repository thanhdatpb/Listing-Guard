package com.thanhdatpb.listingguard.api.app.api;

import com.thanhdatpb.listingguard.api.app.AppNavEnabled;
import com.thanhdatpb.listingguard.api.app.Viewer;
import com.thanhdatpb.listingguard.api.app.listings.ListingPageView;
import com.thanhdatpb.listingguard.api.app.listings.ListingToolsScreen;
import com.thanhdatpb.listingguard.api.console.ConsoleUser;
import jakarta.servlet.http.HttpServletRequest;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The tools of the page of a listing or a set (ADR-094, step 7c): {@code POST /app-api/listings/{id}/status} (ready to export or back to a draft),
 * {@code /owner}, {@code /columns} and {@code /operation} (what an operation on a column of the grid would change). A result a person can act on is in the
 * answer; a listing they may not see is a 404 and one they may not change a 403. Internal like the rest of {@code /app-api}.
 */
@RestController
@RequestMapping("/app-api/listings")
@AppNavEnabled
class AppApiListingToolsController {

    private final AppApiSupport support;
    private final ObjectProvider<ListingToolsScreen> screens;

    AppApiListingToolsController(AppApiSupport support, ObjectProvider<ListingToolsScreen> screens) {
        this.support = support;
        this.screens = screens;
    }

    @PostMapping(path = "/{id}/status", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<ListingPageView.Answer>> changeListingStatus(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                                            @PathVariable UUID id, @RequestBody ListingPageView.StatusChange change) {
        Viewer viewer = support.viewer(user, request);
        return support.ok(screen().status(viewer, id, change).orElseThrow(support::missing), request);
    }

    @PostMapping(path = "/{id}/owner", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<ListingPageView.Answer>> changeListingOwner(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                                           @PathVariable UUID id, @RequestBody ListingPageView.OwnerChange change) {
        Viewer viewer = support.viewer(user, request);
        return support.ok(screen().owner(viewer, id, change).orElseThrow(support::missing), request);
    }

    @PostMapping(path = "/{id}/delete", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<ListingPageView.Answer>> deleteListing(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                                      @PathVariable UUID id, @RequestBody ListingPageView.DeleteChange change) {
        Viewer viewer = support.viewer(user, request);
        return support.ok(screen().delete(viewer, id, change).orElseThrow(support::missing), request);
    }

    @PostMapping(path = "/{id}/columns", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<ListingPageView.Answer>> changeListingColumns(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                                             @PathVariable UUID id, @RequestBody ListingPageView.ColumnsChange change) {
        Viewer viewer = support.viewer(user, request);
        return support.ok(screen().columns(viewer, id, change).orElseThrow(support::missing), request);
    }

    @PostMapping(path = "/{id}/operation", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<ListingPageView.Operated>> previewListingOperation(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                                                  @PathVariable UUID id, @RequestBody ListingPageView.Operation operation) {
        Viewer viewer = support.viewer(user, request);
        return support.ok(screen().operate(viewer, id, operation).orElseThrow(support::missing), request);
    }

    private ListingToolsScreen screen() {
        ListingToolsScreen screen = screens.getIfAvailable();
        if (screen == null) {
            throw support.missing();
        }
        return screen;
    }
}
