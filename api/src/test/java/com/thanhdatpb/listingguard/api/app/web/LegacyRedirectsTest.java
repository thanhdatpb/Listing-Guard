package com.thanhdatpb.listingguard.api.app.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Every row of the table of the old Console addresses has a path of its own here, and a row nobody tests fails the last test. */
class LegacyRedirectsTest {

    private static final String ID = "3f2a9c1e-8d4b-4c7a-9e55-0123456789ab";
    private static final Set<String> TESTED = new HashSet<>();

    private static void moves(String path, String query, String row, String location) {
        var moved = LegacyRedirects.of(path, query).orElseThrow();
        assertThat(moved.row().name()).as(path).isEqualTo(row);
        assertThat(moved.location()).as(path).isEqualTo(location);
        TESTED.add(row);
    }

    @Test
    void theHomeAndTheListsAndTheSets() {
        moves("/console", null, "home", "/app");
        moves("/console/", null, "home", "/app");
        moves("/console/workspace/families/export", null, "set-export", "/app/export/sets");
        moves("/console/workspace/families/new", null, "set-new", "/app/listings/new");
        moves("/console/workspace/new", null, "set-new", "/app/listings/new");
        moves("/console/workspace/families/" + ID + "/history/5", null, "set-history", "/app/listings/" + ID + "/history");
        moves("/console/workspace/families/" + ID + "/customize", null, "set-customize", "/app/listings/" + ID + "/customize");
        moves("/console/workspace/families/" + ID + "/add-children", null, "set-add-children", "/app/listings/" + ID + "/add-children");
        moves("/console/workspace/families/" + ID + "/changes", null, "set-changes", "/app/export/changes");
        moves("/console/workspace/families/" + ID, null, "set", "/app/listings/" + ID);
        moves("/console/workspace/families/" + ID + "/rows", null, "set", "/app/listings/" + ID);
        moves("/console/workspace/listings/new", null, "listing-new", "/app/listings/new");
        moves("/console/workspace/listings/" + ID + "/assets/x/file", null, "listing-pictures", "/app/listings/" + ID + "/images");
        moves("/console/workspace/listings/" + ID + "/history", null, "listing-history", "/app/listings/" + ID + "/history");
        moves("/console/workspace/listings/" + ID + "/edit", null, "listing", "/app/listings/" + ID);
        moves("/console/workspace/listings/" + ID, null, "listing", "/app/listings/" + ID);
        moves("/console/workspace", "project=p1&check=NEW_RISK", "list", "/app/listings?project=p1&check=NEW_RISK");
        moves("/console/workspace/", null, "list", "/app/listings");
        moves("/console/workspace/search", "q=mug", "search", "/app/listings");
    }

    @Test
    void theFilesTheReviewAndTheWork() {
        moves("/console/workspace/import", null, "import", "/app/import");
        moves("/console/workspace/import/mapping", null, "import", "/app/import");
        moves("/console/workspace/changes", null, "changes", "/app/export/changes");
        moves("/console/workspace/export", null, "export", "/app/export");
        moves("/console/workspace/review/" + ID, null, "review-set", "/app/review/" + ID);
        moves("/console/workspace/review", null, "review", "/app/review");
        moves("/console/workspace/review/notifications", null, "review", "/app/review");
        moves("/console/review-queue", null, "review", "/app/review");
        moves("/console/workspace/queue/bulk/runs", null, "bulk-fix-runs", "/app/listings/bulk-fix/runs");
        moves("/console/workspace/queue/bulk/runs/" + ID, null, "bulk-fix-runs", "/app/listings/bulk-fix/runs");
        moves("/console/workspace/queue/bulk/" + ID, null, "bulk-fix", "/app/listings/bulk-fix");
        moves("/console/workspace/queue", "project=p1", "queue", "/app/listings?tab=ATTENTION");
        moves("/console/workspace/queue/sets", null, "queue", "/app/listings?tab=ATTENTION");
    }

    @Test
    void theBoardTheSettingsAndTheCheck() {
        moves("/console/workspace/dashboard/report", null, "overview-report", "/app/overview/report");
        moves("/console/report", null, "overview-report", "/app/overview/report");
        moves("/console/workspace/dashboard", "project=p1&days=30", "overview", "/app/overview");
        moves("/console/stats", null, "overview", "/app/overview");
        moves("/console/stats.csv", null, "overview", "/app/overview");
        moves("/console/workspace/audit", null, "audit", "/app/projects/audit");
        moves("/console/workspace/accounts", null, "accounts", "/app/projects/accounts");
        moves("/console/workspace/templates/" + ID + "/requirements", null, "requirements", "/app/projects/requirements");
        moves("/console/project-members", null, "project-members", "/app/projects/members");
        moves("/console/project-brands", null, "project-brands", "/app/projects/brands");
        moves("/console/projects/" + ID + "/nice-classes", null, "project-nice-classes", "/app/projects/nice-classes");
        moves("/console/projects/" + ID + "/sku-patterns", null, "project-sku-patterns", "/app/projects/sku-patterns");
        moves("/console/rule-profile", null, "project-rules", "/app/projects/rules");
        moves("/console/projects", "project=p1", "projects", "/app/projects?project=p1");
        moves("/console/watchlist", null, "watchlist", "/app/projects/watchlist");
        moves("/console/watchlist/export.csv", null, "watchlist", "/app/projects/watchlist");
        moves("/console/api-keys", null, "keys", "/app/projects/keys");
        moves("/console/phrase-screening", null, "check-keywords", "/app/check/keywords");
        moves("/console/history", null, "check-history", "/app/check/history");
        moves("/console/history/phrase/" + ID, null, "check-history", "/app/check/history");
        moves("/console/reaudit", null, "check-reaudit", "/app/check/reaudit");
        moves("/console/check", null, "check", "/app/check");
        moves("/console/check/edit", null, "check", "/app/check");
        moves("/console/bulk", null, "check", "/app/check");
        moves("/console/explain", null, "check", "/app/check");
    }

    @Test
    void thePagesThatHaveNoScreenGoToTheHome() {
        for (String page : new String[] {"/console/start", "/console/readiness", "/console/pod-readiness", "/console/stats/pilot", "/console/stats/pilot.csv",
                "/console/verified-cases", "/console/workbench", "/console/workbench/" + ID, "/console/feedback", "/console/policy-changes", "/console/style-guide",
                "/console/anything-else"}) {
            moves(page, null, "rest", "/app");
        }
    }

    @Test
    void theStaticFilesAndTheAddressesOutsideTheConsoleAreNotMoved() {
        assertThat(LegacyRedirects.of("/console/css/base.css", null)).isEmpty();
        assertThat(LegacyRedirects.of("/console/js/palette.js", null)).isEmpty();
        assertThat(LegacyRedirects.of("/console/vendor/htmx.min.js", null)).isEmpty();
        assertThat(LegacyRedirects.of("/console/bulk.css", null)).isEmpty();
        assertThat(LegacyRedirects.of("/consoles", null)).isEmpty();
        assertThat(LegacyRedirects.of("/app/listings", null)).isEmpty();
        assertThat(LegacyRedirects.of("/login", null)).isEmpty();
    }

    @Test
    void everyRowOfTheTableHasATest() {
        theHomeAndTheListsAndTheSets();
        theFilesTheReviewAndTheWork();
        theBoardTheSettingsAndTheCheck();
        thePagesThatHaveNoScreenGoToTheHome();
        Set<String> rows = new HashSet<>();
        LegacyRedirects.rows().forEach(row -> rows.add(row.name()));
        assertThat(TESTED).containsExactlyInAnyOrderElementsOf(rows);
    }
}
