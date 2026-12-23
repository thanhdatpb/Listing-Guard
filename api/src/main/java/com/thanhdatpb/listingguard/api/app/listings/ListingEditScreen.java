package com.thanhdatpb.listingguard.api.app.listings;

import com.thanhdatpb.listingguard.api.app.AppNavEnabled;
import com.thanhdatpb.listingguard.api.app.Viewer;
import com.thanhdatpb.listingguard.api.app.listings.ListingPageScreen.Found;
import com.thanhdatpb.listingguard.api.app.listings.ListingPageView.Checked;
import com.thanhdatpb.listingguard.api.app.listings.ListingPageView.CheckedRow;
import com.thanhdatpb.listingguard.api.app.listings.ListingPageView.ConflictCell;
import com.thanhdatpb.listingguard.api.app.listings.ListingPageView.ConflictRow;
import com.thanhdatpb.listingguard.api.app.listings.ListingPageView.Edit;
import com.thanhdatpb.listingguard.api.app.listings.ListingPageView.EditRow;
import com.thanhdatpb.listingguard.api.app.listings.ListingPageView.MarketplaceEdit;
import com.thanhdatpb.listingguard.api.app.listings.ListingPageView.Saved;
import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
import com.thanhdatpb.listingguard.api.console.workspace.FamilyPageViews;
import com.thanhdatpb.listingguard.api.console.workspace.FindingsPanel;
import com.thanhdatpb.listingguard.api.console.workspace.WorkspaceAuditViews;
import com.thanhdatpb.listingguard.api.workspace.ListingEditor;
import com.thanhdatpb.listingguard.api.workspace.ListingHistory;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.WorkspaceException;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceListings.HistorySnapshot;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Template;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTemplates;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ListingStatus;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.LiveStatus;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyModels.CellConflict;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyModels.Family;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyModels.FamilyConflict;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyModels.RowConflict;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyModels.RowFailure;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyModels.RowInput;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyModels.SaveResult;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyService;
import com.thanhdatpb.listingguard.api.workspace.page.DraftCheckLimiter;
import com.thanhdatpb.listingguard.api.workspace.page.DraftChecker;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/**
 * What a person does on the page of a listing or a set that changes it or tests it (ADR-094, step 7b): save what they typed into the grid, test it without
 * saving, and save the marketplace state of a listing that stands alone. Every rule is the Console's, which this replaces: one transaction under the lock of the
 * account, a version that is the one the page was made from (a listing somebody else saved is a conflict that lists the cells, never an overwrite), a set that was
 * ready going back to a draft as a whole, and a test that writes nothing and is bounded per person. A refusal that a person can act on is an answer
 * ({@code CONFLICT}, {@code REJECTED}, {@code LIMITED}); a listing they may not see or change is a 404 or a 403.
 */
@Service
@ConditionalOnExpression(AppNavEnabled.EXPRESSION + " && ${listing-guard.workspace.families.enabled:false} && ${listing-guard.workspace.listing-page.enabled:false}")
public class ListingEditScreen {

    private final ListingPageScreen pages;
    private final FamilyService families;
    private final FamilyPageViews views;
    private final ListingEditor editor;
    private final ListingHistory history;
    private final WorkspaceAccess access;
    private final WorkspaceTemplates templates;
    private final ObjectProvider<DraftChecker> checker;
    private final ObjectProvider<WorkspaceAuditViews> auditViews;
    private final ConsoleMessages messages;

    ListingEditScreen(ListingPageScreen pages, FamilyService families, FamilyPageViews views, ListingEditor editor, ListingHistory history, WorkspaceAccess access,
                      WorkspaceTemplates templates, ObjectProvider<DraftChecker> checker, ObjectProvider<WorkspaceAuditViews> auditViews, ConsoleMessages messages) {
        this.pages = pages;
        this.families = families;
        this.views = views;
        this.editor = editor;
        this.history = history;
        this.access = access;
        this.templates = templates;
        this.checker = checker;
        this.auditViews = auditViews;
        this.messages = messages;
    }

    // ------------------------------------------------------------------ save

    /** Saves the typed rows; empty for a page the person may not see. */
    public Optional<Saved> save(Viewer viewer, UUID id, Edit edit) {
        Optional<Found> found = pages.find(viewer, id);
        if (found.isEmpty()) {
            return Optional.empty();
        }
        Actor actor = found.get().actor();
        Family family = found.get().family();
        Map<UUID, Map<String, String>> typed = typedRows(family, edit);
        if (typed.isEmpty()) {
            return Optional.of(new Saved("UNCHANGED", messages.get("workspace.edit.unchanged"), List.of()));
        }
        try {
            return Optional.of(found.get().single() ? saveOne(actor, found.get(), edit.rows().get(0)) : saveSet(actor, family, edit));
        } catch (FamilyConflict conflict) {
            return Optional.of(new Saved("CONFLICT", messages.get("app.listing.conflict"), conflict.rows().stream().map(this::conflictRow).toList()));
        } catch (ListingEditor.VersionConflict conflict) {
            return Optional.of(new Saved("CONFLICT", messages.get("app.listing.conflict"),
                    List.of(conflictRow(actor, conflict.current(), found.get().account(), edit.rows().get(0)))));
        } catch (RowFailure failure) {
            return Optional.of(new Saved("REJECTED", messages.get("workspace.family.error.row", failure.sku(), messages.get("workspace.error." + failure.code())), List.of()));
        } catch (WorkspaceException e) {
            throw refusal(e);
        }
    }

    private Saved saveSet(Actor actor, Family family, Edit edit) {
        List<RowInput> inputs = new ArrayList<>();
        for (EditRow row : edit.rows()) {
            inputs.add(new RowInput(UUID.fromString(row.id()), row.version(), row.values() == null ? Map.of() : row.values()));
        }
        SaveResult saved = families.save(actor, family.rootId(), inputs);
        if (saved.changed() == 0) {
            return new Saved("UNCHANGED", messages.get("workspace.family.saved.none"), List.of());
        }
        return new Saved("SAVED", messages.get(saved.revertedToDraft() ? "workspace.family.saved.draft" : "workspace.family.saved", saved.changed(), saved.unchanged()),
                List.of());
    }

    private Saved saveOne(Actor actor, Found found, EditRow row) {
        ListingEditor.Saved saved = editor.save(actor, found.listing().id(), row.version(), row.values() == null ? Map.of() : row.values());
        if (!saved.changed()) {
            return new Saved("UNCHANGED", messages.get("workspace.edit.unchanged"), List.of());
        }
        boolean released = saved.listing().status() == ListingStatus.EXPORTED || saved.listing().status() == ListingStatus.LIVE;
        return new Saved("SAVED", messages.get(saved.readyReverted() ? "workspace.edit.saved.draft" : released ? "workspace.edit.saved.reexport" : "workspace.edit.saved"),
                List.of());
    }

    /** The rows the person sent that are rows of the set; a row that is not one is not a request this page could have made. */
    static Map<UUID, Map<String, String>> typedRows(Family family, Edit edit) {
        if (edit == null || edit.rows() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        Map<UUID, Map<String, String>> typed = new LinkedHashMap<>();
        for (EditRow row : edit.rows()) {
            UUID rowId = uuid(row.id());
            if (rowId == null || family.members().stream().noneMatch(member -> member.id().equals(rowId))) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
            }
            typed.put(rowId, row.values() == null ? Map.of() : row.values());
        }
        if (family.children().isEmpty() && edit.rows().size() > 1) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        return typed;
    }

    private ConflictRow conflictRow(RowConflict row) {
        return new ConflictRow(row.listingId().toString(), row.sku(), row.cells().stream().map(this::conflictCell).toList());
    }

    private ConflictCell conflictCell(CellConflict cell) {
        return new ConflictCell(cell.key(), ListingEditor.DESIGN_KEY.equals(cell.key()) ? messages.get("workspace.audit.field.design_text")
                : cell.header() == null || cell.header().isBlank() ? cell.key() : cell.header(), cell.base(), cell.yours(), cell.theirs(),
                cell.yoursChanged(), cell.theirsChanged());
    }

    /** The cells of a listing that stands alone that two people changed: what it was when the page was opened, what was typed and what is stored now. */
    private ConflictRow conflictRow(Actor actor, Listing current, SellerAccount account, EditRow row) {
        Template template = templates.find(actor.clientId(), current.templateId()).orElseThrow();
        Optional<HistorySnapshot> snapshot = history.snapshot(actor.clientId(), current.id(), row.version());
        Map<String, String> was = snapshot.map(HistorySnapshot::data).orElse(null);
        Map<String, String> typed = row.values() == null ? Map.of() : row.values();
        List<ConflictCell> cells = new ArrayList<>();
        for (ListingEditor.Field field : editor.layout(template, account, current.data(), false).all()) {
            if (field.readOnly()) {
                continue;
            }
            String theirs = current.data().getOrDefault(field.key(), "");
            String yours = typed.containsKey(field.key()) ? typed.get(field.key()).replace("\r\n", "\n") : theirs;
            String before = was == null ? null : was.getOrDefault(field.key(), "");
            boolean theirsChanged = before != null && !before.equals(theirs);
            boolean yoursChanged = before == null ? !yours.equals(theirs) : !yours.equals(before);
            if (theirsChanged || yoursChanged) {
                cells.add(new ConflictCell(field.key(), field.header().isBlank() ? field.key() : field.header(), before, yours, theirs, yoursChanged, theirsChanged));
            }
        }
        String typedDesign = typed.get(ListingEditor.DESIGN_KEY);
        String theirDesign = normalized(current.designText());
        String yourDesign = typedDesign == null ? theirDesign : normalized(typedDesign).strip();
        String designBefore = snapshot.map(s -> normalized(s.designText())).orElse(null);
        boolean theirDesignChanged = designBefore != null && !designBefore.equals(theirDesign);
        boolean yourDesignChanged = designBefore == null ? !yourDesign.equals(theirDesign) : !yourDesign.equals(designBefore);
        if (theirDesignChanged || yourDesignChanged) {
            cells.add(new ConflictCell(ListingEditor.DESIGN_KEY, messages.get("workspace.audit.field.design_text"), designBefore, yourDesign, theirDesign,
                    yourDesignChanged, theirDesignChanged));
        }
        return new ConflictRow(current.id().toString(), current.sku(), cells);
    }

    // ------------------------------------------------------------------ the test of unsaved text

    /**
     * What the checks say of the text that was typed, which nothing saves: no result, finding, history entry or quota is written. Only the rows whose text differs
     * from what is stored are tested; none of them is {@code NOTHING}.
     */
    public Optional<Checked> check(Viewer viewer, UUID id, Edit edit) {
        Optional<Found> found = pages.find(viewer, id);
        DraftChecker draftChecker = checker.getIfAvailable();
        WorkspaceAuditViews audit = auditViews.getIfAvailable();
        if (found.isEmpty() || draftChecker == null || audit == null) {
            return Optional.empty();
        }
        Actor actor = found.get().actor();
        Family family = found.get().family();
        Map<UUID, Map<String, String>> typed = typedRows(family, edit);
        if (family.members().stream().noneMatch(member -> access.canEdit(actor, member.accountId(), member.ownerAccountId()))) {
            // nothing of the set is the person's to change, so there is nothing for them to test
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        Map<UUID, Long> versions = new HashMap<>();
        edit.rows().forEach(row -> versions.put(UUID.fromString(row.id()), row.version()));
        List<DraftChecker.Draft> drafts = new ArrayList<>();
        for (Listing member : family.members()) {
            Map<String, String> row = typed.get(member.id());
            if (row == null || !access.canEdit(actor, member.accountId(), member.ownerAccountId())) {
                continue;
            }
            boolean changed = false;
            for (Map.Entry<String, String> cell : row.entrySet()) {
                String stored = ListingEditor.DESIGN_KEY.equals(cell.getKey()) ? member.designText() : member.data().get(cell.getKey());
                changed |= !normalized(cell.getValue()).equals(normalized(stored));
            }
            if (changed) {
                drafts.add(new DraftChecker.Draft(member.id(), row));
            }
        }
        if (drafts.isEmpty()) {
            return Optional.of(new Checked("NOTHING", messages.get("workspace.family.check.none"), null, List.of()));
        }
        Map<UUID, DraftChecker.Item> items = new LinkedHashMap<>();
        try {
            draftChecker.check(actor, drafts).items().forEach(item -> items.put(item.listingId(), item));
        } catch (DraftCheckLimiter.Limited e) {
            return Optional.of(new Checked("LIMITED", messages.get("workspace.page.check.limited", e.retryAfterSeconds()), (int) e.retryAfterSeconds(), List.of()));
        } catch (WorkspaceException e) {
            if ("forbidden".equals(e.code()) || WorkspaceException.UNKNOWN_LISTING.equals(e.code())) {
                throw refusal(e);
            }
            return Optional.of(new Checked("REJECTED", messages.get("workspace.error." + e.code()), null, List.of()));
        }
        FamilyPageViews.Page page = views.build(actor, family, found.get().account(), new FamilyPageViews.Typed(typed, versions), items, null);
        FamilyPageViews.Shown shown = views.shown(actor, family, found.get().account());
        Map<UUID, String> names = PreviewVariants.of(family, null).names();
        List<CheckedRow> rows = new ArrayList<>();
        for (FamilyPageViews.GridRow row : page.rows()) {
            DraftChecker.Item item = items.get(row.id());
            if (item == null) {
                continue;
            }
            FindingsPanel panel = page.draftPanels().get(row.id());
            String error = item.valid() ? null : messages.get("workspace.error." + item.errorCode());
            // a finding of typed text is not stored: there is nothing to check again at the USPTO
            ListingPageView.Findings findings = panel == null ? null : pages.findingsOf(panel, shown, pages.risk(row.auditCode()), panel.checkedAt(), false, Map.of());
            rows.add(new CheckedRow(pages.row(row, typedDesign(typed, family, row.id())).named(names.getOrDefault(row.id(), "")), findings, item.valid(), error));
        }
        return Optional.of(new Checked("CHECKED", messages.get("workspace.family.check.done", rows.size()), null, rows));
    }

    /** The printed text a tested row shows: what was typed, else what is stored. */
    private static String typedDesign(Map<UUID, Map<String, String>> typed, Family family, UUID id) {
        String value = typed.getOrDefault(id, Map.of()).get(ListingEditor.DESIGN_KEY);
        return value != null ? value : ListingPageScreen.printed(family).getOrDefault(id, "");
    }

    private static String normalized(String text) {
        return text == null ? "" : text.replace("\r\n", "\n").replace('\r', '\n');
    }

    // ------------------------------------------------------------------ the marketplace state

    /** Saves the item id, the store and the live status of a listing that stands alone; empty for a page the person may not see or a listing of a set. */
    public Optional<Saved> saveMarketplace(Viewer viewer, UUID id, MarketplaceEdit edit) {
        Optional<Found> found = pages.find(viewer, id);
        if (found.isEmpty() || !found.get().single()) {
            return Optional.empty();
        }
        Actor actor = found.get().actor();
        LiveStatus status;
        try {
            status = edit.liveStatus() == null || edit.liveStatus().isEmpty() ? null : LiveStatus.valueOf(edit.liveStatus());
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        try {
            editor.saveMarketplaceState(actor, found.get().listing().id(), edit.version(), edit.itemId() == null ? "" : edit.itemId(),
                    edit.storeName() == null ? "" : edit.storeName(), status);
        } catch (ListingEditor.VersionConflict e) {
            return Optional.of(new Saved("CONFLICT", messages.get("app.listing.conflict"), List.of()));
        } catch (WorkspaceException e) {
            if ("forbidden".equals(e.code()) || WorkspaceException.UNKNOWN_LISTING.equals(e.code())) {
                throw refusal(e);
            }
            return Optional.of(new Saved("REJECTED", messages.get("workspace.error." + e.code()), List.of()));
        }
        return Optional.of(new Saved("SAVED", messages.get("workspace.marketplace.saved"), List.of()));
    }

    // ------------------------------------------------------------------ refusals

    private static ResponseStatusException refusal(WorkspaceException e) {
        return new ResponseStatusException(switch (e.code()) {
            case "forbidden" -> HttpStatus.FORBIDDEN;
            case WorkspaceException.UNKNOWN_LISTING -> HttpStatus.NOT_FOUND;
            default -> HttpStatus.UNPROCESSABLE_ENTITY;
        });
    }

    private static UUID uuid(String text) {
        try {
            return text == null ? null : UUID.fromString(text.strip());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
