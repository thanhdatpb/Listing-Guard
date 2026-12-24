package com.thanhdatpb.listingguard.api.app.listings;

import com.thanhdatpb.listingguard.api.app.AppNavEnabled;
import com.thanhdatpb.listingguard.api.app.Viewer;
import com.thanhdatpb.listingguard.api.app.listings.ListingPageScreen.Found;
import com.thanhdatpb.listingguard.api.app.listings.ListingPageView.Answer;
import com.thanhdatpb.listingguard.api.app.listings.ListingPageView.ColumnsChange;
import com.thanhdatpb.listingguard.api.app.listings.ListingPageView.DeleteChange;
import com.thanhdatpb.listingguard.api.app.listings.ListingPageView.Edit;
import com.thanhdatpb.listingguard.api.app.listings.ListingPageView.Operated;
import com.thanhdatpb.listingguard.api.app.listings.ListingPageView.Operation;
import com.thanhdatpb.listingguard.api.app.listings.ListingPageView.OperationChange;
import com.thanhdatpb.listingguard.api.app.listings.ListingPageView.OperationProblem;
import com.thanhdatpb.listingguard.api.app.listings.ListingPageView.OwnerChange;
import com.thanhdatpb.listingguard.api.app.listings.ListingPageView.StatusChange;
import com.thanhdatpb.listingguard.api.console.ConsoleAccountRoles;
import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
import com.thanhdatpb.listingguard.api.console.workspace.FamilyPageViews;
import com.thanhdatpb.listingguard.api.workspace.ListingEditor;
import com.thanhdatpb.listingguard.api.workspace.ListingStatusService;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceListings;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.WorkspaceException;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyModels.Family;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyModels.StatusAborted;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyModels.StatusResult;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyOps;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyProperties;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyService;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/**
 * The tools of the page of a listing or a set that are not the text of a cell (ADR-094, step 7c): ready to export and back to a draft, the person responsible,
 * the columns of the grid, and the operations on a column (the same value for every child, a cell copied to the set, a column filled from a template of text).
 * Every rule is the Console's, which this replaces: the services it calls are the ones the Console called, so the gate, the one transaction of a set, the
 * review of a project and the version of a listing behave as they did. A refusal a person can act on is an answer ({@code BLOCKED}, {@code CONFLICT},
 * {@code REJECTED}); a listing they may not see is a 404 and one they may not change a 403.
 */
@Service
@ConditionalOnExpression(AppNavEnabled.EXPRESSION + " && ${listing-guard.workspace.families.enabled:false} && ${listing-guard.workspace.listing-page.enabled:false}")
public class ListingToolsScreen {

    private final ListingPageScreen pages;
    private final FamilyService families;
    private final FamilyPageViews views;
    private final ListingStatusService statusService;
    private final WorkspaceListings listings;
    private final WorkspaceAccess access;
    private final ConsoleAccountRoles roles;
    private final ConsoleMessages messages;
    private final FamilyProperties properties;
    private final ListingCausesScreen causes;

    ListingToolsScreen(ListingPageScreen pages, FamilyService families, FamilyPageViews views, ListingStatusService statusService, WorkspaceListings listings,
                       WorkspaceAccess access, ConsoleAccountRoles roles, ConsoleMessages messages, FamilyProperties properties, ListingCausesScreen causes) {
        this.causes = causes;
        this.pages = pages;
        this.families = families;
        this.views = views;
        this.statusService = statusService;
        this.listings = listings;
        this.access = access;
        this.roles = roles;
        this.messages = messages;
        this.properties = properties;
    }

    // ------------------------------------------------------------------ ready to export, back to a draft

    /** Moves the set or the listing to ready to export or back to a draft; empty for a page the person may not see. */
    public Optional<Answer> status(Viewer viewer, UUID id, StatusChange change) {
        Optional<Found> found = pages.find(viewer, id);
        if (found.isEmpty()) {
            return Optional.empty();
        }
        if (change == null || !("READY".equals(change.to()) || "DRAFT".equals(change.to()))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        boolean ready = "READY".equals(change.to());
        Actor actor = found.get().actor();
        try {
            if (found.get().single()) {
                return Optional.of(ready ? singleReady(actor, found.get(), change) : singleDraft(actor, found.get()));
            }
            UUID root = found.get().family().rootId();
            if (!ready) {
                int moved = families.markDraft(actor, root);
                return Optional.of(new Answer("DONE", messages.get("workspace.family.status.draft", moved)));
            }
            StatusResult result = families.markReady(actor, root, change.open(), change.reason());
            if (result.moved()) {
                return Optional.of(new Answer("DONE", messages.get(result.opened() ? "workspace.family.status.ready.opened" : "workspace.family.status.ready")));
            }
            return Optional.of(new Answer("BLOCKED", messages.get("workspace.family.status.blocked", result.blockers().size())));
        } catch (StatusAborted aborted) {
            String skus = aborted.outcomes().stream().filter(o -> o.result() != ListingStatusService.Result.MOVED && o.result() != ListingStatusService.Result.MOVED_OPENED)
                    .map(ListingStatusService.Outcome::sku).collect(Collectors.joining(", "));
            return Optional.of(new Answer("REJECTED", messages.get("workspace.family.status.aborted", skus)));
        } catch (ListingEditor.VersionConflict conflict) {
            return Optional.of(new Answer("CONFLICT", messages.get("workspace.detail.conflict")));
        } catch (WorkspaceException e) {
            return Optional.of(rejected(e));
        }
    }

    private Answer singleReady(Actor actor, Found found, StatusChange change) {
        ListingStatusService.Outcome outcome = statusService.markReady(actor, List.of(found.listing().id()), change.open(), change.reason()).get(0);
        String words = messages.get("workspace.result." + outcome.result().name().toLowerCase(Locale.ROOT));
        return switch (outcome.result()) {
            case MOVED, MOVED_OPENED -> new Answer("DONE", words);
            case BLOCKED -> new Answer("BLOCKED", words);
            case CONFLICT -> new Answer("CONFLICT", words);
            case FORBIDDEN -> throw new ResponseStatusException(HttpStatus.FORBIDDEN);
            case UNKNOWN -> throw new ResponseStatusException(HttpStatus.NOT_FOUND);
            default -> new Answer("REJECTED", words);
        };
    }

    private Answer singleDraft(Actor actor, Found found) {
        boolean moved = statusService.markDraft(actor, found.listing().id());
        return new Answer(moved ? "DONE" : "REJECTED", messages.get(moved ? "workspace.status.drafted" : "workspace.status.drafted.no"));
    }

    // ------------------------------------------------------------------ the person responsible

    /** Gives the set, or the listing that stands alone, to a person, or to nobody. */
    public Optional<Answer> owner(Viewer viewer, UUID id, OwnerChange change) {
        Optional<Found> found = pages.find(viewer, id);
        if (found.isEmpty()) {
            return Optional.empty();
        }
        Actor actor = found.get().actor();
        if (!access.canChangeOwner(actor, found.get().account().id())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        if (change == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        UUID owner = uuid(change.owner());
        if (change.owner() != null && !change.owner().isBlank() && owner == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        if (owner != null && (!roles.emails(actor.clientId()).containsKey(owner) || !access.mayBeResponsible(actor, found.get().account().id(), owner))) {
            return Optional.of(new Answer("REJECTED", messages.get("workspace.error.owner.unknown")));
        }
        try {
            if (found.get().single()) {
                boolean written = listings.changeOwner(actor.clientId(), found.get().listing().id(), owner, change.version(), actor.accountId());
                return Optional.of(written ? new Answer("DONE", messages.get("workspace.detail.owner.saved"))
                        : new Answer("CONFLICT", messages.get("workspace.detail.conflict")));
            }
            int written = families.changeOwner(actor, found.get().family().rootId(), owner);
            return Optional.of(new Answer("DONE", messages.get("workspace.family.owner.saved", written)));
        } catch (ListingEditor.VersionConflict conflict) {
            return Optional.of(new Answer("CONFLICT", messages.get("workspace.detail.conflict")));
        } catch (WorkspaceException e) {
            return Optional.of(rejected(e));
        }
    }

    // ------------------------------------------------------------------ delete

    /**
     * Deletes the listing that stands alone: it leaves the lists and its history and pictures stay with the client's data as the Console keeps them. The person must
     * be one who may give the listing to someone else (the lead of the project or an administrator); a listing somebody saved meanwhile is a conflict and stays.
     */
    public Optional<Answer> delete(Viewer viewer, UUID id, DeleteChange change) {
        Optional<Found> found = pages.find(viewer, id).filter(Found::single);
        if (found.isEmpty()) {
            return Optional.empty();
        }
        Actor actor = found.get().actor();
        if (!access.canChangeOwner(actor, found.get().account().id())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        if (change == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        boolean deleted = listings.softDelete(actor.clientId(), found.get().listing().id(), change.version(), actor.accountId());
        return Optional.of(deleted ? new Answer("DONE", messages.get("workspace.detail.deleted")) : new Answer("CONFLICT", messages.get("workspace.detail.conflict")));
    }

    // ------------------------------------------------------------------ the columns of the grid

    /** Keeps the columns the person added to the grid of the set for this template. */
    public Optional<Answer> columns(Viewer viewer, UUID id, ColumnsChange change) {
        Optional<Found> found = pages.find(viewer, id);
        if (found.isEmpty()) {
            return Optional.empty();
        }
        if (found.get().single() || change == null || change.columns() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        views.saveColumns(found.get().actor(), found.get().family(), found.get().account(), change.columns());
        return Optional.of(new Answer("DONE", messages.get("workspace.family.columns.saved")));
    }

    // ------------------------------------------------------------------ the operations on a column

    /**
     * What an operation on a column would do to the grid: the cells it changes (only those the person may change, in the template of the set) and the rows it could
     * not fill. Nothing is changed; the person puts the values in the grid, and saves or tests them as any text they typed. An operation on a cause (ADR-125) looks at
     * every column a person can type into, shown or not, and a listing that stands alone has it too.
     */
    public Optional<Operated> operate(Viewer viewer, UUID id, Operation request) {
        Optional<Found> found = pages.find(viewer, id);
        if (found.isEmpty()) {
            return Optional.empty();
        }
        boolean byCause = request != null && ("replace".equals(request.op()) || "fill".equals(request.op()));
        if (request == null || request.op() == null || (byCause ? request.cause() : request.column()) == null || found.get().single() && !byCause) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        Actor actor = found.get().actor();
        Family family = found.get().family();
        if (family.members().stream().noneMatch(m -> access.canEdit(actor, m.accountId(), m.ownerAccountId()))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        Edit edit = request.edit() == null ? new Edit(List.of()) : request.edit();
        FamilyPageViews.Typed typed = new FamilyPageViews.Typed(ListingEditScreen.typedRows(family, edit), Map.of());
        FamilyPageViews.Shown shown = views.shown(actor, family, found.get().account());
        String key = request.column();
        if (!byCause && shown.shown().stream().noneMatch(field -> field.key().equals(key))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        List<FamilyOps.Row> rows = FamilyPageViews.opRows(family, byCause ? shown.choices() : shown.shown(), typed);
        FamilyOps.Plan plan;
        String notice;
        switch (request.op()) {
            case "replace", "fill" -> {
                Optional<FamilyOps.Plan> change = causes.plan(found.get(), shown, rows, request.op(), request.cause(), request.value() == null ? "" : request.value());
                if (change.isEmpty()) {
                    return Optional.of(new Operated("REJECTED", messages.get("app.causes.gone"), List.of(), List.of(), properties.previewRows()));
                }
                plan = change.get();
                notice = messages.get(plan.changes().isEmpty() ? "app.causes.change.none" : "app.causes.change", plan.changes().size());
            }
            case "common" -> {
                plan = FamilyOps.common(rows, key, request.value() == null ? "" : request.value());
                notice = messages.get("workspace.family.preview.common", plan.rows());
            }
            case "cell" -> {
                UUID source = uuid(request.row());
                if (source == null) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
                }
                plan = FamilyOps.cell(rows, source, key);
                String sku = rows.stream().filter(row -> row.id().equals(source)).map(FamilyOps.Row::sku).findFirst().orElse("");
                notice = messages.get("workspace.family.preview.cell", sku, plan.rows());
            }
            case "pattern" -> {
                Map<String, String> names = FamilyOps.names(shown.shown().stream().map(f -> new FamilyOps.Column(f.key(), f.header(), f.target())).toList());
                plan = FamilyOps.pattern(rows, key, request.template() == null ? "" : request.template(), names);
                notice = messages.get("workspace.family.preview.pattern", plan.rows());
            }
            default -> throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        // the cells a person cannot change are never in the plan
        Map<UUID, Boolean> may = new HashMap<>();
        for (Listing member : family.members()) {
            may.put(member.id(), access.canEdit(actor, member.accountId(), member.ownerAccountId()) && member.templateId().equals(shown.template().id()));
        }
        List<FamilyOps.Change> changes = plan.changes().stream().filter(change -> may.getOrDefault(change.rowId(), false)).toList();
        List<OperationProblem> problems = new ArrayList<>();
        for (FamilyOps.Problem problem : plan.problems()) {
            problems.add(new OperationProblem(problem.sku(), messages.get("workspace.family.problem." + problem.code(), problem.name())));
        }
        if (changes.size() < plan.changes().size()) {
            problems.add(new OperationProblem("", messages.get("workspace.family.problem.readonly", plan.changes().size() - changes.size())));
        }
        return Optional.of(new Operated("PREVIEW", notice, changes.stream().map(change -> new OperationChange(change.rowId().toString(), change.sku(), change.key(),
                change.before(), change.after())).toList(), problems, properties.previewRows()));
    }

    // ------------------------------------------------------------------ refusals

    /** What a person can act on is an answer; what they may not do, or what is not there, is the status of the request. */
    private Answer rejected(WorkspaceException e) {
        if ("forbidden".equals(e.code())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        if (WorkspaceException.UNKNOWN_LISTING.equals(e.code())) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        return new Answer("REJECTED", messages.get("workspace.error." + e.code()));
    }

    private static UUID uuid(String text) {
        try {
            return text == null || text.isBlank() ? null : UUID.fromString(text.strip());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
