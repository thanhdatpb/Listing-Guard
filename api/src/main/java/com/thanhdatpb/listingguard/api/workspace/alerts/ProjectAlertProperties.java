package com.thanhdatpb.listingguard.api.workspace.alerts;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.scheduling.support.CronExpression;

/**
 * The settings of the alerts by project (ADR-077). They bind whenever the background audit is on, so a mistake stops the start in either mode. The e-mail
 * settings of ADR-061 ({@code listing-guard.workspace.alerts.email}) are shared by both modes.
 *
 * @param mode           {@code legacy} (the default: the alerts of ADR-061 and ADR-066, unchanged) or {@code project} (ADR-077)
 * @param includePending also open alerts for marks that are only applied for, as "watch", and tell again when the mark is granted
 * @param groupThreshold a mark that touches more listings of a project than this in one day becomes one group alert
 * @param digestCron     when the daily summary goes, read in {@code listing-guard.console.time-zone}
 * @param holidays       days ({@code yyyy-MM-dd}) that are not working days, beside Saturday and Sunday
 * @param reminderDays   an alert open for more than this many working days is put to the leads of its project once
 * @param overdueDays    an alert open for more than this many working days is listed as overdue to the owners
 */
@ConfigurationProperties(prefix = "listing-guard.workspace.alerts")
public record ProjectAlertProperties(
        @DefaultValue("legacy") String mode,
        @DefaultValue("false") boolean includePending,
        @DefaultValue("20") int groupThreshold,
        @DefaultValue("0 0 8 * * *") String digestCron,
        List<String> holidays,
        @DefaultValue("2") int reminderDays,
        @DefaultValue("5") int overdueDays) {

    public ProjectAlertProperties {
        mode = mode == null ? "legacy" : mode.strip().toLowerCase(java.util.Locale.ROOT);
        if (!mode.equals("legacy") && !mode.equals("project")) {
            throw new IllegalArgumentException("listing-guard.workspace.alerts.mode must be legacy or project, not '" + mode + "'.");
        }
        if (groupThreshold < 1 || reminderDays < 1 || overdueDays < reminderDays) {
            throw new IllegalArgumentException("listing-guard.workspace.alerts: group-threshold and reminder-days must be at least 1 and "
                    + "overdue-days at least reminder-days.");
        }
        if (!CronExpression.isValidExpression(digestCron)) {
            throw new IllegalArgumentException("listing-guard.workspace.alerts.digest-cron is not a valid cron expression.");
        }
        holidays = holidays == null ? List.of() : holidays.stream().map(String::strip).filter(day -> !day.isEmpty()).toList();
        holidays.forEach(ProjectAlertProperties::day);
    }

    public boolean byProject() {
        return mode.equals("project");
    }

    public Set<LocalDate> holidayDays() {
        Set<LocalDate> days = new LinkedHashSet<>();
        holidays.forEach(text -> days.add(day(text)));
        return days;
    }

    private static LocalDate day(String text) {
        try {
            return LocalDate.parse(text);
        } catch (DateTimeParseException e) {
            throw new IllegalArgumentException("listing-guard.workspace.alerts.holidays must hold days as yyyy-MM-dd, not '" + text + "'.");
        }
    }
}
