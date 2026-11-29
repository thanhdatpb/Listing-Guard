package com.thanhdatpb.listingguard.api.workspace.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.thanhdatpb.listingguard.api.workspace.WorkspaceExports;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.WorkspaceException;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ListingStatus;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyExports;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyExports.Options;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyExports.Scope;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyVariations;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * The export of whole sets by scope (ADR-070 §4): each scope chooses its own rows, only those rows pass the gate and leave, and the hash of exactly those rows is the
 * one of the export. The end state is read from the database after the export, never from what the call returned.
 */
class FamilyExportIntegrationTest extends VariationsBase {

    @Autowired
    private FamilyExports familyExports;

    private Options txt(Scope scope) {
        return new Options(scope, true, false, "", "", WorkspaceExports.Kind.BULK, WorkspaceExports.Medium.TXT, null, false, false, false, null);
    }

    private String file(WorkspaceExports.Result result) {
        assertThat(result.files()).hasSize(1);
        return new String(result.files().get(0).bytes(), StandardCharsets.UTF_8);
    }

    private String hashOf(Listing listing) {
        return jdbc.queryForObject("SELECT exported_hash FROM workspace_listing WHERE id = ?", String.class, listing.id());
    }

    private long versionOf(Listing listing) {
        return fresh(listing).version();
    }

    /** A set of the account that was exported whole and where child 2 was edited and a new child (Pink) was added since. Returns the set, the edited child and the new one. */
    private record Scenario(World w, SellerAccount shop, List<Listing> family, Listing edited, Listing added, Listing untouched) {
    }

    private Scenario postedSetWithChanges() {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon A");
        examplePatterns(w);
        List<Listing> family = familyWithAction(w, shop, "ZB-SET", 3);
        settle(shop, ListingStatus.EXPORTED);
        Listing edited = family.get(2);
        edit(w, edited, Map.of("item_name", "Plain mug Blue, new title"));
        variations.create(actorOf(w.seller()), new FamilyVariations.Request(family.get(0).id(), family.get(1).id(), "color_name", "Pink", "", null), 1);
        cleanAgain(shop);
        return new Scenario(w, shop, family, edited, bySku(w.team(), shop, "ZB-SETN1"), family.get(1));
    }

    @Test
    void theWholeSetGoesAsOneFileAndEveryRowGetsTheHashOfThisExport() {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon A");
        List<Listing> family = familyWithAction(w, shop, "ZB-SET", 3);
        settle(shop, ListingStatus.READY_TO_EXPORT);
        FamilyExports.Plan plan = familyExports.plan(actorOf(w.seller()), List.of(family.get(0).id()), txt(Scope.WHOLE));
        assertThat(plan.counts()).containsEntry(Scope.WHOLE, 4);
        assertThat(plan.rows()).hasSize(4);
        WorkspaceExports.Result result = familyExports.export(actorOf(w.seller()), List.of(family.get(0).id()), txt(Scope.WHOLE), 4);
        assertThat(result.exported()).isEqualTo(4);
        assertThat(file(result).lines().filter(l -> l.contains("ZB-SET")).count()).isEqualTo(4);
        for (Listing l : family) {
            Listing now = fresh(l);
            assertThat(now.status()).isEqualTo(ListingStatus.EXPORTED);
            assertThat(hashOf(l)).isEqualTo(now.contentHash());
        }
    }

    @Test
    void onlyTheNewAndTheChangedChildrenGoWithTheParentAndOnlyTheyGetTheHash() {
        Scenario s = postedSetWithChanges();
        long untouchedVersion = versionOf(s.untouched());
        String untouchedHash = hashOf(s.untouched());
        FamilyExports.Plan plan = familyExports.plan(actorOf(s.w().seller()), List.of(s.family().get(0).id()), txt(Scope.CHANGED));
        assertThat(plan.counts()).containsEntry(Scope.WHOLE, 5).containsEntry(Scope.CHANGED, 3);
        assertThat(plan.rows()).extracting(FamilyExports.Row::sku).containsExactlyInAnyOrder("ZB-SET", "ZB-SET-02", "ZB-SETN1");
        assertThat(plan.rows()).extracting(FamilyExports.Row::why).containsExactlyInAnyOrder(FamilyExports.Why.PARENT, FamilyExports.Why.CHANGED, FamilyExports.Why.NEW);
        WorkspaceExports.Result result = familyExports.export(actorOf(s.w().seller()), List.of(s.family().get(0).id()), txt(Scope.CHANGED), 3);
        assertThat(result.exported()).isEqualTo(3);
        String text = file(result);
        assertThat(text).contains("ZB-SETN1").contains("ZB-SET-02").doesNotContain("ZB-SET-01\t");
        for (Listing l : List.of(s.family().get(0), s.edited(), s.added())) {
            assertThat(hashOf(l)).isEqualTo(fresh(l).contentHash());
        }
        // the row that was not in the file is untouched: same version, same hash
        assertThat(versionOf(s.untouched())).isEqualTo(untouchedVersion);
        assertThat(hashOf(s.untouched())).isEqualTo(untouchedHash);
        // nothing is left to export
        assertThat(changes.pending(s.w().client(), null, s.shop().id(), null, 1, 50).items()).isEmpty();
        // the new child keeps the status of the set it joined
        assertThat(fresh(s.added()).status()).isEqualTo(ListingStatus.EXPORTED);
    }

    @Test
    void theParentIsLeftOutWhenThePersonSaysNo() {
        Scenario s = postedSetWithChanges();
        Options options = new Options(Scope.CHANGED, false, false, "", "", WorkspaceExports.Kind.BULK, WorkspaceExports.Medium.TXT, null, false, false, false, null);
        FamilyExports.Plan plan = familyExports.plan(actorOf(s.w().seller()), List.of(s.family().get(0).id()), options);
        assertThat(plan.rows()).extracting(FamilyExports.Row::sku).containsExactlyInAnyOrder("ZB-SET-02", "ZB-SETN1");
        WorkspaceExports.Result result = familyExports.export(actorOf(s.w().seller()), List.of(s.family().get(0).id()), options, 2);
        assertThat(result.exported()).isEqualTo(2);
        assertThat(file(result).lines().noneMatch(l -> l.startsWith("ZB-SET\t"))).as("no row of the parent").isTrue();
    }

    @Test
    void theScopeOfIssuesTakesTheChildrenWithAWarningOrAnErrorAndTheOnesEditedSinceTheirExport() {
        Scenario s = postedSetWithChanges();
        // child 1 has a warning now
        jdbc.update("UPDATE workspace_listing_audit SET warning_count = 2, state = 'WARNING' WHERE listing_id = ?", s.untouched().id());
        FamilyExports.Plan plan = familyExports.plan(actorOf(s.w().seller()), List.of(s.family().get(0).id()), txt(Scope.FINDINGS));
        assertThat(plan.rows()).extracting(FamilyExports.Row::sku).containsExactlyInAnyOrder("ZB-SET", "ZB-SET-01", "ZB-SET-02");
        assertThat(plan.rows()).filteredOn(r -> r.sku().equals("ZB-SET-01")).extracting(FamilyExports.Row::why).containsExactly(FamilyExports.Why.ISSUE);
    }

    @Test
    void aRowTheGateHoldsBackStaysAtHomeAndTheOthersGo() {
        Scenario s = postedSetWithChanges();
        jdbc.update("UPDATE workspace_listing_audit SET error_count = 1, state = 'ERROR' WHERE listing_id = ?", s.edited().id());
        String hashBefore = hashOf(s.edited());
        FamilyExports.Plan plan = familyExports.plan(actorOf(s.w().seller()), List.of(s.family().get(0).id()), txt(Scope.CHANGED));
        assertThat(plan.preview().held()).extracting(WorkspaceExports.Held::sku).containsExactly("ZB-SET-02");
        assertThat(plan.preview().held().get(0).why()).isEqualTo("gate");
        assertThat(plan.preview().exportable()).isEqualTo(2);
        WorkspaceExports.Result result = familyExports.export(actorOf(s.w().seller()), List.of(s.family().get(0).id()), txt(Scope.CHANGED), 2);
        assertThat(result.exported()).isEqualTo(2);
        assertThat(hashOf(s.edited())).as("a held row keeps the hash of its last export").isEqualTo(hashBefore).isNotEqualTo(fresh(s.edited()).contentHash());
        assertThat(hashOf(s.added())).isEqualTo(fresh(s.added()).contentHash());
    }

    @Test
    void aSetNobodyHasExportedHasNoSinceTheLastExportSoEveryRowIsNew() {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon A");
        List<Listing> family = familyWithAction(w, shop, "ZB-SET", 2);
        settle(shop, ListingStatus.READY_TO_EXPORT);
        FamilyExports.Plan plan = familyExports.plan(actorOf(w.seller()), List.of(family.get(1).id()), txt(Scope.CHANGED));
        assertThat(plan.neverExported()).isEqualTo(1);
        assertThat(plan.rows()).hasSize(3).extracting(FamilyExports.Row::why).containsOnly(FamilyExports.Why.NEW, FamilyExports.Why.PARENT);
    }

    @Test
    void aStoppedChildGoesAsARowOfTheOperationDeleteAndOnlyWhenAsked() {
        Scenario s = postedSetWithChanges();
        variations.stop(actorOf(s.w().seller()), s.family().get(0).id(), List.of(s.untouched().id()), true);
        cleanAgain(s.shop());
        Options without = txt(Scope.CHANGED);
        assertThat(familyExports.plan(actorOf(s.w().seller()), List.of(s.family().get(0).id()), without).rows()).extracting(FamilyExports.Row::sku)
                .doesNotContain("ZB-SET-01");
        Options with = new Options(Scope.CHANGED, true, true, "PartialUpdate", "", WorkspaceExports.Kind.BULK, WorkspaceExports.Medium.TXT, null, false, false, false, null);
        FamilyExports.Plan plan = familyExports.plan(actorOf(s.w().seller()), List.of(s.family().get(0).id()), with);
        assertThat(plan.stoppedPending()).isEqualTo(1);
        assertThat(plan.rows()).extracting(FamilyExports.Row::sku).contains("ZB-SET-01");
        WorkspaceExports.Result result = familyExports.export(actorOf(s.w().seller()), List.of(s.family().get(0).id()), with, plan.rows().size());
        String text = file(result);
        String deleted = text.lines().filter(l -> l.contains("ZB-SET-01")).findFirst().orElseThrow();
        assertThat(deleted).endsWith("Delete");
        assertThat(text.lines().filter(l -> l.contains("ZB-SETN1")).findFirst().orElseThrow()).endsWith("PartialUpdate");
        // once the delete row is out, the child is not pending any more
        assertThat(changes.pending(s.w().client(), null, s.shop().id(), null, 1, 50).items()).isEmpty();
    }

    @Test
    void aTemplateWithoutTheColumnOfTheOperationCannotWriteADeleteRow() {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon A");
        List<Listing> family = family(w, shop, "ZB-SET", 2);
        settle(shop, ListingStatus.EXPORTED);
        variations.stop(actorOf(w.seller()), family.get(0).id(), List.of(family.get(1).id()), true);
        Options with = new Options(Scope.CHANGED, true, true, "", "", WorkspaceExports.Kind.BULK, WorkspaceExports.Medium.TXT, null, false, false, false, null);
        FamilyExports.Plan plan = familyExports.plan(actorOf(w.seller()), List.of(family.get(0).id()), with);
        assertThat(plan.operationColumn()).isFalse();
        assertThat(plan.problems()).contains("operation.nocolumn");
        assertThat(plan.canExport()).isFalse();
    }

    @Test
    void aCountThatIsNotTheOneThePersonSawStopsTheExportAndWritesNothing() {
        Scenario s = postedSetWithChanges();
        String hashBefore = hashOf(s.added());
        assertThatThrownBy(() -> familyExports.export(actorOf(s.w().seller()), List.of(s.family().get(0).id()), txt(Scope.CHANGED), 2))
                .isInstanceOf(WorkspaceException.class).extracting(e -> ((WorkspaceException) e).code()).isEqualTo("export.changed");
        assertThat(hashOf(s.added())).isEqualTo(hashBefore);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM workspace_export_log WHERE client_id = ?", Long.class, s.w().client())).isZero();
    }

    @Test
    void aPersonWhoMayNotExportSeesEveryRowHeldAndNothingLeaves() {
        Scenario s = postedSetWithChanges();
        FamilyExports.Plan plan = familyExports.plan(actorOf(s.w().reviewer()), List.of(s.family().get(0).id()), txt(Scope.CHANGED));
        assertThat(plan.preview().exportable()).isZero();
        assertThat(plan.preview().held()).extracting(WorkspaceExports.Held::why).containsOnly("forbidden");
        assertThat(plan.canExport()).isFalse();
    }

    @Test
    void aPersonOutsideTheProjectDoesNotSeeTheSet() {
        Scenario s = postedSetWithChanges();
        assertThatThrownBy(() -> familyExports.plan(actorOf(s.w().outsider()), List.of(s.family().get(0).id()), txt(Scope.CHANGED))).isInstanceOf(WorkspaceException.class)
                .extracting(e -> ((WorkspaceException) e).code()).isEqualTo("listing.unknown");
    }

    @Test
    void severalSetsOfTheSameAccountGoInOneFile() {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon A");
        List<Listing> one = familyWithAction(w, shop, "ZB-ONE", 2);
        List<Listing> two = familyWithAction(w, shop, "ZB-TWO", 2);
        settle(shop, ListingStatus.READY_TO_EXPORT);
        List<UUID> picked = List.of(one.get(1).id(), two.get(0).id());
        FamilyExports.Plan plan = familyExports.plan(actorOf(w.seller()), picked, txt(Scope.WHOLE));
        assertThat(plan.families()).hasSize(2);
        WorkspaceExports.Result result = familyExports.export(actorOf(w.seller()), picked, txt(Scope.WHOLE), 6);
        assertThat(result.exported()).isEqualTo(6);
        assertThat(file(result).lines().filter(l -> l.contains("ZB-ONE") || l.contains("ZB-TWO")).count()).isEqualTo(6);
    }

    @Test
    void setsOfTwoAccountsAreRefused() {
        World w = world();
        SellerAccount first = amazonShop(w, "Amazon A");
        SellerAccount second = accounts.create(w.client(), com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.Marketplace.AMAZON, "Amazon B", null,
                com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ExportFormat.XLSM, w.alpha().id(), w.brand().id());
        List<Listing> one = familyWithAction(w, first, "ZB-ONE", 2);
        List<Listing> two = familyWithAction(w, second, "ZB-TWO", 2);
        assertThatThrownBy(() -> familyExports.plan(actorOf(w.seller()), List.of(one.get(0).id(), two.get(0).id()), txt(Scope.WHOLE))).isInstanceOf(WorkspaceException.class)
                .extracting(e -> ((WorkspaceException) e).code()).isEqualTo("export.accounts");
    }
}
