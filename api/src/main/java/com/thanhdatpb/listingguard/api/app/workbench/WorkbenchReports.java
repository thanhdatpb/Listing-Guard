package com.thanhdatpb.listingguard.api.app.workbench;

import com.thanhdatpb.listingguard.api.app.Coded;
import com.thanhdatpb.listingguard.api.app.workbench.AuditPanelView.Report;
import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
import com.thanhdatpb.listingguard.api.console.ConsoleUser;
import com.thanhdatpb.listingguard.api.console.workspace.FindingsPanel;
import com.thanhdatpb.listingguard.api.feedback.FeedbackTarget;
import com.thanhdatpb.listingguard.api.feedback.FeedbackVerdict;
import com.thanhdatpb.listingguard.api.feedback.FindingFeedbackService;
import com.thanhdatpb.listingguard.api.workspace.ListingStatusService;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.api.workspace.alerts.AlertActions;
import com.thanhdatpb.listingguard.api.workspace.alerts.AlertModels.Alert;
import com.thanhdatpb.listingguard.api.workspace.alerts.AlertModels.Dismissal;
import com.thanhdatpb.listingguard.api.workspace.alerts.AlertModels.Status;
import com.thanhdatpb.listingguard.api.workspace.alerts.AlertRecorder;
import com.thanhdatpb.listingguard.api.workspace.alerts.AlertStore;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditModels.StoredFinding;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditStore;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditTypes.Level;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditTypes.Source;
import com.thanhdatpb.listingguard.api.workspace.page.WorkspaceFindingFeedback;
import com.thanhdatpb.listingguard.api.workspace.workbench.WorkbenchEnabled;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/**
 * "False positive" in the Workbench (ADR-081 §2.8), only on a stored finding of the text the listing has now. A report is always the reader's verdict on the
 * finding (ADR-068 §5). Where an open alert speaks of the same mark (the alerts by project, ADR-077 §6), it is also a request that a lead of the project or the
 * owner answers, and then it needs a reason; the alert stays until it is answered. Who asked does not answer. Anybody who sees the listing may report: a
 * listing they do not see is a 404. Nothing of the listing or of a reason is logged here.
 */
@Service
@WorkbenchEnabled
public class WorkbenchReports {

    /** The longest reason: what the verdict keeps; the request of an alert keeps more. */
    public static final int MAX_REASON = FindingFeedbackService.MAX_NOTE_CHARS;

    /** Why nothing was written. */
    public enum Why {
        /** An alert asks for a reason, or the reason is too long. */
        REASON,
        /** The listing or its result is not the one the page showed. */
        STALE,
        /** There is no request waiting any more. */
        CLOSED
    }

    public static final class Refused extends RuntimeException {

        private final Why why;

        Refused(Why why) {
            super("The false positive was refused: " + why);
            this.why = why;
        }

        public Why why() {
            return why;
        }
    }

    /** What a report or an answer did, and the controls of the findings that speak of the same alert, as they are now. */
    public record Outcome(Coded done, List<Report> controls) {
    }

    private record Subject(Actor actor, Listing listing, SellerAccount account) {
    }

    /** The alerts of one listing by subject, and the requests of the open ones that wait. */
    private record Alerts(Map<String, Alert> bySubject, Map<UUID, Dismissal> waiting) {

        static final Alerts NONE = new Alerts(Map.of(), Map.of());
    }

    private final WorkspaceAccess access;
    private final ListingStatusService statuses;
    private final ObjectProvider<AuditStore> audits;
    private final ObjectProvider<WorkspaceFindingFeedback> feedback;
    private final ObjectProvider<AlertActions> actions;
    private final ObjectProvider<AlertStore> alertStore;
    private final ObjectProvider<AlertRecorder> recorder;
    private final ConsoleMessages messages;

    public WorkbenchReports(WorkspaceAccess access, ListingStatusService statuses, ObjectProvider<AuditStore> audits,
                            ObjectProvider<WorkspaceFindingFeedback> feedback, ObjectProvider<AlertActions> actions, ObjectProvider<AlertStore> alertStore,
                            ObjectProvider<AlertRecorder> recorder, ConsoleMessages messages) {
        this.access = access;
        this.statuses = statuses;
        this.audits = audits;
        this.feedback = feedback;
        this.actions = actions;
        this.alertStore = alertStore;
        this.recorder = recorder;
        this.messages = messages;
    }

    /**
     * The controls of the findings of a stored result, by the key of their address; none for a draft or a result of text that has changed. With the alerts on it
     * reads the alerts of the listing and the requests that wait: at most two statements.
     */
    Map<String, Report> of(Actor actor, UUID listingId, FindingsPanel panel, String inputHash, List<StoredFinding> found,
                           Map<String, FindingFeedbackService.Mine> verdicts) {
        if (panel == null || panel.draft() || panel.stale() || inputHash == null || feedback.getIfAvailable() == null) {
            return Map.of();
        }
        List<StoredFinding> addressable = found.stream().filter(f -> FeedbackTarget.WORKSPACE_PACKS.contains(f.pack())).toList();
        Alerts alerts = alertsOf(actor.clientId(), listingId, addressable);
        Map<String, Report> controls = new LinkedHashMap<>();
        for (StoredFinding finding : addressable) {
            FeedbackTarget target = FeedbackTarget.workspace(finding.pack(), listingId, finding.position(), inputHash);
            controls.put(target.key(), control(actor, target, alertOf(alerts, finding), alerts, verdicts));
        }
        return controls;
    }

    /**
     * Reports the stored finding at {@code position} of {@code pack}, of the audit of the content {@code audit} names.
     *
     * @throws Refused {@link Why#STALE} when that is not the content of the listing now, {@link Why#REASON} when a reason is needed or too long
     */
    public Outcome report(ConsoleUser user, UUID listingId, String pack, int position, String audit, String reason) {
        Subject s = subject(user, listingId);
        WorkspaceFindingFeedback verdicts = feedback.getIfAvailable();
        if (verdicts == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        AuditStore.AuditAndFindings read = read(s);
        if (read == null || !read.audit().inputHash().equals(audit) || !audit.equals(statuses.inputHash(s.actor().clientId(), s.listing()))) {
            throw new Refused(Why.STALE);
        }
        StoredFinding finding = read.findings().stream()
                .filter(f -> f.position() == position && f.pack().equals(pack) && FeedbackTarget.WORKSPACE_PACKS.contains(f.pack()))
                .findFirst().orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        Alerts alerts = alertsOf(s.actor().clientId(), listingId, List.of(finding));
        Alert alert = alertOf(alerts, finding);
        boolean asks = alert != null && alert.status().open() && !alerts.waiting().containsKey(alert.id());
        String text = reason == null ? "" : reason.strip();
        if (text.length() > MAX_REASON || (asks && text.isEmpty())) {
            throw new Refused(Why.REASON);
        }
        verdicts.recordRead(s.actor(), s.listing(), s.account(), read.audit(), finding, FeedbackVerdict.FALSE_POSITIVE, text);
        boolean asked = false;
        if (asks) {
            try {
                Dismissal request = actions.getObject().ask(s.actor(), alert.id(), text);
                Map<UUID, Dismissal> waiting = new HashMap<>(alerts.waiting());
                waiting.put(alert.id(), request);
                alerts = new Alerts(alerts.bySubject(), waiting);
                asked = true;
            } catch (AlertActions.AlertException e) {
                // somebody asked, or the alert ended, since it was read: the verdict is kept and the controls say what is there now
                if (!"waiting".equals(e.code()) && !"closed".equals(e.code())) {
                    throw new ResponseStatusException(HttpStatus.NOT_FOUND);
                }
                alerts = alertsOf(s.actor().clientId(), listingId, List.of(finding));
            }
        }
        return new Outcome(done(asked ? "asked" : "sent"), controls(s, read, finding, alertOf(alerts, finding), alerts, FeedbackVerdict.FALSE_POSITIVE));
    }

    /**
     * A lead of the project or the owner answers the request that waits on an alert of this listing.
     *
     * @throws Refused {@link Why#CLOSED} when no request waits any more
     */
    public Outcome decide(ConsoleUser user, UUID listingId, UUID alertId, boolean confirm) {
        Subject s = subject(user, listingId);
        AlertActions answers = actions.getIfAvailable();
        if (answers == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        Alerts before = alertsOf(s.actor().clientId(), listingId);
        if (before.bySubject().values().stream().noneMatch(a -> a.id().equals(alertId))) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        Dismissal request = before.waiting().get(alertId);
        if (request == null) {
            throw new Refused(Why.CLOSED);
        }
        if (request.requestedBy().equals(s.actor().accountId())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        try {
            if (confirm) {
                answers.confirm(s.actor(), alertId);
            } else {
                answers.reject(s.actor(), alertId);
            }
        } catch (AlertActions.AlertException e) {
            switch (e.code()) {
                case "forbidden" -> throw new ResponseStatusException(HttpStatus.FORBIDDEN);
                case "not-found" -> throw new ResponseStatusException(HttpStatus.NOT_FOUND);
                default -> throw new Refused(Why.CLOSED);
            }
        }
        Alerts after = alertsOf(s.actor().clientId(), listingId);
        Alert alert = after.bySubject().values().stream().filter(a -> a.id().equals(alertId)).findFirst().orElse(null);
        AuditStore.AuditAndFindings read = read(s);
        List<Report> controls = List.of();
        if (read != null && alert != null && read.audit().inputHash().equals(statuses.inputHash(s.actor().clientId(), s.listing()))) {
            StoredFinding first = read.findings().stream().filter(f -> isOf(alert, f)).findFirst().orElse(null);
            controls = first == null ? List.of() : controls(s, read, first, alert, after, null);
        }
        return new Outcome(done(confirm ? "confirmed" : "rejected"), controls);
    }

    // ------------------------------------------------------------------ what is read

    private Subject subject(ConsoleUser user, UUID listingId) {
        Actor actor = access.actor(user).orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN));
        Listing listing = access.listing(actor, listingId).filter(l -> l.deletedAt() == null)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        SellerAccount account = access.account(actor, listing.accountId()).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        return new Subject(actor, listing, account);
    }

    private AuditStore.AuditAndFindings read(Subject s) {
        AuditStore store = audits.getIfAvailable();
        return store == null ? null : store.auditAndFindings(s.actor().clientId(), s.listing().id()).orElse(null);
    }

    /** The alerts of the listing, only when one of these findings can speak of one. */
    private Alerts alertsOf(UUID clientId, UUID listingId, List<StoredFinding> findings) {
        return findings.stream().anyMatch(WorkbenchReports::mayAlert) ? alertsOf(clientId, listingId) : Alerts.NONE;
    }

    private Alerts alertsOf(UUID clientId, UUID listingId) {
        AlertStore store = alertStore.getIfAvailable();
        if (store == null || actions.getIfAvailable() == null || recorder.getIfAvailable() == null) {
            return Alerts.NONE;
        }
        Map<String, Alert> bySubject = new LinkedHashMap<>();
        store.alertsOf(clientId, List.of(listingId)).forEach(alert -> bySubject.put(AlertRecorder.keyOf(alert), alert));
        List<UUID> open = bySubject.values().stream().filter(alert -> alert.status().open()).map(Alert::id).toList();
        return new Alerts(bySubject, store.waitingDismissals(clientId, open));
    }

    /** A finding the audit lowered to INFO asks nothing of anyone (ADR-082 §1.3), so it speaks of no alert. */
    private static boolean mayAlert(StoredFinding finding) {
        return finding.level() != Level.INFO && (finding.source() == Source.CATALOG || finding.source() == Source.WATCHLIST);
    }

    private Alert alertOf(Alerts alerts, StoredFinding finding) {
        if (alerts.bySubject().isEmpty() || !mayAlert(finding)) {
            return null;
        }
        return recorder.getObject().keyOf(finding.source(), finding.watchlistEntry(), finding.mark()).map(alerts.bySubject()::get).orElse(null);
    }

    private boolean isOf(Alert alert, StoredFinding finding) {
        return FeedbackTarget.WORKSPACE_PACKS.contains(finding.pack()) && mayAlert(finding)
                && recorder.getObject().keyOf(finding.source(), finding.watchlistEntry(), finding.mark()).filter(AlertRecorder.keyOf(alert)::equals).isPresent();
    }

    // ------------------------------------------------------------------ the controls

    /**
     * The control of the finding, and those of the other findings of the listing that speak of the same alert: they change together. {@code given}: the verdict
     * the reader has just given on {@code finding}, null when none was; alone, it needs no reading of their verdicts.
     */
    private List<Report> controls(Subject s, AuditStore.AuditAndFindings read, StoredFinding finding, Alert alert, Alerts alerts, FeedbackVerdict given) {
        List<StoredFinding> together = new ArrayList<>();
        if (alert == null) {
            together.add(finding);
        } else {
            read.findings().stream().filter(f -> isOf(alert, f)).forEach(together::add);
        }
        String hash = read.audit().inputHash();
        Map<String, FindingFeedbackService.Mine> mine = given != null && together.size() == 1
                ? Map.of(FeedbackTarget.workspace(finding.pack(), s.listing().id(), finding.position(), hash).key(), new FindingFeedbackService.Mine(given, null))
                : feedback.getObject().mine(s.actor().clientId(), s.actor().accountId(), s.listing().id(), hash, together);
        return together.stream()
                .map(f -> control(s.actor(), FeedbackTarget.workspace(f.pack(), s.listing().id(), f.position(), hash), alert, alerts, mine))
                .toList();
    }

    private Report control(Actor actor, FeedbackTarget target, Alert alert, Alerts alerts, Map<String, FindingFeedbackService.Mine> verdicts) {
        FindingFeedbackService.Mine mine = verdicts.get(target.key());
        boolean reported = mine != null && mine.verdict() == FeedbackVerdict.FALSE_POSITIVE;
        if (alert == null || (!alert.status().open() && alert.status() != Status.FALSE_POSITIVE)) {
            return new Report(target, reported, state("none"), null, null, false);
        }
        if (!alert.status().open()) {
            return new Report(target, reported, state("dismissed"), null, null, false);
        }
        Dismissal request = alerts.waiting().get(alert.id());
        if (request == null) {
            return new Report(target, reported, state("open"), alert.id(), null, false);
        }
        boolean decides = !request.requestedBy().equals(actor.accountId()) && actions.getObject().decides(actor, alert.projectId());
        return new Report(target, reported, state("waiting"), alert.id(), request.reason(), decides);
    }

    private Coded state(String code) {
        return new Coded(code, messages.get("wb.report.state." + code));
    }

    private Coded done(String code) {
        return new Coded(code, messages.get("wb.report.done." + code));
    }
}
