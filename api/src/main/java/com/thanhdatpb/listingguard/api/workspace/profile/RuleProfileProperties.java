package com.thanhdatpb.listingguard.api.workspace.profile;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * The rule profiles of the projects (ADR-067). Off by default.
 *
 * @param enabled                whether the profiles are on; needs the workspace and the projects
 * @param occurrenceDays         the days the page counts how often a rule found something in a project
 * @param feedbackDays           the days of verdicts (ADR-034) the false-positive rate is made of
 * @param falsePositiveThreshold a rule whose rate is above this (and has enough verdicts) is marked "to review"
 * @param minVerdicts            the fewest verdicts a rate is read from
 */
@ConfigurationProperties(prefix = "listing-guard.workspace.rule-profiles")
public record RuleProfileProperties(@DefaultValue("false") boolean enabled, @DefaultValue("30") int occurrenceDays,
                                    @DefaultValue("90") int feedbackDays, @DefaultValue("0.20") double falsePositiveThreshold,
                                    @DefaultValue("10") int minVerdicts) {
}
