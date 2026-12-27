package com.thanhdatpb.listingguard.api.listingreview;

import com.thanhdatpb.listingguard.trademark.Completeness;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * The log of reviews (ADR-145): who asked, from which tool, and how it came out. Never the text, the title or the matched words.
 * Rows older than 90 days are deleted by the trademark retention cleanup.
 */
@Component
public class ReviewLog {

    public static final String REVIEW_TOOL = "review_listing";
    public static final String IDEAS_TOOL = "screen_ideas";

    /** A cause that no stored check holds, so that {@code POST /api/v1/feedback} can find it: the rule and its level, no words. */
    public record PrintedCause(String ruleId, boolean catalogMatch, String risk, String analysisVersion, String rulesetVersion,
                               String catalogVersion) {
    }

    public record Week(LocalDate monday, long people, long checks, long now, long watch, long ok) {
    }

    private final JdbcTemplate jdbc;
    private final Clock clock;

    public ReviewLog(JdbcTemplate jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @Transactional
    public void record(UUID id, UUID clientId, String caller, String tool, String marketplace, ListingReviewResponse.Level level,
                       Completeness completeness, int causes, List<PrintedCause> printed) {
        jdbc.update("""
                INSERT INTO listing_review (id, client_id, caller, tool, marketplace_code, level, completeness, cause_count, created_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)""", id, clientId, caller, tool, marketplace, level.name(), completeness.name(), causes,
                Timestamp.from(clock.instant()));
        for (int position = 0; position < printed.size(); position++) {
            PrintedCause cause = printed.get(position);
            jdbc.update("""
                    INSERT INTO listing_review_cause (review_id, position, rule_id, catalog_match, risk, analysis_version, ruleset_version,
                        catalog_version) VALUES (?, ?, ?, ?, ?, ?, ?, ?)""", id, position, cause.ruleId(), cause.catalogMatch(), cause.risk(),
                    cause.analysisVersion(), cause.rulesetVersion(), cause.catalogVersion());
        }
    }

    /** The last {@code weeks} weeks (Monday to Sunday, UTC) that have a row, the latest first. A person is one caller address. */
    public List<Week> weekly(int weeks) {
        return jdbc.query("""
                SELECT date_trunc('week', created_at AT TIME ZONE 'UTC')::date AS monday, count(DISTINCT caller) AS people, count(*) AS checks,
                       count(*) FILTER (WHERE level = 'NOW') AS now_count, count(*) FILTER (WHERE level = 'WATCH') AS watch_count,
                       count(*) FILTER (WHERE level = 'OK') AS ok_count
                FROM listing_review GROUP BY monday ORDER BY monday DESC LIMIT ?""",
                (rs, n) -> new Week(rs.getObject("monday", LocalDate.class), rs.getLong("people"), rs.getLong("checks"), rs.getLong("now_count"),
                        rs.getLong("watch_count"), rs.getLong("ok_count")), weeks);
    }
}
