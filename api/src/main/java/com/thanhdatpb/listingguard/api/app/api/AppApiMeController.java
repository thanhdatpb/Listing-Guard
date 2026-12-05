package com.thanhdatpb.listingguard.api.app.api;

import com.thanhdatpb.listingguard.api.app.AppNavEnabled;
import com.thanhdatpb.listingguard.api.app.ViewerResolver;
import com.thanhdatpb.listingguard.api.app.nav.AppNav;
import com.thanhdatpb.listingguard.api.app.nav.AppNavService.NavQuery;
import com.thanhdatpb.listingguard.api.console.ConsoleDates;
import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
import com.thanhdatpb.listingguard.api.console.ConsoleUser;
import com.thanhdatpb.listingguard.api.web.Problems;
import io.swagger.v3.oas.annotations.Parameter;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Clock;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.Locale;
import org.slf4j.MDC;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.RequestContextUtils;

/**
 * {@code GET /app-api/me} (ADR-080 §1.2): the internal JSON of the app frame, for the console's own frontend. It runs on the session of the console and under its
 * CSRF rules, is in no published contract (hidden from OpenAPI, no SDK, no promise to anybody outside) and answers problems as the API does.
 */
@RestController
@RequestMapping("/app-api")
@AppNavEnabled
class AppApiMeController {

    /** The answer of {@code /me}: the view, and what a later request that changes something must send back. */
    record Me(MeView.Person viewer, AppNav nav, MeView.Features features, Csrf csrf, String locale, String timeZone) {
    }

    record Csrf(String headerName, String token) {
    }

    private final ViewerResolver viewers;
    private final MeScreen screen;
    private final ConsoleMessages messages;
    private final Clock clock;

    AppApiMeController(ViewerResolver viewers, MeScreen screen, ConsoleMessages messages, Clock clock) {
        this.viewers = viewers;
        this.screen = screen;
        this.messages = messages;
        this.clock = clock;
    }

    @GetMapping(path = "/me", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<Me>> me(@AuthenticationPrincipal ConsoleUser user, @RequestParam(name = "project", required = false) String project,
                                       @Parameter(hidden = true) CsrfToken csrf, HttpServletRequest request) {
        Locale locale = RequestContextUtils.getLocale(request);
        MeView view = viewers.of(user, locale).map(viewer -> screen.of(viewer, NavQuery.of(project)))
                .orElseThrow(() -> new ErrorResponseException(HttpStatus.FORBIDDEN,
                        Problems.of(HttpStatus.FORBIDDEN, "forbidden", "This account has no access to the console."), null));
        Me me = new Me(view.viewer(), view.nav(), view.features(), new Csrf(csrf.getHeaderName(), csrf.getToken()), view.locale(), view.timeZone());
        Instant now = clock.instant().truncatedTo(ChronoUnit.SECONDS);
        var meta = new AppResponse.Meta(MDC.get(Problems.REQUEST_ID_MDC_KEY), view.locale(), view.timeZone(), ConsoleDates.zoneLabel(messages, now),
                DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(now.atZone(messages.zone())));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new AppResponse<>(me, meta));
    }
}
