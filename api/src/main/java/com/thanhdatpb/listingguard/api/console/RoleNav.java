package com.thanhdatpb.listingguard.api.console;

import java.util.List;

/**
 * The menu of a person with a project role (ADR-075): {@code main} is the short list of the role, in its order; {@code more} is everything else the person may open.
 * An entry is only a convenience: every page asks for the permission again.
 */
public record RoleNav(List<Item> main, List<Item> more) {

    /** What a person mostly does here, read from the client role and the project roles. */
    public enum Profile {
        /** An OWNER, an ADMIN or the lead of a project. */
        LEAD,
        SELLER,
        /** Reviews somewhere and neither sells nor leads anywhere. */
        REVIEWER
    }

    /**
     * @param active    the name a page gives {@code layout :: nav(active)}
     * @param section   for the pages that share the name {@code workspace}: which of them ({@code ConsoleModeAdvice.WorkspaceNav#section()}), else null
     * @param countPath where the number of open work of the entry is asked for after the page, or null
     * @param countKey  the message that says that number, or null
     */
    public record Item(String href, String label, String icon, String active, String section, String countPath, String countKey) {

        public boolean current(String page, String pageSection) {
            return active.equals(page) && (section == null || section.equals(pageSection));
        }
    }

    /** Whether the folded part opens by itself: the page being read is in it. */
    public boolean moreOpen(String page, String pageSection) {
        return more.stream().anyMatch(item -> item.current(page, pageSection));
    }

    /** Whether an entry carries a number of open work, so the script that asks for it is needed. */
    public boolean counts() {
        return main.stream().anyMatch(item -> item.countPath() != null);
    }
}
