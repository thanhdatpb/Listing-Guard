package com.thanhdatpb.listingguard.api.workspace.family;

import com.thanhdatpb.listingguard.api.workspace.ListingEditor;
import com.thanhdatpb.listingguard.api.workspace.StandardTargets.Kind;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccounts;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceListings;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Template;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.WorkspaceException;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.Marketplace;
import com.thanhdatpb.listingguard.api.workspace.sku.SkuPatterns;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * A new Amazon parent listing whose SKU the person did not type (ADR-070 §2): the SKU is made from the parent pattern of the project of the account, with the number of the
 * set taken from the counter in the same transaction that writes the listing and under the lock of the account, so a number is never given twice and never lost to a listing
 * that was not written. A person who typed a SKU gets the editor's own create, untouched.
 */
@Service
@VariationsEnabled
public class FamilyNew {

    private final WorkspaceAccess access;
    private final WorkspaceAccounts accounts;
    private final WorkspaceListings listings;
    private final ListingEditor editor;
    private final SkuPatterns patterns;

    public FamilyNew(WorkspaceAccess access, WorkspaceAccounts accounts, WorkspaceListings listings, ListingEditor editor, SkuPatterns patterns) {
        this.access = access;
        this.accounts = accounts;
        this.listings = listings;
        this.editor = editor;
        this.patterns = patterns;
    }

    /** Whether the project of the account has the pattern of a parent, and the account is an Amazon account: the form may say "leave the SKU empty to make it from the pattern". */
    public boolean offers(Actor actor, SellerAccount account) {
        return account.marketplace() == Marketplace.AMAZON && patterns.parentPattern(actor.clientId(), account).isPresent();
    }

    /**
     * Creates the listing. When the SKU column of {@code typed} is empty and the account has the pattern, the SKU is the next one of the pattern; otherwise this is
     * {@link ListingEditor#create}.
     */
    @Transactional
    public Listing create(Actor actor, UUID accountId, Map<String, String> typed) {
        SellerAccount account = access.account(actor, accountId).orElseThrow(() -> new WorkspaceException("account.unknown"));
        Template template = editor.templateForNew(actor.clientId(), account);
        String skuKey = editor.layout(template, account, Map.of(), true).all().stream().filter(f -> f.kind() == Kind.SKU).map(ListingEditor.Field::key).findFirst().orElse(null);
        boolean blank = skuKey != null && typed.getOrDefault(skuKey, "").isBlank();
        if (!blank || !offers(actor, account)) {
            return editor.create(actor, accountId, typed);
        }
        if (!access.can(actor, com.thanhdatpb.listingguard.api.workspace.project.ProjectPermissions.Operation.IMPORT, accountId, null)) {
            throw new WorkspaceException("forbidden");
        }
        listings.lockAccount(accountId);
        Map<String, String> withSku = new LinkedHashMap<>(typed);
        withSku.put(skuKey, patterns.nextParent(actor.clientId(), account));
        return editor.create(actor, accountId, withSku);
    }
}
