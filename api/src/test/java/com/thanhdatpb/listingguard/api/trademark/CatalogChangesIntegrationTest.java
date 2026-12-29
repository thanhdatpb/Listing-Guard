package com.thanhdatpb.listingguard.api.trademark;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.thanhdatpb.listingguard.api.TestcontainersConfig;
import com.thanhdatpb.listingguard.trademark.catalog.MarkStatus;
import com.thanhdatpb.listingguard.trademark.catalog.load.CatalogFormatException;
import com.thanhdatpb.listingguard.trademark.catalog.load.CatalogManifest;
import com.thanhdatpb.listingguard.trademark.catalog.load.NormalizationIdentity;
import com.thanhdatpb.listingguard.trademark.normalize.TextNormalizer;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.LocalDate;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

@SpringBootTest
@Import(TestcontainersConfig.class)
class CatalogChangesIntegrationTest {

    private static final LocalDate FIRST = LocalDate.parse("2026-01-01");
    private static final LocalDate NEXT = FIRST.plusDays(1);
    private static final String BASE = "a".repeat(64);
    private static final String NEXT_PREFIX = "b".repeat(64);
    private static final String SCOPE = "c".repeat(64);

    @Autowired JdbcTemplate jdbc;
    @Autowired TrademarkCatalogImporter importer;
    @Autowired DataBundleImporter bundleImporter;
    @Autowired CatalogChanges changes;
    @Autowired CatalogActivations activations;
    @Autowired TrademarkRulesets rulesets;
    @Autowired TrademarkCatalogLock lock;
    @Autowired PlatformTransactionManager transactions;
    @TempDir Path dir;

    @Test
    void reviewedHfPairsKeepSerialEvidenceAndSeparateSourceNamespaces() throws Exception {
        var original = List.of(row(1, "Luvex", "PENDING", 25), row(2, "Luvex", "REGISTERED", 25),
                row(3, "Zorval", "REGISTERED", 25), row(4, "Marnovisk", "REGISTERED", 25));
        var revised = List.of(row(1, "LUVEX", "REGISTERED", 21), original.get(1),
                row(3, "Zorvax", "REGISTERED", 25), row(5, "Quornex", "REGISTERED", 25));
        var first = HfSnapshotFixtures.write(dir, "a".repeat(40), FIRST, SCOPE, original);
        String a = first.importWith(importer, rulesets);
        assertThat(first.importWith(importer, rulesets)).isEqualTo(a);
        String b = HfSnapshotFixtures.write(dir, "b".repeat(40), NEXT, SCOPE, revised).importWith(importer, rulesets);
        String c = HfSnapshotFixtures.write(dir, "c".repeat(40), NEXT, SCOPE, revised).importWith(importer, rulesets);
        String d = HfSnapshotFixtures.write(dir, "d".repeat(40), NEXT, BASE, revised).importWith(importer, rulesets);
        var activation = activations.current();
        var report = changes.compare(a, b, 2);
        assertThat(report.status()).isEqualTo("COMPLETE");
        assertThat(report.candidateEvidence()).contains("HF_RECONSTRUCTED", HfSnapshotReview.DATASET);
        assertThat(report.added()).isOne();
        assertThat(report.changed()).isEqualTo(2);
        assertThat(report.removed()).isOne();
        assertThat(report.duplicates()).isZero();
        assertThat(changes.previewPair(report.id())).isPresent();
        assertThat(events(report.id())).extracting(event -> event.get("serial"))
                .containsExactly("90000001", "90000003", "90000004", "90000005");
        assertThat(events(report.id()).get(2).get("after_status")).isNull();
        assertThat(changes.compare(a, b, 1)).isEqualTo(report);
        assertThat(changes.compare(b, c, 1).changed()).isZero();
        assertThat(changes.compare(b, d, 1).reason()).isEqualTo("PROCESSING_SCOPE_MISMATCH");
        assertThat(changes.compare(b, a, 1).reason()).isEqualTo("COVERAGE_MISMATCH");
        String revisionConflict = HfSnapshotFixtures.write(dir, "b".repeat(40), NEXT, SCOPE, original)
                .importWith(importer, rulesets);
        assertThat(changes.compare(b, revisionConflict, 1).reason()).isEqualTo("HF_REVISION_CONTENT_MISMATCH");
        var invalidNorm = HfSnapshotFixtures.write(dir, "d".repeat(40), NEXT, SCOPE, revised);
        String normalizationMismatch = importer.importReviewedSnapshot(invalidNorm.entry(), dir,
                new TextNormalizer(rulesets.ruleset().normalization()),
                new NormalizationIdentity(normalization().packId(), "fixture-other", BASE),
                invalidNorm.evidence(), () -> {}, 60).catalog().version();
        assertThat(changes.compare(b, normalizationMismatch, 1).reason()).isEqualTo("NORMALIZATION_MISMATCH");
        String xml = snapshot(FIRST, original);
        assertThat(changes.compare(xml, b, 1).reason()).isEqualTo("SOURCE_NAMESPACE_MISMATCH");
        assertThat(changes.compare(a, xml, 1).reason()).isEqualTo("SOURCE_NAMESPACE_MISMATCH");
        String legacy = importSnapshot(FIRST, original, null, normalization());
        assertThat(changes.compare(legacy, b, 1).reason()).isEqualTo("SNAPSHOT_EVIDENCE_UNAVAILABLE");
        assertThat(activations.current()).isEqualTo(activation);
    }

    @Test
    void reviewedHfImportRejectsInvalidEvidenceAndRollsBackIdentityErrors() throws Exception {
        var row = row(1, "Luvex", "REGISTERED", 25);
        for (var records : List.of(List.of(row, row), List.of(row, row(1, "Zorvax", "PENDING", 21)),
                List.of(row.replace("90000001", "bad")), List.of(row.replace("\"source_id\":\"90000001\",", "")))) {
            var fixture = HfSnapshotFixtures.write(dir, "a".repeat(40), FIRST, SCOPE, records);
            long before = jdbc.queryForObject("SELECT count(*) FROM trademark_catalog_version", Long.class);
            assertThatThrownBy(() -> fixture.importWith(importer, rulesets)).isInstanceOf(CatalogFormatException.class);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM trademark_catalog_version", Long.class)).isEqualTo(before);
        }
        var fixture = HfSnapshotFixtures.write(dir, "a".repeat(40), FIRST, SCOPE, List.of(row));
        var path = dir.resolve(fixture.review());
        var valid = Files.readString(path);
        Files.writeString(path, valid.replace(FIRST.toString(), "unknown"));
        assertThatThrownBy(fixture::evidence).hasMessageContaining("HF_WATERMARK_UNKNOWN");
        Files.writeString(path, valid);
        Files.writeString(dir.resolve(fixture.entry().sources().getFirst().file() + ".report.json"), "{}");
        assertThatThrownBy(fixture::evidence).hasMessageContaining("HF_REVIEW_INTEGRITY");
    }

    @Test
    void importCommandRequiresExplicitReviewAndLeavesLegacyCatalogUntouched() throws Exception {
        var raw = Files.createDirectory(dir.resolve("raw"));
        var fixture = HfSnapshotFixtures.write(raw, "a".repeat(40), FIRST, SCOPE,
                List.of(row(1, "Luvex", "REGISTERED", 25)));
        var source = fixture.entry().sources().getFirst();
        Files.writeString(dir.resolve("manifest.yaml"), """
                catalogs:
                  - version: %s
                    format_version: jsonl-2
                    sources:
                      - source_key: uspto
                        file: %s
                        source_name: synthetic HF
                        url: %s
                        license: synthetic
                        source_date: %s
                        sha256: %s
                    filters:
                      include_classes: [21, 25]
                      include_status: [REGISTERED, PENDING]
                """.formatted(fixture.entry().version(), source.file(), source.url(), source.sourceDate(), source.sha256()));
        var runner = new TrademarkImportRunner(new TrademarkProperties(
                "classpath:rulesets/trademark-risk-2026-11b.yaml", List.of("ETSY"), null, dir.toString()),
                rulesets, importer, bundleImporter, lock);
        var version = "--catalog=" + fixture.entry().version();
        var review = "--hf-review=" + fixture.review();
        var command = new org.springframework.boot.DefaultApplicationArguments(version);
        var active = activations.current();
        runner.run(command);
        assertThatThrownBy(() -> runner.run(new org.springframework.boot.DefaultApplicationArguments(version, review)))
                .hasMessageContaining("EXISTING_GENERATION_REQUIRES_NEW_LABEL");
        assertThat(activations.current()).isEqualTo(active);
    }

    @Test
    void hfComparisonResumesAtCommittedKeysetAndMeasuresTierOneSourceRecords() throws Exception {
        var original = java.util.stream.IntStream.rangeClosed(1, 1001)
                .mapToObj(i -> row(i, "Luvex", "PENDING", 25)).toList();
        var modified = original.stream().map(row -> row.replace("PENDING", "REGISTERED")).toList();
        String walStart = jdbc.queryForObject("SELECT pg_current_wal_insert_lsn()::text", String.class);
        var pools = ManagementFactory.getMemoryPoolMXBeans();
        pools.forEach(pool -> pool.resetPeakUsage());
        long started = System.nanoTime();
        var before = HfSnapshotFixtures.write(dir, "a".repeat(40), FIRST, SCOPE, original).importWith(importer, rulesets);
        var after = HfSnapshotFixtures.write(dir, "b".repeat(40), NEXT, SCOPE, modified).importWith(importer, rulesets);
        long importMillis = Duration.ofNanos(System.nanoTime() - started).toMillis();
        assertThatThrownBy(() -> changes.compare(before, after, 3, () -> { throw new AssertionError("fixture interrupted"); }))
                .isInstanceOf(AssertionError.class);
        var checkpoint = changes.status(before, after).orElseThrow();
        assertThat(checkpoint.status()).isEqualTo("CHECKPOINTED");
        assertThat(checkpoint.compared()).isEqualTo(1000);
        assertThat(checkpoint.cursor()).isEqualTo("90001000");
        var restarted = new CatalogChanges(jdbc, lock, transactions);
        started = System.nanoTime();
        var result = restarted.compare(before, after, 1);
        long resumeMillis = Duration.ofNanos(System.nanoTime() - started).toMillis();
        assertThat(result.status()).isEqualTo("COMPLETE");
        assertThat(result.changed()).isEqualTo(1001);
        assertThat(result.duplicates()).isZero();
        assertThat(eventCount(result.id())).isEqualTo(1001);
        started = System.nanoTime();
        assertThat(restarted.compare(before, after, 1)).isEqualTo(result);
        long replayMillis = Duration.ofNanos(System.nanoTime() - started).toMillis();
        long eventBytes = jdbc.queryForObject("""
                SELECT sum(pg_column_size(e)) FROM trademark_catalog_change_preview e WHERE comparison_id = ?
                """, Long.class, result.id());
        long projectionBytes = jdbc.queryForObject("""
                SELECT sum(pg_column_size(r)) FROM trademark_catalog_snapshot_record r
                JOIN trademark_catalog_version v ON v.id = r.catalog_id WHERE v.version IN (?, ?)
                """, Long.class, before, after);
        long wal = jdbc.queryForObject("SELECT pg_wal_lsn_diff(pg_current_wal_insert_lsn(), ?::pg_lsn)::bigint",
                Long.class, walStart);
        long indexBytes = jdbc.queryForObject("SELECT pg_indexes_size('trademark_catalog_snapshot_record')", Long.class);
        var heapPeaks = pools.stream().filter(pool -> pool.getType() == java.lang.management.MemoryType.HEAP)
                .collect(java.util.stream.Collectors.toMap(pool -> pool.getName(), pool -> pool.getPeakUsage().getUsed()));
        System.out.printf("TM-HF01 source tier: import_ms=%d compare_work_ms=%d resume_ms=%d replay_ms=%d event_bytes=%d "
                        + "projection_bytes=%d projection_index_bytes=%d wal_inserted_bytes=%d jvm_heap_pool_peaks=%s%n",
                importMillis, result.workingMillis(), resumeMillis, replayMillis, eventBytes, projectionBytes, indexBytes, wal, heapPeaks);
    }

    @Test
    void recordsChangesBeforeMarkMergeAndPreviewsNeverPublish() throws Exception {
        String before = snapshot(FIRST, List.of(
                row(1, "Quartzloom", "PENDING", 25), row(2, "Quartzloom", "REGISTERED", 21),
                row(3, "Varnotile", "REGISTERED", 25), row(4, "Mockember", "PENDING", 25)));
        String after = snapshot(NEXT, List.of(
                row(1, "QUARTZLOOM", "REGISTERED", 21), row(2, "Quartzloom", "REGISTERED", 21),
                row(3, "Varnotide", "REGISTERED", 25), row(5, "Zintalbloom", "PENDING", 25)));

        var result = changes.compare(before, after, 2);
        assertThat(result.status()).isEqualTo("COMPLETE");
        assertThat(result.consumption()).isEqualTo("PREVIEW_ONLY");
        assertThat(result.compared()).isEqualTo(5);
        assertThat(result.added()).isOne();
        assertThat(result.changed()).isEqualTo(2);
        assertThat(result.removed()).isOne();
        assertThat(result.statusTransitions()).contains("PENDING->REGISTERED", "1");

        var events = events(result.id());
        assertThat(events).extracting(event -> event.get("serial")).containsExactly("90000001", "90000003", "90000004", "90000005");
        assertThat(events.get(0).get("types")).asString().contains("MARK_TEXT_CHANGED", "STATUS_CHANGED", "NICE_CLASS_CHANGED");
        assertThat(events.get(0).get("fields")).asString().contains("mark", "nice_classes", "status");
        assertThat(events.get(0).get("before_status")).isEqualTo("PENDING");
        assertThat(events.get(0).get("after_status")).isEqualTo("REGISTERED");
        assertThat(events.get(1).get("types")).asString().contains("NORMALIZED_MARK_CHANGED");
        assertThat(events.get(2).get("types")).isEqualTo("{REMOVED_FROM_SNAPSHOT}");
        assertThat(events.get(2).get("after_status")).isNull();
        assertThat(events.get(3).get("types")).isEqualTo("{NEW_RECORD}");
        assertThat(changes.compare(before, after, 2)).isEqualTo(result);
        assertThat(events(result.id())).isEqualTo(events);
        assertThat(changes.compare(after, after, 1).changed()).isZero();
    }

    @Test
    void blocksUnsupportedCoverageNamespaceDuplicatesAndNormalization() throws Exception {
        String before = snapshot(FIRST, List.of(row(1, "Quartzloom", "PENDING", 25)));
        var foreground = List.of(row(2, "Quartzloom", "REGISTERED", 25));
        String badCoverage = snapshot(NEXT, foreground, "d".repeat(64), SCOPE, normalization());
        String badScope = snapshot(NEXT, foreground, BASE, "d".repeat(64), normalization());
        String badNorm = snapshot(NEXT, foreground, BASE, SCOPE,
                new NormalizationIdentity(normalization().packId(), "other", "d".repeat(64)));
        String duplicate = snapshot(NEXT, List.of(row(2, "Quartzloom", "PENDING", 25), row(2, "Zintalbloom", "REGISTERED", 25)));
        String differentNamespace = snapshot(NEXT, foreground);
        jdbc.update("""
                UPDATE trademark_catalog_snapshot SET source_identity = 'HF_RECONSTRUCTED'
                WHERE catalog_id = (SELECT id FROM trademark_catalog_version WHERE version = ?)
                """, differentNamespace);
        String legacy = importSnapshot(NEXT, foreground, null, normalization());

        for (var blocked : Map.of(badCoverage, "COVERAGE_MISMATCH", badScope, "PROCESSING_SCOPE_MISMATCH",
                badNorm, "NORMALIZATION_MISMATCH", duplicate, "INCOMPLETE_SOURCE_IDENTITIES",
                differentNamespace, "SOURCE_NAMESPACE_MISMATCH", legacy, "SNAPSHOT_EVIDENCE_UNAVAILABLE",
                "missing-candidate", "CANDIDATE_UNAVAILABLE").entrySet()) {
            var outcome = changes.compare(before, blocked.getKey(), 2);
            assertThat(outcome.status()).isEqualTo("BLOCKED");
            assertThat(outcome.reason()).isEqualTo(blocked.getValue());
            assertThat(events(outcome.id())).isEmpty();
        }
        assertThat(changes.compare("missing-previous", before, 1).reason()).isEqualTo("PREVIOUS_UNAVAILABLE");
        assertThat(changes.compare(badCoverage, before, 1).reason()).isEqualTo("COVERAGE_MISMATCH");
    }

    @Test
    void interruptedLargePreviewResumesAndReplacementGetsItsOwnHistory() throws Exception {
        int rows = 5001;
        var original = java.util.stream.IntStream.rangeClosed(1, rows)
                .mapToObj(i -> row(i, "Quartzloom", "PENDING", 25)).toList();
        var revised = java.util.stream.IntStream.rangeClosed(1, rows)
                .mapToObj(i -> row(i, "Quartzloom", "REGISTERED", 25)).toList();
        String before = snapshot(FIRST, original);
        String after = snapshot(NEXT, revised);

        assertThatThrownBy(() -> changes.compare(before, after, 10, () -> { throw new AssertionError("worker stopped"); }))
                .isInstanceOf(AssertionError.class);
        var partial = changes.status(before, after).orElseThrow();
        assertThat(partial.status()).isEqualTo("CHECKPOINTED");
        assertThat(partial.consumption()).isEqualTo("PREVIEW_ONLY");
        assertThat(partial.compared()).isEqualTo(1000);
        assertThat(partial.cursor()).isEqualTo("90001000");
        assertThat(eventCount(partial.id())).isEqualTo(1000);
        assertThat(jdbc.update("""
                INSERT INTO trademark_catalog_change_preview
                SELECT * FROM trademark_catalog_change_preview WHERE comparison_id = ? AND serial = '90000001'
                ON CONFLICT DO NOTHING""", partial.id())).isZero();

        String replacement = snapshot(NEXT, original);
        assertThat(changes.compare(before, replacement, 10).id()).isNotEqualTo(partial.id());
        assertThat(changes.status(before, after).orElseThrow()).isEqualTo(partial);

        var restarted = new CatalogChanges(jdbc, lock, transactions);
        long started = System.nanoTime();
        var complete = restarted.compare(before, after, 10);
        long resumeMillis = Duration.ofNanos(System.nanoTime() - started).toMillis();
        assertThat(complete.attempts()).isEqualTo(2);
        assertThat(complete.status()).isEqualTo("COMPLETE");
        assertThat(complete.compared()).isEqualTo(rows);
        assertThat(complete.changed()).isEqualTo(rows);
        assertThat(eventCount(complete.id())).isEqualTo(rows);
        assertThat(complete.statusTransitions()).contains("5001");
        assertThat(restarted.compare(before, after, 1)).isEqualTo(complete);
        long eventBytes = jdbc.queryForObject("""
                SELECT sum(pg_column_size(e)) FROM trademark_catalog_change_preview e WHERE comparison_id = ?
                """, Long.class, complete.id());
        System.out.printf("Synthetic catalog comparison: PostgreSQL %s, %,d keys, %,d events, batch work %d ms, resume wall %d ms, event tuple bytes %,d%n",
                jdbc.queryForObject("SHOW server_version", String.class), rows, complete.changed(),
                complete.workingMillis(), resumeMillis, eventBytes);
    }

    @Test
    void batchFailureRollsBackItsEventsAndAllowsRetry() throws Exception {
        String before = snapshot(FIRST, List.of(row(1, "Quartzloom", "PENDING", 25)));
        String after = snapshot(NEXT, List.of(row(1, "Quartzloom", "REGISTERED", 25)));
        jdbc.execute("""
                CREATE FUNCTION fixture_reject_comparison_checkpoint() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN RAISE EXCEPTION 'synthetic checkpoint failure'; END; $$;
                CREATE TRIGGER fixture_reject_comparison_checkpoint BEFORE UPDATE ON trademark_catalog_comparison
                FOR EACH ROW WHEN (NEW.compared > OLD.compared) EXECUTE FUNCTION fixture_reject_comparison_checkpoint()
                """);
        try {
            assertThatThrownBy(() -> changes.compare(before, after, 1)).hasMessageContaining("batch failed");
            var failed = changes.status(before, after).orElseThrow();
            assertThat(failed.status()).isEqualTo("FAILED");
            assertThat(failed.cursor()).isEmpty();
            assertThat(eventCount(failed.id())).isZero();
        } finally {
            jdbc.execute("DROP TRIGGER fixture_reject_comparison_checkpoint ON trademark_catalog_comparison");
            jdbc.execute("DROP FUNCTION fixture_reject_comparison_checkpoint()");
        }
        assertThat(changes.compare(before, after, 1).changed()).isOne();
    }

    @Test
    void rejectsAConcurrentAttemptAndAssociatesOnlyDatabaseActivation() throws Exception {
        String before = snapshot(FIRST, List.of(row(1, "Quartzloom", "PENDING", 25)));
        String after = snapshot(NEXT, List.of(row(1, "Quartzloom", "REGISTERED", 25)));
        var oldActivation = activations.activate(before, CatalogActivations.Reason.MANUAL, null, null);
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var running = CompletableFuture.supplyAsync(() -> changes.compare(before, after, 1, () -> {
            entered.countDown();
            try {
                if (!release.await(10, TimeUnit.SECONDS)) {
                    throw new AssertionError("fixture did not release worker");
                }
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new AssertionError(interrupted);
            }
        }));
        try {
            assertThat(entered.await(10, TimeUnit.SECONDS)).isTrue();
            assertThatThrownBy(() -> changes.compare(before, after, 1)).hasMessageContaining("busy");
        } finally {
            release.countDown();
        }
        var result = running.get(10, TimeUnit.SECONDS);
        assertThat(result.observedActivationId()).isEqualTo(oldActivation.id());
        assertThat(result.observedActivationVersion()).isEqualTo(before);
        assertThat(result.activationAssociation(oldActivation)).isEqualTo("DB_ACTIVATION_MISMATCH");
        var activation = activations.activate(after, CatalogActivations.Reason.MANUAL, null, null);
        var pinned = new TrademarkCatalogRuntime(new TrademarkProperties(
                "classpath:rulesets/trademark-risk-2026-11b.yaml", List.of("ETSY"), before, dir.toString()),
                jdbc, new org.springframework.transaction.support.TransactionTemplate(transactions), rulesets);
        assertThat(pinned.evaluate().state()).isEqualTo(TrademarkCatalogRuntime.State.READY);
        assertThat(pinned.operationsView().servingVersion()).isEqualTo(before).isNotEqualTo(activation.catalogVersion());
        assertThat(result.activationAssociation(activation)).isEqualTo("ACTIVATED_AWAITING_SERVING_VERIFICATION");
        var rollback = activations.rollback(before, null);
        assertThat(result.activationAssociation(rollback)).isEqualTo("DB_ROLLBACK_MISMATCH");
        assertThat(result.consumption()).isEqualTo("PREVIEW_ONLY");
        assertThat(eventCount(result.id())).isOne();
        assertThat(changes.status(before, after)).contains(result);
    }

    @Test
    void invalidImportDoesNotLeaveASnapshotAndRetentionPreservesCompletedEvidence() throws Exception {
        long count = jdbc.queryForObject("SELECT count(*) FROM trademark_catalog_snapshot", Long.class);
        assertThatThrownBy(() -> snapshot(FIRST, List.of("invalid json"))).isInstanceOf(CatalogFormatException.class);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM trademark_catalog_snapshot", Long.class)).isEqualTo(count);

        String before = snapshot(FIRST, List.of(row(1, "Quartzloom", "PENDING", 25)));
        String after = snapshot(NEXT, List.of(row(1, "Quartzloom", "REGISTERED", 25)));
        var complete = changes.compare(before, after, 1);
        long retired = jdbc.queryForObject("SELECT id FROM trademark_catalog_version WHERE version = ?", Long.class, before);
        new org.springframework.transaction.support.TransactionTemplate(transactions).executeWithoutResult(status -> {
            jdbc.update("DELETE FROM trademark_entry WHERE catalog_version_id = ?", retired);
            jdbc.update("DELETE FROM trademark_catalog_version WHERE id = ?", retired);
        });
        assertThat(jdbc.queryForObject("SELECT count(*) FROM trademark_catalog_snapshot WHERE catalog_id = ?", Long.class, retired))
                .isZero();
        assertThat(changes.status(before, after)).contains(complete);
        assertThat(changes.previewPair(complete.id())).isEmpty();
        assertThat(eventCount(complete.id())).isOne();
        String replacement = snapshot(NEXT, List.of(row(1, "Quartzloom", "REGISTERED", 25)));
        assertThat(changes.compare(before, replacement, 1).reason()).isEqualTo("PREVIOUS_UNAVAILABLE");
    }

    private long eventCount(long id) {
        return jdbc.queryForObject("SELECT count(*) FROM trademark_catalog_change_preview WHERE comparison_id = ?", Long.class, id);
    }

    private List<Map<String, Object>> events(long id) {
        return jdbc.queryForList("""
                SELECT serial, event_id, change_types::text AS types, changed_fields::text AS fields,
                       previous_evidence->>'status' AS before_status, candidate_evidence->>'status' AS after_status
                FROM trademark_catalog_change_preview WHERE comparison_id = ? ORDER BY serial
                """, id);
    }

    private NormalizationIdentity normalization() {
        return NormalizationIdentity.of(rulesets.ruleset());
    }

    private String snapshot(LocalDate day, List<String> rows) throws Exception {
        return snapshot(day, rows, BASE, SCOPE, normalization());
    }

    private String snapshot(LocalDate day, List<String> rows, String base, String scope, NormalizationIdentity normalization) throws Exception {
        String prefixes = "{\"%s\":\"%s\",\"%s\":\"%s\"}".formatted(FIRST, base, NEXT, NEXT_PREFIX);
        return importSnapshot(day, rows, new CatalogSnapshotEvidence("fixture-" + day, day, NEXT_PREFIX, scope, prefixes), normalization);
    }

    private String importSnapshot(LocalDate day, List<String> rows, CatalogSnapshotEvidence evidence,
                                  NormalizationIdentity normalization) throws Exception {
        String label = "fixture-" + UUID.randomUUID().toString().substring(0, 8);
        String file = label + ".jsonl";
        byte[] bytes = (String.join("\n", rows) + "\n").getBytes(StandardCharsets.UTF_8);
        Files.write(dir.resolve(file), bytes);
        var source = new CatalogManifest.Source("uspto", file, "synthetic", "https://example.invalid/fixture",
                "test-only", day, HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)));
        var entry = new CatalogManifest.Entry(label, "jsonl-1", List.of(source), Set.of(21, 25),
                Set.of(MarkStatus.REGISTERED, MarkStatus.PENDING));
        var normalizer = new TextNormalizer(rulesets.ruleset().normalization());
        if (evidence == null) {
            return importer.importCatalog(entry, dir, normalizer, normalization).catalog().version();
        }
        return importer.importReviewedSnapshot(entry, dir, normalizer, normalization, evidence, () -> {}, 60).catalog().version();
    }

    private static String row(int serial, String mark, String status, int niceClass) {
        return """
                {"source_id":"%d","mark":"%s","status":"%s","nice_classes":[%d]}"""
                .formatted(90000000 + serial, mark, status, niceClass);
    }
}
