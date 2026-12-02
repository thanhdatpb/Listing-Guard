package com.thanhdatpb.listingguard.api.app.nav;

import com.thanhdatpb.listingguard.api.app.ScreenId;

/**
 * The {@link AppNav} of a page as its template reads it: with the part of the address that tells apart the pages named {@code workspace}, and the things only HTML
 * needs (the icon, the message around a number).
 */
public record AppMenu(AppNav nav, String section) {

    /** Where the reader is: the entry and, when the page is one of its tabs, the tab. Either may be null. */
    public record Here(String group, String tab) {
    }

    /**
     * The place of a page in this menu: the entry that holds the page as a tab (so a page that moved for this viewer is found where it moved), else the entry the
     * page belongs to by {@link NavPlaces}.
     */
    public Here at(String page) {
        for (AppNav.Group group : nav.groups()) {
            for (AppNav.Tab tab : group.tabs()) {
                if (ScreenId.valueOf(tab.item().code()).isPage(page, section)) {
                    return new Here(group.item().code(), tab.item().code());
                }
            }
        }
        return new Here(NavPlaces.groupOf(page, section).map(NavGroup::name).orElse(null), null);
    }

    public String icon(String group) {
        return NavGroup.valueOf(group).icon();
    }

    /** The message that says the number of a badge. */
    public String countKey(String badge) {
        return switch (badge) {
            case AppNav.Badge.OPEN_WORK -> "nav.ws.queue.count";
            case AppNav.Badge.WAITING_REVIEW -> "lrv.nav.count";
            default -> "lrv.nav.unread";
        };
    }

    /** Whether a number is asked for after the page, so the script that asks is needed. */
    public boolean asksCounts() {
        return nav.groups().stream().anyMatch(group -> group.badges().stream().anyMatch(badge -> badge.countPath() != null));
    }
}
