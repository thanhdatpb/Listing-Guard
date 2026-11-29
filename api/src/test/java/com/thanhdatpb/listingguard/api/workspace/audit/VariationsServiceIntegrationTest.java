package com.thanhdatpb.listingguard.api.workspace.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.WorkspaceException;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ListingStatus;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyVariations;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;

/** The SKUs of a pattern and the children added to a set (ADR-070 §1 to §3), on the real database: the counter, the checks of the account, the three steps, the state after. */
class VariationsServiceIntegrationTest extends VariationsBase {

    @Test
    void theSetsOfAMonthAreNumberedFromOneAndTheChildrenFromTheOnesTheSetHas() {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon A");
        examplePatterns(w);
        YearMonth month = skuPatterns.month();
        String stem = String.format("ZB%02d%02d", month.getMonthValue(), month.getYear() % 100);
        assertThat(tx(() -> skuPatterns.parents(w.client(), shop, 3, List.of(), true))).containsExactly(stem + "01", stem + "02", stem + "03");
        assertThat(tx(() -> skuPatterns.parents(w.client(), shop, 1, List.of(), true))).containsExactly(stem + "04");
        assertThat(skuNumbers.peek(w.client(), w.alpha().id(), w.brand().id(), month)).isEqualTo(5);
        // a preview reads the counter and does not move it
        assertThat(skuPatterns.parents(w.client(), shop, 2, List.of(), false)).containsExactly(stem + "05", stem + "06");
        assertThat(skuNumbers.peek(w.client(), w.alpha().id(), w.brand().id(), month)).isEqualTo(5);
        assertThat(skuPatterns.children(w.client(), shop, stem + "01", List.of(stem + "01N1", stem + "01N2", "OTHER-7"), 2, List.of()))
                .containsExactly(stem + "01N3", stem + "01N4");
    }

    @Test
    void aSkuTheAccountAlreadyHasIsSkippedWhateverTheCounterSays() {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon A");
        examplePatterns(w);
        YearMonth month = skuPatterns.month();
        String stem = String.format("ZB%02d%02d", month.getMonthValue(), month.getYear() % 100);
        // a person typed the SKU of the second set by hand
        family(w, shop, stem + "02", 1);
        assertThat(tx(() -> skuPatterns.parents(w.client(), shop, 3, List.of(), true))).containsExactly(stem + "01", stem + "03", stem + "04");
        assertThat(skuNumbers.peek(w.client(), w.alpha().id(), w.brand().id(), month)).isEqualTo(5);
    }

    @Test
    void twoPeopleMakingSetsAtTheSameMomentNeverGetTheSameNumber() throws Exception {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon A");
        examplePatterns(w);
        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            List<Callable<List<String>>> jobs = new ArrayList<>();
            for (int i = 0; i < 16; i++) {
                jobs.add(() -> tx(() -> skuPatterns.parents(w.client(), shop, 2, List.of(), true)));
            }
            Set<String> all = new TreeSet<>();
            int total = 0;
            for (Future<List<String>> future : pool.invokeAll(jobs)) {
                List<String> made = future.get();
                total += made.size();
                all.addAll(made);
            }
            assertThat(total).isEqualTo(32);
            assertThat(all).as("no number was given twice").hasSize(32);
        } finally {
            pool.shutdownNow();
        }
        // the end state in the database: the next number is 33
        assertThat(skuNumbers.peek(w.client(), w.alpha().id(), w.brand().id(), skuPatterns.month())).isEqualTo(33);
    }

    @Test
    void aProjectWithoutAPatternMakesNoSkuAndSaysSo() {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon A");
        assertThat(skuPatterns.parentPattern(w.client(), shop)).isEmpty();
        assertThatThrownBy(() -> skuPatterns.parents(w.client(), shop, 1, List.of(), false)).isInstanceOf(WorkspaceException.class)
                .extracting(e -> ((WorkspaceException) e).code()).isEqualTo("sku.pattern.none");
    }

    @Test
    void aPatternThatNeedsABrandCodeStopsWhenTheAccountHasNoBrand() {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon A");
        examplePatterns(w);
        jdbc.update("UPDATE workspace_account SET brand_id = NULL WHERE id = ?", shop.id());
        SellerAccount without = accounts.find(w.client(), shop.id()).orElseThrow();
        assertThatThrownBy(() -> skuPatterns.parents(w.client(), without, 1, List.of(), false)).isInstanceOf(WorkspaceException.class)
                .extracting(e -> ((WorkspaceException) e).code()).isEqualTo("sku.brand.none");
    }

    @Test
    void theThreeStepsOfAddingChildrenCountEveryLineAndWriteTheNewOnesAsOneSave() {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon A");
        examplePatterns(w);
        List<Listing> family = family(w, shop, "ZB-SET", 3);
        Listing parent = family.get(0);
        // step 2: the lines are counted at once: Red is a child of the set already, Pink is pasted twice, one line is empty
        FamilyVariations.Values counted = FamilyVariations.values("Pink\nRed\n\n  pink  \nPurple\n", List.of("Red", "Blue", "Green"));
        assertThat(counted.usable()).containsExactly("Pink", "Purple");
        assertThat(counted.existing()).containsExactly("Red");
        assertThat(counted.repeated()).containsExactly("pink");
        assertThat(counted.blank()).isEqualTo(1);
        // step 3: the preview makes the SKUs from the pattern and tests each child without writing anything
        long rowsBefore = jdbc.queryForObject("SELECT COUNT(*) FROM workspace_listing WHERE client_id = ?", Long.class, w.client());
        FamilyVariations.Request request = new FamilyVariations.Request(parent.id(), family.get(1).id(), "color_name", "Pink\nRed\n\npink\nPurple", "", null);
        FamilyVariations.Plan plan = variations.plan(actorOf(w.seller()), request, true);
        assertThat(plan.problems()).isEmpty();
        assertThat(plan.children()).extracting(FamilyVariations.NewChild::value).containsExactly("Pink", "Purple");
        assertThat(plan.children()).extracting(FamilyVariations.NewChild::sku).containsExactly("ZB-SETN1", "ZB-SETN2");
        assertThat(plan.children()).allSatisfy(c -> assertThat(c.check()).isNotNull());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM workspace_listing WHERE client_id = ?", Long.class, w.client())).isEqualTo(rowsBefore);
        // the write
        FamilyVariations.Created created = variations.create(actorOf(w.seller()), request, 2);
        assertThat(created.created()).isEqualTo(2);
        Listing pink = bySku(w.team(), shop, "ZB-SETN1");
        assertThat(pink.parentSku()).isEqualTo("ZB-SET");
        assertThat(pink.data()).containsValue("Pink");
        assertThat(pink.ownerAccountId()).isEqualTo(w.seller().getId());
        assertThat(pink.status()).isEqualTo(ListingStatus.DRAFT);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM workspace_listing WHERE client_id = ? AND added_at IS NOT NULL", Long.class, w.client())).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM workspace_family_save WHERE client_id = ? AND kind = 'ADD' AND changed = 2", Long.class, w.client())).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM workspace_listing_history WHERE client_id = ? AND family_save_id IS NOT NULL AND change_kind = 'CLONE'", Long.class,
                w.client())).isEqualTo(2);
    }

    @Test
    void aSetThatWasExportedKeepsItsStatusAndTheNewChildIsNewUntilTheNextExport() {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon A");
        examplePatterns(w);
        List<Listing> family = family(w, shop, "ZB-SET", 2);
        jdbc.update("UPDATE workspace_listing SET status = 'EXPORTED', exported_hash = content_hash, exported_at = now() WHERE account_id = ?", shop.id());
        FamilyVariations.Request request = new FamilyVariations.Request(family.get(0).id(), family.get(1).id(), "color_name", "Pink", "", null);
        variations.create(actorOf(w.seller()), request, 1);
        Listing pink = bySku(w.team(), shop, "ZB-SETN1");
        assertThat(pink.status()).as("the set was posted, so is the child that joins it").isEqualTo(ListingStatus.EXPORTED);
        assertThat(changes.pending(w.client(), null, shop.id(), null, 1, 50).items()).singleElement().satisfies(p -> {
            assertThat(p.key()).isEqualTo("ZB-SET");
            assertThat(p.added()).isEqualTo(1);
            assertThat(p.changed()).isZero();
            assertThat(p.stopped()).isZero();
        });
    }

    @Test
    void aSetThatWasReadyGoesBackToADraftWhenAChildIsAdded() {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon A");
        examplePatterns(w);
        List<Listing> family = family(w, shop, "ZB-SET", 2);
        jdbc.update("UPDATE workspace_listing SET status = 'READY_TO_EXPORT' WHERE account_id = ?", shop.id());
        FamilyVariations.Created created = variations.create(actorOf(w.seller()), new FamilyVariations.Request(family.get(0).id(), family.get(1).id(), "color_name", "Pink",
                "", null), 1);
        assertThat(created.revertedToDraft()).isTrue();
        assertThat(jdbc.queryForList("SELECT DISTINCT status FROM workspace_listing WHERE account_id = ?", String.class, shop.id())).containsExactly("DRAFT");
    }

    @Test
    void aSkuTakenBetweenThePreviewAndTheWriteStopsTheWriteAndWritesNothing() {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon A");
        examplePatterns(w);
        List<Listing> family = family(w, shop, "ZB-SET", 2);
        FamilyVariations.Request request = new FamilyVariations.Request(family.get(0).id(), family.get(1).id(), "color_name", "Pink\nPurple", "",
                java.util.Map.of(0, "TAKEN-1", 1, "TAKEN-2"));
        assertThat(variations.plan(actorOf(w.seller()), request, false).canCreate()).isTrue();
        family(w, shop, "TAKEN-2", 1);
        assertThatThrownBy(() -> variations.create(actorOf(w.seller()), request, 2)).isInstanceOf(WorkspaceException.class)
                .extracting(e -> ((WorkspaceException) e).code()).isEqualTo("variations.invalid");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM workspace_listing WHERE account_id = ? AND added_at IS NOT NULL", Long.class, shop.id())).isZero();
    }

    @Test
    void aSetHoldsAParentAndSixtyFiveChildrenAtMost() {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon A");
        examplePatterns(w);
        List<Listing> family = family(w, shop, "ZB-SET", 64);
        StringBuilder pasted = new StringBuilder("A1\nA2");
        FamilyVariations.Plan plan = variations.plan(actorOf(w.seller()), new FamilyVariations.Request(family.get(0).id(), family.get(1).id(), "color_name",
                pasted.toString(), "", null), false);
        assertThat(plan.problems()).contains("full");
        assertThat(plan.canCreate()).isFalse();
    }

    @Test
    void aTitleTemplateOfTheColumnsFillsTheTitleOfEachNewChild() {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon A");
        examplePatterns(w);
        List<Listing> family = family(w, shop, "ZB-SET", 2);
        FamilyVariations.Plan plan = variations.plan(actorOf(w.seller()), new FamilyVariations.Request(family.get(0).id(), family.get(1).id(), "color_name", "Pink\nPurple",
                "{base} - {color}", null), false);
        assertThat(plan.titleProblems()).isEmpty();
        assertThat(plan.children()).extracting(FamilyVariations.NewChild::title).containsExactly("Plain mug - Pink", "Plain mug - Purple");
    }

    @Test
    void stoppingAChildMarksItAndNothingIsDeleted() {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon A");
        examplePatterns(w);
        List<Listing> family = family(w, shop, "ZB-SET", 3);
        jdbc.update("UPDATE workspace_listing SET status = 'EXPORTED', exported_hash = content_hash, exported_at = now() - interval '1 hour' WHERE account_id = ?", shop.id());
        assertThat(variations.stop(actorOf(w.seller()), family.get(0).id(), List.of(family.get(2).id()), true)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM workspace_listing WHERE account_id = ? AND deleted_at IS NULL", Long.class, shop.id())).isEqualTo(4);
        assertThat(changes.pending(w.client(), null, shop.id(), null, 1, 50).items()).singleElement().satisfies(p -> assertThat(p.stopped()).isEqualTo(1));
        // taking the stop back clears the mark
        assertThat(variations.stop(actorOf(w.seller()), family.get(0).id(), List.of(family.get(2).id()), false)).isEqualTo(1);
        assertThat(changes.pending(w.client(), null, shop.id(), null, 1, 50).items()).isEmpty();
    }

    @Test
    void aPersonWhoMayNotWriteToTheAccountCannotAddChildren() {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon A");
        examplePatterns(w);
        List<Listing> family = family(w, shop, "ZB-SET", 2);
        FamilyVariations.Request request = new FamilyVariations.Request(family.get(0).id(), family.get(1).id(), "color_name", "Pink", "", null);
        assertThatThrownBy(() -> variations.plan(actorOf(w.reviewer()), request, false)).isInstanceOf(WorkspaceException.class)
                .extracting(e -> ((WorkspaceException) e).code()).isEqualTo("forbidden");
        assertThatThrownBy(() -> variations.plan(actorOf(w.outsider()), request, false)).isInstanceOf(WorkspaceException.class)
                .extracting(e -> ((WorkspaceException) e).code()).isEqualTo("listing.unknown");
    }
}
