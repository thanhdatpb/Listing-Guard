package com.thanhdatpb.listingguard.api.app;

import static com.thanhdatpb.listingguard.api.console.ConsoleTestSupport.signedIn;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.thanhdatpb.listingguard.api.console.ConsoleUser;
import com.thanhdatpb.listingguard.api.perf.CountingDataSourceConfig;
import com.thanhdatpb.listingguard.api.perf.QueryCounter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.web.context.request.RequestContextHolder;

/**
 * The list of listings (ADR-085) on a client with two seller accounts in one project and a third in another: what each role is shown, the tabs and their counts,
 * the filters a person keeps, the text for a Sheet, the two bulk actions, the same list by cause (ADR-125) and the cost of a page of 200 rows. Every name is
 * invented.
 */
@Import({com.thanhdatpb.listingguard.api.TestcontainersConfig.class, CountingDataSourceConfig.class})
@TestPropertySource(properties = {"listing-guard.app.web.enabled=true", "listing-guard.workspace.listing-review.enabled=true"})
class ListingIndexIntegrationTest extends AppApiTestBase {

    private static final UUID SHOP_ONE = UUID.fromString("00000000-0000-4000-8000-0000000a0001");
    private static final UUID SHOP_TWO = UUID.fromString("00000000-0000-4000-8000-0000000a0002");
    private static final UUID OTHER_SHOP = UUID.fromString("00000000-0000-4000-8000-0000000a0003");
    private static final Path SAMPLE = Path.of("src/test/resources/app-api/listings/seller-vi.json");
    private static final String CATALOG = "list-by-cause-1";

    private static UUID listingId(int n) {
        return UUID.fromString("00000000-0000-4000-8000-0000000b" + String.format("%04d", n));
    }

    @BeforeEach
    void listings() {
        cleanUp();
        account(SHOP_ONE, "AMAZON", "Test Shop One", ALPHA);
        account(SHOP_TWO, "ETSY", "Test Shop Two", ALPHA);
        account(OTHER_SHOP, "AMAZON", "Test Shop Elsewhere", BETA);
        UUID seller = account("seller");
        listing(1, SHOP_ONE, "T-001", null, "PARENT", "Mug one", "DRAFT", seller);
        listing(2, SHOP_ONE, "T-002", "T-001", "CHILD", "Mug one red", "DRAFT", seller);
        listing(3, SHOP_ONE, "T-003", null, "PARENT", "Mug three", "DRAFT", seller);
        listing(4, SHOP_TWO, "T-004", null, "PARENT", "=HYPERLINK(\"x\")", "DRAFT", null);
        listing(5, SHOP_TWO, "T-005", null, "PARENT", "Waiting for review", "IN_REVIEW", null);
        listing(6, SHOP_ONE, "T-006", null, "PARENT", "Ready one", "READY_TO_EXPORT", seller);
        listing(7, SHOP_ONE, "T-007", null, "PARENT", "Live one", "LIVE", null);
        listing(8, OTHER_SHOP, "T-008", null, "PARENT", "Another project", "DRAFT", null);
        RequestContextHolder.resetRequestAttributes();
    }

    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM workspace_feed_report WHERE client_id = ?", CLIENT);
        jdbc.update("DELETE FROM workspace_audit_run WHERE client_id = ?", CLIENT);
        jdbc.update("DELETE FROM workspace_listing WHERE client_id = ?", CLIENT);
        jdbc.update("DELETE FROM workspace_template WHERE client_id = ?", CLIENT);
        jdbc.update("DELETE FROM workspace_account WHERE client_id = ?", CLIENT);
        jdbc.update("DELETE FROM workspace_family_pref WHERE client_id = ? AND pref_key LIKE 'families.listings.%'", CLIENT);
        jdbc.update("DELETE FROM workspace_project_setting WHERE client_id = ?", CLIENT);
        jdbc.update("DELETE FROM trademark_catalog_version WHERE version = ?", CATALOG);
    }

    private void account(UUID id, String marketplace, String name, UUID project) {
        jdbc.update("INSERT INTO workspace_account (id, client_id, marketplace, name, brand, project_id) VALUES (?, ?, ?, ?, ?, ?)", id, CLIENT, marketplace, name,
                "Synthetic Brand", project);
        jdbc.update("INSERT INTO workspace_template (client_id, account_id, kind, version, source_format, field_row, first_data_row, header_rows, columns, header_hash) "
                + "VALUES (?, ?, ?, 1, 'BUILTIN', 1, 2, '[]'::jsonb, '[]'::jsonb, repeat('0', 64))", CLIENT, id, "ETSY".equals(marketplace) ? "ETSY_FIELDS" : "AMAZON_BULK");
    }

    private void listing(int n, UUID account, String sku, String parent, String role, String title, String status, UUID owner) {
        jdbc.update("INSERT INTO workspace_listing (id, client_id, account_id, template_id, sku, parent_sku, role, title, data, fields, content_hash, status, source, "
                + "owner_account_id, created_at, updated_at) SELECT ?, ?, ?, t.id, ?, ?, ?, ?, '{}'::jsonb, '{}'::jsonb, encode(sha256(convert_to(?, 'UTF8')), 'hex'), ?, 'IMPORT', ?, "
                + "TIMESTAMPTZ '2026-12-05 03:00:00+00', TIMESTAMPTZ '2026-12-05 03:00:00+00' FROM workspace_template t WHERE t.account_id = ?",
                listingId(n), CLIENT, account, sku, parent, role, title, sku, status, owner, account);
    }

    private JsonNode list(ConsoleUser who, String query) throws Exception {
        RequestContextHolder.resetRequestAttributes();
        MvcResult result = mvc.perform(get("/app-api/listings" + query).with(signedIn(who))).andExpect(status().isOk()).andReturn();
        return body(result).path("data");
    }

    private static List<String> skus(JsonNode view) {
        List<String> skus = new ArrayList<>();
        view.path("rows").forEach(row -> skus.add(row.path("sku").asText()));
        return skus;
    }

    private static long count(JsonNode view, String tab) {
        for (JsonNode candidate : view.path("tabs")) {
            if (candidate.path("code").asText().equals(tab)) {
                return candidate.path("count").asLong();
            }
        }
        return -1;
    }

    /** A synthetic report: errors on the parent and its variation, a file-level line and a level nobody knows. */
    private static final String REPORT = "Seller SKU\tSeverity\tError Code\tError Message\tField\n"
            + "T-001\tERROR\tE-1\tInvented error\tTitle\n"
            + "T-002\tERROR\tE-2\tInvented error of a variation\tTitle\n"
            + "\tSEVERE-DEMO\tE-9\tInvented file problem\t\n";

    private ResultActions upload(String who) throws Exception {
        var session = new MockHttpSession();
        String token = body(mvc.perform(get("/app-api/nav").session(session).with(signedIn(user(who)))).andReturn()).path("csrfToken").asText();
        RequestContextHolder.resetRequestAttributes();
        return mvc.perform(multipart("/app-api/feed-reports").file(new MockMultipartFile("file", "synthetic.txt", "text/plain",
                        REPORT.getBytes(StandardCharsets.UTF_8))).param("account", SHOP_ONE.toString()).session(session)
                .with(signedIn(user(who))).header("X-XSRF-TOKEN", token));
    }

    private JsonNode feed(String path) throws Exception {
        RequestContextHolder.resetRequestAttributes();
        return body(mvc.perform(get("/app-api/feed-reports" + path).with(signedIn(user("lead")))).andExpect(status().isOk()).andReturn()).path("data");
    }

    @Test
    void theAmazonErrorFilterShowsASetOnceUntilItsListingsAreEdited() throws Exception {
        upload("lead").andExpect(status().isOk());
        String filtered = "?owner=all&tab=ALL&issue=AMAZON_ERROR";
        assertThat(skus(list(user("lead"), filtered))).as("the parent and its variation both have an error").containsExactly("T-001");

        jdbc.update("UPDATE workspace_listing SET content_hash = repeat('d', 64) WHERE id = ?", listingId(1));
        assertThat(skus(list(user("lead"), filtered))).as("the variation is still as reported").containsExactly("T-001");
        jdbc.update("UPDATE workspace_listing SET content_hash = repeat('e', 64) WHERE id = ?", listingId(2));
        assertThat(skus(list(user("lead"), filtered))).isEmpty();
    }

    @Test
    void thePastUploadsOfAnAccountHaveCountsOnlyAndAStoredResultOpensAgain() throws Exception {
        upload("lead").andExpect(status().isOk());
        upload("lead").andExpect(status().isOk());

        JsonNode past = feed("/history?account=" + SHOP_ONE);
        assertThat(past.size()).isEqualTo(2);
        assertThat(past.get(0).path("id").asLong()).as("newest first").isGreaterThan(past.get(1).path("id").asLong());
        assertThat(past.get(0).path("rows").asInt()).isEqualTo(3);
        assertThat(past.get(0).path("errors").asInt()).isEqualTo(2);
        assertThat(past.get(0).path("warnings").asInt()).isEqualTo(1);
        assertThat(past.get(0).path("matched").asInt()).isEqualTo(2);
        assertThat(past.get(0).path("unmatched").asInt()).isZero();
        assertThat(past.get(0).path("unknownLevels").asInt()).isEqualTo(1);
        assertThat(past.get(0).path("fileMessages").asInt()).isEqualTo(1);
        assertThat(past.toString()).doesNotContain("T-001", "Invented");
        assertThat(feed("/history?account=" + SHOP_TWO).size()).isZero();

        JsonNode stored = feed("/" + past.get(1).path("id").asLong());
        assertThat(stored.path("matched").asInt()).isEqualTo(2);
        assertThat(stored.path("unknownSkus").size()).isZero();
        assertThat(stored.path("fileMessages").size()).isEqualTo(1);
        assertThat(stored.path("fileMessages").get(0).path("severity").asText()).isEqualTo("WARNING");
        assertThat(stored.path("fileMessages").get(0).path("rawLevel").asText()).isEqualTo("SEVERE-DEMO");

        RequestContextHolder.resetRequestAttributes();
        mvc.perform(get("/app-api/feed-reports/history?account=" + OTHER_SHOP).with(signedIn(user("seller")))).andExpect(status().isNotFound());
    }

    @Test
    void aPersonWithoutTheExportPermissionIsRefusedWith403AndNothingIsStored() throws Exception {
        upload("reviewer").andExpect(status().isForbidden());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM workspace_feed_report WHERE client_id = ?", Long.class, CLIENT)).isZero();
    }

    @Test
    void tabsCountTheSetsOfTheProjectsThePersonMaySeeAndNoOthers() throws Exception {
        JsonNode view = list(user("lead"), "?owner=all&tab=ALL");
        assertThat(skus(view)).containsExactlyInAnyOrder("T-001", "T-003", "T-004", "T-005", "T-006", "T-007");
        assertThat(count(view, "ALL")).isEqualTo(6);
        assertThat(count(view, "DRAFT")).isEqualTo(3);
        assertThat(count(view, "REVIEW")).isEqualTo(1);
        assertThat(count(view, "READY")).isEqualTo(1);
        assertThat(count(view, "LIVE")).isEqualTo(1);
        assertThat(skus(view)).as("the project of another team").doesNotContain("T-008");
        JsonNode drafts = list(user("lead"), "?owner=all&tab=DRAFT");
        assertThat(skus(drafts)).containsExactlyInAnyOrder("T-001", "T-003", "T-004");
        for (JsonNode row : view.path("rows")) {
            if (row.path("sku").asText().equals("T-001")) {
                assertThat(row.path("variants").asInt()).isEqualTo(1);
            }
        }
    }

    private List<String> found(ConsoleUser who, String query) throws Exception {
        RequestContextHolder.resetRequestAttributes();
        MvcResult result = mvc.perform(get("/app-api/search" + query).with(signedIn(who))).andExpect(status().isOk()).andReturn();
        List<String> skus = new ArrayList<>();
        body(result).path("data").path("hits").forEach(hit -> skus.add(hit.path("sku").asText()));
        return skus;
    }

    private void audit(int n, int errors) {
        jdbc.update("INSERT INTO workspace_listing_audit (listing_id, client_id, account_id, state, input_hash, analysis_version, trademark_ran, listing_version, "
                + "error_count, trademark_reason, content_hash) SELECT id, client_id, account_id, 'CLEAN', repeat('0', 64), repeat('0', 64), TRUE, version, ?, 'RAN', "
                + "content_hash FROM workspace_listing WHERE id = ?", errors, listingId(n));
    }

    private static String level(JsonNode view, String sku) {
        for (JsonNode row : view.path("rows")) {
            if (row.path("sku").asText().equals(sku)) {
                return row.path("level").path("code").asText();
            }
        }
        return "";
    }

    @Test
    void aSetIsNotCheckedUntilEveryListingOfItHasAResultOfItsCurrentContent() throws Exception {
        assertThat(level(list(user("lead"), "?owner=all&tab=ALL"), "T-001")).isEqualTo("UNCHECKED");
        audit(1, 0);
        assertThat(level(list(user("lead"), "?owner=all&tab=ALL"), "T-001")).as("the variation has no result").isEqualTo("UNCHECKED");
        audit(2, 0);
        assertThat(level(list(user("lead"), "?owner=all&tab=ALL"), "T-001")).isEqualTo("OK");
        jdbc.update("UPDATE workspace_listing SET status = 'IN_REVIEW', version = version + 1 WHERE id = ?", listingId(1));
        assertThat(level(list(user("lead"), "?owner=all&tab=ALL"), "T-001")).as("a status change is not a content change").isEqualTo("OK");
        jdbc.update("UPDATE workspace_listing SET content_hash = repeat('c', 64) WHERE id = ?", listingId(2));
        assertThat(level(list(user("lead"), "?owner=all&tab=ALL"), "T-001")).isEqualTo("UNCHECKED");
    }

    @Test
    void brandAndStoreNarrowTheListTogetherAndTheSubtotalsAreOfTheSameListings() throws Exception {
        jdbc.update("UPDATE workspace_account SET brand = 'Other Brand' WHERE id = ?", SHOP_TWO);
        jdbc.update("UPDATE workspace_listing SET store_account_name = 'Store North' WHERE id IN (?, ?)", listingId(3), listingId(4));
        JsonNode view = list(user("lead"), "?owner=all&tab=ALL&brand=Other Brand");
        assertThat(skus(view)).containsExactlyInAnyOrder("T-004", "T-005");
        assertThat(count(view, "ALL")).isEqualTo(2);
        assertThat(skus(list(user("lead"), "?owner=all&tab=ALL&store=Store North"))).containsExactlyInAnyOrder("T-003", "T-004");
        assertThat(skus(list(user("lead"), "?owner=all&tab=ALL&store=Store North&brand=Other Brand"))).containsExactly("T-004");
        assertThat(view.path("filters").path("stores").size()).isEqualTo(2);
        audit(4, 0);
        JsonNode grouped = list(user("lead"), "?owner=all&tab=ALL&group=brand");
        assertThat(grouped.path("groups").size()).isEqualTo(2);
        JsonNode other = grouped.path("groups").get(0);
        assertThat(other.path("label").asText()).isEqualTo("Other Brand");
        assertThat(other.path("listings").asInt()).isEqualTo(2);
        assertThat(other.path("unchecked").asInt()).isEqualTo(1);
        assertThat(grouped.path("groups").get(1).path("listings").asInt()).isEqualTo(4);
        assertThat(list(user("lead"), "?owner=all&tab=ALL").path("groups").size()).isZero();
    }

    @Test
    void checkingAgainQueuesTheListingsOfTheSetsThePersonMayChange() throws Exception {
        var session = new MockHttpSession();
        String token = body(mvc.perform(get("/app-api/nav").session(session).with(signedIn(user("seller")))).andReturn()).path("csrfToken").asText();
        jdbc.update("DELETE FROM workspace_audit_run WHERE client_id = ?", CLIENT);
        MvcResult done = mvc.perform(post("/app-api/listings/recheck").session(session).with(signedIn(user("seller"))).header("X-XSRF-TOKEN", token)
                .contentType("application/json").content("{\"ids\":[\"" + listingId(1) + "\",\"" + listingId(8) + "\"]}")).andExpect(status().isOk()).andReturn();
        JsonNode result = body(done).path("data");
        assertThat(result.path("done").asInt()).isEqualTo(1);
        assertThat(result.path("rows").asInt()).isEqualTo(2);
        assertThat(result.path("lines").size()).as("the set of another project").isEqualTo(1);
    }

    @Test
    void theQuickSearchOfTheFrameFindsOnlyWhatThePersonMaySee() throws Exception {
        assertThat(found(user("seller"), "?q=T-00")).contains("T-001").doesNotContain("T-008");
        assertThat(found(user("seller"), "?q=Mug")).as("by title").contains("T-001", "T-003");
        assertThat(found(user("seller"), "?q=T")).as("one letter searches nothing").isEmpty();
        assertThat(found(user("seller"), "?q=%25%25")).as("a percent sign is a letter, not a wildcard").isEmpty();
        assertThat(found(user("outsider"), "?q=T-00")).isEmpty();
        RequestContextHolder.resetRequestAttributes();
        mvc.perform(get("/app-api/search?q=T-00&project=" + BETA).with(signedIn(user("seller")))).andExpect(status().isNotFound());
    }

    @Test
    void aSellerStartsWithTheirOwnWorkAndALeadWithTheWholeProject() throws Exception {
        assertThat(skus(list(user("seller"), "?tab=ALL"))).containsExactlyInAnyOrder("T-001", "T-003", "T-006");
        assertThat(list(user("seller"), "?tab=ALL").path("filters").path("owner").asText()).isEqualTo("me");
        JsonNode lead = list(user("lead"), "?tab=ALL");
        assertThat(lead.path("filters").path("owner").asText()).isEqualTo("all");
        assertThat(skus(lead)).hasSize(6);
    }

    @Test
    void filtersNarrowOnTheServerAndTheLastOnesAreKeptForNextTime() throws Exception {
        assertThat(skus(list(user("lead"), "?tab=ALL&owner=all&q=mug"))).containsExactlyInAnyOrder("T-001", "T-003");
        // a variant's SKU finds its family
        assertThat(skus(list(user("lead"), "?tab=ALL&owner=all&q=T-002"))).containsExactly("T-001");
        assertThat(skus(list(user("lead"), "?tab=ALL&owner=all&account=" + SHOP_TWO))).containsExactlyInAnyOrder("T-004", "T-005");
        // the filters of the last request are kept as a whole: the account of the line above is cleared by naming it empty
        assertThat(skus(list(user("lead"), "?tab=ALL&owner=none&account="))).containsExactlyInAnyOrder("T-004", "T-005", "T-007");
        // no filter in the request: the last ones of this person
        JsonNode again = list(user("lead"), "?tab=ALL");
        assertThat(again.path("filters").path("owner").asText()).isEqualTo("none");
        assertThat(skus(again)).containsExactlyInAnyOrder("T-004", "T-005", "T-007");
        // an account of another project is no filter at all
        assertThat(skus(list(user("lead"), "?tab=ALL&owner=all&account=" + OTHER_SHOP))).hasSize(6);
        // another person does not inherit them
        assertThat(list(user("seller"), "?tab=ALL").path("filters").path("owner").asText()).isEqualTo("me");
    }

    @Test
    void aPersonWithoutAProjectIsShownNothingOfOthers() throws Exception {
        RequestContextHolder.resetRequestAttributes();
        MvcResult result = mvc.perform(get("/app-api/listings?tab=ALL&owner=all").with(signedIn(user("outsider")))).andReturn();
        if (result.getResponse().getStatus() == 200) {
            assertThat(skus(body(result).path("data"))).isEmpty();
        } else {
            assertThat(result.getResponse().getStatus()).isIn(403, 404);
        }
        mvc.perform(get("/app-api/listings")).andExpect(status().isUnauthorized());
    }

    @Test
    void theSheetIsTheFilteredRowsAsTextAndNoCellIsAFormula() throws Exception {
        RequestContextHolder.resetRequestAttributes();
        MvcResult tsv = mvc.perform(get("/app-api/listings/export?format=tsv&tab=ALL&owner=all&account=" + SHOP_TWO).with(signedIn(user("lead"))))
                .andExpect(status().isOk()).andReturn();
        assertThat(tsv.getResponse().getContentType()).startsWith("text/tab-separated-values");
        List<String> lines = tsv.getResponse().getContentAsString(StandardCharsets.UTF_8).lines().toList();
        assertThat(lines).hasSize(3);
        assertThat(lines.get(0).split("\t")).hasSize(5);
        assertThat(lines.stream().skip(1).map(line -> line.split("\t")[0])).containsExactlyInAnyOrder("T-004", "T-005");
        String formula = lines.stream().filter(line -> line.startsWith("T-004")).findFirst().orElseThrow().split("\t")[1];
        assertThat(formula).startsWith("'=");
        MvcResult csv = mvc.perform(get("/app-api/listings/export?format=csv&tab=ALL&owner=all").with(signedIn(user("lead")))).andExpect(status().isOk()).andReturn();
        assertThat(csv.getResponse().getHeader("Content-Disposition")).contains("attachment").contains("listings.csv");
        assertThat(csv.getResponse().getContentAsString(StandardCharsets.UTF_8)).startsWith("﻿");
        mvc.perform(get("/app-api/listings/export?format=xml").with(signedIn(user("lead")))).andExpect(status().isBadRequest());
        // the sheet of a seller holds their own sets only
        MvcResult mine = mvc.perform(get("/app-api/listings/export?tab=ALL").with(signedIn(user("seller")))).andReturn();
        assertThat(mine.getResponse().getContentAsString(StandardCharsets.UTF_8)).contains("T-001").doesNotContain("T-004").doesNotContain("T-008");
    }

    @Test
    void bulkActionsNeedTheTokenAndAssigningIsALeadsAction() throws Exception {
        var session = new MockHttpSession();
        String token = body(mvc.perform(get("/app-api/nav").session(session).with(signedIn(user("seller")))).andReturn()).path("csrfToken").asText();
        String ids = "{\"ids\":[\"" + listingId(1) + "\",\"" + listingId(3) + "\"],\"owner\":\"" + account("seller") + "\"}";
        mvc.perform(post("/app-api/listings/assign").session(session).with(signedIn(user("seller"))).contentType("application/json").content(ids))
                .andExpect(status().isForbidden());
        // a seller cannot give sets away
        MvcResult refused = mvc.perform(post("/app-api/listings/assign").session(session).with(signedIn(user("seller"))).header("X-XSRF-TOKEN", token)
                .contentType("application/json").content(ids)).andReturn();
        if (refused.getResponse().getStatus() == 200) {
            assertThat(body(refused).path("data").path("done").asInt()).isZero();
            assertThat(body(refused).path("data").path("lines")).isNotEmpty();
        } else {
            assertThat(refused.getResponse().getStatus()).isIn(403, 404);
        }
        // a lead can
        UUID reviewer = account("seller");
        var leadSession = new MockHttpSession();
        String leadToken = body(mvc.perform(get("/app-api/nav").session(leadSession).with(signedIn(user("lead")))).andReturn()).path("csrfToken").asText();
        MvcResult done = mvc.perform(post("/app-api/listings/assign").session(leadSession).with(signedIn(user("lead"))).header("X-XSRF-TOKEN", leadToken)
                .contentType("application/json").content("{\"ids\":[\"" + listingId(4) + "\"],\"owner\":\"" + reviewer + "\"}")).andReturn();
        assertThat(done.getResponse().getStatus()).as(done.getResponse().getContentAsString()).isEqualTo(200);
        assertThat(body(done).path("data").path("done").asInt()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT owner_account_id FROM workspace_listing WHERE id = ?", UUID.class, listingId(4))).isEqualTo(reviewer);
        // between 1 and 200 sets, and the sets of another project are unknown to a lead
        mvc.perform(post("/app-api/listings/send").session(leadSession).with(signedIn(user("lead"))).header("X-XSRF-TOKEN", leadToken)
                .contentType("application/json").content("{\"ids\":[]}")).andExpect(status().isBadRequest());
        MvcResult other = mvc.perform(post("/app-api/listings/assign").session(leadSession).with(signedIn(user("lead"))).header("X-XSRF-TOKEN", leadToken)
                .contentType("application/json").content("{\"ids\":[\"" + listingId(8) + "\"],\"owner\":null}")).andReturn();
        assertThat(jdbc.queryForObject("SELECT owner_account_id FROM workspace_listing WHERE id = ?", UUID.class, listingId(8))).isNull();
        assertThat(other.getResponse().getStatus()).isIn(200, 403, 404);
        if (other.getResponse().getStatus() == 200) {
            assertThat(body(other).path("data").path("done").asInt()).isZero();
        }
    }

    @Test
    void sendingForReviewAnswersEverySetEitherSentOrWithWhatHoldsItBack() throws Exception {
        var session = new MockHttpSession();
        String token = body(mvc.perform(get("/app-api/nav").session(session).with(signedIn(user("seller")))).andReturn()).path("csrfToken").asText();
        MvcResult sent = mvc.perform(post("/app-api/listings/send").session(session).with(signedIn(user("seller"))).header("X-XSRF-TOKEN", token)
                .contentType("application/json").content("{\"ids\":[\"" + listingId(1) + "\",\"" + listingId(3) + "\"]}")).andReturn();
        assertThat(sent.getResponse().getStatus()).as(sent.getResponse().getContentAsString()).isEqualTo(200);
        JsonNode data = body(sent).path("data");
        assertThat(data.path("done").asInt() + data.path("lines").size()).isEqualTo(2);
    }

    @Test
    void aPageOf200RowsCostsAtMost15StatementsAndStaysUnder150Kb() throws Exception {
        jdbc.update("INSERT INTO workspace_listing (client_id, account_id, template_id, sku, parent_sku, role, title, data, fields, content_hash, status, source) "
                + "SELECT ?, ?, t.id, 'BULK-' || lpad(g::text, 5, '0'), NULL, 'PARENT', 'Synthetic bulk listing ' || g, '{}'::jsonb, '{}'::jsonb, "
                + "encode(sha256(convert_to('bulk-' || g, 'UTF8')), 'hex'), 'DRAFT', 'IMPORT' FROM generate_series(1, 260) g, workspace_template t WHERE t.account_id = ?",
                CLIENT, SHOP_ONE, SHOP_ONE);
        RequestContextHolder.resetRequestAttributes();
        var measured = QueryCounter.count(() -> mvc.perform(get("/app-api/listings?tab=ALL&owner=all&size=200").with(signedIn(user("lead"))))
                .andExpect(status().isOk()).andReturn());
        assertThat(measured.count()).as(measured.describe()).isBetween(1, 15);
        MvcResult result = measured.result();
        assertThat(result.getResponse().getContentAsByteArray().length).isLessThan(150 * 1024);
        JsonNode view = body(result).path("data");
        assertThat(view.path("rows")).hasSize(200);
        assertThat(view.path("page").path("totalItems").asInt()).isGreaterThan(260);
        assertThat(view.path("page").path("totalPages").asInt()).isEqualTo(2);
    }

    // ------------------------------------------------------------------ why a listing needs work, and what comes next (ADR-125)

    private void finding(int n, String pack, String rule, String level, String source, String field, String mark) {
        jdbc.update("INSERT INTO workspace_listing_finding (client_id, listing_id, position, pack, rule_id, level, source, field, mark, catalog_version, message, first_seen_at) "
                + "SELECT ?, ?, count(*), ?, ?, ?, ?, ?, ?, ?, 'invented', now() FROM workspace_listing_finding WHERE listing_id = ?", CLIENT, listingId(n), pack, rule,
                level, source, field, mark, "CATALOG".equals(source) ? CATALOG : null, listingId(n));
    }

    private void mark(int n, String level, String mark) {
        finding(n, "trademark-risk", "catalog_exact", level, "CATALOG", "title", mark);
    }

    /** The mark ZORBLAX in three sets (to fix in two of them), a missing column in a set that waits for the export, a long title, and a set a reviewer sent back. */
    private void causes() {
        jdbc.update("INSERT INTO trademark_catalog_version (version, label, source_name, source_reference, source_license, source_date, file_sha256, format_version, filters_json, "
                + "pack_id, normalization_version, normalization_hash, records_read, records_filtered, records_merged, records_loaded) VALUES (?, 'list', 'synthetic', 'ref', "
                + "'test', DATE '2026-12-01', repeat('a', 64), 'jsonl-1', '{}', 'trademark-risk', 'normalization-1', repeat('b', 64), 1, 0, 0, 1)", CATALOG);
        for (int n = 1; n <= 7; n++) {
            audit(n, 0);
        }
        mark(1, "high", "Zorblax");
        mark(2, "high", "Zorblax");
        mark(3, "high", "Zorblax");
        mark(4, "medium", "Zorblax");
        finding(3, "listing-rules", "title_length", "warning", "RULE", "title", null);
        finding(6, "template-requirements", "template_required_missing", "error", "RULE", "col:color", null);
        jdbc.update("UPDATE workspace_listing SET status = 'CHANGES_REQUESTED' WHERE id = ?", listingId(5));
    }

    private static List<String> titles(JsonNode view) {
        List<String> titles = new ArrayList<>();
        view.path("causes").forEach(cause -> titles.add(cause.path("title").asText()));
        return titles;
    }

    private static JsonNode row(JsonNode view, String sku) {
        for (JsonNode row : view.path("rows")) {
            if (row.path("sku").asText().equals(sku)) {
                return row;
            }
        }
        throw new AssertionError("no row " + sku);
    }

    private String next(JsonNode view, String sku) {
        return row(view, sku).path("action").path("code").asText() + " " + row(view, sku).path("action").path("label").asText();
    }

    @Test
    void theNextStepOfARowDealsWithTheCauseItNames() throws Exception {
        causes();
        jdbc.update("DELETE FROM workspace_listing_finding WHERE listing_id = ?", listingId(3));
        JsonNode view = list(user("lead"), "?owner=all&tab=ALL");
        assertThat(row(view, "T-001").path("issue").path("label").asText()).isEqualTo("Fix now: trademark Zorblax");
        assertThat(next(view, "T-001")).isEqualTo("FIX See what to fix");
        assertThat(row(view, "T-006").path("issue").path("code").asText()).as("it cannot be exported").isEqualTo("BLOCKED");
        assertThat(next(view, "T-006")).as("and the missing column is what holds it back").isEqualTo("FILL Fill the missing column");
        assertThat(next(view, "T-004")).isEqualTo("LOOK Take a look");
        assertThat(next(view, "T-005")).isEqualTo("FEEDBACK See feedback");
        assertThat(next(view, "T-007")).as("live, and nothing found").isEqualTo("OPEN Open");
        assertThat(next(view, "T-003")).as("a checked draft with nothing left").isEqualTo("SEND Send for review");
        assertThat(row(view, "T-003").path("action").path("href").asText()).isEqualTo("/app/listings/" + listingId(3));

        jdbc.update("INSERT INTO workspace_project_setting (client_id, project_id, setting_key, value_type, setting_value) VALUES (?, ?, 'review.required', 'BOOLEAN', 'false')",
                CLIENT, ALPHA);
        assertThat(next(list(user("lead"), "?owner=all&tab=ALL"), "T-003")).as("nobody reviews this project").isEqualTo("READY Mark ready to export");
        assertThat(next(list(user("reviewer"), "?owner=all&tab=ALL"), "T-003")).as("a reviewer changes no listing").isEqualTo("OPEN Open");
        jdbc.update("UPDATE workspace_listing SET content_hash = repeat('c', 64) WHERE id = ?", listingId(3));
        assertThat(next(list(user("lead"), "?owner=all&tab=ALL"), "T-003")).as("its text was not checked").isEqualTo("OPEN Open");
    }

    @Test
    void theListByCauseHasOneRowForEachCauseTheWorstFirstAndLeadsToTheBulkFix() throws Exception {
        causes();
        JsonNode view = list(user("lead"), "?owner=all&tab=ALL&view=cause");
        assertThat(view.path("view").asText()).isEqualTo("cause");
        assertThat(view.path("views")).extracting(option -> option.path("label").asText()).containsExactly("By listing", "By cause");
        assertThat(view.path("rows")).isEmpty();
        assertThat(titles(view)).containsExactly("“Zorblax”", "Required template column is empty (Amazon)", "Open comments of the reviewer", "Title length (Amazon)");
        JsonNode mark = view.path("causes").get(0);
        assertThat(mark.path("level").path("label").asText()).isEqualTo("Fix now");
        assertThat(mark.path("listings").asInt()).as("a parent and its variation are one listing").isEqualTo(3);
        assertThat(mark.path("count").asText()).isEqualTo("4 rows");
        assertThat(mark.path("source").asText()).contains("data of").contains("2026");
        assertThat(mark.path("project").asText()).as("the lead has one project").isEmpty();
        assertThat(mark.path("covers").isNull()).isTrue();
        assertThat(view.path("page").path("totalItems").asInt()).isEqualTo(4);
        assertThat(count(view, "ALL")).as("the tabs still count listings").isEqualTo(6);

        // the bulk fix opens on the same rows
        String fix = mark.path("action").path("href").asText();
        assertThat(mark.path("action").path("code").asText()).isEqualTo("BULK");
        assertThat(fix).startsWith("/app/listings/bulk-fix?project=" + ALPHA + "&kind=MARK&key=C%3Azorblax&scope=all");
        RequestContextHolder.resetRequestAttributes();
        JsonNode form = body(mvc.perform(get(java.net.URI.create(fix.replace("/app/listings/bulk-fix", "/app-api/bulk-fix"))).with(signedIn(user("lead")))).andExpect(status().isOk())
                .andReturn()).path("data");
        assertThat(form.path("count").asInt()).isEqualTo(4);

        // what a reviewer wrote leads to the listings it was written on
        String listings = view.path("causes").get(2).path("action").path("href").asText();
        assertThat(listings).startsWith("/app/listings?issue=FEEDBACK");
        assertThat(skus(list(user("lead"), listings.substring("/app/listings".length())))).containsExactly("T-005");
    }

    @Test
    void theTabAndTheFiltersNarrowTheCausesAndTheRowSaysWhenTheFixCoversMore() throws Exception {
        causes();
        JsonNode attention = list(user("lead"), "?owner=all&tab=ATTENTION&view=cause");
        assertThat(titles(attention)).as("what is only worth a look needs no attention").containsExactly("“Zorblax”", "Required template column is empty (Amazon)",
                "Open comments of the reviewer");
        assertThat(attention.path("causes").get(0).path("listings").asInt()).isEqualTo(2);
        assertThat(attention.path("causes").get(0).path("covers").asText()).contains("3");

        JsonNode shop = list(user("lead"), "?owner=all&tab=ALL&view=cause&account=" + SHOP_TWO);
        assertThat(titles(shop)).containsExactly("Open comments of the reviewer", "“Zorblax”");
        JsonNode there = shop.path("causes").get(1);
        assertThat(there.path("level").path("code").asText()).as("only worth a look in this shop").isEqualTo("WATCH");
        assertThat(there.path("action").path("href").asText()).endsWith("&account=" + SHOP_TWO);
        assertThat(there.path("covers").isNull()).as("the fix is of the account too").isTrue();
        list(user("lead"), "?owner=all&tab=ALL&account=");

        assertThat(titles(list(user("lead"), "?owner=all&tab=ALL&view=cause&issue=TRADEMARK"))).containsExactly("“Zorblax”");
        assertThat(titles(list(user("lead"), "?owner=all&tab=ALL&view=cause&issue=BLOCKED"))).as("what holds a set back").containsExactly("Required template column is empty (Amazon)");
        assertThat(titles(list(user("lead"), "?owner=all&tab=ALL&view=cause&issue=all&q=T-006"))).containsExactly("Required template column is empty (Amazon)");
        JsonNode second = list(user("lead"), "?owner=all&tab=ALL&view=cause&size=3&page=2");
        assertThat(titles(second)).containsExactly("Title length (Amazon)");
        assertThat(second.path("page").path("totalPages").asInt()).isEqualTo(2);
        JsonNode none = list(user("lead"), "?owner=all&tab=LIVE&view=cause");
        assertThat(none.path("causes")).isEmpty();
        assertThat(none.path("empty").path("code").asText()).isEqualTo("TAB");
    }

    @Test
    void theListIsByListingUntilThePersonAsksAndEachSeesTheCausesOfWhatIsTheirs() throws Exception {
        causes();
        JsonNode mine = list(user("seller"), "?tab=ALL&view=cause");
        JsonNode mark = mine.path("causes").get(0);
        assertThat(mark.path("listings").asInt()).as("the third set is nobody's").isEqualTo(2);
        assertThat(mark.path("action").path("code").asText()).isEqualTo("BULK");
        assertThat(mark.path("action").path("href").asText()).endsWith("&scope=mine");
        assertThat(mark.path("covers").isNull()).isTrue();
        assertThat(list(user("seller"), "?tab=ALL").path("view").asText()).as("the way to look is of the address, not kept").isEqualTo("listing");
        assertThat(list(user("seller"), "?tab=ALL").path("causes")).isEmpty();

        // a seller reads the whole project and fixes their own
        JsonNode all = list(user("seller"), "?tab=ALL&view=cause&owner=all").path("causes").get(0);
        assertThat(all.path("listings").asInt()).isEqualTo(3);
        assertThat(all.path("action").path("code").asText()).isEqualTo("IMPACT");
        String impact = all.path("action").path("href").asText();
        assertThat(impact).startsWith("/app/listings/bulk-fix/impact?");
        RequestContextHolder.resetRequestAttributes();
        mvc.perform(get(java.net.URI.create(impact.replace("/app/listings/bulk-fix", "/app-api/bulk-fix"))).with(signedIn(user("seller")))).andExpect(status().isOk());

        assertThat(titles(list(user("reviewer"), "?owner=all&tab=ALL&view=cause"))).as("a reviewer sees the comments").containsExactly("Open comments of the reviewer");
        // an owner sees every project, and the row says which one it is of
        listing(9, OTHER_SHOP, "T-009", null, "PARENT", "Another team", "DRAFT", null);
        audit(9, 0);
        mark(9, "high", "Zorblax");
        JsonNode owner = list(user("owner"), "?project=all&owner=all&tab=ALL&view=cause");
        assertThat(owner.path("causes").findValuesAsText("project")).contains("Alpha", "Beta");
        assertThat(titles(owner).stream().filter("“Zorblax”"::equals)).as("a fix is of one project").hasSize(2);
        assertThat(titles(list(user("lead"), "?owner=all&tab=ALL&view=cause&q=T-009"))).as("another team's").isEmpty();
    }

    @Test
    void aPageOf200CausesCostsAtMost15StatementsAndStaysUnder150Kb() throws Exception {
        jdbc.update("INSERT INTO workspace_listing (client_id, account_id, template_id, sku, parent_sku, role, title, data, fields, content_hash, status, source) "
                + "SELECT ?, ?, t.id, 'BULK-' || lpad(g::text, 5, '0'), NULL, 'PARENT', 'Synthetic bulk listing ' || g, '{}'::jsonb, '{}'::jsonb, "
                + "encode(sha256(convert_to('bulk-' || g, 'UTF8')), 'hex'), 'DRAFT', 'IMPORT' FROM generate_series(1, 260) g, workspace_template t WHERE t.account_id = ?",
                CLIENT, SHOP_ONE, SHOP_ONE);
        jdbc.update("INSERT INTO workspace_listing_audit (listing_id, client_id, account_id, state, input_hash, analysis_version, trademark_ran, listing_version, trademark_reason, "
                + "content_hash) SELECT id, client_id, account_id, 'NEW_RISK', repeat('0', 64), repeat('0', 64), TRUE, version, 'RAN', content_hash FROM workspace_listing "
                + "WHERE client_id = ? AND sku LIKE 'BULK-%'", CLIENT);
        jdbc.update("INSERT INTO workspace_listing_finding (client_id, listing_id, position, pack, rule_id, level, source, field, mark, catalog_version, message) SELECT client_id, id, 0, "
                + "'trademark-risk', 'catalog_exact', 'high', 'CATALOG', 'title', 'Invented mark of ' || sku, 'gone-' || right(sku, 1), 'invented' FROM workspace_listing "
                + "WHERE client_id = ? AND sku LIKE 'BULK-%'", CLIENT);
        // a lead has one project; an owner reads every project of the client at once
        for (String[] who : new String[][] {{"lead", ""}, {"owner", "&project=all"}}) {
            RequestContextHolder.resetRequestAttributes();
            var measured = QueryCounter.count(() -> mvc.perform(get("/app-api/listings?tab=ALL&owner=all&size=200&view=cause" + who[1]).with(signedIn(user(who[0]))))
                    .andExpect(status().isOk()).andReturn());
            int bytes = measured.result().getResponse().getContentAsByteArray().length;
            System.out.println("query budget, the list by cause, " + who[0] + ": " + measured.count() + " statements, " + bytes + " bytes");
            assertThat(measured.count()).as(who[0] + " " + measured.describe()).isBetween(1, 15);
            assertThat(bytes).as(who[0]).isLessThan(150 * 1024);
            JsonNode view = body(measured.result()).path("data");
            assertThat(view.path("causes")).as(who[0]).hasSize(200);
            assertThat(view.path("page").path("totalItems").asInt()).as(who[0]).isEqualTo(260);
        }
    }

    @Test
    void theMenuFollowsTheRoleAndTheLogoGoesToTheLandingPage() throws Exception {
        // ADR-143: the trademark screen is off here, so only the owner keeps its link, to read why
        assertThat(menu("seller")).startsWith("LISTINGS").doesNotContain("TRADEMARK");
        assertThat(menu("lead")).startsWith("PROJECT_STATUS", "REVIEW", "LISTINGS").doesNotContain("TRADEMARK");
        assertThat(menu("reviewer")).containsExactly("REVIEW", "LISTINGS");
        assertThat(menu("owner")).startsWith("PROJECT_STATUS", "TRADEMARK");
        assertThat(nav("seller").path("nav").path("home").asText()).startsWith("/app/listings");
    }

    @Test
    void theUserButtonUsesTheNameOfTheAccountAndTheTrademarkEntryIsAScreenOfTheApp() throws Exception {
        jdbc.update("UPDATE account SET display_name = ? WHERE id = ?", "Minh Anh", account("seller"));
        try {
            JsonNode frame = nav("seller");
            assertThat(frame.path("nav").path("displayName").asText()).isEqualTo("Minh Anh");
            for (JsonNode group : frame.path("nav").path("groups")) {
                if (group.path("item").path("code").asText().equals("TRADEMARK")) {
                    assertThat(group.path("tabs").get(0).path("href").asText()).startsWith("/app/trademark");
                }
            }
        } finally {
            jdbc.update("UPDATE account SET display_name = NULL WHERE id = ?", account("seller"));
        }
    }

    @Test
    void theAnswerIsTheSampleTheContractKeeps() throws Exception {
        RequestContextHolder.resetRequestAttributes();
        MvcResult result = mvc.perform(get("/app-api/listings?tab=ALL").with(signedIn(user("seller")))
                .cookie(new jakarta.servlet.http.Cookie(com.thanhdatpb.listingguard.api.console.ConsoleLocaleResolver.COOKIE, "vi"))).andExpect(status().isOk()).andReturn();
        assertThat(result.getResponse().getHeader("Cache-Control")).contains("no-store");
        JsonNode answer = body(result);
        ((ObjectNode) answer.get("meta")).put("requestId", "<masked>").put("generatedAt", "<masked>");
        if (Boolean.getBoolean("app-api.update")) {
            Files.createDirectories(SAMPLE.getParent());
            Files.writeString(SAMPLE, json.writerWithDefaultPrettyPrinter().writeValueAsString(answer).replace("\r\n", "\n") + "\n", StandardCharsets.UTF_8);
            return;
        }
        assertThat(SAMPLE).as("the sample answer").exists();
        assertThat(answer).isEqualTo(json.readTree(Files.readString(SAMPLE, StandardCharsets.UTF_8)));
    }

    private JsonNode nav(String who) throws Exception {
        RequestContextHolder.resetRequestAttributes();
        return body(mvc.perform(get("/app-api/nav").with(signedIn(user(who)))).andExpect(status().isOk()).andReturn());
    }

    private List<String> menu(String who) throws Exception {
        List<String> codes = new ArrayList<>();
        nav(who).path("nav").path("groups").forEach(group -> codes.add(group.path("item").path("code").asText()));
        return codes;
    }
}
