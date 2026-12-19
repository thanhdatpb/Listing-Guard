package com.thanhdatpb.listingguard.api.workspace.family;

import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccounts;
import com.thanhdatpb.listingguard.api.workspace.ChangedCells;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceExports;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceExports.FamilyMode;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceExports.Kind;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceExports.Medium;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceListings;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceListings.Marks;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Template;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.WorkspaceException;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTemplates;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.Marketplace;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditModels.AuditView;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditStore;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyChanges.RowChange;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyModels.Family;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectPermissions.Operation;
import com.thanhdatpb.listingguard.workspace.sheets.TextEncoding;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The export of whole sets by scope (ADR-070 §4): the rows of one or several sets of one Amazon account, chosen by what the person wants: (a) the whole set, (b) only
 * the children that are new or were changed since the last export (the hash of that export, ADR-064), or (c) only the children that have an error or a warning now, or
 * were edited after they were exported. The parent row goes with them unless the person says no; stopped children go as a row of the operation "delete" when the
 * person asks and the template has the column for it. The gate is the one of {@link WorkspaceExports} and it is asked of the rows that go, not of the set; the rows
 * leave through {@link WorkspaceListings#exportRow}, which gives exactly those rows the hash of this export.
 *
 * <p>The chosen rows are worked out here and handed to {@link WorkspaceExports} as the list of listings of an ordinary export (bulk file, text, or text for a
 * sheet; or the Amazon Custom rows of the same SKUs), so the files, the checks of values and the export log are the ones of ADR-063. A set that was never exported has
 * no "since the last export": all of its rows are new. Nothing here is written to a log: ids and counts.
 */
@Service
@VariationsEnabled
public class FamilyExports {

    private static final Logger log = LoggerFactory.getLogger(FamilyExports.class);
    /** The most sets one export takes. */
    public static final int MAX_FAMILIES = 200;
    /** The value a stopped child is exported with when the person gave none (unverified: ADR-070 §4). */
    public static final String DEFAULT_DELETE = "Delete";

    /** Which rows of the sets go. */
    public enum Scope {
        WHOLE, CHANGED, FINDINGS
    }

    /** Why a row is in the file. */
    public enum Why {
        WHOLE, NEW, CHANGED, STOPPED, ISSUE, PARENT
    }

    /**
     * What the person chose. {@code updateValue} is the text of the operation column of the rows that stay (blank: each row keeps its own); {@code deleteValue} the one of
     * the stopped rows.
     */
    public record Options(Scope scope, boolean withParent, boolean withStopped, String updateValue, String deleteValue, Kind kind, Medium medium, TextEncoding encoding,
                          boolean withHeader, boolean escapeFormulas, boolean checkValues, UUID templateId, boolean changedCellsOnly) {

        /** Every column of every row (the export of before ADR-101). */
        public Options(Scope scope, boolean withParent, boolean withStopped, String updateValue, String deleteValue, Kind kind, Medium medium,
                       TextEncoding encoding, boolean withHeader, boolean escapeFormulas, boolean checkValues, UUID templateId) {
            this(scope, withParent, withStopped, updateValue, deleteValue, kind, medium, encoding, withHeader, escapeFormulas, checkValues, templateId, false);
        }

        public Options {
            scope = scope == null ? Scope.CHANGED : scope;
            kind = kind == null ? Kind.BULK : kind;
            updateValue = updateValue == null ? "" : updateValue.strip();
            deleteValue = deleteValue == null || deleteValue.isBlank() ? DEFAULT_DELETE : deleteValue.strip();
        }

        public static Options defaults() {
            return new Options(Scope.CHANGED, true, false, "", "", Kind.BULK, null, null, false, false, false, null);
        }

        public Options with(Scope other) {
            return new Options(other, withParent, withStopped, updateValue, deleteValue, kind, medium, encoding, withHeader, escapeFormulas, checkValues, templateId,
                    changedCellsOnly);
        }
    }

    /** One row of the file: the listing, which set it is in, and why it goes. */
    public record Row(UUID id, String sku, String title, String familyKey, UUID rootId, Why why, boolean parent) {
    }

    /**
     * What "only the changed cells" (ADR-101) would write. {@code onlyChanged} rows carry their keys, the required columns and what differs; {@code fresh} rows were
     * never exported and go in full with their own operation; the rows of {@code noVersion} go in full because the version of their last export is not in the history;
     * {@code cleared} cells were emptied since then and stay blank, so the marketplace keeps the old value.
     */
    public record Cells(int onlyChanged, int fresh, List<String> noVersion, int cleared) {
    }

    /**
     * What the dialog shows: the rows for each scope (their number is next to the choice), the rows of the chosen scope, the preview of the export they make, and what
     * is missing. {@code operationColumn} is whether the template has a column given the standard field {@code operation}.
     */
    public record Plan(SellerAccount account, List<Family> families, Map<Scope, Integer> counts, List<Row> rows, WorkspaceExports.Preview preview,
                       boolean operationColumn, int stoppedPending, int neverExported, List<String> problems, Map<UUID, UUID> rootOf, String partialValue,
                       Cells cells, FamilyMode mode) {

        public boolean canExport() {
            return problems.isEmpty() && preview != null && preview.canExport();
        }

        public int selected() {
            return rows.size();
        }
    }

    private final WorkspaceAccess access;
    private final WorkspaceAccounts accounts;
    private final WorkspaceTemplates templates;
    private final WorkspaceListings listings;
    private final WorkspaceExports exports;
    private final FamilyService families;
    private final ObjectProvider<AuditStore> auditStore;

    public FamilyExports(WorkspaceAccess access, WorkspaceAccounts accounts, WorkspaceTemplates templates, WorkspaceListings listings, WorkspaceExports exports,
                         FamilyService families, ObjectProvider<AuditStore> auditStore) {
        this.access = access;
        this.accounts = accounts;
        this.templates = templates;
        this.listings = listings;
        this.exports = exports;
        this.families = families;
        this.auditStore = auditStore;
    }

    // ------------------------------------------------------------------ the sets

    /** The sets of these listings (any member names its set), in the order given, without repeats. All in one account, or {@code export.accounts}. */
    public List<Family> familiesOf(Actor actor, List<UUID> memberIds) {
        List<Family> found = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (UUID id : memberIds) {
            Family family = families.family(actor, id).orElseGet(() -> single(actor, id));
            if (family != null && seen.add(family.accountId() + "/" + family.parentSku())) {
                found.add(family);
            }
        }
        if (found.size() > MAX_FAMILIES) {
            throw new WorkspaceException("export.too_many");
        }
        if (found.stream().map(Family::accountId).distinct().count() > 1) {
            throw new WorkspaceException("export.accounts");
        }
        if (found.isEmpty()) {
            throw new WorkspaceException("listing.unknown");
        }
        return found;
    }

    /** An Amazon listing that is not in a set is a set of one (its own row, no children); anything else, or a listing the person does not see, is no set. */
    private Family single(Actor actor, UUID id) {
        Listing listing = access.listing(actor, id).orElse(null);
        if (listing == null) {
            return null;
        }
        SellerAccount account = accounts.find(actor.clientId(), listing.accountId()).orElse(null);
        return account == null || account.marketplace() != Marketplace.AMAZON ? null : new Family(listing.accountId(), listing.sku(), listing, List.of());
    }

    // ------------------------------------------------------------------ the rows of a scope

    /** The rows a scope chooses in a set. Pure of the database: it reads the marks and the audit views it is given. */
    static List<Row> select(Family family, Map<UUID, Marks> marks, Map<UUID, AuditView> audits, Options options) {
        List<Row> rows = new ArrayList<>();
        boolean neverExported = family.members().stream().noneMatch(m -> FamilyChanges.exportedBefore(marks.get(m.id())));
        UUID root = family.rootId();
        boolean any = false;
        for (Listing child : family.children()) {
            Marks mark = marks.get(child.id());
            RowChange change = FamilyChanges.classify(mark);
            boolean stopped = mark != null && mark.discontinuedAt() != null;
            if (stopped) {
                if (options.withStopped() && change == RowChange.STOPPED && options.kind() == Kind.BULK) {
                    rows.add(new Row(child.id(), child.sku(), child.title(), family.parentSku(), root, Why.STOPPED, false));
                    any = true;
                }
                continue;
            }
            Why why = switch (options.scope()) {
                case WHOLE -> Why.WHOLE;
                case CHANGED -> change == RowChange.NEW || neverExported && change == null ? Why.NEW : change == RowChange.CHANGED ? Why.CHANGED : null;
                case FINDINGS -> hasIssue(audits.get(child.id())) ? Why.ISSUE : change == RowChange.CHANGED ? Why.CHANGED : null;
            };
            if (why != null) {
                rows.add(new Row(child.id(), child.sku(), child.title(), family.parentSku(), root, why, false));
                any = true;
            }
        }
        Listing parent = family.parent();
        if (parent != null && family.children().isEmpty()) {
            // a listing that stands alone is its own row: "with the parent" does not apply to it
            Marks mark = marks.get(parent.id());
            RowChange change = FamilyChanges.classify(mark);
            Why why = switch (options.scope()) {
                case WHOLE -> Why.WHOLE;
                case CHANGED -> change == RowChange.CHANGED ? Why.CHANGED : change == RowChange.NEW || neverExported ? Why.NEW : null;
                case FINDINGS -> hasIssue(audits.get(parent.id())) ? Why.ISSUE : change == RowChange.CHANGED ? Why.CHANGED : null;
            };
            if (why != null) {
                rows.add(new Row(parent.id(), parent.sku(), parent.title(), family.parentSku(), root, why, false));
            }
            return rows;
        }
        if (parent != null && options.withParent()) {
            Marks mark = marks.get(parent.id());
            RowChange change = FamilyChanges.classify(mark);
            Why why = change == RowChange.CHANGED ? Why.CHANGED : change == RowChange.NEW ? Why.NEW : null;
            if (options.scope() == Scope.WHOLE || any || why != null) {
                rows.add(0, new Row(parent.id(), parent.sku(), parent.title(), family.parentSku(), root, why != null ? why : Why.PARENT, true));
            }
        }
        return rows;
    }

    /** The rows that leave as "delete": stopped children, in a bulk file only. */
    private static Set<UUID> removals(List<Row> rows) {
        return rows.stream().filter(r -> r.why() == Why.STOPPED).map(Row::id).collect(java.util.stream.Collectors.toSet());
    }

    private static boolean hasIssue(AuditView view) {
        return view != null && (view.errorCount() > 0 || view.warningCount() > 0 || view.newCount() > 0);
    }

    // ------------------------------------------------------------------ the plan

    /** What the export of these sets would do with these options. Nothing is written. */
    public Plan plan(Actor actor, List<UUID> memberIds, Options options) {
        return planOf(actor, familiesOf(actor, memberIds), options);
    }

    private Plan planOf(Actor actor, List<Family> sets, Options options) {
        UUID accountId = sets.get(0).accountId();
        SellerAccount account = accounts.find(actor.clientId(), accountId).orElseThrow(() -> new WorkspaceException("account.unknown"));
        if (account.marketplace() != Marketplace.AMAZON) {
            throw new WorkspaceException("export.etsy");
        }
        List<UUID> all = new ArrayList<>();
        sets.forEach(f -> f.members().forEach(m -> all.add(m.id())));
        Map<UUID, Marks> marks = listings.marks(actor.clientId(), all);
        AuditStore audit = auditStore.getIfAvailable();
        Map<UUID, AuditView> audits = audit == null ? Map.of() : audit.views(actor.clientId(), all);
        Map<Scope, Integer> counts = new EnumMap<>(Scope.class);
        for (Scope scope : Scope.values()) {
            int n = 0;
            for (Family family : sets) {
                n += select(family, marks, audits, options.with(scope)).size();
            }
            counts.put(scope, n);
        }
        List<Row> rows = new ArrayList<>();
        int neverExported = 0;
        int stoppedPending = 0;
        Map<UUID, UUID> rootOf = new LinkedHashMap<>();
        for (Family family : sets) {
            rows.addAll(select(family, marks, audits, options));
            family.members().forEach(m -> rootOf.put(m.id(), family.rootId()));
            if (family.members().stream().noneMatch(m -> FamilyChanges.exportedBefore(marks.get(m.id())))) {
                neverExported++;
            }
            stoppedPending += (int) family.children().stream().filter(c -> FamilyChanges.classify(marks.get(c.id())) == RowChange.STOPPED).count();
        }
        // the column of the operation: every template version the rows use must have one, or the rows that carry a value cannot be written
        boolean operationColumn = true;
        Map<UUID, Template> byTemplate = new LinkedHashMap<>();
        for (Family family : sets) {
            for (Listing m : family.members()) {
                byTemplate.computeIfAbsent(m.templateId(), id -> templates.find(actor.clientId(), id).orElse(null));
            }
        }
        for (Template t : byTemplate.values()) {
            if (t != null && WorkspaceExports.operationKey(t) == null) {
                operationColumn = false;
            }
        }
        List<String> problems = new ArrayList<>();
        if (options.withStopped() && !operationColumn && options.kind() == Kind.BULK) {
            problems.add("operation.nocolumn");
        }
        // a partial update is offered only for "new or changed" rows, and only when every template says the value in its own list
        boolean partialScope = options.kind() == Kind.BULK && options.scope() == Scope.CHANGED && !byTemplate.isEmpty();
        Map<UUID, WorkspaceExports.PartialUpdate> partial = new LinkedHashMap<>();
        if (partialScope) {
            byTemplate.forEach((id, template) -> {
                WorkspaceExports.PartialUpdate found = template == null ? null : exports.partialUpdate(actor.clientId(), template);
                if (found != null) {
                    partial.put(id, found);
                }
            });
        }
        String partialValue = partialScope && partial.size() == byTemplate.size() ? partial.values().iterator().next().value() : null;
        boolean changedOnly = options.changedCellsOnly() && partialScope;
        if (changedOnly && partialValue == null) {
            problems.add("changedcells.unavailable");
            changedOnly = false;
        } else if (changedOnly && !options.updateValue().isEmpty()
                && partial.values().stream().anyMatch(p -> !p.value().equalsIgnoreCase(options.updateValue()))) {
            problems.add("changedcells.value");
            changedOnly = false;
        }
        Map<UUID, Listing> byId = new LinkedHashMap<>();
        sets.forEach(f -> f.members().forEach(m -> byId.put(m.id(), m)));
        Map<UUID, List<WorkspaceListings.Past>> pasts = changedOnly ? listings.pasts(actor.clientId(), rows.stream().map(Row::id).toList()) : Map.of();
        Map<UUID, String> actions = new LinkedHashMap<>();
        Map<UUID, Set<String>> keep = new LinkedHashMap<>();
        int onlyChanged = 0;
        int fresh = 0;
        int cleared = 0;
        List<String> noVersion = new ArrayList<>();
        for (Row row : rows) {
            if (row.why() == Why.STOPPED) {
                actions.put(row.id(), options.deleteValue());
            } else if (!changedOnly) {
                if (!options.updateValue().isEmpty()) {
                    actions.put(row.id(), options.updateValue());
                }
            } else if (!FamilyChanges.exportedBefore(marks.get(row.id()))) {
                // the marketplace does not have the row yet: a partial update has nothing to change, so it goes in full with its own operation
                fresh++;
            } else {
                Listing listing = byId.get(row.id());
                Template template = byTemplate.get(listing.templateId());
                WorkspaceExports.PartialUpdate how = partial.get(listing.templateId());
                actions.put(row.id(), how.value());
                WorkspaceListings.Past version = FamilyDiffs.find(pasts.getOrDefault(row.id(), List.of()), marks.get(row.id()).exportedHash(), listing.role());
                if (version == null) {
                    noVersion.add(row.sku());
                    continue;
                }
                Set<String> changed = ChangedCells.changed(template, listing.data(), version.data());
                cleared += ChangedCells.cleared(changed, listing.data());
                Set<String> columns = new LinkedHashSet<>(how.always());
                columns.addAll(changed);
                keep.put(row.id(), columns);
                onlyChanged++;
            }
        }
        FamilyMode mode = new FamilyMode(options.kind() == Kind.BULK ? actions : Map.of(), removals(rows), options.scope().name(), keep);
        WorkspaceExports.Preview preview = null;
        if (!rows.isEmpty()) {
            WorkspaceExports.Request request = new WorkspaceExports.Request(accountId, options.kind(), options.medium(), options.encoding(), options.templateId(),
                    rows.stream().map(Row::id).toList(), options.checkValues(), options.withHeader(), null, options.escapeFormulas(), mode);
            preview = exports.preview(actor, request);
        }
        if (rows.isEmpty()) {
            problems.add("none");
        }
        return new Plan(account, sets, counts, List.copyOf(rows), preview, operationColumn, stoppedPending, neverExported, List.copyOf(problems), rootOf,
                partialValue, changedOnly ? new Cells(onlyChanged, fresh, List.copyOf(noVersion), cleared) : null, mode);
    }

    /** Whether the person may export from the account at all (the dialog shows the button only then; the rows are checked one by one in the plan). */
    public boolean mayExport(Actor actor, UUID accountId, UUID responsible) {
        return access.can(actor, Operation.EXPORT, accountId, responsible);
    }

    // ------------------------------------------------------------------ the export

    /**
     * Makes the export of the chosen rows: the plan is made again under the lock of the account, and if the number of rows that go is not the one the person confirmed
     * nothing is written ({@code export.changed}). The rows that go are the ones of the preview ({@link WorkspaceExports} holds the others back), and each gets the hash
     * of this export; the log of exports of ADR-063 says how many.
     */
    @Transactional
    public WorkspaceExports.Result export(Actor actor, List<UUID> memberIds, Options options, int confirmed) {
        List<Family> sets = familiesOf(actor, memberIds);
        listings.lockAccount(sets.get(0).accountId());
        // the sets are read again under the lock, a listing that stands alone too (it is a set of one)
        List<Family> fresh = familiesOf(actor, sets.stream().map(Family::rootId).toList());
        Plan plan = planOf(actor, fresh, options);
        if (!plan.canExport()) {
            throw new WorkspaceException("export.blocked");
        }
        if (plan.preview().exportable() != confirmed) {
            throw new WorkspaceException("export.changed");
        }
        WorkspaceExports.Request request = new WorkspaceExports.Request(plan.account().id(), options.kind(), options.medium(), options.encoding(), options.templateId(),
                plan.rows().stream().map(Row::id).toList(), options.checkValues(), options.withHeader(), confirmed, options.escapeFormulas(), plan.mode());
        WorkspaceExports.Result result = exports.export(actor, request);
        log.info("Export of {} set(s) of account {} of client {} by account {}: {} row(s), scope {}", fresh.size(), plan.account().id(), actor.clientId(),
                actor.accountId(), result.exported(), options.scope());
        return result;
    }
}
