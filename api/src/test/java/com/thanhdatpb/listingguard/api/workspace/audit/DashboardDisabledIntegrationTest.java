package com.thanhdatpb.listingguard.api.workspace.audit;

import static org.assertj.core.api.Assertions.assertThat;

import com.thanhdatpb.listingguard.api.console.BoardNavAdvice;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceExports;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ListingStatus;
import com.thanhdatpb.listingguard.api.workspace.dashboard.DashboardReader;
import com.thanhdatpb.listingguard.api.workspace.dashboard.DashboardRefresher;
import com.thanhdatpb.listingguard.api.workspace.dashboard.DashboardRollupStore;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyExports;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;

/**
 * With the dashboards off (ADR-074: the work queue of ADR-073 is on, the flag of this change is not) nothing of it exists: no bean, no route, nothing of it on a
 * page, and what V71 added stays empty however the workspace is used.
 */
class DashboardDisabledIntegrationTest extends QueueBase {

    @Autowired
    private ApplicationContext context;

    @Test
    void noBeanOfTheChangeExists() {
        for (Class<?> type : List.of(DashboardRollupStore.class, DashboardRefresher.class, DashboardReader.class, BoardNavAdvice.class)) {
            assertThat(context.getBeanNamesForType(type)).as(type.getSimpleName()).isEmpty();
        }
    }

    private String body(com.thanhdatpb.listingguard.api.console.ConsoleAccount who, String path) throws Exception {
        nextRequest();
        return new String(open(who, path).getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);
    }

    @Test
    void theRoutesAreA404AndNoPageSaysAnythingOfThem() throws Exception {
        World w = world();
        for (String path : List.of("/console/workspace/dashboard", "/console/workspace/dashboard?project=" + w.alpha().id(),
                "/console/workspace/dashboard/report")) {
            nextRequest();
            assertThat(status(w.owner(), path)).as(path).isEqualTo(404);
        }
        for (String path : List.of("/console/workspace?lang=vi", "/console/projects/" + w.alpha().id() + "?lang=vi")) {
            assertThat(body(w.owner(), path)).as(path).doesNotContain("/console/workspace/dashboard").doesNotContain("Bảng điều hành")
                    .doesNotContain("dashboard.show-people").doesNotContain("value=\"BLOCKED\"");
        }
        // the word the dashboards filter by is no filter of the list without them, as any word it does not know
        SellerAccount shop = amazonShop(w, "Amazon A");
        family(w, shop, "ZB-SET", 2);
        assertThat(body(w.lead(), "/console/workspace?view=family&check=BLOCKED&lang=vi")).contains("ZB-SET").doesNotContain("value=\"BLOCKED\"");
    }

    @Test
    void whatTheChangeAddedToTheDatabaseStaysEmpty() {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon A");
        List<Listing> family = familyWithAction(w, shop, "ZB-SET", 2);
        settle(shop, ListingStatus.READY_TO_EXPORT);
        UUID client = w.client();
        // a set of a project that asks for a review leaves only with what was approved
        jdbc.update("UPDATE workspace_listing SET status = 'APPROVED', approved_hash = content_hash, approved_at = now() WHERE client_id = ?", client);
        var options = new FamilyExports.Options(FamilyExports.Scope.WHOLE, true, false, "", "", WorkspaceExports.Kind.BULK, WorkspaceExports.Medium.TXT, null,
                false, false, false, null);
        nextRequest();
        var plan = familyExports.plan(actorOf(w.lead()), List.of(family.get(0).id()), options);
        nextRequest();
        familyExports.export(actorOf(w.lead()), List.of(family.get(0).id()), options, plan.preview().exportable());
        audit();

        assertThat(jdbc.queryForObject("SELECT count(*) FROM workspace_export_log WHERE client_id = ?", Long.class, client)).isPositive();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM workspace_export_log WHERE client_id = ? AND (set_count IS NOT NULL OR export_scope IS NOT NULL)",
                Long.class, client)).isZero();
        for (String table : List.of("workspace_dashboard_count", "workspace_dashboard_state", "workspace_dashboard_group", "workspace_dashboard_breakdown",
                "workspace_dashboard_risk")) {
            assertThat(jdbc.queryForObject("SELECT count(*) FROM " + table + " WHERE client_id = ?", Long.class, client)).as(table).isZero();
        }
    }
}
