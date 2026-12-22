package com.thanhdatpb.listingguard.api.app.web;

import com.thanhdatpb.listingguard.api.app.ScreenId;
import java.util.Arrays;
import java.util.Locale;

/** The screens of {@code /app}: {@code slug} is the path under {@code /app} and may own sub-paths (the tabs of "Kiểm nhanh"). */
public enum AppWebRoutes {
    LISTINGS(ScreenId.LISTINGS, "listings"),
    IMPORT(ScreenId.IMPORT, "import"),
    EXPORT(ScreenId.EXPORT, "export"),
    REVIEW(ScreenId.REVIEW_QUEUE, "review"),
    /** "Quảng cáo" (ADR-100). */
    ADS(ScreenId.ADS, "ads"),
    /** "Kiểm thiết kế" (ADR-111): the list, the upload and the page of one check under it. */
    DESIGN_CHECK(ScreenId.DESIGN_CHECK, "design-check"),
    OVERVIEW(ScreenId.PROJECT_STATUS, "overview"),
    PROJECTS(ScreenId.PROJECTS, "projects"),
    /** The alerts of the trademark by mark (ADR-086). */
    TRADEMARK(ScreenId.ALERTS, "trademark"),
    /** "Kiểm nhanh" (ADR-086): the tab of the keywords is the phrase screening. */
    CHECK(ScreenId.PHRASES, "check");

    private final ScreenId screen;
    private final String slug;

    AppWebRoutes(ScreenId screen, String slug) {
        this.screen = screen;
        this.slug = slug;
    }

    public ScreenId screen() {
        return screen;
    }

    public String path() {
        return "/app/" + slug;
    }

    public static AppWebRoutes forScreen(String code) {
        return Arrays.stream(values()).filter(route -> route.screen.name().equals(code)).findFirst().orElse(null);
    }

    /** The route of a path under {@code /app}: its own, or one of its sub-paths. */
    public static AppWebRoutes forPath(String path) {
        if (path == null) {
            return null;
        }
        String full = "/app" + path;
        return Arrays.stream(values()).filter(route -> full.equals(route.path()) || full.startsWith(route.path() + "/")).findFirst().orElse(null);
    }

    public String code() {
        return slug.toUpperCase(Locale.ROOT);
    }
}
