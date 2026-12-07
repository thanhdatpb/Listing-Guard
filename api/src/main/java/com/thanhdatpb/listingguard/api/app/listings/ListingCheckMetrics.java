package com.thanhdatpb.listingguard.api.app.listings;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/** Daily aggregate counters only; listing text, account identity and row-level results are never stored. */
@Service
@ConditionalOnProperty(prefix = "listing-guard.console", name = "enabled", havingValue = "true")
public class ListingCheckMetrics {

    private final JdbcTemplate jdbc;
    private final Clock clock;

    public ListingCheckMetrics(JdbcTemplate jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    public void record(UUID clientId, String marketplace, long total, long ready, long blocked, long fixesApplied) {
        jdbc.update("""
                INSERT INTO quick_check_listing_daily
                    (client_id, check_day, marketplace_code, total_rows, ready_rows, blocked_rows, fixes_applied)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (client_id, check_day, marketplace_code) DO UPDATE SET
                    total_rows = quick_check_listing_daily.total_rows + EXCLUDED.total_rows,
                    ready_rows = quick_check_listing_daily.ready_rows + EXCLUDED.ready_rows,
                    blocked_rows = quick_check_listing_daily.blocked_rows + EXCLUDED.blocked_rows,
                    fixes_applied = quick_check_listing_daily.fixes_applied + EXCLUDED.fixes_applied
                """, clientId, LocalDate.now(clock.withZone(ZoneOffset.UTC)), marketplace, total, ready, blocked, fixesApplied);
    }
}
