package com.thanhdatpb.listingguard.api.workspace.assets;

import com.thanhdatpb.listingguard.api.trademark.TrademarkCatalogLock;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;

/**
 * The thread that reads the text on pictures nobody has read (ADR-104), one at a time, oldest first. It waits {@code poll-interval} when nothing is left
 * or the sidecar does not answer. An upload never waits for it. It starts with the application unless {@code auto-start} is off.
 */
public class ImageTextWorker implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(ImageTextWorker.class);

    private final ImageTextReader reader;
    private final TrademarkCatalogLock catalogLock;
    private final ImageTextProperties properties;
    private volatile ExecutorService executor;
    private volatile boolean running;

    public ImageTextWorker(ImageTextReader reader, ImageTextProperties properties, TrademarkCatalogLock catalogLock) {
        this.reader = reader;
        this.catalogLock = catalogLock;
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
            Thread thread = new Thread(task, "workspace-image-text");
            thread.setDaemon(true);
            return thread;
        });
        executor.execute(this::work);
        log.info("Image text: the job started, poll {}", properties.pollInterval());
    }

    private void work() {
        while (running) {
            boolean worked = false;
            try {
                worked = catalogLock.background(TrademarkCatalogLock.Job.OCR, reader::readNext);
            } catch (RuntimeException e) {
                // the class only: the message of an error can hold a value
                log.warn("Image text: {}", e.getClass().getSimpleName());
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
