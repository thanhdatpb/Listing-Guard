package com.thanhdatpb.listingguard.api.app.api;

import com.thanhdatpb.listingguard.api.app.AppNavEnabled;
import com.thanhdatpb.listingguard.api.app.Viewer;
import com.thanhdatpb.listingguard.api.app.ViewerResolver;
import com.thanhdatpb.listingguard.api.console.ConsoleDates;
import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
import com.thanhdatpb.listingguard.api.console.ConsoleUser;
import com.thanhdatpb.listingguard.api.web.Problems;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Clock;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.Locale;
import org.slf4j.MDC;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.servlet.support.RequestContextUtils;

/** What the controllers of the screens of {@code /app-api} share: who is asking, the envelope's meta, and the refusals (ADR-083). */
@Component
@AppNavEnabled
class AppApiSupport {

    private final ViewerResolver viewers;
    private final ConsoleMessages messages;
    private final Clock clock;

    AppApiSupport(ViewerResolver viewers, ConsoleMessages messages, Clock clock) {
        this.viewers = viewers;
        this.messages = messages;
        this.clock = clock;
    }

    Viewer viewer(ConsoleUser user, HttpServletRequest request) {
        Locale locale = RequestContextUtils.getLocale(request);
        return viewers.of(user, locale).orElseThrow(() -> new ErrorResponseException(HttpStatus.FORBIDDEN,
                Problems.of(HttpStatus.FORBIDDEN, "forbidden", "This account has no access to the console."), null));
    }

    <T> ResponseEntity<AppResponse<T>> ok(T data, HttpServletRequest request) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new AppResponse<>(data, meta(request)));
    }

    AppResponse.Meta meta(HttpServletRequest request) {
        Locale locale = RequestContextUtils.getLocale(request);
        Instant now = clock.instant().truncatedTo(ChronoUnit.SECONDS);
        return new AppResponse.Meta(MDC.get(Problems.REQUEST_ID_MDC_KEY), locale.getLanguage(), messages.zone().getId(), ConsoleDates.zoneLabel(messages, now),
                DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(now.atZone(messages.zone())));
    }

    ErrorResponseException missing() {
        return new ErrorResponseException(HttpStatus.NOT_FOUND, Problems.of(HttpStatus.NOT_FOUND, "not-found", "Not found."), null);
    }

    ErrorResponseException forbidden(String detail) {
        return new ErrorResponseException(HttpStatus.FORBIDDEN, Problems.of(HttpStatus.FORBIDDEN, "forbidden", detail), null);
    }

    ErrorResponseException bad(String detail) {
        return new ErrorResponseException(HttpStatus.BAD_REQUEST, Problems.of(HttpStatus.BAD_REQUEST, "bad-request", detail), null);
    }
}
