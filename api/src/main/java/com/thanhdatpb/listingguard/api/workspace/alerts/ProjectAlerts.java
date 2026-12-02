package com.thanhdatpb.listingguard.api.workspace.alerts;

import java.time.Clock;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * What the rest of the workspace calls of the alerts by project (ADR-077): after a run of the background audit, after a save, when somebody says "seen",
 * every morning and once at the start. While this bean exists the e-mails of ADR-061 after each run and each save are not sent.
 */
@Component
@ProjectAlertsEnabled
@EnableScheduling
public class ProjectAlerts {

    private static final Logger log = LoggerFactory.getLogger(ProjectAlerts.class);

    private final AlertRecorder recorder;
    private final AlertDispatcher dispatcher;
    private final AlertStore store;
    private final Clock clock;

    public ProjectAlerts(AlertRecorder recorder, AlertDispatcher dispatcher, AlertStore store, Clock clock) {
        this.recorder = recorder;
        this.dispatcher = dispatcher;
        this.store = store;
        this.clock = clock;
    }

    /** A run of the audit ended: the alerts of the account follow its results, then what is urgent is sent. */
    public void afterRun(UUID clientId, UUID accountId) {
        recorder.sync(clientId, accountId, null);
        dispatcher.sendNow(clientId);
    }

    /** One listing was saved and audited. Nothing is sent: whoever saved it sees the result on the page (ADR-077 §3). */
    public void afterSave(UUID clientId, UUID listingId) {
        recorder.sync(clientId, null, List.of(listingId));
    }

    /** Somebody said they saw the new risks of a listing: its new alerts are being worked on. */
    public void seen(UUID clientId, UUID listingId) {
        store.seen(clientId, listingId, clock.instant());
    }

    /** The daily summary, at {@code digest-cron} in the zone of the console. Also catches up on what no run told: a deleted listing, a crash. */
    @Scheduled(cron = "${listing-guard.workspace.alerts.digest-cron:0 0 8 * * *}", zone = "${listing-guard.console.time-zone:UTC}")
    public int morning() {
        int sent = 0;
        for (UUID clientId : store.clientsToSweep()) {
            try {
                recorder.sync(clientId, null, null);
                sent += dispatcher.sendSummary(clientId);
            } catch (RuntimeException e) {
                log.warn("The daily alert summary of client {} failed ({})", clientId, e.getClass().getSimpleName());
            }
        }
        return sent;
    }

    /** At the start the open alerts are built from the new risks that are stored, so turning the mode on loses nothing (ADR-077 §9). */
    @EventListener(ApplicationReadyEvent.class)
    public void rebuild() {
        for (UUID clientId : store.clientsToSweep()) {
            try {
                recorder.sync(clientId, null, null);
            } catch (RuntimeException e) {
                log.warn("The alerts of client {} could not be rebuilt ({})", clientId, e.getClass().getSimpleName());
            }
        }
    }
}
