package com.thanhdatpb.listingguard.api.app.web;

import com.thanhdatpb.listingguard.api.app.Coded;
import com.thanhdatpb.listingguard.api.app.ScreenAccess;
import com.thanhdatpb.listingguard.api.app.ScreenId;
import com.thanhdatpb.listingguard.api.app.Viewer;
import com.thanhdatpb.listingguard.api.app.api.MeScreen;
import com.thanhdatpb.listingguard.api.app.api.MeView;
import com.thanhdatpb.listingguard.api.app.designcheck.DesignHandoffScreen;
import com.thanhdatpb.listingguard.api.app.listings.ListingIndexScreen;
import com.thanhdatpb.listingguard.api.app.listings.ListingPreviewScreen;
import com.thanhdatpb.listingguard.api.app.settings.AdminMenu;
import com.thanhdatpb.listingguard.api.app.trademark.TrademarkScreen;
import com.thanhdatpb.listingguard.api.app.nav.AppNav;
import com.thanhdatpb.listingguard.api.app.nav.AppNavService.NavQuery;
import com.thanhdatpb.listingguard.api.console.workspace.ReviewConsole;
import com.thanhdatpb.listingguard.api.client.ClientRepository;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectAccess;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.ProjectRole;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueService;
import com.thanhdatpb.listingguard.api.workspace.review.ReviewStore;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.MessageSource;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Service;

/**
 * What the shell of {@code /app} draws around a screen (ADR-083): the menu by role of ADR-084, the project picker, the person's name and the flags of the
 * screens. The menu here is the one of the React shell, in the order of the sketches of the third version; the sidebar of the Thymeleaf pages
 * ({@code AppNavService}, ADR-080) keeps its own. An entry that has no React screen leads to the page of the console that serves it.
 */
@Service
@AppWebEnabled
public class AppWebNav {

    public record Link(Coded item, String href) {
    }

    /**
     * One entry of the menu. The row draws the first of its {@code tabs} and the search finds them all.
     *
     * @param under addresses that belong to the entry without a link of their own, each with what stands below it (the export under the list of a lead): the shell
     *              opens them and marks the entry. It is no right: the server answers for every page
     */
    public record Group(Coded item, List<Link> tabs, List<Long> counts, List<String> under) {
    }

    /** {@code displayName} is the name of the account's person (V82), empty when none was given: the shell then writes the e-mail address's first letter. */
    public record Nav(String home, List<Group> groups, MeView.Person viewer, String roleLabel, String project,
                      Map<String, Boolean> screens, String locale, String clientDisplayName, String displayName) {
    }

    /** The entries of the menu, by the name of their group. */
    private static final String PROJECT_STATUS = "PROJECT_STATUS";
    private static final String REVIEW = "REVIEW";
    private static final String LISTINGS = "LISTINGS";
    private static final String TRADEMARK = "TRADEMARK";
    private static final String PHRASES = "PHRASES";
    private static final String EXPORT = "EXPORT";
    private static final String SETTINGS = "SETTINGS";
    private static final String AUDIT = "AUDIT";
    private static final String ADS = "ADS";
    private static final String DESIGN_CHECK = "DESIGN_CHECK";
    private static final String REPORT = "REPORT";
    private static final String ADMIN = "ADMIN";

    private final MeScreen me;
    private final ClientRepository clients;
    private final Environment environment;
    private final MessageSource messages;
    private final ObjectProvider<QueueService> queue;
    private final ObjectProvider<ReviewConsole> review;
    private final ObjectProvider<ReviewStore> reviewStore;
    private final ObjectProvider<ListingIndexScreen> listings;
    private final ScreenAccess screens;
    private final WorkspaceAccess access;
    @org.springframework.beans.factory.annotation.Value("${listing-guard.app.trademark.enabled:false}")
    private boolean trademarkEnabled;

    private final ObjectProvider<TrademarkScreen> trademarks;
    private final ObjectProvider<ListingPreviewScreen> previews;
    private final ObjectProvider<DesignHandoffScreen> designs;
    private final AdminMenu administration;

    public AppWebNav(MeScreen me, Environment environment, MessageSource messages, ObjectProvider<QueueService> queue,
                     ObjectProvider<ReviewConsole> review, ObjectProvider<ReviewStore> reviewStore, ClientRepository clients,
                     ObjectProvider<ListingIndexScreen> listings, ScreenAccess screens, WorkspaceAccess access,
                     ObjectProvider<TrademarkScreen> trademarks, ObjectProvider<ListingPreviewScreen> previews, ObjectProvider<DesignHandoffScreen> designs,
                     AdminMenu administration) {
        this.administration = administration;
        this.trademarks = trademarks;
        this.previews = previews;
        this.designs = designs;
        this.me = me;
        this.clients = clients;
        this.environment = environment;
        this.messages = messages;
        this.queue = queue;
        this.review = review;
        this.reviewStore = reviewStore;
        this.listings = listings;
        this.screens = screens;
        this.access = access;
    }

    public Nav of(Viewer viewer, NavQuery query) {
        String requested = query.project() != null ? query.project() : remembered(viewer);
        String project = viewer.projects().stream().filter(Viewer.Membership::enabled)
                .map(membership -> membership.id().toString()).filter(id -> id.equals(requested)).findFirst().orElse("all");
        MeView view = me.of(viewer, NavQuery.of(project));
        List<Group> groups = menu(viewer, view, project);
        List<Link> links = groups.stream().flatMap(group -> group.tabs().stream()).toList();
        AppWebRoutes first = viewer.owner() ? AppWebRoutes.OVERVIEW
                : viewer.has(ProjectRole.LEAD) || viewer.has(ProjectRole.REVIEWER) && !viewer.has(ProjectRole.SELLER)
                        ? AppWebRoutes.REVIEW : AppWebRoutes.LISTINGS;
        String firstCode = viewer.trademarkReviewer() ? TRADEMARK : viewer.designerOnly() ? DESIGN_CHECK : first.screen().name();
        String home = links.stream().filter(link -> link.item().code().equals(firstCode)).findFirst()
                // an ADMIN with no work of their own in a project and an OWNER without a project start with what waits for them (ADR-126)
                .or(() -> links.stream().filter(link -> link.item().code().equals(ScreenId.ADMIN_HOME.name())).findFirst())
                .or(() -> links.stream().filter(link -> link.href().startsWith("/app/")).findFirst())
                .map(Link::href).orElse(view.nav().home());
        String roleLabel = viewer.owner() || viewer.admin() || viewer.trademarkReviewer() ? view.viewer().clientRole().label()
                : view.viewer().projects().stream().filter(p -> p.id().toString().equals(project)).map(MeView.Project::role)
                .filter(Objects::nonNull).map(role -> messages.getMessage("app.web.role." + role.code().toLowerCase(Locale.ROOT), null, viewer.locale()))
                .findFirst().orElseGet(() -> roleLabel(viewer, view));
        Map<String, Boolean> flags = new java.util.HashMap<>();
        flags.put("PREVIEW_STUDIO", previews.getIfAvailable() != null);
        flags.put("TRADEMARK_OFF", viewer.owner() && (!trademarkEnabled || trademarks.getIfAvailable() == null));
        flags.put("STYLE_GUIDE", ScreenAccess.appStyleGuide(viewer));
        // ADR-111: the shell of a person who only checks designs has no search and no project picker, which would lead to nothing of theirs
        flags.put("DESIGN_ONLY", viewer.designerOnly());
        // ADR-124: "Listing" asks for the designs given to the person only when there can be any
        DesignHandoffScreen given = designs.getIfAvailable();
        flags.put("DESIGNS_GIVEN", given != null && given.receives(viewer));
        // The notices of the review are for whoever sends as much as for whoever reviews: no tab of a role leads there, the personal menu does.
        ReviewConsole reviewing = review.getIfAvailable();
        flags.put("NOTIFICATIONS", !viewer.trademarkReviewer() && reviewing != null && reviewing.anyRequired(viewer.actor()));
        var names = clients.consoleNames(viewer.clientId(), viewer.email());
        String clientDisplayName = names.map(ClientRepository.ConsoleNames::getClientName).orElse("");
        String displayName = names.map(ClientRepository.ConsoleNames::getAccountName).filter(name -> !name.isBlank()).orElse("");
        return new Nav(home, groups, view.viewer(), roleLabel, project, flags, view.locale(), clientDisplayName, displayName);
    }

    /** The project the person left last, for a request that names none: the picker keeps it per account (ADR-066). */
    private String remembered(Viewer viewer) {
        ProjectAccess rules = access.projects();
        if (rules == null) {
            return null;
        }
        UUID chosen = rules.scope(viewer.actor(), null).selected();
        return chosen == null ? null : chosen.toString();
    }

    private String roleLabel(Viewer viewer, MeView view) {
        if (!viewer.owner() && !viewer.admin()) {
            for (ProjectRole role : List.of(ProjectRole.LEAD, ProjectRole.SELLER, ProjectRole.REVIEWER)) {
                if (viewer.has(role)) {
                    return messages.getMessage("app.web.role." + role.name().toLowerCase(Locale.ROOT), null, viewer.locale());
                }
            }
            if (viewer.designer()) {
                return messages.getMessage("app.web.role.designer", null, viewer.locale());
            }
        }
        return view.viewer().clientRole().label();
    }

    // ------------------------------------------------------------------ the menu

    /** The entries of the role, in the order of the sketches. A person with several roles has the first that fits: owner, lead, seller, reviewer. */
    private List<String> order(Viewer viewer) {
        if (viewer.designerOnly()) {
            // ADR-111: a person who only checks designs has that one entry
            return List.of(DESIGN_CHECK);
        }
        if (viewer.trademarkReviewer()) {
            return List.of(TRADEMARK, LISTINGS, REVIEW, AUDIT);
        }
        // "Kiểm thiết kế" is in the menu only while it is on and open to the viewer (an OWNER, an ADMIN, a LEAD, or a DESIGNER somewhere)
        if (viewer.owner()) {
            return List.of(PROJECT_STATUS, TRADEMARK, DESIGN_CHECK, ADS, REPORT);
        }
        if (viewer.has(ProjectRole.LEAD)) {
            // an ADMIN has the settings in their menu "Quản trị"
            return viewer.admin() ? List.of(PROJECT_STATUS, REVIEW, LISTINGS, DESIGN_CHECK, ADS, TRADEMARK)
                    : List.of(PROJECT_STATUS, REVIEW, LISTINGS, DESIGN_CHECK, ADS, TRADEMARK, SETTINGS);
        }
        if (viewer.has(ProjectRole.SELLER)) {
            // a seller who also reviews somewhere keeps the way to that work
            return viewer.has(ProjectRole.REVIEWER) ? List.of(LISTINGS, ADS, TRADEMARK, PHRASES, EXPORT, REVIEW, DESIGN_CHECK)
                    : List.of(LISTINGS, ADS, TRADEMARK, PHRASES, EXPORT, DESIGN_CHECK);
        }
        if (viewer.has(ProjectRole.REVIEWER)) {
            return List.of(REVIEW, LISTINGS, ADS, DESIGN_CHECK);
        }
        return viewer.admin() ? List.of(ADS, DESIGN_CHECK) : List.of(LISTINGS);
    }

    private List<Group> menu(Viewer viewer, MeView view, String project) {
        Map<String, AppNav.Tab> tabs = new LinkedHashMap<>();
        view.nav().groups().forEach(group -> group.tabs().forEach(tab -> tabs.putIfAbsent(tab.item().code(), tab)));
        List<Group> menu = new ArrayList<>();
        for (String entry : order(viewer)) {
            Group group = entry(viewer, entry, tabs, view, project);
            if (group != null) {
                menu.add(group);
            }
        }
        if (ScreenAccess.administers(viewer)) {
            menu.add(administration(viewer));
        }
        return placed(menu);
    }

    /** Leaves an address in one entry only: the one that links to it, else the first that holds it. */
    private static List<Group> placed(List<Group> menu) {
        Set<String> taken = new HashSet<>();
        menu.forEach(group -> group.tabs().forEach(tab -> taken.add(tab.href().split("\\?")[0])));
        return menu.stream().map(group -> new Group(group.item(), group.tabs(), group.counts(), group.under().stream().filter(taken::add).toList())).toList();
    }

    /** The pages of the app that are reached from inside an entry: the row has one link an entry, so without this they would not open. */
    private List<String> under(Viewer viewer, String entry) {
        return switch (entry) {
            case LISTINGS -> files(viewer);
            // an owner has no entry for the listings: the numbers of the overview lead to them
            case PROJECT_STATUS -> {
                List<String> pages = new ArrayList<>();
                if (viewer.owner()) {
                    pages.add(AppWebRoutes.LISTINGS.path());
                    pages.addAll(files(viewer));
                }
                yield pages;
            }
            case SETTINGS -> List.of(AppWebRoutes.PROJECTS.path());
            default -> List.of();
        };
    }

    /** The import of whoever may import and the export of whoever takes listings out: a person who only reviews does not (ADR-080, decision 3). */
    private List<String> files(Viewer viewer) {
        List<String> pages = new ArrayList<>();
        if (screens.open(viewer, ScreenId.IMPORT)) {
            pages.add(AppWebRoutes.IMPORT.path());
        }
        if (viewer.owner() || viewer.admin() || viewer.has(ProjectRole.LEAD) || viewer.has(ProjectRole.SELLER)) {
            pages.add(AppWebRoutes.EXPORT.path());
        }
        return pages;
    }

    private static String scoped(String address, String project) {
        return "all".equals(project) ? address : address + (address.contains("?") ? "&" : "?") + "project=" + project;
    }

    /** One entry of the menu: a page of the viewer's menu of the console, or a page of the console the entry leads to until it has a screen of its own. */
    private Group entry(Viewer viewer, String entry, Map<String, AppNav.Tab> tabs, MeView view, String project) {
        Link link = switch (entry) {
            case PROJECT_STATUS -> link(viewer, tabs.get(ScreenId.PROJECT_STATUS.name()), project, "app.web.nav.overview");
            case REVIEW -> link(viewer, tabs.get(ScreenId.REVIEW_QUEUE.name()), project, "app.web.nav.review");
            case LISTINGS -> link(viewer, tabs.get(ScreenId.LISTINGS.name()), project, "app.web.nav.listings");
            case EXPORT -> link(viewer, tabs.get(ScreenId.EXPORT.name()), project, "app.web.nav.export");
            case SETTINGS -> link(viewer, settings(tabs), project, "app.nav.settings");
            // there only while the module is switched on: without it no page of the menu holds the screen
            case ADS -> link(viewer, tabs.get(ScreenId.ADS.name()), project, "app.web.nav.ads");
            // the trademark entry is the listings that have a trademark finding to look at, until the screen of the alerts is built (ADR-077)
            case TRADEMARK -> trademark(viewer, project);
            case PHRASES -> screens.open(viewer, ScreenId.PHRASES) ? quickCheck(viewer) : null;
            case AUDIT -> screens.open(viewer, ScreenId.AUDIT)
                    ? new Link(new Coded(AUDIT, messages.getMessage("workspace.audit.history", null, viewer.locale())),
                            scoped(AppWebRoutes.PROJECTS.path() + "/audit", project)) : null;
            case REPORT -> screens.open(viewer, ScreenId.REPORT) ? report(viewer, entry) : null;
            // ADR-111: the screen has its own list of projects, so the menu's project is not put on it; for a seller it is the designs they were given (ADR-124)
            case DESIGN_CHECK -> screens.open(viewer, ScreenId.DESIGN_CHECK)
                    ? new Link(new Coded(DESIGN_CHECK, messages.getMessage(ScreenAccess.checksDesigns(viewer) ? "app.nav.designcheck" : "app.nav.designs_given", null,
                            viewer.locale())), AppWebRoutes.DESIGN_CHECK.path()) : null;
            default -> null;
        };
        if (link == null) {
            return null;
        }
        return new Group(new Coded(entry, link.item().label()), List.of(link), counts(viewer, entry, view), under(viewer, entry));
    }

    /** The first page of the settings the viewer may open. */
    private static AppNav.Tab settings(Map<String, AppNav.Tab> tabs) {
        for (ScreenId screen : List.of(ScreenId.PROJECTS, ScreenId.PROJECT_MEMBERS, ScreenId.PROJECT_BRANDS, ScreenId.ACCOUNTS, ScreenId.RULE_PROFILE)) {
            if (tabs.containsKey(screen.name())) {
                return tabs.get(screen.name());
            }
        }
        return null;
    }

    /** The alerts by mark (ADR-086). */
    private Link trademark(Viewer viewer, String project) {
        if (!viewer.owner() && (!trademarkEnabled || trademarks.getIfAvailable() == null)) {
            return null;
        }
        String label = messages.getMessage("app.nav.trademark", null, viewer.locale());
        String href = AppWebRoutes.TRADEMARK.path() + ("all".equals(project) ? "" : "?project=" + project);
        return new Link(new Coded(TRADEMARK, label), href);
    }

    /** "Kiểm từ khóa" (ADR-086): the entry of the sketches opens the keyword tab of the check screen. */
    private Link quickCheck(Viewer viewer) {
        String label = messages.getMessage("app.nav.keywordcheck", null, viewer.locale());
        return new Link(new Coded(PHRASES, label), AppWebRoutes.CHECK.path() + "/keywords");
    }

    /** The report of the company is a page of "Tổng quan" (ADR-084). */
    private Link report(Viewer viewer, String code) {
        return new Link(new Coded(code, messages.getMessage("app.nav.companyreports", null, viewer.locale())),
                AppWebRoutes.OVERVIEW.path() + "/report");
    }

    private Link link(Viewer viewer, AppNav.Tab tab, String project, String key) {
        if (tab == null) {
            return null;
        }
        AppWebRoutes route = AppWebRoutes.forScreen(tab.item().code());
        String scope = "all".equals(project) ? "" : "?project=" + project;
        // the people and the brands of a project are pages of "Cài đặt · Dự án" under the screen of the projects
        String page = switch (tab.item().code()) {
            case "PROJECT_MEMBERS" -> "/members";
            case "PROJECT_BRANDS" -> "/brands";
            case "RULE_PROFILE" -> "/rules";
            case "ACCOUNTS" -> "/accounts";
            default -> null;
        };
        String href = route != null ? route.path() + scope
                : page != null ? AppWebRoutes.PROJECTS.path() + page + scope : tab.href();
        return new Link(new Coded(tab.item().code(), messages.getMessage(key, null, tab.item().label(), viewer.locale())), href);
    }

    private List<Long> counts(Viewer viewer, String entry, MeView view) {
        List<Long> counts = new ArrayList<>();
        if (LISTINGS.equals(entry)) {
            Long open = with(listings, screen -> screen.attentionCount(viewer));
            if (open != null) {
                counts.add(open);
            }
        } else if (TRADEMARK.equals(entry)) {
            Long now = !trademarkEnabled ? null : with(trademarks, screen -> (long) screen.fixNowCount(viewer));
            if (now != null) {
                counts.add(now);
            }
        } else if (DESIGN_CHECK.equals(entry)) {
            Long waiting = with(designs, screen -> screen.waiting(viewer));
            if (waiting != null) {
                counts.add(waiting);
            }
        } else if (REVIEW.equals(entry)) {
            view.nav().groups().stream().filter(group -> group.item().code().equals(REVIEW)).flatMap(group -> group.badges().stream())
                    .map(badge -> count(viewer, badge)).filter(Objects::nonNull).forEach(counts::add);
        }
        return counts;
    }

    /** "Quản trị" (ADR-126): one entry of the row. Its pages have a menu of their own beside them, and each keeps its own project, so the menu's is not put on them. */
    private Group administration(Viewer viewer) {
        Coded entry = new Coded(ADMIN, messages.getMessage("app.nav.admin", null, viewer.locale()));
        List<Link> pages = administration.pages(viewer).stream().map(page -> new Link(new Coded(page.screen().name(),
                // the search shows the pages of every entry in one list, where the overview of the projects has the word "Tổng quan" already
                page.screen() == ScreenId.ADMIN_HOME ? entry.label() : page.label()), page.href())).toList();
        // an ADMIN who is in no project has no entry for the listings and the board: the pages of administration lead to them
        List<String> under = new ArrayList<>(List.of(AppWebRoutes.LISTINGS.path()));
        under.addAll(files(viewer));
        under.add(AppWebRoutes.OVERVIEW.path());
        return new Group(entry, pages, List.of(), under);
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
