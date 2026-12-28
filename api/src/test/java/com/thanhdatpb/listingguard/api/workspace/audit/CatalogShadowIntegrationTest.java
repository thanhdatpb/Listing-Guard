package com.thanhdatpb.listingguard.api.workspace.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verifyNoInteractions;

import com.thanhdatpb.listingguard.api.check.NormalizerRegistry;
import com.thanhdatpb.listingguard.api.trademark.AuditCatalogFixtures;
import com.thanhdatpb.listingguard.api.trademark.CatalogActivations;
import com.thanhdatpb.listingguard.api.trademark.CatalogChanges;
import com.thanhdatpb.listingguard.api.trademark.CatalogSnapshotEvidence;
import com.thanhdatpb.listingguard.api.trademark.TrademarkCatalogLock;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTemplates;
import com.thanhdatpb.listingguard.trademark.catalog.MarkStatus;
import com.thanhdatpb.listingguard.trademark.catalog.load.CatalogManifest;
import com.thanhdatpb.listingguard.trademark.catalog.load.NormalizationIdentity;
import com.thanhdatpb.listingguard.trademark.normalize.TextNormalizer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;

class CatalogShadowIntegrationTest extends ProjectAlertsBase {
    @Autowired CatalogChanges comparisons;
    @Autowired NormalizerRegistry normalizers;
    @Autowired TrademarkCatalogLock lock;
    @Autowired ListingAuditor auditor;
    @Autowired AuditContexts contexts;
    @Autowired WorkspaceTemplates templates;
    @Autowired PlatformTransactionManager transactions;
    @TempDir Path directory;

    @Test
    void checkpointReplayComparesReferenceAndDoesNotWriteOfficialState() throws Exception {
        World w = world();
        var pair = pair();
        var exact = listing(w, "exact", "Zephyr Quince");
        var printed = listing(w, "design", "Ivory jar");
        jdbc.update("UPDATE workspace_listing SET design_text = 'Zephyr Quince' WHERE id = ?", printed.id());
        listing(w, "split", "ZephyrQuince");
        listing(w, "misspelling", "Zefyr Quince");
        listing(w, "phonetic", "Zefir Kwins");
        for (int i = 0; i < 21; i++) {
            listing(w, "plain-" + i, "Ivory mug");
        }
        insert(w.team(), w.shopB(), w.templateB(), "same-tenant-other-project",
                fields("Zephyr Quince", "Ivory gift", "gift"), w.sellerB().getId());
        Team other = team();
        var otherShop = etsyShop(other, "Another tenant");
        insert(other, otherShop, etsyTemplate(other, otherShop), "other-tenant",
                fields("Zephyr Quince", "Ivory gift", "gift"), null);

        int auditsBefore = count("workspace_listing_audit");
        int officialAlertsBefore = count("workspace_alert");
        int jobsBefore = count("workspace_audit_run");
        var request = request(pair, w, "recovery", 1);
        var checkpoint = shadow().run(request);
        assertThat(checkpoint.state()).isEqualTo("CHECKPOINTED");
        assertThat(checkpoint.processed()).isEqualTo(20);

        var resumed = shadow().run(request);
        assertThat(resumed.state()).isEqualTo("COMPLETE");
        assertThat(resumed.population()).isEqualTo(26);
        assertThat(resumed.processed()).isEqualTo(26);
        assertThat(resumed.affected()).isEqualTo(4);
        assertThat(resumed.candidates()).isEqualTo(4);
        assertThat(resumed.foundFindings()).isEqualTo(resumed.findings()).isEqualTo(4);
        assertThat(resumed.foundCritical()).isEqualTo(resumed.critical()).isEqualTo(2);
        assertThat(resumed.unexpectedFindings()).isZero();
        assertThat(resumed.alertPreviews()).isEqualTo(4);
        assertThat(resumed.proposedGate()).isEqualTo("FIXTURE_TARGETS_MET");
        assertThat(resumed.attempts()).isEqualTo(2);
        assertThat(shadow().run(request)).isEqualTo(resumed);
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM trademark_shadow_alert_preview WHERE run_id = ? AND listing_id = ?
                """, Integer.class, resumed.id(), exact.id())).isOne();
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM trademark_shadow_alert_preview WHERE run_id = ? AND listing_id = ?
                """, Integer.class, resumed.id(), printed.id())).isOne();
        assertThat(count("workspace_listing_audit")).isEqualTo(auditsBefore);
        assertThat(count("workspace_alert")).isEqualTo(officialAlertsBefore);
        assertThat(count("workspace_audit_run")).isEqualTo(jobsBefore);
        assertThat(stateOf(exact)).isEqualTo("NONE");
        verifyNoInteractions(mailer, mailSender);
        assertThatThrownBy(() -> shadow().status(new CatalogShadow.Request(pair, other.client().getId(), w.shopA().id(),
                "recovery", 1))).hasMessageContaining("selected tenant");
        assertThatThrownBy(() -> shadow().status(new CatalogShadow.Request(pair, w.client(), w.shopB().id(),
                "recovery", 1))).hasMessageContaining("selected scope");
        System.out.printf("Shadow fixture PostgreSQL %s: population=%d, candidates=%d, affected=%d, recalled=%d, findings=%d/%d, "
                        + "critical=%d/%d, previews=%d, elapsed_ms=%d%n",
                jdbc.queryForObject("SHOW server_version", String.class), resumed.population(), resumed.candidates(),
                resumed.affected(), resumed.foundCandidates(), resumed.foundFindings(), resumed.findings(),
                resumed.foundCritical(), resumed.critical(), resumed.alertPreviews(), resumed.durationMillis());
    }

    @Test
    void driftRejectsAResumeAndSharedLocksRefuseConcurrentWork() throws Exception {
        World w = world();
        long pair = pair();
        var sample = listing(w, "fixture", "Zephyr Quince");
        for (int i = 0; i < 21; i++) {
            listing(w, "plain-" + i, "Ivory mug");
        }
        var request = request(pair, w, "drift", 1);
        try (var busy = lock.tryAcquireHeavy(TrademarkCatalogLock.Job.OCR).orElseThrow()) {
            assertThatThrownBy(() -> shadow().run(request)).hasMessageContaining("Heavy job slot busy");
        }
        String candidate = jdbc.queryForObject("SELECT candidate_version FROM trademark_catalog_comparison WHERE id = ?", String.class, pair);
        runtime.serveForPreview(candidate);
        var checkpoint = shadow().run(request);
        assertThat(checkpoint.state()).isEqualTo("CHECKPOINTED");
        assertThat(checkpoint.activationObservation()).isEqualTo("LOCAL_SCANNER_DIFFERS_FROM_DB_HEAD");
        jdbc.update("UPDATE workspace_listing SET version = version + 1 WHERE id = ?", sample.id());
        var rejected = shadow().run(request);
        assertThat(rejected.state()).isEqualTo("STALE");
        assertThat(rejected.reason()).isEqualTo("LISTING_EVIDENCE_CHANGED");
        assertThat(stateOf(sample)).isEqualTo("NONE");

        var rollbackExperiment = request(pair, w, "activation-change", 1);
        assertThat(shadow().run(rollbackExperiment).state()).isEqualTo("CHECKPOINTED");
        activations.activate(candidate, CatalogActivations.Reason.MANUAL, null, null);
        activations.rollback(null, null);
        assertThat(shadow().run(rollbackExperiment).reason()).isEqualTo("CONTEXT_OR_ACTIVATION_CHANGED");

        var watchlistExperiment = request(pair, w, "watchlist-change", 1);
        assertThat(shadow().run(watchlistExperiment).state()).isEqualTo("CHECKPOINTED");
        watch(w.team(), "An invented watchlist mark");
        assertThat(shadow().run(watchlistExperiment).reason()).isEqualTo("CONTEXT_OR_ACTIVATION_CHANGED");
    }

    @Test
    void catalogTransitionsAndUnreadPicturesAreNeverDiscardedAsIrrelevant() throws Exception {
        World w = world();
        String status = AuditCatalogFixtures.registered("Varnolisk", "90000011");
        String classes = AuditCatalogFixtures.registered("Halobirch", "90000012");
        String removal = AuditCatalogFixtures.registered("Montavask", "90000013");
        long pair = pairWith(List.of(status, classes, removal),
                List.of(status.replace("REGISTERED", "PENDING"), classes.replace("[25]", "[21]")));
        var changedStatus = listing(w, "status", "Varnolisk");
        var changedClasses = listing(w, "classes", "Halobirch");
        var removed = listing(w, "removed", "Montavask");
        var unread = listing(w, "unread", "Plain bowl");
        jdbc.update("""
                INSERT INTO workspace_listing_asset (id, client_id, listing_id, kind, storage, object_key,
                    sha256, mime, bytes, width, height, position, ocr_status, created_at)
                VALUES (gen_random_uuid(), ?, ?, 'DESIGN', 'LOCAL', 'synthetic', ?, 'image/png',
                    1, 1, 1, 0, 'FAILED', now())
                """, w.client(), unread.id(), "e".repeat(64));

        var report = shadow().run(request(pair, w, "catalog-transitions", 1));
        assertThat(report.state()).isEqualTo("COMPLETE");
        assertThat(report.candidates()).isEqualTo(4);
        assertThat(report.incomplete()).isOne();
        assertThat(report.proposedGate()).isEqualTo("NO_GO");
        for (Listing listing : List.of(changedStatus, changedClasses, removed, unread)) {
            assertThat(jdbc.queryForObject("SELECT selected FROM trademark_shadow_listing WHERE run_id = ? AND listing_id = ?",
                    Boolean.class, report.id(), listing.id())).isTrue();
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM trademark_shadow_alert_preview WHERE run_id = ? AND listing_id = ?",
                Long.class, report.id(), removed.id())).isZero();
    }

    @Test
    void incompatibleOrUnfinishedPreviewDoesNotStartAnyScan() throws Exception {
        World w = world();
        long pair = pair();
        listing(w, "fixture", "Zephyr Quince");
        jdbc.update("UPDATE trademark_catalog_comparison SET status = 'BLOCKED', reason = 'SOURCE_NAMESPACE_MISMATCH' WHERE id = ?", pair);
        var result = shadow().run(request(pair, w, "unsupported", 1));
        assertThat(result.state()).isEqualTo("BLOCKED");
        assertThat(result.candidates()).isZero();
        assertThat(result.fallback()).isEqualTo("KEEP_EXISTING_FULL_AUDIT");
        verifyNoInteractions(mailer, mailSender);
    }

    private CatalogShadow shadow() {
        return new CatalogShadow(jdbc, transactions, lock, runtime, auditor, contexts, accounts, listings, templates, store, trademarkRulesets, normalizers, "test");
    }

    private CatalogShadow.Request request(long pair, World w, String name, int batches) {
        return new CatalogShadow.Request(pair, w.client(), w.shopA().id(), name, batches);
    }

    private Listing listing(World w, String sku, String title) {
        return insert(w.team(), w.shopA(), w.templateA(), sku, fields(title, "Ivory gift", "mug"), w.sellerA().getId());
    }

    private int count(String table) {
        return jdbc.queryForObject("SELECT count(*) FROM " + table, Integer.class);
    }

    private long pair() throws Exception {
        String stable = AuditCatalogFixtures.registered("Varnolisk", "90000001");
        return pairWith(List.of(stable), List.of(stable, AuditCatalogFixtures.registered("Zephyr Quince", "90000002")));
    }

    private long pairWith(List<String> previous, List<String> candidate) throws Exception {
        LocalDate a = LocalDate.parse("2026-01-01");
        LocalDate b = a.plusDays(1);
        String prefixes = "{\"2026-01-01\":\"" + "a".repeat(64) + "\",\"2026-01-02\":\"" + "b".repeat(64) + "\"}";
        String old = importCatalog(a, prefixes, previous);
        String next = importCatalog(b, prefixes, candidate);
        activations.activate(old, CatalogActivations.Reason.MANUAL, null, null);
        runtime.evaluate();
        return comparisons.compare(old, next, 1).id();
    }

    private String importCatalog(LocalDate day, String prefix, List<String> records) throws Exception {
        String label = "shadow-" + UUID.randomUUID().toString().substring(0, 8);
        String name = label + ".jsonl";
        byte[] bytes = (String.join("\n", records) + "\n").getBytes(StandardCharsets.UTF_8);
        Files.write(directory.resolve(name), bytes);
        var source = new CatalogManifest.Source("uspto", name, "synthetic", "https://example.invalid/shadow",
                "test-only", day, HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)));
        var entry = new CatalogManifest.Entry(label, "jsonl-1", List.of(source), Set.of(21, 25), Set.of(MarkStatus.REGISTERED, MarkStatus.PENDING));
        var evidence = new CatalogSnapshotEvidence("fixture-" + day, day, "b".repeat(64), "c".repeat(64), prefix);
        return importer.importReviewedSnapshot(entry, directory, new TextNormalizer(trademarkRulesets.ruleset().normalization()),
                NormalizationIdentity.of(trademarkRulesets.ruleset()), evidence, () -> {}, 60).catalog().version();
    }
}
