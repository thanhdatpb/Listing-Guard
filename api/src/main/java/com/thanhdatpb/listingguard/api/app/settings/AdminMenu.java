package com.thanhdatpb.listingguard.api.app.settings;

import com.thanhdatpb.listingguard.api.app.AppNavEnabled;
import com.thanhdatpb.listingguard.api.app.ScreenAccess;
import com.thanhdatpb.listingguard.api.app.ScreenId;
import com.thanhdatpb.listingguard.api.app.Viewer;
import com.thanhdatpb.listingguard.api.app.settings.SettingsViews.Tab;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.ProjectRole;
import java.util.List;
import org.springframework.context.MessageSource;
import org.springframework.stereotype.Component;

/**
 * The menu "Quản trị" of an OWNER and an ADMIN (ADR-126): its pages under their headings, in the order they are drawn. The entry of the row, the search of the app
 * and the menu beside the pages are all made from this one list. It gives no right: a page is in it only while {@link ScreenAccess} opens it to the viewer.
 */
@Component
@AppNavEnabled
public class AdminMenu {

    /** @param group the heading the page stands under; null for the first pages, which need none */
    public record Page(ScreenId screen, String group, String label, String href) {
    }

    /** A page and the keys of its words. */
    private record Place(String group, ScreenId screen, String label, String href) {
    }

    private static final String PEOPLE = "admin.group.people";
    private static final String PROJECT = "admin.group.project";
    private static final String RULES = "admin.group.rules";
    private static final String SYSTEM = "admin.group.system";

    private static final List<Place> PLACES = List.of(
            new Place(null, ScreenId.ADMIN_HOME, "admin.nav.home", "/app/admin"),
            new Place(null, ScreenId.QUALITY, "admin.nav.quality", AdminQuality.PAGE),
            new Place(null, ScreenId.REPORT, "app.nav.companyreports", "/app/overview/report"),
            new Place(PEOPLE, ScreenId.PEOPLE, "admin.nav.people", "/app/admin/people"),
            new Place(PEOPLE, ScreenId.PROJECT_MEMBERS, "nav.project.members", "/app/projects/members"),
            new Place(PROJECT, ScreenId.PROJECTS, "admin.nav.projects", "/app/projects"),
            new Place(PROJECT, ScreenId.PROJECT_BRANDS, "nav.project.brands", "/app/projects/brands"),
            new Place(PROJECT, ScreenId.ACCOUNTS, "nav.ws.accounts", "/app/projects/accounts"),
            new Place(PROJECT, ScreenId.IMPORT, "app.nav.import", "/app/import"),
            new Place(RULES, ScreenId.RULE_PROFILE, "admin.nav.rules", "/app/projects/rules"),
            new Place(RULES, ScreenId.WATCHLIST, "nav.watchlist", "/app/projects/watchlist"),
            new Place(RULES, ScreenId.ERROR_HINTS, "app.nav.hints", "/app/projects/hints"),
            new Place(RULES, ScreenId.QUICK_CHECK, "nav.ws.quick", "/app/check"),
            new Place(SYSTEM, ScreenId.TRADEMARK_DATA, "admin.nav.trademark", "/app/admin/trademark-data"),
            new Place(SYSTEM, ScreenId.AUDIT, "workspace.nav.audit", "/app/projects/audit"),
            new Place(SYSTEM, ScreenId.API_KEYS, "nav.keys", "/app/projects/keys"));

    private final ScreenAccess screens;
    private final MessageSource messages;

    public AdminMenu(ScreenAccess screens, MessageSource messages) {
        this.screens = screens;
        this.messages = messages;
    }

    /** The pages of the menu this viewer may open; none for whoever does not administer. */
    public List<Page> pages(Viewer viewer) {
        if (!ScreenAccess.administers(viewer)) {
            return List.of();
        }
        return PLACES.stream().filter(place -> screens.open(viewer, place.screen()) && !elsewhere(viewer, place.screen()))
                .map(place -> new Page(place.screen(), place.group() == null ? null : text(viewer, place.group()), text(viewer, place.label()), place.href())).toList();
    }

    /** The same pages as the menu beside a page draws them. */
    List<Tab> tabs(Viewer viewer, ScreenId current) {
        return pages(viewer).stream().map(page -> new Tab(page.label(), page.href(), page.screen() == current, page.group())).toList();
    }

    /** Pages the row of the app already leads to: the report has an entry of its own for an OWNER, and the import is a button of the list for whoever has the list. */
    private static boolean elsewhere(Viewer viewer, ScreenId screen) {
        return switch (screen) {
            case REPORT -> viewer.owner();
            case IMPORT -> viewer.admin() && (viewer.has(ProjectRole.LEAD) || viewer.has(ProjectRole.SELLER) || viewer.has(ProjectRole.REVIEWER));
            default -> false;
        };
    }

    private String text(Viewer viewer, String key) {
        return messages.getMessage(key, null, viewer.locale());
    }
}
