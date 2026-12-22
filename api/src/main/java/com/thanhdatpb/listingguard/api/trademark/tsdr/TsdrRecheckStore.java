package com.thanhdatpb.listingguard.api.trademark.tsdr;

import com.thanhdatpb.listingguard.api.trademark.tsdr.TsdrStatusStore.CallResult;
import com.thanhdatpb.listingguard.api.trademark.tsdr.TsdrStatusStore.Details;
import com.thanhdatpb.listingguard.api.trademark.tsdr.TsdrStatusStore.Latest;
import com.thanhdatpb.listingguard.api.trademark.tsdr.TsdrStatusStore.StatusClass;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The requests of the on-demand USPTO check (ADR-113, {@code workspace_tsdr_request}, V110): who asked about which serial number, and how far it is. The
 * answers are not here; {@link TsdrStatusStore} keeps them with those of the job. A request holds a serial number, a client and a person, never what the finding
 * says or where it is.
 */
class TsdrRecheckStore {

    /** Keep equal to the {@code CHECK} constraint of V110. */
    enum Status { QUEUED, RUNNING, DONE, FAILED }

    /** A request the worker took. {@code attempts} counts this time too. */
    record Request(long id, String serial, int attempts) {
    }

    private static final String OPEN = "status IN ('QUEUED', 'RUNNING')";
    /** What the worker may take: what waits, and what a worker that is gone left behind. */
    private static final String FREE = "(status = 'QUEUED' OR (status = 'RUNNING' AND lease_until <= ?))";

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;

    TsdrRecheckStore(JdbcTemplate jdbc, TransactionTemplate transactions) {
        this.jdbc = jdbc;
        this.transactions = transactions;
    }

    // --- asking ---

    /** Whether a request for this serial number is waiting or being answered, whoever asked. */
    boolean open(String serial) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM workspace_tsdr_request WHERE serial_number = ? AND " + OPEN + ")",
                Boolean.class, serial));
    }

    /** What adding a request came to: added, or one for this serial number is open already, or the person made too many. */
    enum Added { ADDED, OPEN, LIMITED }

    /**
     * Adds a request, unless the person made {@code limit} of them after {@code since} or one for this serial number is open. The requests of one person are
     * counted one at a time: two sent together cannot both be the last one allowed.
     */
    Added add(UUID clientId, String serial, UUID accountId, Instant now, Instant since, int limit) {
        return transactions.execute(tx -> {
            jdbc.query("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))", rs -> {
            }, "tsdr-recheck:" + accountId);
            int made = jdbc.queryForObject("SELECT count(*) FROM workspace_tsdr_request WHERE requested_by = ? AND created_at > ?", Integer.class, accountId,
                    Timestamp.from(since));
            if (made >= limit) {
                return Added.LIMITED;
            }
            return jdbc.update("INSERT INTO workspace_tsdr_request (client_id, serial_number, requested_by, created_at) VALUES (?, ?, ?, ?) "
                    + "ON CONFLICT (serial_number) WHERE " + OPEN + " DO NOTHING", clientId, serial, accountId, Timestamp.from(now)) == 1 ? Added.ADDED : Added.OPEN;
        });
    }

    // --- answering ---

    boolean waiting(Instant now) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM workspace_tsdr_request WHERE " + FREE + ")", Boolean.class,
                Timestamp.from(now)));
    }

    /** Takes the oldest request that waits, or whose worker is gone; it is taken again when {@code leaseUntil} passes without an answer. */
    Optional<Request> claim(Instant now, Instant leaseUntil) {
        return jdbc.query("UPDATE workspace_tsdr_request SET status = 'RUNNING', attempts = attempts + 1, lease_until = ?, started_at = ? WHERE id = ("
                        + "SELECT id FROM workspace_tsdr_request WHERE " + FREE + " ORDER BY created_at, id LIMIT 1 FOR UPDATE SKIP LOCKED) "
                        + "RETURNING id, serial_number, attempts",
                (rs, i) -> new Request(rs.getLong("id"), rs.getString("serial_number"), rs.getInt("attempts")),
                Timestamp.from(leaseUntil), Timestamp.from(now), Timestamp.from(now)).stream().findFirst();
    }

    void finish(long id, Status status, Instant now) {
        jdbc.update("UPDATE workspace_tsdr_request SET status = ?, lease_until = NULL, finished_at = ? WHERE id = ? AND status = 'RUNNING'", status.name(),
                Timestamp.from(now), id);
    }

    /** Gives up what waits: the USPTO takes no call for a while, so nobody is left looking at "checking". */
    int closeWaiting(Instant now) {
        return jdbc.update("UPDATE workspace_tsdr_request SET status = 'FAILED', finished_at = ? WHERE status = 'QUEUED'", Timestamp.from(now));
    }

    /** Forgets who asked for what, once it is only history. */
    int prune(Instant before) {
        return jdbc.update("DELETE FROM workspace_tsdr_request WHERE NOT " + OPEN + " AND created_at < ?", Timestamp.from(before));
    }

    // --- showing ---

    /** What is known about each of these serial numbers, from the job and from requests alike. One statement. */
    Map<String, TsdrRecheck.Known> known(Collection<String> serials) {
        Map<String, TsdrRecheck.Known> known = new HashMap<>();
        if (serials.isEmpty()) {
            return known;
        }
        jdbc.query(con -> {
            var statement = con.prepareStatement("""
                    SELECT s.serial, ok.status_code, ok.status_description, ok.status_date, ok.status_class, ok.checked_at AS ok_checked_at,
                           ok.owner_name, ok.registration_number, ok.goods_services,
                           last.call_result AS last_result, last.checked_at AS last_checked_at,
                           EXISTS (SELECT 1 FROM workspace_tsdr_request r WHERE r.serial_number = s.serial AND r.%s) AS pending
                    FROM unnest(?::varchar[]) AS s(serial)
                    LEFT JOIN LATERAL (SELECT * FROM tsdr_status t WHERE t.serial_number = s.serial AND t.call_result = 'OK'
                                       ORDER BY t.checked_at DESC, t.id DESC LIMIT 1) ok ON TRUE
                    LEFT JOIN LATERAL (SELECT t.call_result, t.checked_at FROM tsdr_status t WHERE t.serial_number = s.serial
                                       ORDER BY t.checked_at DESC, t.id DESC LIMIT 1) last ON TRUE
                    """.formatted(OPEN));
            statement.setArray(1, con.createArrayOf("varchar", serials.stream().distinct().toArray(String[]::new)));
            return statement;
        }, (ResultSet rs) -> {
            Timestamp lastAt = rs.getTimestamp("last_checked_at");
            known.put(rs.getString("serial"), new TsdrRecheck.Known(ok(rs), lastAt == null ? null : CallResult.valueOf(rs.getString("last_result")),
                    lastAt == null ? null : lastAt.toInstant(), rs.getBoolean("pending"),
                    new Details(rs.getString("owner_name"), rs.getString("registration_number"), rs.getString("goods_services"))));
        });
        return known;
    }

    private static Latest ok(ResultSet rs) throws SQLException {
        if (rs.getString("status_code") == null) {
            return null;
        }
        java.sql.Date date = rs.getDate("status_date");
        return new Latest(rs.getString("serial"), rs.getString("status_code"), rs.getString("status_description"), date == null ? null : date.toLocalDate(),
                StatusClass.valueOf(rs.getString("status_class")), rs.getTimestamp("ok_checked_at").toInstant());
    }
}
