package com.thanhdatpb.listingguard.api.console.workspace;

import com.thanhdatpb.listingguard.api.console.ConsoleAccountRoles;
import com.thanhdatpb.listingguard.api.console.ConsoleDates;
import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
import com.thanhdatpb.listingguard.api.console.workspace.ConsoleWorkspaceListingController.Tab;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceListings;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceListings.FamilyAggregate;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceListings.FamilyHead;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.ListingFilter;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Page;
import com.thanhdatpb.listingguard.api.workspace.family.FamiliesEnabled;
import com.thanhdatpb.listingguard.api.workspace.family.WorkspaceFamilies;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.ui.Model;
import org.springframework.web.util.UriComponentsBuilder;

/**
 * The list by family (ADR-069 §2): a row for each family of an Amazon account (the parent, how many children, the status of the family, the worst check state
 * with how many children are in each, the person responsible, the last change) and for each Etsy listing or Amazon listing that stands alone. The rows come from
 * two statements (the page of families, and the figures of those families), whatever the number of children; a filter or a search that matches a child brings its
 * family. Which view a person has is remembered for them. Every value is printed by the template with {@code th:text}.
 */
@Component
@FamiliesEnabled
class FamilyListViews {

    /** The count of the members of a family that are in one check state, in the order the list shows them. */
    record StateCount(String code, String label, int count) {
    }

    /** A row of the list by family. {@code single} is a listing that is not a family (its link is the page of the listing); {@code rootId} names the page of a family. */
    record FamilyRow(String key, UUID rootId, boolean single, String sku, String title, String account, String marketplace, int children, boolean orphan,
                     String status, String statusLabel, String owner, String updated, String auditCode, String auditLabel, List<StateCount> counts, String href,
                     String childrenHref, boolean reviewPending) {
    }

    /** What the list by family needs from the controller: the page of heads and its rows. */
    record Listing(Page<FamilyHead> page, List<FamilyRow> rows) {
    }

    /** The order from the worst state to the best: what a family says of itself is its worst member. */
    private static final List<String> WORST_FIRST = List.of("NEW_RISK", "ERROR", "WARNING", "INCOMPLETE", "NONE", "CLEAN");

    private final WorkspaceListings listings;
    private final WorkspaceFamilies store;
    private final ConsoleAccountRoles roles;
    private final ConsoleMessages messages;
    private final org.springframework.beans.factory.ObjectProvider<WorkspaceAuditViews> audit;

    FamilyListViews(WorkspaceListings listings, WorkspaceFamilies store, ConsoleAccountRoles roles, ConsoleMessages messages,
                    org.springframework.beans.factory.ObjectProvider<WorkspaceAuditViews> audit) {
        this.listings = listings;
        this.store = store;
        this.roles = roles;
        this.messages = messages;
        this.audit = audit;
    }

    private ListingLinks links;

    @org.springframework.beans.factory.annotation.Autowired
    void setListingLinks(ListingLinks links) {
        this.links = links;
    }

    /** The review (ADR-072); absent while it is off, and then the page is what it was. */
    private org.springframework.beans.factory.ObjectProvider<ReviewConsole> reviewProvider;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setReviewViews(org.springframework.beans.factory.ObjectProvider<ReviewConsole> review) {
        this.reviewProvider = review;
    }

    private ReviewConsole review() {
        return reviewProvider == null ? null : reviewProvider.getIfAvailable();
    }

    /** Whether the list is by family for this person: what they asked for now (remembered), else what they asked for last, else by family. */
    boolean byFamily(Actor actor, String asked) {
        String view = asked == null ? "" : asked.strip().toLowerCase(Locale.ROOT);
        if (view.equals("family") || view.equals("rows")) {
            if (!view.equals(store.pref(actor.clientId(), actor.accountId(), WorkspaceFamilies.VIEW_KEY))) {
                store.putPref(actor.clientId(), actor.accountId(), WorkspaceFamilies.VIEW_KEY, view);
            }
            return view.equals("family");
        }
        return !"rows".equals(store.pref(actor.clientId(), actor.accountId(), WorkspaceFamilies.VIEW_KEY));
    }

    /** The page of families (the person chose the list by family: {@link #byFamily}). */
    Listing list(Actor actor, ListingFilter filter, String check, int pageNumber) {
        Page<FamilyHead> page = listings.familyHeads(actor.clientId(), filter, pageNumber, check);
        Map<String, FamilyAggregate> aggregates = listings.familyAggregates(actor.clientId(), page.items());
        Map<UUID, String> emails = roles.emails(actor.clientId());
        WorkspaceLabels labels = new WorkspaceLabels(messages);
        // ADR-072: which approved sets have rows that wait, in one statement for the page
        var reviewCounts = review() == null ? Map.<String, com.thanhdatpb.listingguard.api.workspace.review.ReviewModels.UnitCounts>of()
                : review().counts(actor, page.items().stream().map(FamilyHead::accountId).toList(), page.items().stream().map(FamilyHead::key).toList());
        List<FamilyRow> rows = new ArrayList<>();
        for (FamilyHead head : page.items()) {
            FamilyAggregate a = aggregates.get(head.id());
            if (a == null) {
                continue;
            }
            boolean family = a.children() > 0;
            List<StateCount> counts = new ArrayList<>();
            for (String state : WORST_FIRST) {
                int n = a.states().getOrDefault(state, 0);
                if (n > 0) {
                    counts.add(new StateCount(state.toLowerCase(Locale.ROOT), messages.get("workspace.audit.state." + state.toLowerCase(Locale.ROOT)), n));
                }
            }
            String worst = counts.isEmpty() ? "none" : counts.get(0).code();
            rows.add(new FamilyRow(head.id(), a.rootId(), !family, head.key(), a.title(), head.accountName(), labels.marketplace(head.marketplace()), a.children(),
                    a.orphan(), a.status() == null ? null : a.status().name().toLowerCase(Locale.ROOT), a.status() == null ? null : labels.status(a.status()),
                    a.owner() == null ? null : emails.getOrDefault(a.owner(), ""), a.updatedAt() == null ? "" : ConsoleDates.dateTime(messages, a.updatedAt()), worst,
                    messages.get("workspace.audit.state." + worst), counts, family ? "/console/workspace/families/" + a.rootId() : links.open(a.rootId()),
                    family ? "/console/workspace/families/" + a.rootId() + "/rows" : null, a.status() != null && reviewCounts.containsKey(head.id())
                    && ReviewConsole.changesPending(a.status(), reviewCounts.get(head.id()).unapproved())));
        }
        return new Listing(page, rows);
    }

    /** The model of the list by family: the rows. */
    void fill(Model model, Listing list) {
        model.addAttribute("familyRows", list.rows());
        model.addAttribute("familyView", true);
        model.addAttribute("auditOn", audit.getIfAvailable() != null);
    }

    /** The switch between the two views, on both of them: a link keeps the filters of the list and says which view it is (which is then remembered). */
    void fillSwitch(Model model, Map<String, String> params, boolean byFamily) {
        UriComponentsBuilder base = UriComponentsBuilder.fromPath("/console/workspace");
        for (String name : ConsoleWorkspaceListingController.LIST_PARAMS) {
            String value = params.get(name);
            if (value != null && !value.isBlank() && !name.equals("page")) {
                base.queryParam(name, value.strip());
            }
        }
        String family = base.cloneBuilder().queryParam("view", "family").build().encode().toUriString();
        String rows = base.cloneBuilder().queryParam("view", "rows").build().encode().toUriString();
        model.addAttribute("viewTabs", List.of(new Tab(messages.get("workspace.family.view.family"), family, null),
                new Tab(messages.get("workspace.family.view.rows"), rows, null)));
        model.addAttribute("viewCurrent", byFamily ? family : rows);
    }
}
