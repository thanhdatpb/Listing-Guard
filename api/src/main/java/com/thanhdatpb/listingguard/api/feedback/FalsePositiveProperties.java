package com.thanhdatpb.listingguard.api.feedback;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * How false positives are counted for review (FP-1, ADR-088): the window a "Cần chỉnh" list looks back over, and how many
 * "báo nhầm" verdicts mark an entry, a rule or a label as needing adjustment. A value that makes no sense stops the start-up.
 *
 * @param windowDays how many days back from now the count covers (1 to 365)
 * @param threshold  how many false positives mark a row as needing adjustment: more than this many (0 flags a single one)
 */
@ConfigurationProperties(prefix = "listing-guard.trademark.false-positives")
public record FalsePositiveProperties(
        @DefaultValue("30") int windowDays,
        @DefaultValue("3") int threshold) {

    public FalsePositiveProperties {
        if (windowDays < 1 || windowDays > 365) {
            throw new IllegalArgumentException("listing-guard.trademark.false-positives.window-days must be between 1 and 365");
        }
        if (threshold < 0) {
            throw new IllegalArgumentException("listing-guard.trademark.false-positives.threshold must be at least 0");
        }
    }
}
