package com.thanhdatpb.listingguard.api.workspace.look;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;

/**
 * The thread that looks at the pictures nobody has looked at (ADR-112), one at a time, oldest first. It waits {@code poll-interval} when nothing is left or the
 * sidecar does not answer. An upload never waits for it.
 */
public class PictureLookWorker implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(PictureLookWorker.class);

    private final PictureLooks looks;
    private final PictureLookProperties properties;
    private volatile ExecutorService executor;
    private volatile boolean running;

    PictureLookWorker(PictureLooks looks, PictureLookProperties properties) {
        this.looks = looks;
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
            Thread thread = new Thread(task, "workspace-picture-look");
            thread.setDaemon(true);
            return thread;
        });
        executor.execute(this::work);
        log.info("Picture objects: the job started, poll {}", properties.pollInterval());
    }

    private void work() {
        while (running) {
            boolean worked = false;
            try {
                worked = looks.lookNext();
            } catch (RuntimeException e) {
                // the class only: the message of an error can hold a value
                log.warn("Picture objects: {}", e.getClass().getSimpleName());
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
