package com.thanhdatpb.listingguard.api.workspace.dashboard;

import com.thanhdatpb.listingguard.api.workspace.WorkspaceEvents;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueService;
import jakarta.annotation.PreDestroy;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Keeps the counts of the dashboards (ADR-074 §3). What changes is announced ({@link WorkspaceEvents.DataTouched}) and heard after the commit: the account is
 * remembered, and every {@code refresh-delay} the remembered accounts are counted again, once however many changes came. Every {@code reconcile-interval}, and at
 * the start, every account is counted again from the data, so a change nobody announced, or one announced to a process that stopped, is not lost for longer than
 * that. Both use the same count.
 */
@Component
@DashboardsEnabled
public class DashboardRefresher {

    private static final Logger log = LoggerFactory.getLogger(DashboardRefresher.class);

    private final DashboardRollupStore store;
    private final QueueService queue;
    private final DashboardProperties properties;
    private final Set<WorkspaceEvents.DataTouched> touched = ConcurrentHashMap.newKeySet();
    private ScheduledExecutorService executor;

    public DashboardRefresher(DashboardRollupStore store, QueueService queue, DashboardProperties properties) {
        this.store = store;
        this.queue = queue;
        this.properties = properties;
    }

    @TransactionalEventListener(fallbackExecution = true)
    public void on(WorkspaceEvents.DataTouched event) {
        touched.add(event);
    }

    @EventListener(ApplicationReadyEvent.class)
    public synchronized void start() {
        if (!properties.autoRefresh() || executor != null) {
            return;
        }
        executor = Executors.newSingleThreadScheduledExecutor(task -> {
            Thread thread = new Thread(task, "dashboard-counts");
            thread.setDaemon(true);
            return thread;
        });
        long delay = Math.max(200, properties.refreshDelay().toMillis());
        executor.scheduleWithFixedDelay(() -> quietly("count after a change", this::drain), delay, delay, TimeUnit.MILLISECONDS);
        executor.scheduleWithFixedDelay(() -> quietly("periodic count", this::reconcile), 2_000,
                Math.max(1_000, properties.reconcileInterval().toMillis()), TimeUnit.MILLISECONDS);
    }

    @PreDestroy
    public synchronized void stop() {
        if (executor != null) {
            executor.shutdownNow();
            executor = null;
        }
    }

    private static void quietly(String what, Runnable task) {
        try {
            task.run();
        } catch (RuntimeException e) {
            // the next turn tries again; the periodic count repairs what a failed turn left
            log.warn("The dashboards' {} failed ({})", what, e.getClass().getSimpleName());
        }
    }

    /** Counts what changed since the last call; returns how many accounts were counted. */
    public int drain() {
        synchronized (touched) {
            List<WorkspaceEvents.DataTouched> found = new ArrayList<>(touched);
            if (found.isEmpty()) {
                return 0;
            }
            found.forEach(touched::remove);
            Set<DashboardRollupStore.Account> accounts = new LinkedHashSet<>();
            Set<List<UUID>> seen = new LinkedHashSet<>();
            for (WorkspaceEvents.DataTouched event : found) {
                UUID accountId = event.accountId() != null ? event.accountId() : store.accountOfListing(event.clientId(), event.listingId()).orElse(null);
                if (accountId != null && seen.add(List.of(event.clientId(), accountId))) {
                    store.account(event.clientId(), accountId).ifPresent(accounts::add);
                }
            }
            // what happened today, and yesterday for a change that was made before midnight and heard after it
            LocalDate since = store.today().minusDays(1);
            Set<List<UUID>> projects = new LinkedHashSet<>();
            for (DashboardRollupStore.Account account : accounts) {
                store.recompute(account, since);
                projects.add(List.of(account.clientId(), account.projectId()));
            }
            projects.forEach(project -> groups(project.get(0), project.get(1)));
            return accounts.size();
        }
    }

    /** Counts every account and every project again from the data. */
    public void reconcile() {
        synchronized (touched) {
            long started = System.nanoTime();
            LocalDate since = store.today().minusDays(properties.historyDays());
            List<DashboardRollupStore.Account> accounts = store.accounts();
            accounts.forEach(account -> store.recompute(account, since));
            store.projects().forEach(project -> groups(project.getKey(), project.getValue()));
            log.info("Dashboard counts of {} account(s) made again in {} ms", accounts.size(), (System.nanoTime() - started) / 1_000_000);
        }
    }

    /** Asks for every account of one client to be counted again: a board that finds no counts yet does not wait for them. */
    public void askAgain(UUID clientId) {
        store.accounts(clientId).forEach(account -> touched.add(new WorkspaceEvents.DataTouched(clientId, account.accountId(), null)));
    }

    private void groups(UUID clientId, UUID projectId) {
        store.recomputeGroups(clientId, projectId, queue.allUnits(clientId, projectId));
    }
}
