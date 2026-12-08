package com.thanhdatpb.listingguard.api.sheet;

import static com.thanhdatpb.listingguard.api.ApiTestKeys.HEADER;
import static com.thanhdatpb.listingguard.api.plan.PlanTestSupport.NOVEMBER;
import static com.thanhdatpb.listingguard.api.plan.PlanTestSupport.NOVEMBER_15;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.thanhdatpb.listingguard.api.TestcontainersConfig;
import com.thanhdatpb.listingguard.api.client.ClientProvisioning;
import com.thanhdatpb.listingguard.api.client.ClientRepository;
import com.thanhdatpb.listingguard.api.plan.PlanCode;
import com.thanhdatpb.listingguard.api.plan.PlanTestClockConfig;
import com.thanhdatpb.listingguard.api.plan.PlanTestSupport;
import com.thanhdatpb.listingguard.api.plan.PlanTestSupport.MutableClock;
import com.thanhdatpb.listingguard.api.plan.PlanTestSupport.TestClient;
import com.thanhdatpb.listingguard.api.trademark.TrademarkReadyTestConfig;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * POST /api/v1/sheet-checks (ADR-089): the sample table of docs/samples/sheet-content-sample.tsv through the API,
 * with the same counts the bulk check reports for it (ADR-052), the scope, the mapping correction, the quota and the
 * client isolation of the bulk check.
 */
@SpringBootTest(properties = {
        "listing-guard.console.enabled=true",
        "listing-guard.plans.enabled=true"
})
@ActiveProfiles("test")
@AutoConfigureMockMvc
@Import({TestcontainersConfig.class, TrademarkReadyTestConfig.class, PlanTestClockConfig.class})
class SheetCheckControllerIntegrationTest {

    private static final String SHEET_CHECKS = "/api/v1/sheet-checks";

    @Autowired
    MockMvc mvc;

    @Autowired
    ObjectMapper mapper;

    @Autowired
    ClientProvisioning provisioning;

    @Autowired
    ClientRepository clients;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    MutableClock clock;

    @BeforeEach
    void startInTheMiddleOfNovember() {
        clock.set(NOVEMBER_15);
    }

    /** The sample table: its header and its eight synthetic rows. */
    private static List<List<String>> sampleRows() throws Exception {
        List<String> lines = Files.readAllLines(Path.of("..", "docs", "samples", "sheet-content-sample.tsv"),
                StandardCharsets.UTF_8);
        List<List<String>> rows = new ArrayList<>();
        for (String line : lines) {
            rows.add(List.of(line.split("\t", -1)));
        }
        return rows;
    }

    private ObjectNode sampleRequest(String scope) throws Exception {
        List<List<String>> table = sampleRows();
        ObjectNode request = mapper.createObjectNode();
        request.put("marketplace", "ETSY");
        request.put("scope", scope);
        ArrayNode columns = request.putArray("columns");
        table.get(0).forEach(columns::add);
        ArrayNode rows = request.putArray("rows");
        for (int i = 1; i < table.size(); i++) {
            ArrayNode row = rows.addArray();
            table.get(i).forEach(row::add);
        }
        return request;
    }

    private JsonNode check(TestClient client, ObjectNode request) throws Exception {
        MvcResult result = mvc.perform(post(SHEET_CHECKS).header(HEADER, client.key())
                        .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(request)))
                .andExpect(status().isOk()).andReturn();
        return mapper.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private static List<String> levels(JsonNode response) {
        List<String> levels = new ArrayList<>();
        response.get("rows").forEach(row -> levels.add(row.get("level").asText()));
        return levels;
    }

    @Test
    void checksTheSampleTableInContentScope() throws Exception {
        TestClient seller = PlanTestSupport.newClient(provisioning, clients, PlanCode.SELLER);

        JsonNode response = check(seller, sampleRequest("content"));

        assertThat(response.get("marketplace").asText()).isEqualTo("ETSY");
        assertThat(response.get("scope").asText()).isEqualTo("content");
        assertThat(response.get("rulesetVersion").asText()).isEqualTo("etsy-2026-12");
        assertThat(response.get("trademarkRulesetVersion").asText()).isEqualTo("trademark-risk-2026-11b");
        assertThat(response.get("catalogVersion").asText()).isEqualTo(TrademarkReadyTestConfig.catalogVersion());
        assertThat(response.get("trademarkCheckedAt").asText()).isEqualTo("2026-11-11");
        assertThat(response.get("disclaimer").asText()).contains("không phải kết luận pháp lý");
        assertThat(response.get("checkedAt").asText()).isNotBlank();
        // the bulk check's own counts for this table (ADR-052): 3 errors, 2 warnings, 3 clean-for-content
        assertThat(levels(response)).containsExactly(
                "WARNING", "OK_CONTENT", "ERROR", "ERROR", "WARNING", "ERROR", "OK_CONTENT", "OK_CONTENT");
        assertThat(response.get("skippedFields").toString()).contains("price", "quantity", "category");
        assertThat(response.get("notes").toString()).contains("chưa kiểm các trường này");
        List<String> mapping = new ArrayList<>();
        response.get("mapping").forEach(column -> mapping.add(column.get("header").asText() + "="
                + column.get("target").asText()));
        assertThat(mapping).containsExactly("SKU=sku", "Title=title", "Description=description", "Tags=tags");
        // the long title is flagged on its column, with the passage
        JsonNode error = response.get("rows").get(2);
        assertThat(error.get("sku").asText()).isEqualTo("HC-003");
        assertThat(error.get("summary").asText()).contains("phát hiện");
        JsonNode finding = error.get("findings").get(0);
        assertThat(finding.get("ruleId").asText()).isEqualTo("title_length");
        assertThat(finding.get("column").asText()).isEqualTo("Title");
        assertThat(finding.get("text").asText()).startsWith("Bộ ly sứ trắng handmade");
        assertThat(finding.get("message").asText()).isNotBlank();
        // a clean row answers in Vietnamese too
        assertThat(response.get("rows").get(1).get("summary").asText()).contains("Không có phát hiện");
    }

    @Test
    void fullScopeReportsTheMissingRequiredFields() throws Exception {
        TestClient seller = PlanTestSupport.newClient(provisioning, clients, PlanCode.SELLER);

        JsonNode response = check(seller, sampleRequest("full"));

        assertThat(response.get("scope").asText()).isEqualTo("full");
        assertThat(levels(response)).containsOnly("ERROR");
        assertThat(response.get("rows").get(0).get("findings").toString()).contains("required_fields");
        assertThat(response.get("skippedFields").isEmpty()).isTrue();
    }

    @Test
    void aCorrectedMappingIsHonoured() throws Exception {
        TestClient seller = PlanTestSupport.newClient(provisioning, clients, PlanCode.SELLER);
        List<List<String>> table = sampleRows();
        ObjectNode request = mapper.createObjectNode();
        request.put("marketplace", "ETSY");
        request.put("scope", "content");
        ArrayNode columns = request.putArray("columns");
        List.of("SKU", "Ghi chú", "Mô tả", "Tags").forEach(columns::add);
        ArrayNode rows = request.putArray("rows");
        for (int i = 1; i < table.size(); i++) {
            ArrayNode row = rows.addArray();
            table.get(i).forEach(row::add);
        }
        ObjectNode mapping = request.putObject("mapping");
        mapping.put("Ghi chú", "title");

        JsonNode response = check(seller, request);

        List<String> targets = new ArrayList<>();
        response.get("mapping").forEach(column -> targets.add(column.get("header").asText() + "="
                + column.get("target").asText()));
        assertThat(targets).containsExactly("SKU=sku", "Ghi chú=title", "Mô tả=description", "Tags=tags");
        assertThat(levels(response)).containsExactly(
                "WARNING", "OK_CONTENT", "ERROR", "ERROR", "WARNING", "ERROR", "OK_CONTENT", "OK_CONTENT");
    }

    @Test
    void unknownMarketplaceInvalidScopeAndTooManyRowsAre400() throws Exception {
        TestClient seller = PlanTestSupport.newClient(provisioning, clients, PlanCode.SELLER);
        ObjectNode request = sampleRequest("content");
        request.put("marketplace", "SHOPEE");
        mvc.perform(post(SHEET_CHECKS).header(HEADER, seller.key()).contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(request)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("unknown-marketplace"));

        request = sampleRequest("content");
        request.put("scope", "partial");
        mvc.perform(post(SHEET_CHECKS).header(HEADER, seller.key()).contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(request)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("invalid-request"));

        request = sampleRequest("content");
        ArrayNode rows = (ArrayNode) request.get("rows");
        while (rows.size() < 201) {
            ArrayNode row = rows.addArray();
            row.add("SKU-" + rows.size());
            row.add("Handmade Mug " + PlanTestSupport.unique());
            row.add("A ceramic mug.");
            row.add("mug");
        }
        mvc.perform(post(SHEET_CHECKS).header(HEADER, seller.key()).contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(request)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("invalid-request"));
    }

    @Test
    void missingOrWrongKeyIs401() throws Exception {
        ObjectNode request = sampleRequest("content");
        mvc.perform(post(SHEET_CHECKS).contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(request)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("unauthorized"));
        mvc.perform(post(SHEET_CHECKS).header(HEADER, "not-a-key").contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(request)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("unauthorized"));
    }

    @Test
    void quotaCountsLikeTheBulkCheck() throws Exception {
        TestClient free = PlanTestSupport.newClient(provisioning, clients, PlanCode.FREE);
        ObjectNode request = mapper.createObjectNode();
        request.put("marketplace", "ETSY");
        request.put("scope", "content");
        ArrayNode columns = request.putArray("columns");
        List.of("SKU", "Title", "Description", "Tags").forEach(columns::add);
        ArrayNode rows = request.putArray("rows");
        for (int i = 0; i < PlanTestSupport.quota(jdbc, PlanCode.FREE) + 1; i++) {
            ArrayNode row = rows.addArray();
            row.add("Q-" + i);
            row.add("Handmade Mug " + PlanTestSupport.unique());
            row.add("A ceramic mug.");
            row.add("mug");
        }

        JsonNode response = check(free, request);

        int quota = PlanTestSupport.quota(jdbc, PlanCode.FREE);
        assertThat(levels(response)).hasSize(quota + 1);
        assertThat(levels(response).subList(0, quota)).doesNotContain("NOT_CHECKED");
        assertThat(levels(response).get(quota)).isEqualTo("NOT_CHECKED");
        assertThat(PlanTestSupport.used(jdbc, free.id(), NOVEMBER)).isEqualTo(quota);
    }

    @Test
    void anotherClientChecksTheSameRowsAnew() throws Exception {
        TestClient first = PlanTestSupport.newClient(provisioning, clients, PlanCode.SELLER);
        TestClient second = PlanTestSupport.newClient(provisioning, clients, PlanCode.SELLER);

        check(first, sampleRequest("content"));
        JsonNode response = check(second, sampleRequest("content"));

        assertThat(levels(response)).containsExactly(
                "WARNING", "OK_CONTENT", "ERROR", "ERROR", "WARNING", "ERROR", "OK_CONTENT", "OK_CONTENT");
        assertThat(PlanTestSupport.countOf(jdbc, "listing_check", first.id())).isEqualTo(8);
        assertThat(PlanTestSupport.countOf(jdbc, "listing_check", second.id())).isEqualTo(8);
    }
}
