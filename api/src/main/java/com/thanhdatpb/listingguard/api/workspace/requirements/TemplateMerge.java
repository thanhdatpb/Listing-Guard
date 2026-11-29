package com.thanhdatpb.listingguard.api.workspace.requirements;

import java.util.List;
import java.util.function.Function;
import java.util.function.ToIntFunction;

/**
 * The one place that says when the legacy finding {@code required_fields} and a finding {@code template_required_missing} are the same thing (ADR-071 §5): the
 * same field, and the template's finding is at least as strong. The page shows the two as one entry and the audit and the gate count them once; nothing stored
 * is changed.
 */
public final class TemplateMerge {

    public static final String LEGACY_RULE = "required_fields";

    private TemplateMerge() {
    }

    /**
     * Which of these findings is a {@code required_fields} that a {@code template_required_missing} of the same field says again.
     *
     * @return one flag for each finding, true for a legacy finding that is counted with the template's
     */
    public static <T> boolean[] mergedAway(List<T> findings, Function<T, String> rule, Function<T, String> field, ToIntFunction<T> weight) {
        boolean[] away = new boolean[findings.size()];
        for (int i = 0; i < findings.size(); i++) {
            T legacy = findings.get(i);
            if (!LEGACY_RULE.equals(rule.apply(legacy)) || field.apply(legacy) == null) {
                continue;
            }
            for (T other : findings) {
                if (TemplateFinding.REQUIRED_MISSING.equals(rule.apply(other)) && field.apply(legacy).equals(field.apply(other))
                        && weight.applyAsInt(other) >= weight.applyAsInt(legacy)) {
                    away[i] = true;
                    break;
                }
            }
        }
        return away;
    }

    /** True when {@code a} and {@code b} are such a pair, in either order. */
    public static boolean pair(String ruleA, String fieldA, int weightA, String ruleB, String fieldB, int weightB) {
        if (fieldA == null || !fieldA.equals(fieldB)) {
            return false;
        }
        return (LEGACY_RULE.equals(ruleA) && TemplateFinding.REQUIRED_MISSING.equals(ruleB) && weightB >= weightA)
                || (LEGACY_RULE.equals(ruleB) && TemplateFinding.REQUIRED_MISSING.equals(ruleA) && weightA >= weightB);
    }
}
