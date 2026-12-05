package com.thanhdatpb.listingguard.api.app.api;

import java.util.List;
import java.util.function.Predicate;

/** Tab fragment of the future listing view model. Callers resolve flags and viewer grants on the server. */
public record ListingEditorView(List<Tab> tabs) {
    public record Tab(String id, String messageKey, String flag, String permission) {
    }

    private static final String VIEW_LISTING = "VIEW_LISTING";
    public static final List<Tab> PILOT_TABS = List.of(
            new Tab("CONTENT", "app.listingtab.content", "listing-guard.app.listing.tab.content.enabled", VIEW_LISTING),
            new Tab("ASSETS", "app.listingtab.assets", "listing-guard.app.listing.tab.assets.enabled", VIEW_LISTING),
            new Tab("HISTORY", "app.listingtab.history", "listing-guard.app.listing.tab.history.enabled", VIEW_LISTING));

    public ListingEditorView {
        tabs = List.copyOf(tabs);
    }

    public static ListingEditorView of(List<Tab> registry, Predicate<String> enabled, Predicate<String> permitted) {
        return new ListingEditorView(registry.stream()
                .filter(tab -> enabled.test(tab.flag()) && permitted.test(tab.permission()))
                .toList());
    }
}
