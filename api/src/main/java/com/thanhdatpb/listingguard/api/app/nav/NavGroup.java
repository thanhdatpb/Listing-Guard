package com.thanhdatpb.listingguard.api.app.nav;

/** The main entries of the menu of ADR-080 §3: each a name of the user's work and a group of pages. {@code HOME} is the logo and never an entry. */
public enum NavGroup {

    HOME("nav.dashboard", "lg-i-home"),
    MY_WORK("app.nav.mywork", "lg-i-check"),
    LISTINGS("app.nav.listings", "lg-i-workspace"),
    ADS("app.nav.ads", "lg-i-stats"),
    ALERTS("app.nav.alerts", "lg-i-warn"),
    EXPORT("app.nav.export", "lg-i-download"),
    REVIEW("app.nav.review", "lg-i-review"),
    PROJECT_STATUS("app.nav.projectstatus", "lg-i-stats"),
    RISK_OVERVIEW("app.nav.risk", "lg-i-stats"),
    COMPANY_ALERTS("app.nav.alerts.company", "lg-i-warn"),
    SETTINGS("app.nav.settings", "lg-i-project"),
    ADMIN("app.nav.admin", "lg-i-keys");

    private final String labelKey;
    private final String icon;

    NavGroup(String labelKey, String icon) {
        this.labelKey = labelKey;
        this.icon = icon;
    }

    public String labelKey() {
        return labelKey;
    }

    /** The symbol of the sprite of the shared layout. */
    public String icon() {
        return icon;
    }
}
