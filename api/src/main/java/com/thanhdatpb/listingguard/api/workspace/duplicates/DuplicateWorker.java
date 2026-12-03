package com.thanhdatpb.listingguard.api.workspace.duplicates;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;

/**
 * The thread that makes the vectors of the listings (ADR-082 §3.2): one daemon thread that takes a batch of listings whose text changed, embeds it through the
 * AI sidecar and waits {@code poll-interval} when nothing is left or when the sidecar does not answer. A save never waits for it. It starts with the
 * application unless {@code auto-start} is off, and stops with it.
 */
public class DuplicateWorker implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(DuplicateWorker.class);

    private final DuplicateIndex index;
    private final DuplicateProperties properties;
    private volatile ExecutorService executor;
    private volatile boolean running;

    public DuplicateWorker(DuplicateIndex index, DuplicateProperties properties) {
        this.index = index;
        this.properties = properties;
    }

    @Override
    public void start() {
        if (running) {
            return;
        }
        running = true;
        if (!properties.autoStart()) {
            return;
        }
        executor = Executors.newSingleThreadExecutor(task -> {
            Thread thread = new Thread(task, "workspace-duplicates");
            thread.setDaemon(true);
            return thread;
        });
        executor.execute(this::work);
        log.info("Listing vectors: the job started, poll {}", properties.pollInterval());
    }

    private void work() {
        while (running) {
            try {
                if (index.work() == 0) {
                    Thread.sleep(properties.pollInterval().toMillis());
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            } catch (RuntimeException e) {
                // the class only: the message of a database error can hold a value
                log.warn("Listing vectors: {}", e.getClass().getSimpleName());
                try {
                    Thread.sleep(properties.pollInterval().toMillis());
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    return;
                }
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
