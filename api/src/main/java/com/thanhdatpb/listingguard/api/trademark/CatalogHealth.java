package com.thanhdatpb.listingguard.api.trademark;

import com.thanhdatpb.listingguard.api.trademark.sync.UsptoSyncStore;
import com.thanhdatpb.listingguard.api.workspace.alerts.ProjectAlerts;
import com.thanhdatpb.listingguard.api.workspace.audit.AlertMailer;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditStore;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditWorker;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Collection;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Read-only catalog metadata and aggregate workload for a caller-authorized project scope. */
@Component
public class CatalogHealth {

    public record Import(LocalDate sourceDate, Instant importedAt, int records, Integer eligible, boolean metadataComplete) {}
    public record SyncOutcome(String status, Instant finishedAt, String catalogVersion) {}
    public record Summary(TrademarkCatalogRuntime.OperationsView runtime, String ruleset, Import servingImport, Long sourceAgeDays,
                          String latestImported, String latestActivated, boolean activationMismatch, SyncOutcome lastSuccess,
                          SyncOutcome lastFailure, boolean auditAvailable, boolean projectAlerts, boolean emailAvailable,
                          AuditStore.CatalogProgress progress) {}

    private final TrademarkCatalogRuntime runtime;
    private final CatalogActivations catalogs;
    private final UsptoSyncStore sync;
    private final JdbcTemplate jdbc;
    private final ObjectProvider<AuditStore> audits;
    private final ObjectProvider<AuditWorker> workers;
    private final ObjectProvider<ProjectAlerts> alerts;
    private final ObjectProvider<AlertMailer> mailers;
    private final boolean emailEnabled;
    private final Clock clock;

    public CatalogHealth(TrademarkCatalogRuntime runtime, CatalogActivations catalogs, UsptoSyncStore sync, JdbcTemplate jdbc,
                         ObjectProvider<AuditStore> audits, ObjectProvider<AuditWorker> workers, ObjectProvider<ProjectAlerts> alerts,
                         ObjectProvider<AlertMailer> mailers, @Value("${listing-guard.workspace.alerts.email.enabled:false}") boolean emailEnabled,
                         Clock clock) {
        this.runtime = runtime;
        this.catalogs = catalogs;
        this.sync = sync;
        this.jdbc = jdbc;
        this.audits = audits;
        this.workers = workers;
        this.alerts = alerts;
        this.mailers = mailers;
        this.emailEnabled = emailEnabled;
        this.clock = clock;
    }

    public Summary read(UUID clientId, Collection<UUID> authorizedProjects) {
        var view = runtime.operationsView(clientId);
        boolean demo = "TENANT_DEMO".equals(view.mode());
        var latest = demo ? null : catalogs.current().orElse(null);
        boolean mismatch = "FOLLOW_ACTIVATION".equals(view.mode())
                && !java.util.Objects.equals(view.servingActivationId(), latest == null ? null : latest.id());
        var metadata = view.servingId() == null ? null : imported(view.servingId());
        var sourceDate = metadata == null ? null : metadata.sourceDate();
        Long days = sourceDate == null ? null : ChronoUnit.DAYS.between(sourceDate, LocalDate.now(clock.withZone(ZoneOffset.UTC)));
        var audit = audits.getIfAvailable();
        var worker = workers.getIfAvailable();
        var progress = audit == null ? null : audit.catalogProgress(clientId, java.util.List.copyOf(authorizedProjects), view.servingVersion());
        var safeView = new TrademarkCatalogRuntime.OperationsView(view.mode(), version(view.configuredVersion()), version(view.servingVersion()),
                view.servingId(), view.servingActivationId(), view.state());
        return new Summary(safeView, runtime.activeRulesetVersion(), metadata, days,
                demo ? null : catalogs.latestImport().map(CatalogActivations.CatalogVersion::version).map(CatalogHealth::version).orElse(null),
                latest == null ? null : version(latest.catalogVersion()), mismatch,
                demo ? null : sync.latestOutcome(true).map(CatalogHealth::outcome).orElse(null),
                demo ? null : sync.latestOutcome(false).map(CatalogHealth::outcome).orElse(null),
                worker != null && worker.backgroundAvailable(), alerts.getIfAvailable() != null, emailEnabled && mailers.getIfAvailable() != null,
                progress);
    }

    /** The declared day of the data that {@code view} says is served; null while none is. One statement, for a page that needs no more than that. */
    public LocalDate sourceDate(TrademarkCatalogRuntime.OperationsView view) {
        return view.servingId() == null ? null : jdbc.query("SELECT source_date FROM trademark_catalog_version WHERE id = ?",
                (rs, n) -> rs.getObject("source_date", LocalDate.class), view.servingId()).stream().findFirst().orElse(null);
    }

    private Import imported(long id) {
        return jdbc.query("""
                SELECT source_date, imported_at, records_loaded, eligible_records,
                       records_loaded > 0 AND records_read::bigint = records_filtered::bigint + records_merged + records_loaded
                           AND EXISTS (SELECT 1 FROM trademark_catalog_source s WHERE s.catalog_version_id = v.id) AS complete
                FROM trademark_catalog_version v WHERE id = ?
                """, (rs, n) -> new Import(rs.getObject("source_date", Date.class).toLocalDate(),
                rs.getObject("imported_at", Timestamp.class).toInstant(), rs.getInt("records_loaded"),
                rs.getObject("eligible_records", Integer.class), rs.getBoolean("complete")), id).stream().findFirst().orElse(null);
    }

    private static SyncOutcome outcome(UsptoSyncStore.Run run) {
        return new SyncOutcome(run.status().name(), run.finishedAt(), version(run.catalogVersion()));
    }

    private static String version(String value) {
        return value != null && value.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,254}") ? value : null;
    }
}
