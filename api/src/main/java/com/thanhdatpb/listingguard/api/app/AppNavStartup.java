package com.thanhdatpb.listingguard.api.app;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/** Says once at start-up when {@code listing-guard.app.nav.enabled} is set where it cannot take effect ({@link AppNavEnabled}). */
@Component
class AppNavStartup {

    private static final Logger log = LoggerFactory.getLogger(AppNavStartup.class);

    AppNavStartup(Environment environment) {
        if (!on(environment, "listing-guard.app.nav.enabled") || !on(environment, "listing-guard.console.enabled")) {
            return;
        }
        String mode = environment.getProperty("listing-guard.console.mode", "classic").strip();
        if (!on(environment, "listing-guard.workspace.enabled") || !on(environment, "listing-guard.workspace.projects.enabled") || !"workspace".equalsIgnoreCase(mode)) {
            log.warn("listing-guard.app.nav.enabled=true has no effect: it needs listing-guard.workspace.enabled=true, listing-guard.workspace.projects.enabled=true "
                    + "and listing-guard.console.mode=workspace.");
        }
    }

    private static boolean on(Environment environment, String property) {
        return environment.getProperty(property, Boolean.class, false);
    }
}
