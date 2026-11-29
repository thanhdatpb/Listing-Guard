package com.thanhdatpb.listingguard.api.workspace.audit;

import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyChanges;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyVariations;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectSettings;
import com.thanhdatpb.listingguard.api.workspace.sku.SkuNumbers;
import com.thanhdatpb.listingguard.api.workspace.sku.SkuPatterns;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * What the tests of the SKU patterns, the added variations and the export of a family (ADR-070) share: the families of {@link FamilyBase} with the variations on, and
 * the patterns of the example of the business ({BRAND}{MM}{YY}{SEQ:2}, {PARENT}N{CHILD}) in project Alpha, whose brand has the short code ZB.
 */
@TestPropertySource(properties = "listing-guard.workspace.families.variations.enabled=true")
abstract class VariationsBase extends FamilyBase {

    protected static final String PARENT_PATTERN = "{BRAND}{MM}{YY}{SEQ:2}";
    protected static final String CHILD_PATTERN = "{PARENT}N{CHILD}";

    @Autowired
    protected SkuPatterns skuPatterns;
    @Autowired
    protected SkuNumbers skuNumbers;
    @Autowired
    protected FamilyVariations variations;
    @Autowired
    protected FamilyChanges changes;
    @Autowired
    protected TransactionTemplate transactions;

    /** Runs work in one transaction, as a request does. */
    protected <T> T tx(java.util.function.Supplier<T> work) {
        return transactions.execute(status -> work.get());
    }

    protected void setPatterns(World w, String parent, String child) {
        projectStore.putSetting(w.client(), w.alpha().id(), ProjectSettings.find(ProjectSettings.SKU_PARENT_PATTERN).orElseThrow(), parent, null);
        projectStore.putSetting(w.client(), w.alpha().id(), ProjectSettings.find(ProjectSettings.SKU_CHILD_PATTERN).orElseThrow(), child, null);
    }

    /** The example patterns of the business in project Alpha. */
    protected void examplePatterns(World w) {
        setPatterns(w, PARENT_PATTERN, CHILD_PATTERN);
    }

    protected SellerAccount accountOf(World w, Listing listing) {
        return accounts.find(w.client(), listing.accountId()).orElseThrow();
    }

    protected List<UUID> ids(List<Listing> listings) {
        return listings.stream().map(Listing::id).toList();
    }
}
