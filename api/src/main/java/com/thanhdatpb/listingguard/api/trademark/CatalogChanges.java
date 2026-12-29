package com.thanhdatpb.listingguard.api.trademark;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Objects;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Bounded, replayable previews over the pre-merge projection of reviewed catalog snapshots. */
@Component
public class CatalogChanges {
    private static final int SCHEMA = 1;
    private static final int BATCH = 1000;
    private static final Duration RUN_BUDGET = Duration.ofMinutes(10);

    private static final String GENERATION = """
            SELECT v.id, v.version, s.source_identity, s.source_revision, s.watermark, s.comparison_scope, s.complete,
                   s.hf_evidence->>'dataset' AS hf_dataset, s.hf_evidence->>'projection_schema' AS hf_projection,
                   s.hf_evidence->>'inventory_sha256' AS hf_inventory, s.hf_evidence->>'content_sha256' AS hf_content,
                   s.coverage_prefix ->> ? AS compared_prefix, s.coverage_prefix ->> s.watermark::text AS own_prefix,
                   v.normalization_version, v.normalization_hash, v.pack_id,
                   jsonb_strip_nulls(jsonb_build_object('catalog_id', v.id, 'version', v.version,
                       'source_identity', s.source_identity, 'source_revision', s.source_revision,
                       'watermark', s.watermark, 'manifest_sha256', s.manifest_sha256, 'scope', s.comparison_scope,
                       'records', s.records, 'snapshot_complete', s.complete, 'normalization_version', v.normalization_version,
                       'normalization_hash', v.normalization_hash, 'pack_id', v.pack_id, 'hf', s.hf_evidence))::text AS evidence
            FROM trademark_catalog_version v LEFT JOIN trademark_catalog_snapshot s ON s.catalog_id = v.id
            WHERE v.version = ?
            """;

    // Limit each ordered index range before merging keys. Lateral point lookups keep the comparison
    // bounded even if the planner has not collected statistics for the newest snapshot.
    private static final String COMPARE = """
            WITH keys AS MATERIALIZED (
                (SELECT serial FROM trademark_catalog_snapshot_record
                 WHERE catalog_id = ? AND serial > ? ORDER BY serial LIMIT ?)
                UNION
                (SELECT serial FROM trademark_catalog_snapshot_record
                 WHERE catalog_id = ? AND serial > ? ORDER BY serial LIMIT ?)
                ORDER BY serial LIMIT ?
            ), records AS MATERIALIZED (
                SELECT k.serial, previous.evidence AS before, candidate.evidence AS after
                FROM keys k
                LEFT JOIN LATERAL (SELECT evidence FROM trademark_catalog_snapshot_record
                    WHERE catalog_id = ? AND serial = k.serial LIMIT 1) previous ON true
                LEFT JOIN LATERAL (SELECT evidence FROM trademark_catalog_snapshot_record
                    WHERE catalog_id = ? AND serial = k.serial LIMIT 1) candidate ON true
            ), changes AS MATERIALIZED (
                SELECT serial, before, after,
                    CASE WHEN before IS NULL THEN ARRAY['NEW_RECORD']
                         WHEN after IS NULL THEN ARRAY['REMOVED_FROM_SNAPSHOT']
                         ELSE array_remove(ARRAY[
                            CASE WHEN before->'mark' IS DISTINCT FROM after->'mark' THEN 'MARK_TEXT_CHANGED' END,
                            CASE WHEN before->'normalized_mark' IS DISTINCT FROM after->'normalized_mark' THEN 'NORMALIZED_MARK_CHANGED' END,
                            CASE WHEN before->'status' IS DISTINCT FROM after->'status' THEN 'STATUS_CHANGED' END,
                            CASE WHEN before->'nice_classes' IS DISTINCT FROM after->'nice_classes' THEN 'NICE_CLASS_CHANGED' END,
                            CASE WHEN before - ARRAY['mark','normalized_mark','status','nice_classes']
                                  IS DISTINCT FROM after - ARRAY['mark','normalized_mark','status','nice_classes']
                                 THEN 'RELEVANT_METADATA_CHANGED' END
                         ], NULL) END AS types,
                    CASE WHEN before IS NOT NULL AND after IS NOT NULL THEN
                         ARRAY(SELECT name FROM jsonb_object_keys(before || after) AS field(name)
                               WHERE before->name IS DISTINCT FROM after->name ORDER BY name COLLATE "C")
                         ELSE ARRAY[]::text[] END AS fields
                FROM records WHERE before IS DISTINCT FROM after
            ), events AS (
                INSERT INTO trademark_catalog_change_preview
                    (comparison_id, serial, event_id, change_types, changed_fields, previous_fingerprint,
                     candidate_fingerprint, previous_evidence, candidate_evidence)
                SELECT ?, serial,
                       encode(sha256(convert_to(jsonb_build_array(?::int, ?::text, ?::text, serial)::text, 'UTF8')), 'hex'),
                       types, fields,
                       encode(sha256(convert_to(before::text, 'UTF8')), 'hex'),
                       encode(sha256(convert_to(after::text, 'UTF8')), 'hex'), before, after
                FROM changes ON CONFLICT (comparison_id, serial) DO NOTHING RETURNING 1
            )
            SELECT (SELECT count(*) FROM keys) AS compared, (SELECT max(serial) FROM keys) AS cursor,
                   count(*) FILTER (WHERE before IS NULL) AS added,
                   count(*) FILTER (WHERE before IS NOT NULL AND after IS NOT NULL) AS changed,
                   count(*) FILTER (WHERE after IS NULL) AS removed,
                   count(*) - (SELECT count(*) FROM events) AS duplicates,
                   (SELECT coalesce(jsonb_object_agg(pair, amount), '{}'::jsonb)::text
                    FROM (SELECT (before->>'status') || '->' || (after->>'status') AS pair, count(*) AS amount
                          FROM changes WHERE 'STATUS_CHANGED' = ANY(types) GROUP BY 1) totals) AS transitions
            FROM changes
            """;

    private static final RowMapper<Report> REPORT = (rs, row) -> new Report(rs.getLong("id"),
            rs.getString("previous_version"), rs.getString("candidate_version"), rs.getInt("schema_version"),
            rs.getString("status"), rs.getString("reason"), rs.getString("cursor_serial"), rs.getInt("attempts"),
            rs.getLong("compared"), rs.getLong("added"), rs.getLong("changed"), rs.getLong("removed"),
            rs.getLong("duplicates"), rs.getLong("working_millis"), rs.getString("status_transitions"),
            rs.getTimestamp("created_at").toInstant(),
            rs.getTimestamp("updated_at").toInstant(), rs.getString("previous_evidence"), rs.getString("candidate_evidence"),
            rs.getObject("candidate_catalog_id", Long.class), rs.getObject("observed_activation_id", Long.class),
            rs.getString("observed_activation_version"),
            rs.getString("observed_activation_reason"));

    public record Report(long id, String previous, String candidate, int schemaVersion, String status, String reason,
                         String cursor, int attempts, long compared, long added, long changed, long removed,
                         long duplicates, long workingMillis, String statusTransitions, Instant createdAt, Instant updatedAt,
                         String previousEvidence, String candidateEvidence, Long candidateCatalogId, Long observedActivationId,
                         String observedActivationVersion, String observedActivationReason) {
        /** The PR 05 journal has no publisher or authoritative serving attestation. */
        public String consumption() {
            return "PREVIEW_ONLY";
        }

        /** Database activation is an association only. The actual API scanner is observed separately. */
        public String activationAssociation(CatalogActivations.Activation current) {
            if (current == null) {
                return "NO_DB_ACTIVATION";
            }
            if (!candidate.equals(current.catalogVersion()) || candidateCatalogId == null
                    || !candidateCatalogId.equals(current.catalogVersionId())) {
                return current.reason() == CatalogActivations.Reason.ROLLBACK ? "DB_ROLLBACK_MISMATCH" : "DB_ACTIVATION_MISMATCH";
            }
            return "ACTIVATED_AWAITING_SERVING_VERIFICATION";
        }
    }

    private record Generation(long id, String version, String source, String revision, LocalDate watermark, String scope, boolean complete,
                              String comparedPrefix, String ownPrefix, String normalizationVersion,
                              String normalizationHash, String pack, String evidence, String hfDataset, String hfProjection,
                              String hfInventory, String hfContent) {
        String eventGeneration() {
            return "HF_RECONSTRUCTED".equals(source) ? source + ":" + version : version;
        }
    }

    /** A completed preview whose evidence still identifies the two compatible, available generations. */
    public record PreviewPair(String previous, String candidate, long previousId, long candidateId) {}

    private record Batch(long compared, String cursor, long added, long changed, long removed, long duplicates, String transitions) {}

    private final JdbcTemplate jdbc;
    private final TrademarkCatalogLock lock;
    private final TransactionTemplate batchTransaction;

    public CatalogChanges(JdbcTemplate jdbc, TrademarkCatalogLock lock, PlatformTransactionManager manager) {
        this.jdbc = jdbc;
        this.lock = lock;
        this.batchTransaction = new TransactionTemplate(manager);
        this.batchTransaction.setTimeout(30);
    }

    public Report compare(String previous, String candidate, int maxBatches) {
        return compare(previous, candidate, maxBatches, () -> {});
    }

    /** Runs the checkpoint callback after a batch commit so recovery can be exercised without mocking PostgreSQL. */
    Report compare(String previous, String candidate, int maxBatches, Runnable afterCommit) {
        validateVersion(previous);
        validateVersion(candidate);
        if (maxBatches < 1 || maxBatches > 1000) {
            throw new IllegalArgumentException("--max-batches must be between 1 and 1000.");
        }
        try (var catalog = lock.tryAcquire().orElseThrow(() -> new IllegalStateException("Catalog operation is busy."));
             var heavy = lock.tryAcquireHeavy(TrademarkCatalogLock.Job.DIFF)
                     .orElseThrow(() -> new IllegalStateException("Heavy job slot busy; retry later."))) {
            return compareLocked(previous, candidate, maxBatches, afterCommit);
        }
    }

    public Optional<Report> status(String previous, String candidate) {
        validateVersion(previous);
        validateVersion(candidate);
        return jdbc.query("""
                SELECT *, (candidate_evidence->>'catalog_id')::bigint AS candidate_catalog_id
                FROM trademark_catalog_comparison
                WHERE schema_version = ? AND previous_version = ? AND candidate_version = ?
                """, REPORT, SCHEMA, previous, candidate).stream().findFirst();
    }

    public Optional<PreviewPair> previewPair(long comparison) {
        var stored = jdbc.query("""
                SELECT *, (candidate_evidence->>'catalog_id')::bigint AS candidate_catalog_id
                FROM trademark_catalog_comparison WHERE id = ? AND schema_version = ? AND status = 'COMPLETE'
                """, REPORT, comparison, SCHEMA).stream().findFirst().orElse(null);
        if (stored == null) {
            return Optional.empty();
        }
        Generation before = generation(stored.previous(), null);
        Generation after = generation(stored.candidate(), before == null ? null : before.watermark());
        if (incompatibility(before, after) != null || !Objects.equals(stored.previousEvidence(), before.evidence())
                || !Objects.equals(stored.candidateEvidence(), after.evidence())) {
            return Optional.empty();
        }
        return Optional.of(new PreviewPair(before.version(), after.version(), before.id(), after.id()));
    }

    private Report compareLocked(String previous, String candidate, int maxBatches, Runnable afterCommit) {
        Optional<Report> prior = status(previous, candidate);
        if (prior.filter(report -> "COMPLETE".equals(report.status())).isPresent()) {
            return prior.orElseThrow();
        }

        Generation before = generation(previous, null);
        Generation after = generation(candidate, before == null ? null : before.watermark());
        String reason = incompatibility(before, after);
        if (prior.filter(report -> report.compared() > 0)
                .filter(report -> before == null || after == null || !Objects.equals(report.previousEvidence(), before.evidence())
                        || !Objects.equals(report.candidateEvidence(), after.evidence())).isPresent()) {
            reason = "GENERATION_REPLACED";
        }
        long id = jdbc.queryForObject("""
                INSERT INTO trademark_catalog_comparison
                    (schema_version, previous_version, candidate_version, previous_evidence, candidate_evidence, status, reason)
                VALUES (?, ?, ?, ?::jsonb, ?::jsonb, ?, ?)
                ON CONFLICT (schema_version, previous_version, candidate_version) DO UPDATE SET
                    status = excluded.status, reason = excluded.reason, updated_at = now(),
                    previous_evidence = CASE WHEN trademark_catalog_comparison.compared = 0
                        THEN excluded.previous_evidence ELSE trademark_catalog_comparison.previous_evidence END,
                    candidate_evidence = CASE WHEN trademark_catalog_comparison.compared = 0
                        THEN excluded.candidate_evidence ELSE trademark_catalog_comparison.candidate_evidence END,
                    attempts = trademark_catalog_comparison.attempts + 1
                RETURNING id
                """, Long.class, SCHEMA, previous, candidate, before == null ? null : before.evidence(),
                after == null ? null : after.evidence(), reason == null ? "RUNNING" : "BLOCKED", reason);
        if (reason != null) {
            return status(previous, candidate).orElseThrow();
        }

        String cursor = prior.map(Report::cursor).orElse("");
        long deadline = System.nanoTime() + RUN_BUDGET.toNanos();
        try {
            for (int batch = 0; batch < maxBatches && System.nanoTime() < deadline; batch++) {
                String from = cursor;
                Batch checkpoint = batchTransaction.execute(tx -> commitBatch(id, before, after, from));
                afterCommit.run();
                if (checkpoint.compared() < BATCH) {
                    return status(previous, candidate).orElseThrow();
                }
                cursor = checkpoint.cursor();
            }
        } catch (RuntimeException exception) {
            jdbc.update("""
                    UPDATE trademark_catalog_comparison SET status = 'FAILED', reason = 'BATCH_FAILED', updated_at = now()
                    WHERE id = ? AND status <> 'COMPLETE'""", id);
            throw new IllegalStateException("Catalog comparison batch failed. Inspect its checkpoint and retry.", exception);
        }
        return status(previous, candidate).orElseThrow();
    }

    private Batch commitBatch(long id, Generation before, Generation after, String from) {
        long started = System.nanoTime();
        Batch batch = jdbc.queryForObject(COMPARE, (rs, row) -> new Batch(rs.getLong("compared"), rs.getString("cursor"),
                        rs.getLong("added"), rs.getLong("changed"), rs.getLong("removed"), rs.getLong("duplicates"), rs.getString("transitions")),
                before.id(), from, BATCH, after.id(), from, BATCH, BATCH, before.id(), after.id(), id, SCHEMA,
                before.eventGeneration(), after.eventGeneration());
        jdbc.update("""
                UPDATE trademark_catalog_comparison SET cursor_serial = coalesce(?, cursor_serial), compared = compared + ?,
                    added = added + ?, changed = changed + ?, removed = removed + ?, duplicates = duplicates + ?,
                    working_millis = working_millis + ?, status_transitions = (
                        SELECT coalesce(jsonb_object_agg(key, amount), '{}'::jsonb) FROM (
                            SELECT key, sum(value::bigint) AS amount FROM (
                                SELECT * FROM jsonb_each_text(status_transitions)
                                UNION ALL SELECT * FROM jsonb_each_text(?::jsonb)
                            ) counters GROUP BY key
                        ) totals
                    ), status = ?, updated_at = now() WHERE id = ?
                """, batch.cursor(), batch.compared(), batch.added(), batch.changed(), batch.removed(), batch.duplicates(),
                Duration.ofNanos(System.nanoTime() - started).toMillis(), batch.transitions(),
                batch.compared() < BATCH ? "COMPLETE" : "CHECKPOINTED", id);
        if (batch.compared() < BATCH) {
            jdbc.update("""
                    UPDATE trademark_catalog_comparison c SET observed_activation_id = a.id,
                        observed_activation_version = a.catalog_version, observed_activation_reason = a.reason
                    FROM (SELECT id, catalog_version, reason FROM trademark_catalog_activation ORDER BY id DESC LIMIT 1) a
                    WHERE c.id = ?
                    """, id);
        }
        return batch;
    }

    private Generation generation(String version, LocalDate prefixDate) {
        return jdbc.query(GENERATION, (rs, row) -> new Generation(rs.getLong("id"), rs.getString("version"),
                rs.getString("source_identity"), rs.getString("source_revision"), rs.getObject("watermark", LocalDate.class),
                rs.getString("comparison_scope"),
                rs.getBoolean("complete"), rs.getString("compared_prefix"), rs.getString("own_prefix"),
                rs.getString("normalization_version"), rs.getString("normalization_hash"), rs.getString("pack_id"),
                rs.getString("evidence"), rs.getString("hf_dataset"), rs.getString("hf_projection"),
                rs.getString("hf_inventory"), rs.getString("hf_content")), Objects.toString(prefixDate, ""), version).stream().findFirst().orElse(null);
    }

    private static String incompatibility(Generation before, Generation after) {
        if (before == null) {
            return "PREVIOUS_UNAVAILABLE";
        }
        if (after == null) {
            return "CANDIDATE_UNAVAILABLE";
        }
        if (before.source() == null || after.source() == null) {
            return "SNAPSHOT_EVIDENCE_UNAVAILABLE";
        }
        if (!before.complete() || !after.complete()) {
            return "INCOMPLETE_SOURCE_IDENTITIES";
        }
        if (!before.source().equals(after.source())) {
            return "SOURCE_NAMESPACE_MISMATCH";
        }
        if (!Objects.equals(before.normalizationVersion(), after.normalizationVersion())
                || !Objects.equals(before.normalizationHash(), after.normalizationHash()) || !Objects.equals(before.pack(), after.pack())) {
            return "NORMALIZATION_MISMATCH";
        }
        if (!Objects.equals(before.scope(), after.scope())) {
            return "PROCESSING_SCOPE_MISMATCH";
        }
        if ("HF_RECONSTRUCTED".equals(before.source())) {
            return hfIncompatibility(before, after);
        }
        if (!"USPTO_XML".equals(before.source())) {
            return "SOURCE_NAMESPACE_UNSUPPORTED";
        }
        if (after.watermark().isBefore(before.watermark()) || before.ownPrefix() == null
                || !before.ownPrefix().equals(after.comparedPrefix())) {
            return "COVERAGE_MISMATCH";
        }
        return null;
    }

    private static String hfIncompatibility(Generation before, Generation after) {
        if (!HfSnapshotReview.DATASET.equals(before.hfDataset()) || !before.hfDataset().equals(after.hfDataset())
                || !"1".equals(before.hfProjection()) || !before.hfProjection().equals(after.hfProjection())
                || before.hfInventory() == null || after.hfInventory() == null
                || before.hfContent() == null || after.hfContent() == null) {
            return "HF_PROJECTION_EVIDENCE_UNAVAILABLE";
        }
        if (after.watermark().isBefore(before.watermark())) {
            return "COVERAGE_MISMATCH";
        }
        if (before.revision().equals(after.revision()) && (!before.watermark().equals(after.watermark())
                || !before.hfInventory().equals(after.hfInventory()) || !before.hfContent().equals(after.hfContent()))) {
            return "HF_REVISION_CONTENT_MISMATCH";
        }
        return null;
    }

    private static void validateVersion(String version) {
        if (version == null || !version.matches("[a-zA-Z0-9][a-zA-Z0-9._-]{0,99}")) {
            throw new IllegalArgumentException("Supply the complete previous and candidate catalog versions.");
        }
    }
}
