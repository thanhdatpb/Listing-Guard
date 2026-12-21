package com.thanhdatpb.listingguard.api.workspace.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doReturn;

import com.thanhdatpb.listingguard.api.trademark.AuditCatalogFixtures;
import com.thanhdatpb.listingguard.api.trademark.CatalogActivations;
import com.thanhdatpb.listingguard.api.trademark.CatalogHealth;
import com.thanhdatpb.listingguard.api.trademark.TrademarkCatalogRuntime;
import com.thanhdatpb.listingguard.api.trademark.TrademarkProperties;
import com.thanhdatpb.listingguard.api.trademark.sync.UsptoSyncStore;
import com.thanhdatpb.listingguard.api.workspace.ListingStatusService;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.Marketplace;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectSettings;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.support.TransactionTemplate;

@TestPropertySource(properties = "listing-guard.workspace.alerts.email.enabled=false")
class CatalogOperationsIntegrationTest extends ProjectAlertsBase {

    @Autowired private CatalogHealth health;
    @Autowired private UsptoSyncStore sync;
    @Autowired private TransactionTemplate transactions;
    @Autowired private ListingStatusService gate;
    @Autowired private AuditContexts contexts;
    @Autowired private AuditProperties properties;
    @Autowired private ListingAuditor auditor;
    @MockitoSpyBean private AuditWorker background;

    @Test
    void anImportedCatalogNeedsActivationAndRechecksTheWholeAccountAfterRestart() {
        doReturn(true).when(background).backgroundAvailable();
        var w = world();
        var other = world();
        var strict = ProjectSettings.find(ProjectSettings.TRADEMARK_VERIFICATION).orElseThrow();
        projectStore.putSetting(w.client(), w.alpha().id(), strict, "REQUIRE_COMPLETE_CATALOG", w.owner().getId());
        String a = serveCatalog(List.of("Qualmark"), List.of());
        var live = inAlpha(w, "OPS-L", "Soft Zorvex hoodie for you", "LIVE");
        var ready = inAlpha(w, "OPS-R", "A plain ceramic mug", "READY_TO_EXPORT");
        var exported = inAlpha(w, "OPS-E", "Soft Qualmark hoodie for you", "EXPORTED");
        jdbc.update("UPDATE workspace_listing SET approved_hash = content_hash, approved_at = now() WHERE id = ?", exported.id());
        var beta = listing(w.team(), w.shopB(), w.templateB(), "OPS-B", "A plain shirt", w.sellerB().getId(), "LIVE");
        var foreign = inAlpha(other, "OPS-X", "A plain mug", "LIVE");
        audit();
        assertThat(checkedVersion(live)).isEqualTo(a);
        assertThat(gate.verdicts(w.client(), List.of(live.id())).get(live.id()).mandatoryBlock()).isFalse();
        assertThat(health.read(w.client(), List.of(w.alpha().id())).progress().checked()).isEqualTo(3);

        String b = importMarks("ops-b", AuditCatalogFixtures.registered("Qualmark", "a"), AuditCatalogFixtures.registered("Zorvex", "b"));
        assertThatThrownBy(() -> importMarks("ops-failed", "{}")).isInstanceOf(RuntimeException.class);
        long failed = sync.startRun(UsptoSyncStore.Mode.OFFLINE, false);
        sync.finishRun(failed, UsptoSyncStore.RunStatus.FAILED, UsptoSyncStore.RunSummary.of(0, 0, "fixture exception detail"));
        var before = health.read(w.client(), List.of(w.alpha().id()));
        assertThat(before.latestImported()).isEqualTo(b);
        assertThat(before.runtime().servingVersion()).isEqualTo(a);
        assertThat(before.servingImport().eligible()).isEqualTo(1);
        assertThat(before.lastFailure().status()).isEqualTo("FAILED");
        assertThat(before.projectAlerts()).isTrue();
        assertThat(before.emailAvailable()).isFalse();

        var pinned = new TrademarkCatalogRuntime(new TrademarkProperties("classpath:rulesets/trademark-risk-2026-11b.yaml",
                List.of("ETSY", "AMAZON"), a, "catalogs"), jdbc, transactions, trademarkRulesets);
        pinned.evaluate();
        activations.activate(b, CatalogActivations.Reason.MANUAL, null, null);
        assertThat(pinned.refreshActivation()).isFalse();
        assertThat(pinned.operationsView().servingVersion()).isEqualTo(a);
        assertThat(gate.verdicts(w.client(), List.of(live.id())).get(live.id()).mandatoryBlock()).isTrue();
        assertThat(runtime.refreshActivation()).isTrue();
        assertThat(health.read(w.client(), List.of(w.alpha().id())).progress().outstanding()).isEqualTo(3);

        // A single-listing run on B must not hide the two other listings from drift detection.
        worker.drain();
        audit.request(w.client(), w.shopA().id(), AuditTypes.Reason.MANUAL, List.of(ready.id()), null);
        worker.drain();
        assertThat(checkedVersion(ready)).isEqualTo(b);
        assertThat(checkedVersion(live)).isEqualTo(a);
        triggers.checkDrift();
        var restarted = new AuditTriggers(store, contexts, properties, clock);
        restarted.checkDrift();
        assertThat(runCount(w.client(), w.shopA().id(), "QUEUED")).isEqualTo(1);
        UUID runId = jdbc.queryForObject("UPDATE workspace_audit_run SET status = 'RUNNING', attempts = 1, lease_until = now() - interval '1 minute' "
                + "WHERE client_id = ? AND account_id = ? AND status = 'QUEUED' RETURNING id", UUID.class, w.client(), w.shopA().id());
        var env = auditor.env(w.client(), w.shopA().id(), Marketplace.ETSY, w.templateA(),
                contexts.of(w.client(), "ETSY", w.alpha().id()), Map::of);
        assertThat(auditor.audit(env, exported, runId).outcome()).isEqualTo(ListingAuditor.Outcome.AUDITED);
        worker.drain();
        assertThat(store.run(w.client(), runId).orElseThrow().attempts()).isEqualTo(2);
        assertThat(store.run(w.client(), runId).orElseThrow().skipped()).isEqualTo(1);
        restarted.checkDrift();
        assertThat(runCount(w.client(), w.shopA().id(), "QUEUED")).isZero();
        assertThat(checkedVersion(live)).isEqualTo(b);
        assertThat(checkedVersion(exported)).isEqualTo(b);
        assertThat(alertsOf(live)).singleElement().satisfies(row -> assertThat(row).containsEntry("subject_kind", "CATALOG"));
        assertThat(alertsOf(exported)).isEmpty();
        assertThat(alertsOf(beta)).isEmpty();
        assertThat(alertsOf(foreign)).isEmpty();
        assertThat(recipients(w)).isEmpty();
        assertThat(health.read(w.client(), List.of(w.alpha().id())).progress().checked()).isEqualTo(3);
        assertThat(health.read(w.client(), List.of(w.beta().id())).progress().checked()).isEqualTo(1);
        assertThat(health.read(other.client(), List.of(w.alpha().id())).progress().checked()).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM workspace_catalog_audit_history WHERE client_id = ? AND listing_id = ? AND catalog_version = ?",
                Long.class, w.client(), live.id(), a)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT findings::text FROM workspace_catalog_audit_history WHERE client_id = ? AND listing_id = ? AND catalog_version = ?",
                String.class, w.client(), exported.id(), a)).contains("Qualmark");
        assertThat(jdbc.queryForObject("SELECT approved_hash FROM workspace_listing WHERE id = ?", String.class, exported.id()))
                .isEqualTo(exported.contentHash());
        assertThat(listings.find(w.client(), live.id()).orElseThrow().contentHash()).isEqualTo(live.contentHash());
        assertThat(listings.find(w.client(), live.id()).orElseThrow().status()).isEqualTo(live.status());
    }

    @Test
    void activationRejectsAPartialCandidateAndKeepsTheLastKnownGoodSnapshot() {
        String a = serveCatalog(List.of("Qualmark"), List.of());
        String b = importMarks("ops-partial", AuditCatalogFixtures.registered("Zorvex", "z"), AuditCatalogFixtures.registered("Brimwick", "b"));
        var candidate = activations.find(b).orElseThrow();
        jdbc.update("DELETE FROM trademark_entry WHERE catalog_version_id = ? AND normalized = 'zorvex'", candidate.id());
        assertThatThrownBy(() -> activations.activate(b, CatalogActivations.Reason.MANUAL, null, null))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("metadata");
        assertThat(activations.current().orElseThrow().catalogVersion()).isEqualTo(a);
        // Simulate an externally inconsistent activation row to exercise runtime refusal as well.
        jdbc.update("INSERT INTO trademark_catalog_activation(catalog_version_id, catalog_version, reason) VALUES (?, ?, 'MANUAL')", candidate.id(), b);
        assertThat(runtime.refreshActivation()).isTrue();
        assertThat(runtime.operationsView().servingVersion()).isEqualTo(a);
        assertThat(runtime.refreshActivation()).isFalse();
        assertThat(health.read(team().client().getId(), List.of()).activationMismatch()).isTrue();
    }

    private String importMarks(String label, String... rows) {
        return AuditCatalogFixtures.importCatalog(importer, trademarkRulesets, label + "-" + UUID.randomUUID().toString().substring(0, 8), rows);
    }

    private String checkedVersion(Listing listing) {
        return store.audit(listing.clientId(), listing.id()).orElseThrow().catalogVersion();
    }

    private long runCount(UUID client, UUID account, String status) {
        return jdbc.queryForObject("SELECT count(*) FROM workspace_audit_run WHERE client_id = ? AND account_id = ? AND status = ?",
                Long.class, client, account, status);
    }
}
