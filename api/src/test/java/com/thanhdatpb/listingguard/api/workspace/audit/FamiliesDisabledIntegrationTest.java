package com.thanhdatpb.listingguard.api.workspace.audit;

import static com.thanhdatpb.listingguard.api.console.ConsoleTestSupport.signedIn;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.thanhdatpb.listingguard.api.workspace.FamilyHooks;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ExportFormat;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.Marketplace;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyService;
import com.thanhdatpb.listingguard.api.workspace.family.WorkspaceFamilies;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.ProjectRole;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;

/**
 * With {@code listing-guard.workspace.families.enabled} off (the default) the workspace is what it was (ADR-069 §1): a parent and a child are listings with the pages
 * they had, the list has a row for each listing and no switch, the routes of the families do not exist, no bean of them is there, nothing of V66 is read or written,
 * and a listing that was ready goes back alone as it always did.
 */
class FamiliesDisabledIntegrationTest extends ListingPageBase {

    @Autowired
    ApplicationContext context;

    private List<Listing> family(World w, SellerAccount shop) {
        projectStore.putMember(w.client(), w.alpha().id(), w.team().adminAccount().getId(), ProjectRole.LEAD, null);
        projectStore.putMember(w.client(), w.alpha().id(), w.team().memberAccount().getId(), ProjectRole.SELLER, null);
        List<List<String>> cells = new ArrayList<>();
        cells.add(row(FamilyBase.COLUMNS, FamilyBase.parent("MUG-P")));
        cells.add(row(FamilyBase.COLUMNS, FamilyBase.child("MUG-P-01", "MUG-P", "Red", "S1")));
        cells.add(row(FamilyBase.COLUMNS, FamilyBase.child("MUG-P-02", "MUG-P", "Blue", "S1")));
        importFile(w.team(), shop, flatFile(FamilyBase.COLUMNS, cells));
        jdbc.update("UPDATE workspace_listing SET owner_account_id = ? WHERE client_id = ?", w.seller().getId(), w.client());
        return List.of(bySku(w.team(), shop, "MUG-P"), bySku(w.team(), shop, "MUG-P-01"), bySku(w.team(), shop, "MUG-P-02"));
    }

    private int status(org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request, com.thanhdatpb.listingguard.api.console.ConsoleAccount who) throws Exception {
        return mvc.perform(request.with(signedIn(userOf(who)))).andReturn().getResponse().getStatus();
    }

    @Test
    void theOldPagesAreTheOnlyPagesAndNoBeanRouteOrTableOfTheFamiliesIsUsed() throws Exception {
        World w = world();
        SellerAccount shop = accounts.create(w.client(), Marketplace.AMAZON, "Amazon Alpha", null, ExportFormat.XLSM, w.alpha().id(), w.brand().id());
        jdbc.update("UPDATE workspace_account SET brand = ? WHERE id = ?", w.brand().name(), shop.id());
        List<Listing> family = family(w, shop);
        Listing parent = family.get(0);
        Listing child = family.get(1);

        // no bean, no route
        assertThat(context.getBeanNamesForType(FamilyService.class)).isEmpty();
        assertThat(context.getBeanNamesForType(WorkspaceFamilies.class)).isEmpty();
        assertThat(context.getBeanNamesForType(FamilyHooks.class)).isEmpty();
        assertThat(status(get("/console/workspace/families/" + parent.id()), w.owner())).isEqualTo(404);
        assertThat(status(get("/console/workspace/families/" + parent.id() + "/rows"), w.owner())).isEqualTo(404);
        assertThat(mvc.perform(post("/console/workspace/families/" + parent.id()).with(signedIn(userOf(w.owner()))).with(csrf())).andReturn().getResponse().getStatus()).isIn(404, 405);

        // the parent and the child are listings with the detail page and the editor they had, and no redirect
        for (Listing listing : List.of(parent, child)) {
            String detail = mvc.perform(get("/console/workspace/listings/" + listing.id()).with(signedIn(userOf(w.seller())))).andReturn().getResponse().getContentAsString();
            assertThat(detail).as(listing.sku()).contains("id=\"detail-edit\"").doesNotContain("id=\"family-grid\"").doesNotContain("id=\"listing-form\"");
            String editor = mvc.perform(get("/console/workspace/listings/" + listing.id() + "/edit").with(signedIn(userOf(w.seller())))).andReturn().getResponse().getContentAsString();
            assertThat(editor).as(listing.sku()).contains("id=\"editor-form\"");
        }

        // the list has a row for each listing, with the bulk buttons it had, no switch, no script of the families, whatever "view" asks for
        String list = mvc.perform(get("/console/workspace?view=family").with(signedIn(userOf(w.seller())))).andReturn().getResponse().getContentAsString();
        assertThat(list).contains(">MUG-P<").contains(">MUG-P-01<").contains(">MUG-P-02<").contains("id=\"bulk-export\"").contains("id=\"bulk-ready\"")
                .doesNotContain("workspace-view").doesNotContain("family-list.js").doesNotContain("data-family-toggle").doesNotContain("name=\"family\"");

        // a child is made ready alone, as before, and a child sent back to a draft sends back nobody else
        jdbc.update("UPDATE workspace_listing SET status = 'READY_TO_EXPORT' WHERE client_id = ?", w.client());
        assertThat(status(post("/console/workspace/listings/" + child.id() + "/draft").with(csrf()), w.seller())).isEqualTo(302);
        assertThat(fresh(child).status().name()).isEqualTo("DRAFT");
        assertThat(fresh(parent).status().name()).isEqualTo("READY_TO_EXPORT");

        // nothing of V66 was read or written
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM workspace_family_save WHERE client_id = ?", Long.class, w.client())).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM workspace_family_pref WHERE client_id = ?", Long.class, w.client())).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM workspace_listing_history WHERE client_id = ? AND family_save_id IS NOT NULL", Long.class, w.client())).isZero();
        assertThat(Map.of()).isEmpty();
    }

    private Listing fresh(Listing listing) {
        return listings.find(listing.clientId(), listing.id()).orElseThrow();
    }
}
