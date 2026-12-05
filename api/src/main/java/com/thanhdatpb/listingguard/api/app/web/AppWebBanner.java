package com.thanhdatpb.listingguard.api.app.web;

import com.thanhdatpb.listingguard.api.app.nav.AppMenu;
import com.thanhdatpb.listingguard.api.app.nav.AppNavService.NavQuery;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

@Component
@AppWebEnabled
public class AppWebBanner {

    private final Environment environment;

    AppWebBanner(Environment environment) {
        this.environment = environment;
    }

    public String link(HttpServletRequest request, AppMenu menu) {
        String path = request.getRequestURI().substring(request.getContextPath().length());
        var route = AppWebRoutes.forClassicPath(path);
        if (route == null || !route.enabled(environment) || menu.nav().groups().stream()
                .flatMap(group -> group.tabs().stream()).noneMatch(tab -> tab.item().code().equals(route.screen().name()))) {
            return null;
        }
        String project = NavQuery.of(request.getParameter("project")).project();
        return route.path() + (project == null ? "" : "?project=" + project);
    }
}
