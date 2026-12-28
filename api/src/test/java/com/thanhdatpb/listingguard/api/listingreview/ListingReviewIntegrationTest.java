package com.thanhdatpb.listingguard.api.listingreview;

import static com.thanhdatpb.listingguard.api.ApiTestKeys.HEADER;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.thanhdatpb.listingguard.api.TestcontainersConfig;
import com.thanhdatpb.listingguard.api.client.AdminCommands;
import com.thanhdatpb.listingguard.api.client.ClientProvisioning;
import com.thanhdatpb.listingguard.api.security.ApiKeyFilter;
import com.thanhdatpb.listingguard.api.trademark.AuditCatalogFixtures;
import com.thanhdatpb.listingguard.api.trademark.CatalogActivations;
import com.thanhdatpb.listingguard.api.trademark.TrademarkCatalogImporter;
import com.thanhdatpb.listingguard.api.trademark.TrademarkCatalogRuntime;
import com.thanhdatpb.listingguard.api.trademark.TrademarkRetentionCleanup;
import com.thanhdatpb.listingguard.api.trademark.TrademarkRulesets;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;

/**
 * The short review of ADR-145 against a real database and a catalog of two made-up marks in class 25: levels and causes, the size of the
 * answer, who may name a caller, the caller's rate limit, false alarms, the short idea screening, and a log that holds no text.
 */
@SpringBootTest(properties = {
        "listing-guard.trademark.activation.follow=true",
        "listing-guard.trademark.activation.refresh-interval=1h",
        "listing-guard.phrase-screening.enabled=true",
        "listing-guard.rate-limit.named-key.caller-requests-per-minute=1",
        "listing-guard.rate-limit.named-key.caller-burst=3"
})
@AutoConfigureMockMvc
@Import(TestcontainersConfig.class)
class ListingReviewIntegrationTest {

    private static final String REVIEW = "/api/v1/listing-reviews";
    private static final String IDEAS = "/api/v1/phrase-screenings/short";
    private static final String MARK = "Zyvaro Quest";
    private static final String PRINTED_MARK = "Blimworth";
    private static final String SERIAL = "87654321";

    private static String served;

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired ClientProvisioning provisioning;
    @Autowired TrademarkCatalogImporter importer;
    @Autowired TrademarkRulesets rulesets;
    @Autowired CatalogActivations activations;
    @Autowired TrademarkCatalogRuntime runtime;
    @Autowired TrademarkRetentionCleanup cleanup;
    @Autowired ReviewLog log;
    @Autowired ReviewGoodsEvidence goods;

    @BeforeEach
    void catalog() {
        if (served != null) {
            return;
        }
        served = AuditCatalogFixtures.importCatalog(importer, rulesets, "review-" + UUID.randomUUID().toString().substring(0, 8),
                AuditCatalogFixtures.registered(MARK, "uspto:" + SERIAL), AuditCatalogFixtures.registered(PRINTED_MARK, "uspto:87654322"));
        activations.activate(served, CatalogActivations.Reason.MANUAL, null, "test");
        runtime.refreshActivation();
        String bundle = "review-" + UUID.randomUUID().toString().substring(0, 8);
        jdbc.update("INSERT INTO tm_data_bundle (version, catalog_version, created_at, embedding_model_id, manifest_sha256) VALUES (?, ?, now(), 'none', ?)",
                bundle, served, "0".repeat(64));
        jdbc.update("""
                INSERT INTO tm_owner (bundle_id, serial_no, owner_id, normalized_owner_name, raw_owner_name)
                SELECT id, ?, 'o-1', 'made up owner', 'Made Up Owner LLC' FROM tm_data_bundle WHERE version = ?""", SERIAL, bundle);
    }

    @Test
    void explicitContextRequestWithNoAuthorizationKeepsTheReviewAndAudit() throws Exception {
        Key key = key(false);
        var listing = json.createObjectNode().put("marketplace", "ETSY").put("title", MARK);
        JsonNode regular = ok(key, REVIEW, listing);
        JsonNode explained = ok(key, REVIEW, listing.put("explain_context", true));
        assertThat(regular.has("advisory")).isFalse();
        assertThat(explained.path("advisory").path("status").asText()).isEqualTo("DISABLED");
        for (String field : List.of("level", "completeness", "notChecked", "causes")) {
            assertThat(explained.path(field)).isEqualTo(regular.path(field));
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM listing_review WHERE id = ?", Integer.class,
                UUID.fromString(explained.path("reviewId").asText()))).isEqualTo(1);
    }

    @Test
    void comparesBoundedGoodsTextFromTheExactCatalogBundle() {
        String hash = "a".repeat(64);
        jdbc.update("INSERT INTO tm_goods_text (text_sha256, goods_text) VALUES (?, ?) ON CONFLICT DO NOTHING",
                hash, "Hoodies and shirts for adults");
        jdbc.update("""
                INSERT INTO tm_goods (bundle_id, serial_no, nice_class, text_sha256)
                SELECT id, ?, 25, ? FROM tm_data_bundle WHERE catalog_version = ?""", SERIAL, hash, served);
        String source = "uspto:" + SERIAL;
        assertThat(goods.matchingSources(served, "apparel", java.util.Set.of(25), List.of(source))).containsExactly(source);
        assertThat(goods.matchingSources(served, "mug", java.util.Set.of(25), List.of(source))).isEmpty();
        assertThat(goods.matchingSources(served, "apparel", java.util.Set.of(21), List.of(source))).isEmpty();
        assertThat(goods.matchingSources("other-catalog", "apparel", java.util.Set.of(25), List.of(source))).isEmpty();
    }

    private record Key(String client, String secret) {
    }

    private Key key(boolean namesCaller) {
        String name = "review-" + UUID.randomUUID().toString().substring(0, 16);
        provisioning.createClient(name);
        var created = provisioning.createKey(name, "review test");
        if (namesCaller) {
            provisioning.setNamesCaller(created.keyId(), true);
        }
        return new Key(name, created.secret());
    }

    private MockHttpServletResponse send(Key key, String path, ObjectNode body, String caller) throws Exception {
        var request = post(path).header(HEADER, key.secret()).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body));
        if (caller != null) {
            request.header(ApiKeyFilter.CALLER_HEADER, caller);
        }
        return mvc.perform(request).andReturn().getResponse();
    }

    private JsonNode ok(Key key, String path, ObjectNode body) throws Exception {
        MockHttpServletResponse response = send(key, path, body, null);
        String text = response.getContentAsString(StandardCharsets.UTF_8);
        assertThat(response.getStatus()).as(text).isEqualTo(200);
        return json.readTree(text);
    }

    private ObjectNode etsy(String title) {
        return json.createObjectNode().put("marketplace", "ETSY").put("title", title);
    }

    private ObjectNode risky() {
        ObjectNode request = etsy(MARK + " shirt").put("description", "A plain description of a cotton shirt.").put("product", "áo thun")
                .put("printed_text", PRINTED_MARK + " forever");
        var tags = request.putArray("tags");
        for (int i = 0; i < 14; i++) {
            tags.add("tag " + i);
        }
        return request;
    }

    private ObjectNode clean() {
        return etsy("Handmade linen table runner for a long dining room").put("tags", "linen runner, table decor, kitchen textile")
                .put("description", "A soft runner sewn from washed linen. It is 40 cm wide and 180 cm long and washes at 30 degrees.");
    }

    private static List<String> list(JsonNode array, String name) {
        List<String> found = new ArrayList<>();
        array.forEach(item -> found.add(item.path(name).asText()));
        return found;
    }

    @Test
    void theWorstCausesComeFirstWithTheMarkItsOwnerAndAShortAnswer() throws Exception {
        Key key = key(false);
        MockHttpServletResponse response = send(key, REVIEW, risky(), null);
        String body = response.getContentAsString(StandardCharsets.UTF_8);
        assertThat(response.getStatus()).as(body).isEqualTo(200);
        assertThat(response.getContentAsByteArray().length).isLessThan(6000);
        JsonNode review = json.readTree(body);
        assertThat(review.path("level").asText()).isEqualTo("NOW");
        assertThat(review.path("levelLabel").asText()).isEqualTo("Cần sửa ngay");
        assertThat(review.path("completeness").asText()).as(body).isEqualTo("COMPLETE");
        assertThat(review.path("causes")).hasSizeBetween(2, 5);
        assertThat(list(review.path("causes"), "level").stream().map(ListingReviewResponse.Level::valueOf).toList()).isSorted();
        assertThat(list(review.path("causes"), "field")).contains("title", "printed_text");
        JsonNode title = review.path("causes").get(0);
        assertThat(title.path("field").asText()).as(body).isEqualTo("title");
        assertThat(title.path("mark").asText()).isEqualToIgnoringCase(MARK);
        assertThat(title.path("serialNumber").asText()).isEqualTo(SERIAL);
        assertThat(title.path("owner").asText()).isEqualTo("Made Up Owner LLC");
        assertThat(title.path("why").asText()).contains("nhãn hiệu");
        assertThat(review.path("disclaimer").asText()).isNotBlank();
        assertThat(body).doesNotContain("an toàn", "được phép");
    }

    @Test
    void aCleanListingIsOkAndSaysWhatWasNotChecked() throws Exception {
        Key key = key(false);
        JsonNode review = ok(key, REVIEW, clean().put("brand", "House Brand"));
        assertThat(review.path("level").asText()).as(review.toString()).isEqualTo("OK");
        assertThat(review.path("causes")).isEmpty();
        assertThat(list(review.path("notChecked"), "part")).containsExactlyInAnyOrder("brand", "printed_text");

        ObjectNode amazon = json.createObjectNode().put("marketplace", "amazon").put("title", "Linen table runner").put("tags", "linen")
                .put("product", "zzz");
        JsonNode other = ok(key, REVIEW, amazon);
        assertThat(list(other.path("notChecked"), "part"))
                .containsExactlyInAnyOrder("tags", "bullet_points", "description", "search_terms", "brand", "printed_text", "product");
    }

    @Test
    void onlyAKeyWithTheRightNamesACallerAndEachCallerHasALimit() throws Exception {
        MockHttpServletResponse refused = send(key(false), REVIEW, clean(), "Staff.One@Example.test");
        assertThat(refused.getStatus()).isEqualTo(400);
        assertThat(refused.getContentAsString()).contains("caller-not-allowed");

        Key key = key(true);
        MockHttpServletResponse invalid = send(key, REVIEW, clean(), "not an address");
        assertThat(invalid.getStatus()).isEqualTo(400);
        assertThat(invalid.getContentAsString()).contains("invalid-caller");
        for (int i = 0; i < 3; i++) {
            assertThat(send(key, REVIEW, clean(), "Staff.One@Example.test").getStatus()).isEqualTo(200);
        }
        assertThat(send(key, REVIEW, clean(), "staff.one@example.test").getStatus()).isEqualTo(429);
        assertThat(send(key, REVIEW, clean(), "staff.two@example.test").getStatus()).isEqualTo(200);

        assertThat(jdbc.queryForList("SELECT caller FROM listing_review r JOIN client c ON c.id = r.client_id WHERE c.name = ?", String.class,
                key.client())).containsOnly("staff.one@example.test", "staff.two@example.test").hasSize(4);
        assertThat(jdbc.queryForList("SELECT to_jsonb(r)::text FROM listing_review r", String.class))
                .allSatisfy(row -> assertThat(row).doesNotContainIgnoringCase("linen"));
    }

    @Test
    void everyCauseCanBeReportedAsAFalseAlarm() throws Exception {
        Key key = key(false);
        JsonNode review = ok(key, REVIEW, risky());
        JsonNode printed = null;
        for (JsonNode cause : review.path("causes")) {
            ObjectNode feedback = ((ObjectNode) cause.path("feedback").deepCopy()).put("verdict", "FALSE_POSITIVE");
            MockHttpServletResponse response = send(key, "/api/v1/feedback", feedback, null);
            assertThat(response.getStatus()).as("%s %s", cause, response.getContentAsString()).isBetween(200, 201);
            if (cause.path("field").asText().equals("printed_text")) {
                printed = cause;
            }
        }
        // another client cannot answer a printed-text cause of this one
        assertThat(printed).as(review.toString()).isNotNull();
        ObjectNode foreign = ((ObjectNode) printed.path("feedback").deepCopy()).put("verdict", "FALSE_POSITIVE");
        assertThat(send(key(false), "/api/v1/feedback", foreign, null).getStatus()).isEqualTo(404);
    }

    @Test
    void theShortScreeningListsOnlyWhatIsNotClear() throws Exception {
        ObjectNode request = json.createObjectNode();
        var phrases = request.putArray("phrases");
        phrases.addObject().put("text", "linen table runner");
        phrases.addObject().put("text", MARK);
        JsonNode screened = ok(key(false), IDEAS, request);
        assertThat(screened.path("enabled").asBoolean()).isTrue();
        assertThat(screened.path("clearCount").asInt()).as(screened.toString()).isEqualTo(1);
        assertThat(screened.path("level").asText()).isEqualTo("NOW");
        assertThat(list(screened.path("phrases"), "text")).containsExactly(MARK);
        assertThat(screened.path("phrases").get(0).path("reason").asText()).contains(MARK);
    }

    @Test
    void theWeeklyReportCountsAndTheCleanupDropsWhatIsOlderThanNinetyDays() throws Exception {
        Key key = key(false);
        ok(key, REVIEW, clean());
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        new AdminCommands(provisioning, new PrintStream(out, true, StandardCharsets.UTF_8)).withReviews(log)
                .execute(new DefaultApplicationArguments("review", "stats"));
        assertThat(out.toString(StandardCharsets.UTF_8)).contains("WEEK OF").containsPattern("\\d{4}-\\d{2}-\\d{2}");

        UUID clientId = jdbc.queryForObject("SELECT id FROM client WHERE name = ?", UUID.class, key.client());
        UUID old = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO listing_review (id, client_id, tool, marketplace_code, level, completeness, cause_count, created_at)
                VALUES (?, ?, 'review_listing', 'ETSY', 'OK', 'COMPLETE', 0, now() - interval '91 days')""", old, clientId);
        cleanup.runOnce();
        assertThat(jdbc.queryForList("SELECT id FROM listing_review WHERE client_id = ?", UUID.class, clientId)).hasSize(1).doesNotContain(old);
    }

    @Test
    void theWordsStaffWriteNameAProductAndTheTwoBundlesHaveTheSameKeys() throws Exception {
        assertThat(Map.of("áo thun", "apparel", "ao thun", "apparel", "Cốc sứ", "mug", "phone case", "phone_case", "ly", "mug"))
                .allSatisfy((word, type) -> assertThat(ProductWords.typeOf(word)).contains(type));
        assertThat(ProductWords.typeOf("áo và cốc")).isEmpty();
        assertThat(ProductWords.typeOf("zzz")).isEmpty();
        var english = new java.util.Properties();
        var vietnamese = new java.util.Properties();
        try (var en = getClass().getResourceAsStream("/reviews.properties"); var vi = getClass().getResourceAsStream("/reviews_vi.properties")) {
            english.load(new java.io.InputStreamReader(en, StandardCharsets.UTF_8));
            vietnamese.load(new java.io.InputStreamReader(vi, StandardCharsets.UTF_8));
        }
        assertThat(vietnamese.keySet()).isEqualTo(english.keySet());
    }
}
