package com.thanhdatpb.listingguard.api.trademark;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Deletes trademark checks past their retention period, with their findings (ADR-009 "Data, privacy and retention",
 * ADR-010 "Result storage and endpoint scope").
 *
 * <p>Correctness does not depend on this job: GET and the cache lookup already treat an expired row as absent, and the
 * request that replaces an expired result deletes it itself. The job only keeps expired client-derived evidence from
 * piling up.
 *
 * <p><b>Advisory lock.</b> Every API instance may run the job, but only one may delete at a time. Each batch is one
 * transaction that first calls {@code pg_try_advisory_xact_lock(1279746628, 1380271182)}. If another instance holds the
 * lock the run is skipped, not waited for; the lock is released when the transaction ends. <b>The key pair
 * {@value #LOCK_KEY_1}, {@value #LOCK_KEY_2} is reserved for Listing Guard retention cleanup (ADR-010): only a retention
 * cleanup may take it, and today there are two, this one and the variation checks' ({@code VariationRetentionCleanup},
 * ADR-015), which read these constants and so share the lock</b>; any other job or query taking it would make a cleanup
 * silently skip its run. Both numbers fit in a PostgreSQL {@code int}.
 *
 * <p><b>Batches.</b> One transaction deletes at most {@code cleanup-batch-size} check rows, oldest expiry first, so a
 * backlog never holds a long transaction or a large lock set. Rows locked by a request that is replacing them at the same
 * moment are skipped ({@code FOR UPDATE SKIP LOCKED}); the next run takes them. Every delete is by the check row, which
 * owns its findings ({@code ON DELETE CASCADE}), and no client can reach this job.
 */
@Component
public class TrademarkRetentionCleanup {

    /** First key of the advisory lock reserved for retention cleanup. */
    public static final int LOCK_KEY_1 = 1279746628;
    /** Second key of the advisory lock reserved for retention cleanup. */
    public static final int LOCK_KEY_2 = 1380271182;

    private static final Logger log = LoggerFactory.getLogger(TrademarkRetentionCleanup.class);

    /**
     * @param skipped        another instance held the lock when a batch was about to start; nothing more was done this run
     * @param deletedChecks  check rows deleted by this run (their findings went with them)
     */
    public record Outcome(boolean skipped, int deletedChecks) {
    }

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final TrademarkRetentionProperties properties;

    public TrademarkRetentionCleanup(JdbcTemplate jdbc, TransactionTemplate transactions,
                                     TrademarkRetentionProperties properties) {
        this.jdbc = jdbc;
        this.transactions = transactions;
        this.properties = properties;
    }

    /** Deletes expired checks batch by batch until none is left or another instance holds the lock. */
    public Outcome runOnce() {
        // the log of the listing reviews is kept 90 days (ADR-145); its causes go with it
        jdbc.update("DELETE FROM listing_review WHERE created_at <= now() - interval '90 days'");
        int batchSize = properties.cleanupBatchSize();
        int total = 0;
        while (true) {
            Integer deleted = runBatch();
            if (deleted == null) {
                log.debug("Trademark retention cleanup skipped: another instance holds the lock");
                return new Outcome(true, total);
            }
            total += deleted;
            if (deleted < batchSize) {
                if (total > 0) {
                    log.info("Trademark retention cleanup deleted {} expired check(s)", total);
                }
                return new Outcome(false, total);
            }
        }
    }

    /** One batch in its own transaction: the rows deleted, or null when the advisory lock is held elsewhere. */
    Integer runBatch() {
        int batchSize = properties.cleanupBatchSize();
        return transactions.execute(status -> deleteBatch(batchSize));
    }

    private Integer deleteBatch(int batchSize) {
        Boolean locked = jdbc.queryForObject("SELECT pg_try_advisory_xact_lock(?, ?)", Boolean.class, LOCK_KEY_1, LOCK_KEY_2);
        if (!Boolean.TRUE.equals(locked)) {
            return null;
        }
        return jdbc.update("""
                DELETE FROM trademark_check WHERE id IN (
                    SELECT c.id FROM trademark_check c
                    WHERE c.expires_at <= now() OR (
                        c.app_listing_id IS NOT NULL AND c.created_at <= now() - interval '7 days'
                        AND EXISTS (SELECT 1 FROM workspace_listing_audit latest JOIN trademark_check newer ON newer.id = latest.app_check_id
                            WHERE latest.listing_id = c.app_listing_id AND latest.client_id = c.client_id AND newer.client_id = c.client_id AND newer.app_listing_id = c.app_listing_id
                              AND newer.completeness = 'COMPLETE' AND newer.created_at > c.created_at)
                        AND NOT EXISTS (SELECT 1 FROM finding_verdict v WHERE v.client_id = c.client_id AND v.check_id = c.id)
                        AND NOT EXISTS (SELECT 1 FROM review_case r WHERE r.client_id = c.client_id AND r.check_id = c.id)
                        AND NOT EXISTS (SELECT 1 FROM workspace_finding_verdict v WHERE v.client_id = c.client_id AND v.listing_id = c.app_listing_id)
                        AND NOT EXISTS (SELECT 1 FROM workspace_alert a WHERE a.client_id = c.client_id AND a.listing_id = c.app_listing_id)
                        AND NOT EXISTS (SELECT 1 FROM workspace_dashboard_risk r WHERE r.client_id = c.client_id AND r.listing_id = c.app_listing_id))
                    ORDER BY c.expires_at, c.id LIMIT ? FOR UPDATE SKIP LOCKED)""", batchSize);
    }
}
