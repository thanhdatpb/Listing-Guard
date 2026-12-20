package com.thanhdatpb.listingguard.api.workspace;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.thanhdatpb.listingguard.api.workspace.StandardFields.Built;
import com.thanhdatpb.listingguard.api.workspace.StandardFields.ColumnUse;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceListings.Existing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceListings.Write;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Mapping;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.MarketplaceState;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Template;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.TemplateColumn;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.WorkspaceException;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ChangeKind;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ListingRole;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ListingSource;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ListingStatus;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.LiveStatus;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.Marketplace;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.TemplateKind;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectPermissions.Operation;
import com.thanhdatpb.listingguard.api.workspace.tracking.TrackingSheet;
import com.thanhdatpb.listingguard.api.workspace.tracking.TrackingSheet.Target;
import com.thanhdatpb.listingguard.api.workspace.tracking.TrackingStore;
import com.thanhdatpb.listingguard.api.workspace.tracking.TrackingStore.Fields;
import com.thanhdatpb.listingguard.workspace.sheets.SheetGrid;
import com.thanhdatpb.listingguard.workspace.sheets.SheetMerge;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The import of a listing tracking sheet whose header nobody knows in advance. A person says what each column is and what the words of the
 * status and live-state columns mean. {@link #plan} changes nothing; {@link #commit} reads again under the locks of the accounts and writes.
 * A listing is {@code (seller account, SKU)}, so the same sheet again changes nothing. An empty cell never empties a field. The title and
 * the product type of an existing listing are written only when asked; its workflow status is never written. A listing is LIVE only when a
 * value the person mapped says so. The log carries ids and numbers, never a cell.
 */
@Service
@ConditionalOnProperty(prefix = "listing-guard.workspace", name = "enabled", havingValue = "true")
public class TrackingImportService {

    private static final Logger log = LoggerFactory.getLogger(TrackingImportService.class);
    public static final int DISTINCT_VALUES = 50;
    private static final int PROBLEMS_KEPT = 1000;
    private static final int DESIGN_MAX = 2000;
    private static final int NOTE_MAX = 4000;

    /**
     * What the person chose. {@code columns} gives a target to a column (zero-based); {@code statuses} and {@code lives} give a
     * {@link #valueKey value} of those columns a {@link ListingStatus} or a {@link LiveStatus} name, absent or empty meaning "skip".
     * {@code defaultAccount} holds every row when no column names the account.
     */
    public record Params(UUID projectId, UUID defaultAccount, int headerRow, Map<Integer, Target> columns, Map<String, String> statuses,
                         Map<String, String> lives, boolean updateContent) {
    }

    /** A row that is not written ({@code skipped}) or is written without one of its values. */
    public record Problem(int line, String sku, String code, boolean skipped) {
    }

    public record Plan(int rows, int created, int updated, int unchanged, int skipped, List<Problem> problems, int moreProblems,
                       List<String> unknownOwners) {
    }

    private record Row(int line, Map<Target, String> cells) {

        String get(Target target) {
            return cells.getOrDefault(target, "");
        }
    }

    /** The columns of the template a new listing of an account gets; {@code template} is null while the account has none. */
    private record Shape(Template template, List<TemplateColumn> columns, Map<String, String> targets) {

        Optional<String> keyOf(String target) {
            return columns.stream().map(TemplateColumn::key).filter(key -> target.equals(targets.get(key))).findFirst();
        }
    }

    private record Draft(SellerAccount account, String sku, Listing existing, boolean content, String title, String productType, UUID owner,
                         String itemId, String live, ListingStatus status, Fields fields, String designText) {
    }

    private static final class Prepared {
        final List<Problem> problems = new ArrayList<>();
        final Set<String> unknownOwners = new LinkedHashSet<>();
        final List<Draft> drafts = new ArrayList<>();
        final Map<UUID, Shape> shapes = new HashMap<>();
        int rows;
        int created;
        int updated;
        int unchanged;
        int skipped;

        void skip(int line, String sku, String code) {
            skipped++;
            problems.add(new Problem(line, sku, code, true));
        }

        void warn(int line, String sku, String code) {
            problems.add(new Problem(line, sku, code, false));
        }
    }

    private final WorkspaceAccess access;
    private final WorkspaceListings listings;
    private final WorkspaceTemplates templates;
    private final TemplateService templateService;
    private final TrackingStore store;
    private final ObjectMapper mapper;
    private final StandardFields standardFields;
    private final ApplicationEventPublisher events;
    private final ObjectProvider<ReviewHooks> review;

    TrackingImportService(WorkspaceAccess access, WorkspaceListings listings, WorkspaceTemplates templates, TemplateService templateService,
                          TrackingStore store, StandardTargets targets, ObjectMapper mapper, ApplicationEventPublisher events,
                          ObjectProvider<ReviewHooks> review) {
        this.access = access;
        this.listings = listings;
        this.templates = templates;
        this.templateService = templateService;
        this.store = store;
        this.mapper = mapper;
        this.standardFields = new StandardFields(targets, mapper);
        this.events = events;
        this.review = review;
    }

    /** A cell as the key of a value map: case and repeated space do not make two values; signs and accents do. */
    public static String valueKey(String value) {
        return value.strip().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
    }

    /** The accounts of a project scope this person may import into. */
    public List<SellerAccount> accounts(Actor actor, UUID projectId) {
        return access.accounts(actor).stream().filter(SellerAccount::enabled)
                .filter(a -> projectId == null || projectId.equals(a.projectId()))
                .filter(a -> access.projects() == null || access.can(actor, Operation.IMPORT, a.id(), null))
                .toList();
    }

    /** The different values of one column below the header, in the order of the sheet: key to the value as first written. */
    public Map<String, String> distinct(SheetGrid grid, int headerRow, int column) {
        Map<String, String> found = new LinkedHashMap<>();
        for (int r = headerRow + 1; r <= grid.rowCount(); r++) {
            List<String> cells = grid.row(r);
            String value = column < cells.size() ? cells.get(column).strip() : "";
            if (!value.isEmpty()) {
                found.putIfAbsent(valueKey(value), value);
            }
        }
        return found;
    }

    public Plan plan(Actor actor, Params params, SheetGrid grid, List<SheetMerge> merges) {
        return summary(prepare(actor, params, grid, merges));
    }

    private static Plan summary(Prepared prepared) {
        List<Problem> problems = prepared.problems.stream().sorted(Comparator.comparingInt(Problem::line)).limit(PROBLEMS_KEPT).toList();
        return new Plan(prepared.rows, prepared.created, prepared.updated, prepared.unchanged, prepared.skipped, problems,
                prepared.problems.size() - problems.size(), prepared.unknownOwners.stream().limit(DISTINCT_VALUES).toList());
    }

    /** Writes what {@link #plan} described and keeps the maps for the next time. */
    @Transactional
    public Plan commit(Actor actor, Params params, SheetGrid grid, List<SheetMerge> merges, Map<String, String> columnMap) {
        // the same order for everybody, so two imports cannot wait for each other
        accounts(actor, params.projectId()).stream().map(SellerAccount::id).sorted().forEach(listings::lockAccount);
        Prepared prepared = prepare(actor, params, grid, merges);
        Map<UUID, List<Draft>> byAccount = new TreeMap<>();
        prepared.drafts.forEach(d -> byAccount.computeIfAbsent(d.account().id(), id -> new ArrayList<>()).add(d));
        int conflicts = 0;
        for (List<Draft> drafts : byAccount.values()) {
            conflicts += write(actor, drafts, prepared.shapes);
        }
        store.remember(actor.clientId(), params.projectId(), new TrackingStore.Maps(columnMap, params.statuses(), params.lives()),
                actor.accountId());
        log.info("Tracking import of client {}: {} rows, {} new, {} updated, {} unchanged, {} skipped, {} conflicts", actor.clientId(),
                prepared.rows, prepared.created, prepared.updated, prepared.unchanged, prepared.skipped, conflicts);
        Plan done = summary(prepared);
        return conflicts == 0 ? done : new Plan(done.rows(), done.created(), done.updated() - conflicts, done.unchanged(),
                done.skipped() + conflicts, done.problems(), done.moreProblems(), done.unknownOwners());
    }

    // ------------------------------------------------------------------ reading

    private static List<Row> rows(Params params, SheetGrid grid, List<SheetMerge> merges) {
        List<Row> rows = new ArrayList<>();
        for (int r = params.headerRow() + 1; r <= grid.rowCount(); r++) {
            List<String> cells = grid.row(r);
            if (cells.stream().allMatch(String::isBlank)) {
                continue;
            }
            Map<Target, String> values = new EnumMap<>(Target.class);
            for (Map.Entry<Integer, Target> column : params.columns().entrySet()) {
                int index = column.getKey();
                String value = index < cells.size() ? cells.get(index).strip() : "";
                // one account or one person written once over several rows (a merged cell) holds for each of them; nothing else is filled in
                if (value.isEmpty() && (column.getValue() == Target.ACCOUNT || column.getValue() == Target.OWNER)) {
                    value = merged(grid, merges, r - 1, index, params.headerRow());
                }
                if (!value.isEmpty()) {
                    values.put(column.getValue(), value);
                }
            }
            rows.add(new Row(r, values));
        }
        return rows;
    }

    /** The first cell of the merged range below the header that covers this cell (zero-based row and column), else empty. */
    private static String merged(SheetGrid grid, List<SheetMerge> merges, int row, int column, int headerRow) {
        for (SheetMerge merge : merges) {
            if (row > merge.firstRow() && row <= merge.lastRow() && column == merge.firstColumn() && merge.firstRow() >= headerRow) {
                List<String> first = grid.row(merge.firstRow() + 1);
                return column < first.size() ? first.get(column).strip() : "";
            }
        }
        return "";
    }

    private static void require(Params params) {
        Set<Target> seen = new HashSet<>();
        for (Target target : params.columns().values()) {
            if (!seen.add(target)) {
                throw new WorkspaceException("mapping.target.duplicate");
            }
        }
        if (!seen.contains(Target.SKU)) {
            throw new WorkspaceException("mapping.sku.required");
        }
        if (params.headerRow() < 1) {
            throw new WorkspaceException("params.invalid");
        }
    }

    private Prepared prepare(Actor actor, Params params, SheetGrid grid, List<SheetMerge> merges) {
        require(params);
        Prepared prepared = new Prepared();
        List<SellerAccount> accounts = accounts(actor, params.projectId());
        Map<String, List<SellerAccount>> byName = new HashMap<>();
        accounts.forEach(a -> byName.computeIfAbsent(TrackingSheet.key(a.name()), k -> new ArrayList<>()).add(a));
        boolean named = params.columns().containsValue(Target.ACCOUNT);
        SellerAccount chosen = accounts.stream().filter(a -> a.id().equals(params.defaultAccount())).findFirst().orElse(null);
        if (!named && chosen == null) {
            throw new WorkspaceException("tracking.account.required");
        }

        List<Row> rows = rows(params, grid, merges);
        prepared.rows = rows.size();
        List<Optional<LocalDate>> dates = TrackingSheet.dates(rows.stream().map(row -> row.get(Target.POSTED_ON)).toList());

        // which account each row belongs to, then how often each (account, SKU) is there
        SellerAccount[] of = new SellerAccount[rows.size()];
        Map<String, Integer> occurrences = new HashMap<>();
        Map<UUID, Set<String>> skus = new HashMap<>();
        for (int i = 0; i < rows.size(); i++) {
            String sku = rows.get(i).get(Target.SKU);
            List<SellerAccount> found = byName.getOrDefault(TrackingSheet.key(rows.get(i).get(Target.ACCOUNT)), List.of());
            of[i] = !named ? chosen : found.size() == 1 ? found.get(0) : null;
            if (of[i] != null && !sku.isEmpty()) {
                occurrences.merge(of[i].id() + "\n" + sku, 1, Integer::sum);
                skus.computeIfAbsent(of[i].id(), id -> new HashSet<>()).add(sku);
            }
        }

        Map<UUID, Map<String, Existing>> existing = new HashMap<>();
        skus.forEach((account, wanted) -> existing.put(account, listings.existing(actor.clientId(), account, wanted)));
        List<UUID> ids = existing.values().stream().flatMap(found -> found.values().stream()).map(Existing::id).toList();
        Map<UUID, Listing> current = new HashMap<>();
        Map<UUID, Fields> tracked = new HashMap<>();
        Set<UUID> editedInWorkspace = new HashSet<>();
        if (!ids.isEmpty()) {
            current.putAll(listings.findMany(actor.clientId(), ids));
            tracked.putAll(store.fields(actor.clientId(), ids));
            editedInWorkspace.addAll(listings.editedSinceImport(actor.clientId(), ids).keySet());
        }

        People people = new People(actor, store.people(actor.clientId()));
        Map<UUID, Boolean> managed = new HashMap<>();
        Map<UUID, Template> templatesById = new HashMap<>();
        for (int i = 0; i < rows.size(); i++) {
            Row row = rows.get(i);
            int line = row.line();
            String sku = row.get(Target.SKU);
            SellerAccount account = of[i];
            String code = sku.isEmpty() ? "missing_sku"
                    : sku.codePointCount(0, sku.length()) > ListingImportService.SKU_MAX ? "sku_too_long"
                    : account == null ? row.get(Target.ACCOUNT).isEmpty() ? "missing_account" : "unknown_account"
                    : occurrences.get(account.id() + "\n" + sku) > 1 ? "duplicate_sku" : null;
            if (code != null) {
                prepared.skip(line, sku, code);
                continue;
            }
            Existing found = existing.getOrDefault(account.id(), Map.of()).get(sku);
            Listing old = found == null ? null : current.get(found.id());
            boolean manager = managed.computeIfAbsent(account.id(), id -> access.canManage(actor, id));
            if (old != null && !manager && !access.canEdit(actor, account.id(), old.ownerAccountId())) {
                prepared.skip(line, sku, "not_owner");
                continue;
            }

            UUID owner = old != null ? old.ownerAccountId() : manager ? null : actor.accountId();
            String ownerName = row.get(Target.OWNER);
            if (!ownerName.isEmpty()) {
                UUID person = people.find(ownerName);
                if (person == null || !people.mayHold(account.id(), person)) {
                    prepared.unknownOwners.add(ownerName);
                    prepared.warn(line, sku, "owner_not_found");
                } else if (manager) {
                    owner = person;
                } else if (!person.equals(owner)) {
                    prepared.warn(line, sku, "owner_not_allowed");
                }
            }

            LocalDate posted = dates.get(i).orElse(null);
            if (posted == null && !row.get(Target.POSTED_ON).isEmpty()) {
                prepared.warn(line, sku, "bad_date");
            }
            String design = within(prepared, line, sku, row.get(Target.DESIGN), DESIGN_MAX);
            String note = within(prepared, line, sku, row.get(Target.NOTE), NOTE_MAX);
            String itemId = row.get(Target.ITEM_ID).isEmpty() ? null : row.get(Target.ITEM_ID);
            String live = mapped(params.lives(), row.get(Target.LIVE_STATE), LiveStatus.class).map(Enum::name).orElse(null);
            String title = row.get(Target.TITLE).isEmpty() ? null : row.get(Target.TITLE);
            String productType = row.get(Target.PRODUCT_TYPE).isEmpty() ? null : row.get(Target.PRODUCT_TYPE);

            // the text printed on the product (ADR-105) is content like the title: a new listing gets it, an existing one only with "update content"
            String designText = ListingContent.designText(within(prepared, line, sku, row.get(Target.DESIGN_TEXT), ListingContent.DESIGN_TEXT_MAX));
            boolean content = false;
            ListingStatus status = null;
            if (old == null) {
                status = newStatus(actor, account, prepared, line, sku,
                        mapped(params.statuses(), row.get(Target.STATUS), ListingStatus.class).orElse(ListingStatus.DRAFT));
                Shape shape = prepared.shapes.computeIfAbsent(account.id(), id -> shape(actor.clientId(), account));
                if (productType != null && shape.keyOf("product_type").isEmpty()) {
                    prepared.warn(line, sku, "no_column");
                    productType = null;
                }
                prepared.created++;
            } else {
                if (!params.updateContent()) {
                    title = null;
                    productType = null;
                    designText = null;
                } else if (title != null || productType != null || designText != null) {
                    Template template = templatesById.computeIfAbsent(old.templateId(), id -> template(actor.clientId(), id));
                    Shape shape = shapeOf(template);
                    if (title != null && shape.keyOf("title").isEmpty()) {
                        prepared.warn(line, sku, "no_column");
                        title = null;
                    }
                    if (productType != null && shape.keyOf("product_type").isEmpty()) {
                        prepared.warn(line, sku, "no_column");
                        productType = null;
                    }
                    content = title != null && !title.equals(old.title())
                            || productType != null && !productType.equals(old.data().get(shape.keyOf("product_type").orElseThrow()))
                            || designText != null && !designText.equals(old.designText());
                }
                Fields kept = tracked.getOrDefault(old.id(), Fields.EMPTY);
                LiveStatus was = old.marketplaceState().liveStatus();
                boolean same = !content && Objects.equals(owner, old.ownerAccountId())
                        && (itemId == null || itemId.equals(old.marketplaceState().itemId()))
                        && (live == null || was != null && live.equals(was.name()))
                        && (design == null || design.equals(kept.designRef()))
                        && (note == null || note.equals(kept.note()))
                        && (posted == null || posted.equals(kept.postedOn()));
                if (same) {
                    prepared.unchanged++;
                    continue;
                }
                if (content && editedInWorkspace.contains(old.id())) {
                    prepared.warn(line, sku, "workspace_edited");
                }
                prepared.updated++;
            }
            prepared.drafts.add(new Draft(account, sku, old, content, title, productType, owner, itemId, live, status,
                    new Fields(design, note, posted), designText));
        }
        return prepared;
    }

    private static String within(Prepared prepared, int line, String sku, String value, int max) {
        if (value.length() > max) {
            prepared.warn(line, sku, "too_long");
            return null;
        }
        return value.isEmpty() ? null : value;
    }

    private static <E extends Enum<E>> Optional<E> mapped(Map<String, String> map, String value, Class<E> type) {
        return value.isEmpty() ? Optional.empty() : WorkspaceTypes.parse(type, map.get(valueKey(value)));
    }

    /** A new listing of a reviewed project is a draft, or what the marketplace already has (ADR-072): a sheet never says a row was approved. */
    private ListingStatus newStatus(Actor actor, SellerAccount account, Prepared prepared, int line, String sku, ListingStatus asked) {
        ReviewHooks hooks = review.getIfAvailable();
        boolean reviewed = hooks != null && hooks.required(actor, account.id());
        boolean allowed = reviewed ? asked == ListingStatus.DRAFT || asked == ListingStatus.EXPORTED || asked == ListingStatus.LIVE
                : ListingStatus.classic().contains(asked);
        if (!allowed) {
            prepared.warn(line, sku, "status_review");
        }
        return allowed ? asked : ListingStatus.DRAFT;
    }

    private Template template(UUID clientId, UUID id) {
        return templates.find(clientId, id).orElseThrow(() -> new WorkspaceException("account.unknown"));
    }

    private static Shape shapeOf(Template template) {
        return new Shape(template, template.columns(), template.mapping().targets());
    }

    /** The account's current template; without one, the columns a sheet can fill. */
    private Shape shape(UUID clientId, SellerAccount account) {
        boolean etsy = account.marketplace() == Marketplace.ETSY;
        Template current = templates.current(clientId, account.id(), etsy ? TemplateKind.ETSY_FIELDS : TemplateKind.AMAZON_BULK).orElse(null);
        if (current != null) {
            return shapeOf(current);
        }
        // key and target of each column; an Etsy account gets its fixed fields when the first listing is written
        List<List<String>> wanted = etsy ? List.of(List.of("sku", "sku"), List.of("title", "title"))
                : List.of(List.of("item_sku", "sku"), List.of("item_name", "title"), List.of("feed_product_type", "product_type"));
        List<TemplateColumn> columns = new ArrayList<>();
        Map<String, String> targets = new LinkedHashMap<>();
        wanted.forEach(pair -> {
            columns.add(new TemplateColumn(columns.size(), pair.get(0), pair.get(0)));
            targets.put(pair.get(0), pair.get(1));
        });
        return new Shape(null, columns, targets);
    }

    /** Who a name of the sheet is: an e-mail address, or a display name exactly one person has. */
    private final class People {
        private final Actor actor;
        private final Map<String, UUID> byEmail = new HashMap<>();
        private final Map<String, Set<UUID>> byName = new HashMap<>();
        private final Map<String, Boolean> holds = new HashMap<>();

        People(Actor actor, List<TrackingStore.Person> people) {
            this.actor = actor;
            people.forEach(person -> {
                byEmail.put(person.email().toLowerCase(Locale.ROOT), person.id());
                if (person.displayName() != null && !person.displayName().isBlank()) {
                    byName.computeIfAbsent(valueKey(person.displayName()), k -> new HashSet<>()).add(person.id());
                }
            });
        }

        UUID find(String written) {
            UUID email = byEmail.get(written.toLowerCase(Locale.ROOT));
            if (email != null) {
                return email;
            }
            Set<UUID> named = byName.getOrDefault(valueKey(written), Set.of());
            return named.size() == 1 ? named.iterator().next() : null;
        }

        boolean mayHold(UUID accountId, UUID person) {
            return access.projects() == null
                    || holds.computeIfAbsent(accountId + " " + person, k -> access.mayBeResponsible(actor, accountId, person));
        }
    }

    // ------------------------------------------------------------------ writing

    /** The listings of one account; returns how many someone else changed meanwhile and were left as they are. */
    private int write(Actor actor, List<Draft> drafts, Map<UUID, Shape> shapes) {
        SellerAccount account = drafts.get(0).account();
        UUID client = actor.clientId();
        Template template = drafts.stream().anyMatch(d -> d.existing() == null) ? made(client, account, shapes.get(account.id())) : null;
        Set<UUID> edited = listings.editedSinceImport(client,
                drafts.stream().filter(d -> d.existing() != null).map(d -> d.existing().id()).toList()).keySet();
        List<Write> inserts = new ArrayList<>();
        List<Write> updates = new ArrayList<>();
        List<Listing> changedContent = new ArrayList<>();
        Map<UUID, TrackingStore.Change> changes = new LinkedHashMap<>();
        for (Draft d : drafts) {
            Listing state = d.existing() == null ? created(client, template, d) : updated(client, d);
            // a listing changed in the workspace stays protected from the next flat file (ADR-062 §8) unless its content is written here
            ChangeKind kind = d.existing() != null && !d.content() && edited.contains(state.id()) ? ChangeKind.EDIT : ChangeKind.IMPORT;
            Write write = new Write(state.id(), state, kind, actor.accountId(), d.existing() == null ? 0 : d.existing().version());
            (d.existing() == null ? inserts : updates).add(write);
            if (d.existing() == null || d.content()) {
                changedContent.add(state);
            }
            changes.put(state.id(), new TrackingStore.Change(state.id(), d.live(), d.fields()));
        }
        listings.insertAll(client, inserts);
        List<Write> conflicts = listings.updateAll(client, updates);
        conflicts.forEach(w -> {
            changes.remove(w.id());
            changedContent.removeIf(listing -> listing.id().equals(w.id()));
        });
        store.write(client, List.copyOf(changes.values()));
        ReviewHooks hooks = review.getIfAvailable();
        if (hooks != null && !changedContent.isEmpty() && hooks.required(actor, account.id())) {
            hooks.changed(actor, changedContent);
        }
        if (!changes.isEmpty()) {
            events.publishEvent(new WorkspaceEvents.ListingsImported(client, account.id(), List.copyOf(changes.keySet()), actor.accountId()));
        }
        return conflicts.size();
    }

    /** The template of a new listing: the account's current one, else the fixed Etsy fields, else the three columns a sheet can fill. */
    private Template made(UUID client, SellerAccount account, Shape shape) {
        if (shape.template() != null) {
            return shape.template();
        }
        if (account.marketplace() == Marketplace.ETSY) {
            return templateService.ensureEtsy(client, account.id());
        }
        List<String> header = shape.columns().stream().map(TemplateColumn::header).toList();
        return templates.insert(new Template(null, client, account.id(), TemplateKind.AMAZON_BULK, 1, "BUILTIN", null, null, null, 1, 2,
                List.of(header), shape.columns(), new Mapping(shape.targets(), Map.of(), Map.of()),
                WorkspaceTemplates.headerHash(shape.columns()), true, null), null);
    }

    private Listing created(UUID client, Template template, Draft d) {
        Shape shape = shapeOf(template);
        Map<String, String> data = new LinkedHashMap<>();
        shape.keyOf("sku").ifPresent(key -> data.put(key, d.sku()));
        if (d.title() != null) {
            shape.keyOf("title").ifPresent(key -> data.put(key, d.title()));
        }
        if (d.productType() != null) {
            shape.keyOf("product_type").ifPresent(key -> data.put(key, d.productType()));
        }
        List<ColumnUse> uses = template.columns().stream()
                .map(c -> new ColumnUse(c.key(), c.header(), template.mapping().targets().get(c.key()))).toList();
        Built built = standardFields.build(d.account().marketplace(), uses, data, template.mapping().separators());
        return new Listing(UUID.randomUUID(), client, d.account().id(), template.id(), d.sku(), null, ListingRole.STANDALONE, built.title(),
                data, built.fields(), ListingContent.hash(data, ListingRole.STANDALONE, d.designText()), d.owner(), d.status(), ListingSource.IMPORT, null, 0,
                null, null, null, new MarketplaceState(d.itemId(), null, null, null)).withDesignText(d.designText());
    }

    private Listing updated(UUID client, Draft d) {
        Listing old = d.existing();
        Map<String, String> data = new LinkedHashMap<>(old.data());
        ObjectNode fields = old.fields() instanceof ObjectNode node ? node.deepCopy() : mapper.createObjectNode();
        String title = old.title();
        if (d.content()) {
            Shape shape = shapeOf(template(client, old.templateId()));
            if (d.title() != null) {
                data.put(shape.keyOf("title").orElseThrow(), d.title());
                fields.put("title", d.title());
                title = d.title();
            }
            if (d.productType() != null) {
                data.put(shape.keyOf("product_type").orElseThrow(), d.productType());
                fields.put("product_type", d.productType());
            }
        }
        // an empty cell never empties the text
        String designText = d.designText() != null ? d.designText() : old.designText();
        return new Listing(old.id(), client, old.accountId(), old.templateId(), old.sku(), old.parentSku(), old.role(), title, data, fields,
                d.content() ? ListingContent.hash(data, old.role(), designText) : old.contentHash(), d.owner(), old.status(), old.source(),
                old.clonedFrom(), old.version(), old.createdAt(), old.updatedAt(), null,
                new MarketplaceState(d.itemId(), null, null, null)).withDesignText(designText);
    }
}
