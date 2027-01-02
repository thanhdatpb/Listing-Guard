package com.thanhdatpb.listingguard.api.app;

import static com.thanhdatpb.listingguard.api.console.ConsoleTestSupport.signedIn;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.fasterxml.jackson.databind.JsonNode;
import com.thanhdatpb.listingguard.api.rewrite.RewriteTestConfig;
import com.thanhdatpb.listingguard.api.rewrite.StubLlm;
import com.thanhdatpb.listingguard.api.trademark.PilotCatalogTestConfig;
import com.thanhdatpb.listingguard.api.trademark.watchlist.WatchlistModels.EntryInput;
import com.thanhdatpb.listingguard.api.trademark.watchlist.WatchlistService;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MvcResult;

/** The rewrite branch of the Quick Check preview, with a stub model (ADR-037): what was offered is judged again when previewed. */
@Import({com.thanhdatpb.listingguard.api.TestcontainersConfig.class, PilotCatalogTestConfig.class, RewriteTestConfig.class})
@TestPropertySource(properties = {
        "listing-guard.app.web.enabled=true",
        "listing-guard.app.quick-check.enabled=true",
        "listing-guard.trademark.ruleset=classpath:rulesets/trademark-risk-2026-12.yaml",
        // the opt-in rules of ADR-039 warn about a tag, which the default Etsy ruleset does not do for a changed one
        "listing-guard.rulesets.locations[0]=classpath:rulesets/etsy-2026-12b.yaml",
        "listing-guard.rulesets.locations[1]=classpath:rulesets/amazon-2026-12c.yaml",
        "listing-guard.llm.rewrite.enabled=true"
})
class ListingCheckRewriteIntegrationTest extends AppApiTestBase {

    private static final String MARK = "Zorvexquill";
    private static final String LATER_MARK = "Brindlewick";

    @Autowired
    StubLlm llm;
    @Autowired
    WatchlistService watchlists;

    @Test
    void anOfferedRewriteIsShownOnlyWhileTheChecksStillPassIt() throws Exception {
        watch(MARK);
        // the third one passes the rewriter but adds a warning, which no preview would show: it is not offered
        llm.reply(StubLlm.answer(StubLlm.candidate("Ceramic mug"), StubLlm.candidate(LATER_MARK + " mug"),
                StubLlm.candidate("Ceramic mug sale")));
        try {
            var session = new MockHttpSession();
            String csrf = body(mvc.perform(get("/app-api/nav").session(session).with(signedIn(user("seller"))))
                    .andReturn()).path("csrfToken").asText();
            String data = "SKU\tTitle\tDescription\tTags\tPrice\tQuantity\tCategory\tWho made\tWhen made\n"
                    + "R-1\t" + MARK + " ceramic mug\tA ceramic mug.\tmug,ceramic\t19.99\t5\tHome & Living\ti_did\tmade_to_order\n";
            MvcResult scanned = send(session, csrf, "/app-api/check/listings/scan",
                    json.createObjectNode().put("marketplace", "ETSY").put("productType", "mug").put("data", data).toString());
            JsonNode scan = body(scanned).path("data");
            assertThat(llm.requests()).isEmpty();
            assertThat(stream(scan.path("rows").get(0).path("fixes"))
                    .noneMatch(fix -> fix.path("code").asText().startsWith("ADR037-"))).isTrue();
            var other = new MockHttpSession();
            String otherCsrf = body(mvc.perform(get("/app-api/nav").session(other).with(signedIn(user("seller"))))
                    .andReturn()).path("csrfToken").asText();
            assertThat(suggest(other, otherCsrf, scan.path("id").asText()).getResponse().getStatus()).isEqualTo(410);
            assertThat(llm.requests()).isEmpty();
            var suggested = suggest(session, csrf, scan.path("id").asText());
            assertThat(suggested.getResponse().getStatus()).isEqualTo(200);
            List<JsonNode> offered = stream(body(suggested).path("data")).toList();
            assertThat(offered).hasSize(2);

            MvcResult shown = preview(session, csrf, scan.path("id").asText(), offered.get(0));
            assertThat(shown.getResponse().getStatus()).as(shown.getResponse().getContentAsString()).isEqualTo(200);
            JsonNode preview = body(shown).path("data");
            assertThat(preview.path("verification").asText()).isEqualTo("RECHECKED");
            assertThat(preview.path("levelBefore").asText()).isEqualTo("BLOCKED");
            assertThat(preview.path("levelAfter").asText()).isNotEqualTo("BLOCKED");
            assertThat(preview.path("resolved").toString()).containsIgnoringCase(MARK);
            assertThat(preview.path("remaining").toString()).doesNotContain("trademark-risk");

            // the second proposal passed the initial recheck; a mark watched since then is in it, so it is not shown any more
            watch(MARK, LATER_MARK);
            MvcResult refused = preview(session, csrf, scan.path("id").asText(), offered.get(1));
            assertThat(refused.getResponse().getStatus()).isEqualTo(422);
            assertThat(body(refused).path("code").asText()).isEqualTo("fix-not-safe");
        } finally {
            llm.reset();
            watch();
        }
    }

    /** A rewrite can change a tag and leave a warning on it: the warning is still there, so it is not resolved. */
    @Test
    void aWarningThatStaysOnARewrittenTagIsNotCalledResolved() throws Exception {
        watch(MARK);
        llm.reply(StubLlm.answer(StubLlm.candidate("Ceramic mug", StubLlm.tag(1, "blue  mug", "mug  blue"))));
        try {
            var session = new MockHttpSession();
            String csrf = body(mvc.perform(get("/app-api/nav").session(session).with(signedIn(user("seller"))))
                    .andReturn()).path("csrfToken").asText();
            String data = "SKU\tTitle\tDescription\tTags\tPrice\tQuantity\tCategory\tWho made\tWhen made\n"
                    + "R-2\t" + MARK + " ceramic mug\tA ceramic mug.\tmug,blue  mug\t19.99\t5\tHome & Living\ti_did\tmade_to_order\n";
            JsonNode scan = body(send(session, csrf, "/app-api/check/listings/scan",
                    json.createObjectNode().put("marketplace", "ETSY").put("productType", "mug").put("data", data).toString()))
                    .path("data");
            JsonNode offered = stream(body(suggest(session, csrf, scan.path("id").asText())).path("data"))
                    .findFirst().orElseThrow(() -> new AssertionError(scan.toString()));

            MvcResult shown = preview(session, csrf, scan.path("id").asText(), offered);

            assertThat(shown.getResponse().getStatus()).as(shown.getResponse().getContentAsString()).isEqualTo(200);
            JsonNode preview = body(shown).path("data");
            assertThat(preview.path("resolved").findValuesAsText("ruleId")).doesNotContain("whitespace");
            assertThat(preview.path("remaining").findValuesAsText("ruleId")).contains("whitespace");
        } finally {
            llm.reset();
            watch();
        }
    }

    /** Applying a model's suggestion changes the text of this scan only: a saved listing of the same SKU stays as it was (AI-QA03). */
    @Test
    void anAppliedSuggestionNeverWritesASavedListing() throws Exception {
        watch(MARK);
        llm.reply(StubLlm.answer(StubLlm.candidate("Ceramic mug")));
        UUID shop = UUID.randomUUID();
        UUID saved = UUID.randomUUID();
        jdbc.update("INSERT INTO workspace_account (id, client_id, marketplace, name, project_id) VALUES (?, ?, 'AMAZON', ?, ?)",
                shop, CLIENT, "rewrite-" + shop, ALPHA);
        jdbc.update("INSERT INTO workspace_template (client_id, account_id, kind, version, source_format, field_row, first_data_row, header_rows, "
                + "columns, header_hash) VALUES (?, ?, 'AMAZON_BULK', 1, 'BUILTIN', 1, 2, '[]', '[]', repeat('0', 64))", CLIENT, shop);
        jdbc.update("INSERT INTO workspace_listing (id, client_id, account_id, template_id, sku, role, title, data, fields, content_hash, status, "
                + "source, created_at, updated_at) SELECT ?, ?, ?, t.id, 'R-1', 'STANDALONE', ?, '{}', '{}', repeat('0', 64), 'DRAFT', 'IMPORT', "
                + "now(), now() FROM workspace_template t WHERE t.account_id = ?", saved, CLIENT, shop, MARK + " ceramic mug", shop);
        String stored = "SELECT concat_ws('|', version, title, data::text, content_hash, status, updated_at) FROM workspace_listing WHERE id = ?";
        String before = jdbc.queryForObject(stored, String.class, saved);
        try {
            var session = new MockHttpSession();
            String csrf = body(mvc.perform(get("/app-api/nav").session(session).with(signedIn(user("seller"))))
                    .andReturn()).path("csrfToken").asText();
            String data = "SKU\tTitle\tDescription\tTags\tPrice\tQuantity\tCategory\tWho made\tWhen made\n"
                    + "R-1\t" + MARK + " ceramic mug\tA ceramic mug.\tmug,ceramic\t19.99\t5\tHome & Living\ti_did\tmade_to_order\n";
            JsonNode scan = body(send(session, csrf, "/app-api/check/listings/scan",
                    json.createObjectNode().put("marketplace", "ETSY").put("productType", "mug").put("data", data).toString()))
                    .path("data");
            JsonNode offered = stream(body(suggest(session, csrf, scan.path("id").asText())).path("data"))
                    .findFirst().orElseThrow(() -> new AssertionError(scan.toString()));

            MvcResult applied = send(session, csrf, "/app-api/check/listings/apply-fix",
                    json.createObjectNode().put("id", scan.path("id").asText()).put("row", 1).put("fixCode", offered.path("code").asText())
                            .toString());

            assertThat(applied.getResponse().getStatus()).as(applied.getResponse().getContentAsString()).isEqualTo(200);
            assertThat(body(applied).path("data").path("after").toString()).contains("Ceramic mug").doesNotContain(MARK);
            assertThat(jdbc.queryForObject(stored, String.class, saved)).isEqualTo(before);
        } finally {
            llm.reset();
            watch();
            jdbc.update("DELETE FROM workspace_listing WHERE id = ?", saved);
            jdbc.update("DELETE FROM workspace_template WHERE account_id = ?", shop);
            jdbc.update("DELETE FROM workspace_account WHERE id = ?", shop);
        }
    }

    private void watch(String... marks) {
        watchlists.replace(CLIENT, Stream.of(marks).map(mark -> new EntryInput(mark, List.of(), List.of(), null, null, true)).toList(),
                "api-key:test", null);
    }

    private MvcResult suggest(MockHttpSession session, String csrf, String id) throws Exception {
        return send(session, csrf, "/app-api/check/listings/rewrite", json.createObjectNode().put("id", id).put("row", 1).toString());
    }

    private MvcResult preview(MockHttpSession session, String csrf, String id, JsonNode fix) throws Exception {
        return send(session, csrf, "/app-api/check/listings/preview-fix",
                json.createObjectNode().put("id", id).put("row", 1).put("fixCode", fix.path("code").asText()).toString());
    }

    private MvcResult send(MockHttpSession session, String csrf, String path, String body) throws Exception {
        return mvc.perform(post(path).session(session).with(signedIn(user("seller")))
                .header("X-XSRF-TOKEN", csrf).contentType("application/json").content(body)).andReturn();
    }

    private static Stream<JsonNode> stream(JsonNode array) {
        return StreamSupport.stream(array.spliterator(), false);
    }
}
