package com.thanhdatpb.listingguard.api.workspace.alerts;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Set;

/** The working days of ADR-077 §6: Monday to Friday in the zone of the console, without the configured holidays. */
public record WorkingDays(ZoneId zone, Set<LocalDate> holidays) {

    public WorkingDays {
        holidays = Set.copyOf(holidays);
    }

    public LocalDate day(Instant at) {
        return LocalDate.ofInstant(at, zone);
    }

    public boolean working(LocalDate day) {
        return day.getDayOfWeek() != DayOfWeek.SATURDAY && day.getDayOfWeek() != DayOfWeek.SUNDAY && !holidays.contains(day);
    }

    /** How many working days came after the day of {@code from}, up to and including the day of {@code to}. */
    public int elapsed(Instant from, Instant to) {
        LocalDate end = day(to);
        int days = 0;
        for (LocalDate day = day(from).plusDays(1); !day.isAfter(end); day = day.plusDays(1)) {
            if (working(day)) {
                days++;
            }
        }
        return days;
    }

    /** Open for more than {@code limit} working days. */
    public boolean olderThan(Instant from, Instant now, int limit) {
        return elapsed(from, now) > limit;
    }
}
