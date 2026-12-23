package com.thanhdatpb.listingguard.api.workspace.designcheck;

import com.thanhdatpb.listingguard.api.workspace.designcheck.DesignChecks.Check;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/** The log of what happened to the designs (ADR-124, V115): rows are appended and never changed. Who may read one is asked by the caller. */
public class DesignSteps {

    /** What happened: a new version, the reason a "Nên xem" stays, a person's word for the text of a picture, and what a designer and a seller did with a version. */
    public enum Kind {
        VERSION, REASON, CONFIRMED, GIVEN, USED, RETURNED, TAKEN_BACK
    }

    /**
     * One step. {@code checkId} is the version it is about; {@code sellerId} the seller it was given to, or who had it; {@code listingId} the listing a used one is
     * in; {@code subject} what a reason is about; {@code note} the reason, or what the seller wrote when giving the design back.
     */
    public record Step(long id, UUID checkId, Kind kind, UUID actorId, UUID sellerId, UUID listingId, String subject, String note, Instant at) {
    }

    /** The longest reason or note, and the longest subject (V115). */
    public static final int NOTE_MAX = 500;
    public static final int SUBJECT_MAX = 200;
    /** The most steps one page reads, the newest ones. */
    private static final int PAGE_MAX = 500;

    private static final String COLUMNS = "id, check_id, kind, actor_id, seller_id, listing_id, subject, note, created_at";

    private final JdbcTemplate jdbc;
    private final Clock clock;

    DesignSteps(JdbcTemplate jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** The database keeps microseconds and rounds up: the time is cut first, so that a step is never stored later than it was and an e-mail does not skip it. */
    void add(Check check, Kind kind, UUID actorId, UUID sellerId, UUID listingId, String subject, String note) {
        jdbc.update("INSERT INTO workspace_design_step (client_id, design_id, check_id, kind, actor_id, seller_id, listing_id, subject, note, created_at) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)", check.clientId(), check.version().designId(), check.id(), kind.name(), actorId, sellerId, listingId,
                subject, note, Timestamp.from(clock.instant().truncatedTo(ChronoUnit.MICROS)));
    }

    /** Everything that happened to a design, in all its versions, the oldest first. One statement. */
    public List<Step> ofDesign(UUID clientId, UUID designId) {
        List<Step> newest = jdbc.query("SELECT " + COLUMNS + " FROM workspace_design_step WHERE client_id = ? AND design_id = ? ORDER BY id DESC LIMIT " + PAGE_MAX,
                DesignSteps::step, clientId, designId);
        List<Step> steps = new ArrayList<>(newest);
        Collections.reverse(steps);
        return steps;
    }

    /** The last reason for each subject, the last confirmation, and the last time each of these versions was given and given back, for a list. One statement. */
    public List<Step> latest(UUID clientId, Collection<UUID> checkIds) {
        if (checkIds.isEmpty()) {
            return List.of();
        }
        List<Object> args = new ArrayList<>();
        args.add(clientId);
        args.addAll(checkIds);
        return jdbc.query("SELECT DISTINCT ON (check_id, kind, subject) " + COLUMNS + " FROM workspace_design_step WHERE client_id = ? AND check_id IN ("
                + String.join(", ", Collections.nCopies(checkIds.size(), "?")) + ") AND kind IN ('REASON', 'CONFIRMED', 'GIVEN', 'RETURNED') "
                + "ORDER BY check_id, kind, subject, id DESC", DesignSteps::step, args.toArray());
    }

    /** Something to tell a person by e-mail: a design was given to them, or one of theirs came back. {@code still} is false once it is so no more. */
    record Unmailed(long id, UUID clientId, UUID checkId, UUID personId, Kind kind, Instant at, boolean still) {
    }

    /**
     * What was given or given back since {@code since} and nobody was told by e-mail, the oldest first. A design that was taken back, used, given back or given to
     * somebody else in the meantime, and one that has a newer version, is no news any more. One statement, for every client.
     */
    List<Unmailed> unmailed(Instant since, int limit) {
        return jdbc.query("SELECT s.id, s.client_id, s.check_id, s.kind, s.created_at, CASE s.kind WHEN 'GIVEN' THEN s.seller_id ELSE c.uploaded_by END AS person, "
                        + "c.newest AND c.handoff = s.kind AND c.given_to IS NOT DISTINCT FROM s.seller_id AND NOT EXISTS (SELECT 1 FROM workspace_design_step l "
                        + "WHERE l.client_id = s.client_id AND l.check_id = s.check_id AND l.kind = s.kind AND l.id > s.id) AS still FROM workspace_design_step s "
                        + "JOIN workspace_design_check c ON c.client_id = s.client_id AND c.id = s.check_id WHERE s.mailed_at IS NULL AND s.kind IN ('GIVEN', 'RETURNED') "
                        + "AND s.created_at > ? ORDER BY s.created_at, s.id LIMIT " + limit,
                (rs, n) -> new Unmailed(rs.getLong("id"), rs.getObject("client_id", UUID.class), rs.getObject("check_id", UUID.class),
                        rs.getObject("person", UUID.class), Kind.valueOf(rs.getString("kind")), rs.getTimestamp("created_at").toInstant(), rs.getBoolean("still")),
                Timestamp.from(since));
    }

    /** Marks steps as told, or as nothing to tell. */
    void mailed(Collection<Long> ids) {
        if (!ids.isEmpty()) {
            List<Object> args = new ArrayList<>(List.of(Timestamp.from(clock.instant())));
            args.addAll(ids);
            jdbc.update("UPDATE workspace_design_step SET mailed_at = ? WHERE mailed_at IS NULL AND id IN (" + String.join(", ", Collections.nCopies(ids.size(), "?"))
                    + ")", args.toArray());
        }
    }

    private static Step step(ResultSet rs, int n) throws SQLException {
        return new Step(rs.getLong("id"), rs.getObject("check_id", UUID.class), Kind.valueOf(rs.getString("kind")), rs.getObject("actor_id", UUID.class),
                rs.getObject("seller_id", UUID.class), rs.getObject("listing_id", UUID.class), rs.getString("subject"), rs.getString("note"),
                rs.getTimestamp("created_at").toInstant());
    }
}
