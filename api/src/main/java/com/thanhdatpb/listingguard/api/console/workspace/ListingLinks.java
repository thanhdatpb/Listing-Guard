package com.thanhdatpb.listingguard.api.console.workspace;

import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.stereotype.Component;

/**
 * Where a link to a listing leads: the page of the listing in the app. The list, the list by family, the work queue and the quick search ask here, so they
 * cannot disagree.
 */
@Component
@ConditionalOnExpression("${listing-guard.console.enabled:false} && ${listing-guard.workspace.enabled:false}")
public class ListingLinks {

    /** The address a listing is opened at. */
    public String open(UUID listingId) {
        return "/app/listings/" + listingId;
    }
}
