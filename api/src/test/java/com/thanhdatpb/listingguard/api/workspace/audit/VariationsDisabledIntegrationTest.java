package com.thanhdatpb.listingguard.api.workspace.audit;

import static org.assertj.core.api.Assertions.assertThat;

import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.api.workspace.family.ExportDownloads;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyChanges;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyCustomize;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyDiffs;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyExports;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyNew;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyVariations;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectSettings;
import com.thanhdatpb.listingguard.api.workspace.sku.SkuNumbers;
import com.thanhdatpb.listingguard.api.workspace.sku.SkuPatterns;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;

/**
 * With the variations off (ADR-070: the families are on, the flag of this change is not) nothing of it exists: no bean, no route, no mark on a page, no entry in the menu,
 * no mode of the clone page, and the tables of V67 stay empty however the workspace is used. The pages that were there are what they were.
 */
class VariationsDisabledIntegrationTest extends FamilyBase {

    @Autowired
    private ApplicationContext context;

    @Test
    void noBeanOfTheChangeExists() {
        for (Class<?> type : List.of(FamilyVariations.class, FamilyExports.class, FamilyChanges.class, FamilyDiffs.class, FamilyCustomize.class, FamilyNew.class, SkuPatterns.class,
                SkuNumbers.class, ExportDownloads.class)) {
            assertThat(context.getBeanNamesForType(type)).as(type.getSimpleName()).isEmpty();
        }
        assertThat(context.getBeanNamesForType(com.thanhdatpb.listingguard.api.workspace.CloneSkuPatterns.class)).isEmpty();
        assertThat(context.getBeanNamesForType(com.thanhdatpb.listingguard.api.console.VariationsNavAdvice.class)).isEmpty();
        // the SKU patterns are settings that the generic list does not show
        assertThat(ProjectSettings.all()).extracting(ProjectSettings.Definition::key).doesNotContain(ProjectSettings.SKU_PARENT_PATTERN, ProjectSettings.SKU_CHILD_PATTERN);
    }

    @Test
    void everyRouteOfTheChangeIsA404ForGetAndPost() throws Exception {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon A");
        List<Listing> family = family(w, shop, "ZB-SET", 2);
        String base = "/console/workspace/families/" + family.get(0).id();
        for (String path : List.of("/console/workspace/changes", "/console/workspace/changes/diff?member=" + family.get(0).id(), "/console/workspace/families/export?member=" + family.get(0).id(),
                base + "/add-children", base + "/customize", "/console/projects/" + w.alpha().id() + "/sku-patterns", "/console/workspace/families/export/done/x",
                "/console/workspace/families/export/download/x")) {
            // /families/export is read by the page of a family as an id that is not one (a 400 on main as well); nothing of this change answers it
            int status = status(w.owner(), path);
            assertThat(status).as("GET " + path).isIn(400, 404);
            if (!path.contains("/families/export?member=")) {
                assertThat(status).as("GET " + path).isEqualTo(404);
            }
        }
        for (String path : List.of(base + "/add-children", base + "/stop", base + "/customize", "/console/workspace/families/export", "/console/projects/" + w.alpha().id() + "/sku-patterns",
                "/console/projects/" + w.alpha().id() + "/sku-patterns/preview")) {
            int status = send(w.owner(), path, "step", "export").getResponse().getStatus();
            if (path.equals("/console/workspace/families/export")) {
                // the save of a family reads "export" as an id that is not one (a 400 on main as well)
                assertThat(status).as("POST " + path).isIn(400, 404);
            } else {
                assertThat(status).as("POST " + path).isEqualTo(404);
            }
        }
    }

    @Test
    void thePagesAreWhatTheyWereAndTheTablesStayEmpty() throws Exception {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon A");
        List<Listing> family = family(w, shop, "ZB-SET", 2);
        String html = page(w.seller(), "/console/workspace/families/" + family.get(0).id() + "?lang=en");
        for (String id : List.of("family-add\"", "family-export-open", "family-pending", "family-changed", "family-stop-open", "family-add-drawer", "family-export-dialog", "family-off-pattern",
                "family-variations.js", "lg-fam-row--new", "data-stop-child")) {
            assertThat(html).as(id).doesNotContain(id);
        }
        assertThat(html).contains("id=\"family-export\"").doesNotContain("/customize");
        assertThat(page(w.owner(), "/console/projects/" + w.alpha().id() + "?lang=en")).doesNotContain("project-sku-patterns");
        assertThat(page(w.seller(), "/console/workspace?lang=en")).doesNotContain("/console/workspace/changes");
        assertThat(send(w.seller(), "/console/workspace/clone?lang=en", "listing", family.get(0).id().toString(), "family", "1").getResponse().getContentAsString())
                .doesNotContain("value=\"project\"").contains("name=\"skuMode\" value=\"pattern\" checked");
        jdbc.update("UPDATE workspace_listing SET status = 'READY_TO_EXPORT' WHERE account_id = ?", shop.id());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM workspace_sku_counter WHERE client_id = ?", Long.class, w.client())).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM workspace_listing WHERE client_id = ? AND (added_at IS NOT NULL OR discontinued_at IS NOT NULL)", Long.class, w.client())).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM workspace_family_save WHERE client_id = ? AND kind IN ('ADD', 'STOP')", Long.class, w.client())).isZero();
    }
}
