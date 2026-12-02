package com.thanhdatpb.listingguard.api.workspace.alerts;

import com.thanhdatpb.listingguard.api.console.ConsoleProperties;
import org.springframework.stereotype.Component;

/** The working days of this deployment: {@code listing-guard.console.time-zone} (ADR-076) and {@code listing-guard.workspace.alerts.holidays}. */
@Component
@ProjectAlertsEnabled
public class AlertCalendar {

    private final WorkingDays days;

    public AlertCalendar(ConsoleProperties console, ProjectAlertProperties properties) {
        this.days = new WorkingDays(console.zone(), properties.holidayDays());
    }

    public WorkingDays days() {
        return days;
    }
}
