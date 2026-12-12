package com.thanhdatpb.listingguard.api.app.api;

import com.thanhdatpb.listingguard.api.app.AppNavEnabled;
import com.thanhdatpb.listingguard.api.app.Viewer;
import com.thanhdatpb.listingguard.api.app.settings.SettingsRules;
import com.thanhdatpb.listingguard.api.app.settings.SettingsScreen;
import com.thanhdatpb.listingguard.api.app.settings.SettingsViews;
import com.thanhdatpb.listingguard.api.console.ConsoleUser;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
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
 * {@code /app-api/settings}: the projects, the people of a project and its brands (ADR-066) of "Cài đặt". A page the person may not open, and a project they may not
 * see, is a 404; a thing they may not do is a 403; a thing the rules refuse is a normal answer that says why.
 */
@RestController
@RequestMapping("/app-api/settings")
@AppNavEnabled
class AppApiSettingsController {

    /** What a form sends: the value of each of its fields, by name. */
    @Schema(name = "SettingsAction")
    public record Action(Map<String, String> values) {
    }

    private final AppApiSupport support;
    private final ObjectProvider<SettingsScreen> screens;
    private final ObjectProvider<SettingsRules> ruleScreens;

    AppApiSettingsController(AppApiSupport support, ObjectProvider<SettingsScreen> screens, ObjectProvider<SettingsRules> ruleScreens) {
        this.support = support;
        this.screens = screens;
        this.ruleScreens = ruleScreens;
    }

    private SettingsRules rules() {
        SettingsRules rules = ruleScreens.getIfAvailable();
        if (rules == null) {
            throw support.missing();
        }
        return rules;
    }

    private SettingsScreen screen() {
        SettingsScreen screen = screens.getIfAvailable();
        if (screen == null || !screen.enabled()) {
            throw support.missing();
        }
        return screen;
    }

    @GetMapping(path = "/projects", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<SettingsViews.Page>> settingsProjects(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request) {
        SettingsScreen screen = screen();
        Viewer viewer = support.viewer(user, request);
        return support.ok(screen.projects(viewer).orElseThrow(support::missing), request);
    }

    @GetMapping(path = "/projects/{id}", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<SettingsViews.Page>> settingsProject(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request, @PathVariable String id) {
        SettingsScreen screen = screen();
        Viewer viewer = support.viewer(user, request);
        UUID project;
        try {
            project = UUID.fromString(id);
        } catch (IllegalArgumentException e) {
            throw support.missing();
        }
        return support.ok(screen.project(viewer, project).orElseThrow(support::missing), request);
    }

    @GetMapping(path = "/members", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<SettingsViews.Page>> settingsMembers(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                                    @RequestParam(required = false) String project, @RequestParam(required = false) String from,
                                                                    @RequestParam(required = false) String to) {
        SettingsScreen screen = screen();
        Viewer viewer = support.viewer(user, request);
        return support.ok(screen.members(viewer, project, from, to).orElseThrow(support::missing), request);
    }

    @GetMapping(path = "/brands", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<SettingsViews.Page>> settingsBrands(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                                   @RequestParam(required = false) String project) {
        SettingsScreen screen = screen();
        Viewer viewer = support.viewer(user, request);
        return support.ok(screen.brands(viewer, project).orElseThrow(support::missing), request);
    }

    @GetMapping(path = "/nice-classes", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<SettingsViews.Page>> settingsNiceClasses(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                                        @RequestParam(required = false) String project) {
        screen();
        Viewer viewer = support.viewer(user, request);
        return support.ok(rules().niceClasses(viewer, project).orElseThrow(support::missing), request);
    }

    @GetMapping(path = "/sku-patterns", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<SettingsViews.Page>> settingsSkuPatterns(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                                        @RequestParam(required = false) String project, @RequestParam(required = false) String parent,
                                                                        @RequestParam(required = false) String child, @RequestParam(required = false) String brand) {
        screen();
        Viewer viewer = support.viewer(user, request);
        return support.ok(rules().skuPatterns(viewer, project, parent, child, brand).orElseThrow(support::missing), request);
    }

    @GetMapping(path = "/rules", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<SettingsViews.Page>> settingsRules(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                                  @RequestParam(required = false) String project, @RequestParam(required = false) String market,
                                                                  @RequestParam(required = false) String review, @RequestParam(required = false) String rule) {
        screen();
        Viewer viewer = support.viewer(user, request);
        return support.ok(rules().ruleProfile(viewer, project, market, review, rule).orElseThrow(support::missing), request);
    }

    /** What a form of a page asks: {@code POST /app-api/settings/members/add} and the like. */
    @PostMapping(path = "/{page}/{action}", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<SettingsViews.Done>> settingsAct(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request, @PathVariable String page,
                                                                @PathVariable String action, @RequestBody Action body) {
        SettingsScreen screen = screen();
        Viewer viewer = support.viewer(user, request);
        Map<String, String> values = body.values() == null ? Map.of() : body.values();
        SettingsViews.Done done = SettingsRules.handles(page) ? rules().act(viewer, page, action, values) : screen.act(viewer, page, action, values);
        if ("missing".equals(done.status())) {
            throw support.missing();
        }
        if ("forbidden".equals(done.status())) {
            throw support.forbidden("This account may not do that.");
        }
        return support.ok(done, request);
    }
}
