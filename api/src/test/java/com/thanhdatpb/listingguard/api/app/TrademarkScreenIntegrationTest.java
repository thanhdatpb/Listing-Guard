package com.thanhdatpb.listingguard.api.app;

import static com.thanhdatpb.listingguard.api.console.ConsoleTestSupport.signedIn;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.thanhdatpb.listingguard.api.console.ConsoleLocaleResolver;
import com.thanhdatpb.listingguard.api.perf.CountingDataSourceConfig;
import com.thanhdatpb.listingguard.api.perf.QueryCounter;
import jakarta.servlet.http.Cookie;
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
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.context.request.RequestContextHolder;

/**
 * The Trademark screen (ADR-086) on one client with a lead and a seller in one project: the alerts of ADR-077 by mark, the live listing first, what a seller
 * and a lead are shown, "Báo nhầm", the menu of the new shell and its cost. Every name is invented.
 */
@Import({com.thanhdatpb.listingguard.api.TestcontainersConfig.class, CountingDataSourceConfig.class})
@TestPropertySource(properties = {
        "listing-guard.app.web.enabled=true",
        "listing-guard.workspace.listing-review.enabled=true",
        "listing-guard.workspace.alerts.mode=project",
        "listing-guard.phrase-screening.enabled=true",
        "listing-guard.app.trademark.enabled=true",
        "listing-guard.app.quick-check.enabled=true"
})
class TrademarkScreenIntegrationTest extends AppApiTestBase {

    private static final UUID SHOP = UUID.fromString("00000000-0000-4000-8000-0000000a0101");
    private static final Path SAMPLE = Path.of("src/test/resources/app-api/trademark/seller-vi.json");
    private static final String CATALOG_LABEL = "trademark-screen-test";

    private static UUID listingId(int n) {
        return UUID.fromString("00000000-0000-4000-8000-0000000d" + String.format("%04d", n));
    }

    private static UUID alertId(int n) {
        return UUID.fromString("00000000-0000-4000-8000-0000000e" + String.format("%04d", n));
    }

    @BeforeEach
    void alerts() {
        cleanUp();
        jdbc.update("INSERT INTO workspace_account (id, client_id, marketplace, name, brand, project_id) VALUES (?, ?, 'AMAZON', 'Test Shop', 'Synthetic Brand', ?)", SHOP,
                CLIENT, ALPHA);
        jdbc.update("INSERT INTO workspace_template (client_id, account_id, kind, version, source_format, field_row, first_data_row, header_rows, columns, header_hash) "
                + "VALUES (?, ?, 'AMAZON_BULK', 1, 'BUILTIN', 1, 2, '[]'::jsonb, '[]'::jsonb, repeat('0', 64))", CLIENT, SHOP);
        UUID seller = account("seller");
        listing(1, "T-001", "Live mug", "LIVE", seller);
        listing(2, "T-002", "Draft mug", "DRAFT", seller);
        listing(3, "T-003", "Draft mug of nobody", "DRAFT", null);
        alert(1, 1, "CATALOG", "Demomark", "high", "FIX_NOW", "title");
        alert(2, 2, "CATALOG", "Demomark", "high", "FIX_NOW", "bullet_1");
        alert(3, 3, "CATALOG", "Demomark", "high", "FIX_NOW", "description");
        // an error outranks a high one, and still stands below a group that has a live listing
        alert(4, 2, "CATALOG", "Othermark", "error", "FIX_NOW", "title");
        alert(5, 3, "WATCHLIST", "Watchword", "medium", "WATCH", "keywords");
        RequestContextHolder.resetRequestAttributes();
    }

    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM workspace_alert WHERE client_id = ?", CLIENT);
        jdbc.update("DELETE FROM workspace_listing WHERE client_id = ?", CLIENT);
        jdbc.update("DELETE FROM workspace_template WHERE client_id = ?", CLIENT);
        jdbc.update("DELETE FROM workspace_account WHERE client_id = ?", CLIENT);
        // the sample answer is one with no catalog
        jdbc.update("DELETE FROM trademark_entry WHERE catalog_version_id IN (SELECT id FROM trademark_catalog_version WHERE label = ?)", CATALOG_LABEL);
        jdbc.update("DELETE FROM trademark_catalog_version WHERE label = ?", CATALOG_LABEL);
    }

    private void listing(int n, String sku, String title, String status, UUID owner) {
        jdbc.update("INSERT INTO workspace_listing (id, client_id, account_id, template_id, sku, parent_sku, role, title, data, fields, content_hash, status, source, "
                + "owner_account_id, created_at, updated_at) SELECT ?, ?, ?, t.id, ?, NULL, 'PARENT', ?, '{}'::jsonb, '{}'::jsonb, encode(sha256(convert_to(?, 'UTF8')), 'hex'), ?, "
                + "'IMPORT', ?, TIMESTAMPTZ '2026-12-05 03:00:00+00', TIMESTAMPTZ '2026-12-05 03:00:00+00' FROM workspace_template t WHERE t.account_id = ?",
                listingId(n), CLIENT, SHOP, sku, title, sku, status, owner, SHOP);
    }

    private void alert(int n, int listing, String kind, String mark, String level, String urgency, String field) {
        jdbc.update("INSERT INTO workspace_alert (id, client_id, project_id, listing_id, subject_kind, subject, mark_norm, mark_label, phrase, phrase_norm, field, level, "
                + "urgency, mark_status_date, status, input_hash, opened_at, updated_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, DATE '2026-01-15', 'NEW', repeat('0', 64), "
                + "TIMESTAMPTZ '2026-12-05 03:00:00+00', TIMESTAMPTZ '2026-12-05 03:00:00+00')", alertId(n), CLIENT, ALPHA, listingId(listing), kind, mark.toLowerCase(),
                mark.toLowerCase(), mark, mark, mark.toLowerCase(), field, level, urgency);
    }

    private JsonNode view(String who, String query) throws Exception {
        RequestContextHolder.resetRequestAttributes();
        MvcResult result = mvc.perform(get("/app-api/trademark" + query).with(signedIn(user(who)))).andExpect(status().isOk()).andReturn();
        return body(result).path("data");
    }

    private static List<String> labels(JsonNode view) {
        List<String> labels = new ArrayList<>();
        view.path("marks").forEach(mark -> labels.add(mark.path("label").asText()));
        return labels;
    }

    private static List<String> skus(JsonNode mark) {
        List<String> skus = new ArrayList<>();
        mark.path("list").forEach(row -> skus.add(row.path("sku").asText()));
        return skus;
    }

    private String token(MockHttpSession session, String who) throws Exception {
        return body(mvc.perform(get("/app-api/nav").session(session).with(signedIn(user(who)))).andReturn()).path("csrfToken").asText();
    }

    @Test
    void aLeadSeesEveryRowGroupedByMarkAndTheMarkWithALiveListingComesFirst() throws Exception {
        JsonNode view = view("lead", "?tab=NOW");
        assertThat(labels(view)).containsExactly("Demomark", "Othermark");
        JsonNode demo = view.path("marks").get(0);
        assertThat(demo.path("live").asBoolean()).isTrue();
        assertThat(skus(demo)).containsExactly("T-001", "T-002", "T-003");
        assertThat(demo.path("list").get(0).path("live").asBoolean()).isTrue();
        assertThat(demo.path("list").get(0).path("status").path("code").asText()).isEqualTo("LIVE");
        assertThat(view.path("can").path("lead").asBoolean()).isTrue();
        assertThat(demo.path("list").get(0).has("ownerId")).isTrue();
        assertThat(view.path("tabs").get(0).path("count").asInt()).isEqualTo(2);
        assertThat(view.path("tabs").get(1).path("count").asInt()).isEqualTo(1);
    }

    @Test
    void aSellerSeesOnlyTheirOwnListingsAndNoOwnerColumn() throws Exception {
        JsonNode view = view("seller", "?tab=NOW");
        assertThat(skus(view.path("marks").get(0))).containsExactly("T-001", "T-002");
        assertThat(view.path("can").path("lead").asBoolean()).isFalse();
        view.path("marks").forEach(mark -> {
            assertThat(mark.path("assignees")).isEmpty();
            mark.path("list").forEach(row -> assertThat(row.has("owner")).isFalse());
        });
        assertThat(view.path("tabs").get(1).path("count").asInt()).isZero();
    }

    @Test
    void thePeopleWhoAreNeitherSellersNorLeadsAreRefused() throws Exception {
        for (String who : List.of("reviewer", "outsider")) {
            RequestContextHolder.resetRequestAttributes();
            mvc.perform(get("/app-api/trademark").with(signedIn(user(who)))).andExpect(status().isForbidden());
        }
    }

    @Test
    void reportingWrongKeepsTheAlertAndMovesItToTheReportedTab() throws Exception {
        var session = new MockHttpSession();
        String token = token(session, "seller");
        String ids = "{\"ids\":[\"" + alertId(2) + "\"],\"reason\":\"Từ chung\"}";
        mvc.perform(post("/app-api/trademark/report").session(session).with(signedIn(user("seller"))).contentType("application/json").content(ids))
                .andExpect(status().isForbidden());
        MvcResult done = mvc.perform(post("/app-api/trademark/report").session(session).with(signedIn(user("seller"))).header("X-XSRF-TOKEN", token)
                .contentType("application/json").content(ids)).andReturn();
        assertThat(done.getResponse().getStatus()).as(done.getResponse().getContentAsString()).isEqualTo(200);
        assertThat(body(done).path("data").path("asked").asInt()).isEqualTo(1);
        JsonNode reported = view("seller", "?tab=REPORTED");
        assertThat(labels(reported)).containsExactly("Demomark");
        assertThat(skus(reported.path("marks").get(0))).containsExactly("T-002");
        JsonNode now = view("seller", "?tab=NOW");
        boolean asked = false;
        for (JsonNode row : now.path("marks").get(0).path("list")) {
            asked |= row.path("asked").asBoolean();
        }
        assertThat(asked).as("the alert stays on its tab until a lead answers").isTrue();
        // an alert of somebody else's listing is not the seller's to report
        MvcResult other = mvc.perform(post("/app-api/trademark/report").session(session).with(signedIn(user("seller"))).header("X-XSRF-TOKEN", token)
                .contentType("application/json").content("{\"ids\":[\"" + alertId(3) + "\"],\"reason\":\"Từ chung\"}")).andReturn();
        assertThat(other.getResponse().getStatus()).isIn(200, 403, 404);
        if (other.getResponse().getStatus() == 200) {
            assertThat(body(other).path("data").path("asked").asInt()).isZero();
        }
    }

    @Test
    void aProjectWithOnlyDraftsLinksToTheDraftsTheReaderCanSee() throws Exception {
        jdbc.update("DELETE FROM workspace_alert WHERE client_id = ?", CLIENT);
        jdbc.update("UPDATE workspace_listing SET status = 'DRAFT' WHERE client_id = ?", CLIENT);
        JsonNode lead = view("lead", "?project=" + ALPHA).path("empty");
        assertThat(lead.path("code").asText()).isEqualTo("NO_LIVE");
        assertThat(lead.path("action").path("code").asText()).isEqualTo("/app/listings?tab=DRAFT&project=" + ALPHA);
        assertThat(lead.path("action").path("label").asText()).contains("3");
        assertThat(view("seller", "").path("empty").path("action").path("label").asText()).contains("2");
    }

    @Test
    void withoutACatalogTheScreenSaysThereIsNoDataAndOnlyAnAdminIsOfferedTheWayToSeeWhy() throws Exception {
        jdbc.update("DELETE FROM workspace_alert WHERE client_id = ?", CLIENT);
        JsonNode lead = view("lead", "");
        assertThat(lead.path("empty").path("code").asText()).isIn("NO_CATALOG", "TAB");
        if (lead.path("empty").path("code").asText().equals("NO_CATALOG")) {
            assertThat(lead.path("empty").path("action").isObject()).isFalse();
            assertThat(view("adminlead", "").path("empty").path("action").path("code").asText()).isEqualTo("/app/admin/trademark-data");
        }
        assertThat(lead.toString().toLowerCase()).doesNotContain("an toàn").doesNotContain("safe");
    }

    @Test
    void theMenuSaysKiemNhanhAndLeadsToTheNewScreens() throws Exception {
        RequestContextHolder.resetRequestAttributes();
        JsonNode frame = body(mvc.perform(get("/app-api/nav").with(signedIn(user("seller"))).cookie(new Cookie(ConsoleLocaleResolver.COOKIE, "vi"))).andReturn());
        String trademark = null;
        String check = null;
        String label = null;
        for (JsonNode group : frame.path("nav").path("groups")) {
            String code = group.path("item").path("code").asText();
            if (code.equals("TRADEMARK")) {
                trademark = group.path("tabs").get(0).path("href").asText();
            }
            if (code.equals("PHRASES")) {
                check = group.path("tabs").get(0).path("href").asText();
                label = group.path("item").path("label").asText();
            }
        }
        assertThat(trademark).startsWith("/app/trademark");
        assertThat(check).isEqualTo("/app/check/keywords");
        assertThat(label).isEqualTo("Kiểm từ khóa");
    }

    @Test
    void theOldNameOfTheKeywordCheckGoesToItsTabAndTheNewAddressesServeTheShell() throws Exception {
        RequestContextHolder.resetRequestAttributes();
        mvc.perform(get("/app/keywords").with(signedIn(user("seller")))).andExpect(status().is3xxRedirection()).andExpect(redirectedUrl("/app/check/keywords"));
        for (String page : List.of("/app/trademark", "/app/check", "/app/check/keywords")) {
            mvc.perform(get(page).with(signedIn(user("seller")))).andExpect(status().isOk());
        }
    }

    /** An alert of the recorder names the catalog version it was made from: the classes and the USPTO number of the mark come from that version. */
    @Test
    void aMarkOfTheCatalogShowsItsClassesAndItsUsptoNumberFromTheVersionTheAlertWasMadeFrom() throws Exception {
        String version = "trademark-screen-" + UUID.randomUUID();
        long catalog = jdbc.queryForObject("INSERT INTO trademark_catalog_version (version, label, source_name, source_reference, source_license, source_date, file_sha256, "
                + "format_version, filters_json, pack_id, normalization_version, normalization_hash, records_read, records_filtered, records_merged, records_loaded) "
                + "VALUES (?, ?, 'synthetic', 'ref', 'test', DATE '2020-01-01', repeat('a', 64), 'jsonl-1', '{}', 'trademark-risk', 'normalization-1', "
                + "repeat('b', 64), 0, 0, 0, 0) RETURNING id", Long.class, version, CATALOG_LABEL);
        // a merged entry keeps the ids of all its records, and not every one is of the USPTO
        jdbc.update("INSERT INTO trademark_entry (catalog_version_id, normalized, display, nice_classes, status, source_ids) VALUES (?, 'demomark', 'Demomark', "
                + "ARRAY[21, 25]::smallint[], 'REGISTERED', ARRAY['other:77', 'uspto:91234567', 'uspto:91234568'])", catalog);
        jdbc.update("UPDATE workspace_alert SET catalog_version = ? WHERE client_id = ? AND subject = 'demomark'", version, CLIENT);

        JsonNode page = view("lead", "?tab=NOW");
        assertThat(page.path("header").path("dataDate").asText()).doesNotContain("2020");
        JsonNode demo = page.path("marks").get(0);

        assertThat(demo.path("label").asText()).isEqualTo("Demomark");
        assertThat(demo.path("detail").asText()).contains("21, 25").contains("91234567");
        assertThat(demo.path("usptoUrl").asText()).contains("caseNumber=91234567&");

        // the check of a filing at the USPTO (ADR-113) is off here, as by default: the answer holds nothing of it, and asking finds nothing
        assertThat(demo.has("uspto")).isFalse();
        var session = new MockHttpSession();
        String token = token(session, "lead");
        mvc.perform(post("/app-api/trademark/uspto-check").session(session).with(signedIn(user("lead"))).header("X-XSRF-TOKEN", token)
                .contentType("application/json").content("{\"serial\":\"91234567\"}")).andExpect(status().isNotFound());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM workspace_tsdr_request WHERE serial_number = '91234567'", Integer.class)).isZero();
    }

    @Test
    void aPageOfManyMarksCostsAtMost15StatementsAndStaysUnder150Kb() throws Exception {
        jdbc.update("INSERT INTO workspace_listing (client_id, account_id, template_id, sku, parent_sku, role, title, data, fields, content_hash, status, source, owner_account_id) "
                + "SELECT ?, ?, t.id, 'BULK-' || lpad(g::text, 5, '0'), NULL, 'PARENT', 'Synthetic bulk listing ' || g, '{}'::jsonb, '{}'::jsonb, "
                + "encode(sha256(convert_to('bulk-' || g, 'UTF8')), 'hex'), CASE WHEN g % 7 = 0 THEN 'LIVE' ELSE 'DRAFT' END, 'IMPORT', ? "
                + "FROM generate_series(1, 400) g, workspace_template t WHERE t.account_id = ?", CLIENT, SHOP, account("seller"), SHOP);
        jdbc.update("INSERT INTO workspace_alert (id, client_id, project_id, listing_id, subject_kind, subject, mark_norm, mark_label, phrase, phrase_norm, field, level, urgency, "
                + "mark_status_date, status, input_hash, opened_at, updated_at) SELECT gen_random_uuid(), l.client_id, ?, l.id, 'CATALOG', 'bulkmark' || (row_number() OVER () % 60), "
                + "'bulkmark' || (row_number() OVER () % 60), 'Bulkmark' || (row_number() OVER () % 60), 'Bulkmark', 'bulkmark', 'title', 'high', 'FIX_NOW', DATE '2026-01-15', 'NEW', "
                + "repeat('0', 64), now(), now() FROM workspace_listing l WHERE l.sku LIKE 'BULK-%' AND l.client_id = ?", ALPHA, CLIENT);
        RequestContextHolder.resetRequestAttributes();
        var measured = QueryCounter.count(() -> mvc.perform(get("/app-api/trademark?tab=NOW").with(signedIn(user("lead")))).andExpect(status().isOk()).andReturn());
        assertThat(measured.count()).as(measured.describe()).isBetween(1, 15);
        MvcResult result = measured.result();
        assertThat(result.getResponse().getContentAsByteArray().length).isLessThan(150 * 1024);
        JsonNode data = body(result).path("data");
        assertThat(data.path("marks").size()).isLessThanOrEqualTo(20);
        data.path("marks").forEach(mark -> assertThat(mark.path("list").size()).isLessThanOrEqualTo(10));
    }

    @Test
    void theSheetIsTextWithNoCellThatCouldRunAsAFormula() throws Exception {
        jdbc.update("UPDATE workspace_listing SET sku = '=SUM(1)' WHERE id = ?", listingId(2));
        RequestContextHolder.resetRequestAttributes();
        MvcResult sheet = mvc.perform(get("/app-api/trademark/export?format=tsv&tab=NOW").with(signedIn(user("lead")))).andExpect(status().isOk()).andReturn();
        String text = sheet.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(text.lines().count()).isGreaterThan(3);
        assertThat(text).doesNotContain("\t=SUM").doesNotContain("\n=SUM");
        mvc.perform(get("/app-api/trademark/export?format=xml").with(signedIn(user("lead")))).andExpect(status().isBadRequest());
    }

    @Test
    void theAnswerIsTheSampleTheContractKeeps() throws Exception {
        RequestContextHolder.resetRequestAttributes();
        MvcResult result = mvc.perform(get("/app-api/trademark?tab=NOW").with(signedIn(user("seller"))).cookie(new Cookie(ConsoleLocaleResolver.COOKIE, "vi")))
                .andExpect(status().isOk()).andReturn();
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
}
