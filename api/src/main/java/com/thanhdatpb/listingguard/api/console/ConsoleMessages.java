package com.thanhdatpb.listingguard.api.console;

import java.util.Locale;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.MessageSource;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.stereotype.Component;

/**
 * The console's way to a message (ADR-028): the sentences its Java builds for a page, and the two lookups a template cannot do
 * with {@code #{...}} alone. It is the bean {@code consoleMessages}, so a template reaches it as {@code ${@consoleMessages...}}.
 *
 * <p>Every argument is turned into text before the lookup, so a number is never formatted with the grouping of the page's
 * language ("1,000" against "1.000"). A missing key is an exception, not text on a page: a test holds that every key in use
 * exists, so it does not happen in a running console.
 */
@Component("consoleMessages")
@ConditionalOnProperty(prefix = "listing-guard.console", name = "enabled", havingValue = "true")
public class ConsoleMessages {

    private static final String RULE_PREFIX = "rule.";

    private final MessageSource source;
    private final java.time.ZoneId zone;

    /** Messages that print a time in UTC: a unit test without settings. */
    public ConsoleMessages(MessageSource source) {
        this(source, java.time.ZoneOffset.UTC);
    }

    /** Messages that print a time in {@code zone} (ADR-076). */
    public ConsoleMessages(MessageSource source, java.time.ZoneId zone) {
        this.source = source;
        this.zone = zone;
    }

    @org.springframework.beans.factory.annotation.Autowired
    public ConsoleMessages(MessageSource source, ConsoleProperties properties) {
        this(source, properties.zone());
    }

    /** The zone a time is printed in: {@code listing-guard.console.time-zone}, UTC when unset (ADR-076). */
    public java.time.ZoneId zone() {
        return zone;
    }

    /**
     * A stored time as the console prints it, for a template: an {@link java.time.Instant} or a time with an offset (the database
     * gives both), in {@link #zone()} and with the zone after it. Empty for no time.
     */
    public String dateTime(Object value) {
        java.time.Instant instant = ConsoleDates.instant(value);
        return instant == null ? "" : ConsoleDates.dateTime(this, instant);
    }

    /** The day of a stored time in {@link #zone()} ({@code format.date}), for a template. Empty for no time. */
    public String date(Object value) {
        java.time.Instant instant = ConsoleDates.instant(value);
        return instant == null ? "" : ConsoleDates.date(this, instant);
    }

    /** The day and month of a stored time in {@link #zone()} ({@code format.daymonth}), for a template. Empty for no time. */
    public String dayMonth(Object value) {
        java.time.Instant instant = ConsoleDates.instant(value);
        return instant == null ? "" : ConsoleDates.dayMonth(this, instant);
    }

    /**
     * The UTC day of a time that ends a period of whole UTC days, such as the reset of the monthly quota (ADR-076 keeps those in UTC); the
     * page says "(UTC)" beside it. Empty for no time.
     */
    public String utcDate(Object value) {
        java.time.Instant instant = ConsoleDates.instant(value);
        return instant == null ? "" : java.time.format.DateTimeFormatter.ofPattern(get("format.date"), LocaleContextHolder.getLocale())
                .withZone(ConsoleDates.UTC).format(instant);
    }

    /** The message in the language of the current request. */
    public String get(String code, Object... args) {
        return get(LocaleContextHolder.getLocale(), code, args);
    }

    /**
     * The message, or {@code fallback} when no language has the key. For a name that comes from data and not from a screen: the
     * product type of an imported POD profile (ADR-048) has no translation until someone writes one.
     */
    public String getOrDefault(String code, String fallback) {
        return source.getMessage(code, null, fallback, LocaleContextHolder.getLocale());
    }

    public String get(Locale locale, String code, Object... args) {
        Object[] text = new Object[args.length];
        for (int i = 0; i < args.length; i++) {
            text[i] = String.valueOf(args[i]);
        }
        return source.getMessage(code, text.length == 0 ? null : text, locale);
    }

    public String pilotPack(String id) {
        return get("pilot.pack." + id);
    }

    public String trademarkOwnerCount(String message, Long count) {
        return count == null ? message : message + " " + get("trademark.owner.count", count);
    }

    /** What the rule checks, in the language of the page; {@code null} when no language has a sentence for it. */
    public String ruleExplanation(String ruleId) {
        return ruleExplanation(LocaleContextHolder.getLocale(), ruleId);
    }

    public String ruleExplanation(Locale locale, String ruleId) {
        if (ruleId == null || ruleId.isBlank()) {
            return null;
        }
        return source.getMessage(RULE_PREFIX + ruleId, null, null, locale);
    }

    /**
     * The statement of this language about the trademark result, to print above the ruleset's own disclaimer. {@code null} when it
     * is the same text as the disclaimer, so a page never says one thing twice. The disclaimer itself is never changed or
     * replaced by this.
     */
    public String disclaimerNote(String disclaimer) {
        String note = get("trademark.disclaimer.note");
        return disclaimer != null && disclaimer.strip().equals(note.strip()) ? null : note;
    }
}
