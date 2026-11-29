package com.thanhdatpb.listingguard.api.workspace.requirements;

import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Template;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.TemplateColumn;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.WorkspaceException;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceProperties;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTemplates;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.TemplateKind;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditStore;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditTypes.Reason;
import com.thanhdatpb.listingguard.api.workspace.requirements.RequirementModels.Coverage;
import com.thanhdatpb.listingguard.api.workspace.requirements.RequirementModels.Row;
import com.thanhdatpb.listingguard.api.workspace.requirements.RequirementModels.Snapshot;
import com.thanhdatpb.listingguard.api.workspace.requirements.RequirementModels.Source;
import com.thanhdatpb.listingguard.api.workspace.requirements.RequirementModels.Status;
import com.thanhdatpb.listingguard.workspace.sheets.SheetRejected;
import com.thanhdatpb.listingguard.workspace.sheets.TemplateRequirements;
import com.thanhdatpb.listingguard.workspace.sheets.TemplateRequirements.Level;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * The requirements of a template (ADR-071): read from its file once, when it is uploaded or when a manager asks, kept per template version, changed by hand by
 * the people who manage the account's templates, and handed to the audit from a small cache so the audit of a listing never opens a file.
 *
 * <p>A manual mark always has a reason and a history line, survives a new reading, and is carried to the next version of the template for the columns that are
 * still there (to be confirmed by a person). Every change that can change what the audit says moves the version of the template's requirements, which is part of
 * the analysis version of its listings, and queues an audit of exactly those listings. Nothing here reads or writes the text of a listing.
 */
@Service
@TemplateRequirementsEnabled
public class TemplateRequirementService {

    private static final Logger log = LoggerFactory.getLogger(TemplateRequirementService.class);
    /** The levels a person may mark a column with: UNKNOWN is the absence of an answer, not an answer. */
    public static final Set<Level> MARKABLE = EnumSet.of(Level.REQUIRED, Level.CONDITIONAL, Level.RECOMMENDED, Level.OPTIONAL);
    public static final int REASON_MAX = 300;

    /** What a change did: the new snapshot and how many listings of the template will be audited again. */
    public record Outcome(Snapshot snapshot, int listings, boolean queued) {
    }

    private record Cached(UUID clientId, Snapshot snapshot, Instant loadedAt) {
    }

    private final TemplateRequirementStore store;
    private final WorkspaceTemplates templates;
    private final WorkspaceAccess access;
    private final TemplateRequirementProperties properties;
    private final WorkspaceProperties workspace;
    private final ObjectProvider<AuditStore> audits;
    private final Clock clock;
    private final Map<UUID, Cached> cache = new ConcurrentHashMap<>();

    public TemplateRequirementService(TemplateRequirementStore store, WorkspaceTemplates templates, WorkspaceAccess access,
                                      TemplateRequirementProperties properties, WorkspaceProperties workspace, ObjectProvider<AuditStore> audits, Clock clock) {
        this.store = store;
        this.templates = templates;
        this.access = access;
        this.properties = properties;
        this.workspace = workspace;
        this.audits = audits;
        this.clock = clock;
    }

    // ------------------------------------------------------------------ reading for the audit, the gate and the pages

    /** The requirements of a template, from the cache; empty when the template has never been read (the audit then has nothing to apply). */
    public Optional<Snapshot> snapshot(UUID clientId, UUID templateId) {
        Cached hit = cache.get(templateId);
        if (hit != null && hit.clientId().equals(clientId) && clock.instant().isBefore(hit.loadedAt().plus(properties.cacheTtl()))) {
            return Optional.ofNullable(hit.snapshot());
        }
        Snapshot loaded = store.snapshot(clientId, templateId).orElse(null);
        if (cache.size() >= properties.cacheSize()) {
            cache.clear();
        }
        cache.put(templateId, new Cached(clientId, loaded, clock.instant()));
        return Optional.ofNullable(loaded);
    }

    /** The version of a template's requirements, null when it has none. It is what the gate compares an audit with. */
    public Integer version(UUID clientId, UUID templateId) {
        return snapshot(clientId, templateId).map(Snapshot::version).orElse(null);
    }

    /**
     * The input hash of a listing as its audit records it (ADR-071): the hash of its standard fields, and of the columns its template's requirements look at when
     * the template has any. {@code service} is null while the requirements are off, and then it is the hash it always was.
     */
    public static String inputHash(TemplateRequirementService service, UUID clientId, com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing listing) {
        if (service == null) {
            return com.thanhdatpb.listingguard.api.workspace.audit.AuditHasher.input(listing.fields());
        }
        return service.snapshot(clientId, listing.templateId())
                .map(snapshot -> com.thanhdatpb.listingguard.api.workspace.audit.AuditHasher.input(listing.fields(), TemplateChecks.signature(snapshot, listing)))
                .orElseGet(() -> com.thanhdatpb.listingguard.api.workspace.audit.AuditHasher.input(listing.fields()));
    }

    /** The stored snapshot, never the cache: for a page that must show what was just written. */
    public Optional<Snapshot> fresh(UUID clientId, UUID templateId) {
        return store.snapshot(clientId, templateId);
    }

    public List<RequirementModels.Event> history(UUID clientId, UUID templateId, int limit) {
        return store.events(clientId, templateId, limit);
    }

    /** How many live listings use this template: the ones an audit looks at again after a change of its requirements. */
    public int listingCount(UUID clientId, UUID templateId) {
        return store.listingCount(clientId, templateId);
    }

    public int pendingConfirmations(UUID clientId, UUID templateId) {
        return store.pendingConfirmations(clientId, templateId);
    }

    private void forget(UUID templateId) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            // after the commit, so a reader that comes in between cannot cache the version that is about to be replaced
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    cache.remove(templateId);
                }
            });
        } else {
            cache.remove(templateId);
        }
        cache.remove(templateId);
    }

    // ------------------------------------------------------------------ reading a file

    /** Whether the requirements apply to this template at all: an Amazon bulk template. */
    public static boolean applies(Template template) {
        return template.kind() == TemplateKind.AMAZON_BULK;
    }

    /** The report of one template's file. A text table or a template without a file has nothing to read ({@link TemplateRequirements#none}). */
    TemplateRequirements.Report read(Template template, byte[] file) {
        if (file == null || template.sheetName() == null) {
            return TemplateRequirements.none(template.columns().size());
        }
        return TemplateRequirements.read(file, template.sheetName(), template.headerRows(), template.fieldRow(), template.firstDataRow(),
                template.columns().size(), properties.config(), workspace.limits(true));
    }

    // ------------------------------------------------------------------ writing: a new version, a new reading

    /**
     * Called when a template version is created (ADR-071 §3), inside the transaction that creates it, once. Reads the file, stores the rows, and carries the
     * manual marks of the previous version over for the columns still there. A file that cannot be read is stored as {@code FAILED}: it never fails the upload.
     *
     * @param previous the version before this one, or null
     */
    @Transactional
    public Snapshot onNewVersion(Template saved, byte[] file, Template previous) {
        if (!applies(saved)) {
            return null;
        }
        Map<String, Row> carried = previous == null ? Map.of() : manualRows(previous);
        Snapshot snapshot = write(saved, file, carried, previous == null ? 0 : previous.version(), null, "READ");
        forget(saved.id());
        return snapshot;
    }

    private Map<String, Row> manualRows(Template template) {
        Map<String, Row> manual = new LinkedHashMap<>();
        store.snapshot(template.clientId(), template.id()).ifPresent(s -> s.rows().values().stream().filter(Row::manual)
                .forEach(row -> manual.put(row.columnKey(), row)));
        return manual;
    }

    /**
     * Reads the file again and keeps the manual marks (ADR-071 §3: the command {@code --refresh} and the button of the tab). Returns what was done.
     *
     * @param by the person, or null for the command line
     */
    @Transactional
    public Outcome refresh(UUID clientId, UUID templateId, UUID by) {
        Template template = templates.find(clientId, templateId).orElseThrow(() -> new WorkspaceException("template.unknown"));
        if (!applies(template)) {
            throw new WorkspaceException("requirements.kind");
        }
        byte[] file = templates.fileBytes(clientId, templateId).orElse(null);
        Map<String, Row> kept = manualRows(template);
        // marks that were carried and not confirmed stay unconfirmed: reading the file again does not confirm anything
        Snapshot snapshot = write(template, file, kept, 0, by, "READ");
        forget(templateId);
        return after(template, snapshot, by);
    }

    /** {@link #refresh} for a person: they must manage the account of the template. */
    @Transactional
    public Outcome refresh(Actor actor, UUID templateId) {
        Template template = managed(actor, templateId);
        return refresh(actor.clientId(), template.id(), actor.accountId());
    }

    private Snapshot write(Template template, byte[] file, Map<String, Row> manual, int carriedFrom, UUID by, String eventKind) {
        Status status;
        TemplateRequirements.Report report;
        if (file == null || template.sheetName() == null) {
            status = Status.NO_FILE;
            report = TemplateRequirements.none(template.columns().size());
        } else {
            try {
                report = read(template, file);
                status = Status.READ;
            } catch (RuntimeException e) {
                // only the kind of failure is logged: a message could carry a part of the file
                log.info("The requirements of template {} of client {} cannot be read ({})", template.id(), template.clientId(),
                        e instanceof SheetRejected rejected ? rejected.reason().name() : e.getClass().getSimpleName());
                status = Status.FAILED;
                report = TemplateRequirements.none(template.columns().size());
            }
        }
        Map<Integer, TemplateRequirements.Requirement> byColumn = new LinkedHashMap<>();
        report.requirements().forEach(r -> byColumn.put(r.column(), r));
        Instant now = clock.instant();
        Map<String, Row> rows = new LinkedHashMap<>();
        Set<String> keys = new java.util.HashSet<>();
        for (TemplateColumn column : template.columns()) {
            keys.add(column.key());
            TemplateRequirements.Requirement requirement = byColumn.get(column.index());
            TemplateRequirements.ValueList list = report.lists().get(column.index());
            Row mark = manual.get(column.key());
            if (mark != null) {
                rows.put(column.key(), new Row(column.key(), column.index(), mark.level(), Source.MANUAL, requirement == null ? null : requirement.raw(),
                        requirement == null ? null : requirement.level(), requirement == null ? null : requirement.matchedBy(),
                        requirement == null ? null : requirement.sheet(), mark.appliesToParent(), list == null ? null : list.values(),
                        list == null ? null : list.source(), list == null ? null : list.sheet(), mark.reason(), carriedFrom > 0 || mark.needsConfirm(),
                        carriedFrom > 0 ? carriedFrom : mark.carriedFrom(), mark.updatedBy(), mark.updatedAt()));
            } else if (requirement != null || list != null) {
                rows.put(column.key(), new Row(column.key(), column.index(), requirement == null ? null : requirement.level(), Source.READ,
                        requirement == null ? null : requirement.raw(), requirement == null ? null : requirement.level(),
                        requirement == null ? null : requirement.matchedBy(), requirement == null ? null : requirement.sheet(), false,
                        list == null ? null : list.values(), list == null ? null : list.source(), list == null ? null : list.sheet(), null, false, null, by,
                        now));
            }
        }
        TemplateRequirements.Coverage found = report.coverage();
        Coverage coverage = new Coverage(status, found.columns(), found.withLevel(), found.unmatched(), found.unknown(), found.withList(),
                found.definitionSheet(), found.validValuesSheet(), found.definitionNames(), found.unmatchedNames(), found.unreadableLists(), now);
        int version = store.saveSet(template.clientId(), template.id(), coverage, by);
        store.deleteRows(template.clientId(), template.id());
        rows.values().forEach(row -> store.putRow(template.clientId(), template.id(), row));
        store.event(template.clientId(), template.id(), eventKind, null, null, null, null, version, by);
        for (Row mark : manual.values()) {
            if (!keys.contains(mark.columnKey())) {
                // the column is not in this version: the mark does not follow it, and the history says so
                store.event(template.clientId(), template.id(), "DROP", mark.columnKey(), mark.level(), null, mark.reason(), version, by);
            } else if (carriedFrom > 0) {
                store.event(template.clientId(), template.id(), "CARRY", mark.columnKey(), null, mark.level(), mark.reason(), version, by);
            }
        }
        log.info("The requirements of template {} of client {} were read: {} of {} columns have a level, {} have a list", template.id(),
                template.clientId(), rows.values().stream().filter(r -> r.level() != null).count(), template.columns().size(), coverage.withList());
        return new Snapshot(template.id(), version, coverage, rows, now, by);
    }

    // ------------------------------------------------------------------ writing: a manual mark

    /**
     * Marks a column by hand (ADR-071 §4): its level and whether the rule also applies to the PARENT row, with a reason. The reason is required and part of the
     * history. Only a person who manages the account's templates may.
     */
    @Transactional
    public Outcome mark(Actor actor, UUID templateId, String columnKey, Level level, boolean appliesToParent, String reason) {
        Template template = managed(actor, templateId);
        String why = reasonOf(reason);
        if (level == null || !MARKABLE.contains(level)) {
            throw new WorkspaceException("requirements.level");
        }
        TemplateColumn column = column(template, columnKey);
        Snapshot snapshot = ensure(template, actor.accountId());
        Row existing = snapshot.row(column.key());
        Level before = existing == null ? null : existing.level();
        boolean sameLevel = before == level;
        if (existing != null && sameLevel && existing.appliesToParent() == appliesToParent) {
            throw new WorkspaceException("requirements.nochange");
        }
        Instant now = clock.instant();
        Row row = new Row(column.key(), column.index(), level, Source.MANUAL, existing == null ? null : existing.rawText(),
                existing == null ? null : existing.fileLevel(), existing == null ? null : existing.matchedBy(),
                existing == null ? null : existing.definitionSheet(), appliesToParent, existing == null ? null : existing.validValues(),
                existing == null ? null : existing.valuesSource(), existing == null ? null : existing.valuesSheet(), why, false, null, actor.accountId(), now);
        int version = store.bump(actor.clientId(), template.id(), actor.accountId());
        store.putRow(actor.clientId(), template.id(), row);
        store.event(actor.clientId(), template.id(), sameLevel ? "PARENT" : "MANUAL", column.key(), before, level, why, version, actor.accountId());
        forget(template.id());
        return after(template, fresh(actor.clientId(), template.id()).orElseThrow(), actor.accountId());
    }

    /** Takes a manual mark off: the column goes back to what the file says. A reason is required and written to the history. */
    @Transactional
    public Outcome clear(Actor actor, UUID templateId, String columnKey, String reason) {
        Template template = managed(actor, templateId);
        String why = reasonOf(reason);
        TemplateColumn column = column(template, columnKey);
        Snapshot snapshot = ensure(template, actor.accountId());
        Row existing = snapshot.row(column.key());
        if (existing == null || !existing.manual()) {
            throw new WorkspaceException("requirements.nochange");
        }
        int version = store.bump(actor.clientId(), template.id(), actor.accountId());
        if (existing.fileLevel() == null && !existing.hasList()) {
            store.deleteRow(actor.clientId(), template.id(), column.key());
        } else {
            store.putRow(actor.clientId(), template.id(), new Row(column.key(), column.index(), existing.fileLevel(), Source.READ, existing.rawText(),
                    existing.fileLevel(), existing.matchedBy(), existing.definitionSheet(), false, existing.validValues(), existing.valuesSource(),
                    existing.valuesSheet(), null, false, null, actor.accountId(), clock.instant()));
        }
        store.event(actor.clientId(), template.id(), "CLEAR", column.key(), existing.level(), existing.fileLevel(), why, version, actor.accountId());
        forget(template.id());
        return after(template, fresh(actor.clientId(), template.id()).orElseThrow(), actor.accountId());
    }

    /** Confirms the marks carried from the previous version: the ones named, or all of them when {@code columnKeys} is null. Returns how many. No audit changes. */
    @Transactional
    public int confirm(Actor actor, UUID templateId, Collection<String> columnKeys) {
        Template template = managed(actor, templateId);
        Snapshot snapshot = fresh(actor.clientId(), template.id()).orElseThrow(() -> new WorkspaceException("requirements.none"));
        int done = 0;
        for (Row row : snapshot.rows().values()) {
            if (row.needsConfirm() && (columnKeys == null || columnKeys.contains(row.columnKey()))) {
                store.confirm(actor.clientId(), template.id(), row.columnKey());
                store.event(actor.clientId(), template.id(), "CONFIRM", row.columnKey(), row.level(), row.level(), row.reason(), snapshot.version(),
                        actor.accountId());
                done++;
            }
        }
        forget(template.id());
        return done;
    }

    // ------------------------------------------------------------------ helpers

    /** The snapshot of a template, read from its file first when it has none, so a manual mark always has a set to belong to. */
    private Snapshot ensure(Template template, UUID by) {
        Optional<Snapshot> existing = store.snapshot(template.clientId(), template.id());
        if (existing.isPresent()) {
            return existing.get();
        }
        return write(template, templates.fileBytes(template.clientId(), template.id()).orElse(null), Map.of(), 0, by, "READ");
    }

    /** The template, when the person sees its account and manages its templates; else the refusal (a hidden account is not there). */
    Template managed(Actor actor, UUID templateId) {
        Template template = templates.find(actor.clientId(), templateId).orElseThrow(() -> new WorkspaceException("template.unknown"));
        Optional<SellerAccount> account = access.account(actor, template.accountId());
        if (account.isEmpty()) {
            throw new WorkspaceException("template.unknown");
        }
        if (!access.canManage(actor, template.accountId())) {
            throw new WorkspaceException("forbidden");
        }
        if (!applies(template)) {
            throw new WorkspaceException("requirements.kind");
        }
        return template;
    }

    private static TemplateColumn column(Template template, String key) {
        return template.columns().stream().filter(c -> c.key().equals(key)).findFirst()
                .orElseThrow(() -> new WorkspaceException("requirements.column"));
    }

    static String reasonOf(String reason) {
        String why = reason == null ? "" : reason.strip();
        if (why.isEmpty()) {
            throw new WorkspaceException("requirements.reason");
        }
        if (why.length() > REASON_MAX) {
            throw new WorkspaceException("requirements.reason.long");
        }
        return why;
    }

    /** After a change: the audit of exactly the template's listings is queued and the person is told how many. */
    private Outcome after(Template template, Snapshot snapshot, UUID by) {
        List<UUID> ids = store.listingIds(template.clientId(), template.id());
        boolean queued = false;
        AuditStore store = audits.getIfAvailable();
        if (store != null && !ids.isEmpty()) {
            store.enqueue(template.clientId(), template.accountId(), Reason.RULESET, ids, by);
            queued = true;
        }
        return new Outcome(snapshot, ids.size(), queued);
    }

    /** The Amazon bulk templates of a client, oldest first, for the command line. */
    public List<Template> amazonTemplates(UUID clientId) {
        List<Template> all = new ArrayList<>();
        for (UUID id : store.amazonTemplateIds(clientId)) {
            templates.find(clientId, id).ifPresent(all::add);
        }
        return all;
    }
}
