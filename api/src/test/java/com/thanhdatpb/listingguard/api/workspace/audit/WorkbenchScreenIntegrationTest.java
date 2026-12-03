package com.thanhdatpb.listingguard.api.workspace.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.thanhdatpb.listingguard.api.app.workbench.SidebarView;
import com.thanhdatpb.listingguard.api.app.workbench.WorkbenchScreen;
import com.thanhdatpb.listingguard.api.console.ConsoleUser;
import com.thanhdatpb.listingguard.api.console.workspace.FindingsPanel;
import com.thanhdatpb.listingguard.api.console.workspace.WorkbenchEditorParts;
import com.thanhdatpb.listingguard.api.perf.CountingDataSourceConfig;
import com.thanhdatpb.listingguard.api.perf.QueryCounter;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ExportFormat;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Template;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.Marketplace;
import com.thanhdatpb.listingguard.api.workspace.page.DraftCheckLimiter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.springframework.web.server.ResponseStatusException;

/** ADR-081 §2.5: what the workbench asks. The listings and the watched mark are invented. */
@TestPropertySource(properties = {"listing-guard.workspace.workbench.enabled=true", "listing-guard.workspace.listing-page.enabled=true"})
@Import(CountingDataSourceConfig.class)
class WorkbenchScreenIntegrationTest extends AuditIntegrationBase {

    @Autowired
    WorkbenchScreen screen;

    private Listing add(Team team, SellerAccount shop, Template template, String sku, String title) {
        return insert(team, shop, template, sku, fields(title, "A plain description."), team.adminAccount().getId());
    }

    private static List<String> skus(SidebarView sidebar) {
        return sidebar.rows().stream().map(SidebarView.Row::sku).toList();
    }

    private static List<String> values(WorkbenchScreen.Opened opened) {
        return WorkbenchEditorParts.fields(opened.editor().groups()).stream().map(field -> field.value()).toList();
    }

    @Test
    void theOpenListingItsInputsAndTheStoredAudit() {
        Team team = team();
        SellerAccount shop = etsyShop(team, "Bench");
        Template template = etsyTemplate(team, shop);
        watch(team, "Zorvex");
        add(team, shop, template, "WB-01", "A plain mug");
        Listing two = add(team, shop, template, "WB-02", "A Zorvex mug");
        audit();
        Listing late = add(team, shop, template, "WB-03", "A plain cup");
        ConsoleUser admin = team.admin();

        WorkbenchScreen.Opened opened = screen.open(admin, two.id(), Map.of());

        assertThat(opened.top().sku()).isEqualTo("WB-02");
        assertThat(opened.top().version()).isEqualTo(two.version());
        assertThat(values(opened)).contains("A Zorvex mug");
        assertThat(opened.audit().panel().stale()).isFalse();
        assertThat(opened.audit().panel().groups()).flatExtracting(group -> group.entries()).flatExtracting(entry -> entry.items())
                .anySatisfy(item -> {
                    FindingsPanel.Item finding = (FindingsPanel.Item) item;
                    assertThat(finding.level()).isEqualToIgnoringCase("high");
                    assertThat(finding.mark()).isEqualToIgnoringCase("Zorvex");
                });
        assertThat(opened.editor().marks()).isNotEmpty();
        assertThat(opened.can().edit()).isTrue();
        // never audited is said, not shown as clean
        WorkbenchScreen.Opened unchecked = screen.open(admin, late.id(), Map.of());
        assertThat(unchecked.audit().panel()).isNull();
        assertThat(unchecked.audit().state()).isNotNull();
        assertThat(unchecked.top().auditState().code()).isEqualTo(unchecked.audit().state().code());

        SidebarView sidebar = screen.sidebar(admin, two.id(), Map.of());
        assertThat(skus(sidebar)).containsExactly("WB-01", "WB-02", "WB-03");
        assertThat(sidebar.scope().code()).isEqualTo("list");
        assertThat(sidebar.rows()).filteredOn(SidebarView.Row::current).extracting(SidebarView.Row::sku).containsExactly("WB-02");
        assertThat(sidebar.rows()).extracting(row -> row.risk().code()).last().isEqualTo("none");
        assertThat(sidebar.moreBefore()).isFalse();
        assertThat(sidebar.moreAfter()).isFalse();
        // a filter of the list the person came from narrows the others; the open listing stays
        SidebarView filtered = screen.sidebar(admin, two.id(), Map.of("q", "WB-01"));
        assertThat(skus(filtered)).containsExactly("WB-01", "WB-02");
        assertThat(filtered.query()).contains("q=WB-01");
    }

    @Test
    void anotherClientSeesNothingAndWhoDoesNotEditCanOnlyRead() {
        Team team = team();
        Team other = team();
        SellerAccount shop = etsyShop(team, "Bench");
        Listing listing = add(team, shop, etsyTemplate(team, shop), "WB-10", "A plain mug");

        assertThatThrownBy(() -> screen.open(other.admin(), listing.id(), Map.of())).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> screen.sidebar(other.admin(), listing.id(), Map.of())).isInstanceOf(ResponseStatusException.class);
        assertThat(screen.open(team.member(), listing.id(), Map.of()).can().edit()).isFalse();
        assertThatThrownBy(() -> screen.live(team.member(), listing.id(), Map.of(), "")).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> screen.save(team.member(), listing.id(), listing.version(), Map.of())).isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void theLiveCheckFindsTheMarkInTypedTextAndWritesNothing() {
        Team team = team();
        SellerAccount shop = etsyShop(team, "Bench");
        watch(team, "Zorvex");
        Listing listing = add(team, shop, etsyTemplate(team, shop), "WB-20", "A plain mug");
        ConsoleUser admin = team.admin();
        String title = WorkbenchEditorParts.fields(screen.open(admin, listing.id(), Map.of()).editor().groups()).stream()
                .filter(field -> "A plain mug".equals(field.value())).findFirst().orElseThrow().key();

        WorkbenchScreen.Live live = screen.live(admin, listing.id(), Map.of(title, "A Zorvex mug"), "abc");

        assertThat(live.sig()).isEqualTo("abc");
        assertThat(live.audit().draft()).isTrue();
        assertThat(live.audit().panel().total()).isPositive();
        assertThat(live.marks()).isNotEmpty();
        WorkbenchScreen.Opened after = screen.open(admin, listing.id(), Map.of());
        assertThat(values(after)).contains("A plain mug").doesNotContain("A Zorvex mug");
        assertThat(after.audit().panel()).isNull();
        // a second one inside the gap is refused
        assertThatThrownBy(() -> screen.live(admin, listing.id(), Map.of(), "abc")).isInstanceOf(DraftCheckLimiter.Limited.class);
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
        ConsoleUser lonely = small.admin();
        ConsoleUser busy = big.admin();

        SidebarView middle = screen.sidebar(busy, all.get(30).id(), Map.of());

        assertThat(middle.rows()).hasSize(51);
        assertThat(skus(middle)).startsWith("M-005").endsWith("M-055").contains("M-030");
        assertThat(middle.moreBefore()).isTrue();
        assertThat(middle.moreAfter()).isTrue();
        assertThat(middle.rows().get(0).title()).hasSize(81).endsWith("…");

        // both have asked once, so that what is read once for a person is not counted for one of the two only
        screen.sidebar(lonely, alone.id(), Map.of());

        QueryCounter.Counted<?> few = QueryCounter.count(() -> screen.sidebar(lonely, alone.id(), Map.of()));
        QueryCounter.Counted<?> lots = QueryCounter.count(() -> screen.sidebar(busy, all.get(30).id(), Map.of()));
        assertThat(lots.count()).as(lots.describe()).isEqualTo(few.count()).isLessThanOrEqualTo(6);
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

        SidebarView sidebar = screen.sidebar(team.admin(), first.id(), Map.of("q", "nothing matches"));

        assertThat(sidebar.scope().code()).isEqualTo("family");
        assertThat(skus(sidebar)).containsExactly("SET-1", "SET-1-A", "SET-1-B");
        assertThat(sidebar.rows()).extracting(SidebarView.Row::child).containsExactly(false, true, true);
    }
}
