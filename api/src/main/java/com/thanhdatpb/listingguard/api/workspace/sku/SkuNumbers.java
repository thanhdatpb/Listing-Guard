package com.thanhdatpb.listingguard.api.workspace.sku;

import com.thanhdatpb.listingguard.api.workspace.family.VariationsEnabled;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.YearMonth;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * The number of the next set of a project, a brand and a month (V67, ADR-070 §1): the {@code {SEQ:n}} of a parent pattern. {@link #lock} makes the row and takes its lock
 * until the transaction ends, so two people who make a set for the same brand and month are told one after the other and never the same number; {@link #advance} then
 * says which number is the next. The lock is the row's, not the account's: a brand can have several accounts, and they share the number. Every statement starts
 * from {@code client_id = ?}. Numbers only, never a listing.
 */
@Repository
@VariationsEnabled
public class SkuNumbers {

    private final JdbcTemplate jdbc;
    private final Clock clock;

    public SkuNumbers(JdbcTemplate jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    private static String period(YearMonth month) {
        return String.format("%04d%02d", month.getYear(), month.getMonthValue());
    }

    /** The number the next set would get, without taking it: 1 when the brand made no set in that month. */
    public int peek(UUID clientId, UUID projectId, UUID brandId, YearMonth month) {
        return jdbc.query("SELECT next_value FROM workspace_sku_counter WHERE client_id = ? AND project_id = ? AND brand_id = ? AND period = ?",
                (rs, n) -> rs.getInt(1), clientId, projectId, brandId, period(month)).stream().findFirst().orElse(1);
    }

    /**
     * The number the next set gets, with the row locked until the end of the transaction (it is made at 1 when it is not there yet). Call it in the transaction that
     * writes the set, then {@link #advance} with the number after the last one used.
     */
    public int lock(UUID clientId, UUID projectId, UUID brandId, YearMonth month) {
        String period = period(month);
        jdbc.update("INSERT INTO workspace_sku_counter (client_id, project_id, brand_id, period, next_value, updated_at) VALUES (?, ?, ?, ?, 1, ?) "
                + "ON CONFLICT (project_id, brand_id, period) DO NOTHING", clientId, projectId, brandId, period, Timestamp.from(clock.instant()));
        return jdbc.queryForObject("SELECT next_value FROM workspace_sku_counter WHERE client_id = ? AND project_id = ? AND brand_id = ? AND period = ? FOR UPDATE",
                Integer.class, clientId, projectId, brandId, period);
    }

    /** The next set gets {@code next}; a number never goes back (a second call with a smaller one changes nothing). */
    public void advance(UUID clientId, UUID projectId, UUID brandId, YearMonth month, int next) {
        jdbc.update("UPDATE workspace_sku_counter SET next_value = GREATEST(next_value, ?), updated_at = ? WHERE client_id = ? AND project_id = ? AND brand_id = ? "
                + "AND period = ?", next, Timestamp.from(clock.instant()), clientId, projectId, brandId, period(month));
    }
}
