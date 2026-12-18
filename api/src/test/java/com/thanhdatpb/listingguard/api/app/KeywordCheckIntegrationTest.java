package com.thanhdatpb.listingguard.api.app;

import static com.thanhdatpb.listingguard.api.console.ConsoleTestSupport.signedIn;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.thanhdatpb.listingguard.api.console.ConsoleLocaleResolver;
import com.thanhdatpb.listingguard.api.trademark.PilotCatalogTestConfig;
import jakarta.servlet.http.Cookie;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.context.request.RequestContextHolder;

/**
 * The tab "Từ khóa" of "Kiểm nhanh" (ADR-086): the three groups, the ceiling of 2.000 phrases, the sheets as TSV and CSV, "Báo nhầm" and the time of 1.000
 * phrases. The phrases are invented; the catalog is the synthetic one of the pilot tests.
 */
@Import({com.thanhdatpb.listingguard.api.TestcontainersConfig.class, PilotCatalogTestConfig.class})
@TestPropertySource(properties = {
        "listing-guard.app.web.enabled=true",
        "listing-guard.phrase-screening.enabled=true",
        "listing-guard.phrase-screening.max-phrases-per-day=100000000",
        "listing-guard.trademark.ruleset=classpath:rulesets/trademark-risk-2026-12.yaml",
        "listing-guard.app.quick-check.enabled=true"
})
class KeywordCheckIntegrationTest extends AppApiTestBase {

    private static final Path SAMPLE = Path.of("src/test/resources/app-api/check/context-vi.json");

    private String token(MockHttpSession session) throws Exception {
        return body(mvc.perform(get("/app-api/nav").session(session).with(signedIn(user("seller")))).andReturn()).path("csrfToken").asText();
    }

    private MvcResult run(MockHttpSession session, String token, String data) throws Exception {
        String request = json.writeValueAsString(json.createObjectNode().put("data", data).put("marketplace", "ETSY").put("productType", ""));
        return mvc.perform(post("/app-api/check/keywords").session(session).with(signedIn(user("seller"))).header("X-XSRF-TOKEN", token)
                .contentType("application/json").content(request)).andReturn();
    }

    private static JsonNode group(JsonNode result, String code) {
        for (JsonNode group : result.path("groups")) {
            if (group.path("code").asText().equals(code)) {
                return group;
            }
        }
        throw new AssertionError("no group " + code);
    }

    private static List<String> phrases(JsonNode group) {
        List<String> phrases = new ArrayList<>();
        group.path("rows").forEach(row -> phrases.add(row.path("phrase").asText()));
        return phrases;
    }

    @Test
    void theFormKnowsTheCeilingTheProductTypesAndTheMarketplaces() throws Exception {
        RequestContextHolder.resetRequestAttributes();
        JsonNode context = body(mvc.perform(get("/app-api/check/keywords").with(signedIn(user("seller")))).andExpect(status().isOk()).andReturn()).path("data");
        assertThat(context.path("state").asText()).isEqualTo("READY");
        assertThat(context.path("maxPhrases").asInt()).isEqualTo(2000);
        List<String> types = new ArrayList<>();
        context.path("productTypes").forEach(type -> types.add(type.path("code").asText()));
        assertThat(types).contains("", "apparel", "mug");
        List<String> marketplaces = new ArrayList<>();
        context.path("marketplaces").forEach(type -> marketplaces.add(type.path("code").asText()));
        assertThat(marketplaces).containsExactly("ETSY", "AMAZON");
    }

    @Test
    void theAnswerIsThreeGroupsAndAPhraseThatCouldBeCheckedOnlyInPartIsNeverUsable() throws Exception {
        var session = new MockHttpSession();
        String token = token(session);
        MvcResult answer = run(session, token, "Northvale Baseball\nlinen tumbler\nlinen tumbler\n");
        assertThat(answer.getResponse().getStatus()).as(answer.getResponse().getContentAsString()).isEqualTo(200);
        JsonNode result = body(answer).path("data");
        assertThat(result.path("groups").size()).isEqualTo(4);
        assertThat(List.of(result.path("groups").get(0).path("code").asText(), result.path("groups").get(1).path("code").asText(),
                result.path("groups").get(2).path("code").asText(),
                result.path("groups").get(3).path("code").asText())).containsExactly("BLOCK", "REVIEW", "CLEAR", "UNCHECKED");
        assertThat(result.path("summary").path("duplicates").asInt()).isEqualTo(1);
        assertThat(phrases(group(result, "REVIEW"))).contains("Northvale Baseball");
        assertThat(phrases(group(result, "CLEAR"))).contains("linen tumbler");
        JsonNode clear = group(result, "CLEAR").path("rows").get(0);
        assertThat(clear.has("reason")).isFalse();
        assertThat(clear.has("finding")).isFalse();
        JsonNode review = group(result, "REVIEW").path("rows").get(0);
        assertThat(review.path("reason").asText()).isNotBlank();
        assertThat(review.path("finding").isInt()).isTrue();
        assertThat(result.path("disclaimer").asText()).isNotBlank();
        int total = 0;
        for (JsonNode group : result.path("groups")) {
            total += group.path("count").asInt();
        }
        assertThat(total).isEqualTo(result.path("summary").path("phrases").asInt());
    }

    @Test
    void theCeilingIs2000PhrasesAndOneMoreIsRefusedWithAWordTheScreenHasASentenceFor() throws Exception {
        var session = new MockHttpSession();
        String token = token(session);
        String many = IntStream.rangeClosed(1, 2001).mapToObj(n -> "synthetic phrase " + n).collect(Collectors.joining("\n"));
        MvcResult refused = run(session, token, many);
        assertThat(refused.getResponse().getStatus()).isEqualTo(400);
        assertThat(body(refused).path("code").asText()).isEqualTo("too-many-phrases");
        String ok = IntStream.rangeClosed(1, 2000).mapToObj(n -> "synthetic phrase " + n).collect(Collectors.joining("\n"));
        MvcResult done = run(session, token, ok);
        assertThat(done.getResponse().getStatus()).as(done.getResponse().getContentAsString()).isEqualTo(200);
        MvcResult empty = run(session, token, "  \n\n");
        assertThat(empty.getResponse().getStatus()).isEqualTo(400);
        assertThat(body(empty).path("code").asText()).isEqualTo("empty");
    }

    @Test
    void aCerebroFileIsReadByItsHeaderAndTheVolumeComesBack() throws Exception {
        var session = new MockHttpSession();
        MvcResult answer = run(session, token(session), "Keyword Phrase,Search Volume\nlinen tumbler,4200\nNorthvale Baseball,11\n");
        JsonNode result = body(answer).path("data");
        assertThat(result.path("summary").path("phrases").asInt()).isEqualTo(2);
        assertThat(group(result, "CLEAR").path("rows").get(0).path("volume").asLong()).isEqualTo(4200L);
    }

    @Test
    void aTableOffersItsColumnsAndTheChosenOnesAreTheOnesRead() throws Exception {
        var session = new MockHttpSession();
        String token = token(session);
        String table = "Note,Search Volume,Keyword Phrase\nx,10,linen tumbler\ny,20,Northvale Baseball\n";
        JsonNode columns = body(mvc.perform(post("/app-api/check/keywords/columns").session(session).with(signedIn(user("seller")))
                .header("X-XSRF-TOKEN", token).contentType("application/json").content(json.createObjectNode().put("data", table).toString()))
                .andExpect(status().isOk()).andReturn()).path("data");
        assertThat(columns.path("columns")).hasSize(3);
        assertThat(columns.path("phrase").asInt()).isEqualTo(2);
        assertThat(columns.path("volume").asInt()).isEqualTo(1);
        JsonNode plain = body(mvc.perform(post("/app-api/check/keywords/columns").session(session).with(signedIn(user("seller")))
                .header("X-XSRF-TOKEN", token).contentType("application/json").content(json.createObjectNode().put("data", "linen tumbler\n").toString()))
                .andReturn()).path("data");
        assertThat(plain.path("columns")).isEmpty();
        // the first column is chosen as the phrase: the notes are what is read
        String request = json.createObjectNode().put("data", table).put("marketplace", "ETSY").put("productType", "").put("phraseColumn", 0).toString();
        JsonNode result = body(mvc.perform(post("/app-api/check/keywords").session(session).with(signedIn(user("seller"))).header("X-XSRF-TOKEN", token)
                .contentType("application/json").content(request)).andExpect(status().isOk()).andReturn()).path("data");
        assertThat(result.toString()).contains("\"x\"").doesNotContain("linen tumbler");
        String outside = json.createObjectNode().put("data", table).put("marketplace", "ETSY").put("productType", "").put("phraseColumn", 9).toString();
        MvcResult refused = mvc.perform(post("/app-api/check/keywords").session(session).with(signedIn(user("seller"))).header("X-XSRF-TOKEN", token)
                .contentType("application/json").content(outside)).andReturn();
        assertThat(refused.getResponse().getStatus()).isEqualTo(400);
        assertThat(body(refused).path("code").asText()).isEqualTo("mapping");
    }

    @Test
    void theSheetsAreTsvAndCsvWithTheGroupAndTheReasonAndNoCellThatCouldRunAsAFormula() throws Exception {
        var session = new MockHttpSession();
        String token = token(session);
        JsonNode result = body(run(session, token, "Northvale Baseball\nlinen tumbler\n=SUM(1)\n")).path("data");
        String id = result.path("id").asText();
        MvcResult tsv = mvc.perform(get("/app-api/check/keywords/" + id + "/sheet?format=tsv&group=ALL").session(session).with(signedIn(user("seller"))))
                .andExpect(status().isOk()).andReturn();
        String text = tsv.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(tsv.getResponse().getContentType()).contains("tab-separated-values");
        assertThat(text.lines().findFirst().orElseThrow().split("\t")).hasSize(3);
        assertThat(text).contains("linen tumbler\t").doesNotContain("\t=SUM").doesNotContain("\n=SUM");
        MvcResult csv = mvc.perform(get("/app-api/check/keywords/" + id + "/sheet?format=csv&group=CLEAR").session(session).with(signedIn(user("seller"))))
                .andExpect(status().isOk()).andReturn();
        String comma = csv.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(csv.getResponse().getHeader("Content-Disposition")).contains("attachment");
        assertThat(comma).startsWith("﻿").contains("linen tumbler").doesNotContain("Northvale");
        assertThat(comma.substring(1).lines().findFirst().orElseThrow().split(",")).hasSize(4);
        // another session cannot read it, and a format that is neither is refused
        mvc.perform(get("/app-api/check/keywords/" + id + "/sheet?format=tsv").session(new MockHttpSession()).with(signedIn(user("seller"))))
                .andExpect(status().isGone());
        mvc.perform(get("/app-api/check/keywords/" + id + "/sheet?format=xml").session(session).with(signedIn(user("seller")))).andExpect(status().isBadRequest());
    }

    @Test
    void reportingWrongTakesAShortReasonAndWritesTheFeedbackTheConsoleAlreadyHas() throws Exception {
        var session = new MockHttpSession();
        String token = token(session);
        JsonNode result = body(run(session, token, "Northvale Baseball\n")).path("data");
        String id = result.path("id").asText();
        int position = group(result, "REVIEW").path("rows").get(0).path("finding").asInt();
        long before = jdbc.queryForObject("SELECT count(*) FROM finding_verdict WHERE client_id = ? AND pack_id = 'phrase-screening'", Long.class, CLIENT);
        String none = "{\"position\":" + position + ",\"reason\":\"  \"}";
        mvc.perform(post("/app-api/check/keywords/" + id + "/report").session(session).with(signedIn(user("seller"))).header("X-XSRF-TOKEN", token)
                .contentType("application/json").content(none)).andExpect(status().isBadRequest());
        MvcResult saved = mvc.perform(post("/app-api/check/keywords/" + id + "/report").session(session).with(signedIn(user("seller"))).header("X-XSRF-TOKEN", token)
                .contentType("application/json").content("{\"position\":" + position + ",\"reason\":\"Từ chung\"}")).andReturn();
        assertThat(saved.getResponse().getStatus()).as(saved.getResponse().getContentAsString()).isEqualTo(200);
        assertThat(body(saved).path("data").path("saved").asBoolean()).isTrue();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM finding_verdict WHERE client_id = ? AND pack_id = 'phrase-screening'", Long.class, CLIENT)).isEqualTo(before + 1);
        mvc.perform(post("/app-api/check/keywords/" + id + "/report").session(session).with(signedIn(user("seller"))).contentType("application/json")
                .content("{\"position\":0,\"reason\":\"x\"}")).andExpect(status().isForbidden());
    }

    private void listing(UUID project, String sku, String title, String bullet, String ocr) {
        UUID account = UUID.randomUUID();
        jdbc.update("INSERT INTO workspace_account (id, client_id, marketplace, name, brand, project_id) VALUES (?, ?, 'AMAZON', ?, 'Synthetic Brand', ?)",
                account, CLIENT, "Shop " + sku, project);
        jdbc.update("INSERT INTO workspace_template (client_id, account_id, kind, version, source_format, field_row, first_data_row, header_rows, columns, header_hash) "
                + "VALUES (?, ?, 'AMAZON_BULK', 1, 'BUILTIN', 1, 2, '[]'::jsonb, '[]'::jsonb, repeat('0', 64))", CLIENT, account);
        UUID id = UUID.randomUUID();
        var fields = json.createObjectNode().put("title", title);
        fields.putArray("bullet_points").add(bullet);
        jdbc.update("INSERT INTO workspace_listing (id, client_id, account_id, template_id, sku, role, title, data, fields, content_hash, status, source) "
                + "SELECT ?, ?, ?, t.id, ?, 'PARENT', ?, '{}'::jsonb, ?::jsonb, repeat('a', 64), 'DRAFT', 'IMPORT' FROM workspace_template t WHERE t.account_id = ?",
                id, CLIENT, account, sku, title, fields.toString(), account);
        if (ocr != null) {
            jdbc.update("INSERT INTO workspace_listing_asset (id, client_id, listing_id, kind, storage, object_key, sha256, mime, bytes, width, height, position, "
                    + "ocr_status, ocr_text, created_at) VALUES (?, ?, ?, 'MOCKUP', 'LOCAL', 'k', repeat('b', 64), 'image/png', 1, 1, 1, 0, 'DONE', ?, now())",
                    UUID.randomUUID(), CLIENT, id, ocr);
        }
    }

    @Test
    void theDrawerNamesTheListingsOfThePersonsProjectsThatUseThePhraseAndNoOthers() throws Exception {
        jdbc.update("DELETE FROM workspace_audit_run WHERE client_id = ?", CLIENT);
        jdbc.update("DELETE FROM workspace_listing WHERE client_id = ?", CLIENT);
        try {
            listing(ALPHA, "K-1", "Northvale-Baseball tee", "plain", null);
            listing(ALPHA, "K-2", "Plain tee", "fan of northvale baseball", null);
            listing(ALPHA, "K-3", "Plain mug", "plain", "NORTHVALE BASEBALL");
            listing(ALPHA, "K-4", "Northvale softball", "baseball", null);
            listing(BETA, "K-5", "Northvale Baseball elsewhere", "plain", null);
            var session = new MockHttpSession();
            JsonNode result = body(run(session, token(session), "Northvale Baseball\n")).path("data");
            int row = group(result, "REVIEW").path("rows").get(0).path("row").asInt();
            MvcResult answer = mvc.perform(get("/app-api/check/keywords/" + result.path("id").asText() + "/phrase/" + row).session(session)
                    .with(signedIn(user("seller")))).andExpect(status().isOk()).andReturn();
            JsonNode detail = body(answer).path("data");
            List<String> skus = new ArrayList<>();
            detail.path("listings").forEach(use -> skus.add(use.path("sku").asText()));
            assertThat(skus).containsExactly("K-1", "K-2", "K-3");
            assertThat(detail.path("listings").get(0).path("level").path("code").asText()).isEqualTo("UNCHECKED");
            assertThat(detail.path("reasons").size()).isPositive();
            mvc.perform(get("/app-api/check/keywords/" + UUID.randomUUID() + "/phrase/0").session(session).with(signedIn(user("seller"))))
                    .andExpect(status().isGone());
        } finally {
            jdbc.update("DELETE FROM workspace_audit_run WHERE client_id = ?", CLIENT);
            jdbc.update("DELETE FROM workspace_listing WHERE client_id = ?", CLIENT);
            jdbc.update("DELETE FROM workspace_template WHERE client_id = ?", CLIENT);
            jdbc.update("DELETE FROM workspace_account WHERE client_id = ?", CLIENT);
        }
    }

    @Test
    void aCheckedPhraseIsInTheHistoryWithWhoAndItsLevelAndIsFoundByAPart() throws Exception {
        jdbc.update("DELETE FROM phrase_check_history WHERE client_id = ?", CLIENT);
        var session = new MockHttpSession();
        run(session, token(session), "linen tumbler\nNorthvale Baseball\n");
        RequestContextHolder.resetRequestAttributes();
        JsonNode all = body(mvc.perform(get("/app-api/check/keywords/history").with(signedIn(user("lead")))).andExpect(status().isOk()).andReturn()).path("data");
        assertThat(all.path("total").asInt()).isEqualTo(2);
        JsonNode found = body(mvc.perform(get("/app-api/check/keywords/history?q=tumb").with(signedIn(user("seller")))).andExpect(status().isOk()).andReturn()).path("data");
        assertThat(found.path("rows").size()).isEqualTo(1);
        assertThat(found.path("rows").get(0).path("level").path("code").asText()).isEqualTo("OK");
        assertThat(found.path("rows").get(0).path("checker").asText()).contains("@");
        mvc.perform(get("/app-api/check/keywords/history").with(signedIn(user("reviewer")))).andExpect(status().isForbidden());
    }

    @Test
    void theTimeOf1000PhrasesIsRecorded() throws Exception {
        var session = new MockHttpSession();
        String token = token(session);
        String data = IntStream.rangeClosed(1, 1000).mapToObj(n -> n % 50 == 0 ? "Northvale Baseball cap " + n : "synthetic linen phrase " + n).collect(Collectors.joining("\n"));
        for (int warm = 0; warm < 3; warm++) {
            assertThat(run(session, token, data).getResponse().getStatus()).isEqualTo(200);
        }
        List<Long> millis = new ArrayList<>();
        for (int n = 0; n < 30; n++) {
            long start = System.nanoTime();
            MvcResult answer = run(session, token, data);
            millis.add((System.nanoTime() - start) / 1_000_000);
            assertThat(answer.getResponse().getStatus()).isEqualTo(200);
        }
        Collections.sort(millis);
        long p50 = millis.get(millis.size() / 2);
        long p95 = millis.get((int) Math.ceil(millis.size() * 0.95) - 1);
        String line = "1000 phrases, 30 runs: p50 " + p50 + " ms, p95 " + p95 + " ms, max " + millis.get(millis.size() - 1) + " ms";
        System.out.println("UX-6 " + line);
        Files.createDirectories(Path.of("target"));
        Files.writeString(Path.of("target", "ux6-p95.txt"), line + "\n");
        assertThat(p95).as(line).isLessThan(5000);
    }

    @Test
    void theContextIsTheSampleTheContractKeeps() throws Exception {
        RequestContextHolder.resetRequestAttributes();
        MvcResult result = mvc.perform(get("/app-api/check/keywords").with(signedIn(user("seller"))).cookie(new Cookie(ConsoleLocaleResolver.COOKIE, "vi")))
                .andExpect(status().isOk()).andReturn();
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
