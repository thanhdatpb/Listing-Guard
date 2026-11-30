package com.thanhdatpb.listingguard.api.workspace.bulk;

import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.WorkspaceException;
import com.thanhdatpb.listingguard.api.workspace.bulk.BulkModels.Plan;
import com.thanhdatpb.listingguard.api.workspace.bulk.BulkModels.Request;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueEnabled;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueProperties;
import jakarta.annotation.PreDestroy;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;

/**
 * The previews of the bulk fixes (ADR-073 §5), made off the request so a page never waits on thousands of tests: one preview of a person at a time (their own
 * limit instead of the limit of the test button), kept in memory for {@code preview-keep} for that person only, and the latest one of each person. A person with
 * a preview that runs may cancel it. What is kept holds listing text, so it never leaves this process and is never logged; with more than one server each keeps
 * its own, and the person asks again where the page says the preview is gone.
 */
@Component
@QueueEnabled
public class PreviewJobs {

    private static final Logger log = LoggerFactory.getLogger(PreviewJobs.class);

    public enum State {
        RUNNING, DONE, FAILED
    }

    /** One preview: who asked, what, how far it is, and the plan once it is made, with the rows the person has taken out. */
    public static final class Job {
        private final UUID token = UUID.randomUUID();
        private final UUID clientId;
        private final UUID accountId;
        private final Request request;
        private final Instant createdAt;
        private final Set<UUID> excluded = ConcurrentHashMap.newKeySet();
        private volatile State state = State.RUNNING;
        private volatile int done;
        private volatile int total;
        private volatile Plan plan;
        private volatile String error;
        private volatile Future<?> future;
        private volatile UUID appliedRun;

        private Job(Actor actor, Request request, Instant now) {
            this.clientId = actor.clientId();
            this.accountId = actor.accountId();
            this.request = request;
            this.createdAt = now;
            this.total = request.targets().size();
        }

        public UUID token() {
            return token;
        }

        public Request request() {
            return request;
        }

        public State state() {
            return state;
        }

        public int done() {
            return done;
        }

        public int total() {
            return total;
        }

        public Plan plan() {
            return plan;
        }

        public String error() {
            return error;
        }

        public Set<UUID> excluded() {
            return excluded;
        }

        /** The run this preview became, once it was applied: it cannot be applied twice. */
        public UUID appliedRun() {
            return appliedRun;
        }

        /** Takes the preview for one application; false when it was already taken. */
        public synchronized boolean claim(UUID run) {
            if (appliedRun != null) {
                return false;
            }
            appliedRun = run;
            return true;
        }

        /** The application did not happen: the preview may be applied again. */
        public synchronized void release() {
            appliedRun = null;
        }
    }

    /** The person has a preview that runs. */
    public static final class Busy extends RuntimeException {

        private final transient UUID token;

        public Busy(UUID token) {
            super("bulk.busy", null, false, false);
            this.token = token;
        }

        public UUID token() {
            return token;
        }
    }

    /** The scope of a job's thread, so what is read once for a request (the grants of the person) is read once for the job. */
    private static final class JobScope implements RequestAttributes {
        private final Map<String, Object> values = new HashMap<>();

        @Override
        public Object getAttribute(String name, int scope) {
            return values.get(name);
        }

        @Override
        public void setAttribute(String name, Object value, int scope) {
            values.put(name, value);
        }

        @Override
        public void removeAttribute(String name, int scope) {
            values.remove(name);
        }

        @Override
        public String[] getAttributeNames(int scope) {
            return values.keySet().toArray(String[]::new);
        }

        @Override
        public void registerDestructionCallback(String name, Runnable callback, int scope) {
        }

        @Override
        public Object resolveReference(String key) {
            return null;
        }

        @Override
        public String getSessionId() {
            return "bulk-preview";
        }

        @Override
        public Object getSessionMutex() {
            return this;
        }
    }

    private final BulkPlanner planner;
    private final QueueProperties properties;
    private final Clock clock;
    private final Map<UUID, Job> byAccount = new ConcurrentHashMap<>();
    private final ThreadPoolExecutor executor;

    public PreviewJobs(BulkPlanner planner, QueueProperties properties, Clock clock) {
        this.planner = planner;
        this.properties = properties;
        this.clock = clock;
        this.executor = new ThreadPoolExecutor(2, 2, 60, TimeUnit.SECONDS, new ArrayBlockingQueue<>(8), task -> {
            Thread thread = new Thread(task, "bulk-preview");
            thread.setDaemon(true);
            return thread;
        });
        executor.allowCoreThreadTimeOut(true);
    }

    /**
     * Starts a preview of the person, and waits for it up to {@code preview-wait} so a small one comes back made.
     *
     * @throws Busy              the person has a preview that runs
     * @throws WorkspaceException the request says too little, or too many previews run ({@code bulk.crowded})
     */
    public Job start(Actor actor, Request request) {
        BulkPlanner.validate(request);
        if (request.targets().size() > properties.previewMaxListings()) {
            throw new WorkspaceException("bulk.too_many");
        }
        Job job = new Job(actor, request, clock.instant());
        forgetOld();
        Job[] busy = new Job[1];
        byAccount.compute(actor.accountId(), (id, previous) -> {
            if (previous != null && previous.state == State.RUNNING) {
                busy[0] = previous;
                return previous;
            }
            return job;
        });
        if (busy[0] != null) {
            throw new Busy(busy[0].token);
        }
        try {
            job.future = executor.submit(() -> run(actor, job));
        } catch (RejectedExecutionException e) {
            byAccount.remove(actor.accountId(), job);
            throw new WorkspaceException("bulk.crowded");
        }
        await(job, properties.previewWait());
        return job;
    }

    private void run(Actor actor, Job job) {
        RequestContextHolder.setRequestAttributes(new JobScope());
        try {
            job.plan = planner.plan(actor, job.request, (done, total) -> {
                if (Thread.currentThread().isInterrupted()) {
                    // cancelled: stop between two batches
                    throw new WorkspaceException("bulk.cancelled");
                }
                job.done = done;
                job.total = total;
            });
            job.state = State.DONE;
        } catch (WorkspaceException e) {
            job.error = e.code();
            job.state = State.FAILED;
        } catch (RuntimeException e) {
            // the preview holds listing text: only the kind of failure is logged
            log.warn("A bulk preview of account {} failed ({})", actor.accountId(), e.getClass().getSimpleName());
            job.error = "bulk.failed";
            job.state = State.FAILED;
        } finally {
            RequestContextHolder.resetRequestAttributes();
        }
    }

    /** Waits for a job up to {@code limit}; the job may still run afterwards. */
    public void await(Job job, Duration limit) {
        Future<?> future = job.future;
        if (future == null || limit.isZero()) {
            return;
        }
        try {
            future.get(limit.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            // the page shows the progress
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException e) {
            log.warn("A bulk preview failed ({})", e.getCause() == null ? "" : e.getCause().getClass().getSimpleName());
        }
    }

    /** The person's preview with this token; empty for another person's, or one that is gone. */
    public Optional<Job> find(Actor actor, UUID token) {
        forgetOld();
        Job job = byAccount.get(actor.accountId());
        return Optional.ofNullable(job != null && job.token.equals(token) && job.clientId.equals(actor.clientId()) && job.accountId.equals(actor.accountId())
                ? job : null);
    }

    /** Stops the person's preview, running or made. */
    public void cancel(Actor actor, UUID token) {
        find(actor, token).ifPresent(job -> {
            Future<?> future = job.future;
            if (future != null) {
                future.cancel(true);
            }
            byAccount.remove(actor.accountId(), job);
        });
    }

    private void forgetOld() {
        Instant oldest = clock.instant().minus(properties.previewKeep());
        byAccount.values().removeIf(job -> job.state != State.RUNNING && job.createdAt.isBefore(oldest));
    }

    @PreDestroy
    void stop() {
        executor.shutdownNow();
    }
}
