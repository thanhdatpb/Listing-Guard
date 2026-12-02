package com.thanhdatpb.listingguard.api.workspace.alerts;

import com.thanhdatpb.listingguard.api.workspace.audit.AuditTypes.Level;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** The records and words of the alerts by project (ADR-077, V72). Each enum equals the {@code CHECK} of V72. */
public final class AlertModels {

    private AlertModels() {
    }

    public enum SubjectKind {
        CATALOG, WATCHLIST
    }

    public enum Status {
        NEW, IN_PROGRESS, FIXED, FALSE_POSITIVE, ACCEPTED;

        /** Still waits for somebody: shown, sent and counted as overdue. */
        public boolean open() {
            return this == NEW || this == IN_PROGRESS;
        }
    }

    /** {@code WATCH} exists only while {@code alerts.include-pending} is on: a mark that is applied for and not granted. */
    public enum Urgency {
        FIX_NOW, WATCH
    }

    /** {@code ESCALATED} is reserved by the table and not written. */
    public enum DeliveryKind {
        IMMEDIATE, DIGEST, REMINDER, OVERDUE, ESCALATED
    }

    /** A row of {@code workspace_alert}. */
    public record Alert(UUID id, UUID clientId, UUID projectId, UUID listingId, SubjectKind subjectKind, String subject, String markNorm,
                        UUID watchlistEntry, String markLabel, String phrase, String phraseNorm, String field, Integer spanStart, Integer spanEnd,
                        Level level, Urgency urgency, String markStatus, LocalDate markStatusDate, Status status, UUID groupId, String inputHash,
                        String catalogVersion, Instant openedAt, Instant updatedAt, Instant resolvedAt, UUID resolvedBy, String resolutionNote) {

        public Alert closed(Status end, Instant at, UUID by, String note) {
            return new Alert(id, clientId, projectId, listingId, subjectKind, subject, markNorm, watchlistEntry, markLabel, phrase, phraseNorm, field,
                    spanStart, spanEnd, level, urgency, markStatus, markStatusDate, end, groupId, inputHash, catalogVersion, openedAt, at, at, by, note);
        }
    }

    /**
     * An open alert with what a reader needs of its listing, its account and its project as they are now. {@code projectId} is the project of the
     * listing's account today, which is the one every rule of who sees it reads.
     */
    public record OpenAlert(Alert alert, UUID projectId, String projectName, String sku, UUID accountId, String accountName, UUID ownerId,
                            String listingStatus, boolean falsePositiveAsked) {

        /** Sent at once (ADR-077 §3): HIGH or ERROR on a listing that is on sale, and not a mark that is only watched. */
        public boolean urgent() {
            return alert.level().weight() >= 3 && "LIVE".equals(listingStatus) && alert.urgency() == Urgency.FIX_NOW;
        }
    }

    public record Group(UUID id, UUID projectId, SubjectKind subjectKind, String subject, String markLabel, LocalDate openedOn, int listingCount,
                        Instant openedAt) {
    }

    /** One row of {@code workspace_alert_delivery}: of an alert or of a group, never both. */
    public record Delivery(UUID alertId, UUID groupId, UUID recipientId, DeliveryKind kind, Instant sentAt, LocalDate sentOn) {
    }

    /** A request to call an alert a false positive. */
    public record Dismissal(UUID id, UUID clientId, UUID projectId, UUID alertId, String markNorm, String phraseNorm, Level level, String reason,
                            UUID requestedBy, Instant requestedAt, UUID confirmedBy, Instant confirmedAt, UUID rejectedBy, Instant rejectedAt) {

        public boolean waiting() {
            return confirmedAt == null && rejectedAt == null;
        }
    }
}
