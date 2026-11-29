package com.thanhdatpb.listingguard.api.workspace.family;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * The Amazon product families (ADR-069). Off by default.
 *
 * @param enabled       whether the families are on; needs the workspace, the console and the unified listing page
 * @param historyLimit  how many saves of a family the history page lists
 * @param previewRows   how many changed cells of an operation on the grid the preview lists one by one (the count is always of all)
 */
@ConfigurationProperties(prefix = "listing-guard.workspace.families")
public record FamilyProperties(@DefaultValue("false") boolean enabled, @DefaultValue("50") int historyLimit, @DefaultValue("30") int previewRows) {

    public FamilyProperties {
        if (historyLimit < 1 || previewRows < 1) {
            throw new IllegalStateException("listing-guard.workspace.families.history-limit and preview-rows must be at least 1.");
        }
    }
}
