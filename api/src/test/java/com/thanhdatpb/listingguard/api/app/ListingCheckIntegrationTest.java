package com.thanhdatpb.listingguard.api.app;

import static com.thanhdatpb.listingguard.api.console.ConsoleTestSupport.signedIn;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.thanhdatpb.listingguard.api.console.ConsoleUser;
import com.thanhdatpb.listingguard.api.console.ConsoleLocaleResolver;
import com.thanhdatpb.listingguard.api.trademark.PilotCatalogTestConfig;
import com.thanhdatpb.listingguard.api.trademark.watchlist.WatchlistModels.EntryInput;
import com.thanhdatpb.listingguard.api.trademark.watchlist.WatchlistService;
import com.thanhdatpb.listingguard.api.perf.CountingDataSourceConfig;
import com.thanhdatpb.listingguard.api.perf.QueryCounter;
import jakarta.servlet.http.Cookie;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import org.springframework.beans.factory.annotation.Autowired;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.context.request.RequestContextHolder;

@Import({com.thanhdatpb.listingguard.api.TestcontainersConfig.class, PilotCatalogTestConfig.class, CountingDataSourceConfig.class})
@TestPropertySource(properties = {
        "listing-guard.app.web.enabled=true",
        "listing-guard.app.quick-check.enabled=true",
        "listing-guard.trademark.ruleset=classpath:rulesets/trademark-risk-2026-12.yaml"
})
class ListingCheckIntegrationTest extends AppApiTestBase {

    private static final Path CONTEXT = Path.of("src/test/resources/app-api/check/listings/context-vi.json");

    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    Clock clock;
    @Autowired
    WatchlistService watchlists;

    private String token(MockHttpSession session) throws Exception {
        return body(mvc.perform(get("/app-api/nav").session(session).with(signedIn(user("seller"))))
                .andReturn()).path("csrfToken").asText();
    }

    private MvcResult scan(MockHttpSession session, String token, String data) throws Exception {
        String request = json.writeValueAsString(json.createObjectNode().put("marketplace", "ETSY")
                .put("productType", "mug").put("data", data));
        return mvc.perform(post("/app-api/check/listings/scan").session(session).with(signedIn(user("seller")))
                .header("X-XSRF-TOKEN", token).contentType("application/json").content(request)).andReturn();
    }

    @Test
    void theListingContextMatchesItsCheckedJsonContract() throws Exception {
        RequestContextHolder.resetRequestAttributes();
        QueryCounter.Counted<MvcResult> counted = QueryCounter.count(() -> mvc.perform(
                get("/app-api/check/listings").with(signedIn(user("seller")))
                        .cookie(new Cookie(ConsoleLocaleResolver.COOKIE, "vi"))).andExpect(status().isOk()).andReturn());
        assertThat(counted.count()).as(counted.describe()).isLessThanOrEqualTo(15);
        MvcResult result = counted.result();
        JsonNode answer = body(result);
        assertThat(answer.path("data").path("maxRows").asInt()).isEqualTo(200);
        assertThat(answer.path("data").path("minutesPerFinding").asInt()).isEqualTo(2);
        ((ObjectNode) answer.get("meta")).put("requestId", "<masked>").put("generatedAt", "<masked>");
        if (Boolean.getBoolean("app-api.update")) {
            Files.createDirectories(CONTEXT.getParent());
            Files.writeString(CONTEXT, json.writerWithDefaultPrettyPrinter().writeValueAsString(answer)
                    .replace("\r\n", "\n") + "\n", StandardCharsets.UTF_8);
            return;
        }
        assertThat(CONTEXT).exists();
        assertThat(answer).isEqualTo(json.readTree(Files.readString(CONTEXT, StandardCharsets.UTF_8)));
    }

    @Test
    void theSampleHasEightSyntheticRowsAndTheScanReturnsRowLevels() throws Exception {
        QueryCounter.Counted<MvcResult> sampleCounted = QueryCounter.count(() -> mvc.perform(
                get("/app-api/check/listings/sample").with(signedIn(user("seller"))))
                .andExpect(status().isOk()).andReturn());
        assertThat(sampleCounted.count()).as(sampleCounted.describe()).isLessThanOrEqualTo(15);
        JsonNode sample = body(sampleCounted.result()).path("data");
        assertThat(sample.path("rows").asInt()).isEqualTo(8);
        assertThat(sample.path("data").asText().lines()).hasSize(9);

        // the numbers are kept by the day in UTC of the application's clock; CURRENT_DATE is the day of the machine, another one for some hours in most zones
        LocalDate day = LocalDate.now(clock.withZone(ZoneOffset.UTC));
        var session = new MockHttpSession();
        MvcResult result = scan(session, token(session), sample.path("data").asText());
        assertThat(result.getResponse().getStatus()).as(result.getResponse().getContentAsString()).isEqualTo(200);
        JsonNode answer = body(result).path("data");
        assertThat(answer.path("rows")).hasSize(8);
        assertThat(answer.path("counts").path("total").asInt()).isEqualTo(8);
        assertThat(answer.path("estimate").path("formula").asText()).isEqualTo("findings * minutesPerFinding");
        assertThat(answer.path("rows").get(0).path("level").asText()).isEqualTo("READY");
        assertThat(answer.path("rows").get(1).path("findings").toString()).contains("trademark-risk");
        assertThat(answer.path("rows").get(2).path("level").asText()).isEqualTo("WARNING");
        assertThat(answer.path("rows").get(2).path("findings").toString()).contains("title_promotional_terms");
        assertThat(answer.path("rows").get(3).path("level").asText()).isEqualTo("BLOCKED");
        assertThat(answer.path("rows").get(4).path("level").asText()).isEqualTo("WARNING");
        assertThat(answer.path("rows").get(5).path("level").asText()).isEqualTo("READY");
        assertThat(answer.path("rows").get(6).path("findings").toString()).contains("repeated_word");
        assertThat(answer.path("rows").get(7).path("level").asText()).isEqualTo("READY");
        assertThat(answer.path("estimate").path("minutes").asInt())
                .isEqualTo(answer.path("estimate").path("findings").asInt() * 2);
        // from that day on: midnight UTC may pass during the scan
        var after = jdbc.queryForMap("SELECT sum(total_rows) AS total_rows, sum(ready_rows) AS ready_rows, sum(blocked_rows) AS blocked_rows "
                + "FROM quick_check_listing_daily WHERE client_id = ? AND check_day >= ? AND marketplace_code = 'ETSY'", user("seller").clientId(), day);
        assertThat(((Number) after.get("total_rows")).longValue()).isGreaterThanOrEqualTo(8);
        assertThat(((Number) after.get("ready_rows")).longValue()).isGreaterThanOrEqualTo(answer.path("counts").path("ready").asInt());
        assertThat(((Number) after.get("blocked_rows")).longValue()).isGreaterThanOrEqualTo(answer.path("counts").path("blocked").asInt());
    }

    @Test
    void aTableWithHeadersOfItsOwnIsMappedAndThenChecked() throws Exception {
        var session = new MockHttpSession();
        String csrf = token(session);
        String data = "Mã;Tên bán;Mô tả ngắn\nA-1;Handmade ceramic mug;A ceramic mug for tea.\n";
        MvcResult refused = scan(session, csrf, data);
        assertThat(refused.getResponse().getStatus()).isEqualTo(400);
        assertThat(body(refused).path("code").asText()).isEqualTo("columns");
        String step = json.createObjectNode().put("marketplace", "ETSY").put("data", data).toString();
        JsonNode mapping = body(mvc.perform(post("/app-api/check/listings/mapping").session(session).with(signedIn(user("seller")))
                .header("X-XSRF-TOKEN", csrf).contentType("application/json").content(step)).andExpect(status().isOk()).andReturn()).path("data");
        assertThat(mapping.path("columns")).hasSize(3);
        assertThat(mapping.path("targets").toString()).contains("title");
        assertThat(mapping.path("problems")).isEmpty();
        var choice = json.createObjectNode().put("marketplace", "ETSY").put("data", data);
        choice.putObject("mapping").put("col.0", "sku").put("col.1", "title").put("col.2", "description");
        JsonNode checked = body(mvc.perform(post("/app-api/check/listings/mapping").session(session).with(signedIn(user("seller")))
                .header("X-XSRF-TOKEN", csrf).contentType("application/json").content(choice.toString())).andExpect(status().isOk()).andReturn()).path("data");
        assertThat(checked.path("problems")).isEmpty();
        var nothing = json.createObjectNode().put("marketplace", "ETSY").put("data", data);
        nothing.putObject("mapping").put("col.0", "sku").put("col.1", "sku");
        JsonNode problems = body(mvc.perform(post("/app-api/check/listings/mapping").session(session).with(signedIn(user("seller")))
                .header("X-XSRF-TOKEN", csrf).contentType("application/json").content(nothing.toString())).andExpect(status().isOk()).andReturn()).path("data");
        assertThat(problems.path("problems")).isNotEmpty();
        var run = json.createObjectNode().put("marketplace", "ETSY").put("productType", "mug").put("data", data);
        run.putObject("mapping").put("col.0", "sku").put("col.1", "title").put("col.2", "description");
        MvcResult done = mvc.perform(post("/app-api/check/listings/scan").session(session).with(signedIn(user("seller")))
                .header("X-XSRF-TOKEN", csrf).contentType("application/json").content(run.toString())).andReturn();
        assertThat(done.getResponse().getStatus()).as(done.getResponse().getContentAsString()).isEqualTo(200);
        assertThat(body(done).path("data").path("rows")).hasSize(1);
        var bad = json.createObjectNode().put("marketplace", "ETSY").put("productType", "mug").put("data", data);
        bad.putObject("mapping").put("col.0", "sku").put("col.1", "sku");
        assertThat(mvc.perform(post("/app-api/check/listings/scan").session(session).with(signedIn(user("seller")))
                .header("X-XSRF-TOKEN", csrf).contentType("application/json").content(bad.toString())).andReturn().getResponse().getStatus()).isEqualTo(400);
    }

    @Test
    void previewsAndAppliesOnlyVerifiedFixesAndRescanningTheOldTextRestoresItsLevel() throws Exception {
        var session = new MockHttpSession();
        String csrf = token(session);
        String data = "SKU\tTitle\tDescription\tTags\tPrice\tQuantity\tCategory\tWho made\tWhen made\n"
                + "S-1\tHandmade ceramic mug\tA ceramic mug.\tmug,mug,ceramic\t19.99\t5\tHome & Living\ti_did\tmade_to_order\n";
        JsonNode scan = body(scan(session, csrf, data)).path("data");
        JsonNode row = scan.path("rows").get(0);
        assertThat(row.path("fixes")).isNotEmpty();
        String code = row.path("fixes").get(0).path("code").asText();
        String id = scan.path("id").asText();
        String fixRequest = json.createObjectNode().put("id", id).put("row", 1).put("fixCode", code).toString();

        JsonNode preview = body(mvc.perform(post("/app-api/check/listings/preview-fix").session(session)
                .with(signedIn(user("seller"))).header("X-XSRF-TOKEN", csrf).contentType("application/json")
                .content(fixRequest)).andExpect(status().isOk()).andReturn()).path("data");
        assertThat(preview.path("applicable").asBoolean()).isTrue();
        assertThat(preview.path("before").path("tags").size()).isEqualTo(3);
        assertThat(preview.path("after").path("tags").size()).isEqualTo(2);

        JsonNode applied = body(mvc.perform(post("/app-api/check/listings/apply-fix").session(session)
                .with(signedIn(user("seller"))).header("X-XSRF-TOKEN", csrf).contentType("application/json")
                .content(fixRequest)).andExpect(status().isOk()).andReturn()).path("data");
        assertThat(applied.path("applied").asBoolean()).isTrue();
        assertThat(applied.path("after").path("tags").size()).isEqualTo(2);
        JsonNode rescanned = body(scan(session, csrf, data)).path("data");
        assertThat(rescanned.path("rows").get(0).path("level").asText()).isEqualTo(row.path("level").asText());
        assertThat(rescanned.path("cachedRows").asInt()).isGreaterThan(0);
    }

    @Test
    void aPreviewNeverCallsARowReadyWhileAWatchedMarkStaysInIt() throws Exception {
        String mark = "Zorvexquill";
        watchlists.replace(CLIENT, List.of(new EntryInput(mark, List.of(), List.of(), null, null, true)), "api-key:test", null);
        try {
            var session = new MockHttpSession();
            String csrf = token(session);
            String data = "SKU\tTitle\tDescription\tTags\tPrice\tQuantity\tCategory\tWho made\tWhen made\n"
                    + "S-9\t" + mark + " ceramic mug\tA ceramic mug.\tmug,mug,ceramic\t19.99\t5\tHome & Living\ti_did\tmade_to_order\n";
            JsonNode scan = body(scan(session, csrf, data)).path("data");
            assertThat(scan.path("rows").get(0).path("level").asText()).isEqualTo("BLOCKED");
            String fixRequest = json.createObjectNode().put("id", scan.path("id").asText()).put("row", 1)
                    .put("fixCode", scan.path("rows").get(0).path("fixes").get(0).path("code").asText()).toString();

            QueryCounter.Counted<MvcResult> counted = QueryCounter.count(() -> mvc.perform(post("/app-api/check/listings/preview-fix")
                    .session(session).with(signedIn(user("seller"))).header("X-XSRF-TOKEN", csrf).contentType("application/json")
                    .content(fixRequest)).andExpect(status().isOk()).andReturn());

            assertThat(counted.count()).as(counted.describe()).isLessThanOrEqualTo(15);
            JsonNode preview = body(counted.result()).path("data");
            assertThat(preview.path("levelAfter").asText()).isEqualTo("BLOCKED");
            assertThat(preview.path("verification").asText()).isEqualTo("RECHECKED");
            assertThat(preview.path("remaining").toString()).containsIgnoringCase(mark).contains("trademark-risk");
            assertThat(preview.path("resolved")).isNotEmpty();
            assertThat(preview.path("newWords")).isEmpty();
        } finally {
            watchlists.replace(CLIENT, List.of(), "api-key:test", null);
        }
    }

    /** Removing a tag moves the ones after it: a finding of a moved tag is the same finding, not a resolved one. */
    @Test
    void aPreviewDoesNotCallAFindingResolvedOnlyBecauseItsTagMoved() throws Exception {
        String tooLong = "an extremely long tag name over the limit";
        var session = new MockHttpSession();
        String csrf = token(session);
        String data = "SKU\tTitle\tDescription\tTags\tPrice\tQuantity\tCategory\tWho made\tWhen made\n"
                + "S-3\tHandmade ceramic mug\tA ceramic mug.\tmug,mug," + tooLong + "\t19.99\t5\tHome & Living\ti_did\tmade_to_order\n";
        JsonNode scan = body(scan(session, csrf, data)).path("data");
        JsonNode duplicate = java.util.stream.StreamSupport.stream(scan.path("rows").get(0).path("fixes").spliterator(), false)
                .filter(fix -> fix.path("action").asText().equals("REMOVE") && fix.path("before").asText().equals("mug"))
                .findFirst().orElseThrow();
        String fixRequest = json.createObjectNode().put("id", scan.path("id").asText()).put("row", 1)
                .put("fixCode", duplicate.path("code").asText()).toString();

        JsonNode preview = body(mvc.perform(post("/app-api/check/listings/preview-fix").session(session)
                .with(signedIn(user("seller"))).header("X-XSRF-TOKEN", csrf).contentType("application/json")
                .content(fixRequest)).andExpect(status().isOk()).andReturn()).path("data");

        assertThat(preview.path("resolved")).isNotEmpty();
        assertThat(preview.path("resolved").findValuesAsText("field")).containsOnly("tags[1]");
        assertThat(preview.path("remaining").findValuesAsText("field")).contains("tags[1]");
    }

    @Test
    void scanOmitsCertainFixesThatDoNotClearTheirFinding() throws Exception {
        var session = new MockHttpSession();
        String csrf = token(session);
        String data = "Title\tTags\nHandmade ceramic mug\tmug,mug,mug,ceramic\n";
        JsonNode scan = body(scan(session, csrf, data)).path("data");
        JsonNode row = scan.path("rows").get(0);

        assertThat(row.path("fixes")).hasSize(1);
        String fixCode = row.path("fixes").get(0).path("code").asText();
        JsonNode preview = body(mvc.perform(post("/app-api/check/listings/preview-fix").session(session)
                .with(signedIn(user("seller"))).header("X-XSRF-TOKEN", csrf).contentType("application/json")
                .content(json.createObjectNode().put("id", scan.path("id").asText())
                        .put("row", 1).put("fixCode", fixCode).toString()))
                .andExpect(status().isOk()).andReturn()).path("data");
        assertThat(preview.path("applicable").asBoolean()).isTrue();
    }

    @Test
    void cleanAndHeldExportsKeepColumnsAndDefuseSpreadsheetFormulas() throws Exception {
        var session = new MockHttpSession();
        String csrf = token(session);
        String data = "SKU\tTitle\tDescription\tTags\tPrice\tQuantity\tCategory\tWho made\tWhen made\n"
                + "=2+2\tHandmade ceramic mug\tA ceramic mug.\tceramic,mug\t19.99\t5\tHome & Living\ti_did\tmade_to_order\n"
                + "S-2\t" + "long ".repeat(35) + "\tA ceramic mug.\tceramic,mug\t19.99\t5\tHome & Living\ti_did\tmade_to_order\n";
        JsonNode scan = body(scan(session, csrf, data)).path("data");
        String id = scan.path("id").asText();
        MvcResult clean = mvc.perform(post("/app-api/check/listings/export?format=csv&part=clean").session(session)
                        .with(signedIn(user("seller"))).header("X-XSRF-TOKEN", csrf).contentType("application/json")
                        .content(json.createObjectNode().put("id", id).toString()))
                .andExpect(status().isOk()).andReturn();
        String cleanCsv = clean.getResponse().getContentAsString();
        assertThat(cleanCsv).startsWith("﻿SKU,Title").contains("'=2+2").doesNotContain("S-2");
        MvcResult held = mvc.perform(post("/app-api/check/listings/export?format=tsv&part=held").session(session)
                        .with(signedIn(user("seller"))).header("X-XSRF-TOKEN", csrf).contentType("application/json")
                        .content(json.createObjectNode().put("id", id).toString()))
                .andExpect(status().isOk()).andReturn();
        assertThat(held.getResponse().getContentAsString()).contains("S-2").doesNotContain("=2+2");
    }

    @Test
    void aMaximumSizeScanStaysWithinTheJsonBudgetAndPinsSqlPerRow() throws Exception {
        var session = new MockHttpSession();
        String csrf = token(session);
        String header = "SKU\tTitle\tDescription\tTags\tPrice\tQuantity\tCategory\tWho made\tWhen made";
        String title = "Handmade stoneware mug " + UUID.randomUUID();
        String row = "SKU\t" + title + "\tA handmade stoneware mug.\tstoneware,mug\t19.99\t5\tHome & Living\ti_did\tmade_to_order";
        String oneRow = header + "\n" + row;
        scan(session, csrf, oneRow);
        String data = header + "\n" + IntStream.range(0, 200).mapToObj(index -> "S-" + index + row.substring(row.indexOf('\t')))
                .collect(java.util.stream.Collectors.joining("\n"));
        long inputRows = data.lines().count() - 1;
        QueryCounter.Counted<MvcResult> counted = QueryCounter.count(() -> scan(session, csrf, data));
        int responseBytes = counted.result().getResponse().getContentAsByteArray().length;
        assertThat(counted.result().getResponse().getStatus()).isEqualTo(200);
        assertThat(responseBytes).isLessThan(150 * 1024);
        assertThat(body(counted.result()).path("data").path("cachedRows").asInt()).isEqualTo(200);
        assertThat((double) counted.count() / inputRows).as(counted.describe()).isLessThanOrEqualTo(5.1);
    }

    @Test
    void anUnrelatedProjectRoleCannotUseTheListingCheck() throws Exception {
        mvc.perform(get("/app-api/check/listings").with(signedIn(user("reviewer"))))
                .andExpect(status().isForbidden());
        mvc.perform(get("/app-api/check/listings").with(signedIn(user("lead"))))
                .andExpect(status().isOk());
        mvc.perform(get("/app-api/check/listings").with(signedIn(user("admin"))))
                .andExpect(status().isOk());
    }

    @Test
    void aSampleCheckIsScopedToItsBrowserSessionAndReportsAreCsrfProtected() throws Exception {
        var session = new MockHttpSession();
        String token = token(session);
        JsonNode scan = body(scan(session, token, "Title\tTags\nNorthvale Baseball mug\tnorthvale,baseball,mug\n")).path("data");
        String id = scan.path("id").asText();
        int position = -1;
        for (JsonNode finding : scan.path("rows").get(0).path("findings")) {
            if (finding.path("pack").asText().equals("trademark-risk")) {
                position = finding.path("position").asInt();
                break;
            }
        }
        assertThat(position).isGreaterThanOrEqualTo(0);
        var otherSession = new MockHttpSession();
        String otherToken = token(otherSession);
        mvc.perform(post("/app-api/check/listings/" + id + "/report").session(otherSession)
                        .with(signedIn(user("seller"))).header("X-XSRF-TOKEN", otherToken).contentType("application/json")
                        .content("{\"position\":" + position + ",\"reason\":\"test\"}"))
                .andExpect(status().isGone());
        UUID otherClient = UUID.fromString("00000000-0000-4000-8000-00000000d100");
        UUID otherAccount = UUID.fromString("00000000-0000-4000-8000-00000000e100");
        UUID otherProject = UUID.fromString("00000000-0000-4000-8000-00000000a100");
        String otherEmail = "other-seller@example.test";
        jdbc.update("INSERT INTO client (id, name) VALUES (?, 'listing-check-other') ON CONFLICT DO NOTHING", otherClient);
        jdbc.update("INSERT INTO account (id, email, client_id, role) VALUES (?, ?, ?, 'MEMBER') ON CONFLICT DO NOTHING",
                otherAccount, otherEmail, otherClient);
        jdbc.update("INSERT INTO workspace_project (id, client_id, name, code, enabled, created_at, updated_at) "
                        + "VALUES (?, ?, 'Other', 'OTHER', TRUE, now(), now()) ON CONFLICT DO NOTHING",
                otherProject, otherClient);
        jdbc.update("INSERT INTO workspace_project_member (client_id, project_id, account_id, role, created_at) "
                        + "VALUES (?, ?, ?, 'SELLER', now()) ON CONFLICT DO NOTHING",
                otherClient, otherProject, otherAccount);
        mvc.perform(post("/app-api/check/listings/" + id + "/report").session(session)
                        .with(signedIn(new ConsoleUser(otherEmail, otherClient))).header("X-XSRF-TOKEN", token)
                        .contentType("application/json").content("{\"position\":" + position + ",\"reason\":\"test\"}"))
                .andExpect(status().isGone());
        mvc.perform(post("/app-api/check/listings/" + id + "/report").session(session)
                        .with(signedIn(user("seller"))).contentType("application/json")
                        .content("{\"position\":" + position + ",\"reason\":\"test\"}"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/app-api/check/listings/" + id + "/report").session(session)
                        .with(signedIn(user("seller"))).header("X-XSRF-TOKEN", token).contentType("application/json")
                        .content("{\"position\":" + position + ",\"reason\":\"synthetic false positive\"}"))
                .andExpect(status().isOk());
    }
}
