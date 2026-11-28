package com.thanhdatpb.listingguard.api.perf;

import static com.thanhdatpb.listingguard.api.console.ConsoleTestSupport.signedIn;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.thanhdatpb.listingguard.api.client.Client;
import com.thanhdatpb.listingguard.api.client.ClientProvisioning;
import com.thanhdatpb.listingguard.api.console.ConsoleAccount;
import com.thanhdatpb.listingguard.api.console.ConsoleAccountRepository;
import com.thanhdatpb.listingguard.api.console.ConsoleRole;
import com.thanhdatpb.listingguard.api.console.ConsoleUser;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * The query budget of the Console (ADR-065): a request sends at most {@value #BUDGET} SQL statements, and the number does not grow with what the page
 * lists (no N+1). The statements are counted through the data source ({@link QueryCounter}); the pages are the ones the budget names: the home page,
 * the list of the workspace and a listing page. A failure prints every statement, in order, so the one that repeats is easy to see.
 */
abstract class ConsoleQueryBudgetBase {

    static final int BUDGET = 15;

    /**
     * What the home page may send. The health report of the home page is a dozen aggregate statements over the last eight weeks, which is more than
     * the budget by itself: with the default settings the home page is held to the number it sends today (it may not grow), and with
     * {@code listing-guard.console.home-cache-ttl} on it is held to the budget (ADR-065, "known exceptions").
     */
    abstract int homeLimit();

    @Autowired
    MockMvc mvc;
    @Autowired
    ClientProvisioning provisioning;
    @Autowired
    ConsoleAccountRepository accounts;
    @Autowired
    JdbcTemplate jdbc;
    @MockitoBean
    JavaMailSender mailSender;

    private record Team(Client client, ConsoleUser admin) {
    }

    private Team team() {
        Client client = provisioning.createClient("qb" + UUID.randomUUID().toString().replace("-", "").substring(0, 20));
        ConsoleUser admin = new ConsoleUser("budget-" + UUID.randomUUID() + "@example.test", client.getId());
        accounts.saveAndFlush(new ConsoleAccount(admin.email(), client.getId(), ConsoleRole.ADMIN));
        return new Team(client, admin);
    }

    private QueryCounter.Counted<MvcResult> page(ConsoleUser user, String path) throws Exception {
        // the first request of a session warms what a process keeps (the rulesets, the catalog state, the message bundles): a budget is for the steady state
        mvc.perform(get(path).with(signedIn(user))).andReturn();
        QueryCounter.Counted<MvcResult> counted = QueryCounter.count(() -> mvc.perform(get(path).with(signedIn(user))).andReturn());
        assertThat(counted.result().getResponse().getStatus()).as(path).isEqualTo(200);
        // the numbers are in the log of the build, so a rise can be seen before it reaches the limit
        System.out.printf("[query budget] %s %s: %d statements%n", getClass().getSimpleName(), path.replaceAll("[0-9a-f]{8}-[0-9a-f-]{27}", "{id}"), counted.count());
        return counted;
    }

    @Test
    void theHomePageStaysInTheBudget() throws Exception {
        Team team = team();
        QueryCounter.Counted<MvcResult> counted = page(team.admin(), "/console");
        assertThat(counted.count()).as("statements of /console%n%s", counted.describe()).isLessThanOrEqualTo(homeLimit());
    }

    @Test
    void theListOfTheWorkspaceStaysInTheBudgetWhateverItsSize() throws Exception {
        Team shortList = team();
        WorkspacePerfFixture.seed(jdbc, shortList.client().getId(), 4, 12);
        QueryCounter.Counted<MvcResult> small = page(shortList.admin(), "/console/workspace");
        assertThat(rows(small)).as("a short list").isLessThan(20);

        Team longList = team();
        WorkspacePerfFixture.seed(jdbc, longList.client().getId(), 2, 5_000);
        QueryCounter.Counted<MvcResult> full = page(longList.admin(), "/console/workspace");
        assertThat(rows(full)).as("a full page").isGreaterThanOrEqualTo(50);
        QueryCounter.Counted<MvcResult> filtered = page(longList.admin(), "/console/workspace?q=amber&status=DRAFT&marketplace=AMAZON&page=3");

        assertThat(full.count()).as("statements of the full list%n%s", full.describe()).isLessThanOrEqualTo(BUDGET);
        assertThat(filtered.count()).as("statements of the filtered list%n%s", filtered.describe()).isLessThanOrEqualTo(BUDGET);
        assertThat(full.count()).as("no N+1: a page of 50 rows sends as many statements as a page of a dozen%n%s", full.describe())
                .isEqualTo(small.count());
    }

    @Test
    void aListingPageStaysInTheBudgetWhateverItsChildren() throws Exception {
        Team team = team();
        WorkspacePerfFixture.seed(jdbc, team.client().getId(), 2, 400);
        UUID parent = jdbc.queryForObject("SELECT id FROM workspace_listing WHERE client_id = ? AND role = 'PARENT' ORDER BY sku LIMIT 1", UUID.class,
                team.client().getId());
        UUID child = jdbc.queryForObject("SELECT id FROM workspace_listing WHERE client_id = ? AND role = 'CHILD' ORDER BY sku LIMIT 1", UUID.class,
                team.client().getId());
        QueryCounter.Counted<MvcResult> withChildren = page(team.admin(), "/console/workspace/listings/" + parent);
        QueryCounter.Counted<MvcResult> alone = page(team.admin(), "/console/workspace/listings/" + child);
        assertThat(withChildren.count()).as("statements of a parent listing%n%s", withChildren.describe()).isLessThanOrEqualTo(BUDGET);
        assertThat(alone.count()).as("statements of a child listing%n%s", alone.describe()).isLessThanOrEqualTo(BUDGET);
    }

    private static long rows(QueryCounter.Counted<MvcResult> counted) throws Exception {
        String html = counted.result().getResponse().getContentAsString(StandardCharsets.UTF_8);
        return html.split("<tr", -1).length - 2L;
    }
}
