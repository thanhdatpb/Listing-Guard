package com.thanhdatpb.listingguard.api.app.listings;

import com.thanhdatpb.listingguard.api.app.AppNavEnabled;
import com.thanhdatpb.listingguard.api.app.Coded;
import com.thanhdatpb.listingguard.api.app.Viewer;
import com.thanhdatpb.listingguard.api.app.designcheck.DesignHandoffScreen;
import com.thanhdatpb.listingguard.api.app.listings.ListingCreateView.CloneBody;
import com.thanhdatpb.listingguard.api.app.listings.ListingCreateView.CloneItem;
import com.thanhdatpb.listingguard.api.app.listings.ListingCreateView.ClonePreview;
import com.thanhdatpb.listingguard.api.app.listings.ListingCreateView.CloneUnmapped;
import com.thanhdatpb.listingguard.api.app.listings.ListingCreateView.Made;
import com.thanhdatpb.listingguard.api.app.listings.ListingCreateView.NewBody;
import com.thanhdatpb.listingguard.api.app.listings.ListingCreateView.NewDesign;
import com.thanhdatpb.listingguard.api.app.listings.ListingCreateView.NewField;
import com.thanhdatpb.listingguard.api.app.listings.ListingCreateView.NewForm;
import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
import com.thanhdatpb.listingguard.api.workspace.ListingCloner;
import com.thanhdatpb.listingguard.api.workspace.ListingEditor;
import com.thanhdatpb.listingguard.api.workspace.SkuPlan;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Template;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.WorkspaceException;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ListingRole;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.Marketplace;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyNew;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/**
 * "Tạo listing" and "Nhân bản" (ADR-094, step 7f). A new listing is typed into the columns of the newest template of the account and made as a draft the person is
 * responsible for; a clone copies listings (with the children of a parent when asked) into the same or another account of the marketplace, with new SKUs, and
 * shows what it would write before it writes anything. Every rule is the Console's, which this replaces: {@link ListingEditor}, {@code FamilyNew} and
 * {@link ListingCloner} do the work, so the account is locked for the write and the SKU rules, the template mapping and the project's permissions are theirs. A
 * refusal a person can act on is an answer; an account or a listing they may not see is a 404 and one they may not write to a 403.
 *
 * <p>A seller can make a listing of a design they were given (ADR-124): the form then has only the accounts of the design's project, and the design is attached to
 * the listing right after it is made.
 */
@Service
@ConditionalOnExpression(AppNavEnabled.EXPRESSION + " && ${listing-guard.workspace.families.enabled:false} && ${listing-guard.workspace.listing-page.enabled:false}")
public class ListingCreateScreen {

    private final WorkspaceAccess access;
    private final ListingEditor editor;
    private final ListingCloner cloner;
    private final ObjectProvider<FamilyNew> familyNew;
    private final ConsoleMessages messages;
    private final ObjectProvider<DesignHandoffScreen> designs;

    ListingCreateScreen(WorkspaceAccess access, ListingEditor editor, ListingCloner cloner, ObjectProvider<FamilyNew> familyNew, ConsoleMessages messages,
                        ObjectProvider<DesignHandoffScreen> designs) {
        this.designs = designs;
        this.access = access;
        this.editor = editor;
        this.cloner = cloner;
        this.familyNew = familyNew;
        this.messages = messages;
    }

    private static UUID uuid(String text) {
        try {
            return text == null || text.isBlank() ? null : UUID.fromString(text.strip());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private String market(Marketplace marketplace) {
        return messages.get("workspace.marketplace." + marketplace.name().toLowerCase(Locale.ROOT));
    }

    // ------------------------------------------------------------------ a new listing

    /** Whether an id was asked for at all: one that is no id is one nobody has. */
    private static boolean asked(String id) {
        return id != null && !id.isBlank();
    }

    /** A design the person was given, by its id; empty for one that is not with them, and while the design check is off. */
    private Optional<DesignHandoffScreen.ForListing> design(Viewer viewer, String designId) {
        UUID id = uuid(designId);
        DesignHandoffScreen given = designs.getIfAvailable();
        return id == null || given == null ? Optional.empty() : given.forListing(viewer, id);
    }

    /**
     * The accounts to choose from, or the form of the account asked for; empty for an account or a design the person may not see. With a design only the accounts of
     * its project are there, and the form of an only one comes at once.
     */
    public Optional<NewForm> form(Viewer viewer, String accountId, String designId) {
        Actor actor = viewer.actor();
        UUID id = uuid(accountId);
        if (asked(accountId) && id == null) {
            return Optional.empty();
        }
        DesignHandoffScreen.ForListing given = asked(designId) ? design(viewer, designId).orElse(null) : null;
        if (asked(designId) && given == null) {
            return Optional.empty();
        }
        NewDesign design = given == null ? null : new NewDesign(given.id(), given.name());
        if (given != null && given.problem() != null) {
            return Optional.of(new NewForm(List.of(), null, null, List.of(), List.of(), false, given.problem(), design));
        }
        if (id == null) {
            List<SellerAccount> accounts = access.accounts(actor).stream().filter(SellerAccount::enabled)
                    .filter(account -> given == null || given.projectId().equals(account.projectId())).toList();
            if (given == null || accounts.size() != 1) {
                return Optional.of(new NewForm(accounts.stream().map(a -> new Coded(a.id().toString(), a.name())).toList(), null, null, List.of(), List.of(), false,
                        null, design));
            }
            id = accounts.get(0).id();
        }
        Optional<SellerAccount> found = access.account(actor, id).filter(account -> given == null || given.projectId().equals(account.projectId()));
        if (found.isEmpty()) {
            return Optional.empty();
        }
        SellerAccount account = found.get();
        String problem = account.enabled() ? null : messages.get("workspace.error.account.disabled");
        List<NewField> fields = new ArrayList<>();
        List<NewField> extra = new ArrayList<>();
        if (problem == null) {
            try {
                Template template = editor.templateForNew(actor.clientId(), account);
                ListingEditor.Layout layout = editor.layout(template, account, Map.of(), true);
                layout.groups().forEach(group -> group.fields().forEach(field -> fields.add(field(field))));
                layout.passthrough().forEach(field -> extra.add(field(field)));
            } catch (WorkspaceException e) {
                problem = messages.get("workspace.error." + e.code());
            }
        }
        FamilyNew byPattern = familyNew.getIfAvailable();
        return Optional.of(new NewForm(List.of(), new Coded(account.id().toString(), account.name()), market(account.marketplace()), fields, extra,
                byPattern != null && byPattern.offers(actor, account), problem, design));
    }

    private NewField field(ListingEditor.Field field) {
        return new NewField(field.key(), field.header(), field.target() == null ? "" : messages.get("workspace.target." + field.target()), field.multiline());
    }

    /**
     * Makes the listing; empty for an account or a design the person may not see. The design is attached once the listing is there: when that fails the listing stays,
     * the answer says so and the design is still the person's to attach.
     */
    public Optional<Made> create(Viewer viewer, NewBody body) {
        if (body == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        Actor actor = viewer.actor();
        UUID id = uuid(body.account());
        Optional<SellerAccount> account = id == null ? Optional.empty() : access.account(actor, id);
        if (account.isEmpty()) {
            return Optional.empty();
        }
        DesignHandoffScreen.ForListing given = asked(body.design()) ? design(viewer, body.design()).orElse(null) : null;
        if (asked(body.design()) && (given == null || !given.projectId().equals(account.get().projectId()))) {
            return Optional.empty();
        }
        if (given != null && given.problem() != null) {
            return Optional.of(new Made("REJECTED", given.problem(), null, null, 0));
        }
        Map<String, String> typed = new LinkedHashMap<>();
        if (body.values() != null) {
            body.values().forEach((key, value) -> {
                if (key != null && value != null) {
                    typed.put(key, value);
                }
            });
        }
        try {
            FamilyNew byPattern = familyNew.getIfAvailable();
            Listing created = byPattern != null ? byPattern.create(actor, account.get().id(), typed) : editor.create(actor, account.get().id(), typed);
            String notice = given == null ? messages.get("workspace.new.created") : designs.getObject().attachNew(viewer, given, created.id());
            return Optional.of(new Made("DONE", notice, created.id().toString(), account.get().id().toString(), 1));
        } catch (WorkspaceException e) {
            if ("forbidden".equals(e.code())) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN);
            }
            return Optional.of(new Made("REJECTED", messages.get("workspace.error." + e.code()), null, null, 0));
        }
    }

    // ------------------------------------------------------------------ clone

    /** What the clone would write, as the person asked for it; empty when one of the listings is not theirs to see. */
    public Optional<ClonePreview> preview(Viewer viewer, CloneBody body) {
        Actor actor = viewer.actor();
        List<UUID> ids = ids(body);
        try {
            ListingCloner.Request request = request(actor, ids, body);
            return Optional.of(preview(actor, ids, request, cloner.preview(actor, request)));
        } catch (WorkspaceException e) {
            if ("clone.listing.unknown".equals(e.code())) {
                return Optional.empty();
            }
            if ("forbidden".equals(e.code())) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN);
            }
            return Optional.of(new ClonePreview(null, null, List.of(), false, false, false, "pattern", false, ListingCloner.MAX, 0, 0, List.of(), List.of(), List.of(),
                    List.of(), List.of(messages.get("workspace.error." + e.code()))));
        }
    }

    /** Writes the clone the person saw; the listings come as drafts they are responsible for. */
    public Optional<Made> clone(Viewer viewer, CloneBody body) {
        Actor actor = viewer.actor();
        List<UUID> ids = ids(body);
        try {
            ListingCloner.Request request = request(actor, ids, body);
            List<Listing> created = cloner.clone(actor, request);
            String notice = messages.get("workspace.clone.done", created.size());
            Optional<Listing> parent = created.stream().filter(l -> l.role() == ListingRole.PARENT).findFirst();
            String open = null;
            if (parent.isPresent() && created.stream().allMatch(l -> l.id().equals(parent.get().id()) || parent.get().sku().equals(l.parentSku()))) {
                open = parent.get().id().toString();
            } else if (created.size() == 1) {
                open = created.get(0).id().toString();
            }
            return Optional.of(new Made("DONE", notice, open, request.targetAccountId().toString(), created.size()));
        } catch (WorkspaceException e) {
            if ("clone.listing.unknown".equals(e.code())) {
                return Optional.empty();
            }
            if ("forbidden".equals(e.code())) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN);
            }
            return Optional.of(new Made("REJECTED", messages.get("workspace.error." + e.code()), null, null, 0));
        }
    }

    private static List<UUID> ids(CloneBody body) {
        if (body == null || body.ids() == null || body.ids().isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        List<UUID> ids = new ArrayList<>();
        for (String text : body.ids()) {
            UUID id = uuid(text);
            if (id == null) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
            }
            if (!ids.contains(id)) {
                ids.add(id);
            }
        }
        return ids;
    }

    private ListingCloner.Request request(Actor actor, List<UUID> ids, CloneBody body) {
        UUID target = uuid(body.target());
        if (target == null) {
            Listing first = access.listing(actor, ids.get(0)).orElseThrow(() -> new WorkspaceException("clone.listing.unknown"));
            target = first.accountId();
        }
        Map<UUID, String> manual = new LinkedHashMap<>();
        if (body.manual() != null) {
            body.manual().forEach((key, value) -> {
                UUID id = uuid(key);
                if (id != null && value != null) {
                    manual.put(id, value);
                }
            });
        }
        Map<String, String> unmapped = new LinkedHashMap<>();
        if (body.map() != null) {
            body.map().forEach((key, value) -> {
                if (key != null && value != null && !value.isBlank()) {
                    unmapped.put(key, value);
                }
            });
        }
        SkuPlan.Mode mode = "manual".equals(body.skuMode()) ? SkuPlan.Mode.MANUAL : SkuPlan.Mode.PATTERN;
        // ADR-070 section 2: the project has the patterns, so the SKUs are theirs unless the person chose another way
        if (cloner.patterns().isPresent() && projectSkus(actor, target, ids, body.family()) && (body.skuMode() == null || "project".equals(body.skuMode()))) {
            mode = SkuPlan.Mode.PROJECT;
        }
        Integer from;
        int width;
        try {
            from = body.numberFrom() == null || body.numberFrom().isBlank() ? null : Integer.valueOf(body.numberFrom().strip());
            width = body.numberWidth() == null || body.numberWidth().isBlank() ? 0 : Integer.parseInt(body.numberWidth().strip());
        } catch (NumberFormatException e) {
            throw new WorkspaceException("params.invalid");
        }
        SkuPlan plan = new SkuPlan(mode, body.prefix(), body.suffix(), body.find(), body.replace(), from, width, manual);
        return new ListingCloner.Request(target, ids, body.family(), plan, unmapped, body.custom());
    }

    /** Whether the SKU patterns of the project of the target account can make the SKUs of this clone. */
    private boolean projectSkus(Actor actor, UUID target, List<UUID> ids, boolean family) {
        if (cloner.patterns().isEmpty()) {
            return false;
        }
        SellerAccount account = access.account(actor, target).orElse(null);
        if (account == null || account.marketplace() != Marketplace.AMAZON) {
            return false;
        }
        Map<UUID, Listing> found = access.listings(actor, ids);
        boolean parents = found.values().stream().anyMatch(l -> l.parentSku() == null);
        boolean children = found.values().stream().anyMatch(l -> l.parentSku() != null)
                || family && found.values().stream().anyMatch(l -> l.role() == ListingRole.PARENT);
        return cloner.patterns().get().available(actor.clientId(), account, parents, children);
    }

    private ClonePreview preview(Actor actor, List<UUID> ids, ListingCloner.Request request, ListingCloner.Preview preview) {
        List<CloneItem> items = preview.items().stream().map(item -> new CloneItem(item.sourceId().toString(), item.sourceSku(), item.newSku(), item.title(),
                messages.get("workspace.role." + item.role().toLowerCase(Locale.ROOT)), item.problems().stream().map(this::problem).toList(), item.parentSku())).toList();
        List<CloneUnmapped> unmapped = preview.unmapped().stream().map(column -> new CloneUnmapped(column.sourceKey(),
                column.sourceHeader(), column.target() == null ? "" : column.target(), column.filled(), column.chosen() == null ? "" : column.chosen())).toList();
        List<Coded> free = preview.free().stream().map(column -> new Coded(column.key(), column.header())).toList();
        List<Coded> targets = cloner.targetsFor(actor.clientId(), preview.source().marketplace()).stream().map(a -> new Coded(a.id().toString(), a.name())).toList();
        return new ClonePreview(preview.source().name(), new Coded(preview.target().id().toString(), preview.target().name()), targets, preview.sameAccount(),
                preview.source().marketplace() == Marketplace.AMAZON, projectSkus(actor, request.targetAccountId(), ids, request.withChildren()),
                request.sku().mode() == SkuPlan.Mode.PROJECT ? "project" : request.sku().mode() == SkuPlan.Mode.MANUAL ? "manual" : "pattern", preview.canWrite(),
                ListingCloner.MAX, preview.pairs().size(), preview.customizations(), items, unmapped, free,
                preview.notices().stream().map(n -> messages.get("workspace.clone.notice." + n.code(), n.count())).toList(),
                preview.problems().stream().map(this::problem).toList());
    }

    private String problem(String code) {
        return messages.get("workspace.clone.problem." + code);
    }
}
