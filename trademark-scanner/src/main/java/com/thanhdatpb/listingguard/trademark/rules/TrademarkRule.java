package com.thanhdatpb.listingguard.trademark.rules;

import java.util.List;
import java.util.Set;

/**
 * One rule of the trademark pack. Rules run in the order the ruleset declares them, each reading what the earlier
 * ones found. A rule throws when it cannot do its work; the scanner then reports the rule as failed and keeps the
 * candidates it had before the rule ran.
 */
public interface TrademarkRule {

    /** The rule id: a key of {@code rules} in the ruleset. */
    String id();

    /** The candidates after this rule: {@code soFar} plus what this rule adds or changes. */
    List<Candidate> apply(ScanContext context, List<Candidate> soFar);

    /** The words of other texts of the same listing this rule would read as a cue ({@link ScanContext#beside}), as its lists write them; none for most rules. */
    default Set<String> cuesIn(List<List<String>> texts) {
        return Set.of();
    }

    /** The words of this rule's lists of names, in match form: the catalog holding one often does not make it an ordinary word (ADR-134). */
    default Set<String> listWords() {
        return Set.of();
    }
}
