package com.thanhdatpb.listingguard.api.app.settings;

import com.thanhdatpb.listingguard.api.app.AppNavEnabled;
import com.thanhdatpb.listingguard.api.app.ScreenAccess;
import com.thanhdatpb.listingguard.api.app.ScreenId;
import com.thanhdatpb.listingguard.api.app.Viewer;
import com.thanhdatpb.listingguard.api.app.settings.SettingsViews.Block;
import com.thanhdatpb.listingguard.api.app.settings.SettingsViews.Choice;
import com.thanhdatpb.listingguard.api.app.settings.SettingsViews.Done;
import com.thanhdatpb.listingguard.api.app.settings.SettingsViews.Field;
import com.thanhdatpb.listingguard.api.app.settings.SettingsViews.Form;
import com.thanhdatpb.listingguard.api.app.settings.SettingsViews.Item;
import com.thanhdatpb.listingguard.api.app.settings.SettingsViews.Page;
import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
import com.thanhdatpb.listingguard.api.console.workspace.BoardViews;
import com.thanhdatpb.listingguard.api.console.workspace.BoardViews.Cell;
import com.thanhdatpb.listingguard.api.console.workspace.BoardViews.Column;
import com.thanhdatpb.listingguard.api.console.workspace.BoardViews.Figure;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.api.workspace.audit.AlertService;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditModels.AccountRun;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditModels.Run;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditModels.StateCounts;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditStore;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditTypes.Reason;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditTypes.RunStatus;
import com.thanhdatpb.listingguard.api.workspace.audit.WorkspaceAudit;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectAccess.Scope;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.Project;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.stereotype.Service;

/**
 * The background audit of the workspace (ADR-061) as a page of "Cài đặt": where each seller account stands (x of y, read again every few seconds while a run
 * works), the listings by state, the history of runs, the button that audits an account again for those who manage it, and a person's own switch for the alert
 * e-mail. The same services as the Console page; an account of another client or a project the person may not see is empty (404).
 */
@Service
// One expression: Spring reads only one @ConditionalOnExpression of a bean, so stacking AppNavEnabled and AuditEnabled would test just one of them.
@ConditionalOnExpression(AppNavEnabled.EXPRESSION + " && ${listing-guard.workspace.audit.enabled:false}")
public class SettingsAudit {

    private static final String PROJECTS = "/app/projects";
    /** How often the page reads itself again while a run works, in seconds. */
    static final int REFRESH = 3;
    private static final int HISTORY = 20;

    private final ScreenAccess screens;
    private final WorkspaceAccess access;
    private final AuditStore store;
    private final WorkspaceAudit audit;
    private final ConsoleMessages messages;
    private final SettingsScreen settings;
    private final ObjectProvider<AlertService> alerts;

    SettingsAudit(ScreenAccess screens, WorkspaceAccess access, AuditStore store, WorkspaceAudit audit, ConsoleMessages messages, SettingsScreen settings,
                  ObjectProvider<AlertService> alerts) {
        this.screens = screens;
        this.access = access;
        this.store = store;
        this.audit = audit;
        this.messages = messages;
        this.settings = settings;
        this.alerts = alerts;
    }

    /** Whether a form of this page is one of the forms of this class. */
    public static boolean handles(String page) {
        return "audit".equals(page);
    }

    /** One line of progress or history. */
    private record Row(UUID accountId, String account, String marketplace, String reason, String status, String code, int total, int processed, int percent,
                       boolean running, int newRiskListings, String catalog, String watchlist, String started, String finished, String note) {
    }

    /** The audit of the projects of the person (or of the one they chose). */
    public Optional<Page> page(Viewer viewer, String project) {
        if (!screens.open(viewer, ScreenId.AUDIT)) {
            return Optional.empty();
        }
        Actor actor = viewer.actor();
        Optional<Scope> scope = access.scope(actor, project);
        if (viewer.trademarkReviewer() && scope.isEmpty()) {
            return Optional.empty();
        }
        Set<UUID> projectIds = scope.map(Scope::effective).orElse(null);
        List<SellerAccount> sellerAccounts = access.accounts(actor).stream().filter(a -> projectIds == null || projectIds.contains(a.projectId())).toList();
        List<Row> progress = progress(actor, sellerAccounts);
        boolean running = progress.stream().anyMatch(Row::running);
        boolean admin = access.canManageSomewhere(actor);
        List<Block> blocks = new ArrayList<>();
        if (sellerAccounts.isEmpty()) {
            blocks.add(Block.of("empty", messages.get("workspace.empty.accounts.title"), messages.get("workspace.empty.accounts.text"))
                    .links(viewer.trademarkReviewer() ? List.of() : List.of(new SettingsViews.Tab(messages.get("workspace.nav.accounts"), PROJECTS + "/accounts", false))));
            return Optional.of(page(viewer, scope, blocks, false));
        }

        StateCounts counts = projectIds == null ? store.counts(actor.clientId(), null) : store.counts(actor.clientId(), null, projectIds);
        Instant last = projectIds == null ? store.lastAuditedAt(actor.clientId()) : store.lastAuditedAt(actor.clientId(), projectIds);
        // the lists of the listings by state are the Console's until the list of /app has these filters (step 7)
        blocks.add(Block.of("counts", messages.get("workspace.audit.counts"), last == null ? null : messages.get("workspace.audit.last", messages.dateTime(last)))
                .figures(List.of(
                        state("new_risk", "workspace.audit.state.new_risk", counts.newRisk(), "NEW_RISK", "severe"),
                        state("error", "workspace.audit.state.error", counts.error(), "ERROR", "severe"),
                        state("warning", "workspace.audit.state.warning", counts.warning(), "WARNING", "caution"),
                        state("clean", "workspace.audit.state.clean", counts.clean(), "CLEAN", null),
                        state("incomplete", "workspace.audit.state.incomplete", counts.incomplete(), "INCOMPLETE", null),
                        state("none", "workspace.check.none", counts.unchecked(), "NONE", null))));

        List<List<Cell>> rows = new ArrayList<>();
        for (Row row : progress) {
            rows.add(List.of(Cell.text(row.account() + " · " + row.marketplace()), Cell.chip(chip(row.code()), row.status()),
                    Cell.text(row.code().equals("never") ? "—" : row.processed() + "/" + row.total() + " (" + row.percent() + "%)"), Cell.text(row.reason()),
                    Cell.number(String.valueOf(row.newRiskListings()))));
        }
        Block progressBlock = Block.of("progress", messages.get("workspace.audit.progress"), null).tables(List.of(new BoardViews.Table("audit-progress",
                messages.get("workspace.audit.progress"), List.of(new Column(messages.get("workspace.audit.col.account"), false),
                        new Column(messages.get("workspace.audit.col.state"), false), new Column(messages.get("workspace.audit.col.progress"), false),
                        new Column(messages.get("workspace.audit.col.reason"), false), new Column(messages.get("workspace.audit.col.new"), true)), rows, null)));
        if (admin) {
            List<Item> items = new ArrayList<>();
            for (Row row : progress) {
                if (access.canManage(actor, row.accountId())) {
                    items.add(new Item("run-" + row.accountId(), row.account() + " · " + row.marketplace(), row.status() + (row.note().isEmpty() ? "" : " — " + row.note()),
                            List.of(new Form("audit-run-" + row.accountId(), "audit/run", null, messages.get("workspace.audit.run"), null,
                                    List.of(Field.hidden("id", row.accountId().toString()))))));
                }
            }
            progressBlock = progressBlock.items(items);
        }
        blocks.add(progressBlock);

        List<List<Cell>> history = new ArrayList<>();
        (projectIds == null ? store.history(actor.clientId(), HISTORY) : store.history(actor.clientId(), HISTORY, projectIds)).forEach(run -> {
            Row row = row(run, run.run().status());
            history.add(List.of(Cell.text(row.started().isEmpty() ? row.finished() : row.started()), Cell.text(row.account()), Cell.text(row.reason()),
                    Cell.text(row.status() + (viewer.trademarkReviewer() || row.note().isEmpty() ? "" : " — " + row.note())), Cell.text(row.catalog().isEmpty() ? "—" : row.catalog()),
                    Cell.text(row.watchlist().isEmpty() ? "—" : row.watchlist()), Cell.number(row.processed() + "/" + row.total()),
                    Cell.number(String.valueOf(row.newRiskListings()))));
        });
        blocks.add(Block.of("history", messages.get("workspace.audit.history"), history.isEmpty() ? messages.get("workspace.audit.history.empty") : null)
                .tables(history.isEmpty() ? List.of() : List.of(new BoardViews.Table("audit-history", messages.get("workspace.audit.history"),
                        List.of(new Column(messages.get("workspace.audit.col.when"), false), new Column(messages.get("workspace.audit.col.account"), false),
                                new Column(messages.get("workspace.audit.col.reason"), false), new Column(messages.get("workspace.audit.col.state"), false),
                                new Column(messages.get("workspace.audit.col.catalog"), false), new Column(messages.get("workspace.audit.col.watchlist"), false),
                                new Column(messages.get("workspace.audit.col.listings"), true), new Column(messages.get("workspace.audit.col.new"), true)),
                        history, null))));

        if (!viewer.trademarkReviewer() && alerts.getIfAvailable() != null) {
            blocks.add(Block.of("email", messages.get("workspace.audit.email"), messages.get("workspace.audit.email.hint")).forms(List.of(new Form("audit-email",
                    "audit/email", null, messages.get("workspace.audit.email.save"), null, List.of(Field.checkbox("enabled", messages.get("workspace.audit.email.label"),
                            store.emailEnabled(actor.clientId(), actor.accountId()), null))))));
        }
        return Optional.of(page(viewer, scope, blocks, running));
    }

    private Page page(Viewer viewer, Optional<Scope> scope, List<Block> blocks, boolean running) {
        String chosen = scope.map(found -> found.selected() == null ? "all" : found.selected().toString()).orElse(null);
        return new Page(messages.get("workspace.audit.heading"), messages.get("workspace.audit.intro"), settings.tabs(viewer, ScreenId.AUDIT), chosen,
                scope.map(this::picker).orElse(List.of()), List.of(new SettingsViews.Tab(messages.get("workspace.audit.open.new"), "/app/listings?check=NEW_RISK", false)),
                blocks, running ? REFRESH : 0);
    }

    /** "All" (or "mine") and each project the person sees; no choice when there is only one place to look. */
    private List<Choice> picker(Scope scope) {
        List<Choice> options = new ArrayList<>();
        if (scope.offersAll() || scope.projects().size() > 1) {
            options.add(new Choice("all", messages.get(scope.offersAll() ? "project.scope.all" : "project.scope.mine")));
        }
        for (Project project : scope.projects()) {
            options.add(new Choice(project.id().toString(), project.enabled() ? project.name() : project.name() + " (" + messages.get("project.off") + ")"));
        }
        return options.size() > 1 ? options : List.of();
    }

    private Figure state(String code, String label, long count, String check, String severity) {
        return new Figure(code, messages.get(label), String.valueOf(count), "/app/listings?check=" + check, severity, null);
    }

    private static String chip(String code) {
        return switch (code) {
            case "done" -> "success";
            case "failed" -> "danger";
            case "queued", "running" -> "info";
            default -> "neutral";
        };
    }

    // ------------------------------------------------------------------ the actions

    /** Does what a form of this page asks: audit an account again, or switch the person's own alert e-mail. */
    public Done act(Viewer viewer, String action, Map<String, String> values) {
        Actor actor = viewer.actor();
        return switch (action) {
            case "run" -> {
                UUID id = uuid(values.get("id"));
                if (id == null || access.account(actor, id).isEmpty()) {
                    yield new Done("missing", null, null, null);
                }
                if (!access.canManage(actor, id)) {
                    yield new Done("forbidden", null, null, null);
                }
                if (audit.request(actor.clientId(), id, Reason.MANUAL, null, actor.accountId()).isEmpty()) {
                    yield new Done("missing", null, null, null);
                }
                yield Done.ok(messages.get("workspace.audit.queued"), null);
            }
            case "email" -> {
                store.setEmailEnabled(actor.clientId(), actor.accountId(), "true".equals(values.get("enabled")) || "on".equals(values.get("enabled")));
                yield Done.ok(messages.get("workspace.audit.email.saved"), null);
            }
            default -> new Done("missing", null, null, null);
        };
    }

    // ------------------------------------------------------------------ rows

    private List<Row> progress(Actor actor, List<SellerAccount> sellerAccounts) {
        Map<UUID, AccountRun> latest = new LinkedHashMap<>();
        store.latestRuns(actor.clientId()).forEach(run -> latest.put(run.accountId(), run));
        List<Row> rows = new ArrayList<>();
        for (SellerAccount account : sellerAccounts) {
            AccountRun run = latest.get(account.id());
            rows.add(run == null ? new Row(account.id(), account.name(), marketplace(account.marketplace().name()), "", messages.get("workspace.audit.run.never"), "never", 0,
                    0, 0, false, 0, "", "", "", "", "") : row(run, run.run().status()));
        }
        return rows;
    }

    private Row row(AccountRun accountRun, RunStatus status) {
        Run run = accountRun.run();
        int processed = Math.min(run.total(), run.processed());
        int percent = run.total() == 0 ? (status == RunStatus.DONE ? 100 : 0) : (int) (100L * processed / run.total());
        String code = status.name().toLowerCase(Locale.ROOT);
        return new Row(accountRun.accountId(), accountRun.accountName(), marketplace(accountRun.marketplace()),
                messages.get("workspace.audit.reason." + run.reason().name().toLowerCase(Locale.ROOT)), messages.get("workspace.audit.run." + code), code, run.total(),
                processed, percent, status == RunStatus.QUEUED || status == RunStatus.RUNNING, run.newRiskListings(),
                run.catalogVersion() == null ? "" : run.catalogVersion(),
                run.watchlistVersion() == null ? "" : run.watchlistVersion().substring(0, Math.min(12, run.watchlistVersion().length())),
                run.startedAt() == null ? "" : messages.dateTime(run.startedAt()), run.finishedAt() == null ? "" : messages.dateTime(run.finishedAt()),
                run.noteCode() == null ? "" : messages.get("workspace.audit.note." + run.noteCode()));
    }

    private String marketplace(String code) {
        return messages.get("workspace.marketplace." + code.toLowerCase(Locale.ROOT));
    }

    private static UUID uuid(String text) {
        try {
            return text == null || text.isBlank() ? null : UUID.fromString(text.strip());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
