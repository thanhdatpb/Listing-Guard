package com.thanhdatpb.listingguard.api.workspace.alerts;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.thanhdatpb.listingguard.api.console.ConsoleAccount;
import com.thanhdatpb.listingguard.api.console.ConsoleAccountRepository;
import com.thanhdatpb.listingguard.api.console.ConsoleLocales;
import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
import com.thanhdatpb.listingguard.api.console.ConsoleProperties;
import com.thanhdatpb.listingguard.api.console.ConsoleRole;
import com.thanhdatpb.listingguard.api.workspace.alerts.AlertModels.Delivery;
import com.thanhdatpb.listingguard.api.workspace.alerts.AlertModels.DeliveryKind;
import com.thanhdatpb.listingguard.api.workspace.alerts.AlertModels.Group;
import com.thanhdatpb.listingguard.api.workspace.alerts.AlertModels.OpenAlert;
import com.thanhdatpb.listingguard.api.workspace.alerts.AlertModels.Urgency;
import com.thanhdatpb.listingguard.api.workspace.alerts.ProjectAlertMail.Content;
import com.thanhdatpb.listingguard.api.workspace.alerts.ProjectAlertMail.GroupLine;
import com.thanhdatpb.listingguard.api.workspace.alerts.ProjectAlertMail.Line;
import com.thanhdatpb.listingguard.api.workspace.alerts.ProjectAlertMail.Mail;
import com.thanhdatpb.listingguard.api.workspace.alerts.ProjectAlertMail.ProjectCount;
import com.thanhdatpb.listingguard.api.workspace.audit.AlertExcerpt;
import com.thanhdatpb.listingguard.api.workspace.audit.AlertMailer;
import com.thanhdatpb.listingguard.api.workspace.audit.AlertProperties;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditStore;
import com.thanhdatpb.listingguard.api.workspace.audit.FieldTexts;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.ProjectRole;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * Sends the e-mails of the alerts by project (ADR-077 §1, §3, §4, §6).
 *
 * <p>Who: the person responsible gets their own listings; a lead everything of the projects they lead; the owner a summary by project that only counts.
 * A listing with nobody responsible goes to the leads of its project, and to the owners when it has none. A group goes to the leads and the owners and to
 * nobody for its listings one by one. Nobody else gets anything, an ADMIN outside the project included.
 *
 * <p>When: {@link #sendNow} sends a HIGH or ERROR on a listing that is on sale, within the person's daily cap; {@link #sendSummary} sends the daily
 * summary with everything the person was not sent yet, at most once a day, with the reminders of the leads and the owner's summary.
 *
 * <p>A send reads each kind of thing in one statement and writes what it delivered in one statement each, so their number does not grow with the projects
 * or the people (§7). What was delivered is written after the e-mails: a process that dies between can send one twice, never lose one. Only ids and counts
 * are logged.
 */
@Component
@ProjectAlertsEnabled
public class AlertDispatcher {

    private static final Logger log = LoggerFactory.getLogger(AlertDispatcher.class);

    private final AlertStore store;
    private final AuditStore audits;
    private final ConsoleAccountRepository accounts;
    private final ObjectProvider<AlertMailer> mailer;
    private final AlertProperties email;
    private final ProjectAlertProperties properties;
    private final AlertCalendar calendar;
    private final ConsoleProperties console;
    private final ConsoleMessages messages;
    private final ConsoleLocales locales;
    private final ObjectMapper mapper;
    private final Clock clock;
    private final Map<UUID, ReentrantLock> sending = new ConcurrentHashMap<>();

    public AlertDispatcher(AlertStore store, AuditStore audits, ConsoleAccountRepository accounts, ObjectProvider<AlertMailer> mailer, AlertProperties email,
                           ProjectAlertProperties properties, AlertCalendar calendar, ConsoleProperties console, ConsoleMessages messages,
                           ConsoleLocales locales, ObjectMapper mapper, Clock clock) {
        this.store = store;
        this.audits = audits;
        this.accounts = accounts;
        this.mailer = mailer;
        this.email = email;
        this.properties = properties;
        this.calendar = calendar;
        this.console = console;
        this.messages = messages;
        this.locales = locales;
        this.mapper = mapper;
        this.clock = clock;
    }

    /** @return how many e-mails were sent */
    public int sendNow(UUID clientId) {
        return send(clientId, false);
    }

    /** @return how many daily summaries were sent */
    public int sendSummary(UUID clientId) {
        return send(clientId, true);
    }

    private int send(UUID clientId, boolean summary) {
        AlertMailer sender = email.enabled() ? mailer.getIfAvailable() : null;
        if (sender == null) {
            return 0;
        }
        ReentrantLock lock = sending.computeIfAbsent(clientId, c -> new ReentrantLock());
        lock.lock();
        try {
            return deliver(sender, clientId, summary);
        } finally {
            lock.unlock();
        }
    }

    /** What was sent before, by the alert or group and the person. */
    private static final class Sent {

        private final Map<String, Instant> latest = new HashMap<>();

        Sent(Collection<Delivery> deliveries) {
            for (Delivery d : deliveries) {
                String key = key(d.alertId() != null ? d.alertId() : d.groupId(), d.recipientId());
                boolean tells = d.kind() == DeliveryKind.IMMEDIATE || d.kind() == DeliveryKind.DIGEST || d.kind() == DeliveryKind.ESCALATED;
                latest.merge(tells ? key : key + "|" + d.kind(), d.sentAt(), (a, b) -> a.isAfter(b) ? a : b);
            }
        }

        private static String key(UUID subject, UUID person) {
            return subject + "|" + person;
        }

        /** Told (at once or in a summary) since the alert or the group was opened or reopened. */
        boolean told(UUID subject, UUID person, Instant openedAt) {
            return since(key(subject, person), openedAt);
        }

        /** Had a reminder or an overdue line since then. */
        boolean had(UUID subject, UUID person, DeliveryKind kind, Instant openedAt) {
            return since(key(subject, person) + "|" + kind, openedAt);
        }

        private boolean since(String key, Instant openedAt) {
            Instant at = latest.get(key);
            return at != null && !at.isBefore(openedAt);
        }
    }

    /** The people of a client as the rules of ADR-077 §1 read them. */
    private record People(Map<UUID, ConsoleAccount> accounts, Map<UUID, Map<UUID, ProjectRole>> members, Set<UUID> owners) {

        Set<UUID> leads(UUID project) {
            Set<UUID> leads = new LinkedHashSet<>();
            members.getOrDefault(project, Map.of()).forEach((person, role) -> {
                if (role == ProjectRole.LEAD && accounts.containsKey(person)) {
                    leads.add(person);
                }
            });
            return leads;
        }

        /** The person responsible, when they may still be in this project: an OWNER, a SELLER or a LEAD of it. Nothing crosses to another project. */
        UUID responsible(OpenAlert alert) {
            UUID owner = alert.ownerId();
            if (owner == null || !accounts.containsKey(owner)) {
                return null;
            }
            if (owners.contains(owner)) {
                return owner;
            }
            ProjectRole role = members.getOrDefault(alert.projectId(), Map.of()).get(owner);
            return role == ProjectRole.SELLER || role == ProjectRole.LEAD ? owner : null;
        }

        /** Who is told of one alert on its own. */
        Set<UUID> of(OpenAlert alert) {
            Set<UUID> to = new LinkedHashSet<>(leads(alert.projectId()));
            UUID responsible = responsible(alert);
            if (responsible != null) {
                to.add(responsible);
            } else if (to.isEmpty()) {
                to.addAll(owners);
            }
            return to;
        }

        /** Who is told of a group: the leads of its project and the owners. */
        Set<UUID> ofGroup(UUID project) {
            Set<UUID> to = new LinkedHashSet<>(leads(project));
            to.addAll(owners);
            return to;
        }
    }

    /** What one person is about to be sent. */
    private static final class Plan {

        private final ConsoleAccount person;
        private final List<Group> groups = new ArrayList<>();
        private final List<OpenAlert> lines = new ArrayList<>();
        private final List<OpenAlert> reminders = new ArrayList<>();
        private final List<OpenAlert> ownerFresh = new ArrayList<>();
        private final List<OpenAlert> ownerNewlyOverdue = new ArrayList<>();
        private final List<OpenAlert> ownerOverdue = new ArrayList<>();

        Plan(ConsoleAccount person) {
            this.person = person;
        }

        boolean ownerSummary() {
            return !ownerFresh.isEmpty() || !ownerNewlyOverdue.isEmpty();
        }

        boolean empty() {
            return groups.isEmpty() && lines.isEmpty() && reminders.isEmpty() && !ownerSummary();
        }
    }

    private int deliver(AlertMailer sender, UUID clientId, boolean summary) {
        List<OpenAlert> open = store.openAlerts(clientId, null, null);
        if (open.isEmpty()) {
            return 0;
        }
        List<Group> groups = store.openGroups(clientId);
        Map<UUID, ConsoleAccount> byId = new LinkedHashMap<>();
        accounts.findByClientIdOrderByEmail(clientId).stream().filter(a -> a.getRole() != ConsoleRole.TRADEMARK_REVIEWER)
                .forEach(a -> byId.put(a.getId(), a));
        Set<UUID> owners = new LinkedHashSet<>();
        byId.values().stream().filter(a -> a.getRole() == ConsoleRole.OWNER).forEach(a -> owners.add(a.getId()));
        People people = new People(byId, store.members(clientId), owners);
        Set<UUID> muted = audits.emailDisabled(clientId);
        Instant now = clock.instant();
        LocalDate today = calendar.days().day(now);
        Map<UUID, Integer> sentToday = audits.sentCounts(clientId, today);
        Sent before = new Sent(store.deliveries(clientId));
        Set<UUID> done = summary ? store.summarised(clientId, today) : Set.of();
        Set<UUID> busy = summary ? Set.of() : store.projectsBeingAudited(clientId);

        Map<UUID, List<OpenAlert>> inGroup = new HashMap<>();
        open.stream().filter(a -> a.alert().groupId() != null)
                .forEach(a -> inGroup.computeIfAbsent(a.alert().groupId(), g -> new ArrayList<>()).add(a));

        List<Plan> plans = new ArrayList<>();
        for (ConsoleAccount account : byId.values()) {
            UUID id = account.getId();
            if (muted.contains(id) || done.contains(id) || (!summary && sentToday.getOrDefault(id, 0) >= email.dailyCap())) {
                continue;
            }
            Plan plan = new Plan(account);
            for (OpenAlert a : open) {
                if (a.alert().groupId() != null || !people.of(a).contains(id) || before.told(a.alert().id(), id, a.alert().openedAt())) {
                    continue;
                }
                if (summary || (a.urgent() && !busy.contains(a.projectId()))) {
                    plan.lines.add(a);
                }
            }
            for (Group group : groups) {
                List<OpenAlert> members = inGroup.getOrDefault(group.id(), List.of());
                if (members.isEmpty() || !people.ofGroup(group.projectId()).contains(id) || before.told(group.id(), id, group.openedAt())) {
                    continue;
                }
                if (summary || (members.stream().anyMatch(OpenAlert::urgent) && !busy.contains(group.projectId()))) {
                    plan.groups.add(group);
                }
            }
            if (summary) {
                for (OpenAlert a : open) {
                    Instant opened = a.alert().openedAt();
                    if (people.leads(a.projectId()).contains(id) && calendar.days().olderThan(opened, now, properties.reminderDays())
                            && !before.had(a.alert().id(), id, DeliveryKind.REMINDER, opened)) {
                        plan.reminders.add(a);
                    }
                    if (owners.contains(id)) {
                        if (!before.told(a.alert().id(), id, opened)) {
                            plan.ownerFresh.add(a);
                        }
                        if (calendar.days().olderThan(opened, now, properties.overdueDays())) {
                            plan.ownerOverdue.add(a);
                            if (!before.had(a.alert().id(), id, DeliveryKind.OVERDUE, opened)) {
                                plan.ownerNewlyOverdue.add(a);
                            }
                        }
                    }
                }
            }
            if (!plan.empty()) {
                plans.add(plan);
            }
        }
        if (plans.isEmpty()) {
            return 0;
        }
        return post(sender, clientId, plans, people, inGroup, summary, today, now);
    }

    private int post(AlertMailer sender, UUID clientId, List<Plan> plans, People people, Map<UUID, List<OpenAlert>> inGroup, boolean summary,
                     LocalDate today, Instant now) {
        Set<UUID> quoted = new LinkedHashSet<>();
        plans.forEach(plan -> plan.lines.forEach(a -> quoted.add(a.alert().listingId())));
        Map<UUID, Map<String, String>> texts = texts(clientId, quoted);
        String base = console.baseUrl().replaceAll("/+$", "");
        Locale locale = locales.defaultLocale();
        Set<Delivery> delivered = new LinkedHashSet<>();
        List<AlertStore.Mailed> mails = new ArrayList<>();
        Set<UUID> listings = new LinkedHashSet<>();
        try {
            for (Plan plan : plans) {
                UUID id = plan.person.getId();
                List<GroupLine> groupLines = plan.groups.stream().map(g -> {
                    List<OpenAlert> members = inGroup.getOrDefault(g.id(), List.of());
                    return new GroupLine(members.isEmpty() ? "" : members.get(0).projectName(), g.markLabel(), members.size(), base.isEmpty() ? ""
                            : base + "/app/listings?tab=ALL&project=" + g.projectId() + "&q=" + URLEncoder.encode(g.markLabel(), StandardCharsets.UTF_8));
                }).toList();
                List<Line> lines = plan.lines.stream().map(a -> line(a, id, people, texts, base)).toList();
                List<Line> reminders = plan.reminders.stream().map(a -> line(a, id, people, Map.of(), base)).toList();
                List<ProjectCount> counts = plan.ownerSummary() ? counts(plan, base) : List.of();
                Content content = new Content(summary ? today : null, groupLines, lines, reminders, counts, properties.reminderDays(),
                        properties.overdueDays());
                Mail mail = ProjectAlertMail.compose(messages, locale, content, email.maxRows(),
                        base.isEmpty() ? "" : base + "/app/projects/audit");
                try {
                    sender.send(plan.person.getEmail(), mail.subject(), mail.body());
                } catch (RuntimeException e) {
                    // only the kind of failure is logged: a mail server's message can carry the address or the text
                    log.warn("The alert e-mail to account {} was not sent ({})", id, e.getClass().getSimpleName());
                    continue;
                }
                DeliveryKind kind = summary ? DeliveryKind.DIGEST : DeliveryKind.IMMEDIATE;
                Set<UUID> spoken = new LinkedHashSet<>();
                for (OpenAlert a : plan.lines) {
                    delivered.add(delivery(a.alert().id(), null, id, kind, now, today));
                    spoken.add(a.alert().listingId());
                }
                for (Group g : plan.groups) {
                    delivered.add(delivery(null, g.id(), id, kind, now, today));
                    inGroup.getOrDefault(g.id(), List.of()).forEach(a -> spoken.add(a.alert().listingId()));
                }
                plan.reminders.forEach(a -> delivered.add(delivery(a.alert().id(), null, id, DeliveryKind.REMINDER, now, today)));
                if (plan.ownerSummary()) {
                    for (OpenAlert a : plan.ownerFresh) {
                        delivered.add(delivery(a.alert().id(), null, id, DeliveryKind.DIGEST, now, today));
                        spoken.add(a.alert().listingId());
                    }
                    plan.ownerNewlyOverdue.forEach(a -> delivered.add(delivery(a.alert().id(), null, id, DeliveryKind.OVERDUE, now, today)));
                }
                mails.add(new AlertStore.Mailed(id, spoken.size()));
                listings.addAll(spoken);
            }
        } finally {
            store.record(clientId, List.copyOf(delivered), mails, today, now);
            if (!listings.isEmpty()) {
                // the mark of the legacy mode is kept up to date, so going back to it sends nothing twice (ADR-077 §9)
                audits.markAlerted(clientId, listings, now);
            }
        }
        log.info("Alert e-mails of client {}: {} {} sent", clientId, mails.size(), summary ? "summaries" : "immediate e-mails");
        return mails.size();
    }

    private static Delivery delivery(UUID alert, UUID group, UUID person, DeliveryKind kind, Instant at, LocalDate day) {
        return new Delivery(alert, group, person, kind, at, day);
    }

    private Line line(OpenAlert a, UUID reader, People people, Map<UUID, Map<String, String>> texts, String base) {
        UUID responsible = people.responsible(a);
        ConsoleAccount seller = responsible == null ? null : people.accounts().get(responsible);
        var alert = a.alert();
        String text = alert.field() == null ? null : texts.getOrDefault(alert.listingId(), Map.of()).get(alert.field());
        return new Line(reader.equals(responsible), a.projectName(), seller == null ? null : seller.getEmail(), a.sku(), a.accountName(), alert.phrase(),
                alert.markLabel(), alert.subjectKind(), alert.level(), alert.urgency(),
                AlertExcerpt.of(text, alert.spanStart(), alert.spanEnd(), email.excerptChars()), a.falsePositiveAsked(),
                base.isEmpty() ? "" : base + "/app/listings/" + alert.listingId());
    }

    /** The owner's summary: one row for each project with something new or overdue, counts only. */
    private List<ProjectCount> counts(Plan plan, String base) {
        Map<UUID, String> names = new LinkedHashMap<>();
        Map<UUID, int[]> numbers = new HashMap<>();
        for (OpenAlert a : plan.ownerFresh) {
            names.put(a.projectId(), a.projectName());
            int[] n = numbers.computeIfAbsent(a.projectId(), p -> new int[3]);
            n[0]++;
            if (a.alert().urgency() == Urgency.FIX_NOW) {
                n[1]++;
            }
        }
        for (OpenAlert a : plan.ownerOverdue) {
            names.put(a.projectId(), a.projectName());
            numbers.computeIfAbsent(a.projectId(), p -> new int[3])[2]++;
        }
        List<ProjectCount> counts = new ArrayList<>();
        names.entrySet().stream().sorted(Map.Entry.comparingByValue(String.CASE_INSENSITIVE_ORDER)).forEach(entry -> {
            int[] n = numbers.get(entry.getKey());
            counts.add(new ProjectCount(entry.getValue(), n[0], n[1], n[2], base.isEmpty() ? "" : base + "/app/listings?tab=ALL&project=" + entry.getKey()));
        });
        return counts;
    }

    private Map<UUID, Map<String, String>> texts(UUID clientId, Collection<UUID> listingIds) {
        Map<UUID, Map<String, String>> texts = new HashMap<>();
        if (listingIds.isEmpty()) {
            return texts;
        }
        audits.fieldsOf(clientId, listingIds).forEach((id, json) -> {
            try {
                texts.put(id, FieldTexts.of(mapper.readTree(json)));
            } catch (java.io.IOException e) {
                texts.put(id, Map.of());
            }
        });
        return texts;
    }
}
