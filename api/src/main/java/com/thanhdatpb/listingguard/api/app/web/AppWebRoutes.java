package com.thanhdatpb.listingguard.api.app.web;

import com.thanhdatpb.listingguard.api.app.ScreenId;
import java.util.Arrays;
import java.util.Locale;
import org.springframework.core.env.Environment;

/**
 * Routes in the new shell. Register only screens with a classic page to return to. {@code flag} names the property {@code listing-guard.app.<flag>.enabled};
 * {@code slug} is the path under {@code /app} and may own sub-paths (the tabs of "Kiểm nhanh"); {@code classic} is where the person goes with the flag off.
 */
public enum AppWebRoutes {
    LISTINGS(ScreenId.LISTINGS, "listings", "listings", null),
    IMPORT(ScreenId.IMPORT, "import", "import", null),
    EXPORT(ScreenId.EXPORT, "export", "export", null),
    REVIEW(ScreenId.REVIEW_QUEUE, "review", "review", null),
    OVERVIEW(ScreenId.PROJECT_STATUS, "overview", "overview", null),
    PROJECTS(ScreenId.PROJECTS, "projects", "projects", null),
    /** The alerts of the trademark by mark (ADR-086); the classic page is the listings that have a new trademark finding. */
    TRADEMARK(ScreenId.ALERTS, "trademark", "trademark", "/console/workspace?check=NEW_RISK"),
    /** "Kiểm nhanh" (ADR-086): the tab of the keywords is the phrase screening; the flag is {@code quick-check}. */
    CHECK(ScreenId.PHRASES, "check", "quick-check", null);

    private final ScreenId screen;
    private final String slug;
    private final String flag;
    private final String classic;

    AppWebRoutes(ScreenId screen, String slug, String flag, String classic) {
        this.screen = screen;
        this.slug = slug;
        this.flag = flag;
        this.classic = classic;
    }

    public ScreenId screen() {
        return screen;
    }

    public String path() {
        return "/app/" + slug;
    }

    /** The page of the console that does what this screen does. */
    public String classicPath() {
        return classic != null ? classic : screen.path();
    }

    public boolean enabled(Environment environment) {
        // the screens of ADR-086 are off until a deployment turns them on; the older ones are on
        boolean byDefault = this != TRADEMARK && this != CHECK;
        return environment.getProperty("listing-guard.app." + flag + ".enabled", Boolean.class, byDefault);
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

    public static AppWebRoutes forClassicPath(String classicPath) {
        return Arrays.stream(values()).filter(route -> classicPath.equals(route.classicPath())).findFirst().orElse(null);
    }

    public String code() {
        return slug.toUpperCase(Locale.ROOT);
    }
}
