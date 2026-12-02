package com.thanhdatpb.listingguard.api.app.alerts;

import com.thanhdatpb.listingguard.api.app.Coded;
import com.thanhdatpb.listingguard.api.app.Page;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * The view models of the alerts (ADR-077, ADR-080 §1.1): what the screen of UI-3 will print and what {@code /app-api} will send. Plain data; a value of a
 * list is a {@link Coded}; what the reader may do is a flag the service worked out.
 */
public final class AlertsView {

    private AlertsView() {
    }

    /** What the reader may do with one alert. */
    public record Can(boolean askFalsePositive, boolean decideFalsePositive) {
    }

    public record Row(UUID id, UUID listingId, UUID projectId, String projectName, String sku, String account, String phrase, String mark, Coded kind,
                      Coded level, Coded urgency, Coded status, String markStatus, LocalDate markStatusDate, Instant openedAt, boolean overdue,
                      boolean falsePositiveAsked, UUID groupId, UUID responsibleId, String responsibleEmail, Can can) {
    }

    /** The open alerts of the listings the reader is responsible for. */
    public record Mine(List<Row> rows, Page page) {

        public Mine {
            rows = List.copyOf(rows);
        }
    }

    /** The alerts of one seller of a project; {@code sellerId} and {@code email} are null for the listings nobody is responsible for. */
    public record Seller(UUID sellerId, String email, List<Row> rows) {

        public Seller {
            rows = List.copyOf(rows);
        }
    }

    public record OfProject(UUID projectId, String name, List<Seller> sellers) {

        public OfProject {
            sellers = List.copyOf(sellers);
        }
    }

    /** How many alerts are open, and of which kind. */
    public record Counts(int open, int unseen, int fixNow, int overdue, int falsePositiveAsked) {
    }

    public record ProjectCounts(UUID projectId, String name, Counts counts) {
    }

    /** Every project of the client, for an owner. */
    public record Company(Counts total, List<ProjectCounts> projects) {

        public Company {
            projects = List.copyOf(projects);
        }
    }

    /**
     * The numbers of the first page: the reader's own, of the projects they lead and of the whole client. A part the reader has no right to is null, so a
     * page cannot print it by mistake.
     */
    public record Home(Counts mine, Counts led, Counts company) {
    }
}
