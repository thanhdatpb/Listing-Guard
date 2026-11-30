package com.thanhdatpb.listingguard.api.workspace.bulk;

import com.thanhdatpb.listingguard.api.workspace.CellLocator;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceListings;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Template;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.WorkspaceException;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTemplates;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.Marketplace;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditModels.NewFinding;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditModels.StoredFinding;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditStore;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditTypes.Level;
import com.thanhdatpb.listingguard.api.workspace.audit.ListingAuditor;
import com.thanhdatpb.listingguard.api.workspace.bulk.BulkModels.CellChange;
import com.thanhdatpb.listingguard.api.workspace.bulk.BulkModels.Operation;
import com.thanhdatpb.listingguard.api.workspace.bulk.BulkModels.Plan;
import com.thanhdatpb.listingguard.api.workspace.bulk.BulkModels.PlanRow;
import com.thanhdatpb.listingguard.api.workspace.bulk.BulkModels.Request;
import com.thanhdatpb.listingguard.api.workspace.bulk.BulkModels.RowStatus;
import com.thanhdatpb.listingguard.api.workspace.bulk.BulkModels.Spec;
import com.thanhdatpb.listingguard.api.workspace.bulk.BulkModels.Target;
import com.thanhdatpb.listingguard.api.workspace.page.DraftChecker;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueEnabled;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueProperties;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueService;
import com.thanhdatpb.listingguard.api.workspace.review.ReviewModels.Unit;
import com.thanhdatpb.listingguard.api.workspace.review.ReviewTransitions;
import com.thanhdatpb.listingguard.core.finding.Finding;
import com.thanhdatpb.listingguard.core.finding.FixAction;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiConsumer;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * What a bulk operation would do (ADR-073 §5, §6): for each listing, the cells it changes, then the test of the new text in batches of at most
 * {@link DraftChecker#MAX_LISTINGS} through the same path as the test of unsaved text, with the project's rules and watchlist. Nothing is written. A set the
 * person may not change is left out and said; a column that names a listing is never written.
 */
@Service
@QueueEnabled
public class BulkPlanner {

    private static final int FIND_MAX = 300;
    private static final int VALUE_MAX = 2_000;

    private final WorkspaceAccess access;
    private final WorkspaceTemplates templates;
    private final DraftChecker checker;
    private final ListingAuditor auditor;
    private final AuditStore audits;
    private final CellLocator cells;
    private final ReviewTransitions transitions;
    private final QueueService queue;
    private final QueueProperties properties;
    private final TransactionTemplate transaction;
    private final WorkspaceListings listings;

    public BulkPlanner(WorkspaceAccess access, WorkspaceTemplates templates, DraftChecker checker, ListingAuditor auditor, AuditStore audits, CellLocator cells,
                       ReviewTransitions transitions, QueueService queue, QueueProperties properties, WorkspaceListings listings,
                       PlatformTransactionManager manager) {
        this.listings = listings;
        this.access = access;
        this.templates = templates;
        this.checker = checker;
        this.auditor = auditor;
        this.audits = audits;
        this.cells = cells;
        this.transitions = transitions;
        this.queue = queue;
        this.properties = properties;
        this.transaction = new TransactionTemplate(manager);
    }

    /** Refuses an operation that says too little, or too much, before any listing is read. */
    public static void validate(Request request) {
        Spec spec = request.spec();
        if (spec.operation() == null) {
            throw new WorkspaceException("bulk.operation");
        }
        switch (spec.operation()) {
            case REPLACE, DELETE -> {
                if (spec.find() == null || spec.find().isBlank() || spec.find().strip().length() > FIND_MAX) {
                    throw new WorkspaceException("bulk.find");
                }
                if (spec.operation() == Operation.REPLACE && (spec.replacement() == null || spec.replacement().isBlank() || spec.replacement().length() > VALUE_MAX)) {
                    throw new WorkspaceException("bulk.replacement");
                }
                if (spec.columns().isEmpty() && request.groupKind() == null) {
                    throw new WorkspaceException("bulk.columns");
                }
            }
            case FILL -> {
                if (spec.column() == null || spec.column().isBlank()) {
                    throw new WorkspaceException("bulk.column");
                }
                if (spec.replacement() == null || spec.replacement().isBlank() || spec.replacement().length() > VALUE_MAX) {
                    throw new WorkspaceException("bulk.value");
                }
            }
            case SUGGESTION -> {
                if (spec.ruleId() == null || spec.ruleId().isBlank()) {
                    throw new WorkspaceException("bulk.rule");
                }
            }
        }
        if (request.targets().isEmpty()) {
            throw new WorkspaceException("bulk.empty");
        }
    }

    /** One listing on its way through the plan: its set, whether the person may change it, and what the operation does to its columns. */
    private record Work(Listing listing, SellerAccount account, Template template, Unit unit, boolean allowed, Map<String, String> typed, List<CellChange> changes,
                        String reason) {
    }

    /**
     * Makes the plan. The listings must be of the request's project and visible to the person; at most {@code preview-max-listings}.
     *
     * @param progress told (done, total) as listings are tested
     * @throws WorkspaceException {@code bulk.too_many} and the codes of {@link #validate}
     */
    public Plan plan(Actor actor, Request request, BiConsumer<Integer, Integer> progress) {
        validate(request);
        Map<UUID, Target> wanted = new LinkedHashMap<>();
        request.targets().forEach(target -> wanted.merge(target.listingId(), target, (a, b) -> {
            Set<String> fields = new LinkedHashSet<>(a.fields());
            fields.addAll(b.fields());
            return new Target(a.listingId(), fields);
        }));
        if (wanted.size() > properties.previewMaxListings()) {
            throw new WorkspaceException("bulk.too_many");
        }
        List<Work> work = transaction.execute(status -> prepare(actor, request, wanted));
        int total = work.size();
        List<PlanRow> rows = new ArrayList<>(total);
        List<Work> changing = new ArrayList<>();
        for (Work one : work) {
            if (!one.allowed()) {
                rows.add(row(one, RowStatus.FORBIDDEN, "bulk.fix.reason.forbidden", null, List.of(), false));
            } else if (one.typed().isEmpty()) {
                rows.add(row(one, RowStatus.SAME, one.reason() == null ? "bulk.fix.reason.nomatch" : one.reason(), null, List.of(), false));
            } else {
                changing.add(one);
            }
        }
        int done = rows.size();
        progress.accept(done, total);
        DraftChecker.Envs envs = new DraftChecker.Envs();
        for (int from = 0; from < changing.size(); from += DraftChecker.MAX_LISTINGS) {
            List<Work> batch = changing.subList(from, Math.min(changing.size(), from + DraftChecker.MAX_LISTINGS));
            rows.addAll(transaction.execute(status -> test(actor.clientId(), batch, envs)));
            done += batch.size();
            progress.accept(done, total);
        }
        rows.sort(Comparator.comparing(PlanRow::accountName, String.CASE_INSENSITIVE_ORDER).thenComparing(PlanRow::family)
                .thenComparing(row -> !row.parent()).thenComparing(PlanRow::sku));
        return new Plan(request, rows, queue.reviewRequired(actor, request.projectId()));
    }

    private List<Work> prepare(Actor actor, Request request, Map<UUID, Target> wanted) {
        Map<UUID, Listing> found = access.listings(actor, wanted.keySet());
        Map<UUID, SellerAccount> accounts = new HashMap<>();
        Map<UUID, Template> templateOf = new HashMap<>();
        Map<String, Unit> units = new HashMap<>();
        DraftChecker.Envs envs = new DraftChecker.Envs();
        List<Work> work = new ArrayList<>();
        for (Target target : wanted.values()) {
            Listing listing = found.get(target.listingId());
            if (listing == null) {
                continue;
            }
            SellerAccount account = accounts.computeIfAbsent(listing.accountId(), id -> access.account(actor, id).orElse(null));
            if (account == null || !request.projectId().equals(account.projectId())) {
                continue;
            }
            Template template = templateOf.computeIfAbsent(listing.templateId(),
                    id -> templates.find(actor.clientId(), id).orElseThrow(() -> new WorkspaceException("template.none")));
            String key = account.marketplace() == Marketplace.AMAZON && listing.parentSku() != null ? listing.parentSku() : listing.sku();
            Unit unit = units.computeIfAbsent(account.id() + "|" + key, k -> transitions.unitOf(listing).orElse(null));
            UUID owner = unit == null || unit.root() == null ? listing.ownerAccountId() : unit.root().ownerAccountId();
            boolean allowed = access.canEdit(actor, listing.accountId(), owner) && access.canEdit(actor, listing.accountId(), listing.ownerAccountId());
            Map<String, String> typed = new LinkedHashMap<>();
            List<CellChange> changes = new ArrayList<>();
            String reason = allowed ? change(actor.clientId(), request.spec(), target, listing, account, template, envs, typed, changes) : null;
            work.add(new Work(listing, account, template, unit, allowed, typed, changes, reason));
        }
        return work;
    }

    /** Puts what the operation changes into {@code typed} and {@code changes}; returns a code when it changes nothing for a reason worth saying. */
    private String change(UUID clientId, Spec spec, Target target, Listing listing, SellerAccount account, Template template, DraftChecker.Envs envs,
                          Map<String, String> typed, List<CellChange> changes) {
        Map<String, String> data = listing.data();
        Map<String, String> working = new LinkedHashMap<>(data);
        Map<String, String> headers = new LinkedHashMap<>();
        String reason = null;
        Marketplace marketplace = account.marketplace();
        if (spec.operation() == Operation.FILL) {
            CellLocator.Cell cell = cells.column(template, spec.column()).orElse(null);
            if (cell == null) {
                return "bulk.fix.reason.nocolumn";
            }
            if (!cells.editable(marketplace, template, data, cell.key())) {
                return "bulk.fix.reason.protected";
            }
            if (!data.getOrDefault(cell.key(), "").isBlank()) {
                return "bulk.fix.reason.filled";
            }
            working.put(cell.key(), spec.replacement().strip());
            headers.put(cell.key(), cell.header());
        } else if (spec.operation() == Operation.SUGGESTION) {
            ListingAuditor.Env env = checker.env(clientId, account, template, envs);
            List<Finding> fixes = new ArrayList<>(auditor.verifiedFixes(env, listing, spec.ruleId()));
            if (!target.fields().isEmpty()) {
                fixes.removeIf(fix -> !target.fields().contains(fix.field()));
            }
            // from the last entry of a list to the first, so removing one does not move another before it is changed
            fixes.sort(Comparator.comparingInt((Finding fix) -> index(fix.field())).reversed());
            for (Finding fix : fixes) {
                List<CellLocator.Cell> found = cells.locate(marketplace, template, working, fix.field());
                if (found.size() != 1 || !cells.editable(marketplace, template, data, found.get(0).key())) {
                    continue;
                }
                CellLocator.Cell cell = found.get(0);
                String text = cell.textIn(working).strip();
                if (fix.value() != null && !text.equals(fix.value().strip())) {
                    continue;
                }
                working.put(cell.key(), fix.fix().action() == FixAction.REMOVE ? cell.without(working) : cell.put(working, fix.fix().proposedValue()));
                headers.put(cell.key(), cell.header());
            }
            if (headers.isEmpty()) {
                reason = "bulk.fix.reason.nofix";
            }
        } else {
            List<CellLocator.Cell> where = new ArrayList<>();
            if (spec.columns().isEmpty()) {
                for (String field : target.fields()) {
                    where.addAll(cells.locate(marketplace, template, data, field));
                }
                if (where.isEmpty()) {
                    return "bulk.fix.reason.nocell";
                }
            } else {
                spec.columns().forEach(column -> cells.column(template, column).ifPresent(where::add));
            }
            PhraseEdit.Options options = new PhraseEdit.Options(spec.find(), spec.operation() == Operation.DELETE ? "" : spec.replacement(), spec.wholeWord(),
                    spec.ignoreCase());
            Set<String> seen = new HashSet<>();
            List<CellLocator.Cell> ordered = new ArrayList<>(where);
            ordered.sort(Comparator.comparingInt(CellLocator.Cell::part).reversed());
            for (CellLocator.Cell cell : ordered) {
                if (!seen.add(cell.key() + "|" + cell.part()) || !cells.editable(marketplace, template, data, cell.key())) {
                    continue;
                }
                PhraseEdit.Result edited = PhraseEdit.apply(cell.textIn(working), options);
                if (edited.matches() == 0) {
                    continue;
                }
                working.put(cell.key(), !cell.whole() && edited.text().isBlank() ? cell.without(working) : cell.put(working, edited.text()));
                headers.put(cell.key(), cell.header());
            }
        }
        // in the order of the template, so the preview reads like the sheet
        template.columns().stream().map(column -> column.key()).filter(headers::containsKey).forEach(key -> add(key, headers.get(key), data, working, typed, changes));
        headers.keySet().stream().filter(key -> !typed.containsKey(key)).forEach(key -> add(key, headers.get(key), data, working, typed, changes));
        return changes.isEmpty() ? reason : null;
    }

    private static int index(String field) {
        int bracket = field.indexOf('[');
        if (bracket < 0 || !field.endsWith("]")) {
            return -1;
        }
        try {
            return Integer.parseInt(field.substring(bracket + 1, field.length() - 1));
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private static void add(String key, String header, Map<String, String> data, Map<String, String> working, Map<String, String> typed, List<CellChange> changes) {
        String before = data.getOrDefault(key, "");
        String after = working.getOrDefault(key, "");
        if (!before.equals(after) && !typed.containsKey(key)) {
            typed.put(key, after);
            changes.add(new CellChange(key, header, before, after));
        }
    }

    private List<PlanRow> test(UUID clientId, List<Work> batch, DraftChecker.Envs envs) {
        List<DraftChecker.Item> items = checker.evaluate(clientId, batch.stream()
                .map(w -> new DraftChecker.Prepared(w.listing(), w.account(), w.template(), w.typed())).toList(), envs);
        Map<UUID, List<StoredFinding>> stored = audits.findingsOf(clientId, batch.stream().map(w -> w.listing().id()).toList());
        Map<UUID, WorkspaceListings.Marks> marks = listings.marks(clientId, batch.stream().map(w -> w.listing().id()).toList());
        List<PlanRow> rows = new ArrayList<>(batch.size());
        for (int i = 0; i < batch.size(); i++) {
            Work one = batch.get(i);
            DraftChecker.Item item = items.get(i);
            if (!item.valid()) {
                rows.add(row(one, RowStatus.INVALID, item.errorCode(), null, List.of(), false));
                continue;
            }
            Set<String> known = new HashSet<>();
            stored.getOrDefault(one.listing().id(), List.of()).forEach(f -> known.add(f.identity()));
            List<NewFinding> shown = item.findings().stream().filter(f -> f.level() != Level.INFO).toList();
            List<NewFinding> fresh = shown.stream().filter(f -> !known.contains(f.identity())).toList();
            WorkspaceListings.Marks mark = marks.get(one.listing().id());
            rows.add(row(one, RowStatus.CHANGE, null, item, fresh, mark != null && mark.exportedHash() != null));
        }
        return rows;
    }

    private static PlanRow row(Work one, RowStatus status, String reason, DraftChecker.Item item, List<NewFinding> fresh, boolean exported) {
        Listing listing = one.listing();
        Listing root = one.unit() == null ? null : one.unit().root();
        String family = one.unit() == null ? listing.sku() : one.unit().key();
        int errors = item == null ? 0 : (int) item.findings().stream().filter(f -> f.level().weight() == 3).count();
        int warnings = item == null ? 0 : (int) item.findings().stream().filter(f -> f.level().weight() == 2).count();
        int remaining = item == null ? 0 : (int) item.findings().stream().filter(f -> f.level() != Level.INFO).count();
        return new PlanRow(listing.id(), listing.accountId(), one.account().name(), listing.sku(), family, root == null ? listing.id() : root.id(),
                root == null ? listing.status() : root.status(), root == null ? listing.ownerAccountId() : root.ownerAccountId(),
                root != null && root.id().equals(listing.id()) && one.unit().members().size() > 1, listing.version(), listing.contentHash(), exported,
                Map.copyOf(one.typed()), List.copyOf(one.changes()), status, reason, item == null ? null : item.state(), errors, warnings, remaining,
                List.copyOf(fresh));
    }
}
