package com.thanhdatpb.listingguard.api.workspace.audit;

import static org.assertj.core.api.Assertions.assertThat;

import com.thanhdatpb.listingguard.api.console.ConsoleAccount;
import com.thanhdatpb.listingguard.api.perf.CountingDataSourceConfig;
import com.thanhdatpb.listingguard.api.perf.QueryCounter;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MvcResult;

/**
 * The work queue in the workspace console (ADR-064, ADR-073 §9): where a seller lands, the entry of the menu, and the statements of the queue, which stay within
 * the budget and do not grow with the sets.
 */
@Import(CountingDataSourceConfig.class)
@TestPropertySource(properties = "listing-guard.console.mode=workspace")
class QueueWorkspaceModeIntegrationTest extends QueueBase {

    private static final String QUEUE = "/console/workspace/queue";

    private MvcResult fetch(ConsoleAccount who, String path) throws Exception {
        nextRequest();
        return open(who, path);
    }

    @Test
    void aSellerOpensTheConsoleOnTheQueueUntilTheyChooseTheHomePage() throws Exception {
        var w = world();
        amazonShop(w, "Amazon Alpha");

        MvcResult opened = fetch(w.seller(), "/console/");

        assertThat(opened.getResponse().getStatus()).isEqualTo(302);
        assertThat(opened.getResponse().getRedirectedUrl()).isEqualTo(QUEUE);
        assertThat(fetch(w.seller(), "/console/?view=home").getResponse().getStatus()).as("the home page asked for by name").isEqualTo(200);
        assertThat(fetch(w.lead(), "/console/").getResponse().getStatus()).as("a lead keeps the home page").isEqualTo(200);
        assertThat(fetch(w.seller(), QUEUE + "?lang=vi").getResponse().getContentAsString(StandardCharsets.UTF_8)).contains("Việc cần làm")
                .contains("data-queue-badge").contains("href=\"/console?view=home\"").contains("id=\"queue-start\"");

        nextRequest();
        queue.chooseStartPage(actorOf(w.seller()), "HOME");

        assertThat(fetch(w.seller(), "/console/").getResponse().getStatus()).isEqualTo(200);
    }

    @Test
    void theQueueStaysWithinItsBudgetOfStatementsHoweverManySetsItHas() throws Exception {
        var w = world();
        SellerAccount shop = amazonShop(w, "Amazon Alpha");
        serve("budget", "Unrelatedmark");
        watch(w.team(), MARK);
        mark(w, family(w, shop, "SET-0", 2));
        audit();
        int few = statements(w.lead(), QUEUE + "?project=" + w.alpha().id());
        for (int i = 1; i < 6; i++) {
            mark(w, family(w, shop, "SET-" + i, 3));
        }
        audit();

        int lead = statements(w.lead(), QUEUE + "?project=" + w.alpha().id());
        int seller = statements(w.seller(), QUEUE + "?project=" + w.alpha().id());
        String key = markGroup(w.lead(), w).key();
        int panel = statements(w.lead(), QUEUE + "/sets?project=" + w.alpha().id() + "&kind=MARK&key=" + key + "&scope=all");

        System.out.printf("[query budget] queue: lead with one set %d, lead with six %d, seller %d, the sets of a group %d%n", few, lead, seller, panel);
        // the queue reads the review's sets on a thread of its own, and the counter sees this thread's statements only: the budget of 15 leaves 14 here
        assertThat(lead).isLessThanOrEqualTo(14);
        assertThat(seller).isLessThanOrEqualTo(14);
        assertThat(panel).isLessThanOrEqualTo(15);
        assertThat(lead).as("the statements do not grow with the sets").isLessThanOrEqualTo(few + 1);
    }

    private void mark(World w, List<Listing> set) {
        for (Listing child : set.subList(1, set.size())) {
            edit(w, child, Map.of("item_name", MARK + " mug " + child.sku()));
        }
    }

    private int statements(ConsoleAccount who, String path) throws Exception {
        fetch(who, path);
        nextRequest();
        QueryCounter.Counted<MvcResult> counted = QueryCounter.count(() -> open(who, path));
        assertThat(counted.result().getResponse().getStatus()).as(path).isEqualTo(200);
        assertThat(counted.count()).as("the counter sees the statements").isPositive();
        if (counted.count() > 15) {
            System.out.println("[query budget] " + path + "\n" + counted.describe());
        }
        return counted.count();
    }
}
