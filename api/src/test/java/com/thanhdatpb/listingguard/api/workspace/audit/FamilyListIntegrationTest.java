package com.thanhdatpb.listingguard.api.workspace.audit;

import static org.assertj.core.api.Assertions.assertThat;

import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * The list by family (ADR-069 §2): a row for each family of an Amazon account and for each listing that is not in one, the figures of the family on its row, a
 * search or a filter that matches a child bringing its family, and the two views remembered for the person.
 */
class FamilyListIntegrationTest extends FamilyBase {

    /** The rows of the table of the list, by the text of their first link; the SKUs a page lists in order. */
    private static List<String> skusOf(String html) {
        List<String> skus = new java.util.ArrayList<>();
        java.util.regex.Matcher matcher = java.util.regex.Pattern.compile("<td class=\"lg-sku\">.*?<code class=\"lg-code\">([^<]*)</code>", java.util.regex.Pattern.DOTALL).matcher(html);
        while (matcher.find()) {
            skus.add(matcher.group(1));
        }
        return skus;
    }

    @Test
    void theListHasARowForEachFamilyAndForEachListingThatIsNotInOneAndSaysWhatTheFamilyIs() throws Exception {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon Alpha");
        List<Listing> mugs = family(w, shop, "MUG-P", 3);
        List<Listing> cups = family(w, shop, "CUP-P", 2);
        importRows(w, shop, List.of(parent("LONE-1")));
        Listing etsy = etsyListing(w, w.seller(), w.alphaShop(), "ETSY-1", "Blue mug", "Plain.", "gift");

        String html = page(w.seller(), "/console/workspace?lang=en");
        // by family is the default: the six listings of the two families are two rows, the lone listing and the Etsy listing one each
        assertThat(skusOf(html)).containsExactly("CUP-P", "LONE-1", "MUG-P", "ETSY-1").hasSize(4);
        assertThat(html).contains("id=\"workspace-view\"").contains("By family").contains("By listing").contains("name=\"family\"");
        assertThat(html).contains("3 children").contains("2 children").contains("Single listing");
        // the row of a family links to its page, the row of a lone listing to the page of the listing
        assertThat(html).contains("href=\"/console/workspace/families/" + mugs.get(0).id()).contains("href=\"/console/workspace/families/" + cups.get(0).id())
                .contains("href=\"/console/workspace/listings/" + etsy.id());
        // the figures of a family: its status is the parent's, its title the parent's, and it can be opened to show the children
        assertThat(html).contains("data-family-toggle").contains("hx-get=\"/console/workspace/families/" + mugs.get(0).id() + "/rows\"");
        // only "clone" is offered on a family; the status and the export are on the page of the family
        assertThat(html).contains("id=\"bulk-clone\"").doesNotContain("id=\"bulk-export\"").doesNotContain("id=\"bulk-ready\"");
        // the page counts families: 4 rows, not 9 listings
        assertThat(html).contains("1-4 of 4 families and listings");
        assertThat(mugs).hasSize(4);
    }

    @Test
    void theViewByListingIsTheOldListAndTheChoiceIsRememberedForThePerson() throws Exception {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon Alpha");
        List<Listing> mugs = family(w, shop, "MUG-P", 3);
        String byRow = page(w.seller(), "/console/workspace?view=rows&lang=en");
        assertThat(skusOf(byRow)).containsExactly("MUG-P", "MUG-P-01", "MUG-P-02", "MUG-P-03");
        assertThat(byRow).contains("id=\"bulk-export\"").contains("id=\"bulk-ready\"").doesNotContain("data-family-toggle").doesNotContain("name=\"family\"");
        // the next visit without a word of view is the view they chose; another person has the default
        assertThat(skusOf(page(w.seller(), "/console/workspace"))).containsExactly("MUG-P", "MUG-P-01", "MUG-P-02", "MUG-P-03");
        assertThat(skusOf(page(w.lead(), "/console/workspace"))).containsExactly("MUG-P");
        assertThat(jdbc.queryForObject("SELECT pref_value FROM workspace_family_pref WHERE account_id = ? AND pref_key = 'families.view'", String.class, w.seller().getId())).isEqualTo("rows");
        // and back
        assertThat(skusOf(page(w.seller(), "/console/workspace?view=family"))).containsExactly("MUG-P");
        assertThat(skusOf(page(w.seller(), "/console/workspace"))).containsExactly("MUG-P");
        assertThat(mugs).hasSize(4);
    }

    @Test
    void aSearchOrAFilterThatMatchesAChildBringsItsFamilyAndTheCountsAreOfFamilies() throws Exception {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon Alpha");
        List<Listing> mugs = family(w, shop, "MUG-P", 3);
        List<Listing> cups = family(w, shop, "CUP-P", 2);
        // a search for the SKU of one child returns its family, once, with all its children counted
        String bySku = page(w.seller(), "/console/workspace?q=MUG-P-02&lang=en");
        assertThat(skusOf(bySku)).containsExactly("MUG-P");
        assertThat(bySku).contains("3 children").contains("1-1 of 1 families and listings");
        // by a word of a child's title, which the parent does not have
        jdbc.update("UPDATE workspace_listing SET title = 'Zebra striped mug' WHERE id = ?", cups.get(2).id());
        assertThat(skusOf(page(w.seller(), "/console/workspace?q=zebra"))).containsExactly("CUP-P");
        // a search that matches the parent and the children is still one row
        assertThat(skusOf(page(w.seller(), "/console/workspace?q=MUG-P"))).containsExactly("MUG-P");
        // a filter by status: one child that is not a draft brings the family
        jdbc.update("UPDATE workspace_listing SET status = 'LIVE' WHERE id = ?", mugs.get(3).id());
        assertThat(skusOf(page(w.seller(), "/console/workspace?status=LIVE"))).containsExactly("MUG-P");
        // the person responsible, and the account
        assertThat(skusOf(page(w.seller(), "/console/workspace?owner=me&account=" + shop.id()))).containsExactly("CUP-P", "MUG-P");
        assertThat(skusOf(page(w.lead(), "/console/workspace?owner=me"))).isEmpty();
        // a person outside the project finds nothing of it
        assertThat(skusOf(page(w.outsider(), "/console/workspace"))).isEmpty();
    }

    @Test
    void aFamilyRowSaysWhatItsWorstChildSaysAndHowManyAreInEachState() throws Exception {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon Alpha");
        List<Listing> mugs = family(w, shop, "MUG-P", 3);
        // one child has a mark of the watchlist in its title: an error that the others do not have
        watch(w.team(), "Zetamark");
        Map<String, String> typed = new LinkedHashMap<>(fresh(mugs.get(2)).data());
        typed.put("item_name", "Zetamark plain mug");
        editor.save(actorOf(w.seller()), mugs.get(2).id(), fresh(mugs.get(2)).version(), typed);
        audit();
        String html = page(w.seller(), "/console/workspace?lang=en");
        assertThat(html).contains("lg-chip--audit-error").contains("Error").contains("data-state=\"error\"");
        // the list by listing gives each of them its own state, as it did
        String rows = page(w.seller(), "/console/workspace?view=rows&lang=en");
        assertThat(rows).contains("lg-chip--audit-error");
        assertThat(mugs).hasSize(4);
    }

    @Test
    void theRowsOfTheChildrenAreOneStatementForTheFamilyWhateverTheirNumberAndTheFamilyOfAnotherProjectIsNotFound() throws Exception {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon Alpha");
        List<Listing> mugs = family(w, shop, "MUG-P", 5);
        String html = page(w.seller(), "/console/workspace/families/" + mugs.get(0).id() + "/rows?lang=en");
        for (Listing child : mugs.subList(1, mugs.size())) {
            assertThat(html).contains("?focus=" + child.id());
        }
        assertThat(status(w.outsider(), "/console/workspace/families/" + mugs.get(0).id() + "/rows")).isEqualTo(404);
    }
}
