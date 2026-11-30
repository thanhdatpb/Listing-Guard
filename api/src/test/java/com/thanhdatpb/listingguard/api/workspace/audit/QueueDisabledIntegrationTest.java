package com.thanhdatpb.listingguard.api.workspace.audit;

import static org.assertj.core.api.Assertions.assertThat;

import com.thanhdatpb.listingguard.api.console.QueueNavAdvice;
import com.thanhdatpb.listingguard.api.workspace.CellLocator;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.api.workspace.bulk.BulkService;
import com.thanhdatpb.listingguard.api.workspace.bulk.PreviewJobs;
import com.thanhdatpb.listingguard.api.workspace.queue.EvidenceService;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueRescan;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueService;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueStore;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;

/**
 * With the work queue off (ADR-073: the review of ADR-072 is on, the flag of this change is not) nothing of it exists: no bean, no route, nothing of it on a page,
 * and what V70 added stays empty however the workspace is used.
 */
class QueueDisabledIntegrationTest extends ReviewBase {

    @Autowired
    private ApplicationContext context;

    @Test
    void noBeanOfTheChangeExists() {
        for (Class<?> type : List.of(QueueService.class, QueueStore.class, QueueRescan.class, EvidenceService.class, PreviewJobs.class, BulkService.class,
                CellLocator.class, QueueNavAdvice.class)) {
            assertThat(context.getBeanNamesForType(type)).as(type.getSimpleName()).isEmpty();
        }
    }

    @Test
    void everyRouteOfTheChangeIsA404ForGetAndPost() throws Exception {
        World w = world();
        String queue = "/console/workspace/queue";
        for (String path : List.of(queue, queue + "/badge", queue + "/progress", queue + "/sets?project=" + w.alpha().id() + "&kind=MARK&key=x",
                queue + "/impact?project=" + w.alpha().id() + "&kind=MARK&key=x", queue + "/bulk?project=" + w.alpha().id() + "&kind=MARK&key=x",
                queue + "/bulk/" + UUID.randomUUID(), queue + "/runs", queue + "/runs/" + UUID.randomUUID(),
                "/console/workspace/evidence?listing=" + UUID.randomUUID() + "&position=0")) {
            assertThat(status(w.owner(), path)).as("GET " + path).isEqualTo(404);
        }
        for (String path : List.of(queue + "/assign", queue + "/start-page", queue + "/watchlist-impact", queue + "/rule-impact", queue + "/bulk",
                queue + "/bulk/preview", queue + "/bulk/" + UUID.randomUUID() + "/apply", queue + "/runs/" + UUID.randomUUID() + "/undo")) {
            assertThat(send(w.owner(), path).getResponse().getStatus()).as("POST " + path).isEqualTo(404);
        }
    }

    @Test
    void thePagesSayNothingOfItAndWhatItAddedToTheDatabaseStaysEmpty() throws Exception {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon A");
        List<Listing> family = family(w, shop, "ZB-SET", 2);
        serve("off", "Unrelatedmark");
        edit(w, family.get(1), Map.of("item_name", "Zephyrquill mug"));
        watch(w.team(), "Zephyrquill");
        audit();
        profileService.setLevel(actorOf(w.lead()), w.alpha().id(), "listing-rules:AMAZON:title_length", "OFF", "synthetic");

        String base = "/console/workspace/families/" + family.get(0).id();
        for (String path : List.of(base, base + "/findings/" + family.get(1).id(), base + "/history", "/console/workspace?view=family",
                "/console/watchlist?project=" + w.alpha().id() + "&add=1", "/console/rule-profile?project=" + w.alpha().id(),
                "/console/workspace/listings/" + family.get(1).id() + "/history")) {
            nextRequest();
            String html = new String(open(w.lead(), path + (path.contains("?") ? "&" : "?") + "lang=vi").getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);
            for (String mark : List.of("/console/workspace/queue", "/console/workspace/evidence", "evidence-drawer", "queue.js", "Việc cần làm", "bulk-fix",
                    "watch-impact", "data-rule-impact", "data-bulk-run", "data-queue-region")) {
                assertThat(html).as(path + " " + mark).doesNotContain(mark);
            }
        }

        UUID client = w.client();
        for (String table : List.of("workspace_bulk_run", "workspace_bulk_run_row", "workspace_queue_pref")) {
            assertThat(jdbc.queryForObject("SELECT count(*) FROM " + table + " WHERE client_id = ?", Long.class, client)).as(table).isZero();
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM workspace_listing_finding f JOIN workspace_listing l ON l.id = f.listing_id WHERE l.client_id = ?",
                Long.class, client)).isPositive();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM workspace_listing_finding f JOIN workspace_listing l ON l.id = f.listing_id WHERE l.client_id = ? "
                + "AND f.first_seen_at IS NOT NULL", Long.class, client)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM workspace_rule_event WHERE client_id = ? AND false_positives IS NOT NULL", Long.class, client)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM workspace_listing_history WHERE client_id = ? AND bulk_run_id IS NOT NULL", Long.class, client)).isZero();
    }
}
