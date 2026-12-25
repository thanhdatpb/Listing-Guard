package com.thanhdatpb.listingguard.api.app.api;

import com.thanhdatpb.listingguard.api.app.AppNavEnabled;
import com.thanhdatpb.listingguard.api.app.Viewer;
import com.thanhdatpb.listingguard.api.app.settings.AdminOverview;
import com.thanhdatpb.listingguard.api.app.settings.AdminPeople;
import com.thanhdatpb.listingguard.api.app.settings.AdminQuality;
import com.thanhdatpb.listingguard.api.app.settings.SettingsAccounts;
import com.thanhdatpb.listingguard.api.app.settings.SettingsAudit;
import com.thanhdatpb.listingguard.api.app.settings.SettingsCatalogOperations;
import com.thanhdatpb.listingguard.api.app.settings.SettingsHints;
import com.thanhdatpb.listingguard.api.app.settings.SettingsRules;
import com.thanhdatpb.listingguard.api.app.settings.SettingsScreen;
import com.thanhdatpb.listingguard.api.app.settings.SettingsViews;
import com.thanhdatpb.listingguard.api.app.settings.SettingsKeys;
import com.thanhdatpb.listingguard.api.app.settings.SettingsWatchlist;
import com.thanhdatpb.listingguard.api.console.ConsoleUser;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.ProjectException;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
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

/**
 * {@code /app-api/settings}: the projects, the people of a project and its brands (ADR-066) of "Cài đặt", and the pages of the menu "Quản trị" that work on the
 * whole company (ADR-126). A page the person may not open, and a project they may not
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

    private final ObjectProvider<SettingsAccounts> accountScreens;
    private final ObjectProvider<SettingsAudit> auditScreens;
    private final ObjectProvider<SettingsWatchlist> watchlistScreens;
    private final ObjectProvider<SettingsKeys> keyScreens;
    private final ObjectProvider<SettingsHints> hintScreens;
    private final ObjectProvider<AdminOverview> overviewScreens;
    private final ObjectProvider<AdminPeople> peopleScreens;
    private final ObjectProvider<SettingsCatalogOperations> catalogScreens;
    private final ObjectProvider<AdminQuality> qualityScreens;

    AppApiSettingsController(AppApiSupport support, ObjectProvider<SettingsScreen> screens, ObjectProvider<SettingsRules> ruleScreens,
                             ObjectProvider<SettingsAccounts> accountScreens, ObjectProvider<SettingsAudit> auditScreens,
                             ObjectProvider<SettingsWatchlist> watchlistScreens, ObjectProvider<SettingsKeys> keyScreens,
                             ObjectProvider<SettingsHints> hintScreens, ObjectProvider<AdminOverview> overviewScreens, ObjectProvider<AdminPeople> peopleScreens,
                             ObjectProvider<SettingsCatalogOperations> catalogScreens, ObjectProvider<AdminQuality> qualityScreens) {
        this.qualityScreens = qualityScreens;
        this.overviewScreens = overviewScreens;
        this.peopleScreens = peopleScreens;
        this.catalogScreens = catalogScreens;
        this.hintScreens = hintScreens;
        this.support = support;
        this.screens = screens;
        this.ruleScreens = ruleScreens;
        this.accountScreens = accountScreens;
        this.auditScreens = auditScreens;
        this.watchlistScreens = watchlistScreens;
        this.keyScreens = keyScreens;
    }

    private SettingsHints hints() {
        SettingsHints hints = hintScreens.getIfAvailable();
        if (hints == null) {
            throw support.missing();
        }
        return hints;
    }

    @GetMapping(path = "/hints", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<SettingsViews.Page>> settingsHints(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                                  @RequestParam(required = false) String scope, @RequestParam(required = false) String code,
                                                                  @RequestParam(required = false) String project) {
        Viewer viewer = support.viewer(user, request);
        return support.ok(hints().page(viewer, scope, code, project).orElseThrow(support::missing), request);
    }

    private SettingsKeys keys() {
        SettingsKeys keys = keyScreens.getIfAvailable();
        if (keys == null) {
            throw support.missing();
        }
        return keys;
    }

    private SettingsAudit audit() {
        SettingsAudit audit = auditScreens.getIfAvailable();
        if (audit == null) {
            throw support.missing();
        }
        return audit;
    }

    private SettingsWatchlist watchlist() {
        SettingsWatchlist watchlist = watchlistScreens.getIfAvailable();
        if (watchlist == null) {
            throw support.missing();
        }
        return watchlist;
    }

    private SettingsAccounts accounts() {
        SettingsAccounts accounts = accountScreens.getIfAvailable();
        if (accounts == null) {
            throw support.missing();
        }
        return accounts;
    }

    private SettingsRules rules() {
        SettingsRules rules = ruleScreens.getIfAvailable();
        if (rules == null) {
            throw support.missing();
        }
        return rules;
    }

    private AdminPeople people() {
        AdminPeople people = peopleScreens.getIfAvailable();
        if (people == null) {
            throw support.missing();
        }
        return people;
    }

    /** What waits for an OWNER or an ADMIN and what the system checks now (ADR-126). */
    @GetMapping(path = "/admin", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<SettingsViews.Page>> settingsAdmin(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request) {
        AdminOverview overview = overviewScreens.getIfAvailable();
        if (overview == null) {
            throw support.missing();
        }
        Viewer viewer = support.viewer(user, request);
        return support.ok(overview.page(viewer).orElseThrow(support::missing), request);
    }

    private AdminQuality quality() {
        AdminQuality quality = qualityScreens.getIfAvailable();
        if (quality == null) {
            throw support.missing();
        }
        return quality;
    }

    /** "Chất lượng kiểm" (ADR-132): the levels of the audited listings, the causes that hold them back, one cause, the answer on one listing of it, or the reasons people wrote. */
    @GetMapping(path = "/quality", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<SettingsViews.Page>> settingsQuality(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                                    @RequestParam(required = false) String project, @RequestParam(required = false) String cause,
                                                                    @RequestParam(required = false) String view,
                                                                    @RequestParam(required = false) String listing) {
        AdminQuality quality = quality();
        Viewer viewer = support.viewer(user, request);
        return support.ok(quality.page(viewer, project, cause, view, listing).orElseThrow(support::missing), request);
    }

    /** Everybody of the client with their projects (ADR-126). */
    @GetMapping(path = "/people", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<SettingsViews.Page>> settingsPeople(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                                   @RequestParam(required = false) String show, @RequestParam(required = false) String person,
                                                                   @RequestParam(required = false, defaultValue = "0") int page) {
        AdminPeople people = people();
        Viewer viewer = support.viewer(user, request);
        return support.ok(people.page(viewer, show, person, page).orElseThrow(support::missing), request);
    }

    /** The trademark data in use and the recheck of the listings with it (ADR-126), which stood under the projects before. */
    @GetMapping(path = "/trademark-data", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<SettingsViews.Page>> settingsTrademarkData(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request) {
        SettingsCatalogOperations catalog = catalogScreens.getIfAvailable();
        if (catalog == null) {
            throw support.missing();
        }
        Viewer viewer = support.viewer(user, request);
        return support.ok(catalog.page(viewer).orElseThrow(support::missing), request);
    }

    private SettingsScreen screen() {
        SettingsScreen screen = screens.getIfAvailable();
        if (screen == null) {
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

    @GetMapping(path = "/accounts", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<SettingsViews.Page>> settingsAccounts(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request) {
        screen();
        Viewer viewer = support.viewer(user, request);
        return support.ok(accounts().accounts(viewer).orElseThrow(support::missing), request);
    }

    @GetMapping(path = "/audit", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<SettingsViews.Page>> settingsAudit(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                                  @RequestParam(required = false) String project) {
        screen();
        Viewer viewer = support.viewer(user, request);
        return support.ok(audit().page(viewer, project).orElseThrow(support::missing), request);
    }

    @GetMapping(path = "/keys", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<SettingsViews.Page>> settingsKeys(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request) {
        screen();
        Viewer viewer = support.viewer(user, request);
        return support.ok(keys().page(viewer).orElseThrow(support::missing), request);
    }

    @GetMapping(path = "/watchlist", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<SettingsViews.Page>> settingsWatchlist(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                                      @RequestParam(required = false) String project, @RequestParam(required = false) String edit,
                                                                      @RequestParam(required = false) String q, @RequestParam(name = "class", required = false) String niceClass,
                                                                      @RequestParam(required = false) String status, @RequestParam(required = false, defaultValue = "0") int page) {
        screen();
        Viewer viewer = support.viewer(user, request);
        return support.ok(watchlist().page(viewer, project, edit, q, niceClass, status, page).orElseThrow(support::missing), request);
    }

    /** The list as CSV: every account of the client reads, bytes never cached. */
    @GetMapping(path = "/watchlist/export.csv")
    ResponseEntity<byte[]> settingsWatchlistExport(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request, @RequestParam(required = false) String project) {
        screen();
        Viewer viewer = support.viewer(user, request);
        SettingsWatchlist.Csv csv = watchlist().export(viewer, project).orElseThrow(support::missing);
        return ResponseEntity.ok().contentType(new MediaType("text", "csv", StandardCharsets.UTF_8)).cacheControl(CacheControl.noStore())
                .header("X-Content-Type-Options", "nosniff").header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(csv.name()).build().toString())
                .body(csv.bytes());
    }

    @GetMapping(path = "/requirements", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<SettingsViews.Page>> settingsRequirements(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request,
                                                                         @RequestParam(required = false) String template, @RequestParam(required = false) String level,
                                                                         @RequestParam(required = false, defaultValue = "0") int page,
                                                                         @RequestParam(required = false) String column) {
        screen();
        Viewer viewer = support.viewer(user, request);
        UUID id;
        try {
            id = UUID.fromString(template == null ? "" : template.strip());
        } catch (IllegalArgumentException e) {
            throw support.missing();
        }
        return support.ok(accounts().requirements(viewer, id, level, page, column).orElseThrow(support::missing), request);
    }

    /** The original file of a template, for an ADMIN who manages its account: bytes as stored, never cached. */
    @GetMapping(path = "/templates/{id}/file")
    ResponseEntity<byte[]> settingsTemplateFile(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request, @PathVariable String id) {
        screen();
        Viewer viewer = support.viewer(user, request);
        UUID template;
        try {
            template = UUID.fromString(id);
        } catch (IllegalArgumentException e) {
            throw support.missing();
        }
        SettingsAccounts.File file;
        try {
            file = accounts().templateFile(viewer, template);
        } catch (ProjectException e) {
            throw "forbidden".equals(e.code()) ? support.forbidden("This account may not do that.") : support.missing();
        }
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_OCTET_STREAM).cacheControl(CacheControl.noStore()).header("X-Content-Type-Options", "nosniff")
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(file.name(), StandardCharsets.UTF_8).build().toString()).body(file.bytes());
    }

    /** What a form of a page asks: {@code POST /app-api/settings/members/add} and the like. */
    @PostMapping(path = "/{page}/{action}", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AppResponse<SettingsViews.Done>> settingsAct(@AuthenticationPrincipal ConsoleUser user, HttpServletRequest request, @PathVariable String page,
                                                                @PathVariable String action, @RequestBody Action body) {
        SettingsScreen screen = screen();
        Viewer viewer = support.viewer(user, request);
        Map<String, String> values = body.values() == null ? Map.of() : body.values();
        SettingsViews.Done done = SettingsRules.handles(page) ? rules().act(viewer, page, action, values)
                : SettingsAccounts.handles(page) ? accounts().act(viewer, page, action, values)
                : SettingsAudit.handles(page) ? audit().act(viewer, action, values)
                : SettingsWatchlist.handles(page) ? watchlist().act(viewer, action, values)
                : SettingsHints.handles(page) ? hints().act(viewer, action, values)
                : AdminPeople.handles(page) ? people().act(viewer, action, values)
                : AdminQuality.handles(page) ? quality().act(viewer, action, values)
                : SettingsKeys.handles(page) ? keys().act(viewer, action, values) : screen.act(viewer, page, action, values);
        if ("missing".equals(done.status())) {
            throw support.missing();
        }
        if ("forbidden".equals(done.status())) {
            throw support.forbidden("This account may not do that.");
        }
        return support.ok(done, request);
    }
}
