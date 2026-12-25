package com.thanhdatpb.listingguard.api.app.nav;

import com.thanhdatpb.listingguard.api.app.AppNavEnabled;
import com.thanhdatpb.listingguard.api.app.Coded;
import com.thanhdatpb.listingguard.api.app.ScreenAccess;
import com.thanhdatpb.listingguard.api.app.ScreenId;
import com.thanhdatpb.listingguard.api.app.Viewer;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.ProjectRole;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import org.springframework.context.MessageSource;
import org.springframework.stereotype.Component;

/**
 * Builds the menu of a viewer from the table of ADR-080 §3 and its decisions 2, 3 and 12: the role says which entries and in which order, {@link ScreenAccess}
 * says which pages stand in them, and an entry with no page is left out. It reads only the grants of the request.
 */
@Component
@AppNavEnabled
public class AppNavService {

    /**
     * What the menu keeps of the address of a page: a project chosen there stays in the addresses of the work pages (ADR-075).
     *
     * @param project a project id, {@code all}, or null
     */
    public record NavQuery(String project) {

        public static final NavQuery NONE = new NavQuery(null);

        /** The {@code project} parameter, only when it reads as one; anything else is dropped, never echoed. */
        public static NavQuery of(String text) {
            if (text == null || "all".equals(text)) {
                return new NavQuery(text);
            }
            try {
                return new NavQuery(UUID.fromString(text).toString());
            } catch (IllegalArgumentException e) {
                return NONE;
            }
        }
    }

    /** The pages whose address keeps the chosen project. */
    private static final Set<ScreenId> SCOPED = EnumSet.of(ScreenId.MY_WORK, ScreenId.LISTINGS, ScreenId.EXPORT_CHANGES, ScreenId.REVIEW_QUEUE,
            ScreenId.PROJECT_STATUS, ScreenId.PROJECT_MEMBERS, ScreenId.RULE_PROFILE);

    /** What a person does in the projects, which decides the entries of their work. */
    private enum Work {
        LEAD, SELLER, REVIEWER, NONE
    }

    /** A page that a group may hold, with the message of the heading it stands under, or null. */
    private record Place(ScreenId screen, String sectionKey) {
    }

    private final ScreenAccess screens;
    private final WorkspaceAccess access;
    private final MessageSource messages;

    public AppNavService(ScreenAccess screens, WorkspaceAccess access, MessageSource messages) {
        this.screens = screens;
        this.access = access;
        this.messages = messages;
    }

    public AppNav of(Viewer viewer, NavQuery query) {
        List<NavGroup> order = order(viewer);
        List<AppNav.Group> groups = new ArrayList<>();
        for (NavGroup group : order) {
            List<Place> open = places(viewer, group, order).stream().filter(place -> screens.open(viewer, place.screen())).toList();
            // with the pilot on its report takes the place of the plain one, as in the menus before
            if (open.stream().anyMatch(place -> place.screen() == ScreenId.PILOT_REPORT)) {
                open = open.stream().filter(place -> place.screen() != ScreenId.REPORT).toList();
            }
            if (!open.isEmpty()) {
                groups.add(group(viewer, group, open, query));
            }
        }
        return new AppNav(ScreenId.HOME.path(), groups);
    }

    /** The entries of the role, in their order, before it is known which of them hold a page. */
    private List<NavGroup> order(Viewer viewer) {
        if (viewer.trademarkReviewer()) {
            return List.of(NavGroup.LISTINGS, NavGroup.REVIEW);
        }
        if (viewer.owner()) {
            // decision 2: three entries. The overview of the risk comes with UI-2: until then the boards stand in its place
            return List.of(screens.open(viewer, ScreenId.RISK_OVERVIEW) ? NavGroup.RISK_OVERVIEW : NavGroup.PROJECT_STATUS, NavGroup.COMPANY_ALERTS,
                    NavGroup.ADS, NavGroup.SETTINGS);
        }
        List<NavGroup> order = new ArrayList<>();
        switch (work(viewer)) {
            case LEAD -> order.addAll(List.of(NavGroup.MY_WORK, NavGroup.LISTINGS, NavGroup.ADS, NavGroup.ALERTS, NavGroup.EXPORT, NavGroup.REVIEW, NavGroup.PROJECT_STATUS,
                    NavGroup.SETTINGS));
            case SELLER -> {
                order.addAll(List.of(NavGroup.MY_WORK, NavGroup.LISTINGS, NavGroup.ADS, NavGroup.ALERTS, NavGroup.EXPORT));
                // a seller who also reviews somewhere keeps the way to that work
                if (screens.open(viewer, ScreenId.REVIEW_QUEUE)) {
                    order.add(NavGroup.REVIEW);
                }
            }
            // decision 3: no export
            case REVIEWER -> order.addAll(List.of(NavGroup.REVIEW, NavGroup.LISTINGS, NavGroup.ADS, NavGroup.ALERTS));
            case NONE -> {
                // an ADMIN in no project has no menu of work; a member in no project keeps the way to the list
                if (!viewer.admin()) {
                    order.add(NavGroup.LISTINGS);
                } else {
                    // an ADMIN keeps everything of the ads (ADR-100), also outside every project
                    order.add(NavGroup.ADS);
                }
            }
        }
        if (viewer.admin()) {
            order.add(NavGroup.ADMIN);
        }
        return order;
    }

    private static Work work(Viewer viewer) {
        if (viewer.has(ProjectRole.LEAD)) {
            return Work.LEAD;
        }
        if (viewer.has(ProjectRole.SELLER)) {
            return Work.SELLER;
        }
        return viewer.has(ProjectRole.REVIEWER) ? Work.REVIEWER : Work.NONE;
    }

    /** The pages a group may hold for this viewer. A page whose own entry is not in this menu stands where the reader would look for it. */
    private static List<Place> places(Viewer viewer, NavGroup group, List<NavGroup> order) {
        List<Place> places = new ArrayList<>();
        switch (group) {
            case MY_WORK -> {
                add(places, null, ScreenId.MY_WORK);
                // what a reviewer told a seller is part of their work when the menu has no entry for reviews
                if (!order.contains(NavGroup.REVIEW)) {
                    add(places, null, ScreenId.REVIEW_NOTICES);
                }
            }
            case LISTINGS -> {
                add(places, null, ScreenId.LISTINGS);
                if (viewer.has(ProjectRole.LEAD) || viewer.has(ProjectRole.SELLER)) {
                    add(places, null, ScreenId.LISTING_NEW, ScreenId.IMPORT);
                }
            }
            case ALERTS -> add(places, null, ScreenId.ALERTS);
            case ADS -> add(places, null, ScreenId.ADS);
            case EXPORT -> add(places, null, ScreenId.EXPORT, ScreenId.EXPORT_CHANGES);
            case REVIEW -> add(places, null, ScreenId.REVIEW_QUEUE, ScreenId.REVIEW_NOTICES);
            case PROJECT_STATUS -> add(places, null, ScreenId.PROJECT_STATUS);
            case RISK_OVERVIEW -> add(places, null, ScreenId.RISK_OVERVIEW);
            case COMPANY_ALERTS -> add(places, null, ScreenId.COMPANY_ALERTS);
            case SETTINGS -> settings(places, null, order);
            case ADMIN -> {
                if (!order.contains(NavGroup.SETTINGS)) {
                    settings(places, "app.nav.settings", order);
                }
                add(places, "app.nav.admin.monitor", ScreenId.WATCHLIST, ScreenId.AUDIT, ScreenId.POLICY_CHANGES, ScreenId.CASE_REVIEW);
                add(places, "app.nav.admin.tools", ScreenId.POD, ScreenId.PHRASES);
                add(places, "app.nav.admin.figures", ScreenId.STATS, ScreenId.REPORT, ScreenId.PILOT_REPORT, ScreenId.READINESS);
                add(places, "app.nav.admin.system", ScreenId.API_KEYS, ScreenId.STYLE_GUIDE);
                add(places, "app.nav.labs", ScreenId.QUICK_CHECK);
            }
            case HOME -> {
            }
        }
        return places;
    }

    /** The settings, with the import beside them for a reader whose menu has no entry for listings. */
    private static void settings(List<Place> places, String sectionKey, List<NavGroup> order) {
        add(places, sectionKey, ScreenId.PROJECTS, ScreenId.PROJECT_MEMBERS, ScreenId.PROJECT_BRANDS, ScreenId.ACCOUNTS, ScreenId.RULE_PROFILE, ScreenId.QUALITY,
                ScreenId.ERROR_HINTS);
        if (!order.contains(NavGroup.LISTINGS)) {
            add(places, sectionKey, ScreenId.IMPORT);
        }
    }

    private static void add(List<Place> places, String sectionKey, ScreenId... screens) {
        for (ScreenId screen : screens) {
            places.add(new Place(screen, sectionKey));
        }
    }

    private AppNav.Group group(Viewer viewer, NavGroup group, List<Place> places, NavQuery query) {
        List<AppNav.Tab> tabs = places.stream()
                .map(place -> new AppNav.Tab(coded(viewer, place.screen().name(), place.screen().labelKey()), href(place.screen(), query),
                        place.sectionKey() == null ? null : coded(viewer, sectionCode(place.sectionKey()), place.sectionKey())))
                .toList();
        return new AppNav.Group(coded(viewer, group.name(), group.labelKey()), tabs.get(0).href(), badges(viewer, places), tabs);
    }

    private List<AppNav.Badge> badges(Viewer viewer, List<Place> places) {
        List<AppNav.Badge> badges = new ArrayList<>();
        for (Place place : places) {
            if (place.screen() == ScreenId.MY_WORK) {
                badges.add(new AppNav.Badge(AppNav.Badge.OPEN_WORK, null, ScreenId.MY_WORK.path() + "/badge"));
            } else if (place.screen() == ScreenId.REVIEW_QUEUE) {
                badges.add(new AppNav.Badge(AppNav.Badge.WAITING_REVIEW, null, ScreenId.REVIEW_QUEUE.path() + "/badge"));
            } else if (place.screen() == ScreenId.REVIEW_NOTICES) {
                int unread = access.projects().unreadNotices(viewer.actor());
                if (unread > 0) {
                    badges.add(new AppNav.Badge(AppNav.Badge.UNREAD_NOTICES, unread, null));
                }
            }
        }
        return badges;
    }

    /** The stable name of a heading: the last word of its message. */
    private static String sectionCode(String key) {
        return key.substring(key.lastIndexOf('.') + 1).toUpperCase(Locale.ROOT);
    }

    private static String href(ScreenId screen, NavQuery query) {
        return query.project() == null || !SCOPED.contains(screen) ? screen.path() : screen.path() + "?project=" + query.project();
    }

    private Coded coded(Viewer viewer, String code, String key) {
        return new Coded(code, messages.getMessage(key, null, viewer.locale()));
    }
}
