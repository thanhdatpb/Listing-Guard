package com.thanhdatpb.listingguard.api.app.settings;

import com.thanhdatpb.listingguard.api.app.AppNavEnabled;
import com.thanhdatpb.listingguard.api.app.ScreenAccess;
import com.thanhdatpb.listingguard.api.app.ScreenId;
import com.thanhdatpb.listingguard.api.app.Viewer;
import com.thanhdatpb.listingguard.api.app.settings.SettingsViews.Block;
import com.thanhdatpb.listingguard.api.app.settings.SettingsViews.Page;
import com.thanhdatpb.listingguard.api.app.settings.SettingsViews.Tab;
import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
import com.thanhdatpb.listingguard.api.console.workspace.BoardViews.Cell;
import com.thanhdatpb.listingguard.api.console.workspace.BoardViews.Column;
import com.thanhdatpb.listingguard.api.console.workspace.BoardViews.Table;
import com.thanhdatpb.listingguard.api.trademark.CatalogHealth;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectAccess;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.Project;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectsEnabled;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** "Quản trị · Dữ liệu trademark" (ADR-126): which trademark data is served and how far the listings were checked again with it, as aggregate numbers only. */
@Component
@AppNavEnabled
@ProjectsEnabled
public class SettingsCatalogOperations {

    private final CatalogHealth health;
    private final ConsoleMessages messages;
    private final ScreenAccess screens;
    private final ProjectAccess rules;
    private final AdminMenu menu;

    SettingsCatalogOperations(CatalogHealth health, ConsoleMessages messages, ScreenAccess screens, ProjectAccess rules, AdminMenu menu) {
        this.health = health;
        this.messages = messages;
        this.screens = screens;
        this.rules = rules;
        this.menu = menu;
    }

    /** Empty: this person may not open the page. */
    public Optional<Page> page(Viewer viewer) {
        if (!screens.open(viewer, ScreenId.TRADEMARK_DATA)) {
            return Optional.empty();
        }
        List<UUID> projects = rules.visibleProjects(viewer.actor()).stream().map(Project::id).toList();
        return Optional.of(new Page(messages.get("admin.nav.trademark"), messages.get("admin.trademark.intro"), menu.tabs(viewer, ScreenId.TRADEMARK_DATA), null,
                List.of(), List.of(), List.of(block(viewer.clientId(), projects, screens.open(viewer, ScreenId.AUDIT)))));
    }

    private Block block(UUID clientId, Collection<UUID> visibleProjects, boolean canOpenAudit) {
        var summary = health.read(clientId, visibleProjects);
        var runtime = summary.runtime();
        var imported = summary.servingImport();
        var progress = summary.progress();
        List<List<Cell>> rows = new ArrayList<>();
        row(rows, "state", message(summary.activationMismatch() ? "state.mismatch" : "state." + runtime.state().name()));
        row(rows, "mode", message("mode." + runtime.mode()));
        row(rows, "configured", runtime.configuredVersion());
        row(rows, "serving", runtime.servingVersion());
        row(rows, "ruleset", summary.ruleset());
        row(rows, "latestImport", summary.latestImported());
        row(rows, "latestActivation", summary.latestActivated());
        row(rows, "sourceDate", imported == null ? null : imported.sourceDate());
        row(rows, "age", summary.sourceAgeDays());
        row(rows, "importedAt", imported == null ? null : messages.dateTime(imported.importedAt()));
        row(rows, "records", imported == null ? null : imported.records());
        row(rows, "eligible", imported == null ? null : imported.eligible());
        row(rows, "importEvidence", imported == null ? null : available(imported.metadataComplete()));
        row(rows, "lastSuccess", sync(summary.lastSuccess()));
        row(rows, "lastFailure", sync(summary.lastFailure()));
        row(rows, "worker", available(summary.auditAvailable()));
        row(rows, "alerts", available(summary.projectAlerts()));
        row(rows, "email", available(summary.emailAvailable()));
        row(rows, "checked", progress == null || runtime.servingVersion() == null ? null : progress.checked());
        row(rows, "outstanding", progress == null || runtime.servingVersion() == null ? null : progress.outstanding());
        row(rows, "queued", progress == null ? null : progress.queued());
        row(rows, "running", progress == null ? null : progress.running());
        row(rows, "failed", progress == null ? null : progress.failed());
        Block block = Block.of("catalog-operations", message("title"), message("recovery"))
                .tables(List.of(new Table("catalog-operations", message("statusTable"),
                        List.of(new Column(message("metric"), false), new Column(message("value"), false)), rows, null)));
        return canOpenAudit ? block.links(List.of(new Tab(message("auditLink"), "/app/projects/audit", false))) : block;
    }

    private void row(List<List<Cell>> rows, String key, Object value) {
        rows.add(List.of(Cell.text(message(key)), Cell.text(value == null ? message("unavailable") : value.toString())));
    }

    private String sync(CatalogHealth.SyncOutcome outcome) {
        if (outcome == null) {
            return null;
        }
        String result = message("sync." + outcome.status()) + " · " + messages.dateTime(outcome.finishedAt());
        return outcome.catalogVersion() == null ? result : result + " · " + outcome.catalogVersion();
    }

    private String available(boolean value) {
        return message(value ? "available" : "unavailable");
    }

    private String message(String key) {
        return messages.get("catalog.operations." + key);
    }
}
