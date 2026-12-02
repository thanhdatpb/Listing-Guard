package com.thanhdatpb.listingguard.api.app.alerts;

import com.thanhdatpb.listingguard.api.app.Coded;
import com.thanhdatpb.listingguard.api.app.Page;
import com.thanhdatpb.listingguard.api.app.Viewer;
import com.thanhdatpb.listingguard.api.app.alerts.AlertsView.Can;
import com.thanhdatpb.listingguard.api.app.alerts.AlertsView.Company;
import com.thanhdatpb.listingguard.api.app.alerts.AlertsView.Counts;
import com.thanhdatpb.listingguard.api.app.alerts.AlertsView.Home;
import com.thanhdatpb.listingguard.api.app.alerts.AlertsView.Mine;
import com.thanhdatpb.listingguard.api.app.alerts.AlertsView.OfProject;
import com.thanhdatpb.listingguard.api.app.alerts.AlertsView.ProjectCounts;
import com.thanhdatpb.listingguard.api.app.alerts.AlertsView.Row;
import com.thanhdatpb.listingguard.api.app.alerts.AlertsView.Seller;
import com.thanhdatpb.listingguard.api.console.ConsoleAccountRoles;
import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
import com.thanhdatpb.listingguard.api.workspace.alerts.AlertCalendar;
import com.thanhdatpb.listingguard.api.workspace.alerts.AlertModels.Alert;
import com.thanhdatpb.listingguard.api.workspace.alerts.AlertModels.OpenAlert;
import com.thanhdatpb.listingguard.api.workspace.alerts.AlertModels.Status;
import com.thanhdatpb.listingguard.api.workspace.alerts.AlertModels.Urgency;
import com.thanhdatpb.listingguard.api.workspace.alerts.AlertStore;
import com.thanhdatpb.listingguard.api.workspace.alerts.ProjectAlertProperties;
import com.thanhdatpb.listingguard.api.workspace.alerts.ProjectAlertsEnabled;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.ProjectException;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.ProjectRole;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * The questions the alerts screen of UI-3 asks (ADR-080 rule 1: the logic is here, the answers are records). Who sees what is decided here and nowhere
 * else, from the viewer's roles: everybody their own listings; a lead (an owner leads every project) the alerts of a project they lead, grouped by
 * seller; an owner the whole client by project. A project that is not the viewer's reads as missing. Each question reads the alerts in one statement and
 * the addresses of the client in one more, whatever the number of projects.
 */
@Service
@ProjectAlertsEnabled
public class AlertsScreen {

    private static final int MAX_PAGE = 100;

    private final AlertStore store;
    private final ConsoleAccountRoles accounts;
    private final ConsoleMessages messages;
    private final AlertCalendar calendar;
    private final ProjectAlertProperties properties;
    private final Clock clock;

    public AlertsScreen(AlertStore store, ConsoleAccountRoles accounts, ConsoleMessages messages, AlertCalendar calendar,
                        ProjectAlertProperties properties, Clock clock) {
        this.store = store;
        this.accounts = accounts;
        this.messages = messages;
        this.calendar = calendar;
        this.properties = properties;
        this.clock = clock;
    }

    /** The viewer's own open alerts, a page of them. */
    public Mine mine(Viewer viewer, int page, int size) {
        int length = Math.max(1, Math.min(MAX_PAGE, size));
        List<OpenAlert> all = store.openAlerts(viewer.clientId(), viewer.accountId(), visible(viewer));
        Page position = Page.of(Math.max(1, page), length, all.size());
        long from = (long) (position.number() - 1) * length;
        Map<UUID, String> emails = accounts.emails(viewer.clientId());
        Instant now = clock.instant();
        return new Mine(all.stream().skip(from).limit(length).map(a -> row(viewer, a, emails, now)).toList(), position);
    }

    /**
     * The open alerts of one project, grouped by seller.
     *
     * @throws ProjectException {@code not-found} when the viewer does not lead the project
     */
    public OfProject ofProject(Viewer viewer, UUID projectId) {
        Viewer.Membership project = viewer.projects().stream().filter(p -> p.id().equals(projectId) && p.role() == ProjectRole.LEAD).findFirst()
                .orElseThrow(() -> new ProjectException("not-found"));
        Map<UUID, String> emails = accounts.emails(viewer.clientId());
        Instant now = clock.instant();
        Map<UUID, List<Row>> bySeller = new LinkedHashMap<>();
        for (OpenAlert a : store.openAlerts(viewer.clientId(), null, List.of(projectId))) {
            bySeller.computeIfAbsent(a.ownerId(), s -> new ArrayList<>()).add(row(viewer, a, emails, now));
        }
        List<Seller> sellers = new ArrayList<>();
        bySeller.forEach((seller, rows) -> sellers.add(new Seller(seller, seller == null ? null : emails.get(seller), rows)));
        sellers.sort(java.util.Comparator.comparing(Seller::email, java.util.Comparator.nullsLast(String.CASE_INSENSITIVE_ORDER)));
        return new OfProject(projectId, project.name(), sellers);
    }

    /**
     * Every project of the client, counted.
     *
     * @throws ProjectException {@code not-found} when the viewer is not an owner
     */
    public Company company(Viewer viewer) {
        if (!viewer.owner()) {
            throw new ProjectException("not-found");
        }
        List<OpenAlert> all = store.openAlerts(viewer.clientId(), null, null);
        Instant now = clock.instant();
        Map<UUID, List<OpenAlert>> byProject = new LinkedHashMap<>();
        all.forEach(a -> byProject.computeIfAbsent(a.projectId(), p -> new ArrayList<>()).add(a));
        List<ProjectCounts> projects = new ArrayList<>();
        byProject.forEach((id, alerts) -> projects.add(new ProjectCounts(id, alerts.get(0).projectName(), counts(alerts, now))));
        return new Company(counts(all, now), projects);
    }

    /** The numbers of the first page, from one read of the alerts of the projects the viewer sees. */
    public Home home(Viewer viewer) {
        Set<UUID> led = new LinkedHashSet<>();
        viewer.projects().stream().filter(p -> p.role() == ProjectRole.LEAD).forEach(p -> led.add(p.id()));
        List<OpenAlert> all = store.openAlerts(viewer.clientId(), null, viewer.owner() ? null : visible(viewer));
        Instant now = clock.instant();
        Counts mine = counts(all.stream().filter(a -> viewer.accountId().equals(a.ownerId()) && visible(viewer).contains(a.projectId())).toList(), now);
        Counts leading = led.isEmpty() ? null : counts(all.stream().filter(a -> led.contains(a.projectId())).toList(), now);
        return new Home(mine, leading, viewer.owner() ? counts(all, now) : null);
    }

    /** The projects whose listings the viewer may be told of: an ADMIN who holds no role in one is told nothing of it (ADR-077 §1). */
    private static Set<UUID> visible(Viewer viewer) {
        Set<UUID> ids = new LinkedHashSet<>();
        viewer.projects().stream().filter(p -> p.role() != null).forEach(p -> ids.add(p.id()));
        return ids;
    }

    private Counts counts(List<OpenAlert> alerts, Instant now) {
        int unseen = 0;
        int fixNow = 0;
        int overdue = 0;
        int asked = 0;
        for (OpenAlert a : alerts) {
            unseen += a.alert().status() == Status.NEW ? 1 : 0;
            fixNow += a.alert().urgency() == Urgency.FIX_NOW ? 1 : 0;
            overdue += overdue(a.alert(), now) ? 1 : 0;
            asked += a.falsePositiveAsked() ? 1 : 0;
        }
        return new Counts(alerts.size(), unseen, fixNow, overdue, asked);
    }

    private boolean overdue(Alert alert, Instant now) {
        return calendar.days().olderThan(alert.openedAt(), now, properties.overdueDays());
    }

    private Row row(Viewer viewer, OpenAlert a, Map<UUID, String> emails, Instant now) {
        Alert alert = a.alert();
        Locale locale = viewer.locale();
        boolean decides = viewer.projects().stream().anyMatch(p -> p.id().equals(a.projectId()) && p.role() == ProjectRole.LEAD);
        return new Row(alert.id(), alert.listingId(), a.projectId(), a.projectName(), a.sku(), a.accountName(), alert.phrase(), alert.markLabel(),
                coded(locale, "alertp.kind.", alert.subjectKind().name()),
                new Coded(alert.level().name(), messages.get(locale, "reaudit.level." + alert.level().code())),
                coded(locale, "alertp.urgency.", alert.urgency().name()), coded(locale, "alertp.status.", alert.status().name()), alert.markStatus(),
                alert.markStatusDate(), alert.openedAt(), overdue(alert, now), a.falsePositiveAsked(), alert.groupId(), a.ownerId(),
                a.ownerId() == null ? null : emails.get(a.ownerId()), new Can(!a.falsePositiveAsked(), decides && a.falsePositiveAsked()));
    }

    private Coded coded(Locale locale, String prefix, String code) {
        return new Coded(code, messages.get(locale, prefix + code.toLowerCase(Locale.ROOT)));
    }
}
