package com.thanhdatpb.listingguard.api.console;

import com.thanhdatpb.listingguard.api.app.AppNavEnabled;
import com.thanhdatpb.listingguard.api.app.ViewerResolver;
import com.thanhdatpb.listingguard.api.app.nav.AppMenu;
import com.thanhdatpb.listingguard.api.app.nav.AppNavService;
import com.thanhdatpb.listingguard.api.app.nav.NavPlaces;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.servlet.support.RequestContextUtils;

/**
 * Gives every console page the frame of ADR-080 while it is on: {@code appShell} (the product name in the tab title and in the few sentences that said "console")
 * and {@code appMenu}, the menu of the reader, which the shared layout then prints instead of the menus of ADR-064 and ADR-075. Without this bean both are absent
 * and every page is what it was.
 */
@ControllerAdvice(basePackages = "com.thanhdatpb.listingguard.api.console")
@AppNavEnabled
public class AppNavAdvice {

    private final ViewerResolver viewers;
    private final AppNavService nav;

    public AppNavAdvice(ViewerResolver viewers, AppNavService nav) {
        this.viewers = viewers;
        this.nav = nav;
    }

    @ModelAttribute("appShell")
    public boolean appShell() {
        return true;
    }

    @ModelAttribute("appMenu")
    public AppMenu appMenu(HttpServletRequest request) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !(authentication.getPrincipal() instanceof ConsoleUser user)) {
            return null;
        }
        String path = request.getRequestURI().substring(request.getContextPath().length());
        return viewers.of(user, RequestContextUtils.getLocale(request))
                .map(viewer -> new AppMenu(nav.of(viewer, AppNavService.NavQuery.of(request.getParameter("project"))), NavPlaces.section(path)))
                .orElse(null);
    }
}
