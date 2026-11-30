package com.thanhdatpb.listingguard.api.workspace.dashboard;

import java.time.Duration;
import java.time.ZoneId;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * The settings of the dashboards (ADR-074).
 *
 * @param enabled           whether the boards and the counts behind them exist; needs the work queue
 * @param autoRefresh       whether the process counts again by itself, after a change and on a schedule
 * @param refreshDelay      how often the accounts that changed are counted again: changes that come together are counted once
 * @param reconcileInterval how often every account is counted again from the data, whatever was announced
 * @param historyDays       how many days of what happened a full count makes again; it covers the longest period and the trend
 * @param zone              the time zone whose days and weeks the boards count in
 */
@ConfigurationProperties(prefix = "listing-guard.workspace.dashboards")
public record DashboardProperties(@DefaultValue("false") boolean enabled, @DefaultValue("true") boolean autoRefresh, @DefaultValue("3s") Duration refreshDelay,
                                  @DefaultValue("15m") Duration reconcileInterval, @DefaultValue("100") int historyDays,
                                  @DefaultValue("Asia/Ho_Chi_Minh") ZoneId zone) {

    public DashboardProperties {
        if (historyDays < 91 || historyDays > 400) {
            throw new IllegalArgumentException("listing-guard.workspace.dashboards.history-days must be between 91 (the longest period) and 400");
        }
    }
}
