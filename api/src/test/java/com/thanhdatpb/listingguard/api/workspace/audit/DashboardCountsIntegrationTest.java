package com.thanhdatpb.listingguard.api.workspace.audit;

import static org.assertj.core.api.Assertions.assertThat;

import com.thanhdatpb.listingguard.api.workspace.WorkspaceListings;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.ListingFilter;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceTypes.ListingStatus;
import com.thanhdatpb.listingguard.api.workspace.dashboard.DashboardReader;
import com.thanhdatpb.listingguard.api.workspace.family.FamilyChanges;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueModels.Group;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * The counts of the boards (ADR-074) after a run of everything they count, checked against the database and against the lists a number opens: the count made after
 * each change is the count made from the data, and each figure is what its list says.
 */
class DashboardCountsIntegrationTest extends DashboardBase {

    private static final ZoneId ZONE = ZoneId.of("Asia/Ho_Chi_Minh");

    @Autowired
    private WorkspaceListings listingStore;
    @Autowired
    private FamilyChanges changes;

    private List<DashboardReader.Count> counts(World w, UUID project, int days) {
        LocalDate today = LocalDate.now(ZONE);
        return dashboards.counts(w.client(), List.of(project), today.minusDays(days - 1L), today.minusDays(89));
    }

    private static long sum(List<DashboardReader.Count> counts, DashboardReader.Part part, String metric) {
        return counts.stream().filter(c -> c.part() == part && c.metric().equals(metric)).mapToLong(DashboardReader.Count::value).sum();
    }

    private long number(String sql, Object... args) {
        return jdbc.queryForObject(sql, Long.class, args);
    }

    private long families(World w, UUID project, ListingStatus status, String check) {
        ListingFilter filter = new ListingFilter(null, null, status, null, false, "", Set.of(project));
        return listingStore.familyHeads(w.client(), filter, 0, check).total();
    }

    /** Every figure of "how things stand" is the total of the list it opens. */
    private void assertTheFiguresAreThoseOfTheirLists(World w) {
        UUID project = w.alpha().id();
        List<DashboardReader.Count> counts = counts(w, project, 30);
        for (ListingStatus status : ListingStatus.values()) {
            long counted = counts.stream().filter(c -> c.part() == DashboardReader.Part.NOW && c.metric().equals("sets") && c.dim().equals(status.name()))
                    .mapToLong(DashboardReader.Count::value).sum();
            assertThat(counted).as("sets %s", status).isEqualTo(families(w, project, status, null));
        }
        assertThat(sum(counts, DashboardReader.Part.NOW, "sets")).as("sets").isEqualTo(families(w, project, null, null));
        assertThat(sum(counts, DashboardReader.Part.NOW, "sets_blocked")).as("blocked").isEqualTo(families(w, project, null, "BLOCKED"));
        assertThat(sum(counts, DashboardReader.Part.NOW, "sets_new_risk")).as("new risk").isEqualTo(families(w, project, null, "NEW_RISK"));

        var pending = changes.pending(w.client(), Set.of(project), null, null, 1, 500);
        assertThat(sum(counts, DashboardReader.Part.NOW, "sets_changed")).as("changed").isEqualTo(pending.total());
        assertThat(sum(counts, DashboardReader.Part.NOW, "new_children")).as("new children")
                .isEqualTo(pending.items().stream().mapToLong(FamilyChanges.Pending::added).sum());

        var work = dashboards.work(w.client(), List.of(project), Instant.now().minus(30, ChronoUnit.DAYS), Instant.now());
        long waiting = work.waiting().stream().mapToLong(DashboardReader.Waiting::sets).sum();
        assertThat(waiting).as("waiting").isEqualTo(reviewStore.queue(w.client(), Set.of(project), null, null, null, 0, 500).total());

        // the groups of the queue as an OWNER sees the whole project, level by level
        Map<String, Long> queued = groups(w.owner(), project, false).stream().collect(Collectors.groupingBy((Group g) -> g.tier().name(), Collectors.counting()));
        Map<String, Long> counted = work.groups().stream()
                .filter(t -> t.open() > 0).collect(Collectors.toMap(DashboardReader.Tiered::tier, DashboardReader.Tiered::open));
        assertThat(counted).as("groups by level").isEqualTo(queued);
    }

    @Test
    void theCountAfterEachChangeIsTheCountMadeFromTheDataAndEachFigureIsItsList() {
        Marked m = worked();
        var w = m.w();

        // only what was announced and heard after each commit: no count of everything has run yet
        assertThat(refresher.drain()).isPositive();
        assertTheFiguresAreThoseOfTheirLists(w);

        List<DashboardReader.Count> counts = counts(w, w.alpha().id(), 30);
        assertThat(sum(counts, DashboardReader.Part.PERIOD, "sent")).as("sent")
                .isEqualTo(number("SELECT count(*) FROM workspace_review WHERE client_id = ?", w.client())).isEqualTo(2);
        assertThat(sum(counts, DashboardReader.Part.PERIOD, "approved")).as("approved")
                .isEqualTo(number("SELECT count(*) FROM workspace_review WHERE client_id = ? AND outcome = 'APPROVED'", w.client())).isEqualTo(1);
        assertThat(sum(counts, DashboardReader.Part.PERIOD, "sent_back")).as("sent back")
                .isEqualTo(number("SELECT count(*) FROM workspace_review WHERE client_id = ? AND outcome = 'CHANGES_REQUESTED'", w.client())).isEqualTo(1);
        assertThat(sum(counts, DashboardReader.Part.PERIOD, "export_rows")).as("rows exported")
                .isEqualTo(number("SELECT coalesce(sum(listing_count), 0) FROM workspace_export_log WHERE client_id = ?", w.client())).isPositive();
        assertThat(counts).as("one set, exported whole").filteredOn(c -> c.metric().equals("export_sets")).singleElement()
                .satisfies(c -> assertThat(List.of(c.dim(), String.valueOf(c.value()))).containsExactly("WHOLE", "1"));
        assertThat(sum(counts, DashboardReader.Part.PERIOD, "gate_opened")).as("blocks opened")
                .isEqualTo(number("SELECT count(*) FROM workspace_status_override WHERE client_id = ?", w.client()));
        assertThat(sum(counts, DashboardReader.Part.PERIOD, "false_positive")).as("false positives").isEqualTo(1);
        assertThat(sum(counts, DashboardReader.Part.FEEDBACK, "verdicts")).as("verdicts of the feedback window").isEqualTo(1);
        assertThat(sum(counts, DashboardReader.Part.PERIOD, "bulk_rows")).as("children a bulk fix changed")
                .isEqualTo(number("SELECT count(*) FROM workspace_bulk_run_row r JOIN workspace_listing l ON l.id = r.listing_id WHERE r.client_id = ? "
                        + "AND r.outcome = 'CHANGED' AND l.parent_sku IS NOT NULL", w.client())).isEqualTo(3);
        assertThat(sum(counts, DashboardReader.Part.NOW, "sets_changed")).as("the exported set changed afterwards").isEqualTo(1);

        List<String> afterEvents = countsOf(w.client());
        refresher.reconcile();
        assertThat(countsOf(w.client())).as("a count made from the data changes nothing").isEqualTo(afterEvents);
        refresher.reconcile();
        assertThat(countsOf(w.client())).as("and it can run again").isEqualTo(afterEvents);
    }

    @Test
    void aNewRiskIsKeptUntilTheListingIsCleanOrItsBlockIsOpenedAndItsTimeIsMeasured() {
        Marked m = marked();
        var w = m.w();
        // the findings first appeared five hours ago
        jdbc.update("UPDATE workspace_listing_finding SET first_seen_at = first_seen_at - interval '5 hours' WHERE client_id = ?", w.client());
        refresher.drain();

        // the five children of the two sets got the mark when the watchlist changed
        assertThat(number("SELECT count(*) FROM workspace_dashboard_risk WHERE client_id = ? AND resolved_at IS NULL", w.client())).isEqualTo(5);
        assertThat(jdbc.queryForList("SELECT DISTINCT trigger_kind FROM workspace_dashboard_risk WHERE client_id = ?", String.class, w.client()))
                .containsExactly("WATCHLIST");

        edit(w, m.first().get(1), Map.of("item_name", "Plain mug"));
        audit();
        jdbc.update("INSERT INTO workspace_status_override (client_id, listing_id, opened_by, reason, content_hash, audit_state, block_reasons) "
                + "VALUES (?, ?, ?, 'synthetic', ?, 'ERROR', 'HIGH')", w.client(), m.first().get(2).id(), w.lead().getId(), fresh(m.first().get(2)).contentHash());
        refresher.reconcile();

        assertThat(jdbc.queryForObject("SELECT resolution FROM workspace_dashboard_risk WHERE listing_id = ?", String.class, m.first().get(1).id()))
                .isEqualTo("CLEAN");
        assertThat(jdbc.queryForObject("SELECT resolution FROM workspace_dashboard_risk WHERE listing_id = ?", String.class, m.first().get(2).id()))
                .isEqualTo("OPENED");
        var total = dashboards.risks(w.client(), List.of(w.alpha().id()), Instant.now().minus(30, ChronoUnit.DAYS)).stream()
                .filter(r -> r.kind() == null).findFirst().orElseThrow();
        assertThat(total.listings()).isEqualTo(5);
        assertThat(total.resolved()).isEqualTo(2);
        assertThat(total.medianSeconds()).as("about five hours").isBetween(5 * 3600L - 60, 5 * 3600L + 600);
        // counted again, the opened one is not news again although the listing still has the mark
        refresher.reconcile();
        assertThat(number("SELECT count(*) FROM workspace_dashboard_risk WHERE client_id = ?", w.client())).isEqualTo(5);
    }

    @Test
    void aGroupThatLeavesTheQueueIsCountedResolvedAndThePeriodReadsOnlyItsDays() {
        Marked m = marked();
        var w = m.w();
        refresher.drain();
        assertThat(number("SELECT count(*) FROM workspace_dashboard_group WHERE client_id = ? AND resolved_at IS NULL", w.client())).isPositive();

        for (var child : m.children()) {
            edit(w, child, Map.of("item_name", "Plain mug " + child.sku()));
        }
        audit();
        refresher.drain();

        assertThat(number("SELECT count(*) FROM workspace_dashboard_group WHERE client_id = ? AND kind = 'MARK' AND resolved_at IS NOT NULL", w.client()))
                .isEqualTo(1);

        // two reviews of a set: one sent today, one forty days ago
        var root = fresh(m.first().get(0));
        for (int daysAgo : new int[] {0, 40}) {
            jdbc.update("INSERT INTO workspace_review (client_id, project_id, account_id, root_listing_id, from_status, submitted_at, rows_new, rows_changed, "
                    + "outcome, decided_at) VALUES (?, ?, ?, ?, 'DRAFT', now() - (? * interval '1 day'), 1, 0, 'WITHDRAWN', now() - (? * interval '1 day'))",
                    w.client(), w.alpha().id(), root.accountId(), root.id(), daysAgo, daysAgo);
        }
        refresher.reconcile();

        assertThat(sum(counts(w, w.alpha().id(), 7), DashboardReader.Part.PERIOD, "sent")).isEqualTo(1);
        assertThat(sum(counts(w, w.alpha().id(), 30), DashboardReader.Part.PERIOD, "sent")).isEqualTo(1);
        assertThat(sum(counts(w, w.alpha().id(), 90), DashboardReader.Part.PERIOD, "sent")).isEqualTo(2);
    }

    @Test
    void theCountsOfOneProjectNeverHoldAnotherNorAnotherClient() {
        Marked m = marked();
        var w = m.w();
        etsyListing(w, w.owner(), w.betaShop(), "BETA-1", "A plain synthetic mug", "A mug.", "mug");
        audit();
        refresher.reconcile();

        assertThat(counts(w, w.beta().id(), 30)).filteredOn(c -> c.part() == DashboardReader.Part.NOW && c.metric().equals("sets"))
                .extracting(DashboardReader.Count::value).containsExactly(1L);
        assertThat(counts(w, w.alpha().id(), 30)).extracting(DashboardReader.Count::projectId).containsOnly(w.alpha().id());
        LocalDate from = LocalDate.now(ZONE).minusDays(89);
        assertThat(dashboards.counts(UUID.randomUUID(), List.of(w.alpha().id()), from, from)).isEmpty();
        assertThat(m.children()).isNotEmpty();
    }
}
