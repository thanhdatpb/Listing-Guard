package com.thanhdatpb.listingguard.api.console;

import com.thanhdatpb.listingguard.api.console.RoleNav.Item;
import com.thanhdatpb.listingguard.api.console.RoleNav.Profile;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectPermissions.Operation;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectsEnabled;
import jakarta.servlet.http.HttpServletRequest;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.env.Environment;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;

/**
 * Builds the menu of the role of the reader (ADR-075) in the workspace console while the projects are on. Without a project role the attribute is null and the menu is
 * the full one of ADR-064. It reads the grants of the request. A project chosen in the address stays in the addresses of the short list.
 */
@ControllerAdvice(basePackages = "com.thanhdatpb.listingguard.api.console")
@ConditionalOnProperty(prefix = "listing-guard.console", name = "enabled", havingValue = "true")
@ProjectsEnabled
public class RoleNavAdvice {

    private final WorkspaceAccess access;
    private final ConsoleMode mode;
    private final ConsoleLandingProfile profiles;
    private final ConsolePilot pilot;
    private final Environment environment;
    private final ObjectProvider<com.thanhdatpb.listingguard.api.workspace.queue.QueueService> queue;

    public RoleNavAdvice(WorkspaceAccess access, ConsoleMode mode, ConsoleLandingProfile profiles, ConsolePilot pilot, Environment environment,
                         ObjectProvider<com.thanhdatpb.listingguard.api.workspace.queue.QueueService> queue) {
        this.access = access;
        this.mode = mode;
        this.profiles = profiles;
        this.pilot = pilot;
        this.environment = environment;
        this.queue = queue;
    }

    @ModelAttribute("roleNav")
    public RoleNav roleNav(HttpServletRequest request) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (!mode.workspace() || authentication == null || !(authentication.getPrincipal() instanceof ConsoleUser user)) {
            return null;
        }
        return access.actor(user).flatMap(actor -> profiles.of(actor).map(profile -> build(actor, profile, project(request)))).orElse(null);
    }

    /** The project of the address, only when it reads as one; anything else is dropped, never echoed. */
    private static String project(HttpServletRequest request) {
        String text = request.getParameter("project");
        if (text == null || "all".equals(text)) {
            return text;
        }
        try {
            return UUID.fromString(text).toString();
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private boolean on(String property) {
        return environment.getProperty(property, Boolean.class, false);
    }

    private RoleNav build(WorkspaceAccess.Actor actor, Profile profile, String project) {
        var rules = access.projects();
        boolean runs = actor.role() == ConsoleRole.OWNER || actor.role() == ConsoleRole.ADMIN;
        boolean manage = !pilot.enabled() || actor.role() == ConsoleRole.ADMIN;
        boolean queueOn = queue.getIfAvailable() != null;
        boolean reviews = profiles.reviewsSomewhere(actor);
        boolean lead = profile == Profile.LEAD;
        boolean sells = profile != Profile.REVIEWER;
        String suffix = project == null ? "" : "?project=" + project;
        boolean members = rules.canAnywhere(actor, Operation.MANAGE_MEMBERS);
        boolean ruleProfile = on("listing-guard.workspace.rule-profiles.enabled") && rules.canAnywhere(actor, Operation.MANAGE_RULE_PROFILE);

        List<Item> main = new ArrayList<>();
        if (lead && on("listing-guard.workspace.dashboards.enabled") && profiles.leads(actor)) {
            main.add(item("/console/workspace/dashboard" + suffix, "nav.ws.board", "lg-i-home", "workspace-board"));
        }
        if (sells && queueOn) {
            main.add(new Item("/console/workspace/queue" + suffix, "nav.ws.queue", "lg-i-review", "workspace-queue", null,
                    "/console/workspace/queue/badge", "nav.ws.queue.count"));
        }
        if (profile != Profile.SELLER && reviews) {
            main.add(new Item("/console/workspace/review" + suffix, "lrv.nav.queue", "lg-i-s-in_review", "review-queue", null,
                    "/console/workspace/review/badge", "lrv.nav.count"));
        }
        main.add(new Item("/console/workspace" + suffix, "nav.ws.listings", "lg-i-workspace", "workspace", "listings", null, null));
        if (sells && on("listing-guard.workspace.families.variations.enabled")) {
            main.add(new Item("/console/workspace/changes" + suffix, "nav.ws.changes", "lg-i-warn", "workspace", "changes", null, null));
        }
        if (lead && ruleProfile) {
            main.add(item("/console/rule-profile" + suffix, "nav.project.rules", "lg-i-check", "rule-profile"));
        }
        if (lead && runs) {
            main.add(item("/console/projects", "nav.project.settings", "lg-i-project", "projects"));
        }

        List<Item> more = new ArrayList<>();
        more.add(item(queueOn ? "/console?view=home" : "/console", "nav.dashboard", "lg-i-home", "dashboard"));
        if (sells) {
            more.add(new Item("/console/workspace/new", "nav.ws.new", "lg-i-plus", "workspace", "new", null, null));
            more.add(new Item("/console/workspace/export", "nav.ws.export", "lg-i-download", "workspace", "export", null, null));
        } else if (queueOn) {
            more.add(item("/console/workspace/queue", "nav.ws.queue", "lg-i-review", "workspace-queue"));
        }
        if (profile == Profile.SELLER && reviews) {
            more.add(item("/console/workspace/review", "lrv.nav.queue", "lg-i-review", "review-queue"));
        }
        if (profiles.reviewOn(actor)) {
            more.add(item("/console/workspace/notifications", "lrv.nav.notices", "lg-i-phrase", "review-notices"));
        }
        if (sells && mode.mayImport(actor.role())) {
            more.add(item("/console/workspace/import", "workspace.nav.import", "lg-i-upload", "workspace-import"));
        }
        if (on("listing-guard.workspace.audit.enabled")) {
            more.add(item("/console/workspace/audit", "workspace.nav.audit", "lg-i-reaudit", "workspace-audit"));
        }
        if (on("listing-guard.phrase-screening.enabled")) {
            more.add(item("/console/phrase-screening", "phrase.heading", "lg-i-phrase", "phrases"));
        }
        more.add(item("/console/check", "nav.ws.quick", "lg-i-check", "check"));
        if (!mode.sheetToolsHidden()) {
            more.add(item("/console/bulk", "nav.bulk", "lg-i-bulk", "bulk"));
            more.add(item("/console/check/edit", "edit.heading", "lg-i-edit", "edit"));
            more.add(item("/console/history", "nav.history", "lg-i-history", "history"));
            more.add(item("/console/reaudit", "nav.reaudit", "lg-i-reaudit", "reaudit"));
        }
        if (manage || rules.canAnywhere(actor, Operation.MANAGE_ACCOUNTS)) {
            more.add(item("/console/workspace/accounts", "nav.ws.accounts", "lg-i-accounts", "workspace-accounts"));
        }
        if (members) {
            more.add(item("/console/project-members" + suffix, "nav.project.members", "lg-i-accounts", "project-members"));
        }
        if (rules.canAnywhere(actor, Operation.MANAGE_BRANDS)) {
            more.add(item("/console/project-brands", "nav.project.brands", "lg-i-keys", "project-brands"));
        }
        if (!lead && ruleProfile) {
            more.add(item("/console/rule-profile", "nav.project.rules", "lg-i-check", "rule-profile"));
        }
        if (manage || rules.canAnywhere(actor, Operation.MANAGE_WATCHLIST)) {
            more.add(item("/console/watchlist", "nav.watchlist", "lg-i-watchlist", "watchlist"));
        }
        if (manage) {
            more.add(item("/console/stats", "nav.stats", "lg-i-stats", "stats"));
            more.add(pilot.enabled() ? item("/console/stats/pilot", "pilot.report", "lg-i-report", "pilot-report")
                    : item("/console/report", "nav.report", "lg-i-report", "report"));
            if (pilot.enabled()) {
                more.add(item("/console/readiness", "nav.readiness", "lg-i-check", "readiness"));
            }
            more.add(item("/console/api-keys", "nav.keys", "lg-i-keys", "keys"));
        }
        if (pilot.review()) {
            more.add(item("/console/review-queue", "review.heading", "lg-i-review", "review"));
        }
        if (pilot.policyChanges()) {
            more.add(item("/console/policy-changes", "impact.heading", "lg-i-impact", "impact"));
        }
        if (pilot.pod()) {
            more.add(item("/console/pod-readiness", "pod.title", "lg-i-pod", "pod"));
        }
        return new RoleNav(main, more);
    }

    private static Item item(String href, String label, String icon, String active) {
        return new Item(href, label, icon, active, null, null, null);
    }
}
