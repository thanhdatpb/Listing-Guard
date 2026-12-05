package com.thanhdatpb.listingguard.api.app.web;

import com.thanhdatpb.listingguard.api.app.Coded;
import com.thanhdatpb.listingguard.api.app.ScreenAccess;
import com.thanhdatpb.listingguard.api.app.Viewer;
import com.thanhdatpb.listingguard.api.app.api.MeScreen;
import com.thanhdatpb.listingguard.api.app.api.MeView;
import com.thanhdatpb.listingguard.api.app.nav.AppNav;
import com.thanhdatpb.listingguard.api.app.nav.AppNavService.NavQuery;
import com.thanhdatpb.listingguard.api.console.workspace.ReviewConsole;
import com.thanhdatpb.listingguard.api.client.Client;
import com.thanhdatpb.listingguard.api.client.ClientRepository;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.ProjectRole;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueService;
import com.thanhdatpb.listingguard.api.workspace.review.ReviewStore;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.MessageSource;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Service;

@Service
@AppWebEnabled
public class AppWebNav {

    public record Link(Coded item, String href, String classicHref) {
    }

    public record Group(Coded item, List<Link> tabs, List<Long> counts) {
    }

    public record Nav(String home, List<Group> groups, MeView.Person viewer, String roleLabel, String project,
                      Map<String, Boolean> screens, String locale, String clientDisplayName) {
    }

    private final MeScreen me;
    private final ClientRepository clients;
    private final Environment environment;
    private final MessageSource messages;
    private final ObjectProvider<QueueService> queue;
    private final ObjectProvider<ReviewConsole> review;
    private final ObjectProvider<ReviewStore> reviewStore;

    public AppWebNav(MeScreen me, Environment environment, MessageSource messages, ObjectProvider<QueueService> queue,
                     ObjectProvider<ReviewConsole> review, ObjectProvider<ReviewStore> reviewStore, ClientRepository clients) {
        this.me = me;
        this.clients = clients;
        this.environment = environment;
        this.messages = messages;
        this.queue = queue;
        this.review = review;
        this.reviewStore = reviewStore;
    }

    public Nav of(Viewer viewer, NavQuery query) {
        String requested = query.project();
        String project = viewer.projects().stream().filter(Viewer.Membership::enabled)
                .map(membership -> membership.id().toString()).filter(id -> id.equals(requested)).findFirst().orElse("all");
        MeView view = me.of(viewer, NavQuery.of(project));
        List<Group> groups = view.nav().groups().stream().map(group -> group(viewer, group, project)).toList();
        List<Link> links = groups.stream().flatMap(group -> group.tabs().stream()).toList();
        AppWebRoutes first = viewer.owner() ? AppWebRoutes.OVERVIEW
                : viewer.has(ProjectRole.LEAD) || viewer.has(ProjectRole.REVIEWER) && !viewer.has(ProjectRole.SELLER)
                        ? AppWebRoutes.REVIEW : AppWebRoutes.LISTINGS;
        String home = links.stream().filter(link -> link.item().code().equals(first.screen().name())).findFirst()
                .or(() -> links.stream().filter(link -> link.href().startsWith("/app/")).findFirst())
                .map(Link::href).orElse(view.nav().home());
        String roleLabel = viewer.owner() || viewer.admin() ? view.viewer().clientRole().label()
                : view.viewer().projects().stream().filter(p -> p.id().toString().equals(project)).map(MeView.Project::role)
                .filter(Objects::nonNull).map(role -> messages.getMessage("app.web.role." + role.code().toLowerCase(java.util.Locale.ROOT), null, viewer.locale()))
                .findFirst().orElseGet(() -> roleLabel(viewer, view));
        var flags = Arrays.stream(AppWebRoutes.values()).collect(Collectors.toMap(AppWebRoutes::code, route -> route.enabled(environment)));
        flags.put("PREVIEW_STUDIO", false);
        flags.put("STYLE_GUIDE", ScreenAccess.appStyleGuide(viewer));
        String clientDisplayName = clients.findById(viewer.clientId()).map(Client::getDisplayName).orElse("");
        return new Nav(home, groups, view.viewer(), roleLabel, project, flags, view.locale(), clientDisplayName);
    }

    private String roleLabel(Viewer viewer, MeView view) {
        if (!viewer.owner() && !viewer.admin()) {
            for (ProjectRole role : List.of(ProjectRole.LEAD, ProjectRole.SELLER, ProjectRole.REVIEWER)) {
                if (viewer.has(role)) {
                    return messages.getMessage("app.web.role." + role.name().toLowerCase(java.util.Locale.ROOT), null, viewer.locale());
                }
            }
        }
        return view.viewer().clientRole().label();
    }

    private Group group(Viewer viewer, AppNav.Group group, String project) {
        List<Link> tabs = group.tabs().stream().map(tab -> {
            AppWebRoutes route = AppWebRoutes.forScreen(tab.item().code());
            String href = tab.href();
            Coded item = label(viewer, tab.item());
            if (route != null && route.enabled(environment)) {
                href = route.path() + ("all".equals(project) ? "" : "?project=" + project);
            }
            return new Link(item, href, tab.href());
        }).toList();
        List<Long> counts = group.badges().stream().map(badge -> count(viewer, badge)).filter(Objects::nonNull).toList();
        return new Group(label(viewer, group.item()), tabs, counts);
    }

    private Coded label(Viewer viewer, Coded item) {
        String key = "app.web.nav." + item.code().toLowerCase(java.util.Locale.ROOT);
        return new Coded(item.code(), messages.getMessage(key, null, item.label(), viewer.locale()));
    }

    private Long count(Viewer viewer, AppNav.Badge badge) {
        if (badge.count() != null) {
            return badge.count().longValue();
        }
        return switch (badge.code()) {
            case AppNav.Badge.OPEN_WORK -> with(queue, service -> (long) service.openFor(viewer.actor()));
            case AppNav.Badge.WAITING_REVIEW -> with(review, service -> {
                var projects = service.reviewable(viewer.actor(), null);
                return projects.isEmpty() ? 0L : with(reviewStore,
                        store -> store.queue(viewer.clientId(), projects, null, null, null, 0, 1).total());
            });
            default -> null;
        };
    }

    private static <T> Long with(ObjectProvider<T> provider, Function<T, Long> read) {
        T service = provider.getIfAvailable();
        return service == null ? null : read.apply(service);
    }
}
