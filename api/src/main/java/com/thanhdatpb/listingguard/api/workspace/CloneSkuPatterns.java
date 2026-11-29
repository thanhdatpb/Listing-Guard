package com.thanhdatpb.listingguard.api.workspace;

import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import java.util.List;

/**
 * What the cloner asks of the SKU patterns of a project (ADR-070 §2) without knowing them: the SKUs of a clone made from the patterns of the target account's project. The one
 * implementation exists only while the variations are on; without it a clone is what it was.
 */
public interface CloneSkuPatterns {

    /**
     * Whether the project of the target account has the patterns a clone needs: a parent pattern when it makes a parent or a listing that stands alone, a child pattern when
     * it makes a child.
     */
    boolean available(java.util.UUID clientId, SellerAccount target, boolean parents, boolean children);

    /**
     * The new SKU of each source, in the order of {@code sources} (a parent before its children): a parent from the parent pattern, a child from the child pattern with the
     * SKU of its new parent. With {@code take} the numbers of the new sets are taken from the counter of the brand (call it in the transaction that writes the clone, under
     * the lock of the target account); without it the counter is only read, so the preview shows what a write would make now.
     *
     * @throws WorkspaceException {@code sku.pattern.none}, {@code sku.brand.none}, {@code sku.too_long}, {@code sku.exhausted}
     */
    List<String> forClone(Actor actor, SellerAccount target, List<Listing> sources, boolean take);
}
