package com.thanhdatpb.listingguard.api.app.settings;

import com.thanhdatpb.listingguard.api.app.AppNavEnabled;
import com.thanhdatpb.listingguard.api.app.Viewer;
import com.thanhdatpb.listingguard.api.app.settings.SettingsViews.Block;
import com.thanhdatpb.listingguard.api.app.settings.SettingsViews.Done;
import com.thanhdatpb.listingguard.api.app.settings.SettingsViews.Item;
import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
import com.thanhdatpb.listingguard.api.console.watchlist.WatchlistTable;
import com.thanhdatpb.listingguard.api.console.workspace.BoardViews;
import com.thanhdatpb.listingguard.api.console.workspace.BoardViews.Cell;
import com.thanhdatpb.listingguard.api.console.workspace.BoardViews.Column;
import com.thanhdatpb.listingguard.api.console.workspace.QueueViews;
import com.thanhdatpb.listingguard.api.console.workspace.WorkspaceAuditViews;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.WorkspaceException;
import com.thanhdatpb.listingguard.api.workspace.bulk.ChangeImpact;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueProperties;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/**
 * The figures two changes that exist already would come to, before they are saved (ADR-073 §5, ADR-094 step 7h): how many listings of a project a new watchlist
 * entry would report, and how many findings a new level of a rule would move. The preview is the second button of the form that saves the change; it reads and
 * changes nothing. The numbers are {@link ChangeImpact}'s; this class only writes them as the blocks a page of the settings shows beside the form.
 */
@Service
@AppNavEnabled
public class SettingsImpact {

    private final ObjectProvider<ChangeImpact> impacts;
    private final ObjectProvider<QueueViews> views;
    private final ObjectProvider<QueueProperties> properties;
    private final ObjectProvider<WorkspaceAuditViews> auditViews;
    private final WorkspaceAccess access;
    private final ConsoleMessages messages;

    SettingsImpact(ObjectProvider<ChangeImpact> impacts, ObjectProvider<QueueViews> views, ObjectProvider<QueueProperties> properties,
                   ObjectProvider<WorkspaceAuditViews> auditViews, WorkspaceAccess access, ConsoleMessages messages) {
        this.impacts = impacts;
        this.views = views;
        this.properties = properties;
        this.auditViews = auditViews;
        this.access = access;
        this.messages = messages;
    }

    /** Whether the preview exists: the queue is on. */
    public boolean available() {
        return impacts.getIfAvailable() != null && views.getIfAvailable() != null;
    }

    private static UUID uuid(String text) {
        try {
            return text == null || text.isBlank() ? null : UUID.fromString(text.strip());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private Done refused(WorkspaceException e, String prefix) {
        if (WorkspaceException.UNKNOWN_LISTING.equals(e.code())) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        if ("forbidden".equals(e.code())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        return Done.refused(messages.getOrDefault(prefix + e.code(), messages.getOrDefault("workspace.error." + e.code(), e.code())));
    }

    /** What a new watchlist entry would report in the project; {@code accountText} narrows it to one account when the project is too large. */
    public Done watchlist(Viewer viewer, String projectText, String accountText, String mark, String aliases) {
        ChangeImpact service = impacts.getIfAvailable();
        QueueViews words = views.getIfAvailable();
        if (service == null || words == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        UUID project = uuid(projectText);
        if (project == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        Actor actor = viewer.actor();
        try {
            ChangeImpact.WatchImpact found = service.watchlist(actor, project, uuid(accountText), mark, WatchlistTable.aliases(aliases));
            if (found.alreadyListed()) {
                return Done.shown(List.of(block("watch-impact", messages.get("impact.watch.title"), messages.get("impact.watch.listed", found.mark()), List.of(), List.of(),
                        List.of())));
            }
            if (found.tooMany()) {
                QueueProperties limits = properties.getIfAvailable();
                return Done.shown(List.of(block("watch-impact", messages.get("impact.watch.title"),
                        messages.get("impact.watch.toomany", found.inProject(), limits == null ? 0 : limits.previewMaxListings()), List.of(),
                        List.of(messages.get("impact.watch.narrow")), List.of())));
            }
            WorkspaceAuditViews audit = auditViews.getIfAvailable();
            List<BoardViews.Figure> figures = List.of(figure(words.figure("new_risk", found.newRisk(), found.newRisk() > 0 ? "severe" : "note")),
                    figure(words.figure("never_audited", found.neverAudited(), "note")), figure(words.figure("sets", found.sets(), "note")),
                    figure(words.figure("children", found.children(), "note")));
            List<String> notes = List.of(messages.get("impact.watch.note.read", found.inProject()), messages.get("impact.watch.note.after"));
            List<List<Cell>> sample = found.sample().stream().map(hit -> List.of(Cell.link(hit.sku(), "/app/listings/" + hit.listingId()), Cell.text(hit.accountName()),
                    Cell.text(audit == null ? hit.field() : audit.fieldLabel(hit.field())))).toList();
            Block block = block("watch-impact", messages.get("impact.watch.title"), messages.get("impact.watch.headline", found.mark(), found.newRisk(), found.sets()),
                    figures, notes, sample.isEmpty() ? List.of() : List.of(new BoardViews.Table("watch-sample", messages.get("impact.watch.title"),
                            List.of(new Column("SKU", false), new Column(messages.get("queue.sets.account"), false), new Column(messages.get("alert.col.field"), false)),
                            sample, null)));
            return Done.shown(List.of(block));
        } catch (WorkspaceException e) {
            return refused(e, "workspace.error.");
        }
    }

    /** What a new level of a rule would move in the project. */
    public Done rule(Viewer viewer, String projectText, String rule, String level) {
        ChangeImpact service = impacts.getIfAvailable();
        QueueViews words = views.getIfAvailable();
        if (service == null || words == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        UUID project = uuid(projectText);
        if (project == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        try {
            ChangeImpact.RuleImpact found = service.rule(viewer.actor(), project, rule, level);
            List<BoardViews.Figure> figures = List.of(figure(words.figure("changing", found.changing(), found.changing() > 0 ? "caution" : "note")),
                    figure(words.figure("listings", found.listings(), "note")), figure(words.figure("sets", found.sets(), "note")),
                    figure(words.figure("held", found.newlyHeld(), found.newlyHeld() > 0 ? "severe" : "note")),
                    figure(words.figure("released", found.released(), "note")));
            List<String> notes = new ArrayList<>();
            if (found.offNow()) {
                notes.add(messages.get("impact.rule.note.off"));
            }
            notes.add(messages.get("impact.rule.note.after"));
            return Done.shown(List.of(block("rule-impact", messages.get("impact.rule.title"), messages.get("impact.rule.headline", words.ruleName(found.entry().ruleId()),
                    messages.get("rules.level." + found.from().code()), messages.get("rules.level." + found.to().code()), found.changing()), figures, notes, List.of())));
        } catch (WorkspaceException e) {
            return refused(e, "project.error.");
        }
    }

    private static BoardViews.Figure figure(QueueViews.Figure figure) {
        return new BoardViews.Figure(figure.code(), figure.label(), figure.value(), null, figure.severity(), null);
    }

    private static Block block(String id, String title, String headline, List<BoardViews.Figure> figures, List<String> notes, List<BoardViews.Table> tables) {
        List<Item> items = new ArrayList<>();
        for (int i = 0; i < notes.size(); i++) {
            items.add(new Item(id + "-note-" + i, notes.get(i), null, List.of()));
        }
        return Block.of(id, title, headline).figures(figures).tables(tables).items(items);
    }
}
