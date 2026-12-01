package com.thanhdatpb.listingguard.api.console;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import org.springframework.context.i18n.LocaleContextHolder;

/**
 * A time as the console prints it (ADR-042, ADR-076): the pattern is the language's own ({@code format.datetime} of the messages,
 * "17/11/2026 15:33" in Vietnamese, "Nov 17, 2026 15:33" in English), in the zone the deployment configures
 * ({@code listing-guard.console.time-zone}, UTC when unset), and every time says its zone right after it: "17/11/2026 15:33 (UTC+7)",
 * or "(UTC)" where the console runs in UTC. A reader never has to guess which clock a page uses. What is stored does not change: an
 * instant in UTC; only the text moves.
 *
 * <p>The day of a time ({@link #date}, {@link #dayMonth}) is the day in the same zone. A period of whole UTC days (a report, a quota, a
 * weekly chart) is not printed here: it keeps its UTC days and says so (ADR-076).
 */
public final class ConsoleDates {

    private static final DateTimeFormatter FILE_STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");

    private ConsoleDates() {
    }

    /** The instant in the console's zone, in the pattern of the language of the request, with the zone after it. */
    public static String dateTime(ConsoleMessages messages, Instant instant) {
        String text = DateTimeFormatter.ofPattern(messages.get("format.datetime"), LocaleContextHolder.getLocale()).withZone(messages.zone())
                .format(instant);
        return messages.get("format.datetime.zoned", text, zoneLabel(messages, instant));
    }

    /** The day of the instant in the console's zone ({@code format.date}). */
    public static String date(ConsoleMessages messages, Instant instant) {
        return DateTimeFormatter.ofPattern(messages.get("format.date"), LocaleContextHolder.getLocale()).withZone(messages.zone()).format(instant);
    }

    /** The day and month of the instant in the console's zone ({@code format.daymonth}). */
    public static String dayMonth(ConsoleMessages messages, Instant instant) {
        return DateTimeFormatter.ofPattern(messages.get("format.daymonth"), LocaleContextHolder.getLocale()).withZone(messages.zone())
                .format(instant);
    }

    /**
     * The short name of the console's zone at that instant, from its offset: "UTC" for no offset, else "UTC+7", "UTC+5:30", "UTC-3".
     * It comes from the configured zone, so a zone with summer time says the offset of the day it prints.
     */
    public static String zoneLabel(ConsoleMessages messages, Instant at) {
        int seconds = messages.zone().getRules().getOffset(at).getTotalSeconds();
        if (seconds == 0) {
            return messages.get("time.zone.utc");
        }
        int minutes = Math.abs(seconds) / 60;
        String offset = (seconds < 0 ? "-" : "+") + (minutes / 60) + (minutes % 60 == 0 ? "" : String.format(":%02d", minutes % 60));
        return messages.get("time.zone.offset", offset);
    }

    /** The time in the name of an exported file, {@code yyyyMMdd-HHmmss} in {@code zone}. */
    public static String fileStamp(ZoneId zone, Instant instant) {
        return FILE_STAMP.withZone(zone).format(instant);
    }

    /** A stored time as an instant: the database and the services give an {@link Instant} or a time with an offset. */
    static Instant instant(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof Instant instant) {
            return instant;
        }
        if (value instanceof OffsetDateTime time) {
            return time.toInstant();
        }
        if (value instanceof ZonedDateTime time) {
            return time.toInstant();
        }
        if (value instanceof java.sql.Timestamp time) {
            return time.toInstant();
        }
        throw new IllegalArgumentException("Not a stored time: " + value.getClass().getName());
    }

    /** {@code UTC} itself, for the periods that stay in UTC days. */
    static final ZoneId UTC = ZoneOffset.UTC;
}
