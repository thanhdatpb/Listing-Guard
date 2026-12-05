package com.thanhdatpb.listingguard.api.app.web;

import com.thanhdatpb.listingguard.api.app.ScreenId;
import java.util.Arrays;
import java.util.Locale;
import org.springframework.core.env.Environment;

/** Routes in the new shell. Register only screens with a classic page to return to. */
public enum AppWebRoutes {
    LISTINGS(ScreenId.LISTINGS, "listings"),
    IMPORT(ScreenId.IMPORT, "import"),
    EXPORT(ScreenId.EXPORT, "export"),
    REVIEW(ScreenId.REVIEW_QUEUE, "review"),
    OVERVIEW(ScreenId.PROJECT_STATUS, "overview"),
    PROJECTS(ScreenId.PROJECTS, "projects");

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

    public boolean enabled(Environment environment) {
        return environment.getProperty("listing-guard.app." + slug + ".enabled", Boolean.class, true);
    }

    public static AppWebRoutes forScreen(String code) {
        return Arrays.stream(values()).filter(route -> route.screen.name().equals(code)).findFirst().orElse(null);
    }

    public static AppWebRoutes forPath(String path) {
        return Arrays.stream(values()).filter(route -> route.path().equals("/app" + path)).findFirst().orElse(null);
    }

    public static AppWebRoutes forClassicPath(String classicPath) {
        return Arrays.stream(values()).filter(route -> route.screen.path().equals(classicPath)).findFirst().orElse(null);
    }

    public String code() {
        return slug.toUpperCase(Locale.ROOT);
    }
}
