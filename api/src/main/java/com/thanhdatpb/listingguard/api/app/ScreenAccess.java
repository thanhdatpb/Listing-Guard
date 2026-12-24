package com.thanhdatpb.listingguard.api.app;

import com.thanhdatpb.listingguard.api.app.nav.AppNav;
import com.thanhdatpb.listingguard.api.console.ConsoleMode;
import com.thanhdatpb.listingguard.api.console.ConsolePilot;
import com.thanhdatpb.listingguard.api.console.VariationsNavAdvice;
import com.thanhdatpb.listingguard.api.console.workspace.AuditHomeCard;
import com.thanhdatpb.listingguard.api.console.workspace.ReviewConsole;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess;
import com.thanhdatpb.listingguard.api.workspace.dashboard.DashboardReader;
import com.thanhdatpb.listingguard.api.workspace.designcheck.DesignChecks;
import com.thanhdatpb.listingguard.api.workspace.profile.RuleProfileService;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.ProjectRole;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectPermissions.Operation;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectService;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * The one answer to "is this screen open to this viewer" for the menu and for {@code /app-api} (ADR-080 §1.1.3). It grants nothing of its own: each line restates
 * the rule the page of the screen holds ({@code ProjectAccess}, {@code WorkspaceAccess}, {@link ConsolePilot}, the gate of the Sheet tools, the feature flags),
 * and a test opens every page with every role and compares. The pages built before ADR-080 keep their own checks until they are remade.
 */
@Component
@AppNavEnabled
public class ScreenAccess {

    /** {@code FORBIDDEN}: the screen exists and is not this viewer's. {@code HIDDEN}: it is switched off, not built, or holds nothing for this viewer. */
    public enum Decision {
        OPEN, FORBIDDEN, HIDDEN
    }

    private final WorkspaceAccess access;
    private final ConsoleMode mode;
    private final ConsolePilot pilot;
    private final Environment environment;
    private final ObjectProvider<QueueService> queue;
    private final ObjectProvider<VariationsNavAdvice> variations;
    private final ObjectProvider<ReviewConsole> review;
    private final ObjectProvider<DashboardReader> dashboards;
    private final ObjectProvider<RuleProfileService> ruleProfiles;
    private final ObjectProvider<AuditHomeCard> audit;
    private final ObjectProvider<DesignChecks> designChecks;

    public ScreenAccess(WorkspaceAccess access, ConsoleMode mode, ConsolePilot pilot, Environment environment, ObjectProvider<QueueService> queue,
                        ObjectProvider<VariationsNavAdvice> variations, ObjectProvider<ReviewConsole> review, ObjectProvider<DashboardReader> dashboards,
                        ObjectProvider<RuleProfileService> ruleProfiles, ObjectProvider<AuditHomeCard> audit, ObjectProvider<DesignChecks> designChecks) {
        this.designChecks = designChecks;
        this.access = access;
        this.mode = mode;
        this.pilot = pilot;
        this.environment = environment;
        this.queue = queue;
        this.variations = variations;
        this.review = review;
        this.dashboards = dashboards;
        this.ruleProfiles = ruleProfiles;
        this.audit = audit;
    }

    public static boolean appStyleGuide(Viewer viewer) {
        return viewer.admin();
    }

    public Decision check(AppNav.ReservedRole role, ScreenId screen) {
        return role.screens().contains(screen) ? Decision.OPEN : Decision.HIDDEN;
    }

    public boolean open(Viewer viewer, ScreenId screen) {
        return check(viewer, screen) == Decision.OPEN;
    }

    public Decision check(Viewer viewer, ScreenId screen) {
        if (viewer.designerOnly()) {
            // ADR-111: a person who only checks designs has that screen and nothing else (DesignerAccess keeps every other address from them)
            return screen == ScreenId.DESIGN_CHECK ? when(designCheck()) : Decision.FORBIDDEN;
        }
        if (viewer.trademarkReviewer()) {
            return switch (screen) {
                case HOME, LISTINGS -> Decision.OPEN;
                case AUDIT -> when(audit.getIfAvailable() != null);
                case REVIEW_QUEUE -> when(listingReview() && !review.getObject().reviewable(viewer.actor(), null).isEmpty());
                default -> Decision.FORBIDDEN;
            };
        }
        return switch (screen) {
            // every signed-in account of the client
            case HOME, LISTINGS, LISTING_NEW, EXPORT, ACCOUNTS, QUICK_CHECK -> Decision.OPEN;
            case ALERTS, COMPANY_ALERTS, RISK_OVERVIEW -> Decision.HIDDEN;
            case MY_WORK -> when(workQueue());
            case EXPORT_CHANGES -> when(variations.getIfAvailable() != null);
            case AUDIT -> when(audit.getIfAvailable() != null);
            case IMPORT -> allowed(mode.mayImport(viewer.clientRole()));
            case REVIEW_QUEUE -> when(listingReview() && !review.getObject().reviewable(viewer.actor(), null).isEmpty());
            case REVIEW_NOTICES -> when(listingReview() && review.getObject().anyRequired(viewer.actor()));
            case PROJECT_STATUS -> when(dashboards() && viewer.has(ProjectRole.LEAD));
            case ADMIN_HOME, PEOPLE, TRADEMARK_DATA -> allowed(administers(viewer));
            // ADR-132: the figures come from the background audit, so without it there is nothing to show
            case QUALITY -> audit.getIfAvailable() == null ? Decision.HIDDEN : allowed(administers(viewer) || viewer.has(ProjectRole.LEAD));
            case PROJECTS -> allowed(ProjectService.mayCreate(viewer.actor()));
            case PROJECT_MEMBERS -> allowed(manages(viewer, Operation.MANAGE_MEMBERS));
            case PROJECT_BRANDS -> allowed(manages(viewer, Operation.MANAGE_BRANDS));
            case ERROR_HINTS -> flag("listing-guard.workspace.enabled") ? allowed(viewer.admin() || viewer.owner() || viewer.has(ProjectRole.LEAD)) : Decision.HIDDEN;
            case RULE_PROFILE -> ruleProfiles.getIfAvailable() == null ? Decision.HIDDEN : allowed(manages(viewer, Operation.MANAGE_RULE_PROFILE));
            case WATCHLIST, STATS, REPORT, API_KEYS -> allowed(pilotAllows(viewer));
            case PILOT_REPORT, READINESS -> pilot.enabled() ? allowed(pilotAllows(viewer)) : Decision.HIDDEN;
            case POLICY_CHANGES -> when(pilot.policyChanges());
            case CASE_REVIEW -> when(pilot.review());
            case POD -> when(pilot.pod());
            case PHRASES -> when(flag("listing-guard.phrase-screening.enabled"));
            case ADS -> when(flag("listing-guard.ads.sp.enabled") || flag("listing-guard.ads.sb.enabled") || flag("listing-guard.ads.sd.enabled"));
            // ADR-111: every check of a project for an OWNER, an ADMIN and a LEAD; a DESIGNER their own; ADR-124: a SELLER the designs that were given to them
            case DESIGN_CHECK -> designCheck() ? allowed(checksDesigns(viewer) || viewer.has(ProjectRole.SELLER)) : Decision.HIDDEN;
            case STYLE_GUIDE -> flag("listing-guard.console.style-guide.enabled") ? allowed(viewer.admin()) : Decision.HIDDEN;
            case BULK_CHECK, EDIT_COMPARE, HISTORY, REAUDIT -> when(!mode.sheetToolsHidden());
        };
    }

    /** Whether the work queue exists (ADR-073). */
    public boolean workQueue() {
        return queue.getIfAvailable() != null;
    }

    /** Whether the review of listings exists (ADR-072). */
    public boolean listingReview() {
        return review.getIfAvailable() != null;
    }

    /** Whether "Kiểm thiết kế" exists (ADR-111): its switch is on, so its service is there. */
    public boolean designCheck() {
        return designChecks.getIfAvailable() != null;
    }

    /** Whether the viewer has the menu "Quản trị" (ADR-126): an OWNER and an ADMIN, who see every project of the client. */
    public static boolean administers(Viewer viewer) {
        return viewer.owner() || viewer.admin();
    }

    /** Whether the viewer works on designs somewhere, and so sends them: a seller only gets them (ADR-124). */
    public static boolean checksDesigns(Viewer viewer) {
        return viewer.owner() || viewer.admin() || viewer.has(ProjectRole.LEAD) || viewer.designer();
    }

    /** Whether the boards exist (ADR-074). */
    public boolean dashboards() {
        return dashboards.getIfAvailable() != null;
    }

    /** The rule of {@link ConsolePilot} for the pages it holds: with the pilot on they are an ADMIN's. */
    private boolean pilotAllows(Viewer viewer) {
        return !pilot.enabled() || viewer.admin();
    }

    /** Whether the viewer may do this in at least one project, as the pages of the people, the brands and the rule profile ask. */
    private boolean manages(Viewer viewer, Operation operation) {
        var rules = access.projects();
        return viewer.projects().stream().anyMatch(project -> rules.can(viewer.actor(), operation, project.id(), null));
    }

    private boolean flag(String property) {
        return environment.getProperty(property, Boolean.class, false);
    }

    private static Decision when(boolean there) {
        return there ? Decision.OPEN : Decision.HIDDEN;
    }

    private static Decision allowed(boolean may) {
        return may ? Decision.OPEN : Decision.FORBIDDEN;
    }
}
