package com.thanhdatpb.listingguard.api.workspace;

import com.thanhdatpb.listingguard.api.workspace.StandardFields.Built;
import com.thanhdatpb.listingguard.api.workspace.StandardTargets.Kind;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceListings.Write;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Template;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.TemplateColumn;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.WorkspaceException;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ChangeKind;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ListingRole;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ListingSource;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ListingStatus;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.LiveStatus;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.TemplateKind;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The editor of the workspace (ADR-062): it changes the columns of a listing by the template's columns and builds everything else from them
 * again with the import's own function ({@link ListingContent}). A save takes the seller account's lock like an import, is guarded by the
 * listing's {@code version}, writes a history entry and says {@link WorkspaceEvents.ListingSaved} (the audit hears it after the commit). A
 * save that changes no column writes nothing: no new version, no history entry, no event. The log carries ids and counts, never a cell.
 */
@Service
@ConditionalOnProperty(prefix = "listing-guard.workspace", name = "enabled", havingValue = "true")
public class ListingEditor {

    private static final Logger log = LoggerFactory.getLogger(ListingEditor.class);
    /** The longest cell a sheet holds (Excel's limit), so a value that long is a mistake and not a listing. */
    static final int CELL_MAX = 32_767;

    /** A column of the form: the key its value is kept under, the header as the file wrote it, and what the column is. */
    public record Field(String key, String header, String target, Kind kind, boolean readOnly, boolean multiline, String value) {

        public boolean passthrough() {
            return target == null;
        }
    }

    /** The columns that are the same standard field, side by side (the five bullets), in the order of the template. */
    public record Group(String target, List<Field> fields) {
    }

    public record Layout(List<Group> groups, List<Field> passthrough) {

        public List<Field> all() {
            List<Field> all = new ArrayList<>();
            groups.forEach(g -> all.addAll(g.fields()));
            all.addAll(passthrough);
            return all;
        }
    }

    /** Someone saved the listing after the page was opened; {@code current} is what is stored now. */
    public static final class VersionConflict extends RuntimeException {

        private final transient Listing current;

        public VersionConflict(Listing current) {
            super("version");
            this.current = current;
        }

        public Listing current() {
            return current;
        }
    }

    public record Saved(Listing listing, boolean changed, boolean readyReverted) {
    }

    private final WorkspaceAccess access;
    private final WorkspaceAccounts accounts;
    private final WorkspaceTemplates templates;
    private final WorkspaceListings listings;
    private final TemplateService templateService;
    private final ListingContent content;
    private final StandardTargets targets;
    private final EtsyFields etsy;
    private final ApplicationEventPublisher events;
    /** The Amazon product families (ADR-069); null while they are off, and then a save is what it was. */
    private org.springframework.beans.factory.ObjectProvider<FamilyHooks> familyProvider;

    /** Looked up when it is used, not when the bean is made: the families use this class, so a plain reference would be a circle. */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setFamilies(org.springframework.beans.factory.ObjectProvider<FamilyHooks> families) {
        this.familyProvider = families;
    }

    private FamilyHooks families() {
        return familyProvider == null ? null : familyProvider.getIfAvailable();
    }

    /** The review (ADR-072); null while it is off, and then nothing here asks anything of it. */
    private org.springframework.beans.factory.ObjectProvider<ReviewHooks> reviewProvider;

    /** Looked up when it is used, not when the bean is made: the review uses this class, so a plain reference would be a circle. */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setReview(org.springframework.beans.factory.ObjectProvider<ReviewHooks> review) {
        this.reviewProvider = review;
    }

    /** The review when the listings of this account are reviewed, else null. */
    private ReviewHooks reviewOf(Actor actor, UUID accountId) {
        ReviewHooks review = reviewProvider == null ? null : reviewProvider.getIfAvailable();
        return review != null && review.required(actor, accountId) ? review : null;
    }

    public ListingEditor(WorkspaceAccess access, WorkspaceAccounts accounts, WorkspaceTemplates templates, WorkspaceListings listings,
                         TemplateService templateService, ListingContent content, StandardTargets targets, EtsyFields etsy,
                         ApplicationEventPublisher events) {
        this.access = access;
        this.accounts = accounts;
        this.templates = templates;
        this.listings = listings;
        this.templateService = templateService;
        this.content = content;
        this.targets = targets;
        this.etsy = etsy;
        this.events = events;
    }

    // ------------------------------------------------------------------ the form

    /**
     * The columns of the form for a template: grouped by the standard field they were given, a group in the order its first column has in
     * the template, the columns no field was given as passthrough. When {@code creating} the SKU is typed and the responsible-person column
     * is left out (the person who creates is responsible); when editing the SKU and that column are shown and cannot be changed.
     */
    public Layout layout(Template template, SellerAccount account, Map<String, String> data, boolean creating) {
        Map<String, List<Field>> groups = new LinkedHashMap<>();
        List<Field> passthrough = new ArrayList<>();
        for (Slot slot : slots(template, data)) {
            Kind kind = slot.target() == null ? null : targets.find(account.marketplace(), slot.target()).map(StandardTargets.Target::kind).orElse(null);
            if (kind == Kind.MARKETPLACE_ITEM_ID || kind == Kind.OWNER && creating) {
                continue;
            }
            boolean readOnly = kind == Kind.OWNER || kind == Kind.SKU && !creating;
            String value = data.getOrDefault(slot.key(), "");
            boolean multiline = kind == Kind.LIST || kind == Kind.TEXT_OR_LIST || "description".equals(slot.target()) || value.indexOf('\n') >= 0;
            Field field = new Field(slot.key(), slot.header(), slot.target(), kind, readOnly, multiline, value);
            if (slot.target() == null) {
                passthrough.add(field);
            } else {
                groups.computeIfAbsent(slot.target(), k -> new ArrayList<>()).add(field);
            }
        }
        List<Group> list = new ArrayList<>();
        groups.forEach((target, fields) -> list.add(new Group(target, List.copyOf(fields))));
        return new Layout(List.copyOf(list), List.copyOf(passthrough));
    }

    private record Slot(String key, String header, String target) {
    }

    private List<Slot> slots(Template template, Map<String, String> data) {
        List<Slot> slots = new ArrayList<>();
        if (template.kind() == TemplateKind.ETSY_FIELDS) {
            for (TemplateColumn column : template.columns()) {
                List<String> keys = new ArrayList<>();
                for (StandardFields.ColumnUse use : content.uses(template, data)) {
                    if (column.key().equals(use.target())) {
                        keys.add(use.dataKey());
                    }
                }
                if (keys.isEmpty()) {
                    keys.add(column.key());
                }
                for (String key : keys) {
                    slots.add(new Slot(key, column.header(), column.key()));
                }
            }
            for (StandardFields.ColumnUse use : content.uses(template, data)) {
                if (use.target() == null || "owner".equals(use.target())) {
                    slots.add(new Slot(use.dataKey(), use.dataKey().startsWith("extra:") ? use.dataKey().substring(6) : use.dataKey(), use.target()));
                }
            }
            return slots;
        }
        for (StandardFields.ColumnUse use : content.uses(template, data)) {
            slots.add(new Slot(use.dataKey(), use.header().isBlank() ? use.dataKey() : use.header(), use.target()));
        }
        return slots;
    }

    /**
     * The listing as it would be with the typed columns (the keys are the template's column keys), built the way a save builds it: the same {@link #merge},
     * the same {@link ListingContent#build}, the same hash. Nothing is written and nothing is asked of the database, so it serves the test of text a person
     * has not saved (ADR-068). The role is the stored one unless the typed columns say otherwise (a parent SKU makes a child).
     *
     * @throws WorkspaceException a cell is longer than a sheet holds
     */
    public Listing draftOf(Listing listing, Template template, SellerAccount account, Map<String, String> posted) {
        return draftOf(listing, template, account, posted, null);
    }

    /** The same with the typed text printed on the product (ADR-105): null leaves the stored one. */
    public Listing draftOf(Listing listing, Template template, SellerAccount account, Map<String, String> posted, String typedDesignText) {
        typedDesignText = typedDesignText == null ? posted.get(DESIGN_KEY) : typedDesignText;
        String designText = typedDesignText == null ? listing.designText() : ListingContent.designText(typedDesignText);
        Layout layout = layout(template, account, listing.data(), false);
        Map<String, String> data = merge(template, listing.data(), layout, posted);
        Built built = content.build(account.marketplace(), template, data);
        ListingRole role = ListingContent.role(built, listing.role() == ListingRole.PARENT);
        return new Listing(listing.id(), listing.clientId(), listing.accountId(), listing.templateId(), listing.sku(),
                built.parentSku().isEmpty() ? null : built.parentSku(), role, built.title(), data, built.fields(),
                ListingContent.hash(data, role, designText), listing.ownerAccountId(), listing.status(), listing.source(), listing.clonedFrom(),
                listing.version(), listing.createdAt(), listing.updatedAt(), null).withDesignText(designText);
    }

    // ------------------------------------------------------------------ save

    /**
     * Saves what a person typed into the columns of a listing.
     *
     * @param posted the columns that were sent, by key; a column that was not sent is left as it is
     * @throws VersionConflict when the listing is not at {@code expectedVersion} any more
     */
    @Transactional
    public Saved save(Actor actor, UUID listingId, long expectedVersion, Map<String, String> posted) {
        return save(actor, listingId, expectedVersion, posted, null);
    }

    /** The same, as one listing of the save of a family (ADR-069): the history entry says which save, and the family does not follow the listing back to a draft. */
    @Transactional
    public Saved save(Actor actor, UUID listingId, long expectedVersion, Map<String, String> posted, UUID familySaveId) {
        return save(actor, listingId, expectedVersion, posted, familySaveId, true);
    }

    /**
     * The same; without {@code announce} the audit is not told of this listing on its own: the caller writes many listings and tells the audit once, in the queue
     * (ADR-073, a bulk fix).
     */
    @Transactional
    public Saved save(Actor actor, UUID listingId, long expectedVersion, Map<String, String> posted, UUID familySaveId, boolean announce) {
        return save(actor, listingId, expectedVersion, posted, null, familySaveId, announce);
    }

    /** The same with the typed text printed on the product (ADR-105): null leaves the stored one, blank removes it. */
    @Transactional
    public Saved save(Actor actor, UUID listingId, long expectedVersion, Map<String, String> posted, String typedDesignText, UUID familySaveId,
                      boolean announce) {
        typedDesignText = typedDesignText == null ? posted.get(DESIGN_KEY) : typedDesignText;
        Listing first = access.listing(actor, listingId).orElseThrow(() -> new WorkspaceException("listing.unknown"));
        if (!access.canEdit(actor, first.accountId(), first.ownerAccountId())) {
            throw new WorkspaceException("forbidden");
        }
        listings.lockAccount(first.accountId());
        Listing listing = access.listing(actor, listingId).orElseThrow(() -> new WorkspaceException("listing.unknown"));
        if (listing.version() != expectedVersion) {
            throw new VersionConflict(listing);
        }
        Template template = templates.find(actor.clientId(), listing.templateId()).orElseThrow(() -> new WorkspaceException("template.none"));
        SellerAccount account = accounts.find(actor.clientId(), listing.accountId()).orElseThrow(() -> new WorkspaceException("account.unknown"));
        Layout layout = layout(template, account, listing.data(), false);
        Map<String, String> data = merge(template, listing.data(), layout, posted);
        String designText = typedDesignText == null ? listing.designText() : ListingContent.designText(typedDesignText);
        if (data.equals(listing.data()) && Objects.equals(designText, listing.designText())) {
            return new Saved(listing, false, false);
        }
        return write(actor, listing, template, account, data, designText, ChangeKind.EDIT, expectedVersion, familySaveId, announce);
    }

    /**
     * Puts a text into "the text printed on the product" of a listing that has none (ADR-128). A text that is there stays, whoever wrote it. Nothing else of the
     * listing is built again, so a listing whose columns would not pass a save takes the text all the same.
     *
     * @param seen     the listing as the caller has just read it through {@link WorkspaceAccess#listing}
     * @param announce whether the audit is told; false when the caller tells it of another change of the same listing in the same transaction
     * @return empty when the listing has a text, or there is none to put in
     */
    @Transactional
    public Optional<Saved> fillDesignText(Actor actor, Listing seen, String typed, boolean announce) {
        String text = ListingContent.designText(typed);
        if (!access.canEdit(actor, seen.accountId(), seen.ownerAccountId())) {
            throw new WorkspaceException("forbidden");
        }
        if (text == null || seen.designText() != null) {
            return Optional.empty();
        }
        listings.lockAccount(seen.accountId());
        Listing listing = access.listing(actor, seen.id()).orElseThrow(() -> new WorkspaceException("listing.unknown"));
        if (listing.designText() != null) {
            return Optional.empty();
        }
        Listing state = new Listing(listing.id(), listing.clientId(), listing.accountId(), listing.templateId(), listing.sku(), listing.parentSku(), listing.role(),
                listing.title(), listing.data(), listing.fields(), ListingContent.hash(listing.data(), listing.role(), text), listing.ownerAccountId(),
                afterEdit(listing.status()), listing.source(), listing.clonedFrom(), listing.version(), listing.createdAt(), listing.updatedAt(), null)
                .withDesignText(text);
        return Optional.of(store(actor, listing, state, ChangeKind.EDIT, listing.version(), null, announce));
    }

    /** What was ready is not what is there now. */
    private static ListingStatus afterEdit(ListingStatus status) {
        return status == ListingStatus.READY_TO_EXPORT ? ListingStatus.DRAFT : status;
    }

    /** Updates metadata with the same account lock, permissions and version guard as a content edit. */
    @Transactional
    public void saveMarketplaceState(Actor actor, UUID listingId, long version, String itemId, String storeName, LiveStatus status) {
        Listing first = access.listing(actor, listingId).orElseThrow(() -> new WorkspaceException("listing.unknown"));
        listings.lockAccount(first.accountId());
        Listing listing = access.listing(actor, listingId).orElseThrow(() -> new WorkspaceException("listing.unknown"));
        if (!access.canEdit(actor, listing.accountId(), listing.ownerAccountId())) {
            throw new WorkspaceException("forbidden");
        }
        if (listing.version() != version) {
            throw new VersionConflict(listing);
        }
        String item = optionalCell(itemId);
        String store = optionalCell(storeName);
        var current = listing.marketplaceState();
        if (Objects.equals(item, current.itemId()) && Objects.equals(store, current.storeName()) && status == current.liveStatus()) {
            return;
        }
        if (!listings.updateMarketplaceState(listing, item, store, status, actor.accountId())) {
            throw new VersionConflict(listing);
        }
    }

    private static String optionalCell(String value) {
        String trimmed = value.strip();
        if (trimmed.codePointCount(0, trimmed.length()) > CELL_MAX) {
            throw new WorkspaceException("value.too_long");
        }
        return trimmed.isEmpty() ? null : trimmed;
    }

    /**
     * Writes new columns into a listing the caller holds the lock of and has checked the version of: the standard fields, the title, the role
     * and the hash are built from the columns, a listing that was "ready" goes back to a draft (what was ready is not what is there now), the
     * history entry is written and the audit is told. Used by the editor's save and by the restore of an earlier version.
     */
    Saved write(Actor actor, Listing listing, Template template, SellerAccount account, Map<String, String> data, ChangeKind kind,
                long expectedVersion) {
        return write(actor, listing, template, account, data, kind, expectedVersion, null);
    }

    /** A listing of a family is saved with its family: one that was ready makes the others that are ready go back to a draft too (ADR-069), unless a family save does it itself. */
    Saved write(Actor actor, Listing listing, Template template, SellerAccount account, Map<String, String> data, ChangeKind kind,
                long expectedVersion, UUID familySaveId) {
        return write(actor, listing, template, account, data, kind, expectedVersion, familySaveId, true);
    }

    Saved write(Actor actor, Listing listing, Template template, SellerAccount account, Map<String, String> data, ChangeKind kind,
                long expectedVersion, UUID familySaveId, boolean announce) {
        return write(actor, listing, template, account, data, listing.designText(), kind, expectedVersion, familySaveId, announce);
    }

    Saved write(Actor actor, Listing listing, Template template, SellerAccount account, Map<String, String> data, String designText, ChangeKind kind,
                long expectedVersion, UUID familySaveId, boolean announce) {
        Built built = content.build(account.marketplace(), template, data);
        ListingRole role = checkedRole(actor, account, listing.sku(), built);
        Listing state = new Listing(listing.id(), listing.clientId(), listing.accountId(), listing.templateId(), listing.sku(),
                built.parentSku().isEmpty() ? null : built.parentSku(), role, built.title(), data, built.fields(),
                ListingContent.hash(data, role, designText), listing.ownerAccountId(), afterEdit(listing.status()), listing.source(), listing.clonedFrom(),
                listing.version(), listing.createdAt(), listing.updatedAt(), null).withDesignText(designText);
        return store(actor, listing, state, kind, expectedVersion, familySaveId, announce);
    }

    /** Writes {@code state} over {@code listing}, with everything that follows a change of its content. */
    private Saved store(Actor actor, Listing listing, Listing state, ChangeKind kind, long expectedVersion, UUID familySaveId, boolean announce) {
        boolean wasReady = listing.status() == ListingStatus.READY_TO_EXPORT;
        if (!listings.updateContent(actor.clientId(), new Write(listing.id(), state, kind, actor.accountId(), expectedVersion), familySaveId)) {
            throw new VersionConflict(access.listing(actor, listing.id()).orElseThrow(() -> new WorkspaceException("listing.unknown")));
        }
        ReviewHooks review = familySaveId == null ? reviewOf(actor, listing.accountId()) : null;
        if (review != null) {
            // a set that waited is taken back, and the rows follow their parent; the content that was approved is told by its hash (ADR-072 §3)
            review.changed(actor, List.of(listing, state));
        } else if (wasReady && familySaveId == null && families() != null && families().memberOf(listing)) {
            families().followDraft(actor, state, false, null);
        }
        if (announce) {
            events.publishEvent(new WorkspaceEvents.ListingSaved(actor.clientId(), listing.id()));
        }
        log.info("Workspace listing {} of client {} written as {} (version {})", listing.id(), actor.clientId(), kind, expectedVersion + 1);
        return new Saved(access.listing(actor, listing.id()).orElseThrow(), true, wasReady);
    }

    /**
     * The role of a row and the checks of a parent: it is not its own parent, the parent is a listing of the account, a child names one.
     * The SKU the standard fields name must be the listing's own (the SKU column is not editable).
     */
    private ListingRole checkedRole(Actor actor, SellerAccount account, String sku, Built built) {
        if (!sku.equals(built.sku())) {
            throw new WorkspaceException("sku.fixed");
        }
        if (!built.parentSku().isEmpty()) {
            if (built.parentSku().equals(sku)) {
                throw new WorkspaceException("parent.self");
            }
            if (!listings.exists(actor.clientId(), account.id(), built.parentSku())) {
                throw new WorkspaceException("parent.missing");
            }
        } else if (built.explicitRole() == ListingRole.CHILD) {
            throw new WorkspaceException("parent.required");
        }
        return ListingContent.role(built, listings.parentsReferenced(actor.clientId(), account.id(), List.of(sku)).contains(sku));
    }

    /**
     * The columns after a form was posted: a column that was posted and is not read only takes the posted value (a blank one is dropped, as
     * the import drops a blank cell); a value that only differs by the line break a browser sends (CR LF for LF) is the stored value; every
     * other column is as it was. The result is in the order of the template.
     */
    /**
     * The key the text printed on the product (ADR-105) is typed under, among the columns of what a page sends: it is no column of any template, so
     * {@link #merge} does not read it. A page that does not send it keeps the stored text.
     */
    public static final String DESIGN_KEY = "@design";

    static Map<String, String> merge(Template template, Map<String, String> old, Layout layout, Map<String, String> posted) {
        Map<String, String> data = new LinkedHashMap<>(old);
        for (Field field : layout.all()) {
            if (field.readOnly() || !posted.containsKey(field.key())) {
                continue;
            }
            String value = lineBreaks(posted.get(field.key()));
            if (value.isBlank()) {
                data.remove(field.key());
            } else if (!old.containsKey(field.key()) || !lineBreaks(old.get(field.key())).equals(value)) {
                if (value.codePointCount(0, value.length()) > CELL_MAX) {
                    throw new WorkspaceException("value.too_long");
                }
                data.put(field.key(), value);
            }
        }
        return ListingContent.ordered(template, data);
    }

    private static String lineBreaks(String text) {
        return text == null ? "" : text.replace("\r\n", "\n").replace('\r', '\n');
    }

    // ------------------------------------------------------------------ a child added to a set (ADR-070 §3)

    /**
     * The listing a new child of a set would be: the columns of {@code sample} (a child of the set) with the SKU and the typed columns put over them, the responsible-person
     * column left out (the person responsible is {@code ownerId}), the standard fields, the title, the role and the hash built again by the same {@link ListingContent} an
     * import and a save use. Nothing is written and nothing is asked of the database, so the preview of the "add children" step and its write build the same thing. The
     * parent is the sample's own: the child belongs to the set of the sample.
     *
     * @param overrides columns by key; a blank value takes the column out
     * @throws WorkspaceException {@code mapping.sku.required} (the template has no SKU column), {@code value.too_long}
     */
    public Listing childOf(Listing sample, Template template, SellerAccount account, String sku, Map<String, String> overrides, UUID ownerId, ListingStatus status) {
        Layout layout = layout(template, account, sample.data(), true);
        Field skuField = layout.all().stream().filter(f -> f.kind() == Kind.SKU).findFirst().orElseThrow(() -> new WorkspaceException("mapping.sku.required"));
        Map<String, String> data = new LinkedHashMap<>(sample.data());
        for (StandardFields.ColumnUse use : content.uses(template, data)) {
            Kind kind = use.target() == null ? null : targets.find(account.marketplace(), use.target()).map(StandardTargets.Target::kind).orElse(null);
            if (kind == Kind.OWNER || kind == Kind.ACTION || kind == Kind.MARKETPLACE_ITEM_ID) {
                data.remove(use.dataKey());
            }
        }
        data.put(skuField.key(), sku);
        for (Map.Entry<String, String> entry : overrides.entrySet()) {
            String value = lineBreaks(entry.getValue());
            if (value.isBlank()) {
                data.remove(entry.getKey());
            } else if (value.codePointCount(0, value.length()) > CELL_MAX) {
                throw new WorkspaceException("value.too_long");
            } else {
                data.put(entry.getKey(), value);
            }
        }
        Map<String, String> ordered = ListingContent.ordered(template, data);
        Built built = content.build(account.marketplace(), template, ordered);
        ListingRole role = ListingContent.role(built, false);
        return new Listing(UUID.randomUUID(), sample.clientId(), sample.accountId(), template.id(), sku, built.parentSku().isEmpty() ? null : built.parentSku(), role,
                built.title(), ordered, built.fields(), ListingContent.hash(ordered, role, sample.designText()), ownerId, status, ListingSource.CLONE,
                sample.id(), 0, null, null, null).withDesignText(sample.designText());
    }

    /**
     * Writes listings made by {@link #childOf}: one batch, history entry CLONE, and the background audit is told through the event an import uses. The caller holds the lock
     * of the account and a transaction and has checked the SKUs against the account.
     */
    public void insertChildren(Actor actor, List<Listing> children) {
        if (children.isEmpty()) {
            return;
        }
        List<Write> writes = new ArrayList<>();
        for (Listing child : children) {
            writes.add(new Write(child.id(), child, ChangeKind.CLONE, actor.accountId(), 0));
        }
        listings.insertAll(actor.clientId(), writes);
        events.publishEvent(new WorkspaceEvents.ListingsImported(actor.clientId(), children.get(0).accountId(), children.stream().map(Listing::id).toList(),
                actor.accountId()));
    }

    // ------------------------------------------------------------------ create

    /** The template a new listing of this account is written in: the Etsy fields, or the newest Amazon bulk template. */
    public Template templateForNew(UUID clientId, SellerAccount account) {
        if (account.marketplace() == WorkspaceTypes.Marketplace.ETSY) {
            return templateService.ensureEtsy(clientId, account.id());
        }
        return templates.current(clientId, account.id(), TemplateKind.AMAZON_BULK).orElseThrow(() -> new WorkspaceException("template.none"));
    }

    /**
     * Creates a listing from the typed columns (source NEW, draft, the creator responsible). The SKU is required and unique in the account;
     * the lock of the account is taken, so two people typing the same SKU cannot both succeed.
     */
    @Transactional
    public Listing create(Actor actor, UUID accountId, Map<String, String> posted) {
        SellerAccount account = accounts.find(actor.clientId(), accountId).orElseThrow(() -> new WorkspaceException("account.unknown"));
        if (access.projects() != null) {
            // ADR-066: a new listing is written into the account's project, so the person must be able to write there (and to see it at all)
            if (!access.sees(actor, account)) {
                throw new WorkspaceException("account.unknown");
            }
            if (!access.can(actor, com.thanhdatpb.listingguard.api.workspace.project.ProjectPermissions.Operation.IMPORT, accountId, null)) {
                throw new WorkspaceException("forbidden");
            }
        }
        if (!account.enabled()) {
            throw new WorkspaceException("account.disabled");
        }
        listings.lockAccount(accountId);
        Template template = templateForNew(actor.clientId(), account);
        Layout layout = layout(template, account, Map.of(), true);
        Map<String, String> data = merge(template, Map.of(), layout, posted);
        Built built = content.build(account.marketplace(), template, data);
        String sku = built.sku();
        if (sku.isEmpty()) {
            throw new WorkspaceException("sku.required");
        }
        if (sku.codePointCount(0, sku.length()) > ListingImportService.SKU_MAX) {
            throw new WorkspaceException("sku.long");
        }
        if (listings.exists(actor.clientId(), accountId, sku)) {
            throw new WorkspaceException("sku.duplicate");
        }
        if (!built.parentSku().isEmpty()) {
            if (built.parentSku().equals(sku)) {
                throw new WorkspaceException("parent.self");
            }
            if (!listings.exists(actor.clientId(), accountId, built.parentSku())) {
                throw new WorkspaceException("parent.missing");
            }
        } else if (built.explicitRole() == ListingRole.CHILD) {
            throw new WorkspaceException("parent.required");
        }
        ListingRole role = ListingContent.role(built, false);
        UUID id = UUID.randomUUID();
        Listing state = new Listing(id, actor.clientId(), accountId, template.id(), sku, built.parentSku().isEmpty() ? null : built.parentSku(), role,
                built.title(), data, built.fields(), ListingContent.hash(data, role), actor.accountId(), ListingStatus.DRAFT, ListingSource.NEW,
                null, 0, null, null, null);
        listings.insertAll(actor.clientId(), List.of(new Write(id, state, ChangeKind.NEW, actor.accountId(), 0)));
        ReviewHooks review = state.parentSku() == null ? null : reviewOf(actor, accountId);
        if (review != null) {
            review.changed(actor, List.of(state));
        }
        events.publishEvent(new WorkspaceEvents.ListingSaved(actor.clientId(), id));
        log.info("Workspace listing {} of client {} created in account {}", id, actor.clientId(), accountId);
        return access.listing(actor, id).orElseThrow();
    }
}
