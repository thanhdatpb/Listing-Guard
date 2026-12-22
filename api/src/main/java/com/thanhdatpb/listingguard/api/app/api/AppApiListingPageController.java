package com.thanhdatpb.listingguard.api.app.api;

import com.thanhdatpb.listingguard.api.app.AppNavEnabled;
import com.thanhdatpb.listingguard.api.app.Viewer;
import com.thanhdatpb.listingguard.api.app.listings.ListingPageScreen;
import com.thanhdatpb.listingguard.api.app.listings.ListingPageView;
import com.thanhdatpb.listingguard.api.app.uspto.UsptoCheckView;
import com.thanhdatpb.listingguard.api.console.ConsoleUser;
import jakarta.servlet.http.HttpServletRequest;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code /app-api/listings/{id}}: the page of one listing or one set, "Sửa listing" (ADR-094, step 7). The id is any listing of the set; the answer names the
 * parent. A listing the person may not see, or one that is not there, is a 404, as a page that was never there. Internal like the rest of {@code /app-api}.
 */
@RestController
@RequestMapping("/app-api/listings")
@AppNavEnabled
class AppApiListingPageController {

    private final AppApiSupport support;
    private final ObjectProvider<ListingPageScreen> screens;

    AppApiListingPageController(AppApiSupport support, ObjectProvider<ListingPageScreen> screens) {
        this.support = support;
        this.screens = screens;
    }

    @GetMapping(path = "/{id}", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<ListingPageView>> listingPage(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request, @PathVariable UUID id) {
        ListingPageScreen screen = screens.getIfAvailable();
        if (screen == null) {
            throw support.missing();
        }
        Viewer viewer = support.viewer(user, request);
        return support.ok(screen.page(viewer, id).orElseThrow(support::missing), request);
    }

    /** The findings of one row of the page, read when a person opens them: a set of a hundred children does not carry a hundred panels. */
    @PostMapping(path = "/{id}/findings/{rowId}/acknowledge", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<ListingPageView.Answer>> acknowledgeNewRisks(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                                            @PathVariable UUID id, @PathVariable UUID rowId) {
        ListingPageScreen screen = screens.getIfAvailable();
        if (screen == null) {
            throw support.missing();
        }
        Viewer viewer = support.viewer(user, request);
        return support.ok(screen.acknowledge(viewer, id, rowId).orElseThrow(support::missing), request);
    }

    /** Asks the USPTO again about the filing a stored finding of the row names (ADR-113). */
    @PostMapping(path = "/{id}/findings/{rowId}/uspto-check", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<UsptoCheckView.Answer>> checkListingFindingAtUspto(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                                                  @PathVariable UUID id, @PathVariable UUID rowId,
                                                                                  @RequestBody UsptoCheckView.Request body) {
        ListingPageScreen screen = screens.getIfAvailable();
        if (screen == null) {
            throw support.missing();
        }
        Viewer viewer = support.viewer(user, request);
        return support.ok(screen.askUspto(viewer, id, rowId, body.serial()).orElseThrow(support::missing), request);
    }

    @GetMapping(path = "/{id}/findings/{rowId}", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<ListingPageView.Findings>> listingFindings(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                                          @PathVariable UUID id, @PathVariable UUID rowId) {
        ListingPageScreen screen = screens.getIfAvailable();
        if (screen == null) {
            throw support.missing();
        }
        Viewer viewer = support.viewer(user, request);
        return support.ok(screen.findings(viewer, id, rowId).orElseThrow(support::missing), request);
    }
}
