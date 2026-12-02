package com.thanhdatpb.listingguard.api.app.nav;

import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Which entry of the new menu a page belongs to (ADR-080 §3): every name a template gives {@code layout :: nav(active)} has exactly one group here, and a test
 * reads the templates and holds it. The pages named {@code workspace} are told apart by their address.
 */
public final class NavPlaces {

    private static final String WORKSPACE = "workspace";

    private static final Map<String, NavGroup> GROUPS = Map.ofEntries(
            Map.entry("dashboard", NavGroup.HOME),
            Map.entry("", NavGroup.HOME),
            Map.entry("workspace-queue", NavGroup.MY_WORK),
            Map.entry(WORKSPACE, NavGroup.LISTINGS),
            Map.entry("workspace-import", NavGroup.LISTINGS),
            Map.entry("review-queue", NavGroup.REVIEW),
            Map.entry("review-notices", NavGroup.REVIEW),
            Map.entry("workspace-board", NavGroup.PROJECT_STATUS),
            Map.entry("projects", NavGroup.SETTINGS),
            Map.entry("project-members", NavGroup.SETTINGS),
            Map.entry("project-brands", NavGroup.SETTINGS),
            Map.entry("workspace-accounts", NavGroup.SETTINGS),
            Map.entry("rule-profile", NavGroup.SETTINGS),
            Map.entry("watchlist", NavGroup.ADMIN),
            Map.entry("workspace-audit", NavGroup.ADMIN),
            Map.entry("impact", NavGroup.ADMIN),
            Map.entry("review", NavGroup.ADMIN),
            Map.entry("pod", NavGroup.ADMIN),
            Map.entry("phrases", NavGroup.ADMIN),
            Map.entry("stats", NavGroup.ADMIN),
            Map.entry("report", NavGroup.ADMIN),
            Map.entry("readiness", NavGroup.ADMIN),
            Map.entry("keys", NavGroup.ADMIN),
            Map.entry("components", NavGroup.ADMIN),
            Map.entry("check", NavGroup.ADMIN),
            Map.entry("explain", NavGroup.ADMIN),
            Map.entry("bulk", NavGroup.ADMIN),
            Map.entry("edit", NavGroup.ADMIN),
            Map.entry("history", NavGroup.ADMIN),
            Map.entry("reaudit", NavGroup.ADMIN));

    private NavPlaces() {
    }

    /** The names a page may give the menu. */
    public static Set<String> pages() {
        return GROUPS.keySet();
    }

    public static Optional<NavGroup> groupOf(String page, String section) {
        if (WORKSPACE.equals(page) && ("export".equals(section) || "changes".equals(section))) {
            return Optional.of(NavGroup.EXPORT);
        }
        return Optional.ofNullable(GROUPS.get(page == null ? "" : page));
    }

    /** Which of the pages named {@code workspace} an address is: {@code new}, {@code export}, {@code changes} or {@code listings}. */
    public static String section(String path) {
        String p = path == null ? "" : path;
        if (under(p, "/console/workspace/new") || under(p, "/console/workspace/clone")) {
            return "new";
        }
        if (under(p, "/console/workspace/export") || under(p, "/console/workspace/families/export")) {
            return "export";
        }
        if (under(p, "/console/workspace/changes")) {
            return "changes";
        }
        return "listings";
    }

    private static boolean under(String path, String root) {
        return path.equals(root) || path.startsWith(root + "/");
    }
}
