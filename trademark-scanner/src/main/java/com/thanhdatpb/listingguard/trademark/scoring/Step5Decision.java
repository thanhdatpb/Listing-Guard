package com.thanhdatpb.listingguard.trademark.scoring;

/**
 * One extension's contextual contribution to a finding.
 *
 * <p>A quiet extension returns {@link #unchanged(Step5Level)}. {@code needsLookup} is independent of
 * the level: a reviewer may need to check a register even when the listing is currently OK, and a
 * famous mark can be actionable without a lookup.</p>
 */
public record Step5Decision(Step5Level level, boolean needsLookup, String note) {

    public Step5Decision {
        if (level == null) {
            throw new IllegalArgumentException("a step-5 decision needs a level");
        }
        note = note == null ? "" : note.strip();
    }

    public static Step5Decision unchanged(Step5Level current) {
        return new Step5Decision(current, false, "");
    }

    public static Step5Decision of(Step5Level level, boolean needsLookup, String note) {
        return new Step5Decision(level, needsLookup, note);
    }
}
