package com.thanhdatpb.listingguard.api.workspace.audit;

import static org.assertj.core.api.Assertions.assertThat;

import com.thanhdatpb.listingguard.api.app.workbench.SidebarView;
import com.thanhdatpb.listingguard.api.app.workbench.WorkbenchScreen;
import com.thanhdatpb.listingguard.api.app.workbench.WorkbenchView;
import com.thanhdatpb.listingguard.api.perf.CountingDataSourceConfig;
import com.thanhdatpb.listingguard.api.perf.QueryCounter;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ExportFormat;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.ListingFilter;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Template;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.Marketplace;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;

/** ADR-081 §2.5: what the workbench asks. The listings and the watched mark are invented. */
@TestPropertySource(properties = "listing-guard.workspace.workbench.enabled=true")
@Import(CountingDataSourceConfig.class)
class WorkbenchScreenIntegrationTest extends AuditIntegrationBase {

    @Autowired
    WorkbenchScreen screen;
    @Autowired
    WorkspaceAccess access;

    private Listing add(Team team, SellerAccount shop, Template template, String sku, String title) {
        return insert(team, shop, template, sku, fields(title, "A plain description."), team.adminAccount().getId());
    }

    private static List<String> skus(SidebarView sidebar) {
        return sidebar.rows().stream().map(SidebarView.Row::sku).toList();
    }

    @Test
    void theOpenListingItsColumnsAndTheStoredAudit() {
        Team team = team();
        SellerAccount shop = etsyShop(team, "Bench");
        Template template = etsyTemplate(team, shop);
        watch(team, "Zorvex");
        Listing one = add(team, shop, template, "WB-01", "A plain mug");
        Listing two = add(team, shop, template, "WB-02", "A Zorvex mug");
        audit();
        Listing late = add(team, shop, template, "WB-03", "A plain cup");
        Actor admin = access.actor(team.admin()).orElseThrow();

        WorkbenchView view = screen.screen(admin, two.id()).orElseThrow();

        assertThat(view.listing().sku()).isEqualTo("WB-02");
        assertThat(view.columns()).anySatisfy(block -> assertThat(block.value()).isEqualTo("A Zorvex mug"));
        assertThat(view.columns()).allSatisfy(block -> assertThat(block.toString()).doesNotContain("Zorvex"));
        assertThat(view.audit().stale()).isFalse();
        assertThat(view.audit().findings()).first().satisfies(finding -> {
            assertThat(finding.level().code()).isEqualTo("high");
            assertThat(finding.mark()).isEqualToIgnoringCase("Zorvex");
        });
        assertThat(view.can().edit()).isTrue();
        // never audited is said, not shown as clean
        WorkbenchView unchecked = screen.screen(admin, late.id()).orElseThrow();
        assertThat(unchecked.audit().state().code()).isEqualTo("none");
        assertThat(unchecked.audit().findings()).isEmpty();

        SidebarView sidebar = screen.sidebar(admin, two.id(), ListingFilter.none(), null).orElseThrow();
        assertThat(skus(sidebar)).containsExactly("WB-01", "WB-02", "WB-03");
        assertThat(sidebar.scope().code()).isEqualTo("list");
        assertThat(sidebar.rows()).filteredOn(SidebarView.Row::current).extracting(SidebarView.Row::sku).containsExactly("WB-02");
        assertThat(sidebar.rows()).extracting(row -> row.risk().code()).last().isEqualTo("none");
        assertThat(sidebar.moreBefore()).isFalse();
        assertThat(sidebar.moreAfter()).isFalse();
        // a filter of the list the person came from narrows the others; the open listing stays
        SidebarView filtered = screen.sidebar(admin, two.id(), new ListingFilter(null, null, null, null, false, "WB-01"), null).orElseThrow();
        assertThat(skus(filtered)).containsExactly("WB-01", "WB-02");
        assertThat(one.sku()).isEqualTo("WB-01");
    }

    @Test
    void anotherClientSeesNothingAndWhoDoesNotEditIsToldSo() {
        Team team = team();
        Team other = team();
        SellerAccount shop = etsyShop(team, "Bench");
        Listing listing = add(team, shop, etsyTemplate(team, shop), "WB-10", "A plain mug");
        Actor stranger = access.actor(other.admin()).orElseThrow();

        assertThat(screen.screen(stranger, listing.id())).isEmpty();
        assertThat(screen.sidebar(stranger, listing.id(), ListingFilter.none(), null)).isEmpty();
        assertThat(screen.screen(access.actor(team.member()).orElseThrow(), listing.id()).orElseThrow().can().edit()).isFalse();
    }

    @Test
    void theWindowHolds25OnEachSideAndTheStatementsDoNotGrowWithTheRows() throws Exception {
        Team small = team();
        SellerAccount one = etsyShop(small, "Small");
        Listing alone = add(small, one, etsyTemplate(small, one), "S-001", "A plain mug");
        Team big = team();
        SellerAccount many = etsyShop(big, "Many");
        Template template = etsyTemplate(big, many);
        List<Listing> all = new ArrayList<>();
        for (int i = 0; i < 60; i++) {
            all.add(add(big, many, template, String.format("M-%03d", i), "A plain mug number " + i + " " + "x".repeat(100)));
        }
        audit();
        Actor lonely = access.actor(small.admin()).orElseThrow();
        Actor busy = access.actor(big.admin()).orElseThrow();

        SidebarView middle = screen.sidebar(busy, all.get(30).id(), ListingFilter.none(), null).orElseThrow();

        assertThat(middle.rows()).hasSize(51);
        assertThat(skus(middle)).startsWith("M-005").endsWith("M-055").contains("M-030");
        assertThat(middle.moreBefore()).isTrue();
        assertThat(middle.moreAfter()).isTrue();
        assertThat(middle.rows().get(0).title()).hasSize(81).endsWith("…");

        QueryCounter.Counted<?> few = QueryCounter.count(() -> screen.sidebar(lonely, alone.id(), ListingFilter.none(), null));
        QueryCounter.Counted<?> lots = QueryCounter.count(() -> screen.sidebar(busy, all.get(30).id(), ListingFilter.none(), null));
        assertThat(lots.count()).as(lots.describe()).isEqualTo(few.count()).isLessThanOrEqualTo(6);
        QueryCounter.Counted<?> opened = QueryCounter.count(() -> screen.screen(busy, all.get(30).id()));
        assertThat(opened.count()).as(opened.describe()).isLessThanOrEqualTo(12);
    }

    @Test
    void theRowsOfAnAmazonSetAreItsSidebar() {
        Team team = team();
        SellerAccount shop = accounts.create(team.client().getId(), Marketplace.AMAZON, "Sets", null, ExportFormat.XLSM);
        Template template = etsyTemplate(team, shop);
        Listing parent = add(team, shop, template, "SET-1", "A set");
        Listing first = add(team, shop, template, "SET-1-A", "A child");
        Listing second = add(team, shop, template, "SET-1-B", "Another child");
        add(team, shop, template, "ALONE", "Not in the set");
        jdbc.update("UPDATE workspace_listing SET role = 'PARENT' WHERE id = ?", parent.id());
        jdbc.update("UPDATE workspace_listing SET role = 'CHILD', parent_sku = 'SET-1' WHERE id IN (?, ?)", first.id(), second.id());
        Actor admin = access.actor(team.admin()).orElseThrow();

        SidebarView sidebar = screen.sidebar(admin, first.id(), new ListingFilter(null, null, null, null, false, "nothing matches"), null).orElseThrow();

        assertThat(sidebar.scope().code()).isEqualTo("family");
        assertThat(skus(sidebar)).containsExactly("SET-1", "SET-1-A", "SET-1-B");
    }
}
