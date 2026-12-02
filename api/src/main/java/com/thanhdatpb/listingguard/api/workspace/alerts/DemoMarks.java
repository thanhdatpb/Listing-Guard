package com.thanhdatpb.listingguard.api.workspace.alerts;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Optional;

/**
 * The source id of a fictional mark that {@code demo catalog add-mark} put into the DEMO catalog (ADR-077 §8): {@code demo-added:<status date>:<word>}.
 * A catalog file carries no date for one mark, so the demo keeps it here; every other source id says nothing.
 */
public final class DemoMarks {

    private static final String PREFIX = "demo-added:";

    private DemoMarks() {
    }

    public static String sourceId(LocalDate statusDate, String suffix) {
        return PREFIX + statusDate + ":" + suffix;
    }

    public static Optional<LocalDate> statusDate(List<String> sourceIds) {
        for (String id : sourceIds) {
            if (id.startsWith(PREFIX) && id.length() >= PREFIX.length() + 10) {
                try {
                    return Optional.of(LocalDate.parse(id.substring(PREFIX.length(), PREFIX.length() + 10)));
                } catch (DateTimeParseException e) {
                    return Optional.empty();
                }
            }
        }
        return Optional.empty();
    }
}
