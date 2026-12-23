package com.thanhdatpb.listingguard.api.workspace.takedown;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;

/**
 * The thread that makes the pictures nobody has hashed comparable (ADR-119): the pictures of what was taken down first, then all others, newest first, one at a
 * time. It waits {@code poll-interval} when nothing is left. An upload never waits for it.
 */
public class PictureHashWorker implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(PictureHashWorker.class);

    private final TakenDownDesigns designs;
    private final TakedownProperties properties;
    private volatile ExecutorService executor;
    private volatile boolean running;

    PictureHashWorker(TakenDownDesigns designs, TakedownProperties properties) {
        this.designs = designs;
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
            Thread thread = new Thread(task, "workspace-picture-hash");
            thread.setDaemon(true);
            return thread;
        });
        executor.execute(this::work);
        log.info("Picture hashes: the job started, poll {}", properties.pollInterval());
    }

    private void work() {
        while (running) {
            boolean worked = false;
            try {
                // what was taken down goes before the pictures: there can be thousands of those
                worked = designs.tellNext() || designs.hashNext();
            } catch (RuntimeException e) {
                // the class only: the message of an error can hold a value
                log.warn("Picture hashes: {}", e.getClass().getSimpleName());
            }
            if (!worked) {
                try {
                    Thread.sleep(properties.pollInterval().toMillis());
                } catch (InterruptedException e) {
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
