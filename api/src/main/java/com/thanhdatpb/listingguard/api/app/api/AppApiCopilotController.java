package com.thanhdatpb.listingguard.api.app.api;

import com.thanhdatpb.listingguard.api.app.AppNavEnabled;
import com.thanhdatpb.listingguard.api.app.Viewer;
import com.thanhdatpb.listingguard.api.app.listings.CopilotScreen;
import com.thanhdatpb.listingguard.api.app.listings.CopilotView;
import com.thanhdatpb.listingguard.api.console.ConsoleUser;
import com.thanhdatpb.listingguard.api.policy.PolicyKnowledge;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Arrays;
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
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code /app-api/listings/{id}/copilot/{rowId}}: the Copilot of one row of the page of a listing (ADR-149). The right to see the row is read again on every
 * request, and again after a model took its seconds; a row the person may not see is a 404. It answers fixed questions only: no text of the person reaches a
 * model. Internal like the rest of {@code /app-api}.
 */
@RestController
@RequestMapping("/app-api/listings")
@AppNavEnabled
class AppApiCopilotController {

    private final AppApiSupport support;
    private final ObjectProvider<CopilotScreen> screens;

    AppApiCopilotController(AppApiSupport support, ObjectProvider<CopilotScreen> screens) {
        this.support = support;
        this.screens = screens;
    }

    @GetMapping(path = "/{id}/copilot/{rowId}", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<CopilotView.Panel>> copilotQuestions(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                                    @PathVariable UUID id, @PathVariable UUID rowId) {
        CopilotScreen screen = screen();
        Viewer viewer = support.viewer(user, request);
        return support.ok(screen.panel(viewer, id, rowId).orElseThrow(support::missing), request);
    }

    @PostMapping(path = "/{id}/copilot/{rowId}", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<CopilotView.Answer>> askCopilot(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                               @PathVariable UUID id, @PathVariable UUID rowId, @RequestBody CopilotView.Question question) {
        CopilotScreen screen = screen();
        if (question.action() == null || question.action() == CopilotView.Action.POLICY_QUESTION && question.topic() == null) {
            throw support.bad("Name the question; a question about policy names its topic: " + Arrays.toString(PolicyKnowledge.Topic.values()) + ".");
        }
        Viewer viewer = support.viewer(user, request);
        return support.ok(screen.ask(viewer, user, id, rowId, question).orElseThrow(support::missing), request);
    }

    /** The Copilot is off unless its flag is set: the routes then answer as a page that was never there. */
    private CopilotScreen screen() {
        CopilotScreen screen = screens.getIfAvailable();
        if (screen == null) {
            throw support.missing();
        }
        return screen;
    }
}
