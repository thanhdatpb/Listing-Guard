package com.thanhdatpb.listingguard.api.workspace.audit;

import static org.assertj.core.api.Assertions.assertThat;

import com.thanhdatpb.listingguard.api.console.ConsoleAccount;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.api.workspace.bulk.BulkModels;
import com.thanhdatpb.listingguard.api.workspace.bulk.BulkModels.Operation;
import com.thanhdatpb.listingguard.api.workspace.bulk.BulkModels.PlanRow;
import com.thanhdatpb.listingguard.api.workspace.bulk.BulkRunStore;
import com.thanhdatpb.listingguard.api.workspace.bulk.BulkService;
import com.thanhdatpb.listingguard.api.workspace.bulk.ChangeImpact;
import com.thanhdatpb.listingguard.api.workspace.bulk.PreviewJobs;
import com.thanhdatpb.listingguard.api.workspace.queue.EvidenceService;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueModels.Group;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueModels.Kind;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueService;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueStore;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

/**
 * What the tests of the work queue and the bulk fix (ADR-073) share: the families that ask for a review with the queue on, a mark on the client's watchlist that
 * some titles carry, and the counts of the database. Every client, SKU, mark and address is synthetic.
 */
@TestPropertySource(properties = "listing-guard.workspace.queue.enabled=true")
abstract class QueueBase extends ReviewBase {

    /** The invented mark of the tests. */
    protected static final String MARK = "Zephyrquill";

    @Autowired
    protected QueueService queue;
    @Autowired
    protected EvidenceService evidence;
    @Autowired
    protected PreviewJobs previews;
    @Autowired
    protected BulkService bulk;
    @Autowired
    protected BulkRunStore runStore;
    @Autowired
    protected ChangeImpact impacts;

    /** Two sets of one account (two and three children), the mark in the title of every child, audited. The seller of the world is responsible for both. */
    protected record Marked(World w, SellerAccount shop, List<Listing> first, List<Listing> second) {

        List<Listing> children() {
            List<Listing> all = new ArrayList<>(first.subList(1, first.size()));
            all.addAll(second.subList(1, second.size()));
            return all;
        }
    }

    protected Marked marked() {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon Alpha");
        List<Listing> first = family(w, shop, "MUG-P", 2);
        List<Listing> second = family(w, shop, "CUP-P", 3);
        serve("queue", "Unrelatedmark");
        List<Listing> children = new ArrayList<>(first.subList(1, first.size()));
        children.addAll(second.subList(1, second.size()));
        for (Listing child : children) {
            edit(w, child, Map.of("item_name", MARK + " mug " + child.sku()));
        }
        watch(w.team(), MARK);
        audit();
        nextRequest();
        return new Marked(w, shop, refresh(first), refresh(second));
    }

    protected List<Listing> refresh(List<Listing> listings) {
        return listings.stream().map(this::fresh).toList();
    }

    protected List<Group> groups(ConsoleAccount who, UUID project, boolean own) {
        nextRequest();
        return queue.groups(actorOf(who), List.of(project), own);
    }

    protected Group markGroup(ConsoleAccount who, World w) {
        return groups(who, w.alpha().id(), false).stream().filter(group -> group.kind() == Kind.MARK).findFirst().orElseThrow();
    }

    /** The listings the findings of the mark are on, as the database has them. */
    protected List<UUID> listingsWithMark(World w) {
        return jdbc.queryForList("SELECT DISTINCT f.listing_id FROM workspace_listing_finding f JOIN workspace_listing l ON l.id = f.listing_id WHERE l.client_id = ? "
                + "AND lower(f.mark) = lower(?)", UUID.class, w.client(), MARK);
    }

    protected List<BulkModels.Target> targets(ConsoleAccount who, World w, Group group, boolean own) {
        nextRequest();
        Map<UUID, Set<String>> fields = new LinkedHashMap<>();
        for (QueueStore.HitListing hit : queue.targets(actorOf(who), w.alpha().id(), group.kind(), group.key(), own)) {
            fields.computeIfAbsent(hit.listingId(), id -> new java.util.LinkedHashSet<>()).add(hit.field());
        }
        return fields.entrySet().stream().map(e -> new BulkModels.Target(e.getKey(), e.getValue())).toList();
    }

    protected static BulkModels.Spec replace(String find, String replacement) {
        return new BulkModels.Spec(Operation.REPLACE, find, replacement, true, true, List.of(), null, null);
    }

    /** A preview of the person, made. */
    protected PreviewJobs.Job preview(ConsoleAccount who, BulkModels.Request request) {
        nextRequest();
        PreviewJobs.Job job = previews.start(actorOf(who), request);
        previews.await(job, Duration.ofSeconds(60));
        assertThat(job.state()).as("%s", job.error()).isEqualTo(PreviewJobs.State.DONE);
        return job;
    }

    protected PreviewJobs.Job previewOfMark(ConsoleAccount who, World w, BulkModels.Spec spec) {
        Group group = markGroup(who, w);
        return preview(who, new BulkModels.Request(w.alpha().id(), group.kind(), group.key(), targets(who, w, group, false), spec));
    }

    protected Map<UUID, PlanRow> rowsOf(PreviewJobs.Job job) {
        return job.plan().rows().stream().collect(Collectors.toMap(PlanRow::listingId, row -> row));
    }

    protected UUID apply(ConsoleAccount who, PreviewJobs.Job job) {
        nextRequest();
        return bulk.apply(actorOf(who), job);
    }

    protected BulkRunStore.Row runRow(ConsoleAccount who, UUID run, Listing listing) {
        nextRequest();
        return bulk.rows(actorOf(who), run).stream().filter(row -> row.listingId().equals(listing.id())).findFirst().orElseThrow();
    }

    /** The number of rows of this client in every table of the workspace, and the versions of its listings: what a preview must leave as it is. */
    protected Map<String, Long> snapshot(UUID client) {
        Map<String, Long> counts = new LinkedHashMap<>();
        for (String table : jdbc.queryForList("SELECT table_name FROM information_schema.columns WHERE table_schema = current_schema() AND column_name = 'client_id' "
                + "AND table_name LIKE 'workspace\\_%' ORDER BY table_name", String.class)) {
            counts.put(table, jdbc.queryForObject("SELECT count(*) FROM " + table + " WHERE client_id = ?", Long.class, client));
        }
        counts.put("versions", jdbc.queryForObject("SELECT coalesce(sum(version), 0) FROM workspace_listing WHERE client_id = ?", Long.class, client));
        return counts;
    }

    protected String title(Listing listing) {
        return fresh(listing).data().get("item_name");
    }
}
