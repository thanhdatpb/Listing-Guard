package com.thanhdatpb.listingguard.api.console.workspace;

import com.thanhdatpb.listingguard.api.console.editor.EditorLimits;
import com.thanhdatpb.listingguard.api.ruleset.RulesetLimitsService;
import com.thanhdatpb.listingguard.api.ruleset.RulesetNotFoundException;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.stereotype.Component;

/** The limits of the fields of a listing in the ruleset of its marketplace (ADR-062), which the page of a listing shows as the counters of its cells. */
@Component
@ConditionalOnExpression("${listing-guard.console.enabled:false} && ${listing-guard.workspace.enabled:false}")
public class EditorViews {

    private final RulesetLimitsService rulesetLimits;

    public EditorViews(RulesetLimitsService rulesetLimits) {
        this.rulesetLimits = rulesetLimits;
    }

    public EditorLimits limits(SellerAccount account, Listing listing) {
        try {
            String productType = listing.fields().path("product_type").asText("");
            return EditorLimits.of(rulesetLimits.limits(account.marketplace().name(), productType).limits());
        } catch (RulesetNotFoundException e) {
            return null;
        }
    }
}
