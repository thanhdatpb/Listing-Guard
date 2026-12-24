package com.thanhdatpb.listingguard.api.app.api;

import com.thanhdatpb.listingguard.api.app.AppNavEnabled;
import com.thanhdatpb.listingguard.api.app.Viewer;
import com.thanhdatpb.listingguard.api.app.ViewerResolver;
import com.thanhdatpb.listingguard.api.app.files.ExportScreen;
import com.thanhdatpb.listingguard.api.app.listings.ListingRemovalView;
import com.thanhdatpb.listingguard.api.app.listings.ListingActionResult;
import com.thanhdatpb.listingguard.api.app.listings.ListingIndexActions;
import com.thanhdatpb.listingguard.api.app.listings.ListingIndexQuery;
import com.thanhdatpb.listingguard.api.app.listings.ListingIndexScreen;
import com.thanhdatpb.listingguard.api.app.listings.ListingIndexView;
import com.thanhdatpb.listingguard.api.console.ConsoleDates;
import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
import com.thanhdatpb.listingguard.api.console.ConsoleUser;
import com.thanhdatpb.listingguard.api.web.Problems;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceExports;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.WorkspaceException;
import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.beans.factory.ObjectProvider;
import org.slf4j.MDC;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.RequestContextUtils;

/**
 * {@code GET /app-api/listings} (ADR-085): the list of listings, the landing page of a seller, as one view model; its text form for a Sheet; and the two bulk
 * actions (send for review, give to a person). Internal like the rest of {@code /app-api}: in the group {@code app-api} that the screen's types are made from, not in the public document, no SDK. With the flag of the screen off every
 * address answers 404, as a page that was never there.
 */
@RestController
@RequestMapping("/app-api/listings")
@AppNavEnabled
class AppApiListingsController {

    /** The most sets a bulk action takes: the one the queue gives at once. */
    static final int MAX_IDS = 200;

    /** @param ids the sets, by the id of their parent */
    record SendRequest(List<UUID> ids) {
    }

    /** @param owner the person to give the sets to; null gives them to nobody */
    record AssignRequest(List<UUID> ids, UUID owner) {
    }

    /** @param confirm the number of SKUs the dialog showed */
    record RemoveRequest(List<UUID> ids, Integer confirm) {
    }

    private final ViewerResolver viewers;
    private final ObjectProvider<ExportScreen> exports;
    private final ListingIndexScreen screen;
    private final ListingIndexActions actions;
    private final ConsoleMessages messages;
    private final Clock clock;

    AppApiListingsController(ViewerResolver viewers, ListingIndexScreen screen, ListingIndexActions actions, ConsoleMessages messages, Clock clock,
                             ObjectProvider<ExportScreen> exports) {
        this.exports = exports;
        this.viewers = viewers;
        this.screen = screen;
        this.actions = actions;
        this.messages = messages;
        this.clock = clock;
    }

    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<ListingIndexView>> list(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                       @RequestParam(required = false) String project, @RequestParam(required = false) String tab,
                                                       @RequestParam(required = false) String q, @RequestParam(required = false) String account,
                                                       @RequestParam(required = false) String owner, @RequestParam(required = false) String issue,
                                                       @RequestParam(defaultValue = "1") int page, @RequestParam(defaultValue = "0") int size,
                                                       @RequestParam(required = false) String brand, @RequestParam(required = false) String store,
                                                       @RequestParam(required = false) String group, @RequestParam(required = false) String view) {
        Viewer viewer = viewer(user, request);
        ListingIndexView index = screen.of(viewer, new ListingIndexQuery(project, tab, q, account, owner, issue, page, size, brand, store, group, view));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new AppResponse<>(index, meta(request)));
    }

    @GetMapping("/export")
    ResponseEntity<byte[]> export(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request, @RequestParam(defaultValue = "tsv") String format,
                                  @RequestParam(required = false) String project, @RequestParam(required = false) String tab,
                                  @RequestParam(required = false) String q, @RequestParam(required = false) String account,
                                  @RequestParam(required = false) String owner, @RequestParam(required = false) String issue,
                                  @RequestParam(required = false) String brand, @RequestParam(required = false) String store) {
        boolean csv = "csv".equalsIgnoreCase(format);
        if (!csv && !"tsv".equalsIgnoreCase(format)) {
            throw new ErrorResponseException(HttpStatus.BAD_REQUEST, Problems.of(HttpStatus.BAD_REQUEST, "bad-request", "The format is tsv or csv."), null);
        }
        String text = screen.sheet(viewer(user, request), new ListingIndexQuery(project, tab, q, account, owner, issue, 1, 1, brand, store, null, null), csv);
        // a byte order mark lets a spreadsheet read the accents of a downloaded file
        byte[] body = ((csv ? "﻿" : "") + text).getBytes(StandardCharsets.UTF_8);
        ResponseEntity.BodyBuilder response = ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .contentType(MediaType.parseMediaType(csv ? "text/csv;charset=UTF-8" : "text/tab-separated-values;charset=UTF-8"));
        if (csv) {
            response.header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename("listings.csv").build().toString());
        }
        return response.body(body);
    }

    @PostMapping(path = "/send", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<ListingActionResult>> send(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request, @RequestBody SendRequest body) {
        Viewer viewer = viewer(user, request);
        ListingActionResult result = actions.send(viewer, ids(body.ids())).orElseThrow(this::missing);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new AppResponse<>(result, meta(request)));
    }

    @PostMapping(path = "/assign", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<ListingActionResult>> assign(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request, @RequestBody AssignRequest body) {
        Viewer viewer = viewer(user, request);
        ListingActionResult result = actions.assign(viewer, ids(body.ids()), body.owner()).orElseThrow(this::missing);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new AppResponse<>(result, meta(request)));
    }

    @PostMapping(path = "/recheck", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<ListingActionResult>> recheck(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request, @RequestBody SendRequest body) {
        Viewer viewer = viewer(user, request);
        ListingActionResult result = actions.recheck(viewer, ids(body.ids())).orElseThrow(this::missing);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new AppResponse<>(result, meta(request)));
    }

    @PostMapping(path = "/remove/preview", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<ListingRemovalView>> removePreview(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                                  @RequestBody SendRequest body) {
        Viewer viewer = viewer(user, request);
        ListingRemovalView view = refused(() -> actions.removal(viewer, ids(body.ids())).orElseThrow(this::missing));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new AppResponse<>(view, meta(request)));
    }

    /** The file that takes the chosen listings off Amazon; a person uploads it, nothing is sent from here. */
    @PostMapping(path = "/remove/file", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<byte[]> removeFile(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request, @RequestBody RemoveRequest body) {
        Viewer viewer = viewer(user, request);
        WorkspaceExports.ExportFile file = refused(() -> actions.removalFile(viewer, ids(body.ids()), body.confirm()).orElseThrow(this::missing));
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(file.contentType()))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(file.name()).build().toString())
                .header("X-Content-Type-Options", "nosniff").cacheControl(CacheControl.noStore()).body(file.bytes());
    }

    /** A refusal of the export is a 422 with its words, as on the screen "Xuất file". */
    private <T> T refused(Supplier<T> work) {
        try {
            return work.get();
        } catch (WorkspaceException e) {
            throw new ErrorResponseException(HttpStatus.UNPROCESSABLE_ENTITY,
                    Problems.of(HttpStatus.UNPROCESSABLE_ENTITY, e.code(), exports.getObject().refusal(e.code())), null);
        }
    }

    private Viewer viewer(ConsoleUser user, HttpServletRequest request) {
        Locale locale = RequestContextUtils.getLocale(request);
        return viewers.of(user, locale).orElseThrow(() -> new ErrorResponseException(HttpStatus.FORBIDDEN,
                Problems.of(HttpStatus.FORBIDDEN, "forbidden", "This account has no access to the console."), null));
    }

    private ErrorResponseException missing() {
        return new ErrorResponseException(HttpStatus.NOT_FOUND, Problems.of(HttpStatus.NOT_FOUND, "not-found", "Not found."), null);
    }

    private static List<UUID> ids(List<UUID> ids) {
        if (ids == null || ids.isEmpty() || ids.size() > MAX_IDS || ids.contains(null)) {
            throw new ErrorResponseException(HttpStatus.BAD_REQUEST,
                    Problems.of(HttpStatus.BAD_REQUEST, "bad-request", "Choose between 1 and " + MAX_IDS + " listings."), null);
        }
        return List.copyOf(ids);
    }

    private AppResponse.Meta meta(HttpServletRequest request) {
        Locale locale = RequestContextUtils.getLocale(request);
        Instant now = clock.instant().truncatedTo(ChronoUnit.SECONDS);
        return new AppResponse.Meta(MDC.get(Problems.REQUEST_ID_MDC_KEY), locale.getLanguage(), messages.zone().getId(), ConsoleDates.zoneLabel(messages, now),
                DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(now.atZone(messages.zone())));
    }
}
