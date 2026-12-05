package com.thanhdatpb.listingguard.api.app.nav;

import com.thanhdatpb.listingguard.api.app.Coded;
import com.thanhdatpb.listingguard.api.app.ScreenId;
import java.util.List;

/**
 * The menu of one viewer (ADR-080 §3), the same record for the sidebar of a page and for {@code GET /app-api/me}. {@code home} is where the logo leads. Every
 * address of an entry is one {@code ScreenAccess} answers OPEN for.
 */
public record AppNav(String home, List<Group> groups) {

    /** Labels for v3 destinations whose purpose differs from the current Console navigation. */
    public enum V3Label {
        IMPORT("app.nav.import"),
        TRADEMARK("app.nav.trademark"),
        KEYWORD_CHECK("app.nav.keywordcheck"),
        MARKETPLACE_UPDATE("app.nav.marketplaceupdate"),
        COMPANY_REPORTS("app.nav.companyreports");

        private final String messageKey;

        V3Label(String messageKey) {
            this.messageKey = messageKey;
        }

        public String messageKey() {
            return messageKey;
        }
    }

    /** Role identifiers reserved for Preview. Only active grants in Viewer take part in menu assembly. */
    public enum ReservedRole {
        PRODUCT_DESIGN, MARVEL;

        public List<ScreenId> screens() {
            return List.of();
        }

        public AppNav menu() {
            return new AppNav(null, List.of());
        }
    }

    /** A main entry. {@code item.code} is a {@link NavGroup}; {@code href} is the address of its first page; {@code tabs} are its pages, the first included. */
    public record Group(Coded item, String href, List<Badge> badges, List<Tab> tabs) {
        public Group {
            badges = List.copyOf(badges);
            tabs = List.copyOf(tabs);
        }
    }

    /** A page of a group. {@code item.code} is a {@code ScreenId}; {@code section} is the heading it stands under inside a long group, or null. */
    public record Tab(Coded item, String href, Coded section) {
    }

    /**
     * A number beside an entry: either {@code count}, known with the menu, or {@code countPath}, an address that answers it as plain text after the page. The words
     * around the number are the frontend's, chosen by {@code code}.
     */
    public record Badge(String code, Integer count, String countPath) {
        public static final String OPEN_WORK = "OPEN_WORK";
        public static final String WAITING_REVIEW = "WAITING_REVIEW";
        public static final String UNREAD_NOTICES = "UNREAD_NOTICES";
    }

    public AppNav {
        groups = List.copyOf(groups);
    }
}
