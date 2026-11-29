package com.thanhdatpb.listingguard.api.workspace.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.thanhdatpb.listingguard.api.workspace.ListingCloner;
import com.thanhdatpb.listingguard.api.workspace.SkuPlan;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.WorkspaceException;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyNew;
import java.time.YearMonth;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * The SKU patterns where a SKU is made by the system (ADR-070 §2): a clone of a set, a new set whose SKU was left empty, and the clone page that offers the patterns. A person who
 * types a SKU gets what they typed; a project without a pattern gets the modes of ADR-062 and nothing else.
 */
class VariationsCloneIntegrationTest extends VariationsBase {

    @Autowired
    private FamilyNew familyNew;

    private String stem() {
        YearMonth month = skuPatterns.month();
        return String.format("ZB%02d%02d", month.getMonthValue(), month.getYear() % 100);
    }

    private ListingCloner.Request project(SellerAccount shop, Listing parent) {
        return new ListingCloner.Request(shop.id(), List.of(parent.id()), true, new SkuPlan(SkuPlan.Mode.PROJECT, "", "", "", "", null, 0, Map.of()), Map.of(), false);
    }

    @Test
    void aClonedSetGetsTheNextNumberOfTheSetAndTheChildrenNumberedInsideIt() {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon A");
        examplePatterns(w);
        List<Listing> family = family(w, shop, "OLD-SET", 3);
        ListingCloner.Preview preview = cloner.preview(actorOf(w.seller()), project(shop, family.get(0)));
        assertThat(preview.items()).extracting(ListingCloner.Item::newSku).containsExactly(stem() + "01", stem() + "01N1", stem() + "01N2", stem() + "01N3");
        assertThat(preview.items()).extracting(ListingCloner.Item::parentSku).containsExactly(null, stem() + "01", stem() + "01", stem() + "01");
        assertThat(preview.canWrite()).isTrue();
        // the preview takes no number
        assertThat(skuNumbers.peek(w.client(), w.alpha().id(), w.brand().id(), skuPatterns.month())).isEqualTo(1);
        List<Listing> made = cloner.clone(actorOf(w.seller()), project(shop, family.get(0)));
        assertThat(made).extracting(Listing::sku).containsExactlyInAnyOrder(stem() + "01", stem() + "01N1", stem() + "01N2", stem() + "01N3");
        assertThat(bySku(w.team(), shop, stem() + "01N2").parentSku()).isEqualTo(stem() + "01");
        assertThat(skuNumbers.peek(w.client(), w.alpha().id(), w.brand().id(), skuPatterns.month())).isEqualTo(2);
        // a second clone takes the next number
        List<Listing> again = cloner.clone(actorOf(w.seller()), project(shop, family.get(0)));
        assertThat(again).extracting(Listing::sku).contains(stem() + "02", stem() + "02N1");
    }

    @Test
    void aCloneThatFailsLeavesTheCounterWhereItWas() {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon A");
        examplePatterns(w);
        List<Listing> family = family(w, shop, "OLD-SET", 1);
        // a SKU the pattern would make is typed by hand in the account: it is skipped, not a clash
        family(w, shop, stem() + "01", 0);
        List<Listing> made = cloner.clone(actorOf(w.seller()), project(shop, family.get(0)));
        assertThat(made).extracting(Listing::sku).contains(stem() + "02", stem() + "02N1");
        assertThat(skuNumbers.peek(w.client(), w.alpha().id(), w.brand().id(), skuPatterns.month())).isEqualTo(3);
        // a person who may not clone into the account changes no counter
        assertThatThrownBy(() -> cloner.clone(actorOf(w.reviewer()), project(shop, family.get(0)))).isInstanceOf(WorkspaceException.class);
        assertThat(skuNumbers.peek(w.client(), w.alpha().id(), w.brand().id(), skuPatterns.month())).isEqualTo(3);
    }

    @Test
    void theModesOfTheClonePageAreTheOnesOfBeforeWhenTheProjectHasNoPattern() throws Exception {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon A");
        List<Listing> family = family(w, shop, "OLD-SET", 2);
        assertThatThrownBy(() -> cloner.preview(actorOf(w.seller()), project(shop, family.get(0)))).isInstanceOf(WorkspaceException.class)
                .extracting(e -> ((WorkspaceException) e).code()).isEqualTo("sku.pattern.none");
        String html = send(w.seller(), "/console/workspace/clone?lang=en", "listing", family.get(0).id().toString(), "family", "1").getResponse().getContentAsString();
        assertThat(html).doesNotContain("value=\"project\"").contains("name=\"skuMode\" value=\"pattern\" checked");
    }

    @Test
    void theClonePageOffersTheProjectPatternsAndStartsWithThemButKeepsAChoiceMadeByHand() throws Exception {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon A");
        examplePatterns(w);
        List<Listing> family = family(w, shop, "OLD-SET", 2);
        String html = send(w.seller(), "/console/workspace/clone?lang=en", "listing", family.get(0).id().toString(), "family", "1").getResponse().getContentAsString();
        assertThat(html).contains("name=\"skuMode\" value=\"project\" checked").contains(stem() + "01N1");
        String chosen = send(w.seller(), "/console/workspace/clone?lang=en", "listing", family.get(0).id().toString(), "family", "1", "skuMode", "pattern", "suffix", "-X")
                .getResponse().getContentAsString();
        assertThat(chosen).contains("OLD-SET-X").doesNotContain(stem() + "01N1");
    }

    @Test
    void aNewSetWhoseSkuWasLeftEmptyGetsTheNextOneAndATypedSkuIsKept() {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon A");
        examplePatterns(w);
        Map<String, String> typed = new LinkedHashMap<>(parent("IGNORED"));
        typed.put("item_sku", "");
        typed.remove("parent_sku");
        family(w, shop, "SEED", 0);
        Listing made = tx(() -> familyNew.create(actorOf(w.seller()), shop.id(), typed));
        assertThat(made.sku()).isEqualTo(stem() + "01");
        Map<String, String> byHand = new LinkedHashMap<>(typed);
        byHand.put("item_sku", "MY-OWN-SKU");
        assertThat(tx(() -> familyNew.create(actorOf(w.seller()), shop.id(), byHand)).sku()).isEqualTo("MY-OWN-SKU");
        // the typed one took no number
        assertThat(skuNumbers.peek(w.client(), w.alpha().id(), w.brand().id(), skuPatterns.month())).isEqualTo(2);
        // a SKU left empty in a project without a pattern is what it was: the editor says it is needed
        World other = world();
        SellerAccount plain = amazonShop(other, "Amazon B");
        assertThatThrownBy(() -> tx(() -> familyNew.create(actorOf(other.seller()), plain.id(), typed))).isInstanceOf(WorkspaceException.class);
    }

    @Test
    void theFamilyPageSaysWhichSkusAreOutsideThePatternAndStopsNothing() throws Exception {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon A");
        examplePatterns(w);
        family(w, shop, stem() + "01", 1);
        family(w, shop, "TYPED-BY-HAND", 1);
        Listing fitting = bySku(w.team(), shop, stem() + "01");
        String html = page(w.seller(), "/console/workspace/families/" + fitting.id() + "?lang=en");
        // the parent fits the parent pattern; its child ZB..01-01 is not ZB..01N<number>
        assertThat(html).contains("id=\"family-off-pattern\"").contains("SKU outside the pattern");
        String typedByHand = page(w.seller(), "/console/workspace/families/" + bySku(w.team(), shop, "TYPED-BY-HAND").id() + "?lang=en");
        assertThat(typedByHand).contains("id=\"family-off-pattern\"").contains("TYPED-BY-HAND");
        assertThat(status(w.seller(), "/console/workspace/families/" + fitting.id())).isEqualTo(200);
    }
}
