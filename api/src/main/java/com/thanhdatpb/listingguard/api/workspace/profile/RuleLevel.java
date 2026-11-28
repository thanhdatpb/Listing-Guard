package com.thanhdatpb.listingguard.api.workspace.profile;

import com.thanhdatpb.listingguard.core.finding.Severity;
import java.util.Locale;
import java.util.Optional;

/** The effective level of a rule in a project (ADR-067 §2). The order is the order of strength: a level is "at most" another by its position. */
public enum RuleLevel {
    OFF, INFO, WARNING, ERROR;

    public static RuleLevel of(Severity severity) {
        return switch (severity) {
            case ERROR -> ERROR;
            case WARNING -> WARNING;
            case INFO -> INFO;
        };
    }

    public static Optional<RuleLevel> parse(String text) {
        if (text == null || text.isBlank()) {
            return Optional.empty();
        }
        try {
            return Optional.of(valueOf(text.strip().toUpperCase(Locale.ROOT)));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    public boolean atMost(RuleLevel other) {
        return ordinal() <= other.ordinal();
    }

    /** The message key tail of the level's word. */
    public String code() {
        return name().toLowerCase(Locale.ROOT);
    }
}
