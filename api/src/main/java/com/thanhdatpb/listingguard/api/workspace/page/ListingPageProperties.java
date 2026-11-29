package com.thanhdatpb.listingguard.api.workspace.page;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * The unified listing page (ADR-068). Off by default.
 *
 * @param enabled             whether the page is on; needs the workspace and the console
 * @param checkPerMinute      how many times a person may press "Test" (or leave a field, which asks for it) in a minute; more is a 429
 * @param optionHeaderPattern a regular expression: the passthrough columns of an Etsy listing whose header matches it are shown as the "Options" block
 */
@ConfigurationProperties(prefix = "listing-guard.workspace.listing-page")
public record ListingPageProperties(@DefaultValue("false") boolean enabled, @DefaultValue("20") int checkPerMinute,
                                    @DefaultValue("(?i)^\\s*(variations?|options?)\\b.*") String optionHeaderPattern) {

    public ListingPageProperties {
        if (checkPerMinute < 1) {
            throw new IllegalStateException("listing-guard.workspace.listing-page.check-per-minute must be at least 1.");
        }
        try {
            java.util.regex.Pattern.compile(optionHeaderPattern);
        } catch (java.util.regex.PatternSyntaxException e) {
            throw new IllegalStateException("listing-guard.workspace.listing-page.option-header-pattern is not a regular expression.", e);
        }
    }
}
