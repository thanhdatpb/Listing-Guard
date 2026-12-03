package com.thanhdatpb.listingguard.api.workspace.alerts;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.thanhdatpb.listingguard.api.trademark.TrademarkRulesets;
import com.thanhdatpb.listingguard.api.workspace.alerts.AlertModels.Alert;
import com.thanhdatpb.listingguard.api.workspace.alerts.AlertModels.Dismissal;
import com.thanhdatpb.listingguard.api.workspace.alerts.AlertModels.Group;
import com.thanhdatpb.listingguard.api.workspace.alerts.AlertModels.Status;
import com.thanhdatpb.listingguard.api.workspace.alerts.AlertModels.SubjectKind;
import com.thanhdatpb.listingguard.api.workspace.alerts.AlertModels.Urgency;
import com.thanhdatpb.listingguard.api.workspace.alerts.AlertStore.CatalogEntry;
import com.thanhdatpb.listingguard.api.workspace.alerts.AlertStore.Found;
import com.thanhdatpb.listingguard.api.workspace.alerts.AlertStore.Subject;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditProperties;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditTypes.Level;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditTypes.Source;
import java.util.HashSet;
import com.thanhdatpb.listingguard.api.workspace.audit.FieldTexts;
import com.thanhdatpb.listingguard.trademark.normalize.TextNormalizer;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Keeps the alerts in step with the latest audits (ADR-077 §2, §4, §6): opens one for a new trademark risk, raises it, closes it when a new audit no
 * longer finds the risk, and gathers a mark that touches many listings of a project in one day into a group. It reads what the audits stored and never
 * decides what a "new risk" is (that stays ADR-035). Running it again changes nothing, so it can follow every run, every save and every restart.
 * Nothing here logs a mark or a word of a listing.
 */
@Component
@ProjectAlertsEnabled
public class AlertRecorder {

    static final String NOTE_DELETED = "listing_deleted";
    static final String NOTE_GONE = "no_longer_found";
    /** The finding is still there and noise reduction keeps it only as INFO (ADR-082 §1.3): closed by the system, nobody is e-mailed. */
    static final String NOTE_NOISE = "noise_reduction";

    private static final Logger log = LoggerFactory.getLogger(AlertRecorder.class);

    private final AlertStore store;
    private final MarkChanges changes;
    private final ProjectAlertProperties properties;
    private final AuditProperties audit;
    private final AlertCalendar calendar;
    private final TextNormalizer normalizer;
    private final ObjectMapper mapper;
    private final TransactionTemplate transactions;
    private final Clock clock;

    public AlertRecorder(AlertStore store, MarkChanges changes, ProjectAlertProperties properties, AuditProperties audit, AlertCalendar calendar,
                         TrademarkRulesets rulesets, ObjectMapper mapper, TransactionTemplate transactions, Clock clock) {
        this.store = store;
        this.changes = changes;
        this.properties = properties;
        this.audit = audit;
        this.calendar = calendar;
        this.normalizer = new TextNormalizer(rulesets.ruleset().normalization());
        this.mapper = mapper;
        this.transactions = transactions;
        this.clock = clock;
    }

    /** @param accountId one seller account, or null; @param listingIds only these listings, or null. Both null: every listing of the client. */
    public void sync(UUID clientId, UUID accountId, Collection<UUID> listingIds) {
        transactions.executeWithoutResult(status -> {
            store.lock(clientId);
            apply(clientId, accountId, listingIds);
        });
    }

    /** What the findings of one listing say about one subject. */
    private record Candidate(SubjectKind kind, String subject, String markNorm, Found worst, boolean isNew) {
    }

    private record Eligible(Urgency urgency, String markStatus, LocalDate markStatusDate) {
    }

    private void apply(UUID clientId, UUID accountId, Collection<UUID> listingIds) {
        Map<UUID, Subject> subjects = store.subjects(clientId, accountId, listingIds);
        if (subjects.isEmpty()) {
            return;
        }
        Map<UUID, Map<String, Candidate>> candidates = new HashMap<>();
        Map<UUID, Set<String>> informing = new HashMap<>();
        Set<String> versions = new LinkedHashSet<>();
        Set<String> marks = new LinkedHashSet<>();
        Set<String> serials = new LinkedHashSet<>();
        for (Found found : store.findings(clientId, subjects.keySet())) {
            Candidate candidate = candidate(found);
            if (candidate == null) {
                continue;
            }
            // a trademark finding is INFO only when noise reduction lowered it (ADR-082): it asks nothing of anyone
            if (found.level() == Level.INFO) {
                informing.computeIfAbsent(found.listingId(), l -> new HashSet<>()).add(candidate.kind() + "|" + candidate.subject());
                continue;
            }
            candidates.computeIfAbsent(found.listingId(), l -> new LinkedHashMap<>())
                    .merge(candidate.kind() + "|" + candidate.subject(), candidate, AlertRecorder::worse);
            if (candidate.kind() == SubjectKind.CATALOG && found.catalogVersion() != null) {
                versions.add(found.catalogVersion());
                marks.add(candidate.markNorm());
                if (found.serial() != null) {
                    serials.add(found.serial());
                }
            }
        }
        Map<UUID, Map<String, Alert>> alerts = new HashMap<>();
        for (Alert alert : store.alertsOf(clientId, subjects.keySet())) {
            alerts.computeIfAbsent(alert.listingId(), l -> new LinkedHashMap<>()).put(alert.subjectKind() + "|" + alert.subject(), alert);
            if (alert.subjectKind() == SubjectKind.CATALOG) {
                marks.add(alert.markNorm());
                String served = subjects.get(alert.listingId()).catalogVersion();
                if (served != null) {
                    versions.add(served);
                }
            }
        }
        Set<UUID> accounts = new LinkedHashSet<>();
        subjects.values().forEach(subject -> accounts.add(subject.accountId()));
        MarkChanges.Lookup lookup = changes.load(clientId, accounts, versions, marks);
        Map<String, Integer> dismissed = new HashMap<>();
        for (Dismissal d : store.confirmedDismissals(clientId)) {
            dismissed.merge(d.projectId() + "|" + d.markNorm() + "|" + d.phraseNorm(), d.level().weight(), Math::max);
        }
        Map<String, LocalDate> tsdr = properties.includePending() ? store.tsdrStatusDates(serials) : Map.of();

        Instant now = clock.instant();
        List<Alert> opened = new ArrayList<>();
        List<Alert> changed = new ArrayList<>();
        List<Alert> editedAway = new ArrayList<>();
        for (Subject listing : subjects.values()) {
            Map<String, Alert> mine = alerts.getOrDefault(listing.listingId(), Map.of());
            if (listing.deleted()) {
                mine.values().stream().filter(a -> a.status().open())
                        .forEach(a -> changed.add(a.closed(Status.FIXED, now, null, NOTE_DELETED)));
                continue;
            }
            Map<String, Candidate> here = candidates.getOrDefault(listing.listingId(), Map.of());
            Map<String, String> texts = texts(listing);
            here.forEach((key, candidate) -> {
                Alert existing = mine.get(key);
                Eligible eligible = eligible(candidate, lookup, tsdr);
                if (eligible == null) {
                    // the catalog no longer holds the mark as one to alert about: an alert that asked to fix it is over
                    if (existing != null && existing.status().open() && existing.urgency() == Urgency.FIX_NOW) {
                        lookup.ended(candidate.worst().catalogVersion(), candidate.markNorm())
                                .ifPresent(note -> changed.add(existing.closed(Status.FIXED, now, null, note)));
                    }
                    return;
                }
                Alert fresh = alert(clientId, listing, candidate, eligible, texts, now);
                boolean news = candidate.isNew() || (candidate.kind() == SubjectKind.CATALOG
                        && lookup.granted(listing.accountId(), candidate.worst().catalogVersion(), candidate.markNorm(), listing.updatedAt()));
                Integer silenced = dismissed.get(listing.projectId() + "|" + fresh.markNorm() + "|" + fresh.phraseNorm());
                boolean quiet = silenced != null && fresh.level().weight() <= silenced;
                if (existing == null) {
                    if (news && !quiet) {
                        opened.add(fresh);
                    }
                    return;
                }
                boolean raised = fresh.level().weight() > existing.level().weight()
                        || (existing.urgency() == Urgency.WATCH && fresh.urgency() == Urgency.FIX_NOW);
                switch (existing.status()) {
                    case NEW, IN_PROGRESS -> {
                        Alert next = continued(existing, fresh, raised, now);
                        if (!same(existing, next)) {
                            changed.add(next);
                        }
                    }
                    case FIXED -> {
                        // an alert noise reduction closed comes back as soon as the finding asks for action again, news or not
                        if ((news || NOTE_NOISE.equals(existing.resolutionNote())) && !quiet) {
                            changed.add(reopened(existing, fresh));
                        }
                    }
                    case FALSE_POSITIVE, ACCEPTED -> {
                        if (raised) {
                            changed.add(reopened(existing, fresh));
                        }
                    }
                }
            });
            for (Map.Entry<String, Alert> entry : mine.entrySet()) {
                Alert existing = entry.getValue();
                if (!existing.status().open() || here.containsKey(entry.getKey())) {
                    continue;
                }
                if (informing.getOrDefault(listing.listingId(), Set.of()).contains(entry.getKey())) {
                    changed.add(existing.closed(Status.FIXED, now, null, NOTE_NOISE));
                    continue;
                }
                if (!trustworthy(listing, existing)) {
                    continue;
                }
                boolean edited = !Objects.equals(existing.inputHash(), listing.inputHash());
                Optional<String> ended = existing.subjectKind() == SubjectKind.CATALOG
                        ? lookup.ended(listing.catalogVersion(), existing.markNorm()) : Optional.empty();
                if (edited) {
                    editedAway.add(existing);
                } else {
                    changed.add(existing.closed(Status.FIXED, now, null, ended.orElse(NOTE_GONE)));
                }
            }
        }
        if (!editedAway.isEmpty()) {
            Map<UUID, UUID> editors = store.lastEditors(clientId, editedAway.stream().map(Alert::listingId).distinct().toList());
            editedAway.forEach(a -> changed.add(a.closed(Status.FIXED, now, editors.get(a.listingId()), null)));
        }
        if (!opened.isEmpty()) {
            store.insert(opened);
        }
        if (!changed.isEmpty()) {
            store.update(changed);
        }
        if (!opened.isEmpty() || !changed.isEmpty()) {
            group(clientId, now);
            log.info("Alerts of client {}: {} opened, {} changed", clientId, opened.size(), changed.size());
        }
    }

    /**
     * Whether the absence of a finding means anything: the part of the audit that would have found it ran, and the audit did not cut its findings at
     * the most it keeps.
     */
    private boolean trustworthy(Subject listing, Alert alert) {
        if (listing.inputHash() == null || listing.findings() >= audit.maxFindings()) {
            return false;
        }
        return alert.subjectKind() == SubjectKind.CATALOG ? listing.trademarkRan() : listing.watchlistRan();
    }

    /**
     * The alert a finding of this source speaks for, as {@link #keyOf(Alert)} writes it; empty for a finding that raises none. A reader of the findings of one
     * listing finds its alert with this, so that nothing else decides what a finding and an alert have in common.
     */
    public Optional<String> keyOf(Source source, UUID watchlistEntry, String mark) {
        Candidate candidate = candidate(new Found(null, null, source, null, null, null, mark, null, null, watchlistEntry, false));
        return candidate == null ? Optional.empty() : Optional.of(candidate.kind() + "|" + candidate.subject());
    }

    public static String keyOf(Alert alert) {
        return alert.subjectKind() + "|" + alert.subject();
    }

    private Candidate candidate(Found found) {
        if (found.source() == Source.WATCHLIST && found.watchlistEntry() != null && found.mark() != null) {
            return new Candidate(SubjectKind.WATCHLIST, found.watchlistEntry().toString(), cut(normalizer.normalizeMark(found.mark()), 400), found,
                    found.isNew());
        }
        if (found.source() == Source.CATALOG && found.mark() != null) {
            String norm = cut(normalizer.normalizeMark(found.mark()), 400);
            return norm.isBlank() ? null : new Candidate(SubjectKind.CATALOG, norm, norm, found, found.isNew());
        }
        return null;
    }

    /** The finding that speaks for the subject: the highest level, then one whose position is known; new when any of them is. */
    private static Candidate worse(Candidate a, Candidate b) {
        boolean takeB = b.worst().level().weight() > a.worst().level().weight()
                || (b.worst().level().weight() == a.worst().level().weight() && a.worst().spanStart() == null && b.worst().spanStart() != null);
        Candidate kept = takeB ? b : a;
        return new Candidate(kept.kind(), kept.subject(), kept.markNorm(), kept.worst(), a.isNew() || b.isNew());
    }

    /** ADR-077 §2: a catalog mark alerts when it is registered, and when applied for only while the flag is on; a watchlist entry always. */
    private Eligible eligible(Candidate candidate, MarkChanges.Lookup lookup, Map<String, LocalDate> tsdr) {
        if (candidate.kind() == SubjectKind.WATCHLIST) {
            return new Eligible(Urgency.FIX_NOW, null, null);
        }
        CatalogEntry entry = lookup.entry(candidate.worst().catalogVersion(), candidate.markNorm()).orElse(null);
        if (entry == null) {
            return null;
        }
        LocalDate day = DemoMarks.statusDate(entry.sourceIds()).orElse(entry.sourceDate());
        if (CatalogVersionMarkChanges.REGISTERED.equals(entry.status())) {
            return new Eligible(Urgency.FIX_NOW, entry.status(), day);
        }
        if (properties.includePending() && CatalogVersionMarkChanges.PENDING.equals(entry.status())) {
            return new Eligible(Urgency.WATCH, entry.status(), tsdr.getOrDefault(candidate.worst().serial(), day));
        }
        return null;
    }

    private Map<String, String> texts(Subject listing) {
        try {
            return FieldTexts.of(mapper.readTree(listing.fields()));
        } catch (java.io.IOException e) {
            return Map.of();
        }
    }

    private Alert alert(UUID clientId, Subject listing, Candidate candidate, Eligible eligible, Map<String, String> texts, Instant now) {
        Found found = candidate.worst();
        String text = found.field() == null ? null : texts.get(found.field());
        boolean placed = text != null && found.spanStart() != null && found.spanEnd() != null && found.spanEnd() <= text.length();
        String phrase = cut(placed ? text.substring(found.spanStart(), found.spanEnd()) : found.mark(), 255);
        String phraseNorm = cut(normalizer.normalizeMark(phrase), 400);
        return new Alert(UUID.randomUUID(), clientId, listing.projectId(), listing.listingId(), candidate.kind(), candidate.subject(), candidate.markNorm(),
                found.watchlistEntry(), cut(found.mark(), 255), phrase, phraseNorm.isBlank() ? candidate.markNorm() : phraseNorm, found.field(),
                placed ? found.spanStart() : null, placed ? found.spanEnd() : null, found.level(), eligible.urgency(), eligible.markStatus(),
                eligible.markStatusDate(), Status.NEW, null, listing.inputHash(), found.catalogVersion(), now, now, null, null, null);
    }

    /**
     * An open alert seen again. A higher level, or a watched mark that is now granted, tells it anew; a listing that was changed and still has the risk
     * is being worked on.
     */
    private static Alert continued(Alert old, Alert fresh, boolean raised, Instant now) {
        boolean edited = !Objects.equals(old.inputHash(), fresh.inputHash());
        Status status = raised ? Status.NEW : edited ? Status.IN_PROGRESS : old.status();
        return new Alert(old.id(), old.clientId(), fresh.projectId(), old.listingId(), old.subjectKind(), old.subject(), old.markNorm(),
                old.watchlistEntry(), fresh.markLabel(), fresh.phrase(), fresh.phraseNorm(), fresh.field(), fresh.spanStart(), fresh.spanEnd(), fresh.level(),
                fresh.urgency(), fresh.markStatus(), fresh.markStatusDate(), status, raised ? null : old.groupId(), fresh.inputHash(), fresh.catalogVersion(),
                raised ? now : old.openedAt(), now, null, null, null);
    }

    private static Alert reopened(Alert old, Alert fresh) {
        return new Alert(old.id(), old.clientId(), fresh.projectId(), old.listingId(), old.subjectKind(), old.subject(), old.markNorm(),
                old.watchlistEntry(), fresh.markLabel(), fresh.phrase(), fresh.phraseNorm(), fresh.field(), fresh.spanStart(), fresh.spanEnd(), fresh.level(),
                fresh.urgency(), fresh.markStatus(), fresh.markStatusDate(), Status.NEW, null, fresh.inputHash(), fresh.catalogVersion(), fresh.openedAt(),
                fresh.updatedAt(), null, null, null);
    }

    /** Nothing a reader or a sender looks at differs (the time of the last write aside). */
    private static boolean same(Alert a, Alert b) {
        return a.status() == b.status() && a.level() == b.level() && a.urgency() == b.urgency() && Objects.equals(a.projectId(), b.projectId())
                && Objects.equals(a.inputHash(), b.inputHash()) && Objects.equals(a.phrase(), b.phrase()) && Objects.equals(a.field(), b.field())
                && Objects.equals(a.spanStart(), b.spanStart()) && Objects.equals(a.catalogVersion(), b.catalogVersion())
                && Objects.equals(a.markStatus(), b.markStatus());
    }

    /** ADR-077 §4: a subject that opened more alerts in a project today than the threshold becomes one group, and later ones of the day join it. */
    private void group(UUID clientId, Instant now) {
        LocalDate today = calendar.days().day(now);
        Map<String, List<Alert>> bySubject = new LinkedHashMap<>();
        for (Alert alert : store.openSince(clientId, today.atStartOfDay(calendar.days().zone()).toInstant())) {
            bySubject.computeIfAbsent(alert.projectId() + "|" + alert.subjectKind() + "|" + alert.subject(), k -> new ArrayList<>()).add(alert);
        }
        if (bySubject.values().stream().noneMatch(list -> list.stream().anyMatch(a -> a.groupId() == null))) {
            return;
        }
        Map<String, Group> groups = new HashMap<>();
        store.groupsSince(clientId, today).forEach(g -> groups.put(g.projectId() + "|" + g.subjectKind() + "|" + g.subject(), g));
        bySubject.forEach((key, list) -> {
            List<UUID> loose = list.stream().filter(a -> a.groupId() == null).map(Alert::id).toList();
            if (loose.isEmpty()) {
                return;
            }
            Group existing = groups.get(key);
            if (existing != null) {
                store.attach(clientId, existing.id(), loose, existing.listingCount() + loose.size());
            } else if (loose.size() > properties.groupThreshold()) {
                Alert first = list.get(0);
                Group created = new Group(UUID.randomUUID(), first.projectId(), first.subjectKind(), first.subject(), first.markLabel(), today,
                        loose.size(), now);
                store.insertGroup(clientId, created);
                store.attach(clientId, created.id(), loose, loose.size());
            }
        });
    }

    private static String cut(String text, int max) {
        if (text == null || text.codePointCount(0, text.length()) <= max) {
            return text;
        }
        return text.substring(0, text.offsetByCodePoints(0, max));
    }
}
