package com.thanhdatpb.listingguard.api.workspace.audit;

import static com.thanhdatpb.listingguard.api.console.ConsoleTestSupport.signedIn;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.thanhdatpb.listingguard.api.console.ConsoleAccount;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ExportFormat;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.Marketplace;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyService;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.ProjectRole;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * What the tests of the Amazon product families (ADR-069) share: the workspace of the tests of the listing page (the audit, the projects, the rule profiles, the page)
 * with the families on, a client with an Amazon account in a project with a brand, and families imported through the real import (the columns of a flat file with a
 * parent SKU, a bullet, a description, a price, a quantity and a colour and a size). Every account, SKU, title and text is invented; no column name is a real Amazon one.
 */
@TestPropertySource(properties = "listing-guard.workspace.families.enabled=true")
abstract class FamilyBase extends ListingPageBase {

    /** The columns of the synthetic flat file: the family is told by the parent SKU. */
    protected static final List<String> COLUMNS = List.of("item_sku", "parent_sku", "parent_child", "feed_product_type", "item_name", "brand_name", "bullet_point1",
            "bullet_point2", "product_description", "generic_keywords", "standard_price", "quantity", "color_name", "size_name");

    @Autowired
    protected FamilyService families;

    /**
     * Whether the projects of the world ask for a review (ADR-072). The tests of the families are the proof that a project which does not ask for one keeps the
     * flow of ADR-062 as it was, so they say no; the tests of the review say yes.
     */
    protected boolean reviewAsked() {
        return false;
    }

    @Override
    protected World world() {
        World w = super.world();
        if (!reviewAsked()) {
            for (var project : java.util.List.of(w.alpha(), w.beta())) {
                projectStore.putSetting(w.client(), project.id(), com.thanhdatpb.listingguard.api.workspace.project.ProjectSettings.REVIEW_REQUIRED_DEFINITION, "false",
                        null);
            }
        }
        return w;
    }

    /** The Amazon account of project Alpha with the brand of the world; the importer of the team is its lead and the member a seller. */
    protected SellerAccount amazonShop(World w, String name) {
        projectStore.putMember(w.client(), w.alpha().id(), w.team().adminAccount().getId(), ProjectRole.LEAD, null);
        projectStore.putMember(w.client(), w.alpha().id(), w.team().memberAccount().getId(), ProjectRole.SELLER, null);
        SellerAccount shop = accounts.create(w.client(), Marketplace.AMAZON, name, null, ExportFormat.XLSM, w.alpha().id(), w.brand().id());
        jdbc.update("UPDATE workspace_account SET brand = ? WHERE id = ?", w.brand().name(), shop.id());
        return shop;
    }

    /** One row of a family: its SKU, the colour and the size that tell it from its brothers, and the text a seller writes. */
    protected static Map<String, String> child(String sku, String parentSku, String color, String size) {
        Map<String, String> row = new LinkedHashMap<>();
        row.put("item_sku", sku);
        row.put("parent_sku", parentSku);
        row.put("parent_child", "Child");
        row.put("feed_product_type", "MUG");
        row.put("item_name", "Plain mug " + color + " " + size);
        row.put("brand_name", "Zeta Brand");
        row.put("bullet_point1", "Holds hot drinks");
        row.put("bullet_point2", "Easy to wash");
        row.put("product_description", "A plain mug for everyday use.");
        row.put("generic_keywords", "mug cup kitchen");
        row.put("standard_price", "12.50");
        row.put("quantity", "10");
        row.put("color_name", color);
        row.put("size_name", size);
        return row;
    }

    protected static Map<String, String> parent(String sku) {
        Map<String, String> row = child(sku, "", "", "");
        row.put("parent_child", "Parent");
        row.put("item_name", "Plain mug");
        row.put("color_name", "");
        row.put("size_name", "");
        row.put("standard_price", "");
        row.put("quantity", "");
        return row;
    }

    /** Imports rows as listings of the account (the real import), the first the parent. */
    protected void importRows(World w, SellerAccount shop, List<Map<String, String>> rows) {
        List<List<String>> cells = new ArrayList<>();
        for (Map<String, String> row : rows) {
            cells.add(row(COLUMNS, row));
        }
        importFile(w.team(), shop, flatFile(COLUMNS, cells));
    }

    /** A family of a parent and {@code n} children (colours and sizes) in the account, owned by the seller of the world; returns the listings, the parent first. */
    protected List<Listing> family(World w, SellerAccount shop, String parentSku, int n) {
        List<Map<String, String>> rows = new ArrayList<>();
        rows.add(parent(parentSku));
        String[] colors = {"Red", "Blue", "Green", "Black", "White"};
        for (int i = 0; i < n; i++) {
            rows.add(child(parentSku + "-" + String.format("%02d", i + 1), parentSku, colors[i % colors.length], "S" + (i / colors.length + 1)));
        }
        importRows(w, shop, rows);
        jdbc.update("UPDATE workspace_listing SET owner_account_id = ? WHERE client_id = ? AND account_id = ?", w.seller().getId(), w.client(), shop.id());
        List<Listing> found = new ArrayList<>();
        found.add(bySku(w.team(), shop, parentSku));
        for (int i = 0; i < n; i++) {
            found.add(bySku(w.team(), shop, parentSku + "-" + String.format("%02d", i + 1)));
        }
        return found;
    }

    // ------------------------------------------------------------------ the pages

    protected MvcResult open(ConsoleAccount who, String path) throws Exception {
        return mvc.perform(get(path).with(signedIn(userOf(who)))).andReturn();
    }

    protected String page(ConsoleAccount who, String path) throws Exception {
        MvcResult result = open(who, path);
        assertThat(result.getResponse().getStatus()).as(path).isEqualTo(200);
        return result.getResponse().getContentAsString();
    }

    protected int status(ConsoleAccount who, String path) throws Exception {
        return open(who, path).getResponse().getStatus();
    }

    /** A form posted by a person of the world, with the pairs of name and value as they are in the grid. */
    protected MvcResult send(ConsoleAccount who, String path, String... pairs) throws Exception {
        MockHttpServletRequestBuilder request = post(path).with(signedIn(userOf(who))).with(csrf());
        for (int i = 0; i < pairs.length; i += 2) {
            request.param(pairs[i], pairs[i + 1]);
        }
        return mvc.perform(request).andReturn();
    }

    /** {@code ver.<id>} of every listing of the family at the version they have now, as the grid posts them. */
    protected List<String> versions(List<Listing> family) {
        List<String> pairs = new ArrayList<>();
        for (Listing listing : family) {
            Listing now = listings.find(listing.clientId(), listing.id()).orElseThrow();
            pairs.add("ver." + now.id());
            pairs.add(Long.toString(now.version()));
        }
        return pairs;
    }

    protected static String[] join(List<String> first, String... more) {
        List<String> all = new ArrayList<>(first);
        all.addAll(List.of(more));
        return all.toArray(String[]::new);
    }

    protected Listing fresh(Listing listing) {
        return listings.find(listing.clientId(), listing.id()).orElseThrow();
    }

    protected long historyRows(Listing listing) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM workspace_listing_history WHERE listing_id = ?", Long.class, listing.id());
    }

    protected UUID idOf(Listing listing) {
        return listing.id();
    }
}
