package com.thanhdatpb.listingguard.api.app.api;

import com.thanhdatpb.listingguard.api.app.AppNavEnabled;
import com.thanhdatpb.listingguard.api.app.Viewer;
import com.thanhdatpb.listingguard.api.app.listings.BulkFixScreen;
import com.thanhdatpb.listingguard.api.app.listings.BulkFixView;
import com.thanhdatpb.listingguard.api.app.listings.ListingPageView;
import com.thanhdatpb.listingguard.api.console.ConsoleUser;
import jakarta.servlet.http.HttpServletRequest;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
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

/**
 * The bulk fix of ADR-073 (ADR-094, step 7h): {@code GET /app-api/bulk-fix} for a group of the queue and {@code POST /app-api/bulk-fix/selection} for a selection of
 * the list (step 1), {@code POST /preview} and {@code GET /preview/{token}} with its {@code /cancel} and {@code /select} (step 2), {@code POST /preview/{token}/apply}
 * (step 3), and the runs with their undo. Nothing is written before the apply. Internal like the rest of {@code /app-api}.
 */
@RestController
@RequestMapping("/app-api/bulk-fix")
@AppNavEnabled
class AppApiBulkFixController {

    private final AppApiSupport support;
    private final ObjectProvider<BulkFixScreen> screens;

    AppApiBulkFixController(AppApiSupport support, ObjectProvider<BulkFixScreen> screens) {
        this.support = support;
        this.screens = screens;
    }

    private BulkFixScreen screen() {
        BulkFixScreen screen = screens.getIfAvailable();
        if (screen == null) {
            throw support.missing();
        }
        return screen;
    }

    private static UUID token(String text, AppApiSupport support) {
        try {
            return UUID.fromString(text);
        } catch (IllegalArgumentException e) {
            throw support.missing();
        }
    }

    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<BulkFixView.Form>> bulkFixGroup(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                               @RequestParam("project") String project, @RequestParam("kind") String kind,
                                                               @RequestParam("key") String key, @RequestParam(name = "scope", defaultValue = "all") String scope,
                                                               @RequestParam(name = "account", required = false) String account) {
        Viewer viewer = support.viewer(user, request);
        return support.ok(screen().group(viewer, project, kind, key, scope, account), request);
    }

    @GetMapping(path = "/impact", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<BulkFixView.GroupImpact>> bulkFixGroupImpact(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                                           @RequestParam("project") String project, @RequestParam("kind") String kind,
                                                                           @RequestParam("key") String key,
                                                                           @RequestParam(name = "scope", defaultValue = "all") String scope) {
        Viewer viewer = support.viewer(user, request);
        return support.ok(screen().impact(viewer, project, kind, key, scope).orElseThrow(support::missing), request);
    }

    @PostMapping(path = "/selection", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<BulkFixView.Form>> bulkFixSelection(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                                   @RequestBody BulkFixView.Selection body) {
        Viewer viewer = support.viewer(user, request);
        return support.ok(screen().selection(viewer, body == null ? null : body.listings()), request);
    }

    @PostMapping(path = "/preview", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<BulkFixView.Started>> startBulkFixPreview(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                                         @RequestBody BulkFixView.PreviewBody body) {
        Viewer viewer = support.viewer(user, request);
        return support.ok(screen().preview(viewer, body), request);
    }

    @GetMapping(path = "/preview/{token}", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<BulkFixView.Preview>> bulkFixPreview(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                                    @PathVariable String token, @RequestParam(name = "page", defaultValue = "0") int page) {
        Viewer viewer = support.viewer(user, request);
        return support.ok(screen().preview(viewer, token(token, support), page), request);
    }

    @PostMapping(path = "/preview/{token}/cancel", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<ListingPageView.Answer>> cancelBulkFixPreview(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                                             @PathVariable String token) {
        Viewer viewer = support.viewer(user, request);
        screen().cancel(viewer, token(token, support));
        return support.ok(new ListingPageView.Answer("DONE", null), request);
    }

    @PostMapping(path = "/preview/{token}/select", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<ListingPageView.Answer>> selectBulkFixRows(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                                          @PathVariable String token, @RequestBody BulkFixView.SelectBody body) {
        Viewer viewer = support.viewer(user, request);
        screen().select(viewer, token(token, support), body).orElseThrow(support::missing);
        return support.ok(new ListingPageView.Answer("DONE", null), request);
    }

    @PostMapping(path = "/preview/{token}/apply", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<BulkFixView.Applied>> applyBulkFix(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request, @PathVariable String token) {
        Viewer viewer = support.viewer(user, request);
        return support.ok(screen().apply(viewer, token(token, support)), request);
    }

    @GetMapping(path = "/runs", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<BulkFixView.Runs>> bulkFixRuns(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                              @RequestParam(name = "project", required = false) String project) {
        Viewer viewer = support.viewer(user, request);
        return support.ok(screen().runs(viewer, project), request);
    }

    @GetMapping(path = "/runs/{id}", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<BulkFixView.Run>> bulkFixRun(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request, @PathVariable String id,
                                                            @RequestParam(name = "page", defaultValue = "0") int page) {
        Viewer viewer = support.viewer(user, request);
        return support.ok(screen().run(viewer, token(id, support), page).orElseThrow(support::missing), request);
    }

    @PostMapping(path = "/runs/{id}/undo", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<ListingPageView.Answer>> undoBulkFix(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request, @PathVariable String id) {
        Viewer viewer = support.viewer(user, request);
        return support.ok(screen().undo(viewer, token(id, support)).orElseThrow(support::missing), request);
    }
}
