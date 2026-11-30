package com.thanhdatpb.listingguard.api.workspace.family;

import com.thanhdatpb.listingguard.api.workspace.ListingEditor;
import com.thanhdatpb.listingguard.api.workspace.ListingImportService;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccounts;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceListings;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Template;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.WorkspaceException;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTemplates;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ListingStatus;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyModels.Family;
import com.thanhdatpb.listingguard.api.workspace.page.DraftChecker;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectPermissions.Operation;
import com.thanhdatpb.listingguard.api.workspace.sku.SkuPatterns;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Children added to a set that already exists, and children that are stopped (ADR-070 §3). Adding is three steps and the first two ask nothing of the database that
 * they could write: (1) a sample child to copy; (2) the column that tells the new children apart and the values for it, one for each line; (3) a preview of the children
 * to be made with their SKUs from the pattern of the project, their titles from a template of the columns, and what the test of unsaved text says of each. The write is
 * one transaction under the lock of the account: the SKUs are checked against the account once more, the children are written like a clone (a draft of the set's
 * person, or the status of the set when it was posted already), marked as added, tied to one save of the family, and the audit is told. A set that was "ready to export"
 * goes back to a draft as a whole: what was approved is not what is there now. A child is never deleted: stopping marks it and the next export of the set can say so.
 */
@Service
@VariationsEnabled
public class FamilyVariations {

    private static final Logger log = LoggerFactory.getLogger(FamilyVariations.class);
    /** A set holds a parent and up to this many children (the figure of the seller, ADR-069 §6). */
    public static final int MAX_CHILDREN = 65;
    /** The problems a new child can have (the codes of {@code workspace.variations.problem.<code>}), for the page that words them. */
    public static final List<String> PROBLEM_CODES = List.of("sku.empty", "sku.long", "sku.taken", "sku.repeated", "value.too_long", "mapping.sku.required");
    /** The columns of the sample a person is shown in step 1. */
    static final int SAMPLE_COLUMNS = 12;

    /** One column of the sample a person is shown: header and value. */
    public record Cell(String header, String value) {
    }

    public record Sample(UUID id, String sku, List<Cell> cells) {
    }

    /** A column that can tell the new children apart: not the SKU, not the parent, not a person responsible. */
    public record VariationColumn(String key, String header, String target, String sampleValue) {
    }

    /** What the pasted values came to: how many lines hold a usable value, how many repeat a child of the set, repeat each other, or are empty. */
    public record Values(List<String> usable, int blank, List<String> existing, List<String> repeated) {

        public int lines() {
            return usable.size() + blank + existing.size() + repeated.size();
        }
    }

    /** One child the step 3 shows. {@code problems} are codes of {@code workspace.variations.problem.<code>}. */
    public record NewChild(int index, String sku, String value, String title, boolean skuFromPattern, List<String> problems, DraftChecker.Item check) {
    }

    /** The whole of steps 2 and 3. */
    public record Plan(Family family, SellerAccount account, Template template, Sample sample, VariationColumn column, Values values, List<NewChild> children,
                       List<String> problems, String titleTemplate, String titleKey, List<FamilyOps.Problem> titleProblems, boolean patternSkus,
                       int existingChildren) {

        public boolean canCreate() {
            return problems.isEmpty() && !children.isEmpty() && children.stream().allMatch(c -> c.problems().isEmpty());
        }
    }

    /** What the person asked for in steps 1 to 3. {@code skus} are the SKUs typed over the ones of the pattern (by index). */
    public record Request(UUID rootId, UUID sampleId, String columnKey, String pasted, String titleTemplate, Map<Integer, String> skus) {

        public Request {
            skus = skus == null ? Map.of() : Map.copyOf(skus);
        }
    }

    public record Created(UUID saveId, int created, boolean revertedToDraft, List<UUID> ids) {
    }

    private final WorkspaceAccess access;
    private final WorkspaceAccounts accounts;
    private final WorkspaceTemplates templates;
    private final WorkspaceListings listings;
    private final ListingEditor editor;
    private final FamilyService families;
    private final WorkspaceFamilies store;
    private final SkuPatterns patterns;
    private final VariationProperties properties;
    private final ObjectProvider<DraftChecker> checker;

    /** The review (ADR-072); null while it is off, and then nothing here asks anything of it. */
    private org.springframework.beans.factory.ObjectProvider<com.thanhdatpb.listingguard.api.workspace.ReviewHooks> reviewProvider;

    /** Looked up when it is used, not when the bean is made: the review uses this class, so a plain reference would be a circle. */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setReview(org.springframework.beans.factory.ObjectProvider<com.thanhdatpb.listingguard.api.workspace.ReviewHooks> review) {
        this.reviewProvider = review;
    }

    /** The review when the listings of this account are reviewed, else null. */
    private com.thanhdatpb.listingguard.api.workspace.ReviewHooks reviewOf(Actor actor, UUID accountId) {
        com.thanhdatpb.listingguard.api.workspace.ReviewHooks review = reviewProvider == null ? null : reviewProvider.getIfAvailable();
        return review != null && review.required(actor, accountId) ? review : null;
    }

    public FamilyVariations(WorkspaceAccess access, WorkspaceAccounts accounts, WorkspaceTemplates templates, WorkspaceListings listings, ListingEditor editor,
                            FamilyService families, WorkspaceFamilies store, SkuPatterns patterns, VariationProperties properties, ObjectProvider<DraftChecker> checker) {
        this.access = access;
        this.accounts = accounts;
        this.templates = templates;
        this.listings = listings;
        this.editor = editor;
        this.families = families;
        this.store = store;
        this.patterns = patterns;
        this.properties = properties;
        this.checker = checker;
    }

    // ------------------------------------------------------------------ step 1: the sample

    private Family familyOf(Actor actor, UUID rootId) {
        Family family = families.family(actor, rootId).orElseThrow(() -> new WorkspaceException("listing.unknown"));
        if (family.orphan()) {
            throw new WorkspaceException("family.orphan");
        }
        return family;
    }

    /** Whether the person may add children to the set: the person who may write new listings to the account and change the parent. */
    public boolean mayAdd(Actor actor, Family family) {
        return !family.orphan() && access.can(actor, Operation.IMPORT, family.accountId(), null)
                && access.canEdit(actor, family.accountId(), family.parent().ownerAccountId());
    }

    /** The children of the set that can be the sample, the first by SKU first. */
    public List<Listing> samples(Actor actor, UUID rootId) {
        return familyOf(actor, rootId).children();
    }

    /** What the sample looks like: its non-empty columns, the first few. */
    public Sample summarize(Actor actor, Family family, Listing sample) {
        SellerAccount account = accounts.find(actor.clientId(), family.accountId()).orElseThrow(() -> new WorkspaceException("account.unknown"));
        Template template = templates.find(actor.clientId(), sample.templateId()).orElseThrow(() -> new WorkspaceException("template.none"));
        List<Cell> cells = new ArrayList<>();
        for (ListingEditor.Field field : editor.layout(template, account, sample.data(), false).all()) {
            String value = sample.data().get(field.key());
            if (value == null || value.isBlank() || field.kind() == com.thanhdatpb.listingguard.api.workspace.StandardTargets.Kind.OWNER) {
                continue;
            }
            cells.add(new Cell(field.header().isBlank() ? field.key() : field.header(), value.length() > 120 ? value.substring(0, 117) + "..." : value));
            if (cells.size() >= SAMPLE_COLUMNS) {
                break;
            }
        }
        return new Sample(sample.id(), sample.sku(), cells);
    }

    /** The columns a person can choose to tell the new children apart; the ones that name a variation (a standard attribute or theme) come first. */
    public List<VariationColumn> columns(Actor actor, Family family, Listing sample) {
        SellerAccount account = accounts.find(actor.clientId(), family.accountId()).orElseThrow(() -> new WorkspaceException("account.unknown"));
        Template template = templates.find(actor.clientId(), sample.templateId()).orElseThrow(() -> new WorkspaceException("template.none"));
        List<VariationColumn> first = new ArrayList<>();
        List<VariationColumn> rest = new ArrayList<>();
        for (ListingEditor.Field field : editor.layout(template, account, sample.data(), false).all()) {
            if (field.readOnly()) {
                continue;
            }
            var kind = field.kind();
            if (kind == com.thanhdatpb.listingguard.api.workspace.StandardTargets.Kind.SKU || kind == com.thanhdatpb.listingguard.api.workspace.StandardTargets.Kind.PARENT_SKU
                    || kind == com.thanhdatpb.listingguard.api.workspace.StandardTargets.Kind.PARENT_CHILD || kind == com.thanhdatpb.listingguard.api.workspace.StandardTargets.Kind.OWNER) {
                continue;
            }
            VariationColumn column = new VariationColumn(field.key(), field.header().isBlank() ? field.key() : field.header(), field.target(),
                    sample.data().getOrDefault(field.key(), ""));
            boolean variation = kind == com.thanhdatpb.listingguard.api.workspace.StandardTargets.Kind.ATTRIBUTE
                    || kind == com.thanhdatpb.listingguard.api.workspace.StandardTargets.Kind.THEME || "color".equals(field.target()) || "size".equals(field.target());
            (variation ? first : rest).add(column);
        }
        first.addAll(rest);
        return first;
    }

    // ------------------------------------------------------------------ step 2: the values

    /**
     * Reads the pasted lines (one value each): a line with only blanks is empty, a value that a child of the set already has in this column (ignoring case and the blanks
     * at both ends) is "existing", a value that an earlier line already gave is "repeated". What is left, in the order pasted, is usable.
     */
    public static Values values(String pasted, List<String> existingValues) {
        Set<String> have = new HashSet<>();
        existingValues.forEach(v -> have.add(key(v)));
        Set<String> seen = new HashSet<>();
        List<String> usable = new ArrayList<>();
        List<String> existing = new ArrayList<>();
        List<String> repeated = new ArrayList<>();
        int blank = 0;
        for (String line : (pasted == null ? "" : pasted).replace("\r\n", "\n").replace('\r', '\n').split("\n", -1)) {
            String value = line.strip();
            if (value.isEmpty()) {
                blank++;
            } else if (have.contains(key(value))) {
                existing.add(value);
            } else if (!seen.add(key(value))) {
                repeated.add(value);
            } else {
                usable.add(value);
            }
        }
        // the empty line after the last line break is not a line the person wrote
        if (pasted != null && (pasted.endsWith("\n") || pasted.endsWith("\r")) && blank > 0) {
            blank--;
        }
        return new Values(List.copyOf(usable), blank, List.copyOf(existing), List.copyOf(repeated));
    }

    private static String key(String value) {
        return value.strip().toLowerCase(Locale.ROOT);
    }

    // ------------------------------------------------------------------ step 3: the plan

    /**
     * Steps 2 and 3 for a request: the values, the SKUs, the titles and the test of each child to be made. Nothing is written. A problem of the request as a whole is in
     * {@link Plan#problems()} (a code of {@code workspace.variations.error.<code>}); a problem of one child is in its own list.
     *
     * @param test whether the test of unsaved text is run (step 3 asks for it, the counts of step 2 do not)
     */
    public Plan plan(Actor actor, Request request, boolean test) {
        Family family = familyOf(actor, request.rootId());
        Listing sample = family.children().stream().filter(c -> c.id().equals(request.sampleId())).findFirst()
                .orElseGet(() -> family.children().get(0));
        SellerAccount account = accounts.find(actor.clientId(), family.accountId()).orElseThrow(() -> new WorkspaceException("account.unknown"));
        Template template = templates.find(actor.clientId(), sample.templateId()).orElseThrow(() -> new WorkspaceException("template.none"));
        List<String> problems = new ArrayList<>();
        if (!mayAdd(actor, family)) {
            throw new WorkspaceException("forbidden");
        }
        List<VariationColumn> columns = columns(actor, family, sample);
        VariationColumn column = columns.stream().filter(c -> c.key().equals(request.columnKey())).findFirst().orElse(null);
        if (column == null) {
            problems.add("column");
        }
        if (column == null) {
            return new Plan(family, account, template, summarize(actor, family, sample), null, values(request.pasted(), List.of()), List.of(), List.copyOf(problems), "", null,
                    List.of(), childPattern(actor, account).isPresent(), family.children().size());
        }
        List<String> existingValues = new ArrayList<>();
        family.children().forEach(c -> existingValues.add(c.data().getOrDefault(column.key(), "")));
        Values values = values(request.pasted(), existingValues);
        if (values.usable().isEmpty()) {
            problems.add("values");
        }
        int room = MAX_CHILDREN - family.children().size();
        if (values.usable().size() > Math.min(properties.maxNew(), Math.max(room, 0))) {
            problems.add(room < values.usable().size() ? "full" : "too_many");
        }
        List<String> usable = values.usable().subList(0, Math.min(values.usable().size(), Math.max(0, Math.min(properties.maxNew(), Math.max(room, 0)))));
        boolean patternSkus = childPattern(actor, account).isPresent();
        List<String> made = List.of();
        if (patternSkus && !usable.isEmpty()) {
            try {
                made = patterns.children(actor.clientId(), account, family.parentSku(), family.children().stream().map(Listing::sku).toList(), usable.size(), List.of());
            } catch (WorkspaceException e) {
                problems.add(e.code());
            }
        }
        // the SKUs: the pattern's, or what the person typed over them (or all of them, when the project has no pattern)
        List<String> skus = new ArrayList<>();
        for (int i = 0; i < usable.size(); i++) {
            String typed = request.skus().get(i);
            skus.add(typed != null && !typed.isBlank() ? typed.strip() : i < made.size() ? made.get(i) : "");
        }
        Set<String> taken = listings.existingSkus(actor.clientId(), account.id(), skus.stream().filter(s -> !s.isEmpty()).toList());
        Map<String, Integer> times = new LinkedHashMap<>();
        skus.forEach(s -> times.merge(s, 1, Integer::sum));
        // the titles: the template of the columns of ADR-069 §5 when the person wrote one, else the sample's own
        String titleKey = titleColumn(template, account, sample);
        List<FamilyOps.Problem> titleProblems = new ArrayList<>();
        Map<Integer, String> titles = new LinkedHashMap<>();
        String titleTemplate = request.titleTemplate() == null ? "" : request.titleTemplate().strip();
        if (!titleTemplate.isEmpty() && titleKey != null) {
            List<FamilyOps.Row> rows = new ArrayList<>();
            rows.add(new FamilyOps.Row(family.parent().id(), family.parent().sku(), true, family.parent().data()));
            List<UUID> ids = new ArrayList<>();
            for (int i = 0; i < usable.size(); i++) {
                UUID id = UUID.randomUUID();
                ids.add(id);
                Map<String, String> row = new LinkedHashMap<>(sample.data());
                row.put(column.key(), usable.get(i));
                rows.add(new FamilyOps.Row(id, skus.get(i), false, row));
            }
            List<FamilyOps.Column> opColumns = new ArrayList<>();
            editor.layout(template, account, sample.data(), false).all().forEach(f -> opColumns.add(new FamilyOps.Column(f.key(), f.header(), f.target())));
            FamilyOps.Plan titlePlan = FamilyOps.pattern(rows, titleKey, titleTemplate, FamilyOps.names(opColumns));
            titleProblems.addAll(titlePlan.problems());
            for (FamilyOps.Change change : titlePlan.changes()) {
                titles.put(ids.indexOf(change.rowId()), change.after());
            }
        }
        UUID ownerId = family.parent().ownerAccountId();
        ListingStatus status = childStatus(family);
        List<Listing> candidates = new ArrayList<>();
        List<NewChild> children = new ArrayList<>();
        for (int i = 0; i < usable.size(); i++) {
            List<String> own = new ArrayList<>();
            String sku = skus.get(i);
            if (sku.isEmpty()) {
                own.add("sku.empty");
            } else {
                if (sku.codePointCount(0, sku.length()) > ListingImportService.SKU_MAX) {
                    own.add("sku.long");
                }
                if (taken.contains(sku)) {
                    own.add("sku.taken");
                }
                if (times.get(sku) > 1) {
                    own.add("sku.repeated");
                }
            }
            Map<String, String> overrides = new LinkedHashMap<>();
            overrides.put(column.key(), usable.get(i));
            String title = titles.getOrDefault(i, "");
            if (!title.isEmpty() && titleKey != null) {
                overrides.put(titleKey, title);
            }
            Listing candidate = null;
            try {
                candidate = editor.childOf(sample, template, account, sku.isEmpty() ? "-" : sku, overrides, ownerId, status);
            } catch (WorkspaceException e) {
                own.add(e.code());
            }
            candidates.add(candidate);
            String shown = title.isEmpty() && candidate != null ? candidate.title() : title;
            children.add(new NewChild(i, sku, usable.get(i), shown == null ? "" : shown, i < made.size() && made.get(i).equals(sku), List.copyOf(own), null));
        }
        DraftChecker draftChecker = checker.getIfAvailable();
        if (test && draftChecker != null && !candidates.isEmpty() && candidates.stream().noneMatch(java.util.Objects::isNull)) {
            DraftChecker.Result result = draftChecker.checkNew(actor, candidates);
            List<NewChild> checked = new ArrayList<>();
            for (int i = 0; i < children.size(); i++) {
                NewChild c = children.get(i);
                checked.add(new NewChild(c.index(), c.sku(), c.value(), c.title(), c.skuFromPattern(), c.problems(), result.items().get(i)));
            }
            children = checked;
        }
        return new Plan(family, account, template, summarize(actor, family, sample), column, values, List.copyOf(children), List.copyOf(problems), titleTemplate, titleKey,
                List.copyOf(titleProblems), patternSkus, family.children().size());
    }

    private Optional<com.thanhdatpb.listingguard.api.workspace.sku.SkuPattern> childPattern(Actor actor, SellerAccount account) {
        return patterns.childPattern(actor.clientId(), account);
    }

    /** The standard field {@code title} column of the template, when the template has one: the column a template of text fills. */
    private String titleColumn(Template template, SellerAccount account, Listing sample) {
        for (ListingEditor.Field field : editor.layout(template, account, sample.data(), false).all()) {
            if ("title".equals(field.target()) && !field.readOnly()) {
                return field.key();
            }
        }
        return null;
    }

    /** The status a new child starts in: the one of the set when it was posted already (so the set is not half of one thing), else a draft. */
    static ListingStatus childStatus(Family family) {
        ListingStatus parent = family.parent().status();
        return parent == ListingStatus.EXPORTED || parent == ListingStatus.LIVE ? parent : ListingStatus.DRAFT;
    }

    // ------------------------------------------------------------------ the write

    /**
     * Writes the children of a plan the person confirmed. The plan is made again under the lock of the account; if it is not the plan the person saw (the number of
     * children differs, a SKU was taken meanwhile) nothing is written and the exception says why.
     *
     * @throws WorkspaceException {@code variations.changed}, {@code variations.invalid}, {@code forbidden}
     */
    @Transactional
    public Created create(Actor actor, Request request, int confirmed) {
        Family seen = familyOf(actor, request.rootId());
        listings.lockAccount(seen.accountId());
        Plan plan = plan(actor, request, false);
        if (!plan.canCreate()) {
            throw new WorkspaceException("variations.invalid");
        }
        if (plan.children().size() != confirmed) {
            throw new WorkspaceException("variations.changed");
        }
        Family family = plan.family();
        UUID saveId = store.startSave(actor.clientId(), family.accountId(), family.parentSku(), family.rootId(), "ADD", null, actor.accountId());
        boolean reverted = false;
        for (Listing member : family.members()) {
            if (member.status() == ListingStatus.READY_TO_EXPORT) {
                // a set that was ready is not what is there once a child is added: the whole set goes back to a draft, the new children with it
                if (!listings.changeStatus(actor.clientId(), member.id(), ListingStatus.DRAFT, member.version(), actor.accountId(), saveId)) {
                    throw new ListingEditor.VersionConflict(member);
                }
                reverted = true;
            }
        }
        Listing sample = family.children().stream().filter(c -> c.id().equals(request.sampleId())).findFirst().orElse(family.children().get(0));
        List<Listing> made = new ArrayList<>();
        for (NewChild child : plan.children()) {
            Map<String, String> overrides = new LinkedHashMap<>();
            overrides.put(plan.column().key(), child.value());
            if (plan.titleKey() != null && !child.title().isEmpty() && !plan.titleTemplate().isEmpty()) {
                overrides.put(plan.titleKey(), child.title());
            }
            made.add(editor.childOf(sample, plan.template(), plan.account(), child.sku(), overrides, family.parent().ownerAccountId(), reverted ? ListingStatus.DRAFT
                    : childStatus(family)));
        }
        editor.insertChildren(actor, made);
        List<UUID> ids = made.stream().map(Listing::id).toList();
        listings.markAdded(actor.clientId(), ids, saveId);
        store.finishSave(actor.clientId(), saveId, made.size(), family.members().size());
        var review = reviewOf(actor, family.accountId());
        if (review != null) {
            // a set that waited is taken back, and the new rows take the status of their parent; nobody approved them yet (ADR-072 §3)
            review.changed(actor, made);
        }
        log.info("{} child(ren) added to a family of account {} of client {} by account {}{}", made.size(), family.accountId(), actor.clientId(), actor.accountId(),
                reverted ? ", the family went back to a draft" : "");
        return new Created(saveId, made.size(), reverted, ids);
    }

    // ------------------------------------------------------------------ stopping a child

    /**
     * Stops (or takes back the stop of) some children of a set: one save of the family, every listing guarded by its version. The parent cannot be stopped (stop the
     * set by stopping its children). Returns how many were changed. Nothing is deleted.
     */
    @Transactional
    public int stop(Actor actor, UUID rootId, List<UUID> childIds, boolean stopped) {
        Family seen = familyOf(actor, rootId);
        if (!access.canEdit(actor, seen.accountId(), seen.parent().ownerAccountId())) {
            throw new WorkspaceException("forbidden");
        }
        listings.lockAccount(seen.accountId());
        Family family = familyOf(actor, rootId);
        Map<UUID, WorkspaceListings.Marks> marks = listings.marks(actor.clientId(), childIds);
        UUID saveId = null;
        int changed = 0;
        for (Listing child : family.children()) {
            if (!childIds.contains(child.id())) {
                continue;
            }
            WorkspaceListings.Marks mark = marks.get(child.id());
            if (mark == null || (mark.discontinuedAt() != null) == stopped) {
                continue;
            }
            if (saveId == null) {
                saveId = store.startSave(actor.clientId(), family.accountId(), family.parentSku(), family.rootId(), "STOP", stopped ? "STOP" : "RESUME", actor.accountId());
            }
            if (!listings.stop(actor.clientId(), child.id(), stopped, child.version(), actor.accountId(), saveId)) {
                throw new ListingEditor.VersionConflict(child);
            }
            changed++;
        }
        if (saveId != null) {
            store.finishSave(actor.clientId(), saveId, changed, family.children().size() - changed);
            var review = reviewOf(actor, family.accountId());
            if (review != null) {
                // stopping a row changes what a reviewer was asked to look at: a set that waited is taken back (ADR-072 §3)
                review.changed(actor, family.children());
            }
        }
        return changed;
    }
}
