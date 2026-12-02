package com.thanhdatpb.listingguard.api.app.api;

import com.thanhdatpb.listingguard.api.app.Coded;
import com.thanhdatpb.listingguard.api.app.nav.AppNav;
import java.util.List;
import java.util.UUID;

/** What a frontend needs first (ADR-080 §1.2.1): who is looking, their menu, what is switched on, the language and the zone. No record of anybody else. */
public record MeView(Person viewer, AppNav nav, Features features, String locale, String timeZone) {

    public record Person(UUID accountId, String email, Coded clientRole, List<Project> projects) {
    }

    /** {@code role} is null for an ADMIN who is not in the project. */
    public record Project(UUID id, String name, String code, boolean enabled, Coded role) {
    }

    /** {@code demoCatalog}: the trademark marks are invented ones, and a frontend says so. */
    public record Features(boolean workQueue, boolean listingReview, boolean dashboards, boolean demoCatalog) {
    }
}
