package com.thanhdatpb.listingguard.api.trademark;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * The PostgreSQL advisory lock of the USPTO sync and the catalog admin commands (ADR-009, PR A2d): one {@code uspto-sync} run
 * at a time, and no {@code catalog activate} or {@code catalog rollback} while a run could activate. The key pair
 * {@code (1279743315, 1398361667)} ("LGUS", "SYNC") is reserved for this; no other kind of query may take it (the retention
 * cleanup has its own pair, ADR-010).
 *
 * <p>It is a session lock held on a connection of its own for as long as the holder runs, so a crashed process releases it
 * when its connection closes.
 */
@Component
public class TrademarkCatalogLock {

    /** "LGUS" */
    public static final int KEY_HIGH = 1279743315;
    /** "SYNC" */
    public static final int KEY_LOW = 1398361667;

    public static final int HEAVY_KEY_LOW = 1212500566;

    public enum Job { SYNC, IMPORT, CONVERSION, POLICY_INGEST, ACTIVATION, WORD_COUNTS, PREVIEW, DIFF, SHADOW, REAUDIT, OCR }

    private final DataSource dataSource;

    private final boolean backgroundEnabled;

    public TrademarkCatalogLock(DataSource dataSource,
            @Value("${listing-guard.trademark.heavy-slot.background-enabled:false}") boolean backgroundEnabled) {
        this.dataSource = dataSource;
        this.backgroundEnabled = backgroundEnabled;
    }

    /** The lock, held until closed; empty when another session holds it. */
    public Optional<Held> tryAcquire() {
        return tryAcquire(KEY_LOW, null);
    }

    /** A separate exclusive slot for participating batch operations, held across the work rather than per query. */
    public Optional<Held> tryAcquireHeavy(Job job) {
        return tryAcquire(HEAVY_KEY_LOW, job);
    }

    Optional<Job> heavyOwner(org.springframework.jdbc.core.JdbcTemplate jdbc) {
        return jdbc.query("""
                SELECT a.application_name
                FROM pg_locks l JOIN pg_stat_activity a USING (pid)
                WHERE l.locktype = 'advisory' AND l.granted AND l.objsubid = 2
                  AND l.classid = ?::oid AND l.objid = ?::oid
                  AND l.database = (SELECT oid FROM pg_database WHERE datname = current_database())""",
                (rs, n) -> rs.getString(1), KEY_HIGH, HEAVY_KEY_LOW).stream()
                .flatMap(name -> java.util.Arrays.stream(Job.values()).filter(job -> ("lg-heavy:" + job.name()).equals(name)))
                .findFirst();
    }

    /** Check admission before claiming queue work. A busy slot is treated like an empty queue by the existing poller. */
    public boolean background(Job job, BooleanSupplier work) {
        if (!backgroundEnabled) {
            return work.getAsBoolean();
        }
        Optional<Held> slot = tryAcquireHeavy(job);
        if (slot.isEmpty()) {
            return false;
        }
        try (Held held = slot.get()) {
            return work.getAsBoolean();
        }
    }

    private Optional<Held> tryAcquire(int key, Job job) {
        Connection connection = null;
        try {
            connection = dataSource.getConnection();
            connection.setAutoCommit(true);
            if (job != null) {
                // setClientInfo is restored before returning a pooled JDBC connection.
                String previousName = connection.getClientInfo("ApplicationName");
                connection.setClientInfo("ApplicationName", "lg-heavy:" + job.name());
                return acquire(connection, key, previousName, true);
            }
            return acquire(connection, key, null, false);
        } catch (SQLException e) {
            abort(connection);
            closeQuietly(connection);
            throw new IllegalStateException("Cannot acquire catalog coordination lock", e);
        }
    }

    private static Optional<Held> acquire(Connection connection, int key, String previousName, boolean named)
            throws SQLException {
        boolean locked;
        try (PreparedStatement statement = connection.prepareStatement("SELECT pg_try_advisory_lock(?, ?)")) {
            statement.setInt(1, KEY_HIGH);
            statement.setInt(2, key);
            try (ResultSet rows = statement.executeQuery()) {
                rows.next();
                locked = rows.getBoolean(1);
            }
        }
        if (!locked) {
            if (named) {
                connection.setClientInfo("ApplicationName", previousName);
            }
            connection.close();
            return Optional.empty();
        }
        return Optional.of(new Held(connection, key, previousName, named));
    }

    private static void abort(Connection connection) {
        if (connection != null) {
            try {
                connection.abort(Runnable::run);
            } catch (SQLException ignored) {
                // Still close the connection.
            }
        }
    }

    private static void closeQuietly(Connection connection) {
        if (connection != null) {
            try {
                connection.close();
            } catch (SQLException ignored) {
                // nothing else to release
            }
        }
    }

    /** The held lock; closing it releases the lock and returns the connection. */
    public static final class Held implements AutoCloseable {
        private final Connection connection;
        private final int key;
        private final String previousName;
        private final boolean named;
        private boolean closed;

        private Held(Connection connection, int key, String previousName, boolean named) {
            this.connection = connection;
            this.key = key;
            this.previousName = previousName;
            this.named = named;
        }

        @Override
        public void close() {
            if (closed) {
                return;
            }
            closed = true;
            try (PreparedStatement statement = connection.prepareStatement("SELECT pg_advisory_unlock(?, ?)")) {
                statement.setInt(1, KEY_HIGH);
                statement.setInt(2, key);
                statement.execute();
                if (named) {
                    connection.setClientInfo("ApplicationName", previousName);
                }
            } catch (SQLException ignored) {
                abort(connection);
            } finally {
                closeQuietly(connection);
            }
        }
    }
}
