package com.thanhdatpb.listingguard.api.app.api;

import com.thanhdatpb.listingguard.api.app.AppNavEnabled;
import com.thanhdatpb.listingguard.api.app.Viewer;
import com.thanhdatpb.listingguard.api.app.listings.ReauditScreen;
import com.thanhdatpb.listingguard.api.app.listings.ReauditView.Form;
import com.thanhdatpb.listingguard.api.app.listings.ReauditView.Run;
import com.thanhdatpb.listingguard.api.console.ConsoleUser;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/** "Kiểm nhanh · Rà định kỳ" on {@code /app-api/check/reaudit}: the form with the recent runs and the one-step run of a file. Off with the Quick Check flag. */
@RestController
@RequestMapping("/app-api/check/reaudit")
@AppNavEnabled
class AppApiCheckReauditController {

    private final AppApiSupport support;
    private final ObjectProvider<ReauditScreen> screens;
    private final boolean flag;

    AppApiCheckReauditController(AppApiSupport support, ObjectProvider<ReauditScreen> screens,
                                 @Value("${listing-guard.app.quick-check.enabled:false}") boolean flag) {
        this.support = support;
        this.screens = screens;
        this.flag = flag;
    }

    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<Form>> reauditForm(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                  @RequestParam(defaultValue = "ETSY") String marketplace, @RequestParam(defaultValue = "") String account) {
        ReauditScreen screen = screen();
        Viewer viewer = support.viewer(user, request);
        return support.ok(screen.form(viewer, marketplace, account), request);
    }

    @PostMapping(path = "/run", consumes = MediaType.MULTIPART_FORM_DATA_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<Run>> reauditRun(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                @RequestParam(defaultValue = "") String marketplace, @RequestParam(defaultValue = "") String account,
                                                @RequestParam(required = false) MultipartFile file) throws IOException {
        ReauditScreen screen = screen();
        Viewer viewer = support.viewer(user, request);
        boolean given = file != null && !file.isEmpty();
        return support.ok(screen.run(viewer, marketplace, account, given ? file.getOriginalFilename() : null, given ? file.getSize() : 0,
                given ? file.getBytes() : null), request);
    }

    private ReauditScreen screen() {
        ReauditScreen screen = flag ? screens.getIfAvailable() : null;
        if (screen == null) {
            throw support.missing();
        }
        return screen;
    }
}
