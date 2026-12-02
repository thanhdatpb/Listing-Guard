package com.thanhdatpb.listingguard.api.workspace.alerts;

import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.alerts.AlertModels.Alert;
import com.thanhdatpb.listingguard.api.workspace.alerts.AlertModels.Dismissal;
import com.thanhdatpb.listingguard.api.workspace.alerts.AlertModels.Status;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectAccess;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.ProjectRole;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * "False positive" (ADR-077 §6). Anybody who sees an alert may ask; the alert stays, shown and sent, until a lead of its project or the owner answers.
 * Confirmed, the alert becomes a false positive and the set (mark, words of the listing, project) is not told again unless its level rises; refused,
 * the alert stays as it was. A seller is no lead, so nobody answers a request of their own unless they run the project.
 */
@Service
@ProjectAlertsEnabled
public class AlertActions {

    static final String NOTE_SET = "false_positive_set";
    private static final int MAX_REASON = 500;

    private static final Logger log = LoggerFactory.getLogger(AlertActions.class);

    /** A refusal: {@code not-found}, {@code forbidden}, {@code closed}, {@code reason}, {@code waiting} or {@code no-request}. */
    public static class AlertException extends RuntimeException {

        private final String code;

        public AlertException(String code) {
            super(code);
            this.code = code;
        }

        public String code() {
            return code;
        }
    }

    private final AlertStore store;
    private final ProjectAccess projects;
    private final TransactionTemplate transactions;
    private final Clock clock;

    public AlertActions(AlertStore store, ProjectAccess projects, TransactionTemplate transactions, Clock clock) {
        this.store = store;
        this.projects = projects;
        this.transactions = transactions;
        this.clock = clock;
    }

    /** Asks that the alert be called a false positive. An alert of a project the person may not see is not found. */
    public Dismissal ask(Actor actor, UUID alertId, String reason) {
        String text = reason == null ? "" : reason.strip();
        if (text.isEmpty() || text.length() > MAX_REASON) {
            throw new AlertException("reason");
        }
        return transactions.execute(status -> {
            Alert alert = open(actor, alertId);
            Dismissal request = new Dismissal(UUID.randomUUID(), actor.clientId(), alert.projectId(), alert.id(), alert.markNorm(), alert.phraseNorm(),
                    alert.level(), text, actor.accountId(), clock.instant(), null, null, null, null);
            if (!store.askDismissal(request)) {
                throw new AlertException("waiting");
            }
            log.info("False positive asked for alert {} by account {}", alert.id(), actor.accountId());
            return request;
        });
    }

    /** A lead of the project or the owner says yes: this alert and the open ones of the same set are false positives. */
    public void confirm(Actor actor, UUID alertId) {
        transactions.executeWithoutResult(status -> {
            Alert alert = open(actor, alertId);
            Dismissal request = decidable(actor, alert);
            Instant now = clock.instant();
            if (!store.answerDismissal(actor.clientId(), request.id(), true, actor.accountId(), now)) {
                throw new AlertException("no-request");
            }
            List<Alert> closed = new ArrayList<>();
            closed.add(alert.closed(Status.FALSE_POSITIVE, now, actor.accountId(), null));
            store.openOfSet(actor.clientId(), alert.projectId(), alert.markNorm(), alert.phraseNorm()).stream()
                    .filter(other -> !other.id().equals(alert.id()) && other.level().weight() <= alert.level().weight())
                    .forEach(other -> closed.add(other.closed(Status.FALSE_POSITIVE, now, actor.accountId(), NOTE_SET)));
            store.update(closed);
            log.info("False positive of alert {} confirmed by account {}: {} alerts closed", alert.id(), actor.accountId(), closed.size());
        });
    }

    /** A lead of the project or the owner says no: the request is closed and the alert stays. */
    public void reject(Actor actor, UUID alertId) {
        transactions.executeWithoutResult(status -> {
            Alert alert = open(actor, alertId);
            Dismissal request = decidable(actor, alert);
            if (!store.answerDismissal(actor.clientId(), request.id(), false, actor.accountId(), clock.instant())) {
                throw new AlertException("no-request");
            }
            log.info("False positive of alert {} refused by account {}", alert.id(), actor.accountId());
        });
    }

    /** Whether the person answers requests of this project: its lead, or the owner (who leads every project). An ADMIN outside it does not. */
    public boolean decides(Actor actor, UUID projectId) {
        return projects.roleIn(actor, projectId).filter(role -> role == ProjectRole.LEAD).isPresent();
    }

    private Alert open(Actor actor, UUID alertId) {
        store.lock(actor.clientId());
        Alert alert = store.alert(actor.clientId(), alertId).filter(a -> projects.canView(actor, a.projectId()))
                .orElseThrow(() -> new AlertException("not-found"));
        if (!alert.status().open()) {
            throw new AlertException("closed");
        }
        return alert;
    }

    private Dismissal decidable(Actor actor, Alert alert) {
        if (!decides(actor, alert.projectId())) {
            throw new AlertException("forbidden");
        }
        return store.waitingDismissal(actor.clientId(), alert.id()).orElseThrow(() -> new AlertException("no-request"));
    }
}
