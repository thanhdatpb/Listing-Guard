package com.thanhdatpb.listingguard.api.app.keywords;

import java.sql.Date;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Repository;

/**
 * The past keyword checks of the app, one row a phrase (ADR-096). Kept for {@code listing-guard.phrase-screening.history-retention-days} days and then deleted;
 * 0 keeps none. A phrase is what a person typed to check: it is never written to a log.
 */
@Repository
public class PhraseCheckHistory {

    static final int PAGE_SIZE = 50;

    /** A phrase that was checked: {@code level} is {@code FIX}, {@code WATCH}, {@code OK} or {@code UNCHECKED}. */
    public record Entry(String phrase, String level) {
    }

    public record Stored(String phrase, String level, String marketplace, LocalDate catalogDate, String email, Instant checkedAt) {
    }

    public record Page(List<Stored> rows, long total) {
    }

    private final JdbcTemplate jdbc;
    private final Clock clock;
    private final int retentionDays;

    public PhraseCheckHistory(JdbcTemplate jdbc, Clock clock, @Value("${listing-guard.phrase-screening.history-retention-days:90}") int retentionDays) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.retentionDays = Math.max(0, retentionDays);
    }

    public int retentionDays() {
        return retentionDays;
    }

    public void record(UUID clientId, UUID accountId, String marketplace, String catalogVersion, LocalDate catalogDate, List<Entry> entries) {
        if (retentionDays == 0) {
            return;
        }
        Timestamp now = Timestamp.from(clock.instant());
        Date date = catalogDate == null ? null : Date.valueOf(catalogDate);
        jdbc.batchUpdate("INSERT INTO phrase_check_history (client_id, account_id, phrase, level, marketplace, catalog_version, catalog_date, checked_at) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?, ?)", entries, 500, (statement, entry) -> {
                    statement.setObject(1, clientId);
                    statement.setObject(2, accountId);
                    String phrase = entry.phrase();
                    statement.setString(3, phrase.length() > 500 ? phrase.substring(0, 500) : phrase);
                    statement.setString(4, entry.level());
                    statement.setString(5, marketplace);
                    statement.setString(6, catalogVersion);
                    statement.setDate(7, date);
                    statement.setTimestamp(8, now);
                });
    }

    /** The checks of the client whose phrase holds {@code query} (empty: all), the latest first. */
    public Page find(UUID clientId, String query, int page) {
        String like = "%" + query.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
        long[] total = {0};
        List<Stored> rows = jdbc.query("SELECT h.phrase, h.level, h.marketplace, h.catalog_date, a.email, h.checked_at, count(*) OVER () AS total "
                + "FROM phrase_check_history h LEFT JOIN account a ON a.id = h.account_id AND a.client_id = h.client_id "
                + "WHERE h.client_id = ? AND h.checked_at >= ?" + (query.isEmpty() ? "" : " AND h.phrase ILIKE ? ESCAPE '\\'")
                + " ORDER BY h.checked_at DESC, h.id DESC LIMIT " + PAGE_SIZE + " OFFSET " + (long) (Math.max(1, page) - 1) * PAGE_SIZE, (rs, n) -> {
                    total[0] = rs.getLong("total");
                    Date date = rs.getDate("catalog_date");
                    return new Stored(rs.getString("phrase"), rs.getString("level"), rs.getString("marketplace"), date == null ? null : date.toLocalDate(),
                            rs.getString("email"), rs.getObject("checked_at", OffsetDateTime.class).toInstant());
                }, query.isEmpty() ? new Object[] {clientId, cutoff()} : new Object[] {clientId, cutoff(), like});
        return new Page(rows, total[0]);
    }

    private Timestamp cutoff() {
        return Timestamp.from(clock.instant().minus(Duration.ofDays(retentionDays)));
    }

    @Scheduled(initialDelay = 60_000, fixedDelay = 3_600_000)
    public void deleteExpired() {
        jdbc.update("DELETE FROM phrase_check_history WHERE checked_at < ?", cutoff());
    }
}
