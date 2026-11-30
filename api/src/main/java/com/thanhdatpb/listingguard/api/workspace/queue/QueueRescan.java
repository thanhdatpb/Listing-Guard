package com.thanhdatpb.listingguard.api.workspace.queue;

import com.thanhdatpb.listingguard.api.workspace.audit.AuditTriggers;
import com.thanhdatpb.listingguard.api.workspace.profile.LevelChangeListener;
import com.thanhdatpb.listingguard.api.workspace.profile.RuleEntry;
import jakarta.annotation.PreDestroy;
import java.time.Clock;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Asks the audit to look for changed contexts at once instead of at its next round (ADR-073 §9): after a watchlist or a rule level changes in the Console, the
 * queue can say right away which listings are being audited again. It runs {@link AuditTriggers#checkDrift}, which the audit runs anyway every few seconds and
 * which queues nothing twice, on a thread of its own, once the change is committed. It also keeps, for a change of level, the count of "false positive" verdicts
 * the rule had (ADR-073 §8).
 */
@Component
@QueueEnabled
public class QueueRescan implements LevelChangeListener {

    private static final Logger log = LoggerFactory.getLogger(QueueRescan.class);

    private final AuditTriggers triggers;
    private final QueueStore store;
    private final org.springframework.beans.factory.ObjectProvider<com.thanhdatpb.listingguard.api.workspace.profile.RuleProfileProperties> profileProperties;
    private final Clock clock;
    private final ExecutorService executor = Executors.newSingleThreadExecutor(task -> {
        Thread thread = new Thread(task, "queue-rescan");
        thread.setDaemon(true);
        return thread;
    });
    private final AtomicBoolean waiting = new AtomicBoolean();

    public QueueRescan(AuditTriggers triggers, QueueStore store,
                       org.springframework.beans.factory.ObjectProvider<com.thanhdatpb.listingguard.api.workspace.profile.RuleProfileProperties> profileProperties,
                       Clock clock) {
        this.triggers = triggers;
        this.store = store;
        this.profileProperties = profileProperties;
        this.clock = clock;
    }

    @Override
    public void levelChanged(UUID clientId, UUID projectId, RuleEntry entry, int profileVersion) {
        var properties = profileProperties.getIfAvailable();
        int days = properties == null ? 90 : properties.feedbackDays();
        long[] counts = store.verdictCounts(clientId, projectId, entry.pack(), entry.marketplace(), entry.ruleId(), clock.instant().minus(Duration.ofDays(days)));
        store.keepFalsePositives(clientId, projectId, entry.key(), profileVersion, counts[1]);
        request();
    }

    /** Looks for changed contexts soon, after the current transaction commits when there is one. Requests that wait are one request. */
    public void request() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    submit();
                }
            });
            return;
        }
        submit();
    }

    private void submit() {
        if (!waiting.compareAndSet(false, true)) {
            return;
        }
        executor.execute(() -> {
            waiting.set(false);
            try {
                triggers.checkDrift();
            } catch (RuntimeException e) {
                // the audit looks again at its next round
                log.warn("The audit was not asked to look for changes at once ({})", e.getClass().getSimpleName());
            }
        });
    }

    @PreDestroy
    void stop() {
        executor.shutdownNow();
    }
}
