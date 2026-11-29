package com.thanhdatpb.listingguard.api.workspace.audit;

import static com.thanhdatpb.listingguard.api.console.ConsoleTestSupport.signedIn;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.thanhdatpb.listingguard.api.console.ConsoleAccount;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ExportFormat;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.Marketplace;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.ProjectRole;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;

/**
 * Which listings the unified page takes (ADR-068 §2): an Etsy listing and an Amazon listing without a parent. An Amazon parent and an Amazon child keep the pages
 * they had (the detail page and the editor) until the page of a set exists. The Etsy blocks of the page: the options a column holds and the "copy each item" panel.
 */
class ListingPageEligibilityIntegrationTest extends ListingPageBase {

    private String page(ConsoleAccount who, String path) throws Exception {
        MvcResult result = mvc.perform(get(path).with(signedIn(userOf(who)))).andReturn();
        assertThat(result.getResponse().getStatus()).as(path).isEqualTo(200);
        return result.getResponse().getContentAsString();
    }

    @Test
    void anAmazonListingWithoutAParentIsOnThePageAndAParentAndAChildKeepTheirOldPages() throws Exception {
        World w = world();
        // the importer of the team is the lead of the project here, so it may write there (ADR-066)
        projectStore.putMember(w.client(), w.alpha().id(), w.team().adminAccount().getId(), ProjectRole.LEAD, null);
        projectStore.putMember(w.client(), w.alpha().id(), w.team().memberAccount().getId(), ProjectRole.SELLER, null);
        SellerAccount shop = accounts.create(w.client(), Marketplace.AMAZON, "Amazon Alpha", null, ExportFormat.XLSM, w.alpha().id(), w.brand().id());
        jdbc.update("UPDATE workspace_account SET brand = ? WHERE id = ?", w.brand().name(), shop.id());
        importFile(w.team(), shop, flatFile(FIRST, List.of(
                row(FIRST, Map.of("item_sku", "AM-ALONE", "feed_product_type", "MUG", "item_name", "Plain mug", "brand_name", "Zeta Brand")),
                row(FIRST, Map.of("item_sku", "AM-PARENT", "feed_product_type", "MUG", "item_name", "Parent mug", "brand_name", "Zeta Brand")),
                row(FIRST, Map.of("item_sku", "AM-CHILD", "feed_product_type", "MUG", "item_name", "Child mug", "brand_name", "Zeta Brand")))));
        Listing alone = bySku(w.team(), shop, "AM-ALONE");
        Listing parent = bySku(w.team(), shop, "AM-PARENT");
        Listing child = bySku(w.team(), shop, "AM-CHILD");
        jdbc.update("UPDATE workspace_listing SET role = 'PARENT' WHERE id = ?", parent.id());
        jdbc.update("UPDATE workspace_listing SET role = 'CHILD', parent_sku = 'AM-PARENT' WHERE id = ?", child.id());
        jdbc.update("UPDATE workspace_listing SET owner_account_id = ? WHERE client_id = ?", w.seller().getId(), w.client());

        String standalone = page(w.seller(), "/console/workspace/listings/" + alone.id());
        assertThat(standalone).contains("id=\"listing-form\"").contains("Zeta Brand").contains("id=\"listing-export\"").contains("/console/workspace/export?account=" + shop.id());
        assertThat(standalone).doesNotContain("id=\"listing-copy-open\"");
        // the export screen opens on this account with the SKU and the status of the listing already in its filter
        String exportForm = page(w.seller(), "/console/workspace/export?account=" + shop.id() + "&status=" + alone.status().name() + "&q=AM-ALONE");
        assertThat(exportForm).contains("id=\"export-q\"").contains("value=\"AM-ALONE\"");
        for (Listing set : List.of(parent, child)) {
            String old = page(w.seller(), "/console/workspace/listings/" + set.id());
            assertThat(old).as(set.sku()).contains("id=\"detail-edit\"").doesNotContain("id=\"listing-form\"");
            // its editor is the editor it was, not a redirect
            String editor = page(w.seller(), "/console/workspace/listings/" + set.id() + "/edit");
            assertThat(editor).as(set.sku()).contains("id=\"editor-form\"").doesNotContain("id=\"listing-form\"");
        }
        // the lone listing's old edit address goes to the page
        MvcResult moved = mvc.perform(get("/console/workspace/listings/" + alone.id() + "/edit").with(signedIn(userOf(w.seller())))).andReturn();
        assertThat(moved.getResponse().getStatus()).isEqualTo(302);
    }

    @Test
    void anEtsyListingShowsItsOptionsFromTheColumnsThePatternCallsOptionsAndCopyEachItem() throws Exception {
        World w = world();
        Listing listing = etsyListing(w, w.seller(), w.alphaShop(), "E-1", "Mug with choices", "Plain.", "gift, mug");
        // a column the Etsy fields do not have, named like an option: the template does not name it, the pattern of the configuration does
        var data = new java.util.LinkedHashMap<>(listing.data());
        data.put("extra:Variation 1 Values", "Small; Large\nExtra large");
        data.put("extra:Internal note", "not an option");
        jdbc.update("UPDATE workspace_listing SET data = ?::jsonb WHERE id = ?", mapper.valueToTree(data).toString(), listing.id());
        String html = page(w.seller(), "/console/workspace/listings/" + listing.id());
        assertThat(html).contains("id=\"listing-options\"").contains("Variation 1 Values").contains("Small").contains("Large").contains("Extra large");
        assertThat(html).doesNotContain("not an option</li>");
        // copy each item is on the page, with its own button
        assertThat(html).contains("id=\"etsy-copy\"").contains("id=\"listing-copy-open\"").contains("data-copy-from=\"copy-title\"").doesNotContain("id=\"listing-export\"");
        // no column of that kind: no block
        Listing plain = etsyListing(w, w.seller(), w.alphaShop(), "E-2", "Plain mug", "Plain.", "gift");
        assertThat(page(w.seller(), "/console/workspace/listings/" + plain.id())).doesNotContain("id=\"listing-options\"");
    }
}
