package com.thanhdatpb.listingguard.api.console;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Locale;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.i18n.LocaleContextHolder;

/**
 * A time as the console prints it (ADR-076): in the zone the deployment configures ({@code listing-guard.console.time-zone}, UTC when
 * unset), and every time says its zone after it, so a reader never has to guess. The stored instant does not change; only the text does.
 */
class ConsoleDatesTest {

    /** 08:18:23 UTC is 15:18:23 in Viet Nam (UTC+7, no summer time). */
    private static final Instant AT = Instant.parse("2026-12-01T08:18:23Z");
    private static final ZoneId VIET_NAM = ZoneId.of("Asia/Ho_Chi_Minh");

    @AfterEach
    void resetLanguage() {
        LocaleContextHolder.resetLocaleContext();
    }

    private static String in(String language, java.util.function.Supplier<String> text) {
        LocaleContextHolder.setLocale(Locale.forLanguageTag(language));
        return text.get();
    }

    @Test
    void withoutASettingTheTimeIsUtcAndSaysSo() {
        ConsoleMessages messages = ConsoleMessagesTestSupport.messages();

        assertThat(messages.zone()).isEqualTo(ZoneOffset.UTC);
        assertThat(in("vi", () -> ConsoleDates.dateTime(messages, AT))).isEqualTo("01/12/2026 08:18 (UTC)");
        assertThat(in("en", () -> ConsoleDates.dateTime(messages, AT))).isEqualTo("Dec 1, 2026 08:18 (UTC)");
        assertThat(ConsoleDates.fileStamp(messages.zone(), AT)).isEqualTo("20261201-081823");
    }

    @Test
    void inVietNamTheTimeIsSevenHoursLaterAndNamesItsOffset() {
        ConsoleMessages messages = ConsoleMessagesTestSupport.messages(VIET_NAM);

        assertThat(in("vi", () -> ConsoleDates.dateTime(messages, AT))).isEqualTo("01/12/2026 15:18 (UTC+7)");
        assertThat(in("en", () -> ConsoleDates.dateTime(messages, AT))).isEqualTo("Dec 1, 2026 15:18 (UTC+7)");
        assertThat(in("vi", () -> ConsoleDates.zoneLabel(messages, AT))).isEqualTo("UTC+7");
        assertThat(ConsoleDates.fileStamp(messages.zone(), AT)).isEqualTo("20261201-151823");
    }

    @Test
    void theDayOfATimeIsTheDayInTheZone() {
        // 20:30 UTC on 30 November is already 1 December in Viet Nam
        Instant evening = Instant.parse("2026-11-30T20:30:00Z");

        assertThat(in("vi", () -> ConsoleDates.date(ConsoleMessagesTestSupport.messages(), evening))).isEqualTo("30/11/2026");
        assertThat(in("vi", () -> ConsoleDates.date(ConsoleMessagesTestSupport.messages(VIET_NAM), evening))).isEqualTo("01/12/2026");
        assertThat(in("vi", () -> ConsoleDates.dayMonth(ConsoleMessagesTestSupport.messages(VIET_NAM), evening))).isEqualTo("01/12");
    }

    @Test
    void anOffsetThatIsNotAWholeHourOrIsBehindUtcIsWrittenInFull() {
        assertThat(in("en", () -> ConsoleDates.zoneLabel(ConsoleMessagesTestSupport.messages(ZoneId.of("Asia/Kolkata")), AT))).isEqualTo("UTC+5:30");
        assertThat(in("en", () -> ConsoleDates.zoneLabel(ConsoleMessagesTestSupport.messages(ZoneId.of("America/Sao_Paulo")), AT)))
                .isEqualTo("UTC-3");
    }

    @Test
    void aTemplateHandsTheSameTextForAnInstantAndForATimeWithAnOffset() {
        ConsoleMessages messages = ConsoleMessagesTestSupport.messages(VIET_NAM);
        OffsetDateTime stored = AT.atOffset(ZoneOffset.UTC);

        assertThat(in("vi", () -> messages.dateTime(stored))).isEqualTo("01/12/2026 15:18 (UTC+7)");
        assertThat(in("vi", () -> messages.dateTime(AT))).isEqualTo("01/12/2026 15:18 (UTC+7)");
        assertThat(in("vi", () -> messages.dateTime(null))).isEmpty();
    }
}
