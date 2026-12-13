package com.thanhdatpb.listingguard.api.app.listings;

import com.thanhdatpb.listingguard.api.app.AppNavEnabled;
import com.thanhdatpb.listingguard.api.app.Coded;
import com.thanhdatpb.listingguard.api.app.Viewer;
import com.thanhdatpb.listingguard.api.app.listings.ListingPageScreen.Found;
import com.thanhdatpb.listingguard.api.app.listings.ListingPageView.Answer;
import com.thanhdatpb.listingguard.api.app.listings.ListingVariationsView.ChildColumn;
import com.thanhdatpb.listingguard.api.app.listings.ListingVariationsView.Children;
import com.thanhdatpb.listingguard.api.app.listings.ListingVariationsView.ChildrenBody;
import com.thanhdatpb.listingguard.api.app.listings.ListingVariationsView.Counts;
import com.thanhdatpb.listingguard.api.app.listings.ListingVariationsView.Created;
import com.thanhdatpb.listingguard.api.app.listings.ListingVariationsView.Customize;
import com.thanhdatpb.listingguard.api.app.listings.ListingVariationsView.CustomizeAnswer;
import com.thanhdatpb.listingguard.api.app.listings.ListingVariationsView.CustomizeChange;
import com.thanhdatpb.listingguard.api.app.listings.ListingVariationsView.CustomizeRow;
import com.thanhdatpb.listingguard.api.app.listings.ListingVariationsView.NewChild;
import com.thanhdatpb.listingguard.api.app.listings.ListingVariationsView.Pair;
import com.thanhdatpb.listingguard.api.app.listings.ListingVariationsView.Plan;
import com.thanhdatpb.listingguard.api.app.listings.ListingVariationsView.Sample;
import com.thanhdatpb.listingguard.api.app.listings.ListingVariationsView.StopChange;
import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
import com.thanhdatpb.listingguard.api.workspace.ListingEditor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.WorkspaceException;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyCustomize;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyModels.Family;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyVariations;
import com.thanhdatpb.listingguard.api.workspace.page.DraftCheckLimiter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/**
 * What a person does with the children of a set that is not the text of a cell (ADR-094, step 7d): the Customize rows and copying one of them to the others,
 * adding children in three steps, and stopping children. Every rule is the Console's, which this replaces: the services are the ones it called, so the account
 * is locked for the write, the plan is made again under the lock and a count that is not the one the person saw writes nothing, and a set that was ready to
 * export goes back to a draft. A refusal a person can act on is an answer; a set they may not see is a 404 and one they may not change a 403. A listing that
 * stands alone has no children: every call for it is a 404.
 */
@Service
@ConditionalOnExpression(AppNavEnabled.EXPRESSION + " && ${listing-guard.workspace.families.enabled:false} && ${listing-guard.workspace.listing-page.enabled:false}")
public class ListingVariationsScreen {

    private final ListingPageScreen pages;
    private final ObjectProvider<FamilyVariations> variations;
    private final ObjectProvider<FamilyCustomize> customizing;
    private final ConsoleMessages messages;

    ListingVariationsScreen(ListingPageScreen pages, ObjectProvider<FamilyVariations> variations, ObjectProvider<FamilyCustomize> customizing, ConsoleMessages messages) {
        this.pages = pages;
        this.variations = variations;
        this.customizing = customizing;
        this.messages = messages;
    }

    /** The set a person asked for: empty for a listing they may not see, that stands alone or whose set has no parent. */
    private Optional<Found> set(Viewer viewer, UUID id) {
        return pages.find(viewer, id).filter(found -> !found.single() && !found.family().orphan());
    }

    private FamilyVariations adding() {
        FamilyVariations found = variations.getIfAvailable();
        if (found == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        return found;
    }

    // ------------------------------------------------------------------ Customize

    /** The Customize rows of the members of the set. */
    public Optional<Customize> customize(Viewer viewer, UUID id) {
        FamilyCustomize service = customizing.getIfAvailable();
        Optional<Found> found = service == null ? Optional.empty() : set(viewer, id);
        if (found.isEmpty()) {
            return Optional.empty();
        }
        try {
            FamilyCustomize.View view = service.view(found.get().actor(), found.get().family().rootId());
            List<CustomizeRow> rows = view.rows().stream().map(row -> new CustomizeRow(row.id().toString(), row.sku(), row.parent(), row.has(),
                    row.cells().stream().map(cell -> new Pair(cell.header(), cell.value())).toList())).toList();
            return Optional.of(new Customize(found.get().family().rootId().toString(), found.get().family().parentSku(), view.hasTemplate(),
                    service.mayApply(found.get().actor(), view.family()), view.customized(), rows));
        } catch (WorkspaceException e) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
    }

    /**
     * Copies the Customize row of one child to the whole set or to the children that were chosen. Without {@code apply} nothing is written and the answer says
     * how many rows it would write and how many it would replace.
     */
    public Optional<CustomizeAnswer> copy(Viewer viewer, UUID id, CustomizeChange change) {
        FamilyCustomize service = customizing.getIfAvailable();
        Optional<Found> found = service == null ? Optional.empty() : set(viewer, id);
        if (found.isEmpty()) {
            return Optional.empty();
        }
        if (change == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        Actor actor = found.get().actor();
        FamilyCustomize.View view;
        try {
            view = service.view(actor, found.get().family().rootId());
        } catch (WorkspaceException e) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        if (!service.mayApply(actor, view.family())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        UUID source = uuid(change.source());
        boolean all = "all".equals(change.to());
        Set<UUID> chosen = new HashSet<>();
        for (String text : change.targets() == null ? List.<String>of() : change.targets()) {
            UUID parsed = uuid(text);
            if (parsed != null) {
                chosen.add(parsed);
            }
        }
        FamilyCustomize.Row sourceRow = view.rows().stream().filter(row -> row.id().equals(source)).findFirst().orElse(null);
        if (sourceRow == null || !sourceRow.has()) {
            return Optional.of(new CustomizeAnswer("REJECTED", messages.get("workspace.customize.error.source"), "", 0, 0));
        }
        List<UUID> targets = new ArrayList<>();
        int replaced = 0;
        for (FamilyCustomize.Row row : view.rows()) {
            if (!row.id().equals(source) && !row.parent() && (all || chosen.contains(row.id()))) {
                targets.add(row.id());
                if (row.has()) {
                    replaced++;
                }
            }
        }
        if (targets.isEmpty()) {
            return Optional.of(new CustomizeAnswer("REJECTED", messages.get("workspace.customize.error.none"), sourceRow.sku(), 0, 0));
        }
        if (!change.apply()) {
            return Optional.of(new CustomizeAnswer("CONFIRM", "", sourceRow.sku(), targets.size(), replaced));
        }
        try {
            FamilyCustomize.Applied done = service.apply(actor, view.family().rootId(), source, all, new HashSet<>(targets));
            return Optional.of(new CustomizeAnswer("DONE", messages.get("workspace.customize.applied", done.written(), done.unchanged(), sourceRow.sku()),
                    sourceRow.sku(), targets.size(), replaced));
        } catch (WorkspaceException e) {
            if ("forbidden".equals(e.code())) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN);
            }
            String own = messages.getOrDefault("workspace.customize.error." + e.code(), "");
            return Optional.of(new CustomizeAnswer("REJECTED", own.isEmpty() ? messages.get("workspace.error." + e.code()) : own, sourceRow.sku(), targets.size(), replaced));
        }
    }

    // ------------------------------------------------------------------ adding children

    /** The set of a person who may add children to it: a 403 for who may not. */
    private Found mayAdd(Found found) {
        if (!adding().mayAdd(found.actor(), found.family())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        return found;
    }

    /** Step 1: the children that can be copied, the one that is (the first when none was asked for) and the columns that can tell the new children apart. */
    public Optional<Children> children(Viewer viewer, UUID id, String sampleId) {
        Optional<Found> asked = set(viewer, id);
        if (asked.isEmpty()) {
            return Optional.empty();
        }
        Found found = mayAdd(asked.get());
        Family family = found.family();
        FamilyVariations service = adding();
        Listing sample = sampleOf(family, uuid(sampleId));
        try {
            List<Coded> samples = family.children().stream().map(child -> new Coded(child.id().toString(), child.sku())).toList();
            FamilyVariations.Sample summary = service.summarize(found.actor(), family, sample);
            List<ChildColumn> columns = service.columns(found.actor(), family, sample).stream()
                    .map(column -> new ChildColumn(column.key(), column.header(), column.sampleValue())).toList();
            return Optional.of(new Children(family.rootId().toString(), family.parentSku(), family.children().size(), FamilyVariations.MAX_CHILDREN, samples,
                    new Sample(summary.id().toString(), summary.sku(), summary.cells().stream().map(cell -> new Pair(cell.header(), cell.value())).toList()),
                    columns));
        } catch (WorkspaceException e) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
    }

    private static Listing sampleOf(Family family, UUID wanted) {
        return family.children().stream().filter(child -> child.id().equals(wanted)).findFirst().orElse(family.children().get(0));
    }

    private FamilyVariations.Request request(Family family, ChildrenBody body) {
        Map<Integer, String> skus = new LinkedHashMap<>();
        if (body.skus() != null) {
            body.skus().forEach((name, value) -> {
                try {
                    if (value != null) {
                        skus.put(Integer.parseInt(name), value);
                    }
                } catch (NumberFormatException e) {
                    // a field that is not one of ours is ignored
                }
            });
        }
        UUID sample = uuid(body.sample());
        return new FamilyVariations.Request(family.rootId(), sample != null ? sample : family.children().get(0).id(), body.column() == null ? "" : body.column(),
                body.pasted() == null ? "" : body.pasted(), body.title() == null ? "" : body.title(), skus);
    }

    /** Steps 2 and 3: what the lines came to and, with {@code test}, the children to be made with the test of each text. Nothing is written. */
    public Optional<Plan> plan(Viewer viewer, UUID id, ChildrenBody body) {
        Optional<Found> asked = set(viewer, id);
        if (asked.isEmpty()) {
            return Optional.empty();
        }
        if (body == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        Found found = mayAdd(asked.get());
        FamilyVariations.Request request = request(found.family(), body);
        try {
            return Optional.of(plan(adding().plan(found.actor(), request, body.test())));
        } catch (DraftCheckLimiter.Limited limited) {
            return Optional.of(new Plan("LIMITED", messages.get("workspace.page.check.limited", limited.retryAfterSeconds()), (int) limited.retryAfterSeconds(),
                    new Counts(0, 0, 0, 0), found.family().children().size(), FamilyVariations.MAX_CHILDREN, List.of(), List.of(), false, false, List.of()));
        } catch (WorkspaceException e) {
            if ("forbidden".equals(e.code())) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN);
            }
            return Optional.of(new Plan("REJECTED", problem(e.code()), null, new Counts(0, 0, 0, 0), found.family().children().size(), FamilyVariations.MAX_CHILDREN,
                    List.of(), List.of(), false, false, List.of()));
        }
    }

    private Plan plan(FamilyVariations.Plan plan) {
        FamilyVariations.Values values = plan.values();
        List<NewChild> children = plan.children().stream().map(child -> new NewChild(child.index(), child.sku(), child.value(), child.title(), child.skuFromPattern(),
                child.problems().stream().map(code -> messages.get("workspace.variations.problem." + code)).toList(),
                child.check() == null ? "NONE" : child.check().valid() ? "OK" : "INVALID", child.check() == null || !child.check().valid() ? 0 : child.check().findings().size()))
                .toList();
        return new Plan("PLAN", "", null, new Counts(values.usable().size(), values.existing().size(), values.repeated().size(), values.blank()),
                plan.family().children().size(), FamilyVariations.MAX_CHILDREN, plan.problems().stream().map(this::problem).toList(),
                plan.titleProblems().stream().map(problem -> messages.get("workspace.family.problem." + problem.code(), problem.name(), problem.sku())).toList(),
                plan.patternSkus(), plan.canCreate(), children);
    }

    /** The write. The plan is made again under the lock of the account; a count that is not the one the person saw writes nothing. */
    public Optional<Created> create(Viewer viewer, UUID id, ChildrenBody body) {
        Optional<Found> asked = set(viewer, id);
        if (asked.isEmpty()) {
            return Optional.empty();
        }
        if (body == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        Found found = mayAdd(asked.get());
        try {
            FamilyVariations.Created created = adding().create(found.actor(), request(found.family(), body), body.confirm());
            String focus = created.ids().isEmpty() ? null : created.ids().get(0).toString();
            return Optional.of(new Created("DONE", messages.get(created.revertedToDraft() ? "workspace.variations.created.draft" : "workspace.variations.created",
                    created.created()), focus, created.created()));
        } catch (ListingEditor.VersionConflict conflict) {
            return Optional.of(new Created("CONFLICT", messages.get("workspace.variations.error.conflict"), null, 0));
        } catch (WorkspaceException e) {
            if ("forbidden".equals(e.code())) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN);
            }
            return Optional.of(new Created("REJECTED", problem(e.code()), null, 0));
        }
    }

    // ------------------------------------------------------------------ stopping children

    /** Stops (or takes back the stop of) the children that were chosen. Nothing is deleted; the next export of the set can say so. */
    public Optional<Answer> stop(Viewer viewer, UUID id, StopChange change) {
        Optional<Found> found = set(viewer, id);
        if (found.isEmpty()) {
            return Optional.empty();
        }
        if (change == null || change.children() == null || !(change.to() == null || "stop".equals(change.to()) || "resume".equals(change.to()))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        List<UUID> ids = new ArrayList<>();
        for (String text : change.children()) {
            UUID parsed = uuid(text);
            if (parsed != null) {
                ids.add(parsed);
            }
        }
        if (ids.isEmpty()) {
            return Optional.of(new Answer("REJECTED", messages.get("workspace.variations.stop.none")));
        }
        boolean stopped = !"resume".equals(change.to());
        try {
            int changed = adding().stop(found.get().actor(), found.get().family().rootId(), ids, stopped);
            return Optional.of(new Answer("DONE", messages.get(stopped ? "workspace.variations.stopped" : "workspace.variations.resumed", changed)));
        } catch (ListingEditor.VersionConflict conflict) {
            return Optional.of(new Answer("CONFLICT", messages.get("workspace.variations.error.conflict")));
        } catch (WorkspaceException e) {
            if ("forbidden".equals(e.code())) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN);
            }
            return Optional.of(new Answer("REJECTED", problem(e.code())));
        }
    }

    // ------------------------------------------------------------------ words

    /** The words of a refusal: the variations' own, else the workspace's. */
    private String problem(String code) {
        String own = messages.getOrDefault("workspace.variations.error." + code, "");
        return own.isEmpty() ? messages.get("workspace.error." + code) : own;
    }

    private static UUID uuid(String text) {
        try {
            return text == null || text.isBlank() ? null : UUID.fromString(text.strip());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
