package com.thanhdatpb.listingguard.api.app.api;

import com.thanhdatpb.listingguard.api.app.AppNavEnabled;
import com.thanhdatpb.listingguard.api.app.Viewer;
import com.thanhdatpb.listingguard.api.app.designcheck.DesignCheckScreen;
import com.thanhdatpb.listingguard.api.app.designcheck.DesignCheckView;
import com.thanhdatpb.listingguard.api.app.designcheck.DesignEvidenceScreen;
import com.thanhdatpb.listingguard.api.app.designcheck.DesignEvidenceView;
import com.thanhdatpb.listingguard.api.app.designcheck.DesignHandoffScreen;
import com.thanhdatpb.listingguard.api.app.look.PictureObjectsView;
import com.thanhdatpb.listingguard.api.app.takedown.TakedownView;
import com.thanhdatpb.listingguard.api.app.uspto.UsptoCheckView;
import com.thanhdatpb.listingguard.api.console.ConsoleUser;
import com.thanhdatpb.listingguard.api.workspace.designcheck.DesignChecks;
import com.thanhdatpb.listingguard.image.upload.UploadedImage;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpHeaders;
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
import org.springframework.web.multipart.MultipartFile;

/**
 * "Kiểm thiết kế" (ADR-111): the checks of designs made before any listing exists. Without {@code listing-guard.workspace.design-check.enabled} every path is a
 * 404. A picture is served by the application, {@code no-store}, with the type found in its bytes and {@code nosniff}; the name of an uploaded file is never
 * read, kept or logged. What is between a designer and a seller (ADR-124: a new version, a reason, a person's word for the text, giving, taking back, giving back)
 * is a POST of its own each. Internal like the rest of {@code /app-api}; every POST needs the CSRF token of the session.
 */
@RestController
@RequestMapping("/app-api/design-checks")
@AppNavEnabled
class AppApiDesignCheckController {

    private final AppApiSupport support;
    private final ObjectProvider<DesignCheckScreen> screens;
    private final ObjectProvider<DesignHandoffScreen> handoffs;
    private final ObjectProvider<DesignEvidenceScreen> evidence;

    AppApiDesignCheckController(AppApiSupport support, ObjectProvider<DesignCheckScreen> screens, ObjectProvider<DesignHandoffScreen> handoffs,
                                ObjectProvider<DesignEvidenceScreen> evidence) {
        this.support = support;
        this.screens = screens;
        this.handoffs = handoffs;
        this.evidence = evidence;
    }

    /** What is known of the picture of a check, by kind of source (AI-MM01); a 404 unless switched on. */
    @GetMapping(path = "/{id}/evidence", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<DesignEvidenceView.Evidence>> readDesignEvidence(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                                              @PathVariable UUID id) {
        DesignEvidenceScreen screen = evidence();
        Viewer viewer = support.viewer(user, request);
        return support.ok(screen.evidence(viewer, id).orElseThrow(support::missing), request);
    }

    /** The same with an explanation of the findings. A POST: it may call a model that is counted. */
    @PostMapping(path = "/{id}/evidence", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<DesignEvidenceView.Evidence>> explainDesignEvidence(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                                                 @PathVariable UUID id) {
        DesignEvidenceScreen screen = evidence();
        Viewer viewer = support.viewer(user, request);
        return support.ok(screen.explain(viewer, user, id).orElseThrow(support::missing), request);
    }

    private DesignEvidenceScreen evidence() {
        DesignEvidenceScreen screen = evidence.getIfAvailable();
        if (screen == null) {
            throw support.missing();
        }
        return screen;
    }

    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<DesignCheckView.Checks>> readDesignChecks(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request) {
        DesignCheckScreen screen = screen();
        Viewer viewer = support.viewer(user, request);
        return support.ok(screen.list(viewer), request);
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<DesignCheckView.Answer>> createDesignCheck(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                                         @RequestParam(name = "file", required = false) MultipartFile file,
                                                                         @RequestParam(name = "project", required = false) String project,
                                                                         @RequestParam(name = "name", required = false) String name,
                                                                         @RequestParam(name = "marketplace", required = false) String marketplace,
                                                                         @RequestParam(name = "text", required = false) String text,
                                                                         @RequestParam(name = "product", required = false) List<String> products) {
        DesignCheckScreen screen = screen();
        Viewer viewer = support.viewer(user, request);
        return support.ok(screen.upload(viewer, project, name, marketplace, text, products, file == null ? 0 : file.getSize(), sent(file)), request);
    }

    /** The bytes of a file that was sent; null when there is none, when it is larger than a picture may be (its size is asked before it is read), or unreadable. */
    private static byte[] sent(MultipartFile file) {
        if (file == null || file.isEmpty() || file.getSize() > UploadedImage.MAX_BYTES) {
            return null;
        }
        try {
            return file.getBytes();
        } catch (IOException e) {
            return null;
        }
    }

    /** The designs given to the person as a seller and not used yet, for the line on "Listing" (ADR-124). */
    @GetMapping(path = "/given", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<DesignCheckView.GivenList>> readDesignsGiven(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request) {
        DesignHandoffScreen screen = handoffs();
        Viewer viewer = support.viewer(user, request);
        return support.ok(screen.given(viewer), request);
    }

    @GetMapping(path = "/{id}", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<DesignCheckView.Page>> readDesignCheck(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                                      @PathVariable UUID id) {
        DesignCheckScreen screen = screen();
        Viewer viewer = support.viewer(user, request);
        return support.ok(screen.page(viewer, id).orElseThrow(support::missing), request);
    }

    @GetMapping(path = "/{id}/file")
    ResponseEntity<byte[]> readDesignCheckFile(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request, @PathVariable UUID id) {
        DesignCheckScreen screen = screen();
        Viewer viewer = support.viewer(user, request);
        return bytes(screen.picture(viewer, id).orElseThrow(support::missing));
    }

    /** A small copy of the picture, for the list, which shows many (ADR-123). */
    @GetMapping(path = "/{id}/small")
    ResponseEntity<byte[]> readDesignCheckSmall(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request, @PathVariable UUID id) {
        DesignCheckScreen screen = screen();
        Viewer viewer = support.viewer(user, request);
        return bytes(screen.small(viewer, id).orElseThrow(support::missing));
    }

    private static ResponseEntity<byte[]> bytes(DesignChecks.Picture picture) {
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(picture.mime()))
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .header("X-Content-Type-Options", "nosniff")
                .header(HttpHeaders.CONTENT_DISPOSITION, "inline")
                .header("Content-Security-Policy", "default-src 'none'; sandbox")
                .body(picture.bytes());
    }

    /** Checks the design again with what is served now (the catalog, the watchlists and the allowlist may have changed). */
    @PostMapping(path = "/{id}/check", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<DesignCheckView.Answer>> recheckDesignCheck(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                                          @PathVariable UUID id) {
        DesignCheckScreen screen = screen();
        Viewer viewer = support.viewer(user, request);
        return support.ok(screen.recheck(viewer, id).orElseThrow(support::missing), request);
    }

    /** Puts a picture that was not read in full back in front of the reading job (ADR-104). */
    @PostMapping(path = "/{id}/read", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<DesignCheckView.Answer>> readDesignCheckAgain(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                                            @PathVariable UUID id) {
        DesignCheckScreen screen = screen();
        Viewer viewer = support.viewer(user, request);
        return support.ok(screen.readAgain(viewer, id).orElseThrow(support::missing), request);
    }

    /** The person's answers about an object seen in the picture (ADR-112). */
    @PostMapping(path = "/{id}/objects/{code}", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<DesignCheckView.Answer>> answerDesignCheckObject(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                                               @PathVariable UUID id, @PathVariable String code,
                                                                               @RequestBody PictureObjectsView.ObjectAnswers body) {
        DesignCheckScreen screen = screen();
        Viewer viewer = support.viewer(user, request);
        if (body == null || body.answers() == null) {
            throw support.bad("answers is required.");
        }
        return support.ok(screen.answerObject(viewer, id, code, body.answers()).orElseThrow(support::missing), request);
    }

    /** Puts a picture that could not be looked at back in front of the job (ADR-112). */
    @PostMapping(path = "/{id}/look", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<DesignCheckView.Answer>> lookAtDesignCheckAgain(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                                              @PathVariable UUID id) {
        DesignCheckScreen screen = screen();
        Viewer viewer = support.viewer(user, request);
        return support.ok(screen.lookAgain(viewer, id).orElseThrow(support::missing), request);
    }

    /** Asks the USPTO again about the filing a finding of the check names (ADR-113). */
    @PostMapping(path = "/{id}/uspto-check", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<UsptoCheckView.Answer>> checkDesignFindingAtUspto(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                                                 @PathVariable UUID id, @RequestBody UsptoCheckView.Request body) {
        DesignCheckScreen screen = screen();
        Viewer viewer = support.viewer(user, request);
        return support.ok(screen.askUspto(viewer, id, body.serial()).orElseThrow(support::missing), request);
    }

    /** Keeps that the design was taken down by a marketplace (ADR-119); for a lead or an owner. */
    @PostMapping(path = "/{id}/takedowns", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<DesignCheckView.Answer>> recordDesignTakedown(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                                            @PathVariable UUID id, @RequestBody TakedownView.Report body) {
        DesignCheckScreen screen = screen();
        Viewer viewer = support.viewer(user, request);
        return support.ok(screen.recordTakedown(viewer, id, body).orElseThrow(support::missing), request);
    }

    /** Takes back one of them, by a row of its own. */
    @PostMapping(path = "/{id}/takedowns/{takedownId}/undo", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<DesignCheckView.Answer>> undoDesignTakedown(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                                          @PathVariable UUID id, @PathVariable UUID takedownId) {
        DesignCheckScreen screen = screen();
        Viewer viewer = support.viewer(user, request);
        return support.ok(screen.undoTakedown(viewer, id, takedownId).orElseThrow(support::missing), request);
    }

    /** The listings of the design's project with this SKU (exactly) that the person may edit. */
    @GetMapping(path = "/{id}/listings", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<DesignCheckView.Candidates>> readDesignCheckListings(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                                                   @PathVariable UUID id, @RequestParam(name = "sku", required = false) String sku) {
        DesignCheckScreen screen = screen();
        Viewer viewer = support.viewer(user, request);
        return support.ok(screen.candidates(viewer, id, sku).orElseThrow(support::missing), request);
    }

    /** The listing a design is attached to. */
    record DesignCheckAttach(UUID listingId) {
    }

    /** Keeps the design as a picture of a listing of its project, with what was read on it; the listing is audited by itself afterwards. */
    @PostMapping(path = "/{id}/attach", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<DesignCheckView.Answer>> attachDesignCheck(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                                         @PathVariable UUID id, @RequestBody DesignCheckAttach body) {
        DesignHandoffScreen screen = handoffs();
        Viewer viewer = support.viewer(user, request);
        if (body == null || body.listingId() == null) {
            throw support.bad("listingId is required.");
        }
        return support.ok(screen.attach(viewer, id, body.listingId()).orElseThrow(support::missing), request);
    }

    // ------------------------------------------------------------------ between a designer and a seller (ADR-124)

    /** Sends the next version of a design: a check of its own, whose id is in the answer. The versions before it stay as they were. */
    @PostMapping(path = "/{id}/versions", consumes = MediaType.MULTIPART_FORM_DATA_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<DesignCheckView.Answer>> createDesignVersion(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                                           @PathVariable UUID id,
                                                                           @RequestParam(name = "file", required = false) MultipartFile file,
                                                                           @RequestParam(name = "text", required = false) String text) {
        DesignHandoffScreen screen = handoffs();
        Viewer viewer = support.viewer(user, request);
        return support.ok(screen.revise(viewer, id, text, file == null ? 0 : file.getSize(), sent(file)).orElseThrow(support::missing), request);
    }

    /** Why something to look at stays on the design: what it is about, as the page names it, and the words. */
    record DesignKeepBody(String subject, String reason) {
    }

    /** Keeps the reason for one thing to look at. */
    @PostMapping(path = "/{id}/reasons", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<DesignCheckView.Answer>> keepDesignReason(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                                        @PathVariable UUID id, @RequestBody DesignKeepBody body) {
        DesignHandoffScreen screen = handoffs();
        Viewer viewer = support.viewer(user, request);
        return support.ok(screen.keepReason(viewer, id, body.subject(), body.reason()).orElseThrow(support::missing), request);
    }

    /** All the text on the picture, in a person's word; empty when there is none on it. */
    record DesignConfirmBody(String text) {
    }

    /** Keeps a person's word for the text of a picture the machine did not read, and checks the design with it. */
    @PostMapping(path = "/{id}/confirm", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<DesignCheckView.Answer>> confirmDesignText(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                                         @PathVariable UUID id, @RequestBody DesignConfirmBody body) {
        DesignHandoffScreen screen = handoffs();
        Viewer viewer = support.viewer(user, request);
        return support.ok(screen.confirm(viewer, id, body.text()).orElseThrow(support::missing), request);
    }

    /** The seller a design is given to. */
    record DesignGiveBody(UUID sellerId) {
    }

    /** Gives the design to a seller of its project; refused while something is left to fix, to answer or to give a reason for. */
    @PostMapping(path = "/{id}/give", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<DesignCheckView.Answer>> giveDesign(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                                  @PathVariable UUID id, @RequestBody DesignGiveBody body) {
        DesignHandoffScreen screen = handoffs();
        Viewer viewer = support.viewer(user, request);
        return support.ok(screen.give(viewer, id, body.sellerId()).orElseThrow(support::missing), request);
    }

    /** Takes the design back from the seller, while no listing uses it. */
    @PostMapping(path = "/{id}/take-back", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<DesignCheckView.Answer>> takeDesignBack(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                                      @PathVariable UUID id) {
        DesignHandoffScreen screen = handoffs();
        Viewer viewer = support.viewer(user, request);
        return support.ok(screen.takeBack(viewer, id).orElseThrow(support::missing), request);
    }

    /** What a seller writes when giving a design back. */
    record DesignReturnBody(String note) {
    }

    /** The seller gives the design back to the designer; it is not theirs to see afterwards. */
    @PostMapping(path = "/{id}/return", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<DesignCheckView.Answer>> returnDesign(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                                    @PathVariable UUID id, @RequestBody DesignReturnBody body) {
        DesignHandoffScreen screen = handoffs();
        Viewer viewer = support.viewer(user, request);
        return support.ok(screen.giveBack(viewer, id, body.note()).orElseThrow(support::missing), request);
    }

    private DesignCheckScreen screen() {
        DesignCheckScreen screen = screens.getIfAvailable();
        if (screen == null) {
            throw support.missing();
        }
        return screen;
    }

    private DesignHandoffScreen handoffs() {
        DesignHandoffScreen screen = handoffs.getIfAvailable();
        if (screen == null) {
            throw support.missing();
        }
        return screen;
    }
}
