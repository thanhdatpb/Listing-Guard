package com.thanhdatpb.listingguard.api.app.api;

import com.thanhdatpb.listingguard.api.app.AppNavEnabled;
import com.thanhdatpb.listingguard.api.app.Viewer;
import com.thanhdatpb.listingguard.api.app.listings.ListingImagesScreen;
import com.thanhdatpb.listingguard.api.app.listings.ListingImagesView;
import com.thanhdatpb.listingguard.api.app.look.PictureObjectsView;
import com.thanhdatpb.listingguard.api.app.takedown.TakedownView;
import com.thanhdatpb.listingguard.api.console.ConsoleUser;
import com.thanhdatpb.listingguard.api.web.Problems;
import com.thanhdatpb.listingguard.api.workspace.assets.ListingAssets;
import com.thanhdatpb.listingguard.image.upload.UploadedImage;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpHeaders;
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
import org.springframework.web.multipart.MultipartFile;

/**
 * The pictures of a listing (ADR-094, step 7e): the list, the picture itself, the upload and the removal. Without {@code listing-guard.workspace.assets.enabled}
 * every path is a 404. A picture is served by the application, {@code no-store}, with the type found in its bytes and {@code nosniff}; the name of an uploaded
 * file is never read, kept or logged. Internal like the rest of {@code /app-api}.
 */
@RestController
@RequestMapping("/app-api/listings")
@AppNavEnabled
class AppApiListingImagesController {

    private final AppApiSupport support;
    private final ObjectProvider<ListingImagesScreen> screens;

    AppApiListingImagesController(AppApiSupport support, ObjectProvider<ListingImagesScreen> screens) {
        this.support = support;
        this.screens = screens;
    }

    @GetMapping(path = "/{id}/images", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<ListingImagesView.Images>> readListingImages(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                                            @PathVariable UUID id) {
        Viewer viewer = support.viewer(user, request);
        return support.ok(screen().read(viewer, id).orElseThrow(support::missing), request);
    }

    @GetMapping(path = "/{id}/images/{assetId}/file")
    ResponseEntity<byte[]> readListingImage(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request, @PathVariable UUID id,
                                            @PathVariable UUID assetId) {
        Viewer viewer = support.viewer(user, request);
        ListingAssets.Content content = screen().file(viewer, id, assetId).orElseThrow(support::missing);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(content.mime()))
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .header("X-Content-Type-Options", "nosniff")
                .header(HttpHeaders.CONTENT_DISPOSITION, "inline")
                .header("Content-Security-Policy", "default-src 'none'; sandbox")
                .body(content.bytes());
    }

    @PostMapping(path = "/{id}/images", consumes = MediaType.MULTIPART_FORM_DATA_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<ListingImagesView.ImageAnswer>> addListingImage(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                                               @PathVariable UUID id, @RequestParam(name = "file", required = false) MultipartFile file,
                                                                               @RequestParam(name = "kind", defaultValue = "MOCKUP") String kind,
                                                                               @RequestParam(name = "containsAiPerson", required = false) Boolean containsAiPerson) {
        Viewer viewer = support.viewer(user, request);
        long size = file == null ? 0 : file.getSize();
        byte[] bytes = null;
        // the size is asked before the bytes are read into memory
        if (file != null && !file.isEmpty() && size <= UploadedImage.MAX_BYTES) {
            try {
                bytes = file.getBytes();
            } catch (IOException e) {
                bytes = null;
            }
        }
        return support.ok(screen().add(viewer, id, kind, size, bytes, containsAiPerson).orElseThrow(support::missing), request);
    }

    @PostMapping(path = "/{id}/images/{assetId}/delete", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<ListingImagesView.ImageAnswer>> removeListingImage(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                                                  @PathVariable UUID id, @PathVariable UUID assetId) {
        Viewer viewer = support.viewer(user, request);
        return support.ok(screen().remove(viewer, id, assetId).orElseThrow(support::missing), request);
    }

    /** Reads the text on one picture again (ADR-104). Busy is a 503 and asked too often a 429, both with {@code Retry-After}. */
    @PostMapping(path = "/{id}/images/{assetId}/read", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<ListingImagesView.ImageAnswer>> readListingImageText(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                                                    @PathVariable UUID id, @PathVariable UUID assetId) {
        Viewer viewer = support.viewer(user, request);
        ListingImagesScreen.Reread read = screen().readAgain(viewer, id, assetId).orElseThrow(support::missing);
        if (read.answer() == null) {
            HttpStatus status = read.busy() ? HttpStatus.SERVICE_UNAVAILABLE : HttpStatus.TOO_MANY_REQUESTS;
            String code = read.busy() ? "image-read-busy" : "rate-limited";
            ErrorResponseException refusal = new ErrorResponseException(status, Problems.of(status, code, "Try again later."), null);
            refusal.getHeaders().set(HttpHeaders.RETRY_AFTER, Long.toString(read.retryAfter()));
            throw refusal;
        }
        return support.ok(read.answer(), request);
    }

    /** The person's answers about an object seen in one picture (ADR-112). */
    @PostMapping(path = "/{id}/images/{assetId}/objects/{code}", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<ListingImagesView.ImageAnswer>> answerListingImageObject(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                                                        @PathVariable UUID id, @PathVariable UUID assetId,
                                                                                        @PathVariable String code,
                                                                                        @RequestBody PictureObjectsView.ObjectAnswers body) {
        Viewer viewer = support.viewer(user, request);
        if (body == null || body.answers() == null) {
            throw support.bad("answers is required.");
        }
        return support.ok(screen().answerObject(viewer, id, assetId, code, body.answers()).orElseThrow(support::missing), request);
    }

    /** Puts a picture that could not be looked at back in front of the job (ADR-112). */
    @PostMapping(path = "/{id}/images/{assetId}/look", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<ListingImagesView.ImageAnswer>> lookAtListingImageAgain(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                                                       @PathVariable UUID id, @PathVariable UUID assetId) {
        Viewer viewer = support.viewer(user, request);
        return support.ok(screen().lookAgain(viewer, id, assetId).orElseThrow(support::missing), request);
    }

    /** Keeps that the listing was taken down by a marketplace, with the pictures that were (ADR-119); for a lead or an owner. */
    @PostMapping(path = "/{id}/takedowns", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<ListingImagesView.ImageAnswer>> recordListingTakedown(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                                                    @PathVariable UUID id, @RequestBody TakedownView.Report body) {
        Viewer viewer = support.viewer(user, request);
        return support.ok(screen().recordTakedown(viewer, id, body).orElseThrow(support::missing), request);
    }

    /** Takes back one of them, by a row of its own. */
    @PostMapping(path = "/{id}/takedowns/{takedownId}/undo", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<ListingImagesView.ImageAnswer>> undoListingTakedown(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                                                  @PathVariable UUID id, @PathVariable UUID takedownId) {
        Viewer viewer = support.viewer(user, request);
        return support.ok(screen().undoTakedown(viewer, id, takedownId).orElseThrow(support::missing), request);
    }

    /** The uploader's statement: {@code containsAiPerson} true, false, or null (not declared). */
    record AiPersonStatement(Boolean containsAiPerson) {
    }

    @PostMapping(path = "/{id}/images/{assetId}/ai-person", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<ListingImagesView.ImageAnswer>> declareListingImageAiPerson(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                                                           @PathVariable UUID id, @PathVariable UUID assetId,
                                                                                           @RequestBody AiPersonStatement statement) {
        Viewer viewer = support.viewer(user, request);
        return support.ok(screen().declare(viewer, id, assetId, statement.containsAiPerson()).orElseThrow(support::missing), request);
    }

    private ListingImagesScreen screen() {
        ListingImagesScreen screen = screens.getIfAvailable();
        if (screen == null) {
            throw support.missing();
        }
        return screen;
    }
}
