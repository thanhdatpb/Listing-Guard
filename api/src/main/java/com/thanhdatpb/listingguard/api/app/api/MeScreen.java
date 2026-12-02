package com.thanhdatpb.listingguard.api.app.api;

import com.thanhdatpb.listingguard.api.app.AppNavEnabled;
import com.thanhdatpb.listingguard.api.app.Coded;
import com.thanhdatpb.listingguard.api.app.ScreenAccess;
import com.thanhdatpb.listingguard.api.app.Viewer;
import com.thanhdatpb.listingguard.api.app.nav.AppNavService;
import com.thanhdatpb.listingguard.api.app.nav.AppNavService.NavQuery;
import com.thanhdatpb.listingguard.api.trademark.TrademarkProperties;
import java.util.Locale;
import org.springframework.context.MessageSource;
import org.springframework.stereotype.Service;

/** Builds the {@link MeView} of a viewer; it knows nothing of HTTP. */
@Service
@AppNavEnabled
public class MeScreen {

    private final AppNavService nav;
    private final ScreenAccess screens;
    private final TrademarkProperties trademark;
    private final MessageSource messages;

    public MeScreen(AppNavService nav, ScreenAccess screens, TrademarkProperties trademark, MessageSource messages) {
        this.nav = nav;
        this.screens = screens;
        this.trademark = trademark;
        this.messages = messages;
    }

    public MeView of(Viewer viewer, NavQuery query) {
        var projects = viewer.projects().stream()
                .map(p -> new MeView.Project(p.id(), p.name(), p.code(), p.enabled(),
                        p.role() == null ? null : coded(viewer, p.role().name(), "project.role." + p.role().name().toLowerCase(Locale.ROOT))))
                .toList();
        var person = new MeView.Person(viewer.accountId(), viewer.email(),
                coded(viewer, viewer.clientRole().name(), "app.role." + viewer.clientRole().name().toLowerCase(Locale.ROOT)), projects);
        var features = new MeView.Features(screens.workQueue(), screens.listingReview(), screens.dashboards(), trademark.demoCatalog());
        return new MeView(person, nav.of(viewer, query), features, viewer.locale().getLanguage(), viewer.zone().getId());
    }

    private Coded coded(Viewer viewer, String code, String key) {
        return new Coded(code, messages.getMessage(key, null, viewer.locale()));
    }
}
