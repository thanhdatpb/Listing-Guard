package com.thanhdatpb.listingguard.api.app;

/**
 * The screens the menu of ADR-080 §3 can name, each with the address of its page, the name its template gives {@code layout :: nav(active)} and the message that
 * names it. {@code section} tells apart the pages that share the name {@code workspace}. A screen without an address is planned and not built: {@link ScreenAccess}
 * answers HIDDEN for it.
 */
public enum ScreenId {

    HOME("/console", "dashboard", null, "nav.dashboard"),

    MY_WORK("/console/workspace/queue", "workspace-queue", null, "app.nav.mywork"),
    LISTINGS("/console/workspace", "workspace", "listings", "app.nav.listings.all"),
    LISTING_NEW("/console/workspace/new", "workspace", "new", "nav.ws.new"),
    IMPORT("/console/workspace/import", "workspace-import", null, "workspace.nav.import"),
    EXPORT("/console/workspace/export", "workspace", "export", "app.nav.export.run"),
    EXPORT_CHANGES("/console/workspace/changes", "workspace", "changes", "nav.ws.changes"),
    REVIEW_QUEUE("/console/workspace/review", "review-queue", null, "lrv.nav.queue"),
    REVIEW_NOTICES("/console/workspace/notifications", "review-notices", null, "lrv.nav.notices"),
    PROJECT_STATUS("/console/workspace/dashboard", "workspace-board", null, "app.nav.projectstatus"),

    /** The alerts of ADR-077: not built yet. */
    ALERTS(null, null, null, "app.nav.alerts"),
    /** The alerts of the whole client, for an OWNER: not built yet. */
    COMPANY_ALERTS(null, null, null, "app.nav.alerts.company"),
    /** The overview of the trademark risk, for an OWNER (UI-2): not built yet. */
    RISK_OVERVIEW(null, null, null, "app.nav.risk"),

    /** "Quảng cáo" (ADR-100): a screen of the React app, open while one of the {@code listing-guard.ads.*.enabled} switches is on. */
    ADS("/app/ads", "ads", null, "app.nav.ads"),

    /** "Kiểm thiết kế" (ADR-111): a screen of the React app, open while {@code listing-guard.workspace.design-check.enabled} is on. */
    DESIGN_CHECK("/app/design-check", "design-check", null, "app.nav.designcheck"),

    /** The menu "Quản trị" of an OWNER and an ADMIN (ADR-126), screens of the React app: what waits and what is checked, everybody of the client, the trademark data. */
    ADMIN_HOME("/app/admin", "admin-home", null, "admin.nav.home"),
    PEOPLE("/app/admin/people", "admin-people", null, "admin.nav.people"),
    TRADEMARK_DATA("/app/admin/trademark-data", "admin-trademark-data", null, "admin.nav.trademark"),
    /** "Chất lượng kiểm" (ADR-132), of the React app: for an OWNER and an ADMIN over every project, for a lead over theirs. Under the address of the settings, so a lead's entry holds it. */
    QUALITY("/app/projects/quality", "quality", null, "admin.nav.quality"),

    PROJECTS("/console/projects", "projects", null, "nav.project.projects"),
    PROJECT_MEMBERS("/console/project-members", "project-members", null, "nav.project.members"),
    PROJECT_BRANDS("/console/project-brands", "project-brands", null, "nav.project.brands"),
    ACCOUNTS("/console/workspace/accounts", "workspace-accounts", null, "nav.ws.accounts"),
    RULE_PROFILE("/console/rule-profile", "rule-profile", null, "nav.project.rules"),
    /** The hints for error codes of Amazon (ADR-101): a screen of the React app, for a lead and an ADMIN. */
    ERROR_HINTS("/app/projects/hints", "error-hints", null, "app.nav.hints"),

    WATCHLIST("/console/watchlist", "watchlist", null, "nav.watchlist"),
    AUDIT("/console/workspace/audit", "workspace-audit", null, "workspace.nav.audit"),
    POLICY_CHANGES("/console/policy-changes", "impact", null, "impact.heading"),
    CASE_REVIEW("/console/review-queue", "review", null, "review.heading"),
    POD("/console/pod-readiness", "pod", null, "pod.title"),
    PHRASES("/console/phrase-screening", "phrases", null, "phrase.heading"),
    STATS("/console/stats", "stats", null, "nav.stats"),
    REPORT("/console/report", "report", null, "nav.report"),
    PILOT_REPORT("/console/stats/pilot", null, null, "pilot.report"),
    READINESS("/console/readiness", "readiness", null, "nav.readiness"),
    API_KEYS("/console/api-keys", "keys", null, "nav.keys"),
    STYLE_GUIDE("/console/_components", "components", null, "sg.title"),
    QUICK_CHECK("/console/check", "check", null, "nav.ws.quick"),

    /** The tools of a pasted Sheet: in no menu of ADR-080 (decision 12); their addresses stay. */
    BULK_CHECK("/console/bulk", "bulk", null, "nav.bulk"),
    EDIT_COMPARE("/console/check/edit", "edit", null, "edit.heading"),
    HISTORY("/console/history", "history", null, "nav.history"),
    REAUDIT("/console/reaudit", "reaudit", null, "nav.reaudit");

    private final String path;
    private final String page;
    private final String section;
    private final String labelKey;

    ScreenId(String path, String page, String section, String labelKey) {
        this.path = path;
        this.page = page;
        this.section = section;
        this.labelKey = labelKey;
    }

    /** The address of the page, or null for a screen that is not built. */
    public String path() {
        return path;
    }

    public String labelKey() {
        return labelKey;
    }

    /** Whether a page that names itself {@code name} (and, for the pages of the workspace, {@code pageSection}) is this screen. */
    public boolean isPage(String name, String pageSection) {
        return page != null && page.equals(name) && (section == null || section.equals(pageSection));
    }
}
