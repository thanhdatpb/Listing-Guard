package com.thanhdatpb.listingguard.api.workspace.audit;

import static org.assertj.core.api.Assertions.assertThat;

import com.thanhdatpb.listingguard.api.feedback.FeedbackTarget;
import com.thanhdatpb.listingguard.api.feedback.FeedbackVerdict;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceExports;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.bulk.BulkModels;
import com.thanhdatpb.listingguard.api.workspace.bulk.PreviewJobs;
import com.thanhdatpb.listingguard.api.workspace.dashboard.DashboardReader;
import com.thanhdatpb.listingguard.api.workspace.dashboard.DashboardRefresher;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyExports;
import com.thanhdatpb.listingguard.api.workspace.page.WorkspaceFindingFeedback;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueModels.Group;
import com.thanhdatpb.listingguard.api.workspace.review.ReviewModels.Rows;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

/**
 * What the tests of the boards (ADR-074) share: the work queue with the dashboards on and no thread that counts by itself, so a test says when the counts are
 * made, and a run through everything a board counts. Every client, SKU, mark and address is synthetic.
 */
@TestPropertySource(properties = {"listing-guard.workspace.dashboards.enabled=true", "listing-guard.workspace.dashboards.auto-refresh=false"})
abstract class DashboardBase extends QueueBase {

    protected static final String BOARD = "/console/workspace/dashboard";

    @Autowired
    protected DashboardRefresher refresher;
    @Autowired
    protected DashboardReader dashboards;
    @Autowired
    protected WorkspaceFindingFeedback findingFeedback;

    /**
     * The two sets of {@link #marked()}, then everything a board counts, each through the service a person's click reaches: the first set sent (its block opened by
     * the lead), approved and exported as a whole; the second sent, commented on and sent back; a child of the exported set edited after it left; a "false
     * positive" on a finding; and the mark taken out of the titles of the second set by a bulk fix. Every change is audited.
     */
    protected Marked worked() {
        Marked m = marked();
        var w = m.w();
        UUID firstRoot = m.first().get(0).id();
        UUID secondRoot = m.second().get(0).id();

        sendOpened(w, firstRoot);
        var round = reviewStore.pending(w.client(), firstRoot).orElseThrow();
        var unit = transitions.unitOf(fresh(m.first().get(0))).orElseThrow();
        var seen = Rows.of(unit.members(), reviewStore.states(w.client(), unit.members().stream().map(Listing::id).toList())).unapprovedHashes();
        nextRequest();
        // the lead sent it, so the OWNER approves: nobody approves what they sent
        assertThat(reviews.approve(actorOf(w.owner()), firstRoot, round.id(), seen, true, "synthetic").done()).isTrue();

        sendOpened(w, secondRoot);
        var second = reviewStore.pending(w.client(), secondRoot).orElseThrow();
        nextRequest();
        reviews.comment(actorOf(w.reviewer()), secondRoot, m.second().get(1).id(), "item_name", "synthetic comment", null);
        nextRequest();
        reviews.requestChanges(actorOf(w.reviewer()), secondRoot, second.id(), "synthetic note");

        export(w, firstRoot, FamilyExports.Scope.WHOLE);
        edit(w, m.first().get(1), Map.of("item_name", MARK + " mug changed after the export"));
        audit();

        Listing judged = m.first().get(2);
        var stored = jdbc.queryForMap("SELECT a.input_hash, f.position, f.pack FROM workspace_listing_finding f JOIN workspace_listing_audit a "
                + "ON a.listing_id = f.listing_id WHERE f.listing_id = ? ORDER BY f.position LIMIT 1", judged.id());
        nextRequest();
        findingFeedback.record(actorOf(w.seller()), FeedbackTarget.workspace((String) stored.get("pack"), judged.id(), (Integer) stored.get("position"),
                ((String) stored.get("input_hash")).strip()), FeedbackVerdict.FALSE_POSITIVE, null);

        apply(w.lead(), previewOfSecond(m));
        audit();
        nextRequest();
        return m;
    }

    /** Sends a set as the lead, who may open the block its mark puts on it. */
    private void sendOpened(World w, UUID root) {
        nextRequest();
        var outcome = reviews.send(actorOf(w.lead()), List.of(root), true, "synthetic").get(0);
        assertThat(reviewStore.pending(w.client(), root)).as("%s %s", outcome.result(), outcome.blockers()).isPresent();
    }

    protected WorkspaceExports.Result export(World w, UUID root, FamilyExports.Scope scope) {
        var options = new FamilyExports.Options(scope, true, false, "", "", WorkspaceExports.Kind.BULK, WorkspaceExports.Medium.TXT, null, false, false, false,
                null);
        nextRequest();
        var plan = familyExports.plan(actorOf(w.lead()), List.of(root), options);
        nextRequest();
        return familyExports.export(actorOf(w.lead()), List.of(root), options, plan.preview().exportable());
    }

    private PreviewJobs.Job previewOfSecond(Marked m) {
        var w = m.w();
        Group group = markGroup(w.lead(), w);
        List<BulkModels.Target> wanted = new ArrayList<>(targets(w.lead(), w, group, false));
        var second = m.second().stream().map(Listing::id).toList();
        wanted.removeIf(target -> !second.contains(target.listingId()));
        return preview(w.lead(), new BulkModels.Request(w.alpha().id(), group.kind(), group.key(), wanted, replace(MARK, "Plain")));
    }

    /** Every row of the tables of the boards of a client, without the ids of the rows and the times a count was made: what two counts must agree on. */
    protected List<String> countsOf(UUID client) {
        List<String> rows = new ArrayList<>();
        for (String sql : List.of(
                "SELECT concat_ws('|', 'count', account_id, day, metric, dim, owner_id, value) FROM workspace_dashboard_count WHERE client_id = ?",
                "SELECT concat_ws('|', 'group', project_id, kind, cause, tier, resolved_at IS NULL) FROM workspace_dashboard_group WHERE client_id = ?",
                "SELECT concat_ws('|', 'breakdown', project_id, scope, scope_id, groups) FROM workspace_dashboard_breakdown WHERE client_id = ?",
                "SELECT concat_ws('|', 'risk', listing_id, mark_key, trigger_kind, trigger_version, opened_at, resolved_at, resolution) FROM workspace_dashboard_risk "
                        + "WHERE client_id = ?")) {
            rows.addAll(jdbc.queryForList(sql, String.class, client));
        }
        rows.sort(null);
        return rows;
    }
}
