package com.thanhdatpb.listingguard.api.workspace.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.thanhdatpb.listingguard.api.console.ConsoleAccount;
import com.thanhdatpb.listingguard.api.console.ConsoleRole;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.WorkspaceException;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyVariations;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.ProjectRole;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

/**
 * The flat way of working (FLAT-1): the project does not ask for a review, and with {@code member-edit-scope=all} the content of a project is the project's, so a
 * seller adds a variation to a set another seller is responsible for and saves it, while a seller of another project cannot touch it. The listing page and the
 * page of a set say who changed them last and when, from the history that is kept. Every client, SKU and address is synthetic.
 */
@TestPropertySource(properties = "listing-guard.workspace.member-edit-scope=all")
class FlatWorkflowIntegrationTest extends VariationsBase {

    /** A seller of project Beta only: the "other project" of the matrix. */
    private ConsoleAccount sellerOfBeta(World w) {
        ConsoleAccount c = console.saveAndFlush(new ConsoleAccount("c-" + UUID.randomUUID() + "@example.test", w.client(), ConsoleRole.MEMBER));
        projectStore.putMember(w.client(), w.beta().id(), c.getId(), ProjectRole.SELLER, null);
        return c;
    }

    private Listing saveAs(ConsoleAccount who, Listing listing, Map<String, String> changes) {
        Listing now = fresh(listing);
        Map<String, String> posted = new LinkedHashMap<>(now.data());
        posted.putAll(changes);
        editor.save(actorOf(who), now.id(), now.version(), posted);
        return fresh(listing);
    }

    @Test
    void aSellerOfTheProjectAddsAVariationToTheSetOfAnotherSellerAndSavesItAndASellerOfAnotherProjectCannot() {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon Flat");
        examplePatterns(w);
        List<Listing> set = family(w, shop, "ZB-FLAT", 2);
        Listing parent = set.get(0);
        assertThat(parent.ownerAccountId()).as("A is responsible for the set").isEqualTo(w.seller().getId());

        // B: a seller of the same project, not responsible for the set
        ConsoleAccount b = w.otherSeller();
        FamilyVariations.Created created = variations.create(actorOf(b), new FamilyVariations.Request(parent.id(), set.get(1).id(), "color_name", "Pink", "", null), 1);
        assertThat(created.created()).isEqualTo(1);
        Listing pink = bySku(w.team(), shop, "ZB-FLATN1");
        assertThat(pink.parentSku()).isEqualTo("ZB-FLAT");
        Listing saved = saveAs(b, pink, Map.of("item_name", "Zeta Brand flat mug, pink"));
        assertThat(saved.data()).containsEntry("item_name", "Zeta Brand flat mug, pink");
        assertThat(jdbc.queryForObject("SELECT changed_by FROM workspace_listing_history WHERE client_id = ? AND listing_id = ? ORDER BY id DESC LIMIT 1",
                UUID.class, w.client(), pink.id())).isEqualTo(b.getId());

        // C: a seller of project Beta, who does not see project Alpha
        ConsoleAccount c = sellerOfBeta(w);
        assertThatThrownBy(() -> variations.create(actorOf(c), new FamilyVariations.Request(parent.id(), set.get(1).id(), "color_name", "Violet", "", null), 1))
                .isInstanceOf(WorkspaceException.class);
        assertThatThrownBy(() -> saveAs(c, pink, Map.of("item_name", "taken over"))).isInstanceOf(WorkspaceException.class);
        assertThat(fresh(pink).data()).containsEntry("item_name", "Zeta Brand flat mug, pink");
    }

    @Test
    void theListingPageAndThePageOfASetSayWhoChangedThemLastAndWhen() throws Exception {
        World w = world();
        // a listing on its own: A made it, B changed it last
        Listing mug = etsyListing(w, w.seller(), w.alphaShop(), "FLAT-MUG", "Zeta flat mug", "A mug for the flat test.", "mug,flat");
        saveAs(w.otherSeller(), mug, Map.of("title", "Zeta flat mug, blue"));
        String listingPage = page(w.lead(), "/console/workspace/listings/" + mug.id() + "?lang=vi");
        assertThat(listingPage).contains("id=\"listing-last-change\"").contains("Sửa lần cuối: " + w.otherSeller().getEmail() + " · ");

        // a set: A is responsible, B added a child and saved it last
        SellerAccount shop = amazonShop(w, "Amazon Flat Page");
        examplePatterns(w);
        List<Listing> set = family(w, shop, "ZB-PAGE", 2);
        variations.create(actorOf(w.otherSeller()), new FamilyVariations.Request(set.get(0).id(), set.get(1).id(), "color_name", "Pink", "", null), 1);
        saveAs(w.otherSeller(), bySku(w.team(), shop, "ZB-PAGEN1"), Map.of("item_name", "Zeta Brand page mug, pink"));
        String setPage = page(w.lead(), "/console/workspace/families/" + set.get(0).id() + "?lang=vi");
        assertThat(setPage).contains("id=\"family-last-change\"").contains("Sửa lần cuối: " + w.otherSeller().getEmail() + " · ");

        String english = page(w.lead(), "/console/workspace/families/" + set.get(0).id() + "?lang=en");
        assertThat(english).contains("Last changed: " + w.otherSeller().getEmail() + " · ");
    }
}
