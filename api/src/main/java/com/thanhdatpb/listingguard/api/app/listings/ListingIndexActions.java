package com.thanhdatpb.listingguard.api.app.listings;

import com.thanhdatpb.listingguard.api.app.AppNavEnabled;
import com.thanhdatpb.listingguard.api.app.Viewer;
import com.thanhdatpb.listingguard.api.app.listings.ListingActionResult.Line;
import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceExports;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditTypes;
import com.thanhdatpb.listingguard.api.workspace.audit.WorkspaceAudit;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.WorkspaceException;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueService;
import com.thanhdatpb.listingguard.api.workspace.review.ReviewService;
import com.thanhdatpb.listingguard.api.workspace.review.ReviewService.SubmitOutcome;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

/**
 * The bulk actions of the list of listings (ADR-085): send sets for review, and give sets to a person. Each is the service that already does it for the
 * console, so the rules, the history and the permissions are the same; this class only turns the answer into lines in the words of the reader. A set that the
 * viewer may not see is answered as unknown, whatever the reason.
 */
@Service
@AppNavEnabled
public class ListingIndexActions {

    private final ObjectProvider<ReviewService> review;
    private final ObjectProvider<QueueService> queue;
    private final WorkspaceAccess access;
    private final ConsoleMessages messages;
    private final ListingIndexScreen screen;
    private final ObjectProvider<WorkspaceAudit> audit;
    private final ListingIndexStore store;
    private final ObjectProvider<WorkspaceExports> exports;

    public ListingIndexActions(ObjectProvider<ReviewService> review, ObjectProvider<QueueService> queue, WorkspaceAccess access, ConsoleMessages messages,
                               ListingIndexScreen screen, ObjectProvider<WorkspaceAudit> audit, ListingIndexStore store,
                               ObjectProvider<WorkspaceExports> exports) {
        this.exports = exports;
        this.audit = audit;
        this.store = store;
        this.review = review;
        this.queue = queue;
        this.access = access;
        this.messages = messages;
        this.screen = screen;
    }

    /** Sends the sets for review as the console does ({@code ReviewService.send}); a set the gate holds back says what holds it. */
    public Optional<ListingActionResult> send(Viewer viewer, List<UUID> ids) {
        ReviewService service = review.getIfAvailable();
        if (service == null) {
            return Optional.empty();
        }
        List<SubmitOutcome> outcomes = service.send(viewer.actor(), ids, false, null);
        List<Line> lines = new ArrayList<>();
        int rows = 0;
        int done = 0;
        for (SubmitOutcome outcome : outcomes) {
            if (outcome.sent()) {
                done++;
                rows += outcome.rows();
                continue;
            }
            String why = messages.get("lrv.send.result." + outcome.result().name().toLowerCase(Locale.ROOT));
            if (!outcome.blockers().isEmpty() && !outcome.blockers().get(0).verdict().blocks().isEmpty()) {
                var blocks = outcome.blockers().get(0).verdict().blocks();
                var block = blocks.stream().filter(b -> b.mandatory()).findFirst().orElseGet(() -> blocks.iterator().next());
                why += " (" + messages.get("workspace.block." + block.name().toLowerCase(Locale.ROOT)) + ")";
            }
            lines.add(new Line(outcome.rootId().toString(), outcome.sku(), why));
        }
        screen.forgetCounts();
        queue.ifAvailable(QueueService::forgetCounts);
        return Optional.of(new ListingActionResult(done, rows, List.copyOf(lines)));
    }

    /**
     * Gives the sets to a person, or to nobody ({@code ownerId} null). A lead's action: it is {@code QueueService.assign} for each project the sets are in, which
     * asks the permission again and gives each set through the service that writes its history.
     */
    public Optional<ListingActionResult> assign(Viewer viewer, List<UUID> ids, UUID ownerId) {
        QueueService service = queue.getIfAvailable();
        if (service == null) {
            return Optional.empty();
        }
        Actor actor = viewer.actor();
        Map<UUID, Listing> found = access.listings(actor, ids);
        Map<UUID, List<UUID>> byProject = new LinkedHashMap<>();
        List<Line> lines = new ArrayList<>();
        for (UUID id : ids) {
            Listing listing = found.get(id);
            UUID project = listing == null ? null : access.projects().projectOfAccount(actor, listing.accountId());
            if (project == null) {
                lines.add(new Line(id.toString(), "", messages.get("app.listings.refused.listing.unknown")));
            } else {
                byProject.computeIfAbsent(project, key -> new ArrayList<>()).add(id);
            }
        }
        int done = 0;
        int rows = 0;
        for (Map.Entry<UUID, List<UUID>> entry : byProject.entrySet()) {
            try {
                var assigned = service.assign(actor, entry.getKey(), entry.getValue(), ownerId);
                done += assigned.sets();
                rows += assigned.rows();
                assigned.refused().forEach(refusal -> lines.add(new Line(refusal.rootId().toString(), refusal.sku(), refused(refusal.code()))));
            } catch (WorkspaceException e) {
                entry.getValue().forEach(id -> lines.add(new Line(id.toString(), found.get(id).sku(), refused(e.code()))));
            }
        }
        screen.forgetCounts();
        return Optional.of(new ListingActionResult(done, rows, List.copyOf(lines)));
    }

    /**
     * Puts the listings of the chosen sets in the queue of the background audit (ADR-061), one run for each seller account. Only the listings the person may
     * change; a set they may not see is unknown. {@code done} are the sets queued and {@code rows} their listings. Empty while the audit is off.
     */
    public Optional<ListingActionResult> recheck(Viewer viewer, List<UUID> ids) {
        WorkspaceAudit service = audit.getIfAvailable();
        if (service == null) {
            return Optional.empty();
        }
        Actor actor = viewer.actor();
        Map<UUID, Listing> found = access.listings(actor, ids);
        Map<UUID, List<UUID>> byAccount = new LinkedHashMap<>();
        List<Line> lines = new ArrayList<>();
        int done = 0;
        int rows = 0;
        for (UUID id : ids) {
            Listing listing = found.get(id);
            if (listing == null) {
                lines.add(new Line(id.toString(), "", messages.get("app.listings.refused.listing.unknown")));
                continue;
            }
            if (!access.canEdit(actor, listing.accountId(), listing.ownerAccountId())) {
                lines.add(new Line(id.toString(), listing.sku(), messages.get("app.listings.refused.other")));
                continue;
            }
            List<UUID> members = store.members(actor.clientId(), id);
            byAccount.computeIfAbsent(listing.accountId(), key -> new ArrayList<>()).addAll(members);
            done++;
            rows += members.size();
        }
        for (Map.Entry<UUID, List<UUID>> entry : byAccount.entrySet()) {
            if (service.request(actor.clientId(), entry.getKey(), AuditTypes.Reason.MANUAL, entry.getValue(), actor.accountId()).isEmpty()) {
                return Optional.of(new ListingActionResult(0, 0, List.of(new Line("", "", messages.get("app.listings.refused.other")))));
            }
        }
        screen.forgetCounts();
        return Optional.of(new ListingActionResult(done, rows, List.copyOf(lines)));
    }

    /**
     * What the file that takes these sets off Amazon would hold, in the words of the dialog that asks before it is made. Empty when a set is one
     * the viewer may not see, or there is no export.
     */
    public Optional<ListingRemovalView> removal(Viewer viewer, List<UUID> ids) {
        return removable(viewer, ids).map(members -> {
            WorkspaceExports.Removal plan = exports.getObject().removalPreview(viewer.actor(), members);
            String detail = messages.get("app.listings.remove.detail", plan.value());
            if (plan.skipped() > 0) {
                detail += " " + messages.get("app.listings.remove.skipped", plan.skipped());
            }
            return new ListingRemovalView(messages.get("app.listings.remove.confirm", plan.going().size(), plan.account().name()), detail,
                    plan.going().size());
        });
    }

    /** The file of {@link #removal}, after the person confirmed the number of SKUs it showed. */
    public Optional<WorkspaceExports.ExportFile> removalFile(Viewer viewer, List<UUID> ids, Integer confirm) {
        return removable(viewer, ids).map(members -> {
            WorkspaceExports.ExportFile file = exports.getObject().removalExport(viewer.actor(), members, confirm);
            screen.forgetCounts();
            return file;
        });
    }

    /** The listings of the chosen sets, when the viewer sees every one of them. */
    private Optional<List<UUID>> removable(Viewer viewer, List<UUID> ids) {
        if (exports.getIfAvailable() == null || access.listings(viewer.actor(), ids).size() != ids.stream().distinct().count()) {
            return Optional.empty();
        }
        return Optional.of(store.membersOf(viewer.actor().clientId(), ids));
    }

    private String refused(String code) {
        return messages.getOrDefault("app.listings.refused." + code, messages.get("app.listings.refused.other"));
    }
}
