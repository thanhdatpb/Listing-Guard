package com.thanhdatpb.listingguard.api.workspace.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.thanhdatpb.listingguard.api.workspace.WorkspaceExports;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.WorkspaceException;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ListingStatus;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyCustomize;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyExports;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** The customize (Amazon Custom) rows of a set (ADR-070 §6): what each child has, the copy of one row to the whole set or to the children chosen, who may, and the export by scope. */
class VariationsCustomizeIntegrationTest extends VariationsBase {

    @Autowired
    private FamilyCustomize customize;
    @Autowired
    private FamilyExports familyExports;

    private record Setup(World w, SellerAccount shop, List<Listing> family) {
    }

    private Setup setup() {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon A");
        List<Listing> family = family(w, shop, "ZB-SET", 3);
        importCustom(w, shop, List.of(List.of("ZB-SET-01", "Front", "Your name"), List.of("ZB-SET-03", "Back", "Old text"), List.of("OTHER-SET-9", "Front", "Not ours")));
        return new Setup(w, shop, family);
    }

    private Map<String, Object> row(SellerAccount shop, String sku) {
        return jdbc.queryForMap("SELECT sku, data::text AS data, content_hash, version FROM workspace_customization WHERE account_id = ? AND sku = ?", shop.id(), sku);
    }

    @Test
    void theViewShowsWhichMembersHaveARowAndWhatItSays() {
        Setup s = setup();
        FamilyCustomize.View view = customize.view(actorOf(s.w().seller()), s.family().get(0).id());
        assertThat(view.hasTemplate()).isTrue();
        assertThat(view.customized()).isEqualTo(2);
        assertThat(view.rows()).extracting(FamilyCustomize.Row::sku).containsExactly("ZB-SET", "ZB-SET-01", "ZB-SET-02", "ZB-SET-03");
        assertThat(view.rows()).filteredOn(FamilyCustomize.Row::has).extracting(FamilyCustomize.Row::sku).containsExactly("ZB-SET-01", "ZB-SET-03");
        assertThat(view.rows().get(1).cells()).extracting(FamilyCustomize.Cell::value).contains("Front", "Your name");
    }

    @Test
    void theRowOfOneChildIsCopiedToTheWholeSetWithOnlyTheSkuChangedAndTheParentIsLeftOut() {
        Setup s = setup();
        FamilyCustomize.Applied applied = customize.apply(actorOf(s.w().seller()), s.family().get(0).id(), s.family().get(1).id(), true, Set.of());
        // the two other children get it (one of them had another row, which is replaced); the source and the parent do not
        assertThat(applied.written()).isEqualTo(2);
        assertThat(applied.unchanged()).isZero();
        for (String sku : List.of("ZB-SET-02", "ZB-SET-03")) {
            String data = row(s.shop(), sku).get("data").toString();
            assertThat(data).contains("\"" + sku + "\"").contains("Front").contains("Your name").doesNotContain("Old text");
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM workspace_customization WHERE account_id = ? AND sku = 'ZB-SET'", Long.class, s.shop().id())).isZero();
        // the row that was copied is untouched, and the one of another set is too
        assertThat(row(s.shop(), "ZB-SET-01").get("data").toString()).contains("Your name");
        assertThat(row(s.shop(), "OTHER-SET-9").get("data").toString()).contains("Not ours");
        // a second time nothing is written: every target has exactly that row
        FamilyCustomize.Applied again = customize.apply(actorOf(s.w().seller()), s.family().get(0).id(), s.family().get(1).id(), true, Set.of());
        assertThat(again.written()).isZero();
        assertThat(again.unchanged()).isEqualTo(2);
        assertThat(row(s.shop(), "ZB-SET-02").get("version").toString()).isEqualTo("0");
    }

    @Test
    void onlyTheChildrenChosenGetTheRow() {
        Setup s = setup();
        FamilyCustomize.Applied applied = customize.apply(actorOf(s.w().seller()), s.family().get(0).id(), s.family().get(1).id(), false, Set.of(s.family().get(2).id()));
        assertThat(applied.written()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM workspace_customization WHERE account_id = ? AND sku = 'ZB-SET-02'", Long.class, s.shop().id())).isEqualTo(1);
        assertThat(row(s.shop(), "ZB-SET-03").get("data").toString()).contains("Old text");
        assertThatThrownBy(() -> customize.apply(actorOf(s.w().seller()), s.family().get(0).id(), s.family().get(1).id(), false, Set.of()))
                .isInstanceOf(WorkspaceException.class).extracting(e -> ((WorkspaceException) e).code()).isEqualTo("customize.none");
        assertThatThrownBy(() -> customize.apply(actorOf(s.w().seller()), s.family().get(0).id(), s.family().get(0).id(), true, Set.of())).isInstanceOf(WorkspaceException.class)
                .extracting(e -> ((WorkspaceException) e).code()).isEqualTo("customize.source");
    }

    @Test
    void aPersonWhoMayNotChangeTheSetCannotCopyAndNothingIsWritten() {
        Setup s = setup();
        assertThatThrownBy(() -> customize.apply(actorOf(s.w().reviewer()), s.family().get(0).id(), s.family().get(1).id(), true, Set.of())).isInstanceOf(WorkspaceException.class)
                .extracting(e -> ((WorkspaceException) e).code()).isEqualTo("forbidden");
        assertThatThrownBy(() -> customize.apply(actorOf(s.w().outsider()), s.family().get(0).id(), s.family().get(1).id(), true, Set.of())).isInstanceOf(WorkspaceException.class)
                .extracting(e -> ((WorkspaceException) e).code()).isEqualTo("listing.unknown");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM workspace_customization WHERE account_id = ?", Long.class, s.shop().id())).isEqualTo(3);
    }

    @Test
    void theCustomizeRowsGoOutByTheSameScopeAndNoStatusChanges() {
        Setup s = setup();
        settle(s.shop(), ListingStatus.EXPORTED);
        edit(s.w(), s.family().get(1), Map.of("item_name", "Plain mug Red, edited"));
        cleanAgain(s.shop());
        FamilyExports.Options options = new FamilyExports.Options(FamilyExports.Scope.CHANGED, true, false, "", "", WorkspaceExports.Kind.CUSTOM, WorkspaceExports.Medium.TXT, null, false, false,
                false, null);
        FamilyExports.Plan plan = familyExports.plan(actorOf(s.w().seller()), List.of(s.family().get(0).id()), options);
        // the edited child (it has a row) is the only row with a customize row among the chosen; the parent has none
        assertThat(plan.rows()).extracting(FamilyExports.Row::sku).containsExactlyInAnyOrder("ZB-SET", "ZB-SET-01");
        assertThat(plan.preview().exportable()).isEqualTo(1);
        assertThat(plan.preview().missingCustom()).isEqualTo(1);
        String hash = jdbc.queryForObject("SELECT exported_hash FROM workspace_listing WHERE id = ?", String.class, s.family().get(1).id());
        WorkspaceExports.Result result = familyExports.export(actorOf(s.w().seller()), List.of(s.family().get(0).id()), options, 1);
        assertThat(result.exported()).isEqualTo(1);
        String text = new String(result.files().get(0).bytes(), StandardCharsets.UTF_8);
        assertThat(text).contains("ZB-SET-01").contains("Your name").doesNotContain("ZB-SET-03");
        // a Custom export marks nothing as exported: the child is still changed since the export of the bulk file
        assertThat(jdbc.queryForObject("SELECT exported_hash FROM workspace_listing WHERE id = ?", String.class, s.family().get(1).id())).isEqualTo(hash);
        assertThat(changes.pending(s.w().client(), null, s.shop().id(), null, 1, 50).items()).singleElement().satisfies(p -> assertThat(p.changed()).isEqualTo(1));
    }
}
