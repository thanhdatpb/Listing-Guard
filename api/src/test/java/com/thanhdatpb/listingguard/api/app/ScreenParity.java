package com.thanhdatpb.listingguard.api.app;

import static com.thanhdatpb.listingguard.api.console.ConsoleTestSupport.signedIn;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.thanhdatpb.listingguard.api.console.ConsoleUser;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.context.request.RequestContextHolder;

/**
 * Compares {@link ScreenAccess} with what the pages themselves answer: a page that opens (200, or a redirect) is OPEN, a 403 is FORBIDDEN, a 404 is HIDDEN. A
 * screen with no page must be HIDDEN.
 */
public final class ScreenParity {

    private ScreenParity() {
    }

    /** The screens on which the two disagree for this person, one line each; empty when they agree on all of them. */
    public static List<String> mismatches(MockMvc mvc, ViewerResolver viewers, ScreenAccess screens, String who, ConsoleUser user) throws Exception {
        List<String> different = new ArrayList<>();
        for (ScreenId screen : ScreenId.values()) {
            // the test support keeps one request for a whole method, and a request keeps the grants it read
            RequestContextHolder.resetRequestAttributes();
            Viewer viewer = viewers.of(user, Locale.ENGLISH).orElseThrow();
            ScreenAccess.Decision said = screens.check(viewer, screen);
            if (screen.path() == null) {
                if (said != ScreenAccess.Decision.HIDDEN) {
                    different.add(who + " " + screen + ": no page, but " + said);
                }
                continue;
            }
            RequestContextHolder.resetRequestAttributes();
            int status = mvc.perform(get(screen.path()).with(signedIn(user))).andReturn().getResponse().getStatus();
            ScreenAccess.Decision page = status < 400 ? ScreenAccess.Decision.OPEN
                    : status == 403 ? ScreenAccess.Decision.FORBIDDEN : status == 404 ? ScreenAccess.Decision.HIDDEN : null;
            if (page != said) {
                different.add(who + " " + screen + " " + screen.path() + ": ScreenAccess " + said + ", page " + status);
            }
        }
        return different;
    }
}
