package com.thanhdatpb.listingguard.api.workspace.audit;

import static org.assertj.core.api.Assertions.assertThat;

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

}
