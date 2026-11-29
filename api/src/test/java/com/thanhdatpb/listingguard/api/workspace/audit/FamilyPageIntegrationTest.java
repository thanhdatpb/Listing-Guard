package com.thanhdatpb.listingguard.api.workspace.audit;

import static org.assertj.core.api.Assertions.assertThat;

import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyModels.Family;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;

/**
 * The page of an Amazon product family (ADR-069): which listings are a family, what the grid shows, where the address of a child goes, and what each person may do.
 * A family is the parent row and the listings that name its SKU; a listing that stands alone is a family of one and keeps the page of a listing.
 */
class FamilyPageIntegrationTest extends FamilyBase {

    @Test
    void aParentAndItsChildrenAreAFamilyAndALoneListingAndAnEtsyListingAreNot() throws Exception {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon Alpha");
        List<Listing> family = family(w, shop, "MUG-P", 3);
        importRows(w, shop, List.of(parent("LONE-1")));
        Listing lone = bySku(w.team(), shop, "LONE-1");
        Listing etsy = etsyListing(w, w.seller(), w.alphaShop(), "ETSY-1", "Blue mug", "Plain.", "gift");

        Optional<Family> found = families.family(actorOf(w.seller()), family.get(2).id());
        assertThat(found).isPresent();
        assertThat(found.get().parentSku()).isEqualTo("MUG-P");
        assertThat(found.get().orphan()).isFalse();
        assertThat(found.get().members()).extracting(Listing::sku).containsExactly("MUG-P", "MUG-P-01", "MUG-P-02", "MUG-P-03");
        assertThat(found.get().rootId()).isEqualTo(family.get(0).id());
        // a parent without children, and a listing of an Etsy shop, are not families
        assertThat(families.family(actorOf(w.seller()), lone.id())).isEmpty();
        assertThat(families.family(actorOf(w.seller()), etsy.id())).isEmpty();
        // their addresses are the pages of a listing
        MvcResult loneFamily = open(w.seller(), "/console/workspace/families/" + lone.id());
        assertThat(loneFamily.getResponse().getStatus()).isEqualTo(302);
        assertThat(loneFamily.getResponse().getRedirectedUrl()).isEqualTo("/console/workspace/listings/" + lone.id());
        assertThat(page(w.seller(), "/console/workspace/listings/" + lone.id())).contains("id=\"listing-form\"").doesNotContain("id=\"family-grid\"");
        assertThat(page(w.seller(), "/console/workspace/listings/" + etsy.id())).contains("id=\"listing-form\"");
    }

    @Test
    void aChildWhoseParentIsMissingIsAnOrphanAndItsFamilyIsToldSo() throws Exception {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon Alpha");
        // the import refuses a child whose parent is not there, so the parent is there when it comes and is taken away after (a listing is deleted, soft, on its page)
        importRows(w, shop, List.of(parent("GONE-P"), child("LOST-1", "GONE-P", "Red", "S"), child("LOST-2", "GONE-P", "Blue", "S")));
        jdbc.update("UPDATE workspace_listing SET deleted_at = now() WHERE client_id = ? AND sku = 'GONE-P'", w.client());
        jdbc.update("UPDATE workspace_listing SET owner_account_id = ? WHERE client_id = ?", w.seller().getId(), w.client());
        Listing first = bySku(w.team(), shop, "LOST-1");
        Listing second = bySku(w.team(), shop, "LOST-2");

        Family orphans = families.family(actorOf(w.seller()), second.id()).orElseThrow();
        assertThat(orphans.orphan()).isTrue();
        assertThat(orphans.parent()).isNull();
        assertThat(orphans.children()).extracting(Listing::sku).containsExactly("LOST-1", "LOST-2");
        // the family hangs on its first child: either child opens the same page
        assertThat(orphans.rootId()).isEqualTo(first.id());
        MvcResult moved = open(w.seller(), "/console/workspace/families/" + second.id());
        assertThat(moved.getResponse().getRedirectedUrl()).isEqualTo("/console/workspace/families/" + first.id() + "?focus=" + second.id());

        String html = page(w.seller(), "/console/workspace/families/" + first.id());
        assertThat(html).contains("id=\"family-orphan\"").contains("GONE-P").contains("id=\"family-orphan-chip\"").contains("LOST-1").contains("LOST-2");
        // a family with no parent has no status to change: nothing to make ready, nothing to send back
        assertThat(html).doesNotContain("id=\"family-ready\"").doesNotContain("id=\"family-draft-button\"").doesNotContain("id=\"family-gate\"");
        assertThat(send(w.lead(), "/console/workspace/families/" + first.id() + "/status", "to", "ready").getResponse().getStatus()).isEqualTo(302);
        assertThat(fresh(first).status().name()).isEqualTo("DRAFT");
        // the list says it too
        String list = page(w.seller(), "/console/workspace?account=" + shop.id());
        assertThat(list).contains("id=\"orphan-" + first.id() + "\"").contains("GONE-P");
    }

    @Test
    void theAddressOfAChildGoesToTheFamilyAtItsRowAndSoDoesTheOldEditor() throws Exception {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon Alpha");
        List<Listing> family = family(w, shop, "MUG-P", 3);
        Listing parent = family.get(0);
        Listing child = family.get(2);
        MvcResult fromChild = open(w.seller(), "/console/workspace/listings/" + child.id() + "?status=DRAFT&nav=1");
        assertThat(fromChild.getResponse().getStatus()).isEqualTo(302);
        assertThat(fromChild.getResponse().getRedirectedUrl()).startsWith("/console/workspace/families/" + parent.id() + "?status=DRAFT&focus=" + child.id());
        MvcResult fromParent = open(w.seller(), "/console/workspace/listings/" + parent.id());
        assertThat(fromParent.getResponse().getRedirectedUrl()).isEqualTo("/console/workspace/families/" + parent.id());
        assertThat(open(w.seller(), "/console/workspace/listings/" + child.id() + "/edit").getResponse().getRedirectedUrl())
                .isEqualTo("/console/workspace/families/" + parent.id() + "?focus=" + child.id());
        // the page of the family scrolls to the row and marks it
        String html = page(w.seller(), "/console/workspace/families/" + parent.id() + "?focus=" + child.id());
        assertThat(html).contains("data-focus=\"" + child.id() + "\"").contains("id=\"row-" + child.id() + "\"").contains("lg-fam-row--focus");
        // a person who may not see the project is not sent to the family, they find nothing
        assertThat(status(w.outsider(), "/console/workspace/listings/" + child.id())).isEqualTo(404);
        assertThat(status(w.outsider(), "/console/workspace/families/" + parent.id())).isEqualTo(404);
        // the history of the child is still its own
        assertThat(status(w.seller(), "/console/workspace/listings/" + child.id() + "/history")).isEqualTo(200);
    }

    @Test
    void theGridHasARowForEveryListingAndTheColumnsOfAFamilyWithTheCommonOnesMarked() throws Exception {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon Alpha");
        List<Listing> family = family(w, shop, "MUG-P", 3);
        String html = page(w.seller(), "/console/workspace/families/" + family.get(0).id() + "?lang=en");
        for (Listing listing : family) {
            assertThat(html).contains("id=\"row-" + listing.id() + "\"").contains(">" + listing.sku() + "<");
            // every row posts the version it was made from
            assertThat(html).contains("name=\"ver." + listing.id() + "\" value=\"" + listing.version() + "\"");
        }
        // the cells are inputs named by the listing and the column of the template
        assertThat(html).contains("name=\"v." + family.get(1).id() + ".item_name\"").contains("name=\"v." + family.get(1).id() + ".bullet_point1\"")
                .contains("name=\"v." + family.get(1).id() + ".color_name\"").contains("name=\"v." + family.get(1).id() + ".standard_price\"");
        // the sku, the parent link and the parent/child column are not cells of the grid
        assertThat(html).doesNotContain(".item_sku\"").doesNotContain(".parent_sku\"").doesNotContain(".parent_child\"");
        // the bullets and the description are the same in every child (common); the colours are not
        assertThat(html).contains("name=\"common.bullet_point1\"").contains("name=\"common.product_description\"").contains("name=\"opc.bullet_point1\"")
                .doesNotContain("name=\"common.color_name\"");
        assertThat(html).contains("id=\"family-pattern-template\"").contains("{base} - {color}");
        // the head says how many children and the parent's status
        assertThat(html).contains("id=\"family-count\"").contains("3 children").contains("id=\"family-status\"").contains("id=\"family-brand\"").contains("Zeta Brand");
        // the parent's row is marked as such, the long cells are text areas that the drawer can open
        assertThat(html).contains("lg-fam-row--parent").contains("data-i18n-open=\"Open\"");
    }

    @Test
    void thePageSpeaksEnglishAndVietnameseWithTheSamePartsAndNoSentenceOfTheOtherLanguage() throws Exception {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon Alpha");
        List<Listing> family = family(w, shop, "MUG-P", 3);
        String path = "/console/workspace/families/" + family.get(0).id();
        String english = page(w.seller(), path + "?lang=en");
        String vietnamese = page(w.seller(), path + "?lang=vi");
        assertThat(english).contains("lang=\"en\"").contains("Save the family").contains("Common").contains("Same in every child").contains("Ready to export").contains("Clone the family");
        assertThat(vietnamese).contains("lang=\"vi\"").contains("Lưu cả bộ").contains("Chung").contains("Giống nhau ở mọi child").contains("Sẵn sàng xuất").contains("Nhân bản bộ");
        for (String part : new String[] {"id=\"family-form\"", "id=\"family-grid\"", "id=\"family-gate\"", "id=\"family-save\"", "id=\"family-check\"", "id=\"family-clone\"",
                "id=\"family-pattern\"", "id=\"family-rules\"", "id=\"family-aside\"", "id=\"family-history\"", "id=\"family-columns\""}) {
            assertThat(english).as("English " + part).contains(part);
            assertThat(vietnamese).as("Vietnamese " + part).contains(part);
        }
        assertThat(vietnamese).doesNotContain("Save the family").doesNotContain("Same in every child").doesNotContain("Send the whole family");
        String history = page(w.seller(), path + "/history?lang=vi");
        assertThat(history).contains("lang=\"vi\"").contains("Chưa có lượt lưu nào").doesNotContain("No saves yet");
        assertThat(page(w.seller(), path + "/history?lang=en")).contains("No saves yet");
    }

    @Test
    void whatEachRoleMayDoWithTheGrid() throws Exception {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon Alpha");
        List<Listing> family = family(w, shop, "MUG-P", 2);
        String path = "/console/workspace/families/" + family.get(0).id();
        // the person responsible, the lead and the owner of the client edit
        for (var who : List.of(w.seller(), w.lead(), w.owner())) {
            String html = page(who, path);
            assertThat(html).as(who.getEmail()).contains("id=\"family-save\"").contains("name=\"v." + family.get(1).id() + ".item_name\"").doesNotContain("id=\"family-readonly\"");
        }
        // another seller reads: text, no input, no save, nothing that writes
        String other = page(w.otherSeller(), path);
        assertThat(other).contains("id=\"family-readonly\"").doesNotContain("id=\"family-save\"").doesNotContain("name=\"v.").doesNotContain("name=\"ver.").doesNotContain("id=\"family-ready\"")
                .doesNotContain("id=\"family-pattern\"").contains("MUG-P-01");
        // a reviewer only reads
        String reviewer = page(w.reviewer(), path);
        assertThat(reviewer).contains("id=\"family-readonly\"").doesNotContain("id=\"family-save\"").doesNotContain("id=\"family-check\"").doesNotContain("id=\"family-clone\"");
        // the writes of those who may not are refused, and the family of another project is not found
        for (var who : List.of(w.otherSeller(), w.reviewer())) {
            assertThat(send(who, path, join(versions(family), "v." + family.get(1).id() + ".item_name", "Changed")).getResponse().getStatus()).as(who.getEmail()).isEqualTo(403);
            assertThat(send(who, path + "/check", "v." + family.get(1).id() + ".item_name", "Changed").getResponse().getStatus()).as(who.getEmail()).isEqualTo(403);
        }
        assertThat(send(w.outsider(), path, join(versions(family), "v." + family.get(1).id() + ".item_name", "Changed")).getResponse().getStatus()).isEqualTo(404);
        assertThat(fresh(family.get(1)).title()).isEqualTo("Plain mug Red S1");
        // a project that is turned off is read only for everybody, the owner too
        projectStore.updateProject(w.client(), w.alpha().id(), "Alpha", "ALPHA", null, false);
        assertThat(page(w.owner(), path)).contains("id=\"family-readonly\"").doesNotContain("id=\"family-save\"");
        assertThat(page(w.seller(), path)).doesNotContain("id=\"family-save\"");
    }

    @Test
    void theColumnsAPersonAddsAreRememberedForThemAndTheTemplate() throws Exception {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon Alpha");
        List<Listing> family = family(w, shop, "MUG-P", 2);
        String path = "/console/workspace/families/" + family.get(0).id();
        assertThat(page(w.seller(), path)).doesNotContain("name=\"v." + family.get(1).id() + ".brand_name\"").contains("id=\"family-columns\"");
        MvcResult saved = send(w.seller(), path + "/columns", "col", "brand_name", "col", "feed_product_type", "col", "not_a_column");
        assertThat(saved.getResponse().getStatus()).isEqualTo(302);
        String html = page(w.seller(), path);
        assertThat(html).contains("name=\"v." + family.get(1).id() + ".brand_name\"").contains("name=\"v." + family.get(1).id() + ".feed_product_type\"").doesNotContain("not_a_column");
        // it is theirs: another person has the columns every grid has
        assertThat(page(w.lead(), path)).doesNotContain("name=\"v." + family.get(1).id() + ".brand_name\"");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM workspace_family_pref WHERE client_id = ? AND pref_key LIKE 'families.columns.%'", Long.class, w.client())).isEqualTo(1);
    }

    @Test
    void theRowsOfTheChildrenOfAFamilyCanBeAskedForByTheList() throws Exception {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon Alpha");
        List<Listing> family = family(w, shop, "MUG-P", 3);
        String rows = page(w.seller(), "/console/workspace/families/" + family.get(0).id() + "/rows");
        assertThat(rows).contains("MUG-P-01").contains("MUG-P-02").contains("MUG-P-03").doesNotContain(">MUG-P<").contains("data-child-of=\"" + family.get(0).id() + "\"");
        assertThat(status(w.outsider(), "/console/workspace/families/" + family.get(0).id() + "/rows")).isEqualTo(404);
        assertThat(Map.of()).isEmpty();
    }
}
