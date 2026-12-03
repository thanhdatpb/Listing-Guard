package com.thanhdatpb.listingguard.api.app.api;

import com.thanhdatpb.listingguard.api.app.AppNavEnabled;
import com.thanhdatpb.listingguard.api.app.ViewerResolver;
import com.thanhdatpb.listingguard.api.app.duplicates.DuplicatesScreen;
import com.thanhdatpb.listingguard.api.app.duplicates.DuplicatesView;
import com.thanhdatpb.listingguard.api.console.ConsoleDates;
import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
import com.thanhdatpb.listingguard.api.console.ConsoleUser;
import com.thanhdatpb.listingguard.api.web.Problems;
import io.swagger.v3.oas.annotations.Hidden;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Clock;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.Locale;
import java.util.UUID;
import org.slf4j.MDC;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.RequestContextUtils;

/**
 * {@code GET /app-api/listings/{id}/duplicates} (ADR-082 §3.3): the near duplicates of a stored listing, for the tab "Trùng nội bộ". Internal like the rest of
 * {@code /app-api}: hidden from OpenAPI, no SDK. A listing the viewer may not see, an id that does not exist and a search that is switched off are the same 404.
 */
@Hidden
@RestController
@RequestMapping("/app-api")
@AppNavEnabled
class AppApiDuplicatesController {

    private final ViewerResolver viewers;
    private final DuplicatesScreen screen;
    private final ConsoleMessages messages;
    private final Clock clock;

    AppApiDuplicatesController(ViewerResolver viewers, DuplicatesScreen screen, ConsoleMessages messages, Clock clock) {
        this.viewers = viewers;
        this.screen = screen;
        this.messages = messages;
        this.clock = clock;
    }

    @GetMapping(path = "/listings/{id}/duplicates", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<DuplicatesView>> duplicates(@AuthenticationPrincipal ConsoleUser user, @PathVariable UUID id, HttpServletRequest request) {
        Locale locale = RequestContextUtils.getLocale(request);
        var viewer = viewers.of(user, locale).orElseThrow(() -> new ErrorResponseException(HttpStatus.FORBIDDEN,
                Problems.of(HttpStatus.FORBIDDEN, "forbidden", "This account has no access to the console."), null));
        DuplicatesView view = screen.of(viewer, id).orElseThrow(() -> new ErrorResponseException(HttpStatus.NOT_FOUND,
                Problems.of(HttpStatus.NOT_FOUND, "not-found", "Not found."), null));
        Instant now = clock.instant().truncatedTo(ChronoUnit.SECONDS);
        var meta = new AppResponse.Meta(MDC.get(Problems.REQUEST_ID_MDC_KEY), locale.getLanguage(), messages.zone().getId(), ConsoleDates.zoneLabel(messages, now),
                DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(now.atZone(messages.zone())));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new AppResponse<>(view, meta));
    }
}
