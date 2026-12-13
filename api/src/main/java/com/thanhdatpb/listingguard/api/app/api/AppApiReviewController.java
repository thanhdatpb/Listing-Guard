package com.thanhdatpb.listingguard.api.app.api;

import com.thanhdatpb.listingguard.api.app.AppNavEnabled;
import com.thanhdatpb.listingguard.api.app.Viewer;
import com.thanhdatpb.listingguard.api.app.review.ReviewScreen;
import com.thanhdatpb.listingguard.api.app.review.ReviewViews;
import com.thanhdatpb.listingguard.api.console.ConsoleUser;
import com.thanhdatpb.listingguard.api.web.Problems;
import com.thanhdatpb.listingguard.api.workspace.ListingEditor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.WorkspaceException;
import com.thanhdatpb.listingguard.api.workspace.review.ReviewService;
import jakarta.servlet.http.HttpServletRequest;
import java.util.UUID;
import java.util.function.BiFunction;
import org.springframework.beans.factory.ObjectProvider;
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
 * {@code /app-api/review}: the screen "Duyệt" and the notices of the review (ADR-072). With the flag of the screen off, or without the
 * review, every address answers 404, and so does a set the person does not review. A change a person may not make is a 403, a set that
 * changed since it was read a 409, any other refusal a 422 with its words.
 */
@RestController
@RequestMapping("/app-api/review")
@AppNavEnabled
class AppApiReviewController {

    private final AppApiSupport support;
    private final ObjectProvider<ReviewScreen> screens;

    AppApiReviewController(AppApiSupport support, ObjectProvider<ReviewScreen> screens) {
        this.support = support;
        this.screens = screens;
    }

    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<ReviewViews.Queue>> reviewQueue(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                               @RequestParam(required = false) String project,
                                                               @RequestParam(required = false) UUID account,
                                                               @RequestParam(required = false) UUID brand,
                                                               @RequestParam(required = false) UUID seller,
                                                               @RequestParam(defaultValue = "1") int page) {
        return support.ok(run(user, request, (screen, viewer) ->
                screen.queue(viewer.actor(), project, account, brand, seller, page).orElseThrow(support::missing)), request);
    }

    @PostMapping(path = "/approve", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<ReviewViews.Said>> reviewApproveClean(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                                     @RequestBody ReviewViews.Bulk bulk) {
        return support.ok(run(user, request, (screen, viewer) -> screen.approveClean(viewer.actor(), bulk)), request);
    }

    @GetMapping(path = "/{id}", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<ReviewViews.Set>> reviewSet(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                           @PathVariable UUID id, @RequestParam(required = false) UUID row,
                                                           @RequestParam(defaultValue = "false") boolean all,
                                                           @RequestParam(defaultValue = "0") int from) {
        return support.ok(run(user, request, (screen, viewer) ->
                screen.set(viewer.actor(), id, row, all, from).orElseThrow(support::missing)), request);
    }

    @GetMapping(path = "/{id}/panel", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<ReviewViews.Panel>> reviewPanel(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request, @PathVariable UUID id) {
        return support.ok(run(user, request, (screen, viewer) -> screen.panel(viewer.actor(), id).orElseThrow(support::missing)), request);
    }

    @PostMapping(path = "/{id}/withdraw", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<ReviewViews.Said>> reviewWithdraw(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request, @PathVariable UUID id) {
        return support.ok(run(user, request, (screen, viewer) -> screen.withdraw(viewer.actor(), id)), request);
    }

    @PostMapping(path = "/{id}/resend", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<ReviewViews.Said>> reviewResend(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request, @PathVariable UUID id) {
        return support.ok(run(user, request, (screen, viewer) -> screen.resend(viewer.actor(), id)), request);
    }

    @PostMapping(path = "/{id}/approve", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<ReviewViews.Decision>> reviewApprove(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                                    @PathVariable UUID id, @RequestBody ReviewViews.Approval approval) {
        return support.ok(run(user, request, (screen, viewer) -> screen.approve(viewer.actor(), id, approval)), request);
    }

    @PostMapping(path = "/{id}/changes", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<ReviewViews.Decision>> reviewSendBack(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                                     @PathVariable UUID id, @RequestBody ReviewViews.SendBack choice) {
        return support.ok(run(user, request, (screen, viewer) -> screen.sendBack(viewer.actor(), id, choice)), request);
    }

    @PostMapping(path = "/{id}/comments", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<ReviewViews.Said>> reviewComment(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                                @PathVariable UUID id, @RequestBody ReviewViews.NewComment comment) {
        return support.ok(run(user, request, (screen, viewer) -> screen.comment(viewer.actor(), id, comment)), request);
    }

    @PostMapping(path = "/{id}/comments/{comment}", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<ReviewViews.Said>> reviewResolve(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                                @PathVariable UUID id, @PathVariable UUID comment,
                                                                @RequestBody ReviewViews.Resolve choice) {
        return support.ok(run(user, request, (screen, viewer) -> screen.resolve(viewer.actor(), id, comment, choice.resolved())), request);
    }

    @PostMapping(path = "/{id}/sentences", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<ReviewViews.Said>> reviewSentence(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                                 @PathVariable UUID id, @RequestBody ReviewViews.Sentence sentence) {
        return support.ok(run(user, request, (screen, viewer) ->
                screen.sentence(viewer.actor(), id, sentence).orElseThrow(support::missing)), request);
    }

    @GetMapping(path = "/notices", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<ReviewViews.Notices>> reviewNotices(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request) {
        return support.ok(run(user, request, (screen, viewer) -> screen.notices(viewer.actor()).orElseThrow(support::missing)), request);
    }

    @PostMapping(path = "/notices/read", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<ReviewViews.Said>> reviewNoticesRead(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request) {
        return support.ok(run(user, request, (screen, viewer) -> screen.markRead(viewer.actor())), request);
    }

    @PostMapping(path = "/notices/preference", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<ReviewViews.Said>> reviewPreference(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                                   @RequestBody ReviewViews.Preference preference) {
        return support.ok(run(user, request, (screen, viewer) -> screen.prefer(viewer.actor(), preference)), request);
    }

    private <T> T run(ConsoleUser user, HttpServletRequest request, BiFunction<ReviewScreen, Viewer, T> work) {
        ReviewScreen screen = screens.getIfAvailable();
        if (screen == null || !screen.enabled()) {
            throw support.missing();
        }
        Viewer viewer = support.viewer(user, request);
        try {
            return work.apply(screen, viewer);
        } catch (ReviewService.Stale | ListingEditor.VersionConflict e) {
            throw new ErrorResponseException(HttpStatus.CONFLICT,
                    Problems.of(HttpStatus.CONFLICT, ReviewService.Stale.CODE, screen.refusal(ReviewService.Stale.CODE)), null);
        } catch (WorkspaceException e) {
            if (e.code().endsWith(".unknown")) {
                throw support.missing();
            }
            if ("forbidden".equals(e.code())) {
                throw support.forbidden(screen.refusal(e.code()));
            }
            throw new ErrorResponseException(HttpStatus.UNPROCESSABLE_ENTITY,
                    Problems.of(HttpStatus.UNPROCESSABLE_ENTITY, e.code(), screen.refusal(e.code())), null);
        }
    }
}
