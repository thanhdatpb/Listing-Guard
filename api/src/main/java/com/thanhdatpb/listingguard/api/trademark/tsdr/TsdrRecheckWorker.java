package com.thanhdatpb.listingguard.api.trademark.tsdr;

import com.thanhdatpb.listingguard.api.trademark.tsdr.TsdrRecheckStore.Request;
import com.thanhdatpb.listingguard.api.trademark.tsdr.TsdrRecheckStore.Status;
import com.thanhdatpb.listingguard.api.trademark.tsdr.TsdrStatusStore.CallResult;
import com.thanhdatpb.listingguard.api.trademark.tsdr.TsdrStatusStore.Row;
import com.thanhdatpb.listingguard.api.trademark.tsdr.TsdrStatusStore.RunStatus;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The thread that asks the USPTO what people requested on a finding (ADR-113), oldest request first.
 *
 * <ul>
 *   <li>It works only while it holds the lock of the {@code tsdr-status} job, for at most {@code batch-size} requests; while the job runs, it waits. So the two
 *       never ask at the same time, and the first call of either keeps {@code min-interval} from the last call of the other.</li>
 *   <li>No call is made inside a database transaction: a request is taken, the USPTO is asked, and then the answer and the end of the request are stored
 *       together. A request whose worker is gone is taken again when its lease ends, up to {@code max-attempts} times.</li>
 *   <li>An answer goes through {@link TsdrStatusStore}, under a LIVE run marked as requested. A call that fails is stored too and ends the batch, so a TSDR
 *       that does not answer never keeps the lock long. "Not found" is an answer only when the same batch proved the key ({@link TsdrCalls}).</li>
 *   <li>Only the serial number leaves the server. The log holds serial numbers and results, never a key, a person or a client.</li>
 * </ul>
 */
public class TsdrRecheckWorker implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(TsdrRecheckWorker.class);
    /** How long who asked for what is kept. */
    private static final Duration KEPT = Duration.ofDays(30);

    private final TsdrProperties.Recheck settings;
    private final TsdrRecheck recheck;
    private final TsdrRecheckStore requests;
    private final TsdrStatusStore store;
    private final TsdrStatusLock lock;
    private final TsdrClient client;
    private final TsdrAnswers answers;
    private final TransactionTemplate transactions;
    private final Clock clock;
    /** Only the thread that calls {@link #runOnce()} reads and sets it. */
    private Instant nextForgetting = Instant.MIN;
    private volatile ExecutorService executor;
    private volatile boolean running;

    TsdrRecheckWorker(TsdrProperties.Recheck settings, TsdrRecheck recheck, TsdrRecheckStore requests, TsdrStatusStore store, TsdrStatusLock lock,
                      TsdrClient client, TsdrAnswers answers, TransactionTemplate transactions, Clock clock) {
        this.settings = settings;
        this.recheck = recheck;
        this.requests = requests;
        this.store = store;
        this.lock = lock;
        this.client = client;
        this.answers = answers;
        this.transactions = transactions;
        this.clock = clock;
    }

    /** Answers up to {@code batch-size} requests; false when there was nothing to do, or the job holds the lock. */
    public boolean runOnce() {
        Instant now = clock.instant();
        if (!now.isBefore(nextForgetting)) {
            requests.prune(now.minus(KEPT));
            nextForgetting = now.plus(Duration.ofDays(1));
        }
        if (recheck.paused() || !requests.waiting(now)) {
            return false;
        }
        Optional<TsdrStatusLock.Held> held = lock.tryAcquire();
        if (held.isEmpty()) {
            return false;
        }
        try (var ignored = held.get()) {
            store.lastCallAt().ifPresent(client::lastCalledAt);
            return new Batch().answer();
        }
    }

    /** One hold of the lock. The run is written with the first call: a batch that asks nothing leaves none. */
    private final class Batch {
        private final TsdrCalls calls = new TsdrCalls(client, answers);
        private Long runId;
        private int asked;
        private int failed;
        /** How the batch ended early, and why; null while the USPTO takes calls. */
        private RunStatus stopped;
        private String stopReason;

        private boolean answer() {
            int taken = 0;
            try {
                while (taken + calls.probes() < settings.batchSize() && failed == 0) {
                    Instant now = clock.instant();
                    Optional<Request> request = requests.claim(now, now.plus(settings.lease()));
                    if (request.isEmpty() || !answer(request.get(), now)) {
                        break;
                    }
                    taken++;
                }
            } catch (RuntimeException e) {
                finish(RunStatus.FAILED, "Failed: " + e.getClass().getSimpleName());
                throw e;
            }
            finish(stopped != null ? stopped : failed > 0 ? RunStatus.INCOMPLETE : RunStatus.DONE, "On-demand check: " + asked + " asked, " + failed
                    + " failed." + (stopReason == null ? "" : " Stopped: " + stopReason));
            return taken > 0;
        }

        /** False when the application stops: the request stays taken, and is taken again when its lease ends. */
        private boolean answer(Request request, Instant now) {
            if (request.attempts() > settings.maxAttempts()) {
                requests.finish(request.id(), Status.FAILED, now);
                log.warn("tsdr-recheck: uspto:{} given up after {} attempts", request.serial(), settings.maxAttempts());
                return true;
            }
            if (store.answeredSince(request.serial(), now.minus(settings.freshFor()))) {
                requests.finish(request.id(), Status.DONE, now);
                return true;
            }
            TsdrCalls.Answer answer = calls.ask(request.serial());
            if (Thread.currentThread().isInterrupted()) {
                return false;
            }
            record(request, answer.row());
            if (answer.endsRun()) {
                stopped = answer.refused() ? RunStatus.REFUSED : RunStatus.STOPPED;
                stopReason = answer.row().error();
                recheck.pause(answer.retryAfter());
                int closed = requests.closeWaiting(clock.instant());
                log.warn("tsdr-recheck: the TSDR takes no more calls for now; {} waiting request(s) closed", closed);
            }
            return true;
        }

        private void record(Request request, Row row) {
            if (runId == null) {
                runId = store.startRequestedRun(clock.instant());
            }
            boolean answered = row.result() == CallResult.OK || row.result() == CallResult.NOT_FOUND;
            transactions.executeWithoutResult(tx -> {
                store.insert(runId, row);
                requests.finish(request.id(), answered ? Status.DONE : Status.FAILED, clock.instant());
            });
            asked++;
            if (!answered) {
                failed++;
                log.warn("tsdr-recheck: uspto:{} {} ({})", request.serial(), row.result(), row.error());
            }
        }

        private void finish(RunStatus status, String message) {
            if (runId != null) {
                store.finishRun(runId, status, asked, asked, failed, message, clock.instant());
            }
        }
    }

    @Override
    public void start() {
        if (running) {
            return;
        }
        running = true;
        if (!settings.autoStart()) {
            return;
        }
        executor = Executors.newSingleThreadExecutor(task -> {
            Thread thread = new Thread(task, "tsdr-recheck");
            thread.setDaemon(true);
            return thread;
        });
        executor.execute(this::work);
        log.info("On-demand USPTO check: the worker started, poll {}, at most {} request(s) an hour for each person", settings.pollInterval(),
                settings.hourlyLimit());
    }

    private void work() {
        while (running) {
            try {
                runOnce();
            } catch (RuntimeException e) {
                // the class only: the message of an error can hold a value
                log.warn("On-demand USPTO check: {}", e.getClass().getSimpleName());
            }
            try {
                // also after a full batch: the job may be waiting for the lock
                Thread.sleep(settings.pollInterval().toMillis());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    @Override
    public void stop() {
        running = false;
        ExecutorService pool = executor;
        if (pool != null) {
            pool.shutdownNow();
            try {
                pool.awaitTermination(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    @Override
    public boolean isRunning() {
        return running;
    }
}
