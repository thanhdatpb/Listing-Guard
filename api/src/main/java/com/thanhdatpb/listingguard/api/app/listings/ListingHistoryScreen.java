package com.thanhdatpb.listingguard.api.app.listings;

import com.thanhdatpb.listingguard.api.app.AppNavEnabled;
import com.thanhdatpb.listingguard.api.app.Viewer;
import com.thanhdatpb.listingguard.api.app.listings.ListingHistoryView.Change;
import com.thanhdatpb.listingguard.api.app.listings.ListingHistoryView.ChildChange;
import com.thanhdatpb.listingguard.api.app.listings.ListingHistoryView.History;
import com.thanhdatpb.listingguard.api.app.listings.ListingHistoryView.Restore;
import com.thanhdatpb.listingguard.api.app.listings.ListingHistoryView.Save;
import com.thanhdatpb.listingguard.api.app.listings.ListingHistoryView.Version;
import com.thanhdatpb.listingguard.api.app.listings.ListingPageScreen.Found;
import com.thanhdatpb.listingguard.api.app.listings.ListingPageView.Answer;
import com.thanhdatpb.listingguard.api.console.ConsoleAccountRoles;
import com.thanhdatpb.listingguard.api.console.ConsoleDates;
import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
import com.thanhdatpb.listingguard.api.workspace.ListingEditor;
import com.thanhdatpb.listingguard.api.workspace.ListingHistory;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceListings;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceListings.HistoryEntry;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceListings.HistorySnapshot;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Template;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.WorkspaceException;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceProperties;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTemplates;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ListingStatus;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyModels;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyModels.Family;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyModels.SavedListing;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyProperties;
import com.thanhdatpb.listingguard.api.workspace.family.WorkspaceFamilies;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import com.thanhdatpb.listingguard.api.workspace.bulk.BulkRunStore;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/**
 * "Lịch sử" of a listing or of a set (ADR-094, step 7e): the versions of a listing that stands alone, what changed between two of them and putting one back, and
 * the saves of a set with what each wrote to each child. Every rule is the Console's, which this replaces: the versions kept, the comparison by column of the
 * template, and a restore that writes a new version, never overwrites, and is a conflict when somebody saved meanwhile. A listing the person may not see is a
 * 404 and one they may not change a 403. A set has saves and no restore: the restore of a set is {@code 404}.
 */
@Service
@ConditionalOnExpression(AppNavEnabled.EXPRESSION + " && ${listing-guard.workspace.families.enabled:false} && ${listing-guard.workspace.listing-page.enabled:false}")
public class ListingHistoryScreen {

    private final ListingPageScreen pages;
    private final ListingHistory history;
    private final WorkspaceListings listings;
    private final WorkspaceTemplates templates;
    private final WorkspaceFamilies saves;
    private final FamilyProperties familyProperties;
    private final WorkspaceProperties properties;
    private final WorkspaceAccess access;
    private final ConsoleAccountRoles roles;
    private final ConsoleMessages messages;
    private final ObjectProvider<BulkRunStore> bulkRuns;

    ListingHistoryScreen(ListingPageScreen pages, ListingHistory history, WorkspaceListings listings, WorkspaceTemplates templates, WorkspaceFamilies saves,
                         FamilyProperties familyProperties, WorkspaceProperties properties, WorkspaceAccess access, ConsoleAccountRoles roles,
                         ConsoleMessages messages, ObjectProvider<BulkRunStore> bulkRuns) {
        this.pages = pages;
        this.history = history;
        this.listings = listings;
        this.templates = templates;
        this.saves = saves;
        this.familyProperties = familyProperties;
        this.properties = properties;
        this.access = access;
        this.roles = roles;
        this.messages = messages;
        this.bulkRuns = bulkRuns;
    }

    /**
     * The history the person asked for; empty for a listing they may not see. For a listing that stands alone, {@code from} and {@code to} ask for a comparison
     * (the other one defaults to the current version, or to the one before it); for a set, {@code save} opens one save.
     */
    public Optional<History> read(Viewer viewer, UUID id, Long from, Long to, UUID save) {
        Optional<Found> found = pages.find(viewer, id);
        if (found.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(found.get().single() ? single(found.get(), from, to) : set(found.get(), save));
    }

    private History single(Found found, Long from, Long to) {
        Actor actor = found.actor();
        Listing listing = found.listing();
        Template template = templates.find(actor.clientId(), listing.templateId()).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        Map<UUID, String> emails = roles.emails(actor.clientId());
        List<HistoryEntry> entries = history.versions(actor.clientId(), listing.id());
        boolean canEdit = access.canEdit(actor, listing.accountId(), listing.ownerAccountId());
        List<Version> versions = new ArrayList<>();
        BulkRunStore runStore = bulkRuns.getIfAvailable();
        Map<Long, UUID> runs = runStore == null ? Map.of() : runStore.runsByVersion(actor.clientId(), listing.id());
        for (HistoryEntry entry : entries) {
            boolean current = entry.version() == listing.version();
            versions.add(new Version(entry.version(), messages.get("workspace.change." + entry.kind().name().toLowerCase(Locale.ROOT)), status(entry.status()),
                    entry.changedBy() == null ? null : emails.get(entry.changedBy()), ConsoleDates.dateTime(messages, entry.changedAt()), current, canEdit && !current,
                    runs.containsKey(entry.version()) ? runs.get(entry.version()).toString() : null));
        }
        long right = to != null ? to : listing.version();
        long left = from != null ? from : entries.size() > 1 ? entries.get(1).version() : listing.version();
        boolean compare = from != null || to != null;
        boolean unknown = false;
        List<Change> changes = List.of();
        if (compare) {
            HistorySnapshot a = history.snapshot(actor.clientId(), listing.id(), left).orElse(null);
            HistorySnapshot b = history.snapshot(actor.clientId(), listing.id(), right).orElse(null);
            if (a == null || b == null) {
                unknown = true;
            } else {
                changes = changes(template, a, b);
            }
        }
        return new History(listing.id().toString(), "SINGLE", listing.sku(), properties.historyKeep(), listing.version(), canEdit, versions, left, right,
                compare && !unknown, unknown, changes, List.of(), null, List.of());
    }

    private History set(Found found, UUID open) {
        Actor actor = found.actor();
        Family family = found.family();
        Map<UUID, String> emails = roles.emails(actor.clientId());
        List<Save> rows = new ArrayList<>();
        for (FamilyModels.Save save : saves.saves(actor.clientId(), family.accountId(), family.parentSku(), familyProperties.historyLimit())) {
            rows.add(new Save(save.id().toString(), messages.get("workspace.family.history.kind." + save.kind().toLowerCase(Locale.ROOT)),
                    save.detail() == null ? null : WorkspaceTypes.parse(ListingStatus.class, save.detail()).map(this::status).orElse(save.detail()),
                    save.savedBy() == null ? null : emails.get(save.savedBy()), ConsoleDates.dateTime(messages, save.savedAt()), save.changed(), save.unchanged()));
        }
        List<ChildChange> children = List.of();
        if (open != null) {
            if (rows.stream().noneMatch(row -> row.id().equals(open.toString()))) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND);
            }
            Listing head = family.parent() != null ? family.parent() : family.children().get(0);
            Template template = templates.find(actor.clientId(), head.templateId()).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
            List<ChildChange> built = new ArrayList<>();
            for (SavedListing saved : saves.savedListings(actor.clientId(), open)) {
                HistorySnapshot after = listings.historyEntry(actor.clientId(), saved.listingId(), saved.version()).orElse(null);
                HistorySnapshot before = saved.version() > 0 ? listings.historyEntry(actor.clientId(), saved.listingId(), saved.version() - 1).orElse(null) : null;
                boolean edit = "EDIT".equals(saved.kind());
                List<Change> changes = after != null && before != null && edit ? changes(template, before, after) : List.of();
                built.add(new ChildChange(saved.listingId().toString(), saved.sku(), messages.get("workspace.change." + saved.kind().toLowerCase(Locale.ROOT)),
                        after == null ? null : status(after.status()), after == null || (edit && before == null), changes));
            }
            children = built;
        }
        return new History(family.rootId().toString(), "SET", family.parentSku(), familyProperties.historyLimit(), 0, false, List.of(), 0, 0, false, false,
                List.of(), rows, open == null ? null : open.toString(), children);
    }

    private List<Change> changes(Template template, HistorySnapshot before, HistorySnapshot after) {
        List<Change> changes = new ArrayList<>(ListingHistory.diff(template, before.data(), after.data()).stream().map(change -> new Change(change.header(),
                change.target() == null ? "" : messages.get("workspace.target." + (change.target().isEmpty() ? "skip" : change.target())), change.before(), change.after())).toList());
        if (!java.util.Objects.equals(before.designText(), after.designText())) {
            // no column of the template (ADR-105): it is listed after the columns
            changes.add(new Change(messages.get("workspace.audit.field.design_text"), "", before.designText(), after.designText()));
        }
        return changes;
    }

    private String status(ListingStatus status) {
        return messages.get("workspace.status." + status.name().toLowerCase(Locale.ROOT));
    }

    // ------------------------------------------------------------------ restore

    /**
     * Puts a version of a listing that stands alone back as a new version. {@code DONE}, {@code CONFLICT} (somebody saved after the person opened it; nothing was
     * written) or {@code REJECTED} (the version is no longer kept); empty for a listing the person may not see or that is a set.
     */
    public Optional<Answer> restore(Viewer viewer, UUID id, Restore body) {
        Optional<Found> found = pages.find(viewer, id).filter(Found::single);
        if (found.isEmpty()) {
            return Optional.empty();
        }
        if (body == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        try {
            ListingHistory.Restored restored = history.restore(found.get().actor(), found.get().listing().id(), body.version(), body.expected());
            return Optional.of(new Answer("DONE", restored.dropped() > 0 ? messages.get("workspace.history.restored.dropped", restored.dropped())
                    : messages.get("workspace.history.restored")));
        } catch (ListingEditor.VersionConflict e) {
            return Optional.of(new Answer("CONFLICT", messages.get("workspace.detail.conflict")));
        } catch (WorkspaceException e) {
            if ("forbidden".equals(e.code())) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN);
            }
            return Optional.of(new Answer("REJECTED", messages.get("workspace.error." + e.code())));
        }
    }
}
